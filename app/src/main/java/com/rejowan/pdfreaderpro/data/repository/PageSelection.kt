package com.rejowan.pdfreaderpro.data.repository

import com.itextpdf.kernel.pdf.PdfArray
import com.itextpdf.kernel.pdf.PdfDictionary
import com.itextpdf.kernel.pdf.PdfDocument
import com.itextpdf.kernel.pdf.PdfName
import com.itextpdf.kernel.pdf.PdfObject
import com.itextpdf.kernel.pdf.PdfReader
import com.itextpdf.kernel.pdf.PdfStream
import com.itextpdf.kernel.pdf.PdfString
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.IdentityHashMap

/** A new file still held something of a page left out of it. */
internal class PagesLeftBehindException : IOException("Parts of the pages left out were still in the new file")

/**
 * Copies some of the pages of [source] so that nothing of the others comes along.
 *
 * Copying a page takes everything it points to. A button can point to a field on
 * another page, a note to the one it answers, and the list of images and drawings is
 * often one for the whole document. Those are cut before copying, and [requireOnly]
 * looks through the finished file for anything that belongs to a page left out.
 *
 * [source] is changed in memory while copying and put back after, so that one
 * document can be split into many.
 */
internal class PageSelection(private val source: PdfDocument) {

    /**
     * What a page has of its own, to recognise it by in another file. [unsure] is what it
     * may use, where its content cannot be read.
     */
    private class Marks(val streams: Set<String>, val unsure: Set<String>, val texts: Set<String>)

    /** Whether a picture was not packed. Copying packs it, so it has to be compared unpacked. */
    private var barePictures = false

    private val total = source.numberOfPages
    private val marks = HashMap<Int, Marks>()
    private val annotations: Map<Int, List<PdfDictionary>> = (1..total).associateWith { number ->
        val list = source.getPage(number).pdfObject.getAsArray(PdfName.Annots)
        (0 until (list?.size() ?: 0)).mapNotNull { list?.getAsDictionary(it) }
    }

    /** Runs [copy] while the pages in [kept] point to nothing of the other pages. */
    fun copying(kept: Collection<Int>, copy: () -> Unit) {
        val left = left(kept)
        if (left.isEmpty()) return copy()
        val undo = ArrayDeque<() -> Unit>()
        try {
            val gone = belongingTo(left, kept)
            kept.toSet().filter { it in 1..total }.forEach { cut(it, gone, undo) }
            copy()
        } finally {
            while (undo.isNotEmpty()) undo.removeLast()()
        }
    }

    /** Deletes [file] and fails if it holds anything of a page of [source] not in [kept]. */
    fun requireOnly(kept: Collection<Int>, file: File) = requireOnly(listOf(this to kept), file)

    private fun left(kept: Collection<Int>) = (1..total) - kept.toSet()

    private fun marksOf(pages: Collection<Int>) = pages.toSet().filter { it in 1..total }.map(::marksOf)

    // region Cutting

    /** The notes, buttons and fields that are only on the pages in [left]. */
    private fun belongingTo(left: List<Int>, kept: Collection<Int>): Set<PdfObject> {
        val staying = identitySet()
        kept.forEach { page ->
            annotations[page].orEmpty().forEach { staying += withParents(it) }
        }
        val gone = identitySet()
        left.forEach { page ->
            annotations[page].orEmpty().forEach { annotation ->
                gone += withParents(annotation).filter { it !in staying }
            }
        }
        return gone
    }

    private fun withParents(annotation: PdfDictionary): List<PdfDictionary> {
        val chain = mutableListOf(annotation)
        // A pop-up's parent is the note it belongs to, which is not a field above it.
        if (annotation.getAsName(PdfName.Subtype) == PdfName.Popup) return chain
        while (chain.size < MAX_DEPTH) {
            val parent = chain.last().getAsDictionary(PdfName.Parent) ?: break
            if (chain.any { it === parent }) break
            chain += parent
        }
        return chain
    }

    private fun cut(number: Int, gone: Set<PdfObject>, undo: ArrayDeque<() -> Unit>) {
        val page = source.getPage(number).pdfObject
        dropPopupsOf(gone, page, undo)
        source.getPage(number).resources?.pdfObject?.let { resources ->
            page.change(PdfName.Resources, onlyUsed(resources, contentsOf(page) + looksWithoutResources(number)), undo)
        }

        val seen = identitySet()
        val waiting = ArrayDeque<PdfObject>()
        fun visit(value: PdfObject?) {
            if (value != null && (value is PdfDictionary || value is PdfArray) && !isPage(value) && seen.add(value)) {
                waiting += value
            }
        }
        page.keySet().filter { it !in PAGE_KEYS }.forEach { visit(page.get(it)) }
        page.getAsDictionary(PdfName.Resources)?.let { visit(it) }
        while (waiting.isNotEmpty()) {
            when (val next = waiting.removeLast()) {
                is PdfDictionary -> {
                    cutFrom(next, gone, undo)
                    if (next is PdfStream) next.getAsDictionary(PdfName.Resources)?.let { resources ->
                        next.change(PdfName.Resources, onlyUsed(resources, listOf(contentOf(next))), undo)
                    }
                    next.keySet().toList().forEach { visit(next.get(it)) }
                }
                is PdfArray -> {
                    cutFrom(next, gone, undo)
                    (0 until next.size()).forEach { visit(next.get(it)) }
                }
            }
        }
    }

    private fun cutFrom(dictionary: PdfDictionary, gone: Set<PdfObject>, undo: ArrayDeque<() -> Unit>) {
        // A structure element says what is on its page, so a link through one is cut too.
        dictionary.keySet().toList().forEach { key ->
            if (dictionary.get(key) in gone || key == STRUCTURE_DESTINATION) dictionary.change(key, null, undo)
        }
        val action = dictionary.getAsName(PdfName.S) ?: return
        val key = when (action) {
            PdfName.ResetForm, PdfName.SubmitForm -> PdfName.Fields
            PdfName.Hide -> PdfName.T
            else -> return
        }
        val fields = dictionary.getAsArray(key)
        val hadFields = fields != null && fields.size() > 0
        if (hadFields) cutFrom(fields!!, gone, undo)
        val excludes = action != PdfName.Hide && (dictionary.getAsNumber(PdfName.Flags)?.intValue() ?: 0) and 1 == 1
        val emptied = (hadFields && fields!!.size() == 0) ||
            (action == PdfName.Hide && dictionary.get(PdfName.T) == null)
        if (emptied && !excludes) {
            // Without a list, "reset" and "submit" mean every field, which nobody asked
            // for. Hiding nothing does nothing, and any action after this one still runs.
            dictionary.change(PdfName.S, PdfName.Hide, undo)
            dictionary.change(PdfName.T, PdfArray(), undo)
            listOf(PdfName.Fields, PdfName.F, PdfName.Flags).forEach { dictionary.change(it, null, undo) }
        }
    }

    private fun cutFrom(array: PdfArray, gone: Set<PdfObject>, undo: ArrayDeque<() -> Unit>) {
        if ((0 until array.size()).none { array.get(it) in gone }) return
        array.changeTo((0 until array.size()).filter { array.get(it) !in gone }.map { array.get(it, false) }, undo)
    }

    /** A pop-up shows the text of its note, so without the note there is nothing to show. */
    private fun dropPopupsOf(gone: Set<PdfObject>, page: PdfDictionary, undo: ArrayDeque<() -> Unit>) {
        val list = page.getAsArray(PdfName.Annots) ?: return
        val staying = (0 until list.size()).filter { index ->
            val annotation = list.getAsDictionary(index)
            annotation?.getAsName(PdfName.Subtype) != PdfName.Popup || annotation?.get(PdfName.Parent) !in gone
        }
        if (staying.size < list.size()) list.changeTo(staying.map { list.get(it, false) }, undo)
    }

    private fun PdfDictionary.change(key: PdfName, value: PdfObject?, undo: ArrayDeque<() -> Unit>) {
        val before = get(key, false)
        if (before == null && value == null) return
        if (value == null) remove(key) else put(key, value)
        undo += { if (before == null) remove(key) else put(key, before) }
    }

    private fun PdfArray.changeTo(items: List<PdfObject>, undo: ArrayDeque<() -> Unit>) {
        val before = (0 until size()).map { get(it, false) }
        clear()
        items.forEach { add(it) }
        undo += {
            clear()
            before.forEach { add(it) }
        }
    }
    // endregion

    // region Images, drawings and fonts a page uses

    private fun contentsOf(page: PdfDictionary): List<ByteArray?> = when (val contents = page.get(PdfName.Contents)) {
        is PdfStream -> listOf(contentOf(contents))
        is PdfArray -> (0 until contents.size()).mapNotNull { contents.getAsStream(it) }.map(::contentOf)
        else -> emptyList()
    }

    /** Some notes and fields are drawn with the names of the page they are on. */
    private fun looksWithoutResources(number: Int): List<ByteArray?> =
        annotations[number].orEmpty().flatMap { annotation ->
            streamsIn(annotation.get(PdfName.AP)).filter { it.get(PdfName.Resources) == null }.map(::contentOf)
        }

    private fun streamsIn(value: PdfObject?): List<PdfStream> = when (value) {
        is PdfStream -> listOf(value)
        is PdfDictionary -> value.keySet().flatMap { key ->
            when (val inner = value.get(key)) {
                is PdfStream -> listOf(inner)
                is PdfDictionary -> inner.keySet().mapNotNull { inner.getAsStream(it) }
                else -> emptyList()
            }
        }
        else -> emptyList()
    }

    /**
     * [resources] with only what [contents] name. Every name counts, whatever it is used
     * for, so this may keep something that is not needed but never drops what is.
     *
     * Where a content cannot be read nobody knows what it needs, so all of it stays, or
     * with [onlyCertain] what is known to be used.
     */
    private fun onlyUsed(
        resources: PdfDictionary,
        contents: List<ByteArray?>,
        onlyCertain: Boolean = false
    ): PdfDictionary {
        val names = HashSet<String>()
        var readable = true
        fun read(content: ByteArray?) {
            if (content == null) readable = false else collectNames(content, names)
        }
        contents.forEach(::read)
        val seen = identitySet()
        do {
            val before = names.size
            entries(resources).filter { (name, _) -> isUsed(name, names) }.forEach { (_, value) ->
                if (value is PdfDictionary && value.get(PdfName.Resources) == null && seen.add(value)) {
                    // Drawn with the names of whatever it is drawn on.
                    if (value is PdfStream && value.getAsName(PdfName.Subtype) != PdfName.Image) {
                        read(contentOf(value))
                    }
                    value.getAsDictionary(PdfName.CharProcs)?.let { glyphs ->
                        glyphs.keySet().forEach { key ->
                            glyphs.getAsStream(key)?.let { read(contentOf(it)) }
                        }
                    }
                }
            }
        } while (names.size > before)
        if (!readable && !onlyCertain) return resources

        val result = PdfDictionary()
        resources.keySet().forEach { kind ->
            val group = resources.get(kind)
            if (group is PdfDictionary && group !is PdfStream) {
                val used = PdfDictionary()
                group.keySet().filter { isUsed(it, names) }.forEach { used.put(it, group.get(it, false)) }
                result.put(kind, used)
            } else {
                result.put(kind, resources.get(kind, false))
            }
        }
        return result
    }

    private fun entries(resources: PdfDictionary): List<Pair<PdfName, PdfObject?>> =
        resources.keySet().flatMap { kind ->
            resources.getAsDictionary(kind)?.let { group -> group.keySet().map { it to group.get(it) } }.orEmpty()
        }

    private fun isUsed(name: PdfName, names: Set<String>) =
        name.value in names || name.value in DEFAULT_COLOURS

    /** Adds every "/name" in [content]. */
    private fun collectNames(content: ByteArray, names: MutableSet<String>) {
        var at = 0
        while (at < content.size) {
            if (content[at++] != '/'.code.toByte()) continue
            val name = StringBuilder()
            while (at < content.size) {
                val c = content[at].toInt() and 0xFF
                if (c <= ' '.code || c.toChar() in "/()<>[]{}%") break
                val escaped = if (c == '#'.code && at + 2 < content.size) {
                    String(content, at + 1, 2, Charsets.ISO_8859_1).toIntOrNull(16)
                } else null
                name.append((escaped ?: c).toChar())
                at += if (escaped != null) 3 else 1
            }
            names += name.toString()
        }
    }
    // endregion

    // region Recognising what belongs to a page

    private fun marksOf(number: Int): Marks = marks.getOrPut(number) {
        val texts = annotations[number].orEmpty().flatMap(::withParents).flatMapTo(HashSet()) { textsOf(it) }
        val certain = streamsOf(number, onlyCertain = true)
        Marks(certain, streamsOf(number, onlyCertain = false) - certain, texts)
    }

    private fun streamsOf(number: Int, onlyCertain: Boolean): Set<String> {
        val page = source.getPage(number)
        val streams = HashSet<String>()
        val seen = identitySet()

        fun mark(value: PdfObject?, depth: Int) {
            if (value == null || depth > MAX_DEPTH || isPage(value)) return
            if (value !is PdfDictionary && value !is PdfArray) return
            if (!seen.add(value)) return
            when (value) {
                is PdfDictionary -> {
                    if (value is PdfStream) fingerprint(value)?.let { streams += it }
                    value.keySet().filter { it !in NOT_OWN }.forEach { key ->
                        val inner = value.get(key)
                        if (key == PdfName.Resources && inner is PdfDictionary && value is PdfStream) {
                            mark(onlyUsed(inner, listOf(contentOf(value)), onlyCertain), depth + 1)
                        } else {
                            mark(inner, depth + 1)
                        }
                    }
                }
                is PdfArray -> (0 until value.size()).forEach { mark(value.get(it), depth + 1) }
            }
        }

        mark(page.pdfObject.get(PdfName.Contents), 0)
        page.resources?.pdfObject?.let {
            mark(onlyUsed(it, contentsOf(page.pdfObject) + looksWithoutResources(number), onlyCertain), 0)
        }
        annotations[number].orEmpty().forEach { mark(it, 0) }
        return streams
    }

    private fun textsOf(dictionary: PdfDictionary): List<String> = TEXT_KEYS.flatMap { key ->
        when (val value = dictionary.get(key)) {
            is PdfString -> listOf(value.toUnicodeString())
            is PdfStream -> listOf(bytesOf(value).toString(Charsets.ISO_8859_1))
            is PdfArray -> (0 until value.size()).mapNotNull { value.getAsString(it)?.toUnicodeString() }
            else -> emptyList()
        }
    }.filter { it.isNotBlank() }

    private fun holds(
        value: PdfObject,
        streams: Set<String>,
        texts: Set<String>,
        unpackPictures: Boolean,
        depth: Int = 0
    ): Boolean {
        if (depth > MAX_DEPTH) return false
        if (value is PdfStream) {
            if (fingerprint(value) in streams) return true
            if (unpackPictures && isPicture(value) && digest(bytesOf(value)) in streams) return true
        }
        return when (value) {
            is PdfDictionary -> textsOf(value).any { it in texts } || value.keySet().any { key ->
                val inner = value.get(key, false)
                inner != null && !inner.isIndirectReference && holds(inner, streams, texts, unpackPictures, depth + 1)
            }
            is PdfArray -> (0 until value.size()).any { index ->
                val inner = value.get(index, false)
                !inner.isIndirectReference && holds(inner, streams, texts, unpackPictures, depth + 1)
            }
            else -> false
        }
    }

    /**
     * Pictures stay packed as they are when copied, so they are compared that way, which
     * also spares unpacking them. Anything else may be packed anew and is compared unpacked.
     */
    private fun fingerprint(stream: PdfStream): String? {
        if (isPicture(stream)) {
            if (stream.get(PdfName.Filter) != null) return digest(packed(stream))
            barePictures = true
        }
        return digest(bytesOf(stream))
    }

    private fun isPicture(stream: PdfStream) = stream.getAsName(PdfName.Subtype) == PdfName.Image

    private fun packed(stream: PdfStream) = runCatching { stream.getBytes(false) }.getOrNull()

    /** Null where it cannot be unpacked. */
    private fun contentOf(stream: PdfStream): ByteArray? = runCatching { stream.getBytes(true) }.getOrNull()

    /** Nothing for an empty content, which any page may have. */
    private fun digest(bytes: ByteArray?): String? {
        if (bytes == null || bytes.all { it in 0..' '.code }) return null
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }

    private fun bytesOf(stream: PdfStream): ByteArray =
        contentOf(stream) ?: packed(stream) ?: ByteArray(0)
    // endregion

    private fun isPage(value: PdfObject): Boolean = value is PdfDictionary &&
        value.getAsName(PdfName.Type).let { it == PdfName.Page || it == PdfName.Pages || it == PdfName.Catalog }

    private fun identitySet(): MutableSet<PdfObject> =
        java.util.Collections.newSetFromMap(IdentityHashMap())

    companion object {
        /**
         * The same for a [file] made from pages of several documents. What is on a page
         * left out of one may well be on a page taken from another.
         */
        fun requireOnly(parts: List<Pair<PageSelection, Collection<Int>>>, file: File) {
            val left = parts.flatMap { (selection, kept) -> selection.marksOf(selection.left(kept)) }
            if (left.isEmpty()) return
            val staying = parts.flatMap { (selection, kept) -> selection.marksOf(kept) }
            val streams = left.flatMapTo(HashSet()) { it.streams + it.unsure } - staying.flatMapTo(HashSet()) { it.streams }
            val texts = left.flatMapTo(HashSet()) { it.texts } - staying.flatMapTo(HashSet()) { it.texts }

            val reader = parts.first().first
            val unpackPictures = parts.any { it.first.barePictures }
            val clean = PdfDocument(PdfReader(file)).use { document ->
                (1 until document.numberOfPdfObjects).none { number ->
                    document.getPdfObject(number)?.let { reader.holds(it, streams, texts, unpackPictures) } ?: false
                }
            }
            if (!clean) {
                file.delete()
                throw PagesLeftBehindException()
            }
        }

        private const val MAX_DEPTH = 60
        private val STRUCTURE_DESTINATION = PdfName("SD")
        private val DEFAULT_COLOURS = setOf("DefaultGray", "DefaultRGB", "DefaultCMYK")
        private val PAGE_KEYS = setOf(PdfName.Parent, PdfName.Resources, PdfName.Contents)
        private val TEXT_KEYS = listOf(PdfName.V, PdfName.DV, PdfName.Contents, PdfName("RC"))
        private val NOT_OWN = setOf(
            PdfName.Parent, PdfName.P, PdfName.Popup, PdfName("IRT"), PdfName.A, PdfName.AA,
            PdfName.Kids, PdfName.Dest
        )
    }
}

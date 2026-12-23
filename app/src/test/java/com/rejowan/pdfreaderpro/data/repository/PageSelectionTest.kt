package com.rejowan.pdfreaderpro.data.repository

import android.content.Context
import com.itextpdf.kernel.font.PdfFontFactory
import com.itextpdf.kernel.geom.Rectangle
import com.itextpdf.kernel.pdf.PdfArray
import com.itextpdf.kernel.pdf.PdfDictionary
import com.itextpdf.kernel.pdf.PdfDocument
import com.itextpdf.kernel.pdf.PdfName
import com.itextpdf.kernel.pdf.PdfNumber
import com.itextpdf.kernel.pdf.PdfObject
import com.itextpdf.kernel.pdf.PdfReader
import com.itextpdf.kernel.pdf.PdfStream
import com.itextpdf.kernel.pdf.PdfString
import com.itextpdf.kernel.pdf.PdfWriter
import com.itextpdf.kernel.pdf.action.PdfAction
import com.itextpdf.kernel.pdf.annot.PdfAnnotation
import com.itextpdf.kernel.pdf.annot.PdfLinkAnnotation
import com.itextpdf.kernel.pdf.annot.PdfPopupAnnotation
import com.itextpdf.kernel.pdf.annot.PdfTextAnnotation
import com.itextpdf.kernel.pdf.annot.PdfWidgetAnnotation
import com.itextpdf.kernel.pdf.canvas.PdfCanvas
import com.itextpdf.kernel.pdf.navigation.PdfExplicitDestination
import com.itextpdf.kernel.pdf.xobject.PdfFormXObject
import com.rejowan.pdfreaderpro.R
import com.rejowan.pdfreaderpro.domain.repository.PdfToolsRepository.PdfPageSelection
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * A page that was left out is gone, not only out of sight.
 *
 * Page 2 of three carries one word that is nowhere else: in its text, a field, a note, a
 * drawing and a picture. Every object of the new file is unpacked and searched for it.
 */
class PageSelectionTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val context = mockk<Context>(relaxed = true) {
        every { getString(R.string.error_pages_left_behind) } returns "nothing was saved"
    }
    private val repository = PdfToolsRepositoryImpl(context)
    private val box = Rectangle(50f, 600f, 100f, 20f)

    /** The document while it is made. */
    private class Made(val document: PdfDocument, val field: PdfDictionary, val keptField: PdfDictionary, val note: PdfAnnotation) {
        val first get() = document.getPage(1)
        val second get() = document.getPage(2)
    }

    private fun make(name: String = "source", more: Made.() -> Unit = {}): File {
        val file = File(folder.root, "$name.pdf")
        PdfDocument(PdfWriter(file)).use { document ->
            val font = PdfFontFactory.createFont()
            val shared = PdfDictionary().apply { makeIndirect(document) }
            val drawings = PdfDictionary()
            shared.put(PdfName.XObject, drawings)
            shared.put(PdfName.Font, PdfDictionary().apply { put(PdfName("F1"), font.pdfObject) })
            for (number in 1..3) {
                val word = if (number == 2) WORD else "page$number"
                val drawing = PdfFormXObject(Rectangle(0f, 0f, 300f, 50f))
                PdfCanvas(drawing, document).beginText().setFontAndSize(font, 9f)
                    .showText("$word drawing").endText().release()
                drawings.put(PdfName("Fm$number"), drawing.pdfObject.makeIndirect(document))
                drawings.put(PdfName("Im$number"), picture("$word picture").makeIndirect(document))
                val page = document.addNewPage()
                page.pdfObject.put(PdfName.Resources, shared)
                page.pdfObject.put(
                    PdfName.Contents,
                    PdfStream("BT /F1 12 Tf 50 700 Td ($word text) Tj ET q /Fm$number Do /Im$number Do Q".toByteArray())
                        .makeIndirect(document)
                )
            }
            val note = PdfTextAnnotation(box).setContents(PdfString("$WORD note"))
            note.pdfObject.makeIndirect(document)
            document.getPage(2).addAnnotation(note)
            val field = field(document, "gone", "$WORD value")
            document.getPage(2).addAnnotation(PdfAnnotation.makeAnnotation(field))
            val keptField = field(document, "stays", "kept value")
            document.getPage(1).addAnnotation(PdfAnnotation.makeAnnotation(keptField))
            document.catalog.put(PdfName.AcroForm, PdfDictionary().apply {
                put(PdfName.Fields, PdfArray(listOf(field, keptField)))
                makeIndirect(document)
            })
            Made(document, field, keptField, note).more()
        }
        return file
    }

    private fun picture(content: String) = PdfStream(content.toByteArray().copyOf(64)).apply {
        put(PdfName.Type, PdfName.XObject)
        put(PdfName.Subtype, PdfName.Image)
        put(PdfName.Width, PdfNumber(8))
        put(PdfName.Height, PdfNumber(8))
        put(PdfName.BitsPerComponent, PdfNumber(8))
        put(PdfName.ColorSpace, PdfName.DeviceGray)
    }

    private fun field(document: PdfDocument, name: String, value: String) =
        PdfWidgetAnnotation(box).pdfObject.apply {
            makeIndirect(document)
            put(PdfName.FT, PdfName.Tx)
            put(PdfName.T, PdfString(name))
            put(PdfName.V, PdfString(value))
        }

    private fun Made.button(action: PdfDictionary) {
        val button = PdfWidgetAnnotation(box)
        button.pdfObject.put(PdfName.FT, PdfName.Btn)
        button.pdfObject.put(PdfName.T, PdfString("button"))
        button.pdfObject.put(PdfName.A, action)
        first.addAnnotation(button)
    }

    private fun action(kind: String, key: PdfName, value: PdfObject) = PdfDictionary().apply {
        put(PdfName.S, PdfName(kind))
        put(key, value)
    }

    private fun out(name: String = "new.pdf") = File(folder.root, name)

    private fun <T> done(block: suspend () -> Result<T>): T = runBlocking { block() }.getOrThrow()

    private fun removeSecond(source: File): File =
        out().also { new -> done { repository.removePages(source.path, new.path, listOf(2)) } }

    /** Every object with [WORD] in it, unpacked. */
    private fun places(file: File, word: String = WORD): List<String> {
        val found = mutableListOf<String>()
        fun look(value: PdfObject?, path: String) {
            when (value) {
                is PdfString -> if (word in value.toUnicodeString() || word in value.value) found += path
                is PdfDictionary -> {
                    if (value is PdfStream) {
                        val content = runCatching { value.getBytes(true) }.getOrElse { value.getBytes(false) }
                        if (word in String(content, Charsets.ISO_8859_1)) found += "$path stream"
                    }
                    value.keySet().forEach { key ->
                        value.get(key, false)?.takeIf { !it.isIndirectReference }?.let { look(it, "$path$key") }
                    }
                }
                is PdfArray -> (0 until value.size()).forEach { index ->
                    value.get(index, false).takeIf { !it.isIndirectReference }?.let { look(it, "$path[$index]") }
                }
            }
        }
        PdfDocument(PdfReader(file)).use { document ->
            for (number in 1 until document.numberOfPdfObjects) look(document.getPdfObject(number), "$number")
        }
        return found
    }

    private fun assertGone(file: File) = assertEquals(emptyList<String>(), places(file))

    private fun <T> firstPage(file: File, read: (PdfDictionary) -> T): T =
        PdfDocument(PdfReader(file)).use { read(it.getPage(1).pdfObject) }

    /** The action of the button on page 1, which comes after the kept field. */
    private fun <T> buttonAction(file: File, read: (PdfDictionary) -> T): T = firstPage(file) { page ->
        val list = page.getAsArray(PdfName.Annots)
        read((0 until list.size()).map { list.getAsDictionary(it) }.first { it.getAsName(PdfName.FT) == PdfName.Btn }
            .getAsDictionary(PdfName.A))
    }

    @Test
    fun `the search finds the word in every place it was put`() {
        assertEquals(5, places(make()).size)
    }

    @Test
    fun `a shared list of drawings and pictures brings nothing of the page left out`() {
        val new = removeSecond(make())

        assertGone(new)
        firstPage(new) { page ->
            val drawings = page.getAsDictionary(PdfName.Resources).getAsDictionary(PdfName.XObject)
            assertEquals(setOf("Fm1", "Im1"), drawings.keySet().map { it.value }.toSet())
        }
    }

    @Test
    fun `a list inherited from above brings nothing either`() {
        val inherited = out("inherited.pdf")
        PdfDocument(PdfReader(make()), PdfWriter(inherited)).use { document ->
            val pages = (1..3).map { document.getPage(it).pdfObject }
            val list = pages[0].getAsDictionary(PdfName.Resources)
            pages.forEach { it.remove(PdfName.Resources) }
            pages[0].getAsDictionary(PdfName.Parent).put(PdfName.Resources, list)
        }
        firstPage(inherited) { assertNull("the page has no list itself", it.get(PdfName.Resources)) }

        val new = removeSecond(inherited)

        assertGone(new)
        assertTrue(places(new, "page1 drawing").isNotEmpty())
        assertTrue(places(new, "page1 picture").isNotEmpty())
        assertTrue(places(new, "page3 picture").isNotEmpty())
    }

    @Test
    fun `a drawing used by another drawing stays`() {
        val new = removeSecond(make {
            val drawings = first.pdfObject.getAsDictionary(PdfName.Resources).getAsDictionary(PdfName.XObject)
            // No list of its own, so it draws with the names of the page.
            drawings.put(PdfName("Outer"), PdfStream("/Inner Do".toByteArray()).apply {
                put(PdfName.Subtype, PdfName.Form)
                makeIndirect(document)
            })
            drawings.put(PdfName("Inner"), PdfStream("% inner drawing".toByteArray()).apply {
                put(PdfName.Subtype, PdfName.Form)
                makeIndirect(document)
            })
            first.pdfObject.put(PdfName.Contents, PdfStream("/Ou#74er Do".toByteArray()).makeIndirect(document))
        })

        assertGone(new)
        assertTrue(places(new, "inner drawing").isNotEmpty())
    }

    private fun Made.drawing(content: String, list: PdfDictionary) = PdfStream(content.toByteArray()).apply {
        put(PdfName.Type, PdfName.XObject)
        put(PdfName.Subtype, PdfName.Form)
        put(PdfName.BBox, PdfArray(floatArrayOf(0f, 0f, 9f, 9f)))
        put(PdfName.Resources, list)
        makeIndirect(document)
    }

    @Test
    fun `lists inside drawings, patterns and soft masks bring nothing either`() {
        val new = removeSecond(make {
            val list = first.pdfObject.getAsDictionary(PdfName.Resources)
            val patterns = PdfDictionary()
            val states = PdfDictionary()
            // Each has the whole list, as programs write it that keep one for a document.
            for (number in 1..3) {
                val word = if (number == 2) WORD else "page$number"
                list.getAsDictionary(PdfName.XObject)
                    .put(PdfName("Nest$number"), drawing("% $word nest\n/Im$number Do", list))
                patterns.put(PdfName("P$number"), drawing("% $word pattern\n/Im$number Do", list).apply {
                    remove(PdfName.Subtype)
                    put(PdfName.PatternType, PdfNumber(1))
                })
                states.put(PdfName("Gs$number"), PdfDictionary().apply {
                    put(PdfName.SMask, PdfDictionary().apply {
                        put(PdfName.S, PdfName.Luminosity)
                        put(PdfName.G, drawing("% $word mask\n/Im$number Do", list))
                    })
                })
                document.getPage(number).pdfObject.put(
                    PdfName.Contents,
                    PdfStream("/Nest$number Do /Pattern cs /P$number scn /Gs$number gs % $word".toByteArray())
                        .makeIndirect(document)
                )
            }
            list.put(PdfName.Pattern, patterns)
            list.put(PdfName.ExtGState, states)
        })

        assertGone(new)
        listOf("page1", "page3").forEach { word ->
            listOf("nest", "pattern", "mask", "picture").forEach {
                assertTrue("$word $it", places(new, "$word $it").isNotEmpty())
            }
        }
    }

    /** Pages that are one packed picture each, all in one list, as a scanner app writes them. */
    private fun scan(pages: Int, size: Int): Pair<File, List<ByteArray>> {
        val random = java.util.Random(7)
        val pictures = List(pages) { ByteArray(size).also(random::nextBytes) }
        val file = File(folder.root, "scan.pdf")
        PdfDocument(PdfWriter(file)).use { document ->
            val list = PdfDictionary().apply { makeIndirect(document) }
            val images = PdfDictionary()
            list.put(PdfName.XObject, images)
            pictures.forEachIndexed { index, data ->
                images.put(PdfName("Im$index"), PdfStream(data).apply {
                    put(PdfName.Subtype, PdfName.Image)
                    put(PdfName.Width, PdfNumber(2480))
                    put(PdfName.Height, PdfNumber(3508))
                    put(PdfName.Filter, PdfName.DCTDecode)
                    makeIndirect(document)
                })
                val page = document.addNewPage()
                page.pdfObject.put(PdfName.Resources, list)
                page.pdfObject.put(
                    PdfName.Contents, PdfStream("q /Im$index Do Q".toByteArray()).makeIndirect(document)
                )
            }
        }
        return file to pictures
    }

    private fun picturesIn(file: File): List<ByteArray> = PdfDocument(PdfReader(file)).use { document ->
        (1 until document.numberOfPdfObjects).mapNotNull { document.getPdfObject(it) as? PdfStream }
            .filter { it.getAsName(PdfName.Subtype) == PdfName.Image }.map { it.getBytes(false) }
    }

    @Test
    fun `the picture of a scanned page left out is not in the file`() {
        val (source, pictures) = scan(pages = 200, size = 5_000)

        val pagesLeft = (1..200) - listOf(2, 77, 200)
        val new = out()
        done { repository.removePages(source.path, new.path, listOf(2, 77, 200)) }

        val there = picturesIn(new).map { it.toList() }.toSet()
        assertEquals(pagesLeft.map { pictures[it - 1].toList() }.toSet(), there)
        assertTrue("smaller by the three pictures", new.length() < source.length() - 3 * 4_900)
    }

    @Test
    fun `a page that cannot be read keeps its whole list, and what would come along is not saved`() {
        val unreadable: Made.() -> Unit = {
            first.pdfObject.put(PdfName.Contents, PdfStream("packed in a way nobody knows".toByteArray()).apply {
                put(PdfName.Filter, PdfName("UnknownDecode"))
                makeIndirect(document)
            })
        }

        val refused = runBlocking { repository.removePages(make("unreadable", unreadable).path, out().path, listOf(2)) }
        assertTrue(refused.isFailure)
        assertEquals("nothing was saved", refused.exceptionOrNull()?.message)
        assertFalse(out().exists())

        // With a list of its own nothing of the other page is in it, so it is saved whole.
        val new = removeSecond(make {
            unreadable()
            val all = first.pdfObject.getAsDictionary(PdfName.Resources).getAsDictionary(PdfName.XObject)
            val own = PdfDictionary().apply { put(PdfName("Im1"), all.get(PdfName("Im1"), false)) }
            first.pdfObject.put(PdfName.Resources, PdfDictionary().apply { put(PdfName.XObject, own) })
        })
        assertGone(new)
        assertTrue(places(new, "page1 picture").isNotEmpty())
    }

    /** Copying without cutting first, which is how it was done before. */
    private fun asBefore(source: File): File = out("before.pdf").also { new ->
        PdfDocument(PdfReader(source)).use { from ->
            PdfDocument(PdfWriter(new)).use { to -> listOf(1, 3).forEach { from.copyPagesTo(it, it, to) } }
        }
    }

    @Test
    fun `the check finds what copying alone leaves behind`() {
        val cases = mapOf<String, Made.() -> Unit>(
            "shared list" to {},
            "button" to { button(action("ResetForm", PdfName.Fields, PdfArray(field))) },
            "answer" to { first.addAnnotation(PdfTextAnnotation(box).put(PdfName("IRT"), note.pdfObject)) }
        )
        cases.forEach { (name, more) ->
            val source = make {
                more()
                // Lists of their own where the case is about something else.
                if (name != "shared list") (1..3).forEach {
                    document.getPage(it).pdfObject.put(PdfName.Resources, PdfDictionary())
                }
            }
            val before = asBefore(source)
            assertTrue(name, places(before).isNotEmpty())
            PdfDocument(PdfReader(source)).use { document ->
                val outcome = runCatching { PageSelection(document).requireOnly(listOf(1, 3), before) }
                assertTrue(name, outcome.isFailure)
            }
            assertFalse(name, before.exists())
        }
        val (scanned, _) = scan(pages = 3, size = 5_000)
        val before = asBefore(scanned)
        PdfDocument(PdfReader(scanned)).use { document ->
            assertTrue(runCatching { PageSelection(document).requireOnly(listOf(1, 3), before) }.isFailure)
        }
    }

    @Test
    fun `links and actions to the page left out bring nothing of it`() {
        val new = removeSecond(make {
            val there = PdfExplicitDestination.createFit(second)
            first.addAnnotation(PdfLinkAnnotation(box).setDestination(there))
            first.addAnnotation(PdfLinkAnnotation(box).setAction(PdfAction.createGoTo(there)))
            first.setAdditionalAction(PdfName.O, PdfAction.createGoTo(there))
            document.getOutlines(false).addOutline("there").addDestination(there)
            document.catalog.setOpenAction(there)
        })

        assertGone(new)
    }

    @Test
    fun `a button for a field left out brings nothing and does nothing`() {
        listOf("ResetForm", "SubmitForm").forEach { kind ->
            val new = removeSecond(make { button(action(kind, PdfName.Fields, PdfArray(field))) })

            assertGone(new)
            // Without its list it would reset or send every field.
            buttonAction(new) { assertEquals(PdfName.Hide, it.getAsName(PdfName.S)) }
        }
        assertGone(removeSecond(make { button(action("Hide", PdfName.T, field)) }))
    }

    @Test
    fun `a button for a field left out and one that stays keeps the one that stays`() {
        val new = removeSecond(make {
            button(action("ResetForm", PdfName.Fields, PdfArray(listOf(field, keptField))))
        })

        assertGone(new)
        buttonAction(new) { action ->
            assertEquals(PdfName.ResetForm, action.getAsName(PdfName.S))
            val fields = action.getAsArray(PdfName.Fields)
            assertEquals(1, fields.size())
            assertEquals("kept value", fields.getAsDictionary(0).getAsString(PdfName.V).toUnicodeString())
        }
    }

    @Test
    fun `a button for every field but one left out still leaves out nothing else`() {
        val new = removeSecond(make {
            button(action("ResetForm", PdfName.Fields, PdfArray(field)).apply { put(PdfName.Flags, PdfNumber(1)) })
        })

        assertGone(new)
        buttonAction(new) { assertEquals(PdfName.ResetForm, it.getAsName(PdfName.S)) }
    }

    @Test
    fun `an answer to a note left out stays without it`() {
        val new = removeSecond(make {
            first.addAnnotation(PdfTextAnnotation(box).setContents("the answer").put(PdfName("IRT"), note.pdfObject))
        })

        assertGone(new)
        assertTrue(places(new, "the answer").isNotEmpty())
    }

    @Test
    fun `a pop-up of a note left out goes with it`() {
        val new = removeSecond(make {
            val popup = PdfPopupAnnotation(box)
            popup.pdfObject.makeIndirect(document)
            popup.put(PdfName.Parent, note.pdfObject)
            note.put(PdfName.Popup, popup.pdfObject)
            first.addAnnotation(popup)
        })

        assertGone(new)
    }

    @Test
    fun `a field on both pages keeps its value`() {
        val new = removeSecond(make {
            val both = PdfDictionary().apply {
                makeIndirect(document)
                put(PdfName.FT, PdfName.Tx)
                put(PdfName.T, PdfString("both"))
                put(PdfName.V, PdfString("on both pages"))
            }
            val kids = PdfArray()
            both.put(PdfName.Kids, kids)
            listOf(first, second).forEach { page ->
                val widget = PdfWidgetAnnotation(box)
                widget.pdfObject.makeIndirect(document)
                widget.pdfObject.put(PdfName.Parent, both)
                kids.add(widget.pdfObject)
                page.addAnnotation(widget)
            }
        })

        assertGone(new)
        assertTrue(places(new, "on both pages").isNotEmpty())
    }

    @Test
    fun `extracting, reordering and splitting leave the other pages behind`() {
        val source = make { button(action("ResetForm", PdfName.Fields, PdfArray(field))) }

        val extracted = out("extracted.pdf")
        done { repository.extractPages(source.path, extracted.path, listOf(1, 3)) }
        assertGone(extracted)

        val reordered = out("reordered.pdf")
        done { repository.reorderPages(source.path, reordered.path, listOf(3, 1)) }
        assertGone(reordered)

        val single = done { repository.splitIntoPages(source.path, folder.newFolder("single").path) }
        assertGone(File(single[0]))
        assertGone(File(single[2]))
        assertEquals("the page itself is whole", 5, places(File(single[1])).size)
        assertTrue(places(File(single[2]), "page3 picture").isNotEmpty())

        val ranges = done { repository.splitPdf(source.path, folder.newFolder("ranges").path, listOf("1", "2-3")) }
        assertGone(File(ranges[0]))
        assertEquals(5, places(File(ranges[1])).size)
        assertTrue(places(File(ranges[1]), "page1").isEmpty())
    }

    @Test
    fun `merging chosen pages leaves the others behind`() {
        val one = make("one") { button(action("ResetForm", PdfName.Fields, PdfArray(listOf(field, keptField)))) }
        val two = folder.newFile("two.pdf")
        PdfDocument(PdfWriter(two)).use { document ->
            PdfCanvas(document.addNewPage()).beginText().setFontAndSize(PdfFontFactory.createFont(), 9f)
                .showText("the second document").endText()
        }
        fun merged(name: String, vararg parts: PdfPageSelection): File = out(name).also { new ->
            done { repository.mergePdfsWithSelection(parts.toList(), new.path) }
        }

        val some = merged("some.pdf", PdfPageSelection(one.path, listOf(1, 3)), PdfPageSelection(two.path, null))
        assertGone(some)
        listOf("page1 text", "page3 picture", "the second document").forEach {
            assertTrue(it, places(some, it).isNotEmpty())
        }

        // Taken from the same document in two goes.
        val twice = merged("twice.pdf", PdfPageSelection(one.path, listOf(3)), PdfPageSelection(one.path, listOf(1)))
        assertGone(twice)

        // Left out once and taken once, it is meant to be there.
        val taken = merged("taken.pdf", PdfPageSelection(one.path, listOf(1)), PdfPageSelection(one.path, listOf(2)))
        assertTrue(places(taken).isNotEmpty())
        val whole = merged("whole.pdf", PdfPageSelection(one.path, listOf(1)), PdfPageSelection(one.path, null))
        assertTrue(places(whole).isNotEmpty())
    }

    @Test
    fun `a file that would hold parts of a page left out is deleted`() {
        val source = make()
        val copy = source.copyTo(out("copy.pdf"))
        PdfDocument(PdfReader(source)).use { document ->
            val failure = runCatching { PageSelection(document).requireOnly(listOf(1, 3), copy) }
            assertTrue(failure.isFailure)
        }
        assertFalse(copy.exists())
        assertTrue(source.exists())
    }

    @Test
    fun `the same page taken from a copy of the document is not a mistake`() {
        val one = make("one")
        val two = make("two")
        PdfDocument(PdfReader(one)).use { first ->
            PdfDocument(PdfReader(two)).use { second ->
                val parts = listOf(PageSelection(first) to listOf(1), PageSelection(second) to listOf(1, 2, 3))
                val new = out()
                two.copyTo(new)

                PageSelection.requireOnly(parts, new)

                assertTrue(new.exists())
            }
        }
    }

    @Test
    fun `the document it was taken from is as before`() {
        val source = make { button(action("ResetForm", PdfName.Fields, PdfArray(listOf(field, keptField)))) }
        PdfDocument(PdfReader(source)).use { document ->
            val page = document.getPage(1).pdfObject
            val before = page.toString() + page.getAsDictionary(PdfName.Resources)

            PageSelection(document).copying(listOf(1)) {
                assertNull(page.getAsDictionary(PdfName.Resources).getAsDictionary(PdfName.XObject).get(PdfName("Im2")))
            }

            assertEquals(before, page.toString() + page.getAsDictionary(PdfName.Resources))
        }
    }

    private companion object {
        const val WORD = "ZEBRAWORD"
    }
}

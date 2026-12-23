package com.rejowan.pdfreaderpro.util

import org.junit.rules.Timeout
import android.content.Context
import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream

class SafeWriteTest {

    // A loop fails here instead of running on until memory or patience is gone.
    @get:Rule
    val timeLimit: Timeout = Timeout.seconds(30)

    @get:Rule
    val folder = TemporaryFolder()

    private val context = mockk<Context>(relaxed = true)
    private val uri = mockk<Uri>()
    private lateinit var source: File
    private lateinit var target: File

    /** How many of the next writes to the destination break off part way. */
    private var failingWrites = 0

    @Before
    fun setup() {
        source = folder.newFile("source.pdf").apply { writeText("%PDF-1.4 the new contents") }
        target = folder.newFile("target.pdf").apply { writeText("%PDF-1.4 what was there") }
        every { context.cacheDir } returns folder.newFolder("cache")
    }

    private fun destination(file: File) {
        every { context.contentResolver.openInputStream(uri) } answers {
            ByteArrayInputStream(file.readBytes())
        }
        every { context.contentResolver.openOutputStream(uri) } answers { open(file) }
        every { context.contentResolver.openOutputStream(uri, any()) } answers { open(file) }
    }

    private fun open(file: File): OutputStream {
        val stream = file.outputStream()
        if (failingWrites == 0) return stream
        failingWrites--
        return object : FilterOutputStream(stream) {
            override fun write(b: ByteArray, off: Int, len: Int) {
                out.write(b, off, len / 2)
                throw IOException("no room")
            }
        }
    }

    private fun save(from: File) = SafeWrite.toUri(context, uri) { out ->
        from.inputStream().use { it.copyTo(out) }
    }

    @Test
    fun `a document saved onto its own file keeps its contents`() {
        destination(source)

        save(source)

        assertEquals("%PDF-1.4 the new contents", source.readText())
    }

    @Test
    fun `a different file is replaced`() {
        destination(target)

        save(source)

        assertEquals("%PDF-1.4 the new contents", target.readText())
    }

    @Test
    fun `a write that breaks off part way leaves the destination as it was`() {
        destination(target)
        failingWrites = 1

        val outcome = runCatching { save(source) }

        assertTrue(outcome.isFailure)
        assertEquals("%PDF-1.4 what was there", target.readText())
        assertEquals("%PDF-1.4 the new contents", source.readText())
    }

    @Test
    fun `a destination whose contents cannot all be kept is left alone`() {
        destination(target)
        every { context.contentResolver.openInputStream(uri) } answers {
            object : java.io.InputStream() {
                private var given = false
                override fun read(): Int = -1
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (given) throw IOException("connection lost")
                    given = true
                    b[off] = 'x'.code.toByte()
                    return 1
                }
            }
        }
        every { context.getString(any()) } returns "nothing was changed"

        val outcome = runCatching { save(source) }

        assertEquals("nothing was changed", outcome.exceptionOrNull()?.message)
        assertEquals("%PDF-1.4 what was there", target.readText())
    }

    private fun saveKeepingIn(folder: () -> File) =
        SafeWrite.toUri(context, uri, keepIn = folder) { out ->
            source.inputStream().use { it.copyTo(out) }
        }

    @Test
    fun `when the old content cannot be put back it is kept and named`() {
        destination(target)
        failingWrites = 2
        every { context.getString(any(), any()) } answers {
            "kept at " + secondArg<Array<Any>>().single()
        }
        val documents = folder.newFolder("documents")

        val outcome = runCatching { saveKeepingIn { documents } }

        val kept = File(documents, "document (original).pdf")
        assertEquals("%PDF-1.4 what was there", kept.readText())
        assertEquals("kept at ${kept.path}", outcome.exceptionOrNull()?.message)
    }

    @Test
    fun `an old content that cannot be moved is left where it is`() {
        destination(target)
        failingWrites = 2
        every { context.getString(any(), any()) } answers {
            "kept at " + secondArg<Array<Any>>().single()
        }

        val outcome = runCatching { saveKeepingIn { error("no storage") } }

        val kept = (outcome.exceptionOrNull() as OriginalKeptException).backup
        assertEquals("%PDF-1.4 what was there", kept.readText())
        assertEquals("kept at ${kept.path}", outcome.exceptionOrNull()?.message)
    }

    @Test
    fun `a destination that refuses wt is still written to`() {
        destination(target)
        every { context.contentResolver.openOutputStream(uri, "wt") } throws
            IllegalArgumentException("Unsupported mode")

        save(source)

        assertEquals("%PDF-1.4 the new contents", target.readText())
    }

    /** A storage app that refuses "wt" and, with "w", keeps what it does not write over. */
    private fun keepsItsTail(file: File) {
        every { context.contentResolver.openOutputStream(uri, "wt") } throws
            IllegalArgumentException("Unsupported mode")
        every { context.contentResolver.openOutputStream(uri, "w") } answers {
            object : OutputStream() {
                private val written = java.io.ByteArrayOutputStream()
                override fun write(b: Int) = written.write(b)
                override fun close() {
                    val new = written.toByteArray()
                    val old = file.readBytes()
                    file.writeBytes(new + old.drop(new.size).toByteArray())
                }
            }
        }
    }

    @Test
    fun `a shorter save that leaves the old end behind is undone and reported`() {
        val old = "%PDF-1.4 a much longer document than the one saved over it"
        target.writeText(old)
        destination(target)
        keepsItsTail(target)
        every { context.getString(any()) } returns "not saved correctly"

        val outcome = runCatching { save(source) }

        assertEquals("not saved correctly", outcome.exceptionOrNull()?.message)
        assertEquals(old, target.readText())
    }

    @Test
    fun `a save that cannot be read back is not reported as done`() {
        destination(target)
        keepsItsTail(target)
        var reads = 0
        every { context.contentResolver.openInputStream(uri) } answers {
            if (reads++ > 0) throw IOException("gone")
            ByteArrayInputStream(target.readBytes())
        }
        val documents = folder.newFolder("documents")

        val outcome = runCatching { saveKeepingIn { documents } }

        // It may have arrived, so it stays, and what was there before is kept beside it.
        val kept = (outcome.exceptionOrNull() as OriginalKeptException).backup
        assertEquals(documents, kept.parentFile)
        assertEquals("%PDF-1.4 what was there", kept.readText())
    }

    @Test
    fun `no working files are left behind`() {
        destination(target)

        save(source)

        assertEquals(emptyList<String>(), context.cacheDir.list()!!.toList())
    }

    private fun withSync(
        sync: (java.io.FileDescriptor) -> Unit,
        regular: Boolean = true,
        block: () -> Unit
    ) {
        val (before, wasRegular) = Durable.sync to Durable.isRegularFile
        Durable.sync = sync
        Durable.isRegularFile = { regular }
        try {
            block()
        } finally {
            Durable.sync = before
            Durable.isRegularFile = wasRegular
        }
    }

    @Test
    fun `the new content is flushed to the storage before the old one is let go`() {
        destination(target)
        val storedAtFlush = mutableListOf<String>()

        withSync({ storedAtFlush += target.readText() }) { save(source) }

        assertEquals(listOf("%PDF-1.4 the new contents"), storedAtFlush)
    }

    @Test
    fun `a flush that fails puts back what was there`() {
        destination(target)
        var flushes = 0
        var failed = false

        withSync({ if (flushes++ == 0) throw java.io.SyncFailedException("card gone") }) {
            failed = runCatching { save(source) }.isFailure
        }

        assertTrue(failed)
        assertEquals("%PDF-1.4 what was there", target.readText())
    }

    @Test
    fun `where nothing can be flushed or read back the old content is kept`() {
        destination(target)
        var reads = 0
        every { context.contentResolver.openInputStream(uri) } answers {
            if (reads++ > 0) throw IOException("cannot be read back")
            ByteArrayInputStream(target.readBytes())
        }
        val keepIn = folder.newFolder("kept")
        var outcome: Result<Unit>? = null

        withSync({ throw java.io.SyncFailedException("a pipe") }, regular = false) {
            outcome = runCatching {
                SafeWrite.toUri(context, uri, keepIn = { keepIn }) { out ->
                    source.inputStream().use { it.copyTo(out) }
                }
            }
        }

        val failure = outcome?.exceptionOrNull() as OriginalKeptException
        assertEquals("%PDF-1.4 what was there", failure.backup.readText())
    }
}

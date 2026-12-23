package com.rejowan.pdfreaderpro.util

import org.junit.rules.Timeout
import org.junit.Rule
import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import io.mockk.verify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File

class FileOperationsTest {

    // A loop fails here instead of running on until memory or patience is gone.
    @get:Rule
    val timeLimit: Timeout = Timeout.seconds(30)

    private lateinit var context: Context
    private lateinit var contentResolver: ContentResolver
    private lateinit var tempDir: File

    @Before
    fun setup() {
        // Create a temporary directory for testing
        tempDir = File(System.getProperty("java.io.tmpdir"), "file_ops_test_${System.currentTimeMillis()}")
        tempDir.mkdirs()

        contentResolver = mockk(relaxed = true)
        context = mockk(relaxed = true)
        every { context.contentResolver } returns contentResolver
        every { context.cacheDir } returns tempDir
    }

    @After
    fun teardown() {
        // Clean up temporary directory
        tempDir.deleteRecursively()
    }

    // region isContentUri Tests
    @Test
    fun `isContentUri returns true for content scheme`() {
        val uri = mockk<Uri>()
        every { uri.scheme } returns "content"

        assertTrue(FileOperations.isContentUri(uri))
    }

    @Test
    fun `isContentUri returns false for file scheme`() {
        val uri = mockk<Uri>()
        every { uri.scheme } returns "file"

        assertFalse(FileOperations.isContentUri(uri))
    }

    @Test
    fun `isContentUri returns false for null scheme`() {
        val uri = mockk<Uri>()
        every { uri.scheme } returns null

        assertFalse(FileOperations.isContentUri(uri))
    }

    @Test
    fun `isContentUri returns false for http scheme`() {
        val uri = mockk<Uri>()
        every { uri.scheme } returns "http"

        assertFalse(FileOperations.isContentUri(uri))
    }
    // endregion

    // region resolveUriToPath Tests
    @Test
    fun `resolveUriToPath returns path for file scheme`() {
        val uri = mockk<Uri>()
        every { uri.scheme } returns "file"
        every { uri.path } returns "/storage/test.pdf"

        val result = FileOperations.resolveUriToPath(context, uri)

        assertEquals("/storage/test.pdf", result)
    }

    @Test
    fun `resolveUriToPath returns null for unknown scheme`() {
        val uri = mockk<Uri>()
        every { uri.scheme } returns "http"

        val result = FileOperations.resolveUriToPath(context, uri)

        assertNull(result)
    }

    @Test
    fun `resolveUriToPath returns null for null scheme`() {
        val uri = mockk<Uri>()
        every { uri.scheme } returns null

        val result = FileOperations.resolveUriToPath(context, uri)

        assertNull(result)
    }
    // endregion

    // region getFileNameFromUri Tests
    @Test
    fun `getFileNameFromUri returns last path segment for file scheme`() {
        val uri = mockk<Uri>()
        every { uri.scheme } returns "file"
        every { uri.lastPathSegment } returns "document.pdf"

        val result = FileOperations.getFileNameFromUri(context, uri)

        assertEquals("document.pdf", result)
    }

    @Test
    fun `getFileNameFromUri returns null for unknown scheme`() {
        val uri = mockk<Uri>()
        every { uri.scheme } returns "http"

        val result = FileOperations.getFileNameFromUri(context, uri)

        assertNull(result)
    }

    @Test
    fun `getFileNameFromUri queries content resolver for content scheme`() {
        val uri = mockk<Uri>()
        every { uri.scheme } returns "content"

        val cursor = mockk<Cursor>(relaxed = true)
        every { cursor.moveToFirst() } returns true
        every { cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME) } returns 0
        every { cursor.getString(0) } returns "test_document.pdf"

        every { contentResolver.query(uri, null, null, null, null) } returns cursor

        val result = FileOperations.getFileNameFromUri(context, uri)

        assertEquals("test_document.pdf", result)
    }

    @Test
    fun `getFileNameFromUri returns null when cursor is null`() {
        val uri = mockk<Uri>()
        every { uri.scheme } returns "content"
        every { contentResolver.query(uri, null, null, null, null) } returns null

        val result = FileOperations.getFileNameFromUri(context, uri)

        assertNull(result)
    }

    @Test
    fun `getFileNameFromUri returns null when cursor is empty`() {
        val uri = mockk<Uri>()
        every { uri.scheme } returns "content"

        val cursor = mockk<Cursor>(relaxed = true)
        every { cursor.moveToFirst() } returns false

        every { contentResolver.query(uri, null, null, null, null) } returns cursor

        val result = FileOperations.getFileNameFromUri(context, uri)

        assertNull(result)
    }
    // endregion

    // region fileExists Tests
    @Test
    fun `fileExists returns true for existing file`() {
        val testFile = File(tempDir, "existing_file.pdf")
        testFile.createNewFile()

        assertTrue(FileOperations.fileExists(testFile.absolutePath))
    }

    @Test
    fun `fileExists returns false for non-existing file`() {
        assertFalse(FileOperations.fileExists("/nonexistent/path/file.pdf"))
    }

    @Test
    fun `fileExists returns false for empty path`() {
        assertFalse(FileOperations.fileExists(""))
    }

    @Test
    fun `fileExists returns true for existing directory`() {
        assertTrue(FileOperations.fileExists(tempDir.absolutePath))
    }
    // endregion

    // region getFileSize Tests
    @Test
    fun `getFileSize returns correct size for file`() {
        val testFile = File(tempDir, "test_file.pdf")
        testFile.writeText("Hello, World!") // 13 bytes

        val size = FileOperations.getFileSize(testFile.absolutePath)

        assertEquals(13L, size)
    }

    @Test
    fun `getFileSize returns 0 for non-existing file`() {
        val size = FileOperations.getFileSize("/nonexistent/file.pdf")

        assertEquals(0L, size)
    }

    @Test
    fun `getFileSize returns size for empty path`() {
        // File("").length() returns the size of the current directory or 0
        // depending on the OS. The implementation catches exceptions and returns 0.
        val size = FileOperations.getFileSize("")

        // Just verify it doesn't throw and returns a non-negative value
        assertTrue(size >= 0L)
    }

    @Test
    fun `getFileSize returns 0 for empty file`() {
        val testFile = File(tempDir, "empty_file.pdf")
        testFile.createNewFile()

        val size = FileOperations.getFileSize(testFile.absolutePath)

        assertEquals(0L, size)
    }

    @Test
    fun `getFileSize returns correct size for large content`() {
        val testFile = File(tempDir, "large_file.pdf")
        val content = "A".repeat(10000)
        testFile.writeText(content)

        val size = FileOperations.getFileSize(testFile.absolutePath)

        assertEquals(10000L, size)
    }
    // endregion

    // region deleteFile Tests
    @Test
    fun `deleteFile returns true and deletes existing file`() {
        val testFile = File(tempDir, "to_delete.pdf")
        testFile.createNewFile()

        assertTrue(testFile.exists())

        val result = FileOperations.deleteFile(testFile.absolutePath)

        assertTrue(result)
        assertFalse(testFile.exists())
    }

    @Test
    fun `deleteFile returns false for non-existing file`() {
        val result = FileOperations.deleteFile("/nonexistent/file.pdf")

        assertFalse(result)
    }

    @Test
    fun `deleteFile returns false for empty path`() {
        val result = FileOperations.deleteFile("")

        assertFalse(result)
    }
    // endregion

    // region renameFile Tests
    @Test
    fun `renameFile renames file successfully`() {
        val testFile = File(tempDir, "old_name.pdf")
        testFile.createNewFile()

        val result = FileOperations.renameFile(testFile.absolutePath, "new_name")

        assertNotNull(result)
        assertFalse(testFile.exists())
        assertTrue(File(tempDir, "new_name.pdf").exists())
    }

    @Test
    fun `renameFile adds pdf extension if missing`() {
        val testFile = File(tempDir, "original.pdf")
        testFile.createNewFile()

        val result = FileOperations.renameFile(testFile.absolutePath, "renamed")

        assertNotNull(result)
        assertTrue(File(tempDir, "renamed.pdf").exists())
    }

    @Test
    fun `renameFile preserves pdf extension if provided`() {
        val testFile = File(tempDir, "original.pdf")
        testFile.createNewFile()

        val result = FileOperations.renameFile(testFile.absolutePath, "renamed.pdf")

        assertNotNull(result)
        assertTrue(File(tempDir, "renamed.pdf").exists())
    }

    @Test
    fun `renameFile returns null for non-existing file`() {
        val result = FileOperations.renameFile("/nonexistent/file.pdf", "new_name")

        assertNull(result)
    }

    @Test
    fun `renameFile returns null when target already exists`() {
        val originalFile = File(tempDir, "original.pdf")
        val targetFile = File(tempDir, "target.pdf")
        originalFile.createNewFile()
        targetFile.createNewFile()

        val result = FileOperations.renameFile(originalFile.absolutePath, "target")

        assertNull(result)
        assertTrue(originalFile.exists()) // Original file should still exist
    }

    @Test
    fun `renameFile handles uppercase PDF extension`() {
        val testFile = File(tempDir, "original.pdf")
        testFile.createNewFile()

        val result = FileOperations.renameFile(testFile.absolutePath, "renamed.PDF")

        assertNotNull(result)
        assertTrue(File(tempDir, "renamed.PDF").exists())
    }
    // endregion

    // region cleanupOldCachedPdfs Tests
    @Test
    fun `cleanupOldCachedPdfs handles non-existent cache directory`() {
        // Should not throw exception
        FileOperations.cleanupOldCachedPdfs(context)
    }

    @Test
    fun `cleanupOldCachedPdfs creates cache directory structure`() {
        val sharedPdfDir = File(tempDir, "shared_pdfs")
        assertFalse(sharedPdfDir.exists())

        // Method should handle gracefully
        FileOperations.cleanupOldCachedPdfs(context)
    }
    // endregion

    // region Edge Cases
    @Test
    fun `deleteFile handles file with special characters in name`() {
        val testFile = File(tempDir, "file with spaces.pdf")
        testFile.createNewFile()

        val result = FileOperations.deleteFile(testFile.absolutePath)

        assertTrue(result)
        assertFalse(testFile.exists())
    }

    @Test
    fun `renameFile handles names with special characters`() {
        val testFile = File(tempDir, "original.pdf")
        testFile.createNewFile()

        val result = FileOperations.renameFile(testFile.absolutePath, "file-with-dashes_and_underscores")

        assertNotNull(result)
        assertTrue(File(tempDir, "file-with-dashes_and_underscores.pdf").exists())
    }

    @Test
    fun `getFileSize handles file with content and newlines`() {
        val testFile = File(tempDir, "multiline.pdf")
        testFile.writeText("Line 1\nLine 2\nLine 3")

        val size = FileOperations.getFileSize(testFile.absolutePath)

        assertTrue(size > 0)
    }
    // endregion

    // region copyContentUriToCache Tests
    @Test
    fun `copyContentUriToCache returns null when input stream is null`() {
        val uri = mockk<Uri>()
        every { contentResolver.openInputStream(uri) } returns null

        val result = FileOperations.copyContentUriToCache(context, uri)

        assertNull(result)
    }
    // endregion

    /** A content uri whose stream yields [content] and whose display name is [name]. */
    private fun contentUri(name: String, content: String): Uri {
        val uri = mockk<Uri>()
        every { uri.scheme } returns "content"
        every { contentResolver.openInputStream(uri) } answers {
            ByteArrayInputStream(content.toByteArray())
        }
        val cursor = mockk<Cursor>(relaxed = true)
        every { cursor.moveToFirst() } returns true
        every { cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME) } returns 0
        every { cursor.getString(0) } returns name
        every { contentResolver.query(uri, null, null, null, null) } returns cursor
        return uri
    }

    private fun cachedPdfs() =
        File(tempDir, "shared_pdfs").listFiles()?.filter { it.name.endsWith(".pdf") }.orEmpty()

    @Test
    fun `copying a shared document keeps its name and its contents`() {
        val uri = contentUri("report.pdf", "%PDF-1.4 report")

        val path = FileOperations.copyContentUriToCache(context, uri)!!

        assertEquals("report.pdf", FileOperations.displayName(path))
        assertEquals("%PDF-1.4 report", File(path).readText())
    }

    @Test
    fun `the name given by the sender never becomes part of the path`() {
        val names = listOf(
            "../../outside.pdf", "..\\..\\outside.pdf", "/data/local/outside.pdf", "..", "",
            "line\nbreak.pdf", "a".repeat(400) + ".pdf"
        )
        val shared = File(tempDir, "shared_pdfs").canonicalFile

        names.forEachIndexed { index, name ->
            val path = FileOperations.copyContentUriToCache(context, contentUri(name, "document $index"))
            assertNotNull("not copied: $name", path)
            assertEquals(name, shared, File(path!!).canonicalFile.parentFile)
            val shown = FileOperations.displayName(path)
            assertTrue(shown, shown.isNotBlank() && shown.length <= 200)
            assertFalse(shown, shown.any { it == '/' || it == '\\' || it.isISOControl() })
        }
    }

    @Test
    fun `a copy made by an earlier version is used again for the same document`() {
        // Highlights are stored against the path, so it must not change under them.
        val earlier = File(tempDir, "shared_pdfs/report.pdf").apply {
            parentFile!!.mkdirs()
            writeText("%PDF-1.4 report")
        }

        val path = FileOperations.copyContentUriToCache(context, contentUri("report.pdf", "%PDF-1.4 report"))

        assertEquals(earlier.canonicalPath, File(path!!).canonicalPath)
    }

    @Test
    fun `receiving a document again keeps it from being cleared out`() {
        val uri = contentUri("report.pdf", "%PDF-1.4 report")
        val path = FileOperations.copyContentUriToCache(context, uri)!!
        File(path).setLastModified(System.currentTimeMillis() - 60L * 24 * 60 * 60 * 1000)

        FileOperations.copyContentUriToCache(context, uri)
        FileOperations.cleanupOldCachedPdfs(context)

        assertTrue(File(path).exists())
        assertEquals("report.pdf", FileOperations.displayName(path))
    }

    @Test
    fun `a path inside the app's own data is not used in place`() {
        val data = File(tempDir, "data").apply { mkdirs() }
        every { context.applicationInfo } returns
            android.content.pm.ApplicationInfo().also { it.dataDir = data.absolutePath }
        val private = File(data, "settings").apply { writeText("private") }

        val path = FileOperations.resolveUriToPath(context, uriBackedBy(private.absolutePath))!!

        assertTrue(path.contains("shared_pdfs"))
    }

    @Test
    fun `opening the same document twice reuses the copy already made`() {
        // The check is on content, not name, so reopening from a chat app does not
        // pile up identical copies in the cache.
        val uri = contentUri("report.pdf", "%PDF-1.4 report")

        val first = FileOperations.copyContentUriToCache(context, uri)
        val second = FileOperations.copyContentUriToCache(context, uri)

        assertEquals(first, second)
        assertEquals(1, cachedPdfs().size)
    }

    @Test
    fun `two documents with the same name are kept apart`() {
        val first = FileOperations.copyContentUriToCache(context, contentUri("report.pdf", "%PDF-1.4 one"))!!

        val second = FileOperations.copyContentUriToCache(context, contentUri("report.pdf", "%PDF-1.4 two"))!!

        assertNotEquals(first, second)
        assertEquals("%PDF-1.4 one", File(first).readText())
        assertEquals("%PDF-1.4 two", File(second).readText())
    }

    @Test
    fun `a document with no name still gets copied`() {
        val uri = mockk<Uri>()
        every { uri.scheme } returns "content"
        every { contentResolver.query(uri, null, null, null, null) } returns null
        every { contentResolver.openInputStream(uri) } answers {
            ByteArrayInputStream("%PDF-1.4 nameless".toByteArray())
        }

        val path = FileOperations.copyContentUriToCache(context, uri)!!

        assertEquals("%PDF-1.4 nameless", File(path).readText())
    }

    // region Resolving a document to a path
    // Which branch this takes decides whether the user can save changes back into
    // their own file or only into a copy, so both are pinned down.

    /** Makes MediaStore report [path] as the file behind the uri. */
    private fun uriBackedBy(path: String?): Uri {
        val uri = contentUri("report.pdf", "%PDF-1.4 report")
        val cursor = mockk<Cursor>(relaxed = true)
        every { cursor.moveToFirst() } returns true
        every { cursor.getColumnIndex(android.provider.MediaStore.MediaColumns.DATA) } returns 0
        every { cursor.getString(0) } returns path
        every {
            contentResolver.query(uri, any<Array<String>>(), null, null, null)
        } returns cursor
        return uri
    }

    @Test
    fun `a document with a readable path of its own is used in place`() {
        val real = File(tempDir, "on-disk.pdf").apply { writeText("%PDF-1.4 real") }
        val uri = uriBackedBy(real.absolutePath)

        assertEquals(real.absolutePath, FileOperations.resolveUriToPath(context, uri))
    }

    @Test
    fun `a document with no path of its own is copied instead`() {
        val uri = uriBackedBy(null)

        val path = FileOperations.resolveUriToPath(context, uri)!!

        assertTrue(path.contains("shared_pdfs"))
    }

    @Test
    fun `a path that is not there is not trusted, and a copy is made`() {
        val uri = uriBackedBy("/storage/emulated/0/gone.pdf")

        val path = FileOperations.resolveUriToPath(context, uri)!!

        assertTrue(path.contains("shared_pdfs"))
    }

    @Test
    fun `a provider that rejects the path column falls back to a copy`() {
        val uri = contentUri("report.pdf", "%PDF-1.4 report")
        every {
            contentResolver.query(uri, any<Array<String>>(), null, null, null)
        } throws IllegalArgumentException("column not supported")

        val path = FileOperations.resolveUriToPath(context, uri)!!

        assertTrue(path.contains("shared_pdfs"))
    }
    // endregion

    @Test
    fun `a name from elsewhere is reduced to a plain file name`() {
        assertEquals("c.pdf", FileOperations.cleanName("../a/b/c.pdf"))
        assertEquals("c.pdf", FileOperations.cleanName("a\\b\\c.pdf"))
        assertEquals("ab.pdf", FileOperations.cleanName("a\u0000b.pdf"))
        assertEquals("document.pdf", FileOperations.cleanName(".."))
        assertEquals("document.pdf", FileOperations.cleanName(null))
        val long = FileOperations.cleanName("a".repeat(400) + ".pdf")
        assertTrue(long.length <= 200 && long.endsWith(".pdf"))
    }

    // region Clearing out old copies
    @Test
    fun `a copy older than the cutoff is cleared out`() {
        val uri = contentUri("ancient.pdf", "%PDF-1.4 ancient")
        val cached = File(FileOperations.copyContentUriToCache(context, uri)!!)
        val twoMonths = System.currentTimeMillis() - 60L * 24 * 60 * 60 * 1000
        cached.setLastModified(twoMonths)

        FileOperations.cleanupOldCachedPdfs(context)

        assertFalse(cached.exists())
    }

    @Test
    fun `a copy from today is left alone`() {
        val uri = contentUri("recent.pdf", "%PDF-1.4 recent")
        val cached = File(FileOperations.copyContentUriToCache(context, uri)!!)

        FileOperations.cleanupOldCachedPdfs(context)

        assertTrue(cached.exists())
    }

    @Test
    fun `clearing out only touches copies past the cutoff`() {
        val old = File(FileOperations.copyContentUriToCache(context, contentUri("old.pdf", "old"))!!)
        val new = File(FileOperations.copyContentUriToCache(context, contentUri("new.pdf", "new"))!!)
        old.setLastModified(System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000)

        FileOperations.cleanupOldCachedPdfs(context)

        assertFalse(old.exists())
        assertTrue(new.exists())
    }
    // endregion

    // region Sharing
    // The share sheet is handed a content uri from the app's provider, never a
    // file path, since another app cannot read the app's own storage.

    private fun expectProviderUris() {
        mockkStatic(FileProvider::class)
        every { FileProvider.getUriForFile(any(), any(), any()) } returns mockk(relaxed = true)
        every { context.packageName } returns "com.rejowan.pdfreaderpro"
    }

    @Test
    fun `sharing a document opens the share sheet`() {
        expectProviderUris()
        val document = File(tempDir, "share-me.pdf").apply { writeText("%PDF-1.4") }

        FileOperations.sharePdf(context, document.absolutePath)

        verify { context.startActivity(any()) }
        unmockkStatic(FileProvider::class)
    }

    @Test
    fun `sharing a document that is not there opens nothing`() {
        expectProviderUris()

        FileOperations.sharePdf(context, File(tempDir, "gone.pdf").absolutePath)

        verify(exactly = 0) { context.startActivity(any()) }
        unmockkStatic(FileProvider::class)
    }

    @Test
    fun `sharing several documents opens the share sheet once`() {
        expectProviderUris()
        val first = File(tempDir, "one.pdf").apply { writeText("%PDF-1.4") }
        val second = File(tempDir, "two.pdf").apply { writeText("%PDF-1.4") }

        FileOperations.shareMultiplePdfs(context, listOf(first.absolutePath, second.absolutePath))

        verify(exactly = 1) { context.startActivity(any()) }
        verify(exactly = 2) { FileProvider.getUriForFile(any(), any(), any()) }
        unmockkStatic(FileProvider::class)
    }

    @Test
    fun `documents that are not there are left out of a multiple share`() {
        expectProviderUris()
        val real = File(tempDir, "real.pdf").apply { writeText("%PDF-1.4") }

        FileOperations.shareMultiplePdfs(
            context,
            listOf(real.absolutePath, File(tempDir, "gone.pdf").absolutePath)
        )

        verify(exactly = 1) { FileProvider.getUriForFile(any(), any(), any()) }
        verify(exactly = 1) { context.startActivity(any()) }
        unmockkStatic(FileProvider::class)
    }

    @Test
    fun `sharing nothing that exists opens nothing`() {
        expectProviderUris()

        FileOperations.shareMultiplePdfs(context, listOf(File(tempDir, "gone.pdf").absolutePath))

        verify(exactly = 0) { context.startActivity(any()) }
        unmockkStatic(FileProvider::class)
    }

    @Test
    fun `a provider that refuses a file does not take the app down`() {
        // Sharing something outside the paths the provider is configured for
        // throws, and the user should get nothing rather than a crash.
        mockkStatic(FileProvider::class)
        every { context.packageName } returns "com.rejowan.pdfreaderpro"
        every {
            FileProvider.getUriForFile(any(), any(), any())
        } throws IllegalArgumentException("not a configured path")
        val document = File(tempDir, "outside.pdf").apply { writeText("%PDF-1.4") }

        FileOperations.sharePdf(context, document.absolutePath)

        verify(exactly = 0) { context.startActivity(any()) }
        unmockkStatic(FileProvider::class)
    }
    // endregion

    // region replaceFile
    @Test
    fun `replaceFile puts the new bytes in place and removes the source`() = kotlinx.coroutines.test.runTest {
        val dir = createTempDir()
        val target = File(dir, "doc.pdf").apply { writeText("original") }
        val source = File(dir, "doc.tmp").apply { writeText("compressed") }

        FileOperations.replaceFile(context, source, target)

        assertEquals("compressed", target.readText())
        assertFalse(source.exists())
        assertFalse(File(dir, "doc.pdf.replacing").exists())
        dir.deleteRecursively()
    }

    @Test
    fun `replaceFile leaves the original alone when the new file cannot be read`() = kotlinx.coroutines.test.runTest {
        val dir = createTempDir()
        val target = File(dir, "doc.pdf").apply { writeText("original") }
        val missing = File(dir, "gone.tmp")

        val failure = runCatching { FileOperations.replaceFile(context, missing, target) }

        assertTrue(failure.isFailure)
        assertEquals("original", target.readText())
        dir.deleteRecursively()
    }

    @Test
    fun `the fallback copy replaces the original and leaves no backup`() {
        val dir = createTempDir()
        val target = File(dir, "doc.pdf").apply { writeText("original") }
        val staging = File(dir, "doc.pdf.replacing").apply { writeText("new") }

        FileOperations.copyOverKeepingBackup(staging, target)

        assertEquals("new", target.readText())
        assertFalse(File(dir, "doc (original).pdf").exists())
        dir.deleteRecursively()
    }

    @Test
    fun `the fallback copy keeps the original when the copy fails`() {
        val dir = createTempDir()
        val target = File(dir, "doc.pdf").apply { writeText("original") }

        val failure = runCatching { FileOperations.copyOverKeepingBackup(File(dir, "gone"), target) }

        assertTrue(failure.isFailure)
        assertEquals("original", target.readText())
        assertFalse(File(dir, "doc (original).pdf").exists())
        dir.deleteRecursively()
    }

    /** Copies, except that every write onto [target] breaks off half way. */
    private fun failingOnto(target: File): (File, File) -> Unit = { from, to ->
        if (to == target) {
            to.writeText("half")
            throw java.io.IOException("disk full")
        }
        from.copyTo(to, overwrite = true)
    }

    @Test
    fun `an original that cannot be put back is kept and named`() {
        val dir = createTempDir()
        val target = File(dir, "doc.pdf").apply { writeText("original") }
        val staging = File(dir, "doc.pdf.replacing").apply { writeText("new") }

        val failure = runCatching {
            FileOperations.copyOverKeepingBackup(staging, target, failingOnto(target))
        }.exceptionOrNull()

        val kept = (failure as OriginalKeptException).backup
        assertEquals("original", kept.readText())
        assertEquals("doc (original).pdf", kept.name)
        dir.deleteRecursively()
    }

    @Test
    fun `a copy kept by an earlier failure is never written over`() {
        val dir = createTempDir()
        val target = File(dir, "doc.pdf").apply { writeText("damaged") }
        val earlier = File(dir, "doc (original).pdf").apply { writeText("the good one") }
        val staging = File(dir, "doc.pdf.replacing").apply { writeText("new") }

        runCatching {
            FileOperations.copyOverKeepingBackup(staging, target, failingOnto(target))
        }

        assertEquals("the good one", earlier.readText())
        assertEquals("damaged", File(dir, "doc (original 2).pdf").readText())
        dir.deleteRecursively()
    }

    private fun createTempDir(): File =
        java.nio.file.Files.createTempDirectory("replace-file-test").toFile()
    // endregion
}

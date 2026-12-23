package com.rejowan.pdfreaderpro.data

import org.junit.rules.Timeout
import org.junit.Rule
import com.rejowan.pdfreaderpro.data.local.PasswordStorage
import com.rejowan.pdfreaderpro.data.local.database.dao.AnnotationDao
import com.rejowan.pdfreaderpro.data.local.database.dao.BookmarkDao
import com.rejowan.pdfreaderpro.data.local.database.dao.FilePreferenceDao
import com.rejowan.pdfreaderpro.data.local.database.dao.SignatureDao
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Test

class DocumentDataTest {

    // A loop fails here instead of running on until memory or patience is gone.
    @get:Rule
    val timeLimit: Timeout = Timeout.seconds(30)

    private val bookmarks = mockk<BookmarkDao>(relaxed = true)
    private val annotations = mockk<AnnotationDao>(relaxed = true)
    private val signatures = mockk<SignatureDao>(relaxed = true)
    private val preferences = mockk<FilePreferenceDao>(relaxed = true)
    private val passwords = mockk<PasswordStorage>(relaxed = true)
    private val data = DocumentData(bookmarks, annotations, signatures, preferences, passwords)

    @Test
    fun `bookmarks, highlights, signatures and settings follow a rename`() = runTest {
        data.move("/a.pdf", "/b.pdf")

        coVerify {
            bookmarks.updatePath("/a.pdf", "/b.pdf")
            annotations.updatePath("/a.pdf", "/b.pdf")
            signatures.updatePath("/a.pdf", "/b.pdf")
            preferences.updatePath("/a.pdf", "/b.pdf")
        }
    }

    @Test
    fun `a saved password follows a rename`() = runTest {
        coEvery { passwords.getPassword("/a.pdf") } returns "secret"

        data.move("/a.pdf", "/b.pdf")

        coVerify {
            passwords.savePassword("/b.pdf", "secret")
            passwords.removePassword("/a.pdf")
        }
    }
}

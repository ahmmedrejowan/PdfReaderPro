package com.rejowan.pdfreaderpro.util

import android.content.Context
import com.rejowan.pdfreaderpro.R
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.io.IOException

class ReplaceFailureMessageTest {

    private val context = mockk<Context>()

    @Test
    fun `the message says where a kept original is`() {
        val backup = File("folder", "doc (original).pdf")
        every {
            context.getString(R.string.error_original_kept, backup.path)
        } returns "kept there"

        val message = context.replaceFailureMessage(OriginalKeptException(backup, IOException()))

        assertEquals("kept there", message)
    }

    @Test
    fun `any other failure has the general message`() {
        every { context.getString(R.string.error_failed_replace_original) } returns "failed"

        assertEquals("failed", context.replaceFailureMessage(IOException()))
    }
}

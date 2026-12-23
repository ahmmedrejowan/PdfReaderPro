package com.rejowan.pdfreaderpro.util

import android.content.Context
import com.rejowan.pdfreaderpro.domain.repository.PdfToolsRepository
import java.io.File
import java.io.IOException

/**
 * Replaces [original] with [written], but only if the new file opens and has [expectedPages]
 * pages. Otherwise [written] is deleted and [original] is left as it was.
 */
suspend fun PdfToolsRepository.replaceOriginal(
    context: Context,
    written: File,
    original: File,
    expectedPages: Int,
    password: String? = null
) {
    val pages = getPageCount(written.path, password).getOrNull()
    if (expectedPages <= 0 || pages != expectedPages) {
        written.delete()
        throw IOException("Expected $expectedPages pages in the new file, found $pages")
    }
    FileOperations.replaceFile(context, written, original)
}

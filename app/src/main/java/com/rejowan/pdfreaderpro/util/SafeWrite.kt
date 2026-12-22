package com.rejowan.pdfreaderpro.util

import android.content.Context
import android.net.Uri
import com.rejowan.pdfreaderpro.R
import com.itextpdf.kernel.pdf.PdfDocument
import com.itextpdf.kernel.pdf.PdfReader
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** Writes a document to a destination the user picked, which may be the document itself. */
object SafeWrite {

    /**
     * [produce] writes the new content, which is completed in a working file before the
     * destination is touched, and [check] may reject it there. If writing the destination
     * then fails, what it held before is put back.
     */
    fun toUri(
        context: Context,
        uri: Uri,
        check: (File) -> Unit = {},
        produce: (OutputStream) -> Unit
    ) {
        val staged = File.createTempFile("save_", ".tmp", context.cacheDir)
        val previous = File.createTempFile("previous_", ".tmp", context.cacheDir)
        try {
            staged.outputStream().use(produce)
            if (staged.length() == 0L) throw IOException("There was nothing to save")
            check(staged)

            // A destination that cannot be opened has nothing to keep. One that opens
            // but cannot be read to the end holds something that could not be put
            // back, so that failure ends the save before anything is touched.
            val existing = runCatching { context.contentResolver.openInputStream(uri) }
                .onFailure { Timber.d(it, "Nothing to read at the destination") }
                .getOrNull()
            existing?.use { input ->
                try {
                    previous.outputStream().use { input.copyTo(it) }
                } catch (e: IOException) {
                    throw IOException(context.getString(R.string.error_destination_unreadable), e)
                }
            }

            try {
                write(context, uri, staged)
            } catch (e: Exception) {
                if (previous.length() > 0) {
                    runCatching { write(context, uri, previous) }
                        .onFailure { Timber.e(it, "Could not restore the destination") }
                }
                throw e
            }
        } finally {
            staged.delete()
            previous.delete()
        }
    }

    /** Fails unless [file] opens as a PDF. */
    fun requireReadablePdf(file: File) {
        PdfDocument(PdfReader(file)).use { document ->
            if (document.numberOfPages < 1) throw IOException("The new document has no pages")
        }
    }

    private fun write(context: Context, uri: Uri, from: File) {
        // "wt" empties the destination first; plain "w" may leave the end of a longer file.
        context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
            from.inputStream().use { it.copyTo(output) }
        } ?: throw IOException("Could not open the destination file")
    }
}

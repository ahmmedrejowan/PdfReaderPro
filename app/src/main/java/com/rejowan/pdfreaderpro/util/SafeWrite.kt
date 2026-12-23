package com.rejowan.pdfreaderpro.util

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import com.rejowan.pdfreaderpro.R
import com.itextpdf.kernel.pdf.PdfDocument
import com.itextpdf.kernel.pdf.PdfReader
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.SyncFailedException

/** Writes a document to a destination the user picked, which may be the document itself. */
object SafeWrite {

    /**
     * [produce] writes the new content, which is completed in a working file before the
     * destination is touched, and [check] may reject it there. If writing the destination
     * then fails, what it held before is put back. If that fails too, the old content is
     * moved to [keepIn] and [OriginalKeptException] says where it is.
     */
    fun toUri(
        context: Context,
        uri: Uri,
        check: (File) -> Unit = {},
        keepIn: () -> File = ::keptFolder,
        produce: (OutputStream) -> Unit
    ) {
        val staged = File.createTempFile("save_", ".tmp", context.cacheDir)
        val previous = File.createTempFile("previous_", ".tmp", context.cacheDir)
        var onlyCopyLeft = false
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
            } catch (e: SaveUncheckedException) {
                // The write may well be good, so it is not undone. What was there
                // before is kept, because nobody has seen that the new content arrived.
                if (previous.length() == 0L) throw e
                onlyCopyLeft = true
                val kept = moveWherePeopleCanReachIt(context, uri, previous, keepIn)
                throw OriginalKeptException(
                    kept, e, context.getString(R.string.error_unchecked_original_kept, kept.path)
                )
            } catch (e: Exception) {
                if (previous.length() > 0) {
                    try {
                        write(context, uri, previous)
                    } catch (restoring: Exception) {
                        e.addSuppressed(restoring)
                        onlyCopyLeft = true
                        val kept = moveWherePeopleCanReachIt(context, uri, previous, keepIn)
                        throw OriginalKeptException(
                            kept, e, context.getString(R.string.error_original_kept, kept.path)
                        )
                    }
                }
                throw e
            }
        } finally {
            staged.delete()
            if (!onlyCopyLeft) previous.delete()
        }
    }

    /** Fails unless [file] opens as a PDF. */
    fun requireReadablePdf(file: File) {
        PdfDocument(PdfReader(file)).use { document ->
            if (document.numberOfPages < 1) throw IOException("The new document has no pages")
        }
    }

    private fun write(context: Context, uri: Uri, from: File) {
        // "wt" empties the destination first. Some storage apps refuse that mode, and
        // for them plain "w" is used, cutting off anything left of a longer file.
        val resolver = context.contentResolver
        var plain = false
        val stream = try {
            resolver.openOutputStream(uri, "wt")
        } catch (e: Exception) {
            Timber.d(e, "The destination cannot be opened with wt")
            plain = true
            resolver.openOutputStream(uri, "w")
        } ?: throw IOException("Could not open the destination file")
        var flushed = false
        stream.use { output ->
            from.inputStream().use { it.copyTo(output) }
            if (output is FileOutputStream) {
                if (plain) runCatching { output.channel.truncate(output.channel.position()) }
                flushed = flush(output)
            }
        }
        // With "w" some storage apps keep the end of a longer file, and a PDF is read
        // from its end. So what is there now is compared with what was written.
        // The same where the destination could not be flushed to its storage.
        if (plain || !flushed) requireSameAsWritten(context, uri, from)
    }

    /**
     * Waits until the storage holds what was written. False where that cannot be asked
     * for. A file that fails to flush has not been saved, so that error is passed on.
     */
    private fun flush(output: FileOutputStream): Boolean = try {
        Durable.sync(output.fd)
        true
    } catch (e: SyncFailedException) {
        if (Durable.isRegularFile(output.fd)) throw e
        Timber.d(e, "The destination cannot be flushed")
        false
    }

    private fun requireSameAsWritten(context: Context, uri: Uri, written: File) {
        val same = try {
            val there = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Nothing to read back")
            there.buffered().use { saved ->
                written.inputStream().buffered().use { wanted -> sameBytes(saved, wanted) }
            }
        } catch (e: Exception) {
            throw SaveUncheckedException(context.getString(R.string.error_save_unchecked), e)
        }
        if (!same) throw IOException(context.getString(R.string.error_save_differs))
    }

    private fun sameBytes(first: InputStream, second: InputStream): Boolean {
        while (true) {
            val byte = first.read()
            if (byte != second.read()) return false
            if (byte == -1) return true
        }
    }

    private class SaveUncheckedException(message: String, cause: Throwable) :
        IOException(message, cause)

    /** The old content of [uri], moved out of the cache. Left in place if it cannot be. */
    private fun moveWherePeopleCanReachIt(
        context: Context,
        uri: Uri,
        previous: File,
        keepIn: () -> File
    ): File = runCatching {
        val folder = keepIn().apply { mkdirs() }
        val name = runCatching {
            context.contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
        val kept = FileOperations.freeOriginalName(
            folder, File(name ?: "document").nameWithoutExtension
        )
        Durable.copy(previous, kept)
        previous.delete()
        kept
    }.getOrElse {
        Timber.e(it, "Could not move the old content out of the cache")
        previous
    }

    private fun keptFolder() = File(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
        "PdfReaderPro"
    )
}

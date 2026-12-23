package com.rejowan.pdfreaderpro.util

import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream

/**
 * Writes that reach the storage itself, not only memory, so that an original may be
 * replaced or deleted afterwards without a pulled card or lost power taking both.
 */
object Durable {

    /** Swapped out by tests. */
    internal var sync: (FileDescriptor) -> Unit = { it.sync() }

    /** False for a pipe or a socket, which some storage apps hand out and which cannot be flushed. */
    internal var isRegularFile: (FileDescriptor) -> Boolean = { descriptor ->
        runCatching { OsConstants.S_ISREG(Os.fstat(descriptor).st_mode) }.getOrDefault(true)
    }

    /** Copies [from] over [to] and returns only once the bytes are stored. */
    fun copy(from: File, to: File) {
        from.inputStream().use { input ->
            FileOutputStream(to).use { output ->
                input.copyTo(output)
                sync(output.fd)
            }
        }
    }

    /** [bytes] written to [to] and stored. */
    fun write(bytes: ByteArray, to: File) {
        FileOutputStream(to).use { output ->
            output.write(bytes)
            sync(output.fd)
        }
    }
}

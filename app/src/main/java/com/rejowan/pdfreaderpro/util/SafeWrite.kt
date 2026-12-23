package com.rejowan.pdfreaderpro.util

import android.content.Context
import android.net.Uri
import java.io.IOException
import java.io.OutputStream

/** Writes a document to a destination the user picked. */
object SafeWrite {

    fun toUri(context: Context, uri: Uri, produce: (OutputStream) -> Unit) {
        context.contentResolver.openOutputStream(uri)?.use(produce)
            ?: throw IOException("Could not open the destination file")
    }
}

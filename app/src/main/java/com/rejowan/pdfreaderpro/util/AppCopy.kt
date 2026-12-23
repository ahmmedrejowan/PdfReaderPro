package com.rejowan.pdfreaderpro.util

import android.content.Context
import java.io.File

/**
 * Whether [path] is a copy the app made of a document it was handed. Writing over
 * one changes nothing the user can see.
 */
fun Context.isAppCopy(path: String?): Boolean = path != null &&
    listOfNotNull(cacheDir, filesDir).any {
        it.path.isNotEmpty() && path.startsWith(it.path + File.separator)
    }

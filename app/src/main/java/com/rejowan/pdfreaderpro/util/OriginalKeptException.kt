package com.rejowan.pdfreaderpro.util

import java.io.File
import java.io.IOException

/** Replacing a document failed and it could not be put back: [backup] holds the original. */
class OriginalKeptException(
    val backup: File,
    cause: Throwable,
    message: String = "The original was kept at ${backup.path}"
) : IOException(message, cause)

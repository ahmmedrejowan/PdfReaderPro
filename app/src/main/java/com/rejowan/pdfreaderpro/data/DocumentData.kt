package com.rejowan.pdfreaderpro.data

import com.rejowan.pdfreaderpro.data.local.PasswordStorage
import com.rejowan.pdfreaderpro.data.local.database.dao.AnnotationDao
import com.rejowan.pdfreaderpro.data.local.database.dao.BookmarkDao
import com.rejowan.pdfreaderpro.data.local.database.dao.FilePreferenceDao
import com.rejowan.pdfreaderpro.data.local.database.dao.SignatureDao

/** What the app keeps about a document under its path, apart from favourites and recents. */
class DocumentData(
    private val bookmarkDao: BookmarkDao,
    private val annotationDao: AnnotationDao,
    private val signatureDao: SignatureDao,
    private val filePreferenceDao: FilePreferenceDao,
    private val passwordStorage: PasswordStorage
) {
    /** Carries it over when the document is renamed. */
    suspend fun move(oldPath: String, newPath: String) {
    }
}

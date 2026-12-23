package com.rejowan.pdfreaderpro.util

import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest

object FileOperations {

    private const val SHARED_PDF_CACHE_DIR = "shared_pdfs"
    private const val MAX_CACHE_AGE_MS = 14 * 24 * 60 * 60 * 1000L // 14 days

    /**
     * Copies a content URI to the app's cache directory.
     * Uses MD5 verification to avoid duplicating identical files.
     * Returns the local file path, or null if copy failed.
     */
    fun copyContentUriToCache(context: Context, uri: Uri): String? {
        return try {
            val fileName = getFileNameFromUri(context, uri) ?: "shared_${System.currentTimeMillis()}.pdf"
            val cacheDir = File(context.cacheDir, SHARED_PDF_CACHE_DIR).apply { mkdirs() }
            val destFile = File(cacheDir, fileName)
            val tempFile = File(cacheDir, "temp_${System.currentTimeMillis()}.pdf")

            // Copy to temp file first
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return null

            val newFileMd5 = calculateMd5(tempFile)

            // Check if existing file with same name has same MD5
            if (destFile.exists()) {
                val existingMd5 = calculateMd5(destFile)
                if (existingMd5 == newFileMd5) {
                    // Same file, reuse existing
                    tempFile.delete()
                    Timber.d("Reusing existing cached file (MD5 match): ${destFile.absolutePath}")
                    return destFile.absolutePath
                }
            }

            // Different file or doesn't exist - overwrite
            // Not every filesystem lets a rename replace an existing file.
            if (!tempFile.renameTo(destFile)) {
                tempFile.copyTo(destFile, overwrite = true)
                tempFile.delete()
            }
            Timber.d("Cached new file: ${destFile.absolutePath}")
            destFile.absolutePath
        } catch (e: Exception) {
            Timber.e(e, "Error copying content URI to cache")
            null
        }
    }

    /**
     * Calculates MD5 hash of a file.
     */
    private fun calculateMd5(file: File): String {
        val md = MessageDigest.getInstance("MD5")
        FileInputStream(file).use { fis ->
            val buffer = ByteArray(8192)
            var bytesRead: Int
            while (fis.read(buffer).also { bytesRead = it } != -1) {
                md.update(buffer, 0, bytesRead)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Gets the display name of a file from a content URI.
     */
    fun getFileNameFromUri(context: Context, uri: Uri): String? {
        return try {
            when (uri.scheme) {
                "content" -> {
                    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (nameIndex >= 0) cursor.getString(nameIndex) else null
                        } else null
                    }
                }
                "file" -> uri.lastPathSegment
                else -> null
            }
        } catch (e: Exception) {
            Timber.e(e, "Error getting file name from URI")
            null
        }
    }

    /**
     * Cleans up old cached PDFs that are older than MAX_CACHE_AGE_MS.
     */
    fun cleanupOldCachedPdfs(context: Context) {
        try {
            val cacheDir = File(context.cacheDir, SHARED_PDF_CACHE_DIR)
            if (!cacheDir.exists()) return

            val cutoffTime = System.currentTimeMillis() - MAX_CACHE_AGE_MS
            cacheDir.listFiles()?.forEach { file ->
                if (file.lastModified() < cutoffTime) {
                    file.delete()
                    Timber.d("Deleted old cached PDF: ${file.name}")
                }
            }
        } catch (e: Exception) {
            Timber.e(e, "Error cleaning up cached PDFs")
        }
    }

    /**
     * Checks if a URI is a content URI that needs to be copied.
     */
    fun isContentUri(uri: Uri): Boolean {
        return uri.scheme == "content"
    }

    /**
     * Resolves a URI to a file path. For content URIs, copies to cache first.
     * Returns the file path or null if resolution failed.
     */
    fun resolveUriToPath(context: Context, uri: Uri): String? {
        return when (uri.scheme) {
            "file" -> uri.path
            // Prefer the file itself. Copying is only needed when the document
            // lives somewhere we cannot reach directly, and a copy costs the user
            // the ability to save changes back into their own file.
            "content" -> realFilePathFor(context, uri) ?: copyContentUriToCache(context, uri)
            else -> null
        }
    }

    /**
     * The on-disk path behind a content uri, when there is one we can read.
     *
     * MediaStore still reports it for anything in shared storage, and this app holds
     * all-files access, so documents opened from its own list can be used in place
     * rather than duplicated into the cache. Returns null for providers that only
     * offer a stream, which is when a copy is genuinely required.
     */
    private fun realFilePathFor(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(android.provider.MediaStore.MediaColumns.DATA),
                null, null, null
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                val index = cursor.getColumnIndex(android.provider.MediaStore.MediaColumns.DATA)
                if (index < 0) return null
                val path = cursor.getString(index)
                if (path.isNullOrBlank()) return null
                File(path).takeIf { it.isFile && it.canRead() }?.absolutePath
            }
        } catch (e: Exception) {
            // Providers are free to reject this column; falling back to a copy is
            // always correct, just less capable.
            Timber.d(e, "No direct path for %s, will cache instead", uri)
            null
        }
    }

    fun sharePdf(context: Context, filePath: String) {
        try {
            val file = File(filePath)
            if (!file.exists()) {
                Timber.e("File not found: $filePath")
                return
            }

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.provider",
                file
            )

            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            context.startActivity(
                Intent.createChooser(shareIntent, "Share PDF")
            )
        } catch (e: Exception) {
            Timber.e(e, "Error sharing file")
        }
    }

    fun shareMultiplePdfs(context: Context, filePaths: List<String>) {
        try {
            val uris = ArrayList<Uri>()
            filePaths.forEach { filePath ->
                val file = File(filePath)
                if (file.exists()) {
                    val uri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.provider",
                        file
                    )
                    uris.add(uri)
                }
            }

            if (uris.isEmpty()) {
                Timber.e("No valid files to share")
                return
            }

            val shareIntent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "application/pdf"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            context.startActivity(
                Intent.createChooser(shareIntent, "Share ${uris.size} PDFs")
            )
        } catch (e: Exception) {
            Timber.e(e, "Error sharing multiple files")
        }
    }

    /**
     * Renames a file and returns the new file path, or null if rename failed.
     */
    fun renameFile(filePath: String, newName: String): String? {
        return try {
            val file = File(filePath)
            if (!file.exists()) {
                Timber.e("File not found: $filePath")
                return null
            }

            val newFileName = if (newName.endsWith(".pdf", ignoreCase = true)) {
                newName
            } else {
                "$newName.pdf"
            }

            val newFile = File(file.parentFile, newFileName)

            if (newFile.exists()) {
                Timber.e("File with name $newFileName already exists")
                return null
            }

            if (file.renameTo(newFile)) {
                newFile.absolutePath
            } else {
                null
            }
        } catch (e: Exception) {
            Timber.e(e, "Error renaming file")
            null
        }
    }

    fun deleteFile(filePath: String): Boolean {
        return try {
            val file = File(filePath)
            if (!file.exists()) {
                Timber.e("File not found: $filePath")
                return false
            }
            file.delete()
        } catch (e: Exception) {
            Timber.e(e, "Error deleting file")
            false
        }
    }

    fun getFileSize(filePath: String): Long {
        return try {
            File(filePath).length()
        } catch (e: Exception) {
            0L
        }
    }

    /**
     * Replaces [target] with [source], for tools that overwrite the original.
     * The new bytes are written beside the original and renamed over it, so the
     * original is never missing. If the rename is refused, the bytes are copied
     * over it instead, from a backup that restores the original should that
     * copy fail. [source] is removed once it is in place. Runs on the IO
     * dispatcher.
     *
     * @throws java.io.IOException when the replacement could not be written;
     * the original is then left as it was.
     */
    suspend fun replaceFile(context: Context, source: File, target: File) = withContext(Dispatchers.IO) {
        val staging = File(target.parentFile, "${target.name}.replacing")
        try {
            source.copyTo(staging, overwrite = true)
            if (!staging.renameTo(target)) copyOverKeepingBackup(staging, target)
        } finally {
            if (staging.exists()) staging.delete()
        }
        source.delete()
        // Replacing the file drops it from the media index until it is scanned.
        MediaScannerConnection.scanFile(context, arrayOf(target.path), arrayOf("application/pdf"), null)
    }

    /** "name (original).pdf" in [folder], or the next number that is not taken. */
    internal fun freeOriginalName(folder: File?, name: String): File =
        generateSequence(1) { it + 1 }
            .map { number ->
                val suffix = if (number == 1) "original" else "original $number"
                File(folder, "$name ($suffix).pdf")
            }
            .first { !it.exists() }

    /**
     * Copies [from] over [target], putting the original back if the copy fails. If that
     * fails as well, [OriginalKeptException] says where the only good copy now is.
     */
    internal fun copyOverKeepingBackup(
        from: File,
        target: File,
        copy: (File, File) -> Unit = { source, destination ->
            source.copyTo(destination, overwrite = true)
        }
    ) {
        // Never over a copy an earlier failure left: the file beside it may be damaged.
        val backup = freeOriginalName(target.parentFile, target.nameWithoutExtension)
        try {
            copy(target, backup)
        } catch (e: Exception) {
            backup.delete()
            throw e
        }
        try {
            copy(from, target)
        } catch (e: Exception) {
            try {
                copy(backup, target)
            } catch (restoring: Exception) {
                e.addSuppressed(restoring)
                throw OriginalKeptException(backup, e)
            }
            backup.delete()
            throw e
        }
        backup.delete()
    }

    fun fileExists(filePath: String): Boolean {
        return try {
            File(filePath).exists()
        } catch (e: Exception) {
            false
        }
    }
}

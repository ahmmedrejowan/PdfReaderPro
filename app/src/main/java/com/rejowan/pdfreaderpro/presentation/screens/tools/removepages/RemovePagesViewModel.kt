package com.rejowan.pdfreaderpro.presentation.screens.tools.removepages

import com.rejowan.pdfreaderpro.util.isAppCopy
import android.app.Application
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rejowan.pdfreaderpro.domain.repository.PdfToolsRepository
import com.rejowan.pdfreaderpro.util.replaceFailureMessage
import com.rejowan.pdfreaderpro.util.replaceOriginal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.rejowan.pdfreaderpro.R
import timber.log.Timber
import java.io.File

data class PageInfo(
    val pageNumber: Int,
    val thumbnail: Bitmap?,
    val isSelected: Boolean = false  // Selected means marked for removal
)

data class SourceFile(
    val uri: Uri,
    val path: String,
    val name: String,
    val size: Long,
    val pageCount: Int = 0,
    val pages: List<PageInfo> = emptyList()
)

data class RemovePagesState(
    val sourceFile: SourceFile? = null,
    val outputFileName: String = "",
    val overwriteOriginal: Boolean = false,
    val isLoading: Boolean = false,
    val isProcessing: Boolean = false,
    val progress: Float = 0f,
    val error: String? = null,
    val result: RemovePagesResult? = null
)

data class RemovePagesResult(
    val outputPath: String,
    val originalPageCount: Int,
    val newPageCount: Int,
    val removedPages: Int,
    val fileSize: Long
)

class RemovePagesViewModel(
    private val pdfToolsRepository: PdfToolsRepository,
    private val context: Application
) : ViewModel() {

    private val _state = MutableStateFlow(RemovePagesState())
    val state: StateFlow<RemovePagesState> = _state.asStateFlow()

    fun setSourceFile(uri: Uri) {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null) }

            try {
                val path = copyUriToCache(uri)
                if (path != null) {
                    val file = File(path)
                    val pageCount = pdfToolsRepository.getPageCount(path).getOrDefault(0)
                    val pages = generatePageThumbnails(path, pageCount)

                    _state.update {
                        it.copy(
                            sourceFile = SourceFile(
                                uri = uri,
                                path = path,
                                name = getFileNameFromUri(uri) ?: file.name,
                                size = file.length(),
                                pageCount = pageCount,
                                pages = pages
                            ),
                            isLoading = false,
                            error = null,
                            result = null
                        )
                    }

                    // Generate default output name
                    val baseName = file.nameWithoutExtension
                    _state.update { it.copy(outputFileName = "${baseName}_modified") }
                } else {
                    _state.update { it.copy(isLoading = false, error = context.getString(R.string.error_failed_load_pdf)) }
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to set source file")
                _state.update { it.copy(isLoading = false, error = context.getString(R.string.error_failed_load_pdf_with_message, e.message ?: "")) }
            }
        }
    }

    private suspend fun generatePageThumbnails(
        pdfPath: String,
        pageCount: Int
    ): List<PageInfo> = withContext(Dispatchers.IO) {
        val pages = mutableListOf<PageInfo>()
        try {
            val file = File(pdfPath)
            val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(fd)

            for (i in 0 until minOf(pageCount, 100)) { // Thumbnails only, to bound memory
                val page = renderer.openPage(i)

                // Create higher quality thumbnail for readable content
                val thumbnailSize = 500
                val aspectRatio = page.width.toFloat() / page.height.toFloat()
                val width: Int
                val height: Int
                if (aspectRatio > 1) {
                    width = thumbnailSize
                    height = (thumbnailSize / aspectRatio).toInt()
                } else {
                    height = thumbnailSize
                    width = (thumbnailSize * aspectRatio).toInt()
                }

                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()

                pages.add(
                    PageInfo(
                        pageNumber = i + 1,
                        thumbnail = bitmap,
                        isSelected = false
                    )
                )
            }

            renderer.close()
            fd.close()
        } catch (e: Exception) {
            Timber.e(e, "Failed to generate thumbnails")
        }
        // A page without a picture must still be listed, or it is lost from the output.
        for (i in pages.size until pageCount) {
            pages.add(PageInfo(pageNumber = i + 1, thumbnail = null, isSelected = false))
        }
        pages
    }

    fun togglePageSelection(pageNumber: Int) {
        _state.update { current ->
            val updatedPages = current.sourceFile?.pages?.map { page ->
                if (page.pageNumber == pageNumber) {
                    page.copy(isSelected = !page.isSelected)
                } else page
            } ?: emptyList()

            current.copy(
                sourceFile = current.sourceFile?.copy(pages = updatedPages)
            )
        }
    }

    fun selectAllPages() {
        _state.update { current ->
            val updatedPages = current.sourceFile?.pages?.map { page ->
                page.copy(isSelected = true)
            } ?: emptyList()

            current.copy(
                sourceFile = current.sourceFile?.copy(pages = updatedPages)
            )
        }
    }

    fun deselectAllPages() {
        _state.update { current ->
            val updatedPages = current.sourceFile?.pages?.map { page ->
                page.copy(isSelected = false)
            } ?: emptyList()

            current.copy(
                sourceFile = current.sourceFile?.copy(pages = updatedPages)
            )
        }
    }

    fun selectOddPages() {
        _state.update { current ->
            val updatedPages = current.sourceFile?.pages?.map { page ->
                page.copy(isSelected = page.pageNumber % 2 == 1)
            } ?: emptyList()

            current.copy(
                sourceFile = current.sourceFile?.copy(pages = updatedPages)
            )
        }
    }

    fun selectEvenPages() {
        _state.update { current ->
            val updatedPages = current.sourceFile?.pages?.map { page ->
                page.copy(isSelected = page.pageNumber % 2 == 0)
            } ?: emptyList()

            current.copy(
                sourceFile = current.sourceFile?.copy(pages = updatedPages)
            )
        }
    }

    fun selectRange(start: Int, end: Int) {
        _state.update { current ->
            val updatedPages = current.sourceFile?.pages?.map { page ->
                page.copy(isSelected = page.pageNumber in start..end)
            } ?: emptyList()

            current.copy(
                sourceFile = current.sourceFile?.copy(pages = updatedPages)
            )
        }
    }

    fun selectBeforePage(page: Int) {
        _state.update { current ->
            val updatedPages = current.sourceFile?.pages?.map { p ->
                p.copy(isSelected = p.pageNumber < page)
            } ?: emptyList()

            current.copy(
                sourceFile = current.sourceFile?.copy(pages = updatedPages)
            )
        }
    }

    fun selectAfterPage(page: Int) {
        _state.update { current ->
            val updatedPages = current.sourceFile?.pages?.map { p ->
                p.copy(isSelected = p.pageNumber > page)
            } ?: emptyList()

            current.copy(
                sourceFile = current.sourceFile?.copy(pages = updatedPages)
            )
        }
    }

    fun selectFirstN(n: Int) {
        _state.update { current ->
            val updatedPages = current.sourceFile?.pages?.map { page ->
                page.copy(isSelected = page.pageNumber <= n)
            } ?: emptyList()

            current.copy(
                sourceFile = current.sourceFile?.copy(pages = updatedPages)
            )
        }
    }

    fun selectLastN(n: Int) {
        _state.update { current ->
            val totalPages = current.sourceFile?.pageCount ?: 0
            val updatedPages = current.sourceFile?.pages?.map { page ->
                page.copy(isSelected = page.pageNumber > (totalPages - n))
            } ?: emptyList()

            current.copy(
                sourceFile = current.sourceFile?.copy(pages = updatedPages)
            )
        }
    }

    fun setOutputFileName(name: String) {
        _state.update { it.copy(outputFileName = name) }
    }

    fun setOverwriteOriginal(overwrite: Boolean) {
        _state.update { it.copy(overwriteOriginal = overwrite) }
    }

    fun removePages() {
        val currentState = _state.value
        val sourceFile = currentState.sourceFile

        if (sourceFile == null) {
            _state.update { it.copy(error = context.getString(R.string.error_select_pdf_first)) }
            return
        }

        if (currentState.outputFileName.isBlank()) {
            _state.update { it.copy(error = context.getString(R.string.error_enter_output_name)) }
            return
        }

        val pagesToRemove = sourceFile.pages.filter { it.isSelected }.map { it.pageNumber }

        if (pagesToRemove.isEmpty()) {
            _state.update { it.copy(error = context.getString(R.string.error_select_at_least_one_page)) }
            return
        }

        if (pagesToRemove.size >= sourceFile.pageCount) {
            _state.update { it.copy(error = context.getString(R.string.error_cannot_remove_all_pages)) }
            return
        }

        viewModelScope.launch {
            _state.update { it.copy(isProcessing = true, progress = 0f, error = null) }

            val outputPath: String
            val tempPath: String?

            if (currentState.overwriteOriginal && !context.isAppCopy(sourceFile.path)) {
                tempPath = "${context.cacheDir}/removepages_temp_${System.currentTimeMillis()}.pdf"
                outputPath = sourceFile.path
            } else {
                tempPath = null
                val outputDir = getOutputDirectory()
                var path = "$outputDir/${currentState.outputFileName}.pdf"
                var counter = 1
                while (File(path).exists()) {
                    path = "$outputDir/${currentState.outputFileName}_$counter.pdf"
                    counter++
                }
                outputPath = path
            }

            val targetPath = tempPath ?: outputPath

            val result = pdfToolsRepository.removePages(
                inputPath = sourceFile.path,
                outputPath = targetPath,
                pagesToRemove = pagesToRemove,
                onProgress = { progress ->
                    _state.update { it.copy(progress = progress) }
                }
            )

            result.fold(
                onSuccess = {
                    if (tempPath != null) {
                        try {
                            pdfToolsRepository.replaceOriginal(context, File(tempPath), File(outputPath), sourceFile.pageCount - pagesToRemove.size)
                        } catch (e: Exception) {
                            Timber.e(e, "Failed to replace original file")
                            _state.update { it.copy(isProcessing = false, error = context.replaceFailureMessage(e)) }
                            return@launch
                        }
                    }

                    val outputFile = File(outputPath)
                    val newPageCount = pdfToolsRepository.getPageCount(outputPath).getOrDefault(0)
                    _state.update {
                        it.copy(
                            isProcessing = false,
                            progress = 1f,
                            result = RemovePagesResult(
                                outputPath = outputPath,
                                originalPageCount = sourceFile.pageCount,
                                newPageCount = newPageCount,
                                removedPages = pagesToRemove.size,
                                fileSize = outputFile.length()
                            )
                        )
                    }
                },
                onFailure = { error ->
                    Timber.e(error, "Remove pages failed")
                    tempPath?.let { File(it).delete() }
                    _state.update {
                        it.copy(
                            isProcessing = false,
                            error = error.message ?: context.getString(R.string.error_remove_pages_failed)
                        )
                    }
                }
            )
        }
    }

    fun clearResult() {
        _state.update { it.copy(result = null) }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    fun reset() {
        _state.update { RemovePagesState() }
    }

    private fun getOutputDirectory(): String {
        val documentsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        val pdfToolsDir = File(documentsDir, "PdfReaderPro")
        if (!pdfToolsDir.exists()) {
            pdfToolsDir.mkdirs()
        }
        return pdfToolsDir.absolutePath
    }

    private fun copyUriToCache(uri: Uri): String? {
        return try {
            if (uri.scheme == "file") {
                return uri.path
            }

            val inputStream = context.contentResolver.openInputStream(uri) ?: return null
            val fileName = getFileNameFromUri(uri) ?: "temp_${System.currentTimeMillis()}.pdf"
            val cacheFile = File(context.cacheDir, "removepages_temp/$fileName")
            cacheFile.parentFile?.mkdirs()

            cacheFile.outputStream().use { output ->
                inputStream.copyTo(output)
            }

            cacheFile.absolutePath
        } catch (e: Exception) {
            Timber.e(e, "Failed to copy URI to cache")
            null
        }
    }

    private fun getFileNameFromUri(uri: Uri): String? {
        // A file the reader handed over has no provider to ask.
        if (uri.scheme == "file") return uri.lastPathSegment
        return try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && nameIndex >= 0) {
                    cursor.getString(nameIndex)
                } else null
            }
        } catch (e: Exception) {
            null
        }
    }
}

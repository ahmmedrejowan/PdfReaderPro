package com.rejowan.pdfreaderpro.presentation.screens.tools.split

import com.rejowan.pdfreaderpro.util.FileOperations
import android.app.Application
import android.net.Uri
import android.os.Environment
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rejowan.pdfreaderpro.R
import com.rejowan.pdfreaderpro.domain.repository.PdfToolsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class SplitMode {
    BY_RANGES,      // Split by page ranges (e.g., 1-5, 6-10)
    EVERY_N_PAGES,  // Split every N pages
    INTO_PAGES,     // Split into individual pages
    SPECIFIC_PAGES  // Extract specific pages
}

data class SplitState(
    val sourceFile: SourceFile? = null,
    val splitMode: SplitMode = SplitMode.BY_RANGES,
    val rangesInput: String = "",           // For BY_RANGES: "1-5, 6-10, 11-15"
    val rangesError: String? = null,        // Validation error for ranges
    val everyNPages: Int = 5,               // For EVERY_N_PAGES
    val specificPagesInput: String = "",    // For SPECIFIC_PAGES: "1, 3, 5-8, 12"
    val specificPagesError: String? = null, // Validation error for specific pages
    val outputPrefix: String = "",
    val isProcessing: Boolean = false,
    val progress: Float = 0f,
    val error: String? = null,
    val result: SplitResult? = null
)

data class SourceFile(
    val uri: Uri?,
    val path: String,
    val name: String,
    val size: Long,
    val pageCount: Int
)

data class SplitResult(
    val outputDir: String,
    val createdFiles: List<String>,
    val totalPages: Int
)

class SplitViewModel(
    private val pdfToolsRepository: PdfToolsRepository,
    private val context: Application
) : ViewModel() {

    private val _state = MutableStateFlow(SplitState())
    val state: StateFlow<SplitState> = _state.asStateFlow()

    init {
        generateDefaultPrefix()
    }

    private fun generateDefaultPrefix() {
        val dateFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
        val timestamp = dateFormat.format(Date())
        _state.update { it.copy(outputPrefix = "split_$timestamp") }
    }

    fun setSourceFile(uri: Uri) {
        viewModelScope.launch {
            try {
                val tempPath = copyUriToCache(uri)
                if (tempPath != null) {
                    val file = File(tempPath)
                    val pageCount = pdfToolsRepository.getPageCount(tempPath).getOrDefault(0)
                    val sourceFile = SourceFile(
                        uri = uri,
                        path = tempPath,
                        name = getFileNameFromUri(uri) ?: file.name,
                        size = file.length(),
                        pageCount = pageCount
                    )
                    _state.update {
                        it.copy(
                            sourceFile = sourceFile,
                            error = null
                        )
                    }
                    // Auto-generate ranges based on page count
                    generateDefaultRanges(pageCount)
                } else {
                    _state.update { it.copy(error = context.getString(R.string.error_failed_load_file)) }
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to set source file")
                _state.update { it.copy(error = e.message ?: context.getString(R.string.error_failed_load_file)) }
            }
        }
    }

    private fun generateDefaultRanges(pageCount: Int) {
        // Generate sensible default ranges
        val ranges = when {
            pageCount <= 5 -> "1-$pageCount"
            pageCount <= 10 -> "1-${pageCount / 2}, ${pageCount / 2 + 1}-$pageCount"
            else -> {
                val mid = pageCount / 2
                "1-$mid, ${mid + 1}-$pageCount"
            }
        }
        _state.update { it.copy(rangesInput = ranges) }
    }

    fun setSplitMode(mode: SplitMode) {
        _state.update { it.copy(splitMode = mode, error = null) }
    }

    fun setRangesInput(input: String) {
        val maxPages = _state.value.sourceFile?.pageCount ?: 0
        val error = validateRangesInput(input, maxPages)
        _state.update { it.copy(rangesInput = input, rangesError = error, error = null) }
    }

    fun setEveryNPages(n: Int) {
        val maxPages = _state.value.sourceFile?.pageCount ?: 100
        _state.update { it.copy(everyNPages = n.coerceIn(1, maxPages), error = null) }
    }

    fun setSpecificPagesInput(input: String) {
        val maxPages = _state.value.sourceFile?.pageCount ?: 0
        val error = validateSpecificPagesInput(input, maxPages)
        _state.update { it.copy(specificPagesInput = input, specificPagesError = error, error = null) }
    }

    private fun validateRangesInput(input: String, maxPages: Int): String? {
        if (input.isBlank()) return null
        if (maxPages == 0) return null

        val parts = input.split(",").map { it.trim() }.filter { it.isNotBlank() }

        for (part in parts) {
            val rangeParts = part.split("-").map { it.trim() }
            when (rangeParts.size) {
                1 -> {
                    val page = rangeParts[0].toIntOrNull()
                    if (page == null) return context.getString(R.string.error_invalid_format, part)
                    if (page < 1) return context.getString(R.string.error_page_at_least_one)
                    if (page > maxPages) return context.getString(R.string.error_page_exceeds_max, page, maxPages)
                }
                2 -> {
                    val start = rangeParts[0].toIntOrNull()
                    val end = rangeParts[1].toIntOrNull()
                    if (start == null || end == null) return context.getString(R.string.error_invalid_range, part)
                    if (start < 1) return context.getString(R.string.error_start_page_at_least_one)
                    if (end < 1) return context.getString(R.string.error_end_page_at_least_one)
                    if (start > maxPages) return context.getString(R.string.error_start_page_exceeds_max, start, maxPages)
                    if (end > maxPages) return context.getString(R.string.error_end_page_exceeds_max, end, maxPages)
                    if (start > end) return context.getString(R.string.error_start_greater_than_end, part)
                }
                else -> return context.getString(R.string.error_invalid_format, part)
            }
        }
        return null
    }

    private fun validateSpecificPagesInput(input: String, maxPages: Int): String? {
        if (input.isBlank()) return null
        if (maxPages == 0) return null

        val parts = input.split(",").map { it.trim() }.filter { it.isNotBlank() }

        for (part in parts) {
            if (part.contains("-")) {
                val rangeParts = part.split("-").map { it.trim() }
                if (rangeParts.size != 2) return context.getString(R.string.error_invalid_range, part)
                val start = rangeParts[0].toIntOrNull()
                val end = rangeParts[1].toIntOrNull()
                if (start == null || end == null) return context.getString(R.string.error_invalid_range, part)
                if (start < 1) return context.getString(R.string.error_start_page_at_least_one)
                if (end < 1) return context.getString(R.string.error_end_page_at_least_one)
                if (start > maxPages) return context.getString(R.string.error_page_exceeds_max, start, maxPages)
                if (end > maxPages) return context.getString(R.string.error_page_exceeds_max, end, maxPages)
                if (start > end) return context.getString(R.string.error_start_greater_than_end, part)
            } else {
                val page = part.toIntOrNull()
                if (page == null) return context.getString(R.string.error_invalid_page, part)
                if (page < 1) return context.getString(R.string.error_page_at_least_one)
                if (page > maxPages) return context.getString(R.string.error_page_exceeds_max, page, maxPages)
            }
        }
        return null
    }


    fun setOutputPrefix(prefix: String) {
        _state.update { it.copy(outputPrefix = prefix) }
    }

    fun split() {
        val currentState = _state.value
        val sourceFile = currentState.sourceFile

        if (sourceFile == null) {
            _state.update { it.copy(error = context.getString(R.string.error_no_pdf_selected)) }
            return
        }

        if (currentState.outputPrefix.isBlank()) {
            _state.update { it.copy(error = context.getString(R.string.error_enter_output_prefix)) }
            return
        }

        when (currentState.splitMode) {
            SplitMode.BY_RANGES -> {
                if (currentState.rangesInput.isBlank()) {
                    _state.update { it.copy(error = context.getString(R.string.error_enter_page_ranges)) }
                    return
                }
                if (currentState.rangesError != null) {
                    _state.update { it.copy(error = currentState.rangesError) }
                    return
                }
            }
            SplitMode.SPECIFIC_PAGES -> {
                if (currentState.specificPagesInput.isBlank()) {
                    _state.update { it.copy(error = context.getString(R.string.error_enter_pages_to_extract)) }
                    return
                }
                if (currentState.specificPagesError != null) {
                    _state.update { it.copy(error = currentState.specificPagesError) }
                    return
                }
            }
            else -> { /* No additional validation needed */ }
        }

        viewModelScope.launch {
            _state.update { it.copy(isProcessing = true, progress = 0f, error = null) }

            val outputDir = getOutputDirectory(currentState.outputPrefix)

            val result = when (currentState.splitMode) {
                SplitMode.BY_RANGES -> splitByRanges(sourceFile, outputDir, currentState.rangesInput)
                SplitMode.EVERY_N_PAGES -> splitEveryNPages(sourceFile, outputDir, currentState.everyNPages)
                SplitMode.INTO_PAGES -> splitIntoPages(sourceFile, outputDir)
                SplitMode.SPECIFIC_PAGES -> extractSpecificPages(sourceFile, outputDir, currentState.specificPagesInput)
            }

            result.fold(
                onSuccess = { createdFiles ->
                    _state.update {
                        it.copy(
                            isProcessing = false,
                            progress = 1f,
                            result = SplitResult(
                                outputDir = outputDir,
                                createdFiles = createdFiles,
                                totalPages = createdFiles.size
                            )
                        )
                    }
                },
                onFailure = { error ->
                    Timber.e(error, "Split failed")
                    _state.update {
                        it.copy(
                            isProcessing = false,
                            error = error.message ?: context.getString(R.string.error_split_failed)
                        )
                    }
                }
            )
        }
    }

    private suspend fun splitByRanges(
        sourceFile: SourceFile,
        outputDir: String,
        rangesInput: String
    ): Result<List<String>> {
        val ranges = parseRangesInput(rangesInput)
        if (ranges.isEmpty()) {
            return Result.failure(IllegalArgumentException(context.getString(R.string.error_invalid_page_ranges)))
        }

        return pdfToolsRepository.splitPdf(
            inputPath = sourceFile.path,
            outputDir = outputDir,
            ranges = ranges,
            onProgress = { progress ->
                _state.update { it.copy(progress = progress) }
            }
        )
    }

    private suspend fun splitEveryNPages(
        sourceFile: SourceFile,
        outputDir: String,
        n: Int
    ): Result<List<String>> {
        val pageCount = sourceFile.pageCount
        val ranges = mutableListOf<String>()

        var start = 1
        while (start <= pageCount) {
            val end = minOf(start + n - 1, pageCount)
            ranges.add("$start-$end")
            start = end + 1
        }

        return pdfToolsRepository.splitPdf(
            inputPath = sourceFile.path,
            outputDir = outputDir,
            ranges = ranges,
            onProgress = { progress ->
                _state.update { it.copy(progress = progress) }
            }
        )
    }

    private suspend fun splitIntoPages(
        sourceFile: SourceFile,
        outputDir: String
    ): Result<List<String>> {
        return pdfToolsRepository.splitIntoPages(
            inputPath = sourceFile.path,
            outputDir = outputDir,
            onProgress = { progress ->
                _state.update { it.copy(progress = progress) }
            }
        )
    }

    private suspend fun extractSpecificPages(
        sourceFile: SourceFile,
        outputDir: String,
        pagesInput: String
    ): Result<List<String>> {
        val pages = parseSpecificPagesInput(pagesInput, sourceFile.pageCount)
        if (pages.isEmpty()) {
            return Result.failure(IllegalArgumentException(context.getString(R.string.error_invalid_page_selection)))
        }

        val outputPath = "$outputDir/${_state.value.outputPrefix}_extracted.pdf"
        return pdfToolsRepository.extractPages(
            inputPath = sourceFile.path,
            outputPath = outputPath,
            pages = pages,
            onProgress = { progress ->
                _state.update { it.copy(progress = progress) }
            }
        ).map { listOf(outputPath) }
    }

    private fun parseRangesInput(input: String): List<String> {
        return input
            .split(",")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .filter { range ->
                // Validate range format: "N" or "N-M"
                val parts = range.split("-")
                when (parts.size) {
                    1 -> parts[0].toIntOrNull() != null
                    2 -> parts[0].toIntOrNull() != null && parts[1].toIntOrNull() != null
                    else -> false
                }
            }
    }

    private fun parseSpecificPagesInput(input: String, maxPages: Int): List<Int> {
        val pages = mutableSetOf<Int>()

        input.split(",").forEach { part ->
            val trimmed = part.trim()
            if (trimmed.contains("-")) {
                // Range: "5-8"
                val (start, end) = trimmed.split("-").map { it.trim().toIntOrNull() }
                if (start != null && end != null) {
                    for (i in start..end) {
                        if (i in 1..maxPages) pages.add(i)
                    }
                }
            } else {
                // Single page: "3"
                trimmed.toIntOrNull()?.let { page ->
                    if (page in 1..maxPages) pages.add(page)
                }
            }
        }

        return pages.sorted()
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    fun reset() {
        _state.update { SplitState() }
        generateDefaultPrefix()
    }

    private fun getOutputDirectory(prefix: String): String {
        val documentsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        val pdfToolsDir = File(documentsDir, "PdfReaderPro/split_$prefix")
        if (!pdfToolsDir.exists()) {
            pdfToolsDir.mkdirs()
        }
        return pdfToolsDir.absolutePath
    }

    private fun copyUriToCache(uri: Uri): String? {
        return try {
            // A file the reader handed over is read where it is, as the other
            // tools do. Copying it could also land on itself when it already
            // sits in split_temp, and truncate it.
            if (uri.scheme == "file") {
                return uri.path
            }

            val inputStream = context.contentResolver.openInputStream(uri) ?: return null
            val fileName = getFileNameFromUri(uri) ?: "temp_${System.currentTimeMillis()}.pdf"
            val cacheFile = File(context.cacheDir, "split_temp/${FileOperations.cleanName(fileName)}")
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

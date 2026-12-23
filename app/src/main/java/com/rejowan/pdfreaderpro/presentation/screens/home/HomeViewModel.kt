package com.rejowan.pdfreaderpro.presentation.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rejowan.pdfreaderpro.data.DocumentData
import com.rejowan.pdfreaderpro.domain.model.FolderSortOption
import com.rejowan.pdfreaderpro.domain.model.PdfFile
import com.rejowan.pdfreaderpro.domain.model.PdfFolder
import com.rejowan.pdfreaderpro.domain.model.RecentFile
import com.rejowan.pdfreaderpro.domain.model.SortOption
import com.rejowan.pdfreaderpro.domain.model.ViewMode
import com.rejowan.pdfreaderpro.domain.repository.FavoriteRepository
import com.rejowan.pdfreaderpro.domain.repository.PdfFileRepository
import com.rejowan.pdfreaderpro.domain.repository.PreferencesRepository
import com.rejowan.pdfreaderpro.domain.repository.RecentRepository
import com.rejowan.pdfreaderpro.util.FileOperations
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber

class HomeViewModel(
    private val pdfFileRepository: PdfFileRepository,
    private val recentRepository: RecentRepository,
    private val favoriteRepository: FavoriteRepository,
    private val preferencesRepository: PreferencesRepository,
    private val documentData: DocumentData
) : ViewModel() {

    private val _isLoading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _viewMode = MutableStateFlow(ViewMode.LIST)
    val viewMode: StateFlow<ViewMode> = _viewMode.asStateFlow()

    private val _sortOption = MutableStateFlow(SortOption.NAME_ASC)
    val sortOption: StateFlow<SortOption> = _sortOption.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _folderSortOption = MutableStateFlow(FolderSortOption.NAME_ASC)
    val folderSortOption: StateFlow<FolderSortOption> = _folderSortOption.asStateFlow()

    private val _folderSearchQuery = MutableStateFlow("")
    val folderSearchQuery: StateFlow<String> = _folderSearchQuery.asStateFlow()

    // Multi-selection state
    private val _isSelectionMode = MutableStateFlow(false)
    val isSelectionMode: StateFlow<Boolean> = _isSelectionMode.asStateFlow()

    private val _selectedPaths = MutableStateFlow<Set<String>>(emptySet())
    val selectedPaths: StateFlow<Set<String>> = _selectedPaths.asStateFlow()

    val allFiles: StateFlow<List<PdfFile>> = combine(
        pdfFileRepository.getAllPdfFiles(),
        _sortOption
    ) { files, sort ->
        sortFiles(files, sort)
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val recentFiles: StateFlow<List<RecentFile>> = recentRepository.getRecentFiles()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val favoriteFiles: StateFlow<List<PdfFile>> = favoriteRepository.getFavorites()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val folders: StateFlow<List<PdfFolder>> = combine(
        pdfFileRepository.getPdfFolders(),
        _folderSortOption,
        _folderSearchQuery
    ) { folders, sort, query ->
        val filtered = if (query.isBlank()) folders else folders.filter {
            it.name.contains(query, ignoreCase = true)
        }
        sortFolders(filtered, sort)
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val searchResults: StateFlow<List<PdfFile>> = combine(
        pdfFileRepository.searchPdfs(_searchQuery.value),
        _searchQuery
    ) { results, query ->
        if (query.isBlank()) emptyList() else results
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val showToolsTab: StateFlow<Boolean> = preferencesRepository.preferences
        .map { it.showToolsTab }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    init {
        loadInitialData()
    }

    private fun loadInitialData() {
        viewModelScope.launch {
            try {
                val prefs = preferencesRepository.preferences.first()
                _viewMode.value = prefs.defaultViewMode
                _sortOption.value = prefs.defaultSortOption

                // Clean up missing files from favorites and recent on app start
                favoriteRepository.cleanupMissingFiles()
                recentRepository.cleanupMissingFiles()

                pdfFileRepository.refreshPdfs()
            } catch (e: Exception) {
                Timber.e(e, "Error loading initial data")
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _isRefreshing.value = true
            try {
                // Clean up missing files from favorites and recent
                favoriteRepository.cleanupMissingFiles()
                recentRepository.cleanupMissingFiles()
                // Refresh PDF list
                pdfFileRepository.refreshPdfs()
            } catch (e: Exception) {
                Timber.e(e, "Error refreshing PDFs")
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    /**
     * Silent refresh - updates data without showing loading indicator.
     * Used when app resumes from background.
     */
    fun silentRefresh() {
        viewModelScope.launch {
            try {
                // Clean up missing files from favorites and recent
                favoriteRepository.cleanupMissingFiles()
                recentRepository.cleanupMissingFiles()
                // Refresh PDF list silently
                pdfFileRepository.refreshPdfs()
            } catch (e: Exception) {
                Timber.e(e, "Error during silent refresh")
            }
        }
    }

    fun setViewMode(mode: ViewMode) {
        _viewMode.value = mode
        viewModelScope.launch {
            preferencesRepository.setDefaultViewMode(mode)
        }
    }

    fun setSortOption(option: SortOption) {
        _sortOption.value = option
        viewModelScope.launch {
            preferencesRepository.setDefaultSortOption(option)
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setFolderSortOption(option: FolderSortOption) {
        _folderSortOption.value = option
    }

    fun setFolderSearchQuery(query: String) {
        _folderSearchQuery.value = query
    }

    fun toggleFavorite(pdfFile: PdfFile) {
        viewModelScope.launch {
            favoriteRepository.toggleFavorite(pdfFile)
        }
    }

    fun removeFromRecent(path: String) {
        viewModelScope.launch {
            recentRepository.removeRecent(path)
        }
    }

    fun clearAllRecent() {
        viewModelScope.launch {
            recentRepository.clearAllRecent()
        }
    }

    fun clearAllFavorites() {
        viewModelScope.launch {
            favoriteRepository.clearAllFavorites()
        }
    }

    suspend fun isFavorite(path: String): Boolean {
        return favoriteRepository.isFavorite(path)
    }

    // Multi-selection functions
    fun enterSelectionMode(initialPath: String? = null) {
        _isSelectionMode.value = true
        if (initialPath != null) {
            _selectedPaths.value = setOf(initialPath)
        }
    }

    fun exitSelectionMode() {
        _isSelectionMode.value = false
        _selectedPaths.value = emptySet()
    }

    fun toggleSelection(path: String) {
        _selectedPaths.value = if (path in _selectedPaths.value) {
            _selectedPaths.value - path
        } else {
            _selectedPaths.value + path
        }
        // Exit selection mode if nothing selected
        if (_selectedPaths.value.isEmpty()) {
            _isSelectionMode.value = false
        }
    }

    fun selectAll(paths: List<String>) {
        _selectedPaths.value = paths.toSet()
    }

    fun clearSelection() {
        _selectedPaths.value = emptySet()
        _isSelectionMode.value = false
    }

    fun clearSelectedItems() {
        _selectedPaths.value = emptySet()
        // Keep selection mode active
    }

    fun getSelectedFiles(): List<PdfFile> {
        return allFiles.value.filter { it.path in _selectedPaths.value }
    }

    fun deleteSelectedFiles(onComplete: (Int, Int) -> Unit) {
        viewModelScope.launch {
            val paths = _selectedPaths.value.toList()
            var successCount = 0
            var failCount = 0

            paths.forEach { path ->
                val success = FileOperations.deleteFile(path)
                if (success) {
                    favoriteRepository.removeFavorite(path)
                    recentRepository.removeRecent(path)
                    successCount++
                } else {
                    failCount++
                }
            }

            pdfFileRepository.refreshPdfs()
            exitSelectionMode()
            onComplete(successCount, failCount)
        }
    }

    /**
     * Renames a file and updates the path in favorites and recent databases.
     * Returns true if successful, false otherwise.
     */
    fun renameFile(oldPath: String, newName: String, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch {
            val newPath = FileOperations.renameFile(oldPath, newName)
            if (newPath != null) {
                val newFileName = File(newPath).name
                // Update path in favorites if present
                favoriteRepository.updatePath(oldPath, newPath, newFileName)
                // Update path in recent if present
                recentRepository.updatePath(oldPath, newPath, newFileName)
                documentData.move(oldPath, newPath)
                // Refresh the file list
                pdfFileRepository.refreshPdfs()
                onComplete(true)
            } else {
                onComplete(false)
            }
        }
    }

    /**
     * Cleans up entries in favorites and recent that point to missing files.
     */
    fun cleanupMissingFiles() {
        viewModelScope.launch {
            favoriteRepository.cleanupMissingFiles()
            recentRepository.cleanupMissingFiles()
        }
    }

    /**
     * Deletes a file and removes it from favorites and recent databases.
     */
    fun deleteFile(path: String, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch {
            val success = FileOperations.deleteFile(path)
            if (success) {
                // Remove from favorites if present
                favoriteRepository.removeFavorite(path)
                // Remove from recent if present
                recentRepository.removeRecent(path)
                // Refresh the file list
                pdfFileRepository.refreshPdfs()
                onComplete(true)
            } else {
                onComplete(false)
            }
        }
    }

    private fun sortFiles(files: List<PdfFile>, sortOption: SortOption): List<PdfFile> {
        return when (sortOption) {
            SortOption.NAME_ASC -> files.sortedBy { it.name.lowercase() }
            SortOption.NAME_DESC -> files.sortedByDescending { it.name.lowercase() }
            SortOption.DATE_DESC -> files.sortedByDescending { it.dateModified }
            SortOption.DATE_ASC -> files.sortedBy { it.dateModified }
            SortOption.SIZE_DESC -> files.sortedByDescending { it.size }
            SortOption.SIZE_ASC -> files.sortedBy { it.size }
        }
    }

    private fun sortFolders(folders: List<PdfFolder>, sortOption: FolderSortOption): List<PdfFolder> {
        return when (sortOption) {
            FolderSortOption.NAME_ASC -> folders.sortedBy { it.name.lowercase() }
            FolderSortOption.NAME_DESC -> folders.sortedByDescending { it.name.lowercase() }
            FolderSortOption.COUNT_DESC -> folders.sortedByDescending { it.pdfCount }
            FolderSortOption.COUNT_ASC -> folders.sortedBy { it.pdfCount }
        }
    }
}

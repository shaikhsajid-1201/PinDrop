package com.example.ui

import android.app.Activity
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ads.RewardedAdManager
import com.example.data.MediaStoreSaver
import com.example.data.PinterestExtractor
import com.example.data.PinterestUrlUtils
import com.example.data.local.HistoryRepository
import com.example.data.local.PinDropDatabase
import com.example.data.local.SavedPinEntity
import com.example.data.local.UserPreferences
import com.example.data.local.UserPreferencesRepository
import com.example.model.DropUiState
import com.example.model.MediaVariant
import com.example.model.PinMedia
import com.example.model.QualityTier
import com.example.model.RewardedAdState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class HistoryFilter(val label: String) {
    ALL("All"),
    IMAGE("Images"),
    VIDEO("Videos"),
    GIF("GIFs"),
}

object AppRoutes {
    const val DROP = "drop"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val extractor = PinterestExtractor()
    private val mediaSaver = MediaStoreSaver(application)
    private val database = PinDropDatabase.getInstance(application)
    private val historyRepo = HistoryRepository(database.savedPinDao())
    private val prefsRepo = UserPreferencesRepository(application)
    private val adManager = RewardedAdManager(application)

    private val _urlInput = MutableStateFlow("")
    val urlInput: StateFlow<String> = _urlInput.asStateFlow()

    private val _dropUiState = MutableStateFlow<DropUiState>(DropUiState.Idle)
    val dropUiState: StateFlow<DropUiState> = _dropUiState.asStateFlow()

    val adState: StateFlow<RewardedAdState> = adManager.adState

    private val _historyFilter = MutableStateFlow(HistoryFilter.ALL)
    val historyFilter: StateFlow<HistoryFilter> = _historyFilter.asStateFlow()

    val preferences: StateFlow<UserPreferences> = prefsRepo.preferences.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = UserPreferences(),
    )

    val allHistory: StateFlow<List<SavedPinEntity>> = historyRepo.allSavedPins.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList(),
    )

    val filteredHistory: StateFlow<List<SavedPinEntity>> = combine(
        allHistory,
        _historyFilter,
    ) { items, filter ->
        when (filter) {
            HistoryFilter.ALL -> items
            HistoryFilter.IMAGE -> items.filter { it.mediaType == "IMAGE" }
            HistoryFilter.VIDEO -> items.filter { it.mediaType == "VIDEO" }
            HistoryFilter.GIF -> items.filter { it.mediaType == "GIF" }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList(),
    )

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _pendingNavRoute = MutableStateFlow<String?>(null)
    val pendingNavRoute: StateFlow<String?> = _pendingNavRoute.asStateFlow()

    private val _selectedHistoryItem = MutableStateFlow<SavedPinEntity?>(null)
    val selectedHistoryItem: StateFlow<SavedPinEntity?> = _selectedHistoryItem.asStateFlow()

    fun onUrlChanged(newText: String) {
        _urlInput.value = newText
    }

    fun clearUrl() {
        _urlInput.value = ""
        if (_dropUiState.value is DropUiState.Error || _dropUiState.value is DropUiState.Success) {
            _dropUiState.value = DropUiState.Idle
        }
    }

    fun resetToIdle() {
        _urlInput.value = ""
        _dropUiState.value = DropUiState.Idle
    }

    fun handleIncomingSharedText(sharedText: String) {
        val extracted = PinterestUrlUtils.extractPinterestUrl(sharedText)
        if (extracted != null) {
            _urlInput.value = extracted
            _pendingNavRoute.value = AppRoutes.DROP
            if (preferences.value.autoFetchSharedLinks) {
                fetchPin(extracted)
            } else {
                showSnackbar("Pinterest link received. Tap Fetch Pin to preview.")
            }
        } else {
            showSnackbar("Shared text did not contain a valid Pinterest link.")
        }
    }

    fun consumePendingNavRoute() {
        _pendingNavRoute.value = null
    }

    fun fetchPin(overrideUrl: String? = null) {
        val raw = (overrideUrl ?: _urlInput.value).trim()
        val validUrl = PinterestUrlUtils.extractPinterestUrl(raw)
        if (validUrl == null) {
            _dropUiState.value = DropUiState.Error(
                message = "Please enter a valid pinterest.com or pin.it link.",
                lastUrl = raw,
            )
            return
        }

        _urlInput.value = validUrl
        _dropUiState.value = DropUiState.Fetching(validUrl)
        adManager.initializeAndPreload()

        viewModelScope.launch {
            extractor.extractPin(validUrl)
                .onSuccess { pin ->
                    val preferredVariant = when (preferences.value.defaultQuality) {
                        QualityTier.MEDIUM -> pin.defaultMediumVariant
                        else -> pin.defaultHighVariant
                    }
                    _dropUiState.value = DropUiState.PreviewReady(
                        pin = pin,
                        selectedVariant = preferredVariant,
                    )
                }
                .onFailure { error ->
                    _dropUiState.value = DropUiState.Error(
                        message = error.message
                            ?: "Could not find downloadable media on that link. Make sure the pin is public and try again.",
                        lastUrl = validUrl,
                    )
                }
        }
    }

    fun selectVariant(variant: MediaVariant) {
        val current = _dropUiState.value
        if (current is DropUiState.PreviewReady) {
            _dropUiState.value = current.copy(selectedVariant = variant)
        }
    }

    fun retryLoadAd() {
        adManager.loadAd()
    }

    fun startRewardedDownload(activity: Activity) {
        val current = _dropUiState.value
        val pin: PinMedia
        val variant: MediaVariant
        when (current) {
            is DropUiState.PreviewReady -> {
                pin = current.pin
                variant = current.selectedVariant
            }
            is DropUiState.Error -> {
                if (current.failedPin != null && current.failedVariant != null) {
                    pin = current.failedPin
                    variant = current.failedVariant
                } else {
                    return
                }
            }
            else -> return
        }

        _dropUiState.value = DropUiState.ShowingAd(pin, variant)

        adManager.showRewardedAd(
            activity = activity,
            onRewardEarned = {
                performDownloadAndSave(pin, variant)
            },
            onDismissedWithoutReward = {
                _dropUiState.value = DropUiState.PreviewReady(pin, variant)
                showSnackbar("Watch the full video ad to unlock this download.")
            },
            onUnavailable = { reason ->
                _dropUiState.value = DropUiState.PreviewReady(pin, variant)
                showSnackbar("$reason. Tap Retry Ad to try again.")
            },
        )
    }

    private fun performDownloadAndSave(pin: PinMedia, variant: MediaVariant) {
        _dropUiState.value = DropUiState.Downloading(
            pin = pin,
            selectedVariant = variant,
            progress = com.example.model.DownloadProgress(0L, -1L),
        )

        viewModelScope.launch {
            mediaSaver.downloadAndSave(
                variant = variant,
                mediaType = pin.mediaType,
                pinTitle = pin.title,
                onProgress = { progress ->
                    val current = _dropUiState.value
                    if (current is DropUiState.Downloading) {
                        _dropUiState.value = current.copy(progress = progress)
                    }
                },
            ).onSuccess { saved ->
                val entity = SavedPinEntity(
                    sourceUrl = pin.sourceUrl,
                    title = pin.title,
                    mediaType = pin.mediaType.name,
                    qualityLabel = variant.label,
                    fileName = saved.fileName,
                    mimeType = saved.mimeType,
                    contentUri = saved.contentUri.toString(),
                    thumbnailUrl = pin.thumbnailUrl,
                    fileSizeBytes = saved.fileSizeBytes,
                )
                val id = historyRepo.save(entity)
                _dropUiState.value = DropUiState.Success(
                    pin = pin,
                    selectedVariant = variant,
                    savedItemId = id,
                    contentUri = saved.contentUri.toString(),
                    fileSizeBytes = saved.fileSizeBytes,
                    fileName = saved.fileName,
                )
            }.onFailure { error ->
                _dropUiState.value = DropUiState.Error(
                    message = error.message ?: "Failed to download and save media. Please try again.",
                    lastUrl = pin.sourceUrl,
                    failedPin = pin,
                    failedVariant = variant,
                )
            }
        }
    }

    fun setHistoryFilter(filter: HistoryFilter) {
        _historyFilter.value = filter
    }

    fun selectHistoryItem(item: SavedPinEntity?) {
        _selectedHistoryItem.value = item
    }

    fun deleteHistoryItem(id: Long) {
        viewModelScope.launch {
            historyRepo.deleteById(id)
            if (_selectedHistoryItem.value?.id == id) {
                _selectedHistoryItem.value = null
            }
            showSnackbar("Removed from history.")
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            historyRepo.clearAll()
            _selectedHistoryItem.value = null
            showSnackbar("Local history cleared.")
        }
    }

    fun setDefaultQuality(tier: QualityTier) {
        viewModelScope.launch {
            prefsRepo.setDefaultQuality(tier)
        }
    }

    fun setAutoFetchSharedLinks(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setAutoFetchSharedLinks(enabled)
        }
    }

    fun showSnackbar(message: String) {
        _snackbarMessage.value = message
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }
}

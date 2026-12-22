package com.example.model

enum class MediaType(val label: String) {
    IMAGE("Image"),
    VIDEO("Video"),
    GIF("GIF"),
}

enum class QualityTier(val displayName: String) {
    HIGH("Highest"),
    MEDIUM("Balanced"),
    LOW("Compact"),
}

data class MediaVariant(
    val id: String,
    val label: String,
    val detail: String,
    val qualityTier: QualityTier,
    val downloadUrl: String,
    val mimeType: String,
    val width: Int? = null,
    val height: Int? = null,
)

data class PinMedia(
    val sourceUrl: String,
    val resolvedUrl: String,
    val title: String,
    val author: String?,
    val mediaType: MediaType,
    val thumbnailUrl: String,
    val durationSeconds: Int? = null,
    val variants: List<MediaVariant>,
) {
    val defaultHighVariant: MediaVariant
        get() = variants.firstOrNull { it.qualityTier == QualityTier.HIGH } ?: variants.first()

    val defaultMediumVariant: MediaVariant
        get() = variants.firstOrNull { it.qualityTier == QualityTier.MEDIUM }
            ?: variants.firstOrNull { it.qualityTier == QualityTier.LOW }
            ?: variants.first()
}

data class DownloadProgress(
    val bytesRead: Long,
    val totalBytes: Long,
) {
    val fraction: Float?
        get() = if (totalBytes > 0L) (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null
}

sealed interface RewardedAdState {
    data object Idle : RewardedAdState
    data object Loading : RewardedAdState
    data object Ready : RewardedAdState
    data object Showing : RewardedAdState
    data class Failed(val reason: String) : RewardedAdState
}

sealed interface DropUiState {
    data object Idle : DropUiState
    data class Fetching(val url: String) : DropUiState
    data class PreviewReady(
        val pin: PinMedia,
        val selectedVariant: MediaVariant,
    ) : DropUiState
    data class ShowingAd(
        val pin: PinMedia,
        val selectedVariant: MediaVariant,
    ) : DropUiState
    data class Downloading(
        val pin: PinMedia,
        val selectedVariant: MediaVariant,
        val progress: DownloadProgress,
    ) : DropUiState
    data class Success(
        val pin: PinMedia,
        val selectedVariant: MediaVariant,
        val savedItemId: Long,
        val contentUri: String,
        val fileSizeBytes: Long,
        val fileName: String,
    ) : DropUiState
    data class Error(
        val message: String,
        val lastUrl: String,
        val failedPin: PinMedia? = null,
        val failedVariant: MediaVariant? = null,
    ) : DropUiState
}

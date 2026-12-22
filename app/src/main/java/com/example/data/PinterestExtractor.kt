package com.example.data

import com.example.model.MediaType
import com.example.model.MediaVariant
import com.example.model.PinMedia
import com.example.model.QualityTier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.IOException
import java.util.concurrent.TimeUnit

class PinterestExtractor(
    private val client: OkHttpClient = defaultClient(),
) {
    companion object {
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        private val MP4_URL_REGEX = Regex(
            """https?://v\d*\.pinimg\.com/videos/[^\s"'<>\\]+\.mp4(?:\?[^\s"'<>\\]*)?""",
            RegexOption.IGNORE_CASE,
        )
        private val PINIMG_URL_REGEX = Regex(
            """https?://i\.pinimg\.com/(originals|736x|564x|474x)/[^\s"'<>\\]+\.(jpg|jpeg|png|webp|gif)""",
            RegexOption.IGNORE_CASE,
        )
        private val PINIMG_SIZE_SEGMENT_REGEX = Regex("""/(originals|1200x|736x|564x|474x|236x)/""")

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    suspend fun extractPin(rawUrl: String): Result<PinMedia> = withContext(Dispatchers.IO) {
        val validUrl = PinterestUrlUtils.extractPinterestUrl(rawUrl)
            ?: return@withContext Result.failure(
                IllegalArgumentException("Please enter a valid pinterest.com or pin.it link."),
            )

        try {
            val request = Request.Builder()
                .url(validUrl)
                .header("User-Agent", DESKTOP_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IOException("Could not open that Pinterest link (HTTP ${response.code})."),
                    )
                }

                val resolvedUrl = response.request.url.toString()
                val html = response.body?.string()
                    ?: return@withContext Result.failure(IOException("Received an empty page from Pinterest."))

                val pin = parseHtml(
                    sourceUrl = validUrl,
                    resolvedUrl = resolvedUrl,
                    html = html,
                )

                if (pin != null) {
                    Result.success(pin)
                } else {
                    Result.failure(
                        IllegalStateException(
                            "Could not find downloadable media on that link. Make sure the pin is public and try again.",
                        ),
                    )
                }
            }
        } catch (e: IOException) {
            Result.failure(IOException("Network error while fetching pin. Check your connection and try again.", e))
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Could not read that pin link. Try copying the link again.", e))
        }
    }

    private fun parseHtml(
        sourceUrl: String,
        resolvedUrl: String,
        html: String,
    ): PinMedia? {
        val doc = Jsoup.parse(html, resolvedUrl)

        var title = doc.selectFirst("meta[property=og:title]")?.attr("content")?.trim().orEmpty()
        if (title.isBlank()) title = doc.title().trim()
        title = title.removeSuffix(" | Pinterest").removeSuffix(" - Pinterest").trim()

        var author: String? = null
        var durationSeconds: Int? = null
        val videoCandidates = mutableListOf<MediaVariant>()
        val imageUrls = linkedSetOf<String>()
        var thumbnailUrl: String? = null

        // 1. JSON-LD Schema.org structured metadata
        doc.select("script[type=application/ld+json]").forEach { script ->
            val rawJson = script.data().trim()
            if (rawJson.isNotBlank()) {
                runCatching {
                    val parsed = parseJsonLdBlock(rawJson)
                    if (title.isBlank() && !parsed.title.isNullOrBlank()) title = parsed.title
                    if (author.isNullOrBlank() && !parsed.author.isNullOrBlank()) author = parsed.author
                    if (durationSeconds == null && parsed.durationSeconds != null) durationSeconds = parsed.durationSeconds
                    if (thumbnailUrl.isNullOrBlank() && !parsed.thumbnailUrl.isNullOrBlank()) {
                        thumbnailUrl = parsed.thumbnailUrl
                    }
                    videoCandidates.addAll(parsed.videos)
                    imageUrls.addAll(parsed.images)
                }
            }
        }

        // 2. Embedded Pinterest script state (best source for multiple MP4 / image qualities)
        doc.select("script").forEach { script ->
            val id = script.id()
            val content = script.data()
            if (
                id == "__PWS_DATA__" ||
                id == "__PWS_INITIAL_PROPS__" ||
                id == "initial-state" ||
                content.contains("v1.pinimg.com/videos") ||
                content.contains("\"video_list\"")
            ) {
                val unescaped = content.replace("\\u002F", "/").replace("\\/", "/")
                extractFromEmbeddedState(unescaped, videoCandidates, imageUrls)
                if (durationSeconds == null) {
                    Regex(""""duration"\s*:\s*(\d{3,7})""").find(unescaped)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { ms ->
                        if (ms > 1000L) durationSeconds = (ms / 1000L).toInt()
                    }
                }
            }
        }

        // 3. Open Graph tags
        listOf(
            "meta[property=og:video:secure_url]",
            "meta[property=og:video:url]",
            "meta[property=og:video]",
        ).forEach { selector ->
            val content = doc.selectFirst(selector)?.attr("content")?.trim().orEmpty()
            if (content.startsWith("http") && content.contains(".mp4", ignoreCase = true)) {
                videoCandidates.add(buildVideoVariant(content, width = null, height = null))
            }
        }

        listOf(
            "meta[property=og:image:secure_url]",
            "meta[property=og:image]",
            "meta[name=twitter:image]",
        ).forEach { selector ->
            val content = doc.selectFirst(selector)?.attr("content")?.trim().orEmpty()
            if (content.startsWith("http")) {
                imageUrls.add(content)
                if (thumbnailUrl.isNullOrBlank()) thumbnailUrl = content
            }
        }

        // 4. Raw HTML regex fallback for direct pinimg URLs
        val unescapedHtml = html.replace("\\u002F", "/").replace("\\/", "/")
        if (videoCandidates.isEmpty()) {
            MP4_URL_REGEX.findAll(unescapedHtml).forEach { match ->
                val url = match.value
                if (!url.contains(".m3u8", ignoreCase = true)) {
                    videoCandidates.add(buildVideoVariant(url, width = null, height = null))
                }
            }
        }
        if (imageUrls.isEmpty()) {
            PINIMG_URL_REGEX.findAll(unescapedHtml).forEach { match ->
                imageUrls.add(match.value)
            }
        }

        // Deduplicate & build final variants
        val dedupedVideos = videoCandidates
            .distinctBy { it.downloadUrl }
            .sortedByDescending { videoScore(it) }
            .take(3)
            .mapIndexed { idx, v ->
                when (idx) {
                    0 -> v.copy(
                        id = "video_high",
                        label = "HD MP4",
                        qualityTier = QualityTier.HIGH,
                    )
                    1 -> v.copy(
                        id = "video_medium",
                        label = "SD MP4",
                        qualityTier = QualityTier.MEDIUM,
                    )
                    else -> v.copy(
                        id = "video_low",
                        label = "Compact MP4",
                        qualityTier = QualityTier.LOW,
                    )
                }
            }

        val cleanTitle = title.ifBlank { "Pinterest Pin" }

        if (dedupedVideos.isNotEmpty()) {
            val poster = thumbnailUrl ?: imageUrls.firstOrNull() ?: dedupedVideos.first().downloadUrl
            return PinMedia(
                sourceUrl = sourceUrl,
                resolvedUrl = resolvedUrl,
                title = cleanTitle,
                author = author,
                mediaType = MediaType.VIDEO,
                thumbnailUrl = upgradePinImgIfAvailable(poster) ?: poster,
                durationSeconds = durationSeconds,
                variants = dedupedVideos,
            )
        }

        val bestImage = imageUrls.firstOrNull { it.contains("i.pinimg.com") } ?: imageUrls.firstOrNull()
        if (!bestImage.isNullOrBlank()) {
            val isGif = bestImage.lowercase().contains(".gif")
            val variants = if (isGif) {
                buildGifVariants(bestImage)
            } else {
                buildImageVariants(bestImage)
            }
            val thumb = variants.firstOrNull { it.qualityTier == QualityTier.MEDIUM }?.downloadUrl
                ?: variants.first().downloadUrl
            return PinMedia(
                sourceUrl = sourceUrl,
                resolvedUrl = resolvedUrl,
                title = cleanTitle,
                author = author,
                mediaType = if (isGif) MediaType.GIF else MediaType.IMAGE,
                thumbnailUrl = thumb,
                durationSeconds = null,
                variants = variants,
            )
        }

        return null
    }

    private fun extractFromEmbeddedState(
        jsonText: String,
        videoCandidates: MutableList<MediaVariant>,
        imageUrls: MutableCollection<String>,
    ) {
        // Scan MP4 video URLs directly from Pinterest video_list JSON
        val videoListRegex = Regex(
            """"url"\s*:\s*"(https://v\d*\.pinimg\.com/videos/[^"]+?\.mp4)"(?:[^{}]{0,180}?"width"\s*:\s*(\d+))?(?:[^{}]{0,180}?"height"\s*:\s*(\d+))?""",
        )
        videoListRegex.findAll(jsonText).forEach { match ->
            val url = match.groupValues[1]
            val width = match.groupValues.getOrNull(2)?.toIntOrNull()
            val height = match.groupValues.getOrNull(3)?.toIntOrNull()
            videoCandidates.add(buildVideoVariant(url, width, height))
        }

        if (videoCandidates.isEmpty()) {
            MP4_URL_REGEX.findAll(jsonText).forEach { match ->
                videoCandidates.add(buildVideoVariant(match.value, width = null, height = null))
            }
        }

        // Prefer originals and 736x images
        PINIMG_URL_REGEX.findAll(jsonText)
            .map { it.value }
            .filterNot { it.contains("75x75") || it.contains("140x140") || it.contains("avatars") }
            .sortedByDescending {
                when {
                    it.contains("/originals/") -> 4
                    it.contains("/736x/") -> 3
                    it.contains("/564x/") -> 2
                    else -> 1
                }
            }
            .take(6)
            .forEach { imageUrls.add(it) }
    }

    private fun buildImageVariants(seedUrl: String): List<MediaVariant> {
        val ext = guessImageExtension(seedUrl)
        val mime = when (ext) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            else -> "image/jpeg"
        }

        if (!seedUrl.contains("i.pinimg.com") || !PINIMG_SIZE_SEGMENT_REGEX.containsMatchIn(seedUrl)) {
            return listOf(
                MediaVariant(
                    id = "img_original",
                    label = "Original",
                    detail = ext.uppercase(),
                    qualityTier = QualityTier.HIGH,
                    downloadUrl = seedUrl,
                    mimeType = mime,
                ),
            )
        }

        val originalUrl = seedUrl.replace(PINIMG_SIZE_SEGMENT_REGEX, "/originals/")
        val mediumUrl = seedUrl.replace(PINIMG_SIZE_SEGMENT_REGEX, "/736x/")
        val compactUrl = seedUrl.replace(PINIMG_SIZE_SEGMENT_REGEX, "/474x/")

        // Probe original lightly; fall back to known seed URL if HEAD returns 403/404
        val verifiedHighUrl = if (isReachable(originalUrl)) originalUrl else seedUrl

        return buildList {
            add(
                MediaVariant(
                    id = "img_high",
                    label = if (verifiedHighUrl.contains("/originals/")) "Original" else "High",
                    detail = "Full ${ext.uppercase()}",
                    qualityTier = QualityTier.HIGH,
                    downloadUrl = verifiedHighUrl,
                    mimeType = mime,
                ),
            )
            if (mediumUrl != verifiedHighUrl) {
                add(
                    MediaVariant(
                        id = "img_medium",
                        label = "736p",
                        detail = "Balanced",
                        qualityTier = QualityTier.MEDIUM,
                        downloadUrl = mediumUrl,
                        mimeType = mime,
                    ),
                )
            }
            if (compactUrl != verifiedHighUrl && compactUrl != mediumUrl) {
                add(
                    MediaVariant(
                        id = "img_low",
                        label = "474p",
                        detail = "Compact",
                        qualityTier = QualityTier.LOW,
                        downloadUrl = compactUrl,
                        mimeType = mime,
                    ),
                )
            }
        }
    }

    private fun buildGifVariants(seedUrl: String): List<MediaVariant> {
        val originalUrl = if (PINIMG_SIZE_SEGMENT_REGEX.containsMatchIn(seedUrl)) {
            val candidate = seedUrl.replace(PINIMG_SIZE_SEGMENT_REGEX, "/originals/")
            if (isReachable(candidate)) candidate else seedUrl
        } else {
            seedUrl
        }
        return listOf(
            MediaVariant(
                id = "gif_original",
                label = "Original GIF",
                detail = "Animated",
                qualityTier = QualityTier.HIGH,
                downloadUrl = originalUrl,
                mimeType = "image/gif",
            ),
        )
    }

    private fun buildVideoVariant(url: String, width: Int?, height: Int?): MediaVariant {
        val detail = when {
            width != null && height != null -> "${width}×${height} MP4"
            url.contains("720p", ignoreCase = true) -> "720p MP4"
            url.contains("exp7", ignoreCase = true) -> "HD MP4"
            else -> "MP4 video"
        }
        return MediaVariant(
            id = "video_${url.hashCode()}",
            label = if (url.contains("720p", ignoreCase = true) || (width ?: 0) >= 720) "HD MP4" else "MP4",
            detail = detail,
            qualityTier = QualityTier.HIGH,
            downloadUrl = url,
            mimeType = "video/mp4",
            width = width,
            height = height,
        )
    }

    private fun videoScore(variant: MediaVariant): Int {
        var score = (variant.width ?: 0) * (variant.height ?: 0)
        if (score == 0) {
            score = when {
                variant.downloadUrl.contains("1080p", true) -> 1080_000
                variant.downloadUrl.contains("720p", true) -> 720_000
                variant.downloadUrl.contains("exp7", true) -> 600_000
                variant.downloadUrl.contains("540p", true) -> 540_000
                else -> 360_000
            }
        }
        return score
    }

    private fun upgradePinImgIfAvailable(url: String): String? {
        if (!url.contains("i.pinimg.com") || !PINIMG_SIZE_SEGMENT_REGEX.containsMatchIn(url)) return null
        return url.replace(PINIMG_SIZE_SEGMENT_REGEX, "/736x/")
    }

    private fun guessImageExtension(url: String): String {
        val lower = url.substringBefore('?').lowercase()
        return when {
            lower.endsWith(".png") -> "png"
            lower.endsWith(".webp") -> "webp"
            lower.endsWith(".gif") -> "gif"
            else -> "jpg"
        }
    }

    private fun isReachable(url: String): Boolean {
        return try {
            val req = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", DESKTOP_USER_AGENT)
                .build()
            client.newCall(req).execute().use { it.isSuccessful }
        } catch (_: Exception) {
            false
        }
    }

    private data class JsonLdResult(
        val title: String? = null,
        val author: String? = null,
        val thumbnailUrl: String? = null,
        val durationSeconds: Int? = null,
        val videos: List<MediaVariant> = emptyList(),
        val images: List<String> = emptyList(),
    )

    private fun parseJsonLdBlock(rawJson: String): JsonLdResult {
        val videos = mutableListOf<MediaVariant>()
        val images = mutableListOf<String>()
        var title: String? = null
        var author: String? = null
        var thumbnail: String? = null
        var durationSeconds: Int? = null

        fun inspect(obj: JSONObject) {
            if (title.isNullOrBlank()) {
                title = obj.optString("headline").ifBlank { obj.optString("name") }.ifBlank { null }
            }
            if (author.isNullOrBlank()) {
                val authorObj = obj.optJSONObject("author")
                author = authorObj?.optString("name")?.ifBlank { null }
                    ?: obj.optString("author").ifBlank { null }
            }
            if (thumbnail.isNullOrBlank()) {
                val thumb = obj.opt("thumbnailUrl")
                thumbnail = when (thumb) {
                    is String -> thumb
                    is JSONArray -> thumb.optString(0).ifBlank { null }
                    else -> null
                }
            }
            if (durationSeconds == null) {
                durationSeconds = parseIsoDurationSeconds(obj.optString("duration"))
            }
            val contentUrl = obj.optString("contentUrl")
            if (contentUrl.startsWith("http")) {
                if (contentUrl.contains(".mp4", ignoreCase = true) ||
                    obj.optString("@type").contains("Video", ignoreCase = true)
                ) {
                    videos.add(buildVideoVariant(contentUrl, null, null))
                } else {
                    images.add(contentUrl)
                }
            }
            val imgField = obj.opt("image")
            when (imgField) {
                is String -> if (imgField.startsWith("http")) images.add(imgField)
                is JSONObject -> imgField.optString("url").takeIf { it.startsWith("http") }?.let { images.add(it) }
                is JSONArray -> (0 until imgField.length()).forEach { idx ->
                    val el = imgField.opt(idx)
                    if (el is String && el.startsWith("http")) images.add(el)
                }
            }
        }

        if (rawJson.startsWith("[")) {
            val arr = JSONArray(rawJson)
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { inspect(it) }
            }
        } else if (rawJson.startsWith("{")) {
            inspect(JSONObject(rawJson))
        }

        return JsonLdResult(title, author, thumbnail, durationSeconds, videos, images)
    }

    private fun parseIsoDurationSeconds(iso: String): Int? {
        if (iso.isBlank()) return null
        val regex = Regex("""PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?""", RegexOption.IGNORE_CASE)
        val match = regex.matchEntire(iso.trim()) ?: return null
        val hours = match.groupValues[1].toIntOrNull() ?: 0
        val mins = match.groupValues[2].toIntOrNull() ?: 0
        val secs = match.groupValues[3].toIntOrNull() ?: 0
        val total = hours * 3600 + mins * 60 + secs
        return total.takeIf { it > 0 }
    }
}

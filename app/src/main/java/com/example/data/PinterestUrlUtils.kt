package com.example.data

import java.net.URI

object PinterestUrlUtils {
    private val URL_REGEX = Regex("""https?://[^\s<>"{}|\\^`\[\]]+""", RegexOption.IGNORE_CASE)

    /**
     * Extracts the first valid Pinterest link (pinterest.* or pin.it) from raw input or shared text.
     */
    fun extractPinterestUrl(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        val trimmed = rawText.trim()

        val candidates = URL_REGEX.findAll(trimmed).map { match ->
            match.value.trimEnd('.', ',', ';', ')', ']', '>', '"', '\'')
        }.toList()

        // Prefer matching a Pinterest URL inside shared text
        candidates.firstOrNull { isPinterestUrl(it) }?.let { return normalizeUrl(it) }

        // Handle user pasting "pin.it/abc" or "pinterest.com/pin/123" without scheme
        if (candidates.isEmpty()) {
            val withScheme = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
                trimmed
            } else {
                "https://$trimmed"
            }
            if (isPinterestUrl(withScheme)) {
                return normalizeUrl(withScheme)
            }
        }
        return null
    }

    fun isPinterestUrl(url: String): Boolean {
        return try {
            val uri = URI(url.trim())
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme != "http" && scheme != "https") return false
            val host = uri.host?.lowercase()?.removePrefix("www.") ?: return false
            host == "pin.it" ||
                host == "pinterest.com" ||
                host.endsWith(".pinterest.com") ||
                host.startsWith("pinterest.") && host.length <= 24
        } catch (_: Exception) {
            false
        }
    }

    private fun normalizeUrl(url: String): String {
        val clean = url.trim()
        return if (clean.startsWith("http://", ignoreCase = true)) {
            "https://" + clean.substring(7)
        } else {
            clean
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "Unknown size"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        return when {
            mb >= 1.0 -> String.format(java.util.Locale.US, "%.1f MB", mb)
            kb >= 1.0 -> String.format(java.util.Locale.US, "%.0f KB", kb)
            else -> "$bytes B"
        }
    }

    fun formatDuration(seconds: Int?): String? {
        if (seconds == null || seconds <= 0) return null
        val mins = seconds / 60
        val secs = seconds % 60
        return String.format(java.util.Locale.US, "%d:%02d", mins, secs)
    }
}

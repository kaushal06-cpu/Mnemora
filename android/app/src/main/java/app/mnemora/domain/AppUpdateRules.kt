package app.mnemora.domain

import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

data class GitHubReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
)

data class AppUpdateInfo(
    val buildNumber: Int,
    val tagName: String,
    val title: String,
    val releaseNotes: String,
    val releasePageUrl: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val sha256Url: String?,
    val publishedAtIso: String?,
)

/**
 * Pure JVM rules for safe GitHub-Release auto-updates.
 * Only allows HTTPS URLs from official GitHub release hosts and verifies SHA-256 digests
 * in constant time before an APK is ever passed to Android's package installer.
 */
object AppUpdateRules {
    const val GITHUB_OWNER = "kaushal06-cpu"
    const val GITHUB_REPO = "Mnemora"
    const val LATEST_RELEASE_API_URL = "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
    const val RELEASES_LIST_API_URL = "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases?per_page=10"
    const val RELEASES_PAGE_URL = "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"

    val ALLOWED_UPDATE_HOSTS = setOf(
        "api.github.com",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
    )

    private val buildTagRegex = Regex("""(?:^|-)build-(\d+)$""", RegexOption.IGNORE_CASE)
    private val buildTitleRegex = Regex("""\bbuild\s*#?\s*(\d+)\b""", RegexOption.IGNORE_CASE)
    private val sha256Regex = Regex("""\b([0-9a-fA-F]{64})\b""")

    /**
     * Extracts the numeric CI run/build number from release tags like "build-27" or "v0.1-build-42".
     */
    fun parseBuildNumberFromTag(tag: String?): Int? {
        val cleaned = tag?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val match = buildTagRegex.find(cleaned) ?: return null
        return match.groupValues.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 }
    }

    /**
     * Fallback parser for release titles such as "Build 58" or "Mnemora Build #58".
     */
    fun parseBuildNumberFromTitle(title: String?): Int? {
        val cleaned = title?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val match = buildTitleRegex.find(cleaned) ?: return null
        return match.groupValues.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 }
    }

    /**
     * Returns true only when [latestBuildNumber] is strictly newer than [currentBuildNumber].
     */
    fun isUpdateAvailable(currentBuildNumber: Int, latestBuildNumber: Int): Boolean =
        currentBuildNumber >= 0 && latestBuildNumber > currentBuildNumber

    /**
     * Strict HTTPS + exact GitHub host allowlist check. Blocks http://, userinfo spoofing (@),
     * lookalike subdomains (github.com.evil.com), and non-web schemes.
     */
    fun isAllowedUpdateUrl(rawUrl: String?): Boolean {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotBlank() } ?: return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "https") return false
        if (!uri.rawUserInfo.isNullOrEmpty()) return false
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
        if (host !in ALLOWED_UPDATE_HOSTS) return false
        return uri.port == -1 || uri.port == 443
    }

    fun isSafeApkFileName(name: String?): Boolean {
        val cleaned = name?.trim().orEmpty()
        if (cleaned.isBlank()) return false
        if (cleaned.contains('/') || cleaned.contains('\\') || cleaned.contains("..")) return false
        return cleaned.endsWith(".apk", ignoreCase = true)
    }

    /**
     * Picks the best installable APK asset (preferring signed app-release.apk, then app-debug.apk)
     * from an allowlisted HTTPS URL.
     */
    fun selectApkAsset(assets: List<GitHubReleaseAsset>): GitHubReleaseAsset? {
        val eligible = assets.filter { isSafeApkFileName(it.name) && isAllowedUpdateUrl(it.downloadUrl) }
        return eligible.firstOrNull { it.name.equals("app-release.apk", ignoreCase = true) }
            ?: eligible.firstOrNull { it.name.contains("release", ignoreCase = true) }
            ?: eligible.firstOrNull { it.name.equals("app-debug.apk", ignoreCase = true) }
            ?: eligible.firstOrNull { it.name.contains("debug", ignoreCase = true) }
            ?: eligible.firstOrNull()
    }

    /**
     * Picks the matching SHA-256 checksum sidecar asset when published alongside the APK.
     */
    fun selectSha256Asset(assets: List<GitHubReleaseAsset>, apkName: String?): GitHubReleaseAsset? {
        val eligible = assets.filter {
            it.name.endsWith(".sha256", ignoreCase = true) &&
                !it.name.contains('/') && !it.name.contains('\\') && !it.name.contains("..") &&
                isAllowedUpdateUrl(it.downloadUrl)
        }
        if (!apkName.isNullOrBlank()) {
            eligible.firstOrNull { it.name.equals("$apkName.sha256", ignoreCase = true) }?.let { return it }
        }
        return eligible.firstOrNull()
    }

    /**
     * Parses a 64-character hex SHA-256 digest from either raw hex or sha256sum output.
     */
    fun parseSha256FromAsset(rawContent: String?): String? {
        val text = rawContent?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return sha256Regex.find(text)?.groupValues?.getOrNull(1)?.lowercase()
    }

    /**
     * Constant-time comparison of two SHA-256 hex digests.
     */
    fun verifySha256Hex(actualHex: String?, expectedHex: String?): Boolean {
        val a = parseSha256FromAsset(actualHex) ?: return false
        val b = parseSha256FromAsset(expectedHex) ?: return false
        return MessageDigest.isEqual(
            a.toByteArray(StandardCharsets.US_ASCII),
            b.toByteArray(StandardCharsets.US_ASCII),
        )
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) String.format(java.util.Locale.ENGLISH, "%.1f MB", mb)
        else String.format(java.util.Locale.ENGLISH, "%.0f KB", bytes / 1024.0)
    }
}

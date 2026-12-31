package app.mnemora.capture

data class AdapterExtraction(
    val appLabel: String,
    val title: String?,
    val folder: String?,
    val accountOrChat: String?,
    val urlOrDeepLink: String?,
    val searchQuery: String?,
    val uncertain: Boolean,
)

interface AppAdapter {
    val packageNames: Set<String>
    val appLabel: String
    fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction
}

object AppAdapterRegistry {
    private val defaultExcludedSubstrings = listOf(
        "bank", "pay", "wallet", "upi", "keepass", "bitwarden", "1password",
        "lastpass", "auth", "authenticator", "otp", "totp"
    )

    fun isExcludedPackage(packageName: String, userExcluded: Set<String>): Boolean {
        val lower = packageName.lowercase()
        if (lower in userExcluded) return true
        return defaultExcludedSubstrings.any { lower.contains(it) }
    }

    val adapters: List<AppAdapter> = listOf(
        simpleAdapter("Gallery", setOf("com.sec.android.gallery3d", "com.miui.gallery", "com.oneplus.gallery")),
        simpleAdapter("Google Photos", setOf("com.google.android.apps.photos")),
        browserAdapter("Chrome", setOf("com.android.chrome", "com.chrome.beta")),
        simpleAdapter("Google", setOf("com.google.android.googlequicksearchbox")),
        simpleAdapter("Instagram", setOf("com.instagram.android")),
        simpleAdapter("Telegram", setOf("org.telegram.messenger", "org.telegram.messenger.web")),
        simpleAdapter("Reddit", setOf("com.reddit.frontpage")),
        simpleAdapter("X", setOf("com.twitter.android")),
        simpleAdapter("Pinterest", setOf("com.pinterest")),
        simpleAdapter("YouTube", setOf("com.google.android.youtube")),
        simpleAdapter("WhatsApp", setOf("com.whatsapp")),
    )

    fun forPackage(packageName: String): AppAdapter =
        adapters.firstOrNull { packageName in it.packageNames }
            ?: simpleAdapter(packageName.substringAfterLast('.').ifBlank { "Other" }, setOf(packageName))

    private fun simpleAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val url = viewIds.entries.firstOrNull { it.key.contains("url_bar") }?.value
            val search = viewIds.entries.firstOrNull { it.key.contains("search_src_text") }?.value
            val title = visibleTexts.firstOrNull { it.isNotBlank() && it != url }
            return AdapterExtraction(
                appLabel = label,
                title = title,
                folder = null, // Populated in Phase 2 when MediaStore/gallery title matches
                accountOrChat = null,
                urlOrDeepLink = url,
                searchQuery = search,
                uncertain = url == null && title == null,
            )
        }
    }

    private fun browserAdapter(label: String, pkgs: Set<String>): AppAdapter = object : AppAdapter {
        override val packageNames = pkgs
        override val appLabel = label
        override fun extract(visibleTexts: List<String>, viewIds: Map<String, String>): AdapterExtraction {
            val url = viewIds["com.android.chrome:id/url_bar"]
                ?: viewIds.entries.firstOrNull { it.key.contains("url_bar") }?.value
            val title = visibleTexts.firstOrNull { it.isNotBlank() && it != url }
            val isIncognito = visibleTexts.any { it.contains("incognito", ignoreCase = true) }
            return AdapterExtraction(
                appLabel = label,
                title = if (isIncognito) null else title,
                folder = null,
                accountOrChat = null,
                urlOrDeepLink = if (isIncognito) null else url,
                searchQuery = null,
                uncertain = url == null,
            )
        }
    }
}

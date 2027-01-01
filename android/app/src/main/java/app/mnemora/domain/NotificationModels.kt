package app.mnemora.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Pure JVM record for a locally captured incoming notification.
 * Sensitive OTP / verification codes / password alerts are redacted before storage.
 */
data class CapturedNotificationRecord(
    val id: String,
    val packageName: String,
    val appLabel: String,
    val title: String?,
    val text: String?,
    val subText: String?,
    val conversationTitle: String?,
    val messagesSummary: String?,
    val channelId: String?,
    val category: String?,
    val postedAtMs: Long,
    val timezoneId: String,
    val dedupKey: String,
    val isRedacted: Boolean = false,
)

/**
 * Pure JVM rules for filtering, redacting, deduplicating, formatting, and searching
 * incoming Android notifications without leaking OTPs, passwords, or system noise.
 */
object NotificationCaptureRules {

    private val ignoredPackages = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.providers.downloads",
    )

    private val ignoredCategories = setOf(
        "transport",
        "progress",
        "status",
        "service",
        "sys",
    )

    private val sensitivePattern = Regex(
        """\b(otp|one[\s-]*time\s*(?:password|passcode|pin|code)|verification\s*code|security\s*code|login\s*code|auth(?:entication)?\s*code|reset\s*code|2fa|mfa|cvv|upi\s*pin|mpin|atm\s*pin|passcode|do\s*not\s*share\s*(?:this\s*)?(?:code|otp|pin))\b""",
        RegexOption.IGNORE_CASE,
    )

    private val standaloneCodePattern = Regex("""\b\d{4,8}\b""")

    fun shouldSkipNotification(
        packageName: String?,
        ownPackage: String,
        isOngoing: Boolean,
        isGroupSummary: Boolean,
        category: String?,
        isExcluded: (String) -> Boolean,
        title: String?,
        text: String?,
        messagesSummary: String?,
    ): Boolean {
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isBlank()) return true
        if (pkg == ownPackage) return true
        if (pkg in ignoredPackages) return true
        if (isOngoing || isGroupSummary) return true
        if (category != null && category.lowercase() in ignoredCategories) return true
        if (isExcluded(pkg)) return true
        val hasContent = !title.isNullOrBlank() || !text.isNullOrBlank() || !messagesSummary.isNullOrBlank()
        return !hasContent
    }

    /**
     * Detects OTPs, 2FA/verification codes, PINs, CVVs, and password reset alerts so raw
     * secrets are never persisted in the notification log.
     */
    fun containsSensitiveAuthCode(vararg parts: String?): Boolean {
        val combined = parts.filterNotNull().joinToString(" ").trim()
        if (combined.isBlank()) return false
        if (sensitivePattern.containsMatchIn(combined)) return true
        val lower = combined.lowercase()
        val mentionsCode = lower.contains("code") || lower.contains("pin") || lower.contains("password") || lower.contains("secret")
        return mentionsCode && standaloneCodePattern.containsMatchIn(combined)
    }

    fun sanitizeForStorage(
        title: String?,
        text: String?,
        subText: String?,
        conversationTitle: String?,
        messagesSummary: String?,
    ): SanitizedNotificationFields {
        val sensitive = containsSensitiveAuthCode(title, text, subText, messagesSummary)
        return if (sensitive) {
            SanitizedNotificationFields(
                title = title?.take(120)?.takeIf { !sensitivePattern.containsMatchIn(it) && !standaloneCodePattern.containsMatchIn(it) }
                    ?: "Security / verification alert",
                text = "Sensitive verification code hidden for your privacy.",
                subText = null,
                conversationTitle = conversationTitle?.take(120),
                messagesSummary = null,
                isRedacted = true,
            )
        } else {
            SanitizedNotificationFields(
                title = title?.trim()?.takeIf { it.isNotBlank() }?.take(240),
                text = text?.trim()?.takeIf { it.isNotBlank() }?.take(2_000),
                subText = subText?.trim()?.takeIf { it.isNotBlank() }?.take(240),
                conversationTitle = conversationTitle?.trim()?.takeIf { it.isNotBlank() }?.take(240),
                messagesSummary = messagesSummary?.trim()?.takeIf { it.isNotBlank() }?.take(2_000),
                isRedacted = false,
            )
        }
    }

    fun buildMessageLines(messages: List<Pair<String?, String?>>, maxLines: Int = 8): String? {
        val formatted = messages.mapNotNull { (sender, body) ->
            val cleanBody = body?.trim().orEmpty()
            if (cleanBody.isBlank()) return@mapNotNull null
            val cleanSender = sender?.trim().orEmpty()
            if (cleanSender.isNotBlank()) "$cleanSender: $cleanBody" else cleanBody
        }.takeLast(maxLines)
        return formatted.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    fun buildDedupKey(
        packageName: String,
        notificationKey: String?,
        title: String?,
        text: String?,
        messagesSummary: String?,
    ): String {
        val raw = listOf(
            packageName.trim().lowercase(),
            notificationKey.orEmpty().trim(),
            title.orEmpty().trim().take(120),
            text.orEmpty().trim().take(240),
            messagesSummary.orEmpty().trim().take(240),
        ).joinToString("|")
        return HashingAndSafety.sha256Hex(raw.toByteArray(Charsets.UTF_8)).take(32)
    }

    fun countForDate(
        notifications: List<CapturedNotificationRecord>,
        date: LocalDate,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Int {
        val startMs = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val endMs = date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        return notifications.count { it.postedAtMs in startMs until endMs }
    }

    fun filterNotifications(
        notifications: List<CapturedNotificationRecord>,
        query: String,
        appFilter: String? = null,
    ): List<CapturedNotificationRecord> {
        val q = query.trim().lowercase()
        val app = appFilter?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        return notifications.filter { n ->
            val appOk = app == null || n.appLabel.lowercase() == app || n.packageName.lowercase() == app
            if (!appOk) return@filter false
            if (q.isEmpty()) return@filter true
            val hay = buildString {
                append(n.appLabel).append(' ')
                append(n.title.orEmpty()).append(' ')
                append(n.text.orEmpty()).append(' ')
                append(n.subText.orEmpty()).append(' ')
                append(n.conversationTitle.orEmpty()).append(' ')
                append(n.messagesSummary.orEmpty()).append(' ')
                append(n.channelId.orEmpty())
            }.lowercase()
            hay.contains(q)
        }
    }

    fun formatNotificationDetails(record: CapturedNotificationRecord): String = buildString {
        appendLine("App: ${record.appLabel} (${record.packageName})")
        record.conversationTitle?.takeIf { it.isNotBlank() }?.let { appendLine("Conversation: $it") }
        record.title?.takeIf { it.isNotBlank() }?.let { appendLine("Title: $it") }
        record.text?.takeIf { it.isNotBlank() }?.let { appendLine("Text: $it") }
        record.messagesSummary?.takeIf { it.isNotBlank() }?.let { appendLine("Messages:\n$it") }
        record.subText?.takeIf { it.isNotBlank() }?.let { appendLine("Subtext: $it") }
        record.channelId?.takeIf { it.isNotBlank() }?.let { appendLine("Channel: $it") }
        record.category?.takeIf { it.isNotBlank() }?.let { appendLine("Category: $it") }
        append("Time: ${AppSwitchFormatter.formatFullTimestamp(record.postedAtMs, record.timezoneId)}")
    }

    fun formatRelativeAge(postedAtMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val diff = (nowMs - postedAtMs).coerceAtLeast(0L)
        return when {
            diff < 60_000L -> "just now"
            diff < 3_600_000L -> "${diff / 60_000L}m ago"
            diff < 86_400_000L -> "${diff / 3_600_000L}h ago"
            else -> Instant.ofEpochMilli(postedAtMs).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        }
    }
}

data class SanitizedNotificationFields(
    val title: String?,
    val text: String?,
    val subText: String?,
    val conversationTitle: String?,
    val messagesSummary: String?,
    val isRedacted: Boolean,
)

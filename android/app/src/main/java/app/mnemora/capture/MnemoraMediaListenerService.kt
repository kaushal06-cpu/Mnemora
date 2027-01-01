package app.mnemora.capture

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.CapturedNotificationRecord
import app.mnemora.domain.NotificationCaptureRules
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class MediaSessionSnapshot(
    val packageName: String,
    val title: String?,
    val channelOrArtist: String?,
    val durationMs: Long?,
    val positionMs: Long?,
    val observedAtMs: Long,
)

/**
 * Reads:
 * 1. Active MediaSession metadata (video/audio title, channel/artist, length, position)
 *    for YouTube and media apps.
 * 2. Incoming non-excluded notifications with full exact details (title, big text, subtext,
 *    conversation title, messaging lines, channel, category, exact post time), encrypted locally
 *    in SQLCipher. Skips excluded apps, ongoing/system noise, and group summaries; redacts OTPs.
 */
class MnemoraMediaListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        refreshActiveSessions(this, force = true)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        refreshActiveSessions(this)
        val notificationSbn = sbn ?: return
        captureNotificationIfAllowed(notificationSbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        refreshActiveSessions(this)
    }

    private fun captureNotificationIfAllowed(sbn: StatusBarNotification) {
        val store = AppSwitchStore.get(this)
        if (!store.isFirstRunExclusionsCompleted() || store.isPaused()) return

        val pkg = sbn.packageName ?: return
        val notif = sbn.notification ?: return
        val extras = notif.extras ?: Bundle.EMPTY
        val isOngoing = (notif.flags and Notification.FLAG_ONGOING_EVENT) != 0
        val isGroupSummary = (notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0

        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
            ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()?.trim()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
        val plainText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
        val rawText = bigText?.takeIf { it.isNotBlank() } ?: plainText
        val rawSubText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim()
        val rawConversation = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim()
        val rawMessagesSummary = extractMessagesSummary(extras)

        val userExcluded = store.getUserExcludedPackages()
        val shouldSkip = NotificationCaptureRules.shouldSkipNotification(
            packageName = pkg,
            ownPackage = packageName,
            isOngoing = isOngoing,
            isGroupSummary = isGroupSummary,
            category = notif.category,
            isExcluded = { AppAdapterRegistry.isExcludedPackage(it, userExcluded) },
            title = rawTitle,
            text = rawText,
            messagesSummary = rawMessagesSummary,
        )
        if (shouldSkip) return

        val sanitized = NotificationCaptureRules.sanitizeForStorage(
            title = rawTitle,
            text = rawText,
            subText = rawSubText,
            conversationTitle = rawConversation,
            messagesSummary = rawMessagesSummary,
        )
        val dedupKey = NotificationCaptureRules.buildDedupKey(
            packageName = pkg,
            notificationKey = sbn.key,
            title = sanitized.title,
            text = sanitized.text,
            messagesSummary = sanitized.messagesSummary,
        )
        val postedAtMs = sbn.postTime.takeIf { it > 0L } ?: System.currentTimeMillis()
        val record = CapturedNotificationRecord(
            id = "ntf-${postedAtMs}-${UUID.randomUUID().toString().take(8)}",
            packageName = pkg,
            appLabel = store.resolveAppLabel(pkg),
            title = sanitized.title,
            text = sanitized.text,
            subText = sanitized.subText,
            conversationTitle = sanitized.conversationTitle,
            messagesSummary = sanitized.messagesSummary,
            channelId = notif.channelId?.takeIf { it.isNotBlank() },
            category = notif.category?.takeIf { it.isNotBlank() },
            postedAtMs = postedAtMs,
            timezoneId = ZoneId.systemDefault().id,
            dedupKey = dedupKey,
            isRedacted = sanitized.isRedacted,
        )
        store.recordNotification(record)
    }

    @Suppress("DEPRECATION")
    private fun extractMessagesSummary(extras: Bundle): String? {
        val rawArray = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES, Bundle::class.java)
        } else {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.filterIsInstance<Bundle>()?.toTypedArray()
        } ?: return null

        val pairs = rawArray.mapNotNull { bundle ->
            val text = bundle.getCharSequence("text")?.toString()?.trim()
            if (text.isNullOrBlank()) return@mapNotNull null
            val sender = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                bundle.getParcelable<android.app.Person>("sender_person")?.name?.toString()?.trim()
            } else null
                ?: bundle.getCharSequence("sender")?.toString()?.trim()
            sender to text
        }
        return NotificationCaptureRules.buildMessageLines(pairs)
    }

    companion object {
        private val latestByPackage = ConcurrentHashMap<String, MediaSessionSnapshot>()
        @Volatile
        private var lastRefreshMs: Long = 0L
        private const val REFRESH_THROTTLE_MS = 750L

        fun latestForPackage(packageName: String, maxAgeMs: Long = 120_000L): MediaSessionSnapshot? {
            val snap = latestByPackage[packageName] ?: return null
            return if (System.currentTimeMillis() - snap.observedAtMs <= maxAgeMs) snap else null
        }

        fun refreshActiveSessions(context: Context, force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (!force && now - lastRefreshMs < REFRESH_THROTTLE_MS) return
            lastRefreshMs = now
            if (!PermissionHelpers.isNotificationListenerEnabled(context)) return
            val mgr = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
            val component = ComponentName(context, MnemoraMediaListenerService::class.java)
            val controllers = runCatching { mgr.getActiveSessions(component) }.getOrNull().orEmpty()

            for (controller in controllers) {
                val pkg = controller.packageName ?: continue
                if (AppAdapterRegistry.isExcludedPackage(pkg, emptySet())) continue
                val meta = controller.metadata ?: continue
                val title = (
                    meta.getString(MediaMetadata.METADATA_KEY_TITLE)
                        ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                    )?.takeIf { it.isNotBlank() }
                val artist = (
                    meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
                        ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                        ?: meta.getString(MediaMetadata.METADATA_KEY_AUTHOR)
                        ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
                    )?.takeIf { it.isNotBlank() }
                val duration = meta.getLong(MediaMetadata.METADATA_KEY_DURATION).takeIf { it > 0L }
                val position = controller.playbackState?.position?.takeIf { it >= 0L }

                if (title != null || artist != null) {
                    latestByPackage[pkg] = MediaSessionSnapshot(
                        packageName = pkg,
                        title = title,
                        channelOrArtist = artist,
                        durationMs = duration,
                        positionMs = position,
                        observedAtMs = now,
                    )
                }
            }
        }
    }
}

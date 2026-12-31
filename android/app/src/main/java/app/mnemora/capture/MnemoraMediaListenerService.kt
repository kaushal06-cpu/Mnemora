package app.mnemora.capture

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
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
 * Reads active MediaSession metadata (video/audio title, channel/artist, length, position)
 * strictly locally via Notification access so YouTube and media apps record accurate metadata.
 * Does NOT store notification bodies or message contents.
 */
class MnemoraMediaListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        refreshActiveSessions(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        refreshActiveSessions(this)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        refreshActiveSessions(this)
    }

    companion object {
        private val latestByPackage = ConcurrentHashMap<String, MediaSessionSnapshot>()

        fun latestForPackage(packageName: String, maxAgeMs: Long = 120_000L): MediaSessionSnapshot? {
            val snap = latestByPackage[packageName] ?: return null
            return if (System.currentTimeMillis() - snap.observedAtMs <= maxAgeMs) snap else null
        }

        fun refreshActiveSessions(context: Context) {
            if (!PermissionHelpers.isNotificationListenerEnabled(context)) return
            val mgr = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
            val component = ComponentName(context, MnemoraMediaListenerService::class.java)
            val controllers = runCatching { mgr.getActiveSessions(component) }.getOrNull().orEmpty()
            val now = System.currentTimeMillis()

            for (controller in controllers) {
                val pkg = controller.packageName ?: continue
                if (AppAdapterRegistry.isExcludedPackage(pkg, emptySet())) continue
                val meta = controller.metadata ?: continue
                val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
                val artist = (
                    meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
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

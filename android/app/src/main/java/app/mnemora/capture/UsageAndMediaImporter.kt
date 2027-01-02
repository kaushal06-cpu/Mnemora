package app.mnemora.capture

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.provider.MediaStore
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.AppSwitchRecord
import app.mnemora.domain.ScreenItemRecord
import java.time.ZoneId

data class MediaMatch(
    val displayName: String,
    val relativePath: String?,
    val uriString: String,
    val dateAddedMs: Long,
)

/**
 * Reads exact ordered app switches from UsageStatsManager.queryEvents (NOT daily totals)
 * and matches / detects files in MediaStore when Media read permission is granted.
 */
class UsageAndMediaImporter(private val context: Context) {

    fun queryAppSwitchEvents(
        hoursBack: Int = 24,
        endTimeMs: Long = System.currentTimeMillis(),
    ): List<AppSwitchRecord> {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyList()
        val startTimeMs = endTimeMs - hoursBack * 3_600_000L
        val events = try {
            usm.queryEvents(startTimeMs, endTimeMs)
        } catch (_: SecurityException) {
            return emptyList()
        } catch (_: Throwable) {
            return emptyList()
        } ?: return emptyList()

        val keyboardPkg = PermissionHelpers.activeKeyboardPackage(context)
        val userExcluded = AppSwitchStore.get(context).getUserExcludedPackages()
        val zoneId = ZoneId.systemDefault().id
        val event = UsageEvents.Event()
        val result = mutableListOf<AppSwitchRecord>()
        var openPkg: String? = null
        var openStartMs: Long = 0L

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.SCREEN_NON_INTERACTIVE ||
                event.eventType == UsageEvents.Event.KEYGUARD_SHOWN
            ) {
                val ts = event.timeStamp
                val prevPkg = openPkg
                if (prevPkg != null) {
                    result.add(
                        AppSwitchRecord(
                            id = "ue-${openStartMs}-${prevPkg.hashCode()}",
                            stepNumber = 0,
                            packageName = prevPkg,
                            appLabel = "",
                            startTimeMs = openStartMs,
                            endTimeMs = ts.coerceAtLeast(openStartMs),
                            timezoneId = zoneId,
                            sourceOrigin = "usage_events",
                        )
                    )
                    openPkg = null
                    openStartMs = 0L
                }
                continue
            }

            val pkg = event.packageName ?: continue
            if (shouldIgnorePackage(pkg, keyboardPkg, userExcluded)) continue

            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    val ts = event.timeStamp
                    val prevPkg = openPkg
                    if (prevPkg != null && prevPkg != pkg) {
                        result.add(
                            AppSwitchRecord(
                                id = "ue-${openStartMs}-${prevPkg.hashCode()}",
                                stepNumber = 0,
                                packageName = prevPkg,
                                appLabel = "",
                                startTimeMs = openStartMs,
                                endTimeMs = ts.coerceAtLeast(openStartMs),
                                timezoneId = zoneId,
                                sourceOrigin = "usage_events",
                            )
                        )
                        openPkg = pkg
                        openStartMs = ts
                    } else if (prevPkg == null) {
                        openPkg = pkg
                        openStartMs = ts
                    }
                }
                UsageEvents.Event.ACTIVITY_PAUSED,
                UsageEvents.Event.ACTIVITY_STOPPED -> {
                    val ts = event.timeStamp
                    if (openPkg == pkg) {
                        result.add(
                            AppSwitchRecord(
                                id = "ue-${openStartMs}-${pkg.hashCode()}",
                                stepNumber = 0,
                                packageName = pkg,
                                appLabel = "",
                                startTimeMs = openStartMs,
                                endTimeMs = ts.coerceAtLeast(openStartMs),
                                timezoneId = zoneId,
                                sourceOrigin = "usage_events",
                            )
                        )
                        openPkg = null
                        openStartMs = 0L
                    }
                }
            }
        }

        val lastPkg = openPkg
        if (lastPkg != null && openStartMs > 0L) {
            result.add(
                AppSwitchRecord(
                    id = "ue-${openStartMs}-${lastPkg.hashCode()}",
                    stepNumber = 0,
                    packageName = lastPkg,
                    appLabel = "",
                    startTimeMs = openStartMs,
                    endTimeMs = null,
                    timezoneId = zoneId,
                    sourceOrigin = "usage_events",
                )
            )
        }

        return result
    }

    fun syncRecentUsageSwitches(
        store: AppSwitchStore,
        hoursBack: Int = 24,
    ): Int {
        if (!store.isFirstRunExclusionsCompleted()) return 0
        if (!PermissionHelpers.isUsageAccessGranted(context)) {
            return -1
        }
        val switches = queryAppSwitchEvents(hoursBack = hoursBack)
        return store.mergeImportedSwitches(switches)
    }

    /**
     * Attempts to match an on-screen filename hint from Gallery / Google Photos against MediaStore.
     */
    fun matchMediaByHint(titleHint: String?): MediaMatch? {
        if (titleHint.isNullOrBlank() || !PermissionHelpers.hasMediaReadPermission(context)) return null
        val normalizedHint = titleHint.trim()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.RELATIVE_PATH,
            MediaStore.Images.Media.DATE_ADDED,
        )
        val selection = "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("%$normalizedHint%")
        val sort = "${MediaStore.Images.Media.DATE_ADDED} DESC"
        return runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                args,
                sort,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID))
                val name = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)) ?: return@use null
                val path = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH))
                val dateAddedSec = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED))
                MediaMatch(
                    displayName = name,
                    relativePath = path,
                    uriString = "${MediaStore.Images.Media.EXTERNAL_CONTENT_URI}/$id",
                    dateAddedMs = dateAddedSec * 1_000L,
                )
            }
        }.getOrNull()
    }

    /**
     * Records newly added/changed images & videos in MediaStore since the last check.
     *
     * Timestamp fix: this now stores and keys items by DATE_ADDED (when the file was first
     * created), not DATE_MODIFIED. DATE_MODIFIED is bumped by things that are not the original
     * event — a cloud backup touching the file, a gallery edit, a media rescan — and the id used
     * to carry DATE_MODIFIED too, so every such touch created a brand-new duplicate row stamped
     * "now" instead of updating the one row already saved for that file. That is why an old photo
     * could appear to happen today. DATE_MODIFIED is still used only to find what changed recently.
     */
    fun syncRecentCreatedMediaFiles(store: AppSwitchStore, lookbackHours: Int = 24) {
        if (!store.isFirstRunExclusionsCompleted()) return
        if (!PermissionHelpers.hasMediaReadPermission(context)) return
        val cutoffSec = (System.currentTimeMillis() - lookbackHours * 3_600_000L) / 1_000L
        val zoneId = ZoneId.systemDefault().id
        val items = mutableListOf<ScreenItemRecord>()

        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.DATE_MODIFIED,
        )
        val selection = "${MediaStore.MediaColumns.DATE_MODIFIED} >= ?"
        val args = arrayOf(cutoffSec.toString())
        val sort = "${MediaStore.MediaColumns.DATE_ADDED} DESC"

        listOf(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "photo",
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "video",
        ).forEach { (uri, kind) ->
            runCatching {
                context.contentResolver.query(uri, projection, selection, args, sort)?.use { cursor ->
                    val idIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                    val pathIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                    val addedIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                    var count = 0
                    while (cursor.moveToNext() && count < 40) {
                        val id = cursor.getLong(idIdx)
                        val name = cursor.getString(nameIdx) ?: continue
                        val relPath = cursor.getString(pathIdx)
                        // True event time: when the file was first created, not last touched.
                        val addedMs = cursor.getLong(addedIdx) * 1_000L
                        items.add(
                            ScreenItemRecord(
                                // Stable id: one row per file. A later DATE_MODIFIED touch now
                                // updates this same row instead of inserting a new, wrongly timed one.
                                id = "ms-$kind-$id",
                                eventKind = "file_change",
                                contentType = kind,
                                packageName = "android.mediastore",
                                appLabel = "Files / MediaStore",
                                title = name,
                                caption = null,
                                accountOrChannel = null,
                                folder = relPath,
                                fileName = name,
                                urlOrDeepLink = "$uri/$id",
                                linkOrigin = "mediastore",
                                searchWords = null,
                                startTimeMs = addedMs,
                                endTimeMs = addedMs,
                                timezoneId = zoneId,
                                sourceOrigin = "mediastore",
                                uniqueImageId = null,
                                encryptedSnapshotPath = null,
                                mediaDurationMs = null,
                                mediaPositionMs = null,
                                skimmed = false,
                                uncertain = false,
                            )
                        )
                        count++
                    }
                }
            }
        }

        if (items.isNotEmpty()) {
            store.upsertScreenItems(items)
        }
    }

    private fun shouldIgnorePackage(
        pkg: String,
        keyboardPkg: String?,
        userExcluded: Set<String>,
    ): Boolean {
        if (pkg == context.packageName) return true
        if (pkg == "com.android.systemui") return true
        if (keyboardPkg != null && pkg == keyboardPkg) return true
        return AppAdapterRegistry.isExcludedPackage(pkg, userExcluded)
    }
}

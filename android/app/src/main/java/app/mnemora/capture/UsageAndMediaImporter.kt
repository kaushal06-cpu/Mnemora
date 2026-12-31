package app.mnemora.capture

import android.app.usage.UsageStatsManager
import android.content.Context
import android.provider.MediaStore

data class ImportedUsageEvent(
    val packageName: String,
    val lastTimeUsedMs: Long,
    val totalTimeForegroundMs: Long,
    val sourceLabel: String = "imported",
)

data class ImportedMediaItem(
    val uriString: String,
    val displayName: String,
    val relativePath: String?,
    val dateAddedSec: Long,
    val mimeType: String,
    val sourceLabel: String = "imported",
)

/**
 * First-run importer for whatever recent app usage and MediaStore items Android already holds.
 * Everything imported before installation is explicitly labeled "imported".
 */
class UsageAndMediaImporter(private val context: Context) {

    fun queryRecentUsage(daysBack: Int = 7): List<ImportedUsageEvent> {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return emptyList()
        val end = System.currentTimeMillis()
        val start = end - daysBack * 86_400_000L
        return usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, end)
            .orEmpty()
            .filter { it.totalTimeInForeground > 0L }
            .sortedByDescending { it.lastTimeUsed }
            .map {
                ImportedUsageEvent(
                    packageName = it.packageName,
                    lastTimeUsedMs = it.lastTimeUsed,
                    totalTimeForegroundMs = it.totalTimeInForeground,
                )
            }
    }

    fun queryMediaImages(limit: Int = 500): List<ImportedMediaItem> {
        val results = mutableListOf<ImportedMediaItem>()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.RELATIVE_PATH,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.MIME_TYPE,
        )
        val sort = "${MediaStore.Images.Media.DATE_ADDED} DESC"
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            null,
            null,
            sort,
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val pathIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH)
            val dateIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            val mimeIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
            while (cursor.moveToNext() && results.size < limit) {
                val id = cursor.getLong(idIdx)
                val uri = "${MediaStore.Images.Media.EXTERNAL_CONTENT_URI}/$id"
                results.add(
                    ImportedMediaItem(
                        uriString = uri,
                        displayName = cursor.getString(nameIdx) ?: "unnamed",
                        relativePath = cursor.getString(pathIdx),
                        dateAddedSec = cursor.getLong(dateIdx),
                        mimeType = cursor.getString(mimeIdx) ?: "image/*",
                    )
                )
            }
        }
        return results
    }
}

package app.mnemora.data

import android.content.Context
import app.mnemora.domain.RecordingAppMarker
import app.mnemora.domain.RecordingQuality
import app.mnemora.domain.RecordingRuntimeState
import app.mnemora.domain.ScreenRecordingRecord
import app.mnemora.domain.ScreenRecordingRules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Local-only store for user-consented full-phone screen video recordings (MP4).
 * Clips live strictly in app-private storage (excluded from backup) and automatically prune oldest
 * clips once the configured storage cap is reached.
 */
class ScreenRecordingStore private constructor(private val appContext: Context) {

    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "mnemora-recording-store").apply { isDaemon = true }
    }
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val recordingsDir = File(appContext.filesDir, DIR_NAME).apply { mkdirs() }
    private val indexFile = File(recordingsDir, INDEX_FILE)
    private val lock = Any()

    private val _recordings = MutableStateFlow<List<ScreenRecordingRecord>>(emptyList())
    val recordings: StateFlow<List<ScreenRecordingRecord>> = _recordings.asStateFlow()

    private val _runtimeState = MutableStateFlow(RecordingRuntimeState())
    val runtimeState: StateFlow<RecordingRuntimeState> = _runtimeState.asStateFlow()

    private val _quality = MutableStateFlow(RecordingQuality.fromId(prefs.getString(KEY_QUALITY, null)))
    val quality: StateFlow<RecordingQuality> = _quality.asStateFlow()

    private val _maxStorageMb = MutableStateFlow(prefs.getInt(KEY_MAX_STORAGE_MB, DEFAULT_MAX_STORAGE_MB))
    val maxStorageMb: StateFlow<Int> = _maxStorageMb.asStateFlow()

    private val _segmentMinutes = MutableStateFlow(prefs.getInt(KEY_SEGMENT_MINUTES, DEFAULT_SEGMENT_MINUTES))
    val segmentMinutes: StateFlow<Int> = _segmentMinutes.asStateFlow()

    private val activeMarkers = mutableListOf<RecordingAppMarker>()
    @Volatile
    private var activeSegmentStartMs: Long = 0L

    init {
        ioExecutor.execute { loadIndex() }
    }

    fun setQuality(quality: RecordingQuality) {
        prefs.edit().putString(KEY_QUALITY, quality.id).apply()
        _quality.value = quality
    }

    fun setMaxStorageMb(mb: Int) {
        val safe = mb.coerceIn(250, 20_480)
        prefs.edit().putInt(KEY_MAX_STORAGE_MB, safe).apply()
        _maxStorageMb.value = safe
        ioExecutor.execute { pruneIfNeeded(activeFilePath = _runtimeState.value.activeClipPath) }
    }

    fun setSegmentMinutes(minutes: Int) {
        val safe = minutes.coerceIn(2, 60)
        prefs.edit().putInt(KEY_SEGMENT_MINUTES, safe).apply()
        _segmentMinutes.value = safe
    }

    fun createNewClipFile(segmentIndex: Int, startedAtMs: Long): File {
        recordingsDir.mkdirs()
        return File(recordingsDir, "mnemora_screen_${startedAtMs}_s$segmentIndex.mp4")
    }

    fun markSessionStarted(startedAtMs: Long, segmentIndex: Int, filePath: String) {
        synchronized(lock) {
            activeSegmentStartMs = startedAtMs
            activeMarkers.clear()
        }
        _runtimeState.value = RecordingRuntimeState(
            isRecording = true,
            isPaused = false,
            startedAtMs = startedAtMs,
            elapsedMs = 0L,
            segmentIndex = segmentIndex,
            activeClipPath = filePath,
            lastError = null,
        )
    }

    fun updateRuntimeState(update: (RecordingRuntimeState) -> RecordingRuntimeState) {
        _runtimeState.value = update(_runtimeState.value)
    }

    fun recordMarkerIfActive(
        appLabel: String,
        packageName: String,
        contentType: String? = null,
        title: String? = null,
        timestampMs: Long = System.currentTimeMillis(),
    ) {
        val state = _runtimeState.value
        if (!state.isRecording || state.isPaused) return
        if (packageName == appContext.packageName) return
        val start = activeSegmentStartMs
        if (start <= 0L) return
        val cleanApp = appLabel.trim().ifBlank { return }
        synchronized(lock) {
            if (!ScreenRecordingRules.shouldAppendMarker(activeMarkers, cleanApp, contentType, title, timestampMs)) {
                return
            }
            val offset = (timestampMs - start).coerceAtLeast(0L)
            if (activeMarkers.size < MAX_MARKERS_PER_CLIP) {
                activeMarkers.add(
                    RecordingAppMarker(
                        offsetMs = offset,
                        timestampMs = timestampMs,
                        appLabel = cleanApp,
                        packageName = packageName,
                        contentType = contentType?.takeIf { it.isNotBlank() },
                        title = title?.trim()?.take(80)?.takeIf { it.isNotBlank() },
                    ),
                )
            }
        }
    }

    fun finalizeClip(
        id: String,
        file: File,
        startTimeMs: Long,
        endTimeMs: Long,
        width: Int,
        height: Int,
        fps: Int,
        qualityId: String,
        segmentIndex: Int,
    ) {
        val markersSnapshot = synchronized(lock) {
            activeMarkers.toList().also { activeMarkers.clear() }
        }
        ioExecutor.execute {
            if (!file.exists() || file.length() <= 1024L) {
                runCatching { file.delete() }
                return@execute
            }
            val record = ScreenRecordingRecord(
                id = id,
                filePath = file.absolutePath,
                startTimeMs = startTimeMs,
                endTimeMs = endTimeMs.coerceAtLeast(startTimeMs),
                durationMs = (endTimeMs - startTimeMs).coerceAtLeast(0L),
                fileSizeBytes = file.length(),
                width = width,
                height = height,
                fps = fps,
                qualityId = qualityId,
                segmentIndex = segmentIndex,
                markers = markersSnapshot,
            )
            synchronized(lock) {
                val updated = (_recordings.value.filterNot { it.id == id } + record)
                    .sortedByDescending { it.startTimeMs }
                _recordings.value = updated
                saveIndexLocked(updated)
            }
            pruneIfNeeded(activeFilePath = _runtimeState.value.activeClipPath)
        }
    }

    fun deleteRecording(id: String) {
        ioExecutor.execute {
            synchronized(lock) {
                val target = _recordings.value.firstOrNull { it.id == id } ?: return@execute
                runCatching { File(target.filePath).delete() }
                val updated = _recordings.value.filterNot { it.id == id }
                _recordings.value = updated
                saveIndexLocked(updated)
            }
        }
    }

    fun deleteAllRecordings() {
        val activePath = _runtimeState.value.activeClipPath
        ioExecutor.execute {
            synchronized(lock) {
                val kept = mutableListOf<ScreenRecordingRecord>()
                for (clip in _recordings.value) {
                    if (clip.filePath == activePath) {
                        kept.add(clip)
                    } else {
                        runCatching { File(clip.filePath).delete() }
                    }
                }
                _recordings.value = kept
                saveIndexLocked(kept)
            }
        }
    }

    fun totalStorageBytes(): Long = _recordings.value.sumOf { it.fileSizeBytes.coerceAtLeast(0L) }

    private fun pruneIfNeeded(activeFilePath: String?) {
        val maxBytes = _maxStorageMb.value.toLong() * 1024L * 1024L
        synchronized(lock) {
            val current = _recordings.value
            val toDelete = ScreenRecordingRules.selectClipsToPrune(current, maxBytes, activeFilePath)
            if (toDelete.isEmpty()) return
            val deleteIds = toDelete.map { it.id }.toSet()
            toDelete.forEach { clip -> runCatching { File(clip.filePath).delete() } }
            val remaining = current.filterNot { it.id in deleteIds }
            _recordings.value = remaining
            saveIndexLocked(remaining)
        }
    }

    private fun loadIndex() {
        synchronized(lock) {
            if (!indexFile.exists()) {
                _recordings.value = emptyList()
                return
            }
            val parsed = runCatching {
                val arr = JSONArray(indexFile.readText())
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val path = obj.optString("filePath")
                        val file = File(path)
                        if (!file.exists() || file.length() <= 1024L) continue
                        val markersArr = obj.optJSONArray("markers") ?: JSONArray()
                        val markers = buildList {
                            for (j in 0 until markersArr.length()) {
                                val m = markersArr.optJSONObject(j) ?: continue
                                add(
                                    RecordingAppMarker(
                                        offsetMs = m.optLong("offsetMs", 0L),
                                        timestampMs = m.optLong("timestampMs", 0L),
                                        appLabel = m.optString("appLabel"),
                                        packageName = m.optString("packageName"),
                                        contentType = m.optString("contentType").takeIf { it.isNotBlank() },
                                        title = m.optString("title").takeIf { it.isNotBlank() },
                                    ),
                                )
                            }
                        }
                        add(
                            ScreenRecordingRecord(
                                id = obj.optString("id"),
                                filePath = path,
                                startTimeMs = obj.optLong("startTimeMs", 0L),
                                endTimeMs = obj.optLong("endTimeMs", 0L),
                                durationMs = obj.optLong("durationMs", 0L),
                                fileSizeBytes = file.length(),
                                width = obj.optInt("width", 720),
                                height = obj.optInt("height", 1280),
                                fps = obj.optInt("fps", 30),
                                qualityId = obj.optString("qualityId", "720p"),
                                segmentIndex = obj.optInt("segmentIndex", 1),
                                markers = markers,
                            ),
                        )
                    }
                }.sortedByDescending { it.startTimeMs }
            }.getOrDefault(emptyList())
            _recordings.value = parsed
        }
    }

    private fun saveIndexLocked(list: List<ScreenRecordingRecord>) {
        runCatching {
            val arr = JSONArray()
            for (clip in list) {
                val obj = JSONObject().apply {
                    put("id", clip.id)
                    put("filePath", clip.filePath)
                    put("startTimeMs", clip.startTimeMs)
                    put("endTimeMs", clip.endTimeMs)
                    put("durationMs", clip.durationMs)
                    put("fileSizeBytes", clip.fileSizeBytes)
                    put("width", clip.width)
                    put("height", clip.height)
                    put("fps", clip.fps)
                    put("qualityId", clip.qualityId)
                    put("segmentIndex", clip.segmentIndex)
                    val mArr = JSONArray()
                    for (m in clip.markers) {
                        mArr.put(
                            JSONObject().apply {
                                put("offsetMs", m.offsetMs)
                                put("timestampMs", m.timestampMs)
                                put("appLabel", m.appLabel)
                                put("packageName", m.packageName)
                                m.contentType?.let { put("contentType", it) }
                                m.title?.let { put("title", it) }
                            },
                        )
                    }
                    put("markers", mArr)
                }
                arr.put(obj)
            }
            recordingsDir.mkdirs()
            val tmp = File(recordingsDir, "$INDEX_FILE.tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(indexFile)) {
                indexFile.writeText(arr.toString())
                runCatching { tmp.delete() }
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "mnemora_screen_recordings"
        private const val DIR_NAME = "screen_recordings"
        private const val INDEX_FILE = "recordings_index.json"
        private const val KEY_QUALITY = "quality"
        private const val KEY_MAX_STORAGE_MB = "max_storage_mb"
        private const val KEY_SEGMENT_MINUTES = "segment_minutes"
        private const val DEFAULT_MAX_STORAGE_MB = 1024
        private const val DEFAULT_SEGMENT_MINUTES = 10
        private const val MAX_MARKERS_PER_CLIP = 120

        @Volatile
        private var instance: ScreenRecordingStore? = null

        fun get(context: Context): ScreenRecordingStore =
            instance ?: synchronized(this) {
                instance ?: ScreenRecordingStore(context.applicationContext).also { instance = it }
            }
    }
}

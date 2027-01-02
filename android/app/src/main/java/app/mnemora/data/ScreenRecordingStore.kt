package app.mnemora.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.provider.MediaStore
import android.util.LruCache
import android.view.WindowManager
import app.mnemora.domain.RecordingAppMarker
import app.mnemora.domain.RecordingFpsOption
import app.mnemora.domain.RecordingQuality
import app.mnemora.domain.RecordingRuntimeState
import app.mnemora.domain.RecordingStatus
import app.mnemora.domain.ScreenRecordingRecord
import app.mnemora.domain.ScreenRecordingRules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Local-only encrypted store for Mnemora Protected screen video recordings.
 *
 * - Clips live strictly in app-private storage (excluded from cloud backups).
 * - When encryption is enabled (default ON), finished MP4 files are encrypted into chunked
 *   AES-256-GCM containers (.mnp) wrapped by an Android Keystore key, and plaintext MP4s are
 *   wiped/deleted immediately.
 * - On startup, leftover temp playback files are removed and valid incomplete/orphan MP4s from
 *   unexpected process termination are recovered cleanly.
 */
class ScreenRecordingStore private constructor(private val appContext: Context) {

    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "mnemora-protected-store").apply { isDaemon = true }
    }
    private val thumbExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "mnemora-protected-thumbs").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val recordingsDir = File(appContext.filesDir, DIR_NAME).apply { mkdirs() }
    private val indexFile = File(recordingsDir, INDEX_FILE)
    private val lock = Any()

    private val thumbCache = object : LruCache<String, Bitmap>(MAX_THUMB_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount.coerceAtLeast(1)
    }

    private val _recordings = MutableStateFlow<List<ScreenRecordingRecord>>(emptyList())
    val recordings: StateFlow<List<ScreenRecordingRecord>> = _recordings.asStateFlow()

    private val _runtimeState = MutableStateFlow(
        RecordingRuntimeState(
            availableStorageBytes = queryAvailableStorageBytes(),
            isEncryptedMode = prefs.getBoolean(KEY_ENCRYPTION_ENABLED, true),
        ),
    )
    val runtimeState: StateFlow<RecordingRuntimeState> = _runtimeState.asStateFlow()

    private val _quality = MutableStateFlow(RecordingQuality.fromId(prefs.getString(KEY_QUALITY, null)))
    val quality: StateFlow<RecordingQuality> = _quality.asStateFlow()

    private val _fpsOption = MutableStateFlow(RecordingFpsOption.fromFps(prefs.getInt(KEY_FPS, 30)))
    val fpsOption: StateFlow<RecordingFpsOption> = _fpsOption.asStateFlow()

    private val _maxStorageMb = MutableStateFlow(prefs.getInt(KEY_MAX_STORAGE_MB, DEFAULT_MAX_STORAGE_MB))
    val maxStorageMb: StateFlow<Int> = _maxStorageMb.asStateFlow()

    private val _segmentMinutes = MutableStateFlow(prefs.getInt(KEY_SEGMENT_MINUTES, DEFAULT_SEGMENT_MINUTES))
    val segmentMinutes: StateFlow<Int> = _segmentMinutes.asStateFlow()

    private val _encryptionEnabled = MutableStateFlow(prefs.getBoolean(KEY_ENCRYPTION_ENABLED, true))
    val encryptionEnabled: StateFlow<Boolean> = _encryptionEnabled.asStateFlow()

    private val _requireAuthForRecordings = MutableStateFlow(prefs.getBoolean(KEY_REQUIRE_AUTH, true))
    val requireAuthForRecordings: StateFlow<Boolean> = _requireAuthForRecordings.asStateFlow()

    private val activeMarkers = mutableListOf<RecordingAppMarker>()
    @Volatile
    private var activeSegmentStartMs: Long = 0L

    init {
        ioExecutor.execute {
            EncryptedRecordingCrypto.cleanupTempFiles(appContext)
            loadIndexAndRecoverOrphans()
            refreshStorageMetrics()
        }
    }

    fun setQuality(quality: RecordingQuality) {
        prefs.edit().putString(KEY_QUALITY, quality.id).apply()
        _quality.value = quality
        updateRuntimeState { it.copy(resolutionLabel = quality.id) }
    }

    fun setFpsOption(option: RecordingFpsOption) {
        prefs.edit().putInt(KEY_FPS, option.fps).apply()
        _fpsOption.value = option
        updateRuntimeState { it.copy(fps = option.fps) }
    }

    fun setEncryptionEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENCRYPTION_ENABLED, enabled).apply()
        _encryptionEnabled.value = enabled
        updateRuntimeState { it.copy(isEncryptedMode = enabled) }
    }

    fun setRequireAuthForRecordings(required: Boolean) {
        prefs.edit().putBoolean(KEY_REQUIRE_AUTH, required).apply()
        _requireAuthForRecordings.value = required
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

    fun deviceMaxFps(): Int = runCatching {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        @Suppress("DEPRECATION")
        val refreshRate = wm?.defaultDisplay?.refreshRate ?: 60f
        refreshRate.toInt().coerceIn(24, 60)
    }.getOrDefault(60)

    fun availableStorageBytes(): Long = queryAvailableStorageBytes()

    private fun queryAvailableStorageBytes(): Long = runCatching {
        recordingsDir.mkdirs()
        StatFs(recordingsDir.absolutePath).availableBytes
    }.getOrDefault(0L)

    fun refreshStorageMetrics() {
        val used = totalStorageBytes()
        val avail = queryAvailableStorageBytes()
        _runtimeState.value = _runtimeState.value.copy(
            storageUsedBytes = used,
            availableStorageBytes = avail,
        )
    }

    fun createNewClipFile(segmentIndex: Int, startedAtMs: Long): File {
        recordingsDir.mkdirs()
        return File(recordingsDir, "mnemora_screen_${startedAtMs}_s$segmentIndex.mp4")
    }

    fun markSessionStarted(
        startedAtMs: Long,
        segmentIndex: Int,
        filePath: String,
        resolutionLabel: String = _quality.value.id,
        fps: Int = _fpsOption.value.fps,
    ) {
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
            status = RecordingStatus.RECORDING,
            resolutionLabel = resolutionLabel,
            fps = fps,
            storageUsedBytes = totalStorageBytes(),
            availableStorageBytes = queryAvailableStorageBytes(),
            fileStatus = if (_encryptionEnabled.value) "Recording (will encrypt on save)" else "Recording locally",
            isEncryptedMode = _encryptionEnabled.value,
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

    /**
     * Finalizes a recorded MP4 segment off the main thread: validates the MP4 header, encrypts
     * into a chunked AES-256-GCM container when encryption is enabled, indexes the metadata,
     * prunes oldest clips if over the cap, and updates runtime state cleanly.
     */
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
        finalStop: Boolean = true,
        errorOverride: String? = null,
    ) {
        val markersSnapshot = synchronized(lock) {
            activeMarkers.toList().also { activeMarkers.clear() }
        }
        if (finalStop) {
            updateRuntimeState {
                it.copy(
                    isRecording = false,
                    isPaused = false,
                    status = RecordingStatus.SAVING,
                    fileStatus = if (_encryptionEnabled.value) "Encrypting & saving…" else "Saving clip…",
                )
            }
        }
        ioExecutor.execute {
            var finalError = errorOverride
            var savedFileStatus = "Saved"
            if (!file.exists() || file.length() <= MIN_VALID_FILE_BYTES) {
                runCatching { file.delete() }
                if (finalStop) {
                    updateRuntimeState {
                        RecordingRuntimeState(
                            status = if (finalError != null) RecordingStatus.ERROR else RecordingStatus.STOPPED,
                            lastError = finalError ?: "Recording was too short to save.",
                            fileStatus = "Discarded (empty)",
                            resolutionLabel = _quality.value.id,
                            fps = _fpsOption.value.fps,
                            storageUsedBytes = totalStorageBytes(),
                            availableStorageBytes = queryAvailableStorageBytes(),
                            isEncryptedMode = _encryptionEnabled.value,
                        )
                    }
                }
                return@execute
            }

            val headerOk = checkMp4Header(file)
            var finalFile = file
            var isEncrypted = false
            var shaPrefix: String? = null
            var isCorrupted = !headerOk

            if (_encryptionEnabled.value && headerOk) {
                val encTarget = EncryptedRecordingCrypto.encryptedFileFor(file)
                val encResult = runCatching {
                    EncryptedRecordingCrypto.encryptFile(file, encTarget)
                }
                if (encResult.isSuccess) {
                    val res = encResult.getOrThrow()
                    EncryptedRecordingCrypto.secureDelete(file)
                    finalFile = res.encryptedFile
                    isEncrypted = true
                    shaPrefix = res.sha256Prefix
                    savedFileStatus = "Saved & encrypted (AES-256-GCM)"
                } else {
                    // Never lose a user's recording if Keystore encryption throws; keep private MP4.
                    val reason = encResult.exceptionOrNull()?.message ?: "Keystore error"
                    finalError = finalError ?: "Saved privately (unencrypted): $reason"
                    savedFileStatus = "Saved privately (encryption failed)"
                }
            } else if (!headerOk) {
                finalError = finalError ?: "Recording finished with a damaged MP4 header."
                savedFileStatus = "Saved (corrupted header)"
            } else {
                savedFileStatus = "Saved privately (unencrypted)"
            }

            val record = ScreenRecordingRecord(
                id = id,
                filePath = finalFile.absolutePath,
                startTimeMs = startTimeMs,
                endTimeMs = endTimeMs.coerceAtLeast(startTimeMs),
                durationMs = (endTimeMs - startTimeMs).coerceAtLeast(0L),
                fileSizeBytes = finalFile.length(),
                width = width,
                height = height,
                fps = fps,
                qualityId = qualityId,
                segmentIndex = segmentIndex,
                markers = markersSnapshot,
                isEncrypted = isEncrypted,
                sha256Prefix = shaPrefix,
                isCorrupted = isCorrupted,
            )
            synchronized(lock) {
                val updated = (_recordings.value.filterNot { it.id == id } + record)
                    .sortedByDescending { it.startTimeMs }
                _recordings.value = updated
                saveIndexLocked(updated)
            }
            pruneIfNeeded(activeFilePath = _runtimeState.value.activeClipPath)
            if (finalStop) {
                updateRuntimeState {
                    RecordingRuntimeState(
                        status = if (finalError != null) RecordingStatus.ERROR else RecordingStatus.STOPPED,
                        lastError = finalError,
                        fileStatus = savedFileStatus,
                        resolutionLabel = _quality.value.id,
                        fps = _fpsOption.value.fps,
                        storageUsedBytes = totalStorageBytes(),
                        availableStorageBytes = queryAvailableStorageBytes(),
                        isEncryptedMode = _encryptionEnabled.value,
                    )
                }
            } else {
                refreshStorageMetrics()
            }
        }
    }

    /**
     * Prepares a playable MP4 file off the main thread. For encrypted recordings, decrypts into
     * an app-private temp file and returns `isTemp = true` so callers clean it up on dismiss.
     */
    fun preparePlaybackFile(
        record: ScreenRecordingRecord,
        onReady: (file: File, isTemp: Boolean) -> Unit,
        onError: (message: String) -> Unit,
    ) {
        ioExecutor.execute {
            val source = File(record.filePath)
            if (!source.exists() || !source.isFile || source.length() <= MIN_VALID_FILE_BYTES) {
                markCorrupted(record.id, true)
                mainHandler.post { onError("Recording file is missing or empty.") }
                return@execute
            }
            val encrypted = record.isEncrypted || EncryptedRecordingCrypto.isEncryptedContainer(source)
            if (!encrypted) {
                mainHandler.post { onReady(source, false) }
                return@execute
            }
            val result = runCatching { EncryptedRecordingCrypto.decryptToTempFile(appContext, source) }
            if (result.isSuccess) {
                val tmp = result.getOrThrow()
                mainHandler.post { onReady(tmp, true) }
            } else {
                val msg = result.exceptionOrNull()?.message ?: "integrity check failed"
                markCorrupted(record.id, true)
                mainHandler.post { onError("Could not decrypt recording ($msg).") }
            }
        }
    }

    fun releasePlaybackFile(file: File, isTemp: Boolean) {
        if (!isTemp) return
        ioExecutor.execute { EncryptedRecordingCrypto.secureDelete(file) }
    }

    /** Loads a downsampled video thumbnail off the main thread with bounded in-memory caching. */
    fun loadThumbnailAsync(record: ScreenRecordingRecord, onLoaded: (Bitmap?) -> Unit) {
        val cached = thumbCache.get(record.id)
        if (cached != null && !cached.isRecycled) {
            onLoaded(cached)
            return
        }
        thumbExecutor.execute {
            val source = File(record.filePath)
            if (!source.exists() || source.length() <= MIN_VALID_FILE_BYTES) {
                mainHandler.post { onLoaded(null) }
                return@execute
            }
            var tempFile: File? = null
            val bitmap = runCatching {
                val targetFile = if (record.isEncrypted || EncryptedRecordingCrypto.isEncryptedContainer(source)) {
                    EncryptedRecordingCrypto.decryptToTempFile(appContext, source).also { tempFile = it }
                } else {
                    source
                }
                val retriever = MediaMetadataRetriever()
                try {
                    FileInputStream(targetFile).use { fis ->
                        retriever.setDataSource(fis.fd)
                    }
                    val frameUs = if (record.durationMs > 1_000L) 500_000L else 0L
                    val raw = retriever.getFrameAtTime(frameUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: retriever.getFrameAtTime(0L)
                    raw?.let { scaleThumb(it, 240) }
                } finally {
                    runCatching { retriever.release() }
                }
            }.getOrNull()
            tempFile?.let { EncryptedRecordingCrypto.secureDelete(it) }
            if (bitmap != null) {
                thumbCache.put(record.id, bitmap)
            }
            mainHandler.post { onLoaded(bitmap) }
        }
    }

    /**
     * Exports a recording to `Movies/Mnemora Protected/` via scoped MediaStore APIs. Call ONLY
     * after owner authentication when auth lock is enabled.
     */
    fun exportToGallery(
        record: ScreenRecordingRecord,
        onResult: (ok: Boolean, message: String) -> Unit,
    ) {
        ioExecutor.execute {
            val source = File(record.filePath)
            if (!source.exists() || source.length() <= MIN_VALID_FILE_BYTES) {
                mainHandler.post { onResult(false, "Recording file is missing.") }
                return@execute
            }
            var tempDecrypted: File? = null
            try {
                val mp4Source = if (record.isEncrypted || EncryptedRecordingCrypto.isEncryptedContainer(source)) {
                    EncryptedRecordingCrypto.decryptToTempFile(appContext, source).also { tempDecrypted = it }
                } else {
                    source
                }
                val resolver = appContext.contentResolver
                val displayName = "MnemoraProtected_${record.startTimeMs}.mp4"
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Mnemora Protected")
                        put(MediaStore.Video.Media.IS_PENDING, 1)
                    }
                }
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("MediaStore declined export URI")
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(mp4Source).use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                } ?: throw IllegalStateException("Could not open export stream")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                    resolver.update(uri, done, null, null)
                }
                mainHandler.post { onResult(true, "Exported to Movies/Mnemora Protected/$displayName") }
            } catch (err: Throwable) {
                mainHandler.post { onResult(false, "Export failed: ${err.message ?: "storage error"}") }
            } finally {
                tempDecrypted?.let { EncryptedRecordingCrypto.secureDelete(it) }
            }
        }
    }

    fun deleteRecording(id: String) {
        thumbCache.remove(id)
        ioExecutor.execute {
            synchronized(lock) {
                val target = _recordings.value.firstOrNull { it.id == id } ?: return@execute
                EncryptedRecordingCrypto.secureDelete(File(target.filePath))
                val updated = _recordings.value.filterNot { it.id == id }
                _recordings.value = updated
                saveIndexLocked(updated)
            }
            refreshStorageMetrics()
        }
    }

    fun deleteAllRecordings() {
        thumbCache.evictAll()
        val activePath = _runtimeState.value.activeClipPath
        ioExecutor.execute {
            synchronized(lock) {
                val kept = mutableListOf<ScreenRecordingRecord>()
                for (clip in _recordings.value) {
                    if (clip.filePath == activePath) {
                        kept.add(clip)
                    } else {
                        EncryptedRecordingCrypto.secureDelete(File(clip.filePath))
                    }
                }
                _recordings.value = kept
                saveIndexLocked(kept)
            }
            refreshStorageMetrics()
        }
    }

    fun totalStorageBytes(): Long = _recordings.value.sumOf { it.fileSizeBytes.coerceAtLeast(0L) }

    private fun markCorrupted(id: String, corrupted: Boolean) {
        synchronized(lock) {
            val updated = _recordings.value.map {
                if (it.id == id) it.copy(isCorrupted = corrupted) else it
            }
            _recordings.value = updated
            saveIndexLocked(updated)
        }
    }

    private fun pruneIfNeeded(activeFilePath: String?) {
        val maxBytes = _maxStorageMb.value.toLong() * 1024L * 1024L
        synchronized(lock) {
            val current = _recordings.value
            val toDelete = ScreenRecordingRules.selectClipsToPrune(current, maxBytes, activeFilePath)
            if (toDelete.isEmpty()) return
            val deleteIds = toDelete.map { it.id }.toSet()
            toDelete.forEach { clip ->
                thumbCache.remove(clip.id)
                EncryptedRecordingCrypto.secureDelete(File(clip.filePath))
            }
            val remaining = current.filterNot { it.id in deleteIds }
            _recordings.value = remaining
            saveIndexLocked(remaining)
        }
    }

    private fun checkMp4Header(file: File): Boolean = runCatching {
        val header = ByteArray(12)
        FileInputStream(file).use { fis ->
            if (fis.read(header) < 12) return false
        }
        ScreenRecordingRules.isValidMp4Header(header)
    }.getOrDefault(false)

    private fun scaleThumb(source: Bitmap, maxDim: Int): Bitmap {
        val largest = maxOf(source.width, source.height)
        if (largest <= maxDim) return source
        val scale = maxDim.toFloat() / largest.toFloat()
        val w = (source.width * scale).toInt().coerceAtLeast(1)
        val h = (source.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(source, w, h, true)
        if (scaled !== source && !source.isRecycled) source.recycle()
        return scaled
    }

    private fun loadIndexAndRecoverOrphans() {
        val knownPaths = mutableSetOf<String>()
        val loaded = mutableListOf<ScreenRecordingRecord>()
        synchronized(lock) {
            if (indexFile.exists()) {
                runCatching {
                    val arr = JSONArray(indexFile.readText())
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val path = obj.optString("filePath")
                        val file = File(path)
                        if (!file.exists() || file.length() <= MIN_VALID_FILE_BYTES) continue
                        knownPaths.add(file.absolutePath)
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
                        val isEnc = obj.optBoolean("isEncrypted", EncryptedRecordingCrypto.isEncryptedContainer(file))
                        val isCorrupt = obj.optBoolean("isCorrupted", false) || (!isEnc && !checkMp4Header(file))
                        loaded.add(
                            ScreenRecordingRecord(
                                id = obj.optString("id"),
                                filePath = file.absolutePath,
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
                                isEncrypted = isEnc,
                                sha256Prefix = obj.optString("sha256Prefix").takeIf { it.isNotBlank() },
                                isCorrupted = isCorrupt,
                                recoveredFromIncomplete = obj.optBoolean("recoveredFromIncomplete", false),
                            ),
                        )
                    }
                }
            }
        }

        // Recover any valid orphan MP4 left behind after an unexpected crash or process kill.
        val activePath = _runtimeState.value.activeClipPath
        var recoveredAny = false
        recordingsDir.listFiles()?.forEach { candidate ->
            if (!candidate.isFile) return@forEach
            val name = candidate.name
            if (name == INDEX_FILE || name.endsWith(".tmp")) return@forEach
            if (candidate.absolutePath in knownPaths || candidate.absolutePath == activePath) return@forEach
            if (name.endsWith(".mp4") && candidate.length() <= MIN_VALID_FILE_BYTES) {
                runCatching { candidate.delete() }
                return@forEach
            }
            if (name.endsWith(".mp4") && checkMp4Header(candidate)) {
                val ts = candidate.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
                val durMs = runCatching {
                    val r = MediaMetadataRetriever()
                    try {
                        FileInputStream(candidate).use { fis -> r.setDataSource(fis.fd) }
                        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    } finally {
                        runCatching { r.release() }
                    }
                }.getOrDefault(0L)
                var targetFile = candidate
                var isEnc = false
                var shaPrefix: String? = null
                if (_encryptionEnabled.value) {
                    val enc = EncryptedRecordingCrypto.encryptedFileFor(candidate)
                    runCatching { EncryptedRecordingCrypto.encryptFile(candidate, enc) }.onSuccess { res ->
                        EncryptedRecordingCrypto.secureDelete(candidate)
                        targetFile = res.encryptedFile
                        isEnc = true
                        shaPrefix = res.sha256Prefix
                    }
                }
                loaded.add(
                    ScreenRecordingRecord(
                        id = "rec-recov-${UUID.randomUUID().toString().take(8)}",
                        filePath = targetFile.absolutePath,
                        startTimeMs = (ts - durMs).coerceAtLeast(0L),
                        endTimeMs = ts,
                        durationMs = durMs,
                        fileSizeBytes = targetFile.length(),
                        width = 720,
                        height = 1280,
                        fps = 30,
                        qualityId = "720p",
                        segmentIndex = 1,
                        isEncrypted = isEnc,
                        sha256Prefix = shaPrefix,
                        recoveredFromIncomplete = true,
                    ),
                )
                recoveredAny = true
            }
        }

        synchronized(lock) {
            val sorted = loaded.sortedByDescending { it.startTimeMs }
            _recordings.value = sorted
            if (recoveredAny) {
                saveIndexLocked(sorted)
            }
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
                    put("isEncrypted", clip.isEncrypted)
                    clip.sha256Prefix?.let { put("sha256Prefix", it) }
                    put("isCorrupted", clip.isCorrupted)
                    put("recoveredFromIncomplete", clip.recoveredFromIncomplete)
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
        private const val KEY_FPS = "fps"
        private const val KEY_MAX_STORAGE_MB = "max_storage_mb"
        private const val KEY_SEGMENT_MINUTES = "segment_minutes"
        private const val KEY_ENCRYPTION_ENABLED = "encryption_enabled"
        private const val KEY_REQUIRE_AUTH = "require_auth"
        private const val DEFAULT_MAX_STORAGE_MB = 1024
        private const val DEFAULT_SEGMENT_MINUTES = 10
        private const val MAX_MARKERS_PER_CLIP = 120
        private const val MIN_VALID_FILE_BYTES = 1024L
        private const val MAX_THUMB_CACHE_BYTES = 6 * 1024 * 1024

        @Volatile
        private var instance: ScreenRecordingStore? = null

        fun get(context: Context): ScreenRecordingStore =
            instance ?: synchronized(this) {
                instance ?: ScreenRecordingStore(context.applicationContext).also { instance = it }
            }
    }
}

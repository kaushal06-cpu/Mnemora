package app.mnemora.data

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import app.mnemora.domain.AppSwitchRecord
import app.mnemora.domain.AppSwitchSequence
import app.mnemora.domain.CaptureGapRecord
import app.mnemora.domain.CaptureHealthState
import app.mnemora.domain.ScreenItemRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class ImageAnalysisRunResult(
    val newlyAnalyzed: Int,
    val alreadyAnalyzed: Int,
    val totalWithSnapshots: Int,
    val failed: Int,
    val lastError: String? = null,
    val busy: Boolean = false,
    val newlyAnalyzedItems: List<ScreenItemRecord> = emptyList(),
    val readyItems: List<ScreenItemRecord> = emptyList(),
)

/**
 * Persistent store backed by Room + SQLCipher (Android Keystore AES-256-GCM wrapped key).
 * All SQLite and screenshot-encryption operations run serialized on a single background executor.
 */
class AppSwitchStore private constructor(private val appContext: Context) {

    private val dbExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "mnemora-vault-io").apply { isDaemon = true }
    }
    private val imageAnalysisExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "mnemora-image-analyzer").apply { isDaemon = true }
    }
    private val imageAnalysisRunning = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()

    private val _switches = MutableStateFlow<List<AppSwitchRecord>>(emptyList())
    val switches: StateFlow<List<AppSwitchRecord>> = _switches.asStateFlow()

    private val _screenItems = MutableStateFlow<List<ScreenItemRecord>>(emptyList())
    val screenItems: StateFlow<List<ScreenItemRecord>> = _screenItems.asStateFlow()

    private val _gaps = MutableStateFlow<List<CaptureGapRecord>>(emptyList())
    val gaps: StateFlow<List<CaptureGapRecord>> = _gaps.asStateFlow()

    private val _askHistory = MutableStateFlow<List<app.mnemora.domain.MemoryQueryAnswer>>(emptyList())
    val askHistory: StateFlow<List<app.mnemora.domain.MemoryQueryAnswer>> = _askHistory.asStateFlow()

    private val _imageAnalyses = MutableStateFlow<Map<String, app.mnemora.domain.ImageAnalysisResult>>(emptyMap())
    val imageAnalyses: StateFlow<Map<String, app.mnemora.domain.ImageAnalysisResult>> = _imageAnalyses.asStateFlow()

    private val _firstRunExclusionsDone = MutableStateFlow(false)
    val firstRunExclusionsDone: StateFlow<Boolean> = _firstRunExclusionsDone.asStateFlow()

    // Theme mode: "light" (default), "system" (follows phone setting), or "dark".
    private val _themeMode = MutableStateFlow("light")
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    // Whether the first-use walkthrough (what Mnemora records / never records / what each tab
    // does) has been shown. Separate from firstRunExclusionsDone so redoing the excluded-apps
    // list later never brings the walkthrough back.
    private val _onboardingSeen = MutableStateFlow(false)
    val onboardingSeen: StateFlow<Boolean> = _onboardingSeen.asStateFlow()

    private val _vaultReady = MutableStateFlow(false)
    val vaultReady: StateFlow<Boolean> = _vaultReady.asStateFlow()

    private val _captureCheckReport = MutableStateFlow<String?>(null)
    val captureCheckReport: StateFlow<String?> = _captureCheckReport.asStateFlow()

    private val _captureCheckArmed = MutableStateFlow(false)
    val captureCheckArmed: StateFlow<Boolean> = _captureCheckArmed.asStateFlow()

    private val _biometricLockEnabled = MutableStateFlow(false)
    val biometricLockEnabledState: StateFlow<Boolean> = _biometricLockEnabled.asStateFlow()

    private val _captureMisses = MutableStateFlow<List<app.mnemora.domain.CaptureMissRecord>>(emptyList())
    val captureMisses: StateFlow<List<app.mnemora.domain.CaptureMissRecord>> = _captureMisses.asStateFlow()

    private val _notifications = MutableStateFlow<List<app.mnemora.domain.CapturedNotificationRecord>>(emptyList())
    val notifications: StateFlow<List<app.mnemora.domain.CapturedNotificationRecord>> = _notifications.asStateFlow()

    private val _autoUpdateEnabled = MutableStateFlow(true)
    val autoUpdateEnabled: StateFlow<Boolean> = _autoUpdateEnabled.asStateFlow()

    private val _autoDownloadOnWifi = MutableStateFlow(true)
    val autoDownloadOnWifi: StateFlow<Boolean> = _autoDownloadOnWifi.asStateFlow()

    private val _intruderSelfieEnabled = MutableStateFlow(false)
    val intruderSelfieEnabled: StateFlow<Boolean> = _intruderSelfieEnabled.asStateFlow()

    private val _intruderAlerts = MutableStateFlow<List<app.mnemora.domain.IntruderAlertRecord>>(emptyList())
    val intruderAlerts: StateFlow<List<app.mnemora.domain.IntruderAlertRecord>> = _intruderAlerts.asStateFlow()

    private val _starredItemIds = MutableStateFlow<Set<String>>(emptySet())
    val starredItemIds: StateFlow<Set<String>> = _starredItemIds.asStateFlow()

    private val _itemNotes = MutableStateFlow<Map<String, String>>(emptyMap())
    val itemNotes: StateFlow<Map<String, String>> = _itemNotes.asStateFlow()

    private val _itemTags = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    val itemTags: StateFlow<Map<String, Set<String>>> = _itemTags.asStateFlow()

    private val _hasAppPin = MutableStateFlow(false)
    val hasAppPin: StateFlow<Boolean> = _hasAppPin.asStateFlow()

    private val _health = MutableStateFlow(CaptureHealthState())
    val health: StateFlow<CaptureHealthState> = _health.asStateFlow()

    @Volatile
    private var paused: Boolean = false
    @Volatile
    private var pausedAtMs: Long? = null
    @Volatile
    private var accessibilityConnected: Boolean = false
    @Volatile
    private var databaseEncrypted: Boolean = false
    @Volatile
    private var lastSyncMs: Long? = null
    @Volatile
    private var lastError: String? = null
    @Volatile
    private var preferredBrowserPkg: String? = null
    @Volatile
    private var faceGroupingEnabled: Boolean = false
    @Volatile
    private var pauseUntilMs: Long? = null
    @Volatile
    private var userExcludedPackages: Set<String> = emptySet()
    @Volatile
    private var storageLimitMb: Int = 500
    @Volatile
    private var autoDeleteDays: Int = 90
    @Volatile
    private var biometricLockEnabled: Boolean = false
    @Volatile
    private var appPinSalt: String? = null
    @Volatile
    private var appPinHash: String? = null
    @Volatile
    private var firstRunExclusionsCompleted: Boolean = false
    @Volatile
    private var lastPassNodes: Int = 0
    @Volatile
    private var lastPassMs: Long = 0L
    @Volatile
    private var autoUpdateEnabledFlag: Boolean = true
    @Volatile
    private var autoDownloadWifiFlag: Boolean = true
    @Volatile
    private var lastNotifiedUpdateBuild: Int = 0
    @Volatile
    private var intruderSelfieFlag: Boolean = false
    @Volatile
    private var lastHealthCostEmitMs: Long = 0L

    private val engagementByItemId = mutableMapOf<String, app.mnemora.domain.EngagementMetrics>()
    private var dao: MemoryVaultDao? = null

    init {
        dbExecutor.execute { initializeVault() }
    }

    fun isPaused(): Boolean {
        val until = pauseUntilMs
        if (paused && until != null && System.currentTimeMillis() >= until) {
            pauseUntilMs = null
            setPaused(false)
            return false
        }
        return paused
    }

    fun setPaused(pause: Boolean, nowMs: Long = System.currentTimeMillis()) {
        dbExecutor.execute {
            synchronized(lock) {
                if (paused == pause) return@execute
                if (pause) {
                    paused = true
                    pausedAtMs = nowMs
                    closeLastOpenSwitchLocked(nowMs)
                } else {
                    val gapStart = pausedAtMs
                    paused = false
                    pausedAtMs = null
                    pauseUntilMs = null
                    runCatching { dao?.setMeta(CaptureMetaEntity(META_PAUSE_UNTIL_MS, "")) }
                    if (gapStart != null && nowMs > gapStart + 1_000L) {
                        appendGapLocked(
                            CaptureGapRecord(
                                id = "gap-${UUID.randomUUID()}",
                                startTimeMs = gapStart,
                                endTimeMs = nowMs,
                                reason = "paused",
                            )
                        )
                    }
                }
                persistMetaLocked()
                emitHealthLocked()
            }
        }
    }

    fun setAccessibilityConnected(connected: Boolean, nowMs: Long = System.currentTimeMillis()) {
        val wasConnected = accessibilityConnected
        accessibilityConnected = connected
        dbExecutor.execute {
            synchronized(lock) {
                if (wasConnected && !connected && !paused) {
                    closeLastOpenSwitchLocked(nowMs)
                }
                emitHealthLocked()
            }
        }
    }

    fun isFirstRunExclusionsCompleted(): Boolean = firstRunExclusionsCompleted

    fun isAutoUpdateEnabled(): Boolean = autoUpdateEnabledFlag

    fun setAutoUpdateEnabled(enabled: Boolean) {
        autoUpdateEnabledFlag = enabled
        _autoUpdateEnabled.value = enabled
        dbExecutor.execute {
            synchronized(lock) {
                runCatching { dao?.setMeta(CaptureMetaEntity(META_AUTO_UPDATE_CHECK, if (enabled) "1" else "0")) }
            }
        }
    }

    fun isAutoDownloadUpdatesEnabled(): Boolean = autoDownloadWifiFlag

    fun setAutoDownloadUpdatesEnabled(enabled: Boolean) {
        autoDownloadWifiFlag = enabled
        _autoDownloadOnWifi.value = enabled
        dbExecutor.execute {
            synchronized(lock) {
                runCatching { dao?.setMeta(CaptureMetaEntity(META_AUTO_UPDATE_WIFI_DL, if (enabled) "1" else "0")) }
            }
        }
    }

    fun getLastNotifiedUpdateBuild(): Int = lastNotifiedUpdateBuild

    fun setLastNotifiedUpdateBuild(buildNumber: Int) {
        val safe = buildNumber.coerceAtLeast(0)
        lastNotifiedUpdateBuild = safe
        dbExecutor.execute {
            synchronized(lock) {
                runCatching { dao?.setMeta(CaptureMetaEntity(META_LAST_NOTIFIED_UPDATE_BUILD, safe.toString())) }
            }
        }
    }

    fun isIntruderSelfieEnabled(): Boolean = intruderSelfieFlag

    fun setIntruderSelfieEnabled(enabled: Boolean) {
        intruderSelfieFlag = enabled
        _intruderSelfieEnabled.value = enabled
        dbExecutor.execute {
            synchronized(lock) {
                runCatching { dao?.setMeta(CaptureMetaEntity(META_INTRUDER_SELFIE_ENABLED, if (enabled) "1" else "0")) }
            }
        }
    }

    fun recordIntruderAlert(
        reason: String,
        failedAttempts: Int,
        encryptedPhotoPath: String?,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val entry = app.mnemora.domain.IntruderAlertRecord(
            id = "alert-$nowMs-${UUID.randomUUID().toString().take(6)}",
            timestampMs = nowMs,
            timezoneId = ZoneId.systemDefault().id,
            reason = reason,
            failedAttempts = failedAttempts.coerceAtLeast(1),
            encryptedPhotoPath = encryptedPhotoPath,
        )
        val combined = app.mnemora.domain.IntruderAlertRules.pruneAlerts(listOf(entry) + _intruderAlerts.value)
        val dropped = (_intruderAlerts.value - combined.toSet())
        dropped.forEach { old -> old.encryptedPhotoPath?.let { EncryptedImageStore.deleteEncryptedFile(it) } }
        _intruderAlerts.value = combined
        persistIntruderAlerts(combined)
    }

    fun deleteIntruderAlert(alertId: String) {
        val existing = _intruderAlerts.value.firstOrNull { it.id == alertId }
        existing?.encryptedPhotoPath?.let { EncryptedImageStore.deleteEncryptedFile(it) }
        val remaining = _intruderAlerts.value.filterNot { it.id == alertId }
        _intruderAlerts.value = remaining
        persistIntruderAlerts(remaining)
    }

    fun clearIntruderAlerts() {
        _intruderAlerts.value.forEach { old ->
            old.encryptedPhotoPath?.let { EncryptedImageStore.deleteEncryptedFile(it) }
        }
        _intruderAlerts.value = emptyList()
        persistIntruderAlerts(emptyList())
    }

    private fun persistIntruderAlerts(alerts: List<app.mnemora.domain.IntruderAlertRecord>) {
        dbExecutor.execute {
            synchronized(lock) {
                runCatching {
                    val arr = JSONArray()
                    alerts.forEach { a ->
                        arr.put(
                            JSONObject().apply {
                                put("id", a.id)
                                put("t", a.timestampMs)
                                put("tz", a.timezoneId)
                                put("r", a.reason)
                                put("f", a.failedAttempts)
                                if (!a.encryptedPhotoPath.isNullOrBlank()) put("p", a.encryptedPhotoPath)
                            }
                        )
                    }
                    dao?.setMeta(CaptureMetaEntity(META_INTRUDER_ALERTS, arr.toString()))
                }
            }
        }
    }

    fun completeFirstRunExclusions(selectedPackages: Set<String>) {
        val normalized = selectedPackages.map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
        userExcludedPackages = normalized
        firstRunExclusionsCompleted = true
        _firstRunExclusionsDone.value = true
        dbExecutor.execute {
            synchronized(lock) {
                runCatching {
                    dao?.setMeta(CaptureMetaEntity(META_EXCLUDED_PKGS, normalized.joinToString(",")))
                    dao?.setMeta(CaptureMetaEntity(META_FIRST_RUN_DONE, "1"))
                }
                emitHealthLocked()
            }
        }
    }

    fun closeOpenAppSession(endTimeMs: Long = System.currentTimeMillis()) {
        dbExecutor.execute {
            synchronized(lock) {
                closeLastOpenSwitchLocked(endTimeMs)
                emitHealthLocked()
            }
        }
    }

    fun recordInspectionCost(nodesVisited: Int, elapsedMs: Long) {
        lastPassNodes = nodesVisited
        lastPassMs = elapsedMs.coerceAtLeast(0L)
        // Throttle UI health StateFlow updates to avoid triggering recompositions during scrolling.
        val now = System.currentTimeMillis()
        if (now - lastHealthCostEmitMs < 2_500L) return
        lastHealthCostEmitMs = now
        val current = _health.value
        _health.value = current.copy(lastPassNodes = lastPassNodes, lastPassMs = lastPassMs)
    }

    fun isCaptureCheckArmed(): Boolean = _captureCheckArmed.value

    fun armCaptureCheck() {
        _captureCheckArmed.value = true
    }

    fun saveCaptureCheckReport(reportJson: String) {
        _captureCheckArmed.value = false
        _captureCheckReport.value = reportJson
        dbExecutor.execute {
            synchronized(lock) {
                runCatching { dao?.setMeta(CaptureMetaEntity(META_CAPTURE_CHECK, reportJson)) }
            }
        }
    }

    fun deleteCaptureCheckReport() {
        _captureCheckArmed.value = false
        _captureCheckReport.value = null
        dbExecutor.execute {
            synchronized(lock) {
                runCatching { dao?.setMeta(CaptureMetaEntity(META_CAPTURE_CHECK, "")) }
            }
        }
    }

    fun recordCaptureMiss(
        packageName: String,
        className: String,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val safePkg = packageName.trim().ifBlank { "unknown" }
        val safeClass = className.trim().ifBlank { "unknown" }
        val entry = app.mnemora.domain.CaptureMissRecord(nowMs, safePkg, safeClass)
        val updated = (listOf(entry) + _captureMisses.value).take(MAX_CAPTURE_MISSES)
        _captureMisses.value = updated
        dbExecutor.execute {
            synchronized(lock) {
                runCatching {
                    val arr = JSONArray()
                    updated.forEach { m ->
                        arr.put(
                            JSONObject().apply {
                                put("t", m.timestampMs)
                                put("p", m.packageName)
                                put("c", m.className)
                            }
                        )
                    }
                    dao?.setMeta(CaptureMetaEntity(META_CAPTURE_MISSES, arr.toString()))
                }
            }
        }
    }

    fun clearCaptureMisses() {
        _captureMisses.value = emptyList()
        dbExecutor.execute {
            synchronized(lock) {
                runCatching { dao?.setMeta(CaptureMetaEntity(META_CAPTURE_MISSES, "")) }
            }
        }
    }

    fun exportBackupPayload(): BackupPayload = BackupPayload(
        switches = _switches.value,
        items = _screenItems.value,
        gaps = _gaps.value,
    )

    fun mergeBackupPayload(payload: BackupPayload) {
        dbExecutor.execute {
            synchronized(lock) {
                val activeDao = dao ?: return@execute
                if (payload.switches.isNotEmpty()) {
                    val combinedSw = AppSwitchSequence.normalizeAndNumber(_switches.value + payload.switches)
                    persistAllSwitchesLocked(combinedSw)
                    _switches.value = combinedSw
                }
                if (payload.items.isNotEmpty()) {
                    runCatching { activeDao.upsertEvents(payload.items.map { it.toEntity() }) }
                    val incomingIds = payload.items.map { it.id }.toSet()
                    _screenItems.value = (_screenItems.value.filterNot { it.id in incomingIds } + payload.items)
                        .sortedByDescending { it.startTimeMs }
                        .take(1_000)
                }
                if (payload.gaps.isNotEmpty()) {
                    runCatching { activeDao.upsertGaps(payload.gaps.map { it.toEntity() }) }
                    val gapIds = payload.gaps.map { it.id }.toSet()
                    _gaps.value = (_gaps.value.filterNot { it.id in gapIds } + payload.gaps)
                        .sortedByDescending { it.startTimeMs }
                        .take(500)
                }
                emitHealthLocked()
            }
        }
    }

    fun recordError(message: String?) {
        synchronized(lock) {
            lastError = message
            emitHealthLocked()
        }
    }

    fun recordAppSwitch(
        packageName: String,
        startTimeMs: Long,
        endTimeMs: Long? = null,
        sourceOrigin: String,
        explicitLabel: String? = null,
        openedViaLink: Boolean = false,
        timezoneId: String = ZoneId.systemDefault().id,
    ): Boolean {
        if (packageName.isBlank() || startTimeMs <= 0L) return false
        if (paused && sourceOrigin == "accessibility") return false

        dbExecutor.execute {
            synchronized(lock) {
                if (paused && sourceOrigin == "accessibility") return@execute
                val label = explicitLabel?.takeIf { it.isNotBlank() } ?: resolveAppLabel(packageName)
                val incoming = AppSwitchRecord(
                    id = "sw-${startTimeMs}-${packageName.hashCode()}",
                    stepNumber = 0,
                    packageName = packageName,
                    appLabel = label,
                    startTimeMs = startTimeMs,
                    endTimeMs = endTimeMs,
                    timezoneId = timezoneId,
                    sourceOrigin = sourceOrigin,
                    openedViaLink = openedViaLink,
                )
                val current = _switches.value
                val lastBefore = current.lastOrNull()
                val normalized: List<AppSwitchRecord>
                if (lastBefore != null && startTimeMs > lastBefore.startTimeMs + 50L && lastBefore.packageName != packageName) {
                    // O(1) fast path for strictly forward cross-app switches (even sub-second/millisecond opens).
                    val closedPrev = if (lastBefore.endTimeMs == null || lastBefore.endTimeMs > startTimeMs) {
                        lastBefore.copy(endTimeMs = startTimeMs)
                    } else lastBefore
                    val appended = incoming.copy(stepNumber = lastBefore.stepNumber + 1)
                    normalized = current.dropLast(1) + closedPrev + appended
                } else {
                    normalized = AppSwitchSequence.normalizeAndNumber(current + incoming)
                    val lastAfter = normalized.lastOrNull()
                    if (normalized.size == current.size &&
                        lastBefore?.packageName == lastAfter?.packageName &&
                        lastBefore?.endTimeMs == lastAfter?.endTimeMs &&
                        lastBefore?.startTimeMs == lastAfter?.startTimeMs
                    ) {
                        return@execute
                    }
                }

                persistSwitchesLocked(normalized, lastBefore)
                _switches.value = normalized
                lastError = null
                emitHealthLocked()
                ScreenRecordingStore.get(appContext).recordMarkerIfActive(
                    appLabel = label,
                    packageName = packageName,
                    contentType = null,
                    title = null,
                    timestampMs = startTimeMs,
                )
            }
        }
        return true
    }

    /**
     * Refines the currently active app switch's display label (e.g. "Google" / "Chrome" ->
     * "Gemini", "Google AI Studio", "Google Slides", "Google Drive Folder") once the
     * accessibility extractor reads the exact opened tool or URL.
     */
    fun updateActiveSwitchLabel(packageName: String, exactLabel: String) {
        val cleanLabel = exactLabel.trim()
        if (packageName.isBlank() || cleanLabel.isBlank()) return
        dbExecutor.execute {
            synchronized(lock) {
                val current = _switches.value
                val last = current.lastOrNull() ?: return@execute
                if (last.packageName != packageName) return@execute
                if (last.appLabel == cleanLabel) return@execute
                val updatedLast = last.copy(appLabel = cleanLabel)
                val updatedList = current.dropLast(1) + updatedLast
                runCatching { dao?.upsertEvent(updatedLast.toEntity()) }
                _switches.value = updatedList
                emitHealthLocked()
            }
        }
    }

    fun upsertScreenItem(item: ScreenItemRecord) {
        if (paused && item.sourceOrigin == "accessibility") return
        dbExecutor.execute {
            synchronized(lock) {
                val activeDao = dao ?: return@execute
                val mergedEngagement = item.engagement?.let { incoming ->
                    val merged = engagementByItemId[item.id]?.mergeWith(incoming) ?: incoming
                    if (!merged.isEmpty()) {
                        engagementByItemId[item.id] = merged
                        persistEngagementLocked(activeDao)
                    }
                    merged
                } ?: engagementByItemId[item.id]
                val enrichedItem = if (mergedEngagement != item.engagement) {
                    item.copy(engagement = mergedEngagement)
                } else {
                    item
                }
                runCatching { activeDao.upsertEvent(enrichedItem.toEntity()) }
                    .onFailure { lastError = "Failed to save screen item: ${it.message}" }
                val updated = (_screenItems.value.filterNot { it.id == enrichedItem.id } + enrichedItem)
                    .sortedByDescending { it.startTimeMs }
                    .take(1_000)
                _screenItems.value = updated
                emitHealthLocked()
                ScreenRecordingStore.get(appContext).recordMarkerIfActive(
                    appLabel = enrichedItem.appLabel,
                    packageName = enrichedItem.packageName,
                    contentType = enrichedItem.contentType,
                    title = enrichedItem.title ?: enrichedItem.accountOrChannel ?: enrichedItem.caption?.take(60),
                    timestampMs = enrichedItem.startTimeMs,
                )
            }
        }
    }

    private fun persistEngagementLocked(activeDao: MemoryVaultDao) {
        // Keep only the newest MAX_ENGAGEMENT_ENTRIES items matching current history.
        if (engagementByItemId.size > MAX_ENGAGEMENT_ENTRIES) {
            val activeIds = _screenItems.value.map { it.id }.toSet()
            val iter = engagementByItemId.keys.iterator()
            while (engagementByItemId.size > MAX_ENGAGEMENT_ENTRIES && iter.hasNext()) {
                val k = iter.next()
                if (k !in activeIds) iter.remove()
            }
            while (engagementByItemId.size > MAX_ENGAGEMENT_ENTRIES) {
                val firstKey = engagementByItemId.keys.firstOrNull() ?: break
                engagementByItemId.remove(firstKey)
            }
        }
        val root = JSONObject()
        for ((id, m) in engagementByItemId) {
            if (m.isEmpty()) continue
            root.put(
                id,
                JSONObject().apply {
                    m.views?.let { put("v", it) }
                    m.viewsRaw?.let { put("vr", it) }
                    m.likes?.let { put("l", it) }
                    m.likesRaw?.let { put("lr", it) }
                    m.comments?.let { put("c", it) }
                    m.commentsRaw?.let { put("cr", it) }
                    m.shares?.let { put("s", it) }
                    m.sharesRaw?.let { put("sr", it) }
                    m.reposts?.let { put("r", it) }
                    m.repostsRaw?.let { put("rr", it) }
                    m.saved?.let { put("sv", it) }
                    m.savedRaw?.let { put("svr", it) }
                    if (m.isSaved) put("sb", true)
                },
            )
        }
        runCatching { activeDao.setMeta(CaptureMetaEntity(META_ITEM_ENGAGEMENT, root.toString())) }
    }

    fun upsertScreenItems(items: List<ScreenItemRecord>) {
        if (items.isEmpty()) return
        dbExecutor.execute {
            synchronized(lock) {
                val activeDao = dao ?: return@execute
                runCatching { activeDao.upsertEvents(items.map { it.toEntity() }) }
                    .onFailure { lastError = "Failed to save media items: ${it.message}" }
                val incomingIds = items.map { it.id }.toSet()
                val updated = (_screenItems.value.filterNot { it.id in incomingIds } + items)
                    .sortedByDescending { it.startTimeMs }
                    .take(1_000)
                _screenItems.value = updated
                emitHealthLocked()
            }
        }
    }

    /**
     * Crops, compresses, deduplicates, encrypts a screenshot off the main thread,
     * and attaches it to the matching screen item inside SQLCipher.
     * Always recycles [softwareBitmap] after processing.
     */
    fun attachEncryptedScreenshot(
        itemId: String,
        softwareBitmap: Bitmap,
        cropBounds: Rect?,
        capturedAtMs: Long,
    ) {
        dbExecutor.execute {
            try {
                synchronized(lock) {
                    val activeDao = dao ?: return@execute
                    val saved = EncryptedImageStore.cropCompressAndSave(
                        context = appContext,
                        dao = activeDao,
                        sourceBitmap = softwareBitmap,
                        cropBounds = cropBounds,
                        capturedAtMs = capturedAtMs,
                    ) ?: return@execute

                    val existing = _screenItems.value.firstOrNull { it.id == itemId } ?: return@execute
                    val updatedItem = existing.copy(
                        uniqueImageId = saved.uniqueImageId,
                        encryptedSnapshotPath = saved.encryptedFilePath,
                    )
                    runCatching { activeDao.upsertEvent(updatedItem.toEntity()) }
                        .onFailure { lastError = "Failed to attach screenshot: ${it.message}" }
                    _screenItems.value = _screenItems.value.map {
                        if (it.id == itemId) updatedItem else it
                    }
                    emitHealthLocked()
                }
            } catch (e: Throwable) {
                lastError = "Screenshot encryption error: ${e.message}"
                emitHealthLocked()
            } finally {
                if (!softwareBitmap.isRecycled) softwareBitmap.recycle()
            }
        }
    }

    fun decodeSnapshot(encryptedFilePath: String, maxDimPx: Int = 0): Bitmap? =
        EncryptedImageStore.decodeEncryptedBitmap(encryptedFilePath, maxDimPx)

    fun recordNotification(record: app.mnemora.domain.CapturedNotificationRecord) {
        if (paused) return
        dbExecutor.execute {
            synchronized(lock) {
                val activeDao = dao ?: return@execute
                if (_notifications.value.any { it.dedupKey == record.dedupKey }) return@execute
                val existingInDb = runCatching { activeDao.findNotificationByDedupKey(record.dedupKey) }.getOrNull()
                if (existingInDb != null) return@execute
                runCatching { activeDao.upsertNotification(record.toEntity()) }
                    .onFailure { lastError = "Failed to save notification: ${it.message}" }
                _notifications.value = (listOf(record) + _notifications.value)
                    .sortedByDescending { it.postedAtMs }
                    .take(MAX_NOTIFICATIONS)
            }
        }
    }

    fun deleteNotification(id: String) {
        dbExecutor.execute {
            synchronized(lock) {
                runCatching { dao?.deleteNotificationById(id) }
                _notifications.value = _notifications.value.filterNot { it.id == id }
            }
        }
    }

    fun getPreferredBrowserPackage(): String? = preferredBrowserPkg

    fun setPreferredBrowserPackage(pkg: String?) {
        preferredBrowserPkg = pkg?.takeIf { it.isNotBlank() }
        dbExecutor.execute {
            synchronized(lock) {
                runCatching { dao?.setMeta(CaptureMetaEntity(META_PREFERRED_BROWSER, preferredBrowserPkg.orEmpty())) }
            }
        }
    }

    fun getEncryptedMeta(key: String): String? = synchronized(lock) {
        runCatching { dao?.getMeta(key) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    fun setEncryptedMeta(key: String, value: String) {
        dbExecutor.execute {
            synchronized(lock) {
                runCatching { dao?.setMeta(CaptureMetaEntity(key, value)) }
            }
        }
    }

    fun updateItemLink(itemId: String, url: String, linkOrigin: String, note: String? = null) {
        dbExecutor.execute {
            synchronized(lock) {
                val activeDao = dao ?: return@execute
                val existing = _screenItems.value.firstOrNull { it.id == itemId } ?: return@execute
                val updated = existing.copy(
                    urlOrDeepLink = url,
                    linkOrigin = linkOrigin,
                    caption = if (note != null) {
                        listOfNotNull(existing.caption?.takeIf { it.isNotBlank() }, note).distinct().joinToString(" · ")
                    } else {
                        existing.caption
                    },
                )
                runCatching { activeDao.upsertEvent(updated.toEntity()) }
                _screenItems.value = _screenItems.value.map { if (it.id == itemId) updated else it }
            }
        }
    }

    fun isFaceGroupingEnabled(): Boolean = faceGroupingEnabled

    fun setFaceGroupingEnabled(enabled: Boolean) {
        faceGroupingEnabled = enabled
        dbExecutor.execute {
            synchronized(lock) {
                runCatching { dao?.setMeta(CaptureMetaEntity(META_FACE_GROUPING, if (enabled) "1" else "0")) }
            }
        }
    }

    fun attachExactLinkToRecentItem(
        url: String,
        appLabel: String,
        nowMs: Long = System.currentTimeMillis(),
        windowMs: Long = 2 * 60 * 60_000L,
    ): Boolean {
        val windowStart = nowMs - windowMs
        val candidates = _screenItems.value
            .filter {
                (it.appLabel.equals(appLabel, ignoreCase = true) ||
                    it.appLabel.startsWith(appLabel, ignoreCase = true)) &&
                    it.startTimeMs >= windowStart
            }
            .sortedByDescending { it.startTimeMs }
        val target = candidates.firstOrNull { it.urlOrDeepLink.isNullOrBlank() || it.linkOrigin == "not_captured" }
            ?: candidates.firstOrNull()
            ?: return false
        val cleanUrl = app.mnemora.domain.BrowserAndLinkRules.cleanCanonicalUrl(url) ?: url
        updateItemLink(target.id, cleanUrl, "exact_share", "exact link attached")
        return true
    }

    fun attachExactLinkToRecentAnyPage(
        url: String,
        nowMs: Long = System.currentTimeMillis(),
        windowMs: Long = 2 * 60 * 60_000L,
    ): Boolean {
        val windowStart = nowMs - windowMs
        val browserLabels = setOf(
            "Chrome", "Brave", "Firefox", "Edge", "Samsung Internet", "Opera", "DuckDuckGo",
            "Google", "Google Go", "Google AI Studio", "Gemini", "Google Slides", "Google Docs",
            "Google Sheets", "Google Forms", "Google Drive", "Google Drive Folder", "NotebookLM",
            "Google Colab", "Files by Google",
        )
        val recent = _screenItems.value
            .filter { it.startTimeMs >= windowStart }
            .sortedByDescending { it.startTimeMs }
        val target = recent.firstOrNull {
            (it.urlOrDeepLink.isNullOrBlank() || it.linkOrigin == "not_captured") &&
                (it.contentType == "page" || it.appLabel in browserLabels)
        }
            ?: recent.firstOrNull { it.contentType == "page" || it.appLabel in browserLabels }
            ?: recent.firstOrNull { it.urlOrDeepLink.isNullOrBlank() || it.linkOrigin == "not_captured" }
            ?: return false
        val cleanUrl = app.mnemora.domain.BrowserAndLinkRules.cleanCanonicalUrl(url) ?: url
        updateItemLink(target.id, cleanUrl, "exact_share", "exact link attached")
        return true
    }

    fun pauseFor15Minutes(nowMs: Long = System.currentTimeMillis()) = pauseForDuration(15 * 60_000L, nowMs)

    fun pauseFor1Hour(nowMs: Long = System.currentTimeMillis()) = pauseForDuration(60 * 60_000L, nowMs)

    private fun pauseForDuration(durationMs: Long, nowMs: Long = System.currentTimeMillis()) {
        val until = nowMs + durationMs
        pauseUntilMs = until
        dbExecutor.execute {
            synchronized(lock) {
                runCatching { dao?.setMeta(CaptureMetaEntity(META_PAUSE_UNTIL_MS, until.toString())) }
            }
        }
        setPaused(true, nowMs)
    }

    fun forgetLast15Minutes(nowMs: Long = System.currentTimeMillis(), onComplete: (() -> Unit)? = null) =
        forgetRange(nowMs - 15 * 60_000L, nowMs, onComplete)

    fun forgetLastHour(nowMs: Long = System.currentTimeMillis(), onComplete: (() -> Unit)? = null) =
        forgetRange(nowMs - 60 * 60_000L, nowMs, onComplete)

    fun forgetLastDay(nowMs: Long = System.currentTimeMillis(), onComplete: (() -> Unit)? = null) =
        forgetRange(nowMs - 24 * 60 * 60_000L, nowMs, onComplete)

    private fun forgetRange(startMs: Long, endMs: Long, onComplete: (() -> Unit)? = null) {
        dbExecutor.execute {
            synchronized(lock) {
                val activeDao = dao ?: return@execute
                runCatching { activeDao.deleteEventsInRange(startMs, endMs) }
                runCatching { activeDao.deleteNotificationsInRange(startMs, endMs) }
                val doomedImages = runCatching { activeDao.getImagesInRange(startMs, endMs) }.getOrDefault(emptyList())
                for (img in doomedImages) {
                    EncryptedImageStore.deleteEncryptedFile(img.encryptedFilePath)
                    runCatching { activeDao.deleteImageById(img.id) }
                }
                appendGapLocked(
                    CaptureGapRecord(
                        id = "gap-${UUID.randomUUID()}",
                        startTimeMs = startMs,
                        endTimeMs = endMs,
                        reason = "forgotten",
                    )
                )
                _switches.value = AppSwitchSequence.normalizeAndNumber(
                    runCatching { activeDao.getAllAppSwitches().map { it.toSwitchDomain() } }.getOrDefault(emptyList())
                )
                _screenItems.value = runCatching { activeDao.getRecentScreenItems().map { it.toScreenItemDomain() } }
                    .getOrDefault(emptyList())
                _notifications.value = runCatching { activeDao.getRecentNotifications(MAX_NOTIFICATIONS).map { it.toDomain() } }
                    .getOrDefault(emptyList())
                emitHealthLocked()
            }
            onComplete?.invoke()
        }
    }

    fun getUserExcludedPackages(): Set<String> = userExcludedPackages

    fun setUserExcludedPackages(packages: Set<String>) {
        val normalized = packages.map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
        userExcludedPackages = normalized
        dbExecutor.execute {
            synchronized(lock) {
                runCatching { dao?.setMeta(CaptureMetaEntity(META_EXCLUDED_PKGS, normalized.joinToString(","))) }
            }
        }
    }

    fun getStorageLimitMb(): Int = storageLimitMb

    fun setStorageLimitMb(limitMb: Int) {
        storageLimitMb = limitMb.coerceIn(50, 10_000)
        dbExecutor.execute {
            synchronized(lock) {
                runCatching { dao?.setMeta(CaptureMetaEntity(META_STORAGE_LIMIT_MB, storageLimitMb.toString())) }
            }
            enforceRetentionPolicySync()
        }
    }

    fun getAutoDeleteDays(): Int = autoDeleteDays

    fun setAutoDeleteDays(days: Int) {
        autoDeleteDays = days.coerceIn(7, 3_650)
        dbExecutor.execute {
            synchronized(lock) {
                runCatching { dao?.setMeta(CaptureMetaEntity(META_AUTO_DELETE_DAYS, autoDeleteDays.toString())) }
            }
            enforceRetentionPolicySync()
        }
    }

    fun setOnboardingSeen() {
        _onboardingSeen.value = true
        dbExecutor.execute {
            synchronized(lock) {
                runCatching { dao?.setMeta(CaptureMetaEntity(META_ONBOARDING_SEEN, "1")) }
            }
        }
    }

    fun setThemeMode(mode: String) {
        val safe = if (mode in setOf("system", "light", "dark")) mode else "light"
        _themeMode.value = safe
        dbExecutor.execute {
            synchronized(lock) {
                runCatching { dao?.setMeta(CaptureMetaEntity(META_THEME_MODE, safe)) }
            }
        }
    }

    fun isBiometricLockEnabled(): Boolean = biometricLockEnabled

    fun setBiometricLockEnabled(enabled: Boolean) {
        biometricLockEnabled = enabled
        _biometricLockEnabled.value = enabled
        dbExecutor.execute {
            synchronized(lock) {
                runCatching { dao?.setMeta(CaptureMetaEntity(META_BIOMETRIC_LOCK, if (enabled) "1" else "0")) }
            }
        }
    }

    fun hasAppPinConfigured(): Boolean = !appPinSalt.isNullOrBlank() && !appPinHash.isNullOrBlank()

    fun setAppPin(pin: String): Boolean {
        val trimmed = pin.trim()
        if (!app.mnemora.domain.AppPinRules.isValidPin(trimmed)) return false
        val cred = app.mnemora.domain.AppPinRules.createCredential(trimmed)
        appPinSalt = cred.saltBase64
        appPinHash = cred.hashBase64
        _hasAppPin.value = true
        // Automatically engage app lock when the user sets a Mnemora PIN so the app never opens unlocked.
        biometricLockEnabled = true
        _biometricLockEnabled.value = true
        dbExecutor.execute {
            synchronized(lock) {
                runCatching {
                    dao?.setMeta(CaptureMetaEntity(META_APP_PIN_SALT, cred.saltBase64))
                    dao?.setMeta(CaptureMetaEntity(META_APP_PIN_HASH, cred.hashBase64))
                    dao?.setMeta(CaptureMetaEntity(META_BIOMETRIC_LOCK, "1"))
                }
            }
        }
        return true
    }

    fun clearAppPin() {
        appPinSalt = null
        appPinHash = null
        _hasAppPin.value = false
        dbExecutor.execute {
            synchronized(lock) {
                runCatching {
                    dao?.setMeta(CaptureMetaEntity(META_APP_PIN_SALT, ""))
                    dao?.setMeta(CaptureMetaEntity(META_APP_PIN_HASH, ""))
                }
            }
        }
    }

    fun verifyAppPin(pin: String): Boolean =
        app.mnemora.domain.AppPinRules.verifyPin(pin.trim(), appPinSalt, appPinHash)

    fun toggleStarItem(itemId: String) {
        if (itemId.isBlank()) return
        val next = _starredItemIds.value.toMutableSet()
        if (!next.add(itemId)) next.remove(itemId)
        val snapshot = next.toSet()
        _starredItemIds.value = snapshot
        dbExecutor.execute {
            synchronized(lock) {
                val arr = JSONArray()
                snapshot.forEach { arr.put(it) }
                runCatching { dao?.setMeta(CaptureMetaEntity(META_STARRED_ITEM_IDS, arr.toString())) }
            }
        }
    }

    fun setItemNote(itemId: String, note: String) {
        if (itemId.isBlank()) return
        val trimmed = note.trim().take(500)
        val next = _itemNotes.value.toMutableMap()
        if (trimmed.isEmpty()) {
            next.remove(itemId)
        } else {
            next[itemId] = trimmed
            while (next.size > MAX_ITEM_NOTES) {
                val first = next.keys.firstOrNull() ?: break
                next.remove(first)
            }
        }
        val snapshot = next.toMap()
        _itemNotes.value = snapshot
        dbExecutor.execute {
            synchronized(lock) {
                val obj = JSONObject()
                for ((k, v) in snapshot) obj.put(k, v)
                runCatching { dao?.setMeta(CaptureMetaEntity(META_ITEM_NOTES, obj.toString())) }
            }
        }
    }

    fun deleteScreenItem(itemId: String) {
        if (itemId.isBlank()) return
        dbExecutor.execute {
            synchronized(lock) {
                val activeDao = dao ?: return@execute
                val removed = _screenItems.value.firstOrNull { it.id == itemId }
                runCatching { activeDao.deleteEventById(itemId) }
                val remainingItems = _screenItems.value.filterNot { it.id == itemId }
                _screenItems.value = remainingItems

                val removedPath = removed?.encryptedSnapshotPath
                if (!removedPath.isNullOrBlank()) {
                    val stillReferenced = remainingItems.any { it.encryptedSnapshotPath == removedPath }
                    if (!stillReferenced) {
                        runCatching { File(removedPath).delete() }
                    }
                }

                if (engagementByItemId.remove(itemId) != null) {
                    persistEngagementLocked(activeDao)
                }

                val nextStars = _starredItemIds.value - itemId
                if (nextStars.size != _starredItemIds.value.size) {
                    _starredItemIds.value = nextStars
                    val arr = JSONArray()
                    nextStars.forEach { arr.put(it) }
                    runCatching { activeDao.setMeta(CaptureMetaEntity(META_STARRED_ITEM_IDS, arr.toString())) }
                }

                if (_itemNotes.value.containsKey(itemId)) {
                    val nextNotes = _itemNotes.value - itemId
                    _itemNotes.value = nextNotes
                    val obj = JSONObject()
                    for ((k, v) in nextNotes) obj.put(k, v)
                    runCatching { activeDao.setMeta(CaptureMetaEntity(META_ITEM_NOTES, obj.toString())) }
                }
            }
        }
    }

    fun estimateSnapshotStorageMb(): Float {
        val dir = File(appContext.noBackupFilesDir, "snapshots")
        val bytes = dir.listFiles()?.sumOf { it.length() } ?: 0L
        return bytes / (1024f * 1024f)
    }

    fun toggleItemTag(itemId: String, rawTag: String) {
        val tag = rawTag.trim().take(24)
        if (itemId.isBlank() || tag.isBlank()) return
        val next = _itemTags.value.toMutableMap()
        val currentSet = next[itemId]?.toMutableSet() ?: mutableSetOf()
        if (!currentSet.add(tag)) currentSet.remove(tag)
        if (currentSet.isEmpty()) next.remove(itemId) else next[itemId] = currentSet.toSet()
        val snapshot = next.toMap()
        _itemTags.value = snapshot
        dbExecutor.execute {
            synchronized(lock) {
                val obj = JSONObject()
                for ((k, tags) in snapshot) {
                    val arr = JSONArray()
                    tags.forEach { arr.put(it) }
                    obj.put(k, arr)
                }
                runCatching { dao?.setMeta(CaptureMetaEntity(META_ITEM_TAGS, obj.toString())) }
            }
        }
    }

    fun enforceRetentionPolicySync() {
        // Data deletion is permanently disabled — all captured history, notifications, and snapshots are preserved locally.
    }

    fun saveAskAnswer(answer: app.mnemora.domain.MemoryQueryAnswer) {
        val current = listOf(answer) + _askHistory.value.filterNot { it.id == answer.id }
        _askHistory.value = current.take(100)
        dbExecutor.execute {
            synchronized(lock) {
                runCatching {
                    dao?.upsertAskHistory(
                        AskHistoryEntity(
                            id = answer.id,
                            question = answer.question,
                            answer = answer.summary,
                            matchedEventIdsCsv = answer.matches.joinToString(",") { it.id },
                            createdAtMs = answer.createdAtMs,
                        )
                    )
                }
            }
        }
    }

    fun runPendingImageAnalysisAsync(
        onComplete: ((ImageAnalysisRunResult) -> Unit)? = null,
    ) {
        imageAnalysisExecutor.execute {
            val result = runPendingImageAnalysisDetailed()
            if (onComplete != null) {
                mainHandler.post { onComplete(result) }
            }
        }
    }

    fun runPendingImageAnalysisSync(): Int = runPendingImageAnalysisDetailed().newlyAnalyzed

    fun runPendingImageAnalysisDetailed(): ImageAnalysisRunResult {
        val snapshotItems = _screenItems.value.filter { !it.encryptedSnapshotPath.isNullOrBlank() }
        val existingSnapshot = _imageAnalyses.value
        val alreadyReadyItems = snapshotItems.filter { item ->
            val key = item.uniqueImageId ?: item.id
            existingSnapshot.containsKey(key)
        }
        if (!imageAnalysisRunning.compareAndSet(false, true)) {
            return ImageAnalysisRunResult(
                newlyAnalyzed = 0,
                alreadyAnalyzed = alreadyReadyItems.size,
                totalWithSnapshots = snapshotItems.size,
                failed = 0,
                busy = true,
                readyItems = alreadyReadyItems,
            )
        }
        try {
            val existingMap = _imageAnalyses.value.toMutableMap()
            val newlyItems = mutableListOf<ScreenItemRecord>()
            val allReadyItems = mutableListOf<ScreenItemRecord>()
            var analyzed = 0
            var already = 0
            var failed = 0
            var lastError: String? = null
            for (item in snapshotItems) {
                val imgId = item.uniqueImageId ?: item.id
                val encPath = item.encryptedSnapshotPath ?: continue
                if (existingMap.containsKey(imgId)) {
                    already++
                    allReadyItems.add(item)
                    continue
                }
                var decodeFailedMsg: String? = null
                val bmp = runCatching { EncryptedImageStore.decodeEncryptedBitmap(encPath) }
                    .onFailure { err ->
                        decodeFailedMsg = err.message ?: "Could not decrypt snapshot."
                    }
                    .getOrNull()
                if (bmp == null) {
                    failed++
                    lastError = decodeFailedMsg ?: "Snapshot file missing or unreadable."
                    continue
                }
                try {
                    val res = app.mnemora.capture.OnDeviceImageAnalyzer.analyze(
                        uniqueImageId = imgId,
                        bitmap = bmp,
                        appLabel = item.appLabel,
                        contentType = item.contentType,
                    )
                    existingMap[imgId] = res
                    _imageAnalyses.value = existingMap.toMap()
                    val payload = JSONObject().apply {
                        put("colours", JSONArray(res.dominantColours))
                        put("desc", res.description)
                        put("uncertain", res.uncertain)
                        put("at", res.analyzedAtMs)
                        put("ocr", res.ocrText)
                        put("labels", JSONArray(res.labels))
                    }.toString()
                    dbExecutor.execute {
                        synchronized(lock) {
                            runCatching { dao?.setMeta(CaptureMetaEntity("img_an_$imgId", payload)) }
                        }
                    }
                    analyzed++
                    newlyItems.add(item)
                    allReadyItems.add(item)
                } catch (e: Throwable) {
                    failed++
                    lastError = e.message ?: "On-device image analysis failed."
                } finally {
                    if (!bmp.isRecycled) bmp.recycle()
                }
            }
            return ImageAnalysisRunResult(
                newlyAnalyzed = analyzed,
                alreadyAnalyzed = already,
                totalWithSnapshots = snapshotItems.size,
                failed = failed,
                lastError = lastError,
                newlyAnalyzedItems = newlyItems,
                readyItems = allReadyItems,
            )
        } finally {
            imageAnalysisRunning.set(false)
        }
    }

    fun mergeImportedSwitches(
        incoming: List<AppSwitchRecord>,
        syncTimestampMs: Long = System.currentTimeMillis(),
    ): Int {
        val beforeCount = _switches.value.size
        dbExecutor.execute {
            synchronized(lock) {
                lastSyncMs = syncTimestampMs
                if (incoming.isEmpty()) {
                    persistMetaLocked()
                    emitHealthLocked()
                    return@execute
                }
                val labeled = incoming.map { record ->
                    if (record.appLabel.isBlank()) {
                        record.copy(appLabel = resolveAppLabel(record.packageName))
                    } else {
                        record
                    }
                }
                val combined = AppSwitchSequence.normalizeAndNumber(_switches.value + labeled)
                persistAllSwitchesLocked(combined)
                _switches.value = combined
                persistMetaLocked()
                lastError = null
                emitHealthLocked()
            }
        }
        return (incoming.size.coerceAtLeast(0)).takeIf { beforeCount >= 0 } ?: 0
    }

    fun recordGap(startTimeMs: Long, endTimeMs: Long, reason: String) {
        if (endTimeMs <= startTimeMs + 1_000L) return
        dbExecutor.execute {
            synchronized(lock) {
                appendGapLocked(
                    CaptureGapRecord(
                        id = "gap-${UUID.randomUUID()}",
                        startTimeMs = startTimeMs,
                        endTimeMs = endTimeMs,
                        reason = reason,
                    )
                )
                emitHealthLocked()
            }
        }
    }

    private val appLabelCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun resolveAppLabel(packageName: String): String {
        appLabelCache[packageName]?.let { return it }
        app.mnemora.domain.GoogleAppNameResolver.labelForPackage(packageName)?.let {
            appLabelCache[packageName] = it
            return it
        }
        if (app.mnemora.capture.AppAdapterRegistry.hasCuratedAdapter(packageName)) {
            val curated = app.mnemora.capture.AppAdapterRegistry.forPackage(packageName).appLabel
            if (curated.isNotBlank()) {
                appLabelCache[packageName] = curated
                return curated
            }
        }
        val pm = appContext.packageManager
        val resolved = try {
            val info = pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            pm.getApplicationLabel(info).toString().ifBlank { packageName }
        } catch (_: NoSuchMethodError) {
            @Suppress("DEPRECATION")
            runCatching {
                val info = pm.getApplicationInfo(packageName, 0)
                pm.getApplicationLabel(info).toString().ifBlank { packageName }
            }.getOrDefault(packageName)
        } catch (_: Throwable) {
            packageName
        }
        if (resolved.isNotBlank() && resolved != packageName) {
            appLabelCache[packageName] = resolved
        }
        return resolved
    }

    private fun initializeVault() {
        synchronized(lock) {
            try {
                val db = EncryptedVaultDatabase.get(appContext)
                val activeDao = db.vaultDao()
                dao = activeDao
                databaseEncrypted = true

                migratePhase0FilesIfPresent(activeDao)

                paused = activeDao.getMeta(META_PAUSED) == "1"
                pausedAtMs = activeDao.getMeta(META_PAUSED_AT_MS)?.toLongOrNull()
                lastSyncMs = activeDao.getMeta(META_LAST_SYNC_MS)?.toLongOrNull()
                preferredBrowserPkg = activeDao.getMeta(META_PREFERRED_BROWSER)?.takeIf { it.isNotBlank() }
                faceGroupingEnabled = activeDao.getMeta(META_FACE_GROUPING) == "1"
                pauseUntilMs = activeDao.getMeta(META_PAUSE_UNTIL_MS)?.toLongOrNull()
                userExcludedPackages = activeDao.getMeta(META_EXCLUDED_PKGS)
                    ?.split(',')
                    ?.map { it.trim().lowercase() }
                    ?.filter { it.isNotBlank() }
                    ?.toSet()
                    ?: emptySet()
                storageLimitMb = activeDao.getMeta(META_STORAGE_LIMIT_MB)?.toIntOrNull()?.coerceIn(50, 10_000) ?: 500
                autoDeleteDays = activeDao.getMeta(META_AUTO_DELETE_DAYS)?.toIntOrNull()?.coerceIn(7, 3_650) ?: 90
                // Never chosen yet: lock by default when the phone has a screen lock.
                biometricLockEnabled = activeDao.getMeta(META_BIOMETRIC_LOCK)?.let { it == "1" }
                    ?: (appContext.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceSecure == true)
                _biometricLockEnabled.value = biometricLockEnabled
                appPinSalt = activeDao.getMeta(META_APP_PIN_SALT)?.takeIf { it.isNotBlank() }
                appPinHash = activeDao.getMeta(META_APP_PIN_HASH)?.takeIf { it.isNotBlank() }
                _hasAppPin.value = hasAppPinConfigured()
                _themeMode.value = activeDao.getMeta(META_THEME_MODE)?.takeIf { it in setOf("system", "light", "dark") } ?: "light"
                val rawStars = activeDao.getMeta(META_STARRED_ITEM_IDS)?.takeIf { it.isNotBlank() }
                _starredItemIds.value = if (rawStars != null) {
                    runCatching {
                        val arr = JSONArray(rawStars)
                        buildSet {
                            for (i in 0 until arr.length()) {
                                val id = arr.optString(i)
                                if (id.isNotBlank()) add(id)
                            }
                        }
                    }.getOrDefault(emptySet())
                } else {
                    emptySet()
                }
                val rawNotes = activeDao.getMeta(META_ITEM_NOTES)?.takeIf { it.isNotBlank() }
                _itemNotes.value = if (rawNotes != null) {
                    runCatching {
                        val obj = JSONObject(rawNotes)
                        val loaded = mutableMapOf<String, String>()
                        val keys = obj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val v = obj.optString(k).trim()
                            if (k.isNotBlank() && v.isNotBlank()) loaded[k] = v
                        }
                        loaded.toMap()
                    }.getOrDefault(emptyMap())
                } else {
                    emptyMap()
                }
                val rawTags = activeDao.getMeta(META_ITEM_TAGS)?.takeIf { it.isNotBlank() }
                _itemTags.value = if (rawTags != null) {
                    runCatching {
                        val obj = JSONObject(rawTags)
                        val loaded = mutableMapOf<String, Set<String>>()
                        val keys = obj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val arr = obj.optJSONArray(k) ?: continue
                            val set = buildSet {
                                for (i in 0 until arr.length()) {
                                    val t = arr.optString(i).trim()
                                    if (t.isNotBlank()) add(t)
                                }
                            }
                            if (k.isNotBlank() && set.isNotEmpty()) loaded[k] = set
                        }
                        loaded.toMap()
                    }.getOrDefault(emptyMap())
                } else {
                    emptyMap()
                }
                _onboardingSeen.value = activeDao.getMeta(META_ONBOARDING_SEEN) == "1"
                firstRunExclusionsCompleted = activeDao.getMeta(META_FIRST_RUN_DONE) == "1"
                _firstRunExclusionsDone.value = firstRunExclusionsCompleted
                autoUpdateEnabledFlag = activeDao.getMeta(META_AUTO_UPDATE_CHECK) != "0"
                _autoUpdateEnabled.value = autoUpdateEnabledFlag
                autoDownloadWifiFlag = activeDao.getMeta(META_AUTO_UPDATE_WIFI_DL) != "0"
                _autoDownloadOnWifi.value = autoDownloadWifiFlag
                lastNotifiedUpdateBuild = activeDao.getMeta(META_LAST_NOTIFIED_UPDATE_BUILD)?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                intruderSelfieFlag = activeDao.getMeta(META_INTRUDER_SELFIE_ENABLED) == "1"
                _intruderSelfieEnabled.value = intruderSelfieFlag
                val rawAlerts = activeDao.getMeta(META_INTRUDER_ALERTS)?.takeIf { it.isNotBlank() }
                _intruderAlerts.value = if (rawAlerts != null) {
                    runCatching {
                        val arr = JSONArray(rawAlerts)
                        app.mnemora.domain.IntruderAlertRules.pruneAlerts(
                            buildList {
                                for (i in 0 until arr.length()) {
                                    val o = arr.getJSONObject(i)
                                    add(
                                        app.mnemora.domain.IntruderAlertRecord(
                                            id = o.optString("id", "alert-$i"),
                                            timestampMs = o.optLong("t", 0L),
                                            timezoneId = o.optString("tz", ZoneId.systemDefault().id),
                                            reason = o.optString("r", "failed_auth"),
                                            failedAttempts = o.optInt("f", 1),
                                            encryptedPhotoPath = o.optString("p").takeIf { it.isNotBlank() },
                                        )
                                    )
                                }
                            }
                        )
                    }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
                _captureCheckReport.value = activeDao.getMeta(META_CAPTURE_CHECK)?.takeIf { it.isNotBlank() }
                val rawMisses = activeDao.getMeta(META_CAPTURE_MISSES)?.takeIf { it.isNotBlank() }
                _captureMisses.value = if (rawMisses != null) {
                    runCatching {
                        val arr = JSONArray(rawMisses)
                        buildList {
                            for (i in 0 until arr.length()) {
                                val o = arr.getJSONObject(i)
                                add(
                                    app.mnemora.domain.CaptureMissRecord(
                                        timestampMs = o.optLong("t", 0L),
                                        packageName = o.optString("p", "unknown"),
                                        className = o.optString("c", "unknown"),
                                    )
                                )
                            }
                        }
                    }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }

                val switchEntities = activeDao.getAllAppSwitches()
                _switches.value = AppSwitchSequence.normalizeAndNumber(switchEntities.map { it.toSwitchDomain() })

                val rawEngagement = activeDao.getMeta(META_ITEM_ENGAGEMENT)?.takeIf { it.isNotBlank() }
                engagementByItemId.clear()
                if (rawEngagement != null) {
                    runCatching {
                        val obj = JSONObject(rawEngagement)
                        val keys = obj.keys()
                        while (keys.hasNext()) {
                            val id = keys.next()
                            val o = obj.optJSONObject(id) ?: continue
                            val metrics = app.mnemora.domain.EngagementMetrics(
                                likes = if (o.has("l") && !o.isNull("l")) o.optLong("l") else null,
                                likesRaw = o.optString("lr").takeIf { it.isNotBlank() },
                                comments = if (o.has("c") && !o.isNull("c")) o.optLong("c") else null,
                                commentsRaw = o.optString("cr").takeIf { it.isNotBlank() },
                                shares = if (o.has("s") && !o.isNull("s")) o.optLong("s") else null,
                                sharesRaw = o.optString("sr").takeIf { it.isNotBlank() },
                                reposts = if (o.has("r") && !o.isNull("r")) o.optLong("r") else null,
                                repostsRaw = o.optString("rr").takeIf { it.isNotBlank() },
                                views = if (o.has("v") && !o.isNull("v")) o.optLong("v") else null,
                                viewsRaw = o.optString("vr").takeIf { it.isNotBlank() },
                                saved = if (o.has("sv") && !o.isNull("sv")) o.optLong("sv") else null,
                                savedRaw = o.optString("svr").takeIf { it.isNotBlank() },
                                isSaved = o.optBoolean("sb", false),
                            )
                            if (!metrics.isEmpty()) {
                                engagementByItemId[id] = metrics
                            }
                        }
                    }
                }

                val itemEntities = activeDao.getRecentScreenItems()
                _screenItems.value = itemEntities.map { ent ->
                    val domain = ent.toScreenItemDomain()
                    val legacy = engagementByItemId[ent.id]
                    val mergedEng = when {
                        domain.engagement != null && legacy != null -> legacy.mergeWith(domain.engagement)
                        domain.engagement != null -> domain.engagement
                        else -> legacy
                    }
                    domain.copy(engagement = mergedEng?.takeUnless { it.isEmpty() })
                }

                val loadedAnalyses = mutableMapOf<String, app.mnemora.domain.ImageAnalysisResult>()
                for (item in _screenItems.value) {
                    val imgId = item.uniqueImageId ?: continue
                    if (loadedAnalyses.containsKey(imgId)) continue
                    val raw = activeDao.getMeta("img_an_$imgId")?.takeIf { it.isNotBlank() } ?: continue
                    runCatching {
                        val obj = JSONObject(raw)
                        val coloursArr = obj.optJSONArray("colours")
                        val colours = mutableListOf<String>()
                        if (coloursArr != null) {
                            for (i in 0 until coloursArr.length()) colours.add(coloursArr.optString(i))
                        }
                        val labelsArr = obj.optJSONArray("labels")
                        val labels = mutableListOf<String>()
                        if (labelsArr != null) {
                            for (i in 0 until labelsArr.length()) labels.add(labelsArr.optString(i))
                        }
                        loadedAnalyses[imgId] = app.mnemora.domain.ImageAnalysisResult(
                            uniqueImageId = imgId,
                            dominantColours = colours,
                            description = obj.optString("desc"),
                            uncertain = obj.optBoolean("uncertain", true),
                            analyzedAtMs = obj.optLong("at", 0L),
                            ocrText = obj.optString("ocr"),
                            labels = labels,
                        )
                    }
                }
                _imageAnalyses.value = loadedAnalyses

                val gapEntities = activeDao.getAllGaps()
                _gaps.value = gapEntities.map { it.toDomain() }.sortedByDescending { it.startTimeMs }

                _notifications.value = runCatching {
                    activeDao.getRecentNotifications(MAX_NOTIFICATIONS).map { it.toDomain() }
                }.getOrDefault(emptyList())

                val askRows = activeDao.getRecentAskHistory()
                _askHistory.value = askRows.map { row ->
                    val matchedIds = row.matchedEventIdsCsv.split(',').filter { it.isNotBlank() }.toSet()
                    val rebuiltMatches = _screenItems.value
                        .filter { it.id in matchedIds }
                        .map { it ->
                            app.mnemora.domain.QueryMatchItem(
                                id = it.id,
                                appLabel = it.appLabel,
                                contentType = it.contentType,
                                title = it.title ?: it.caption ?: it.fileName ?: "${it.appLabel} ${it.contentType}",
                                accountOrChannel = it.accountOrChannel,
                                startTimeMs = it.startTimeMs,
                                timezoneId = it.timezoneId,
                                urlOrDeepLink = it.urlOrDeepLink,
                                linkOrigin = it.linkOrigin,
                                encryptedSnapshotPath = it.encryptedSnapshotPath,
                                description = it.uniqueImageId?.let { id -> loadedAnalyses[id]?.description },
                                matchReason = "saved answer source",
                            )
                        }
                    app.mnemora.domain.MemoryQueryAnswer(
                        id = row.id,
                        question = row.question,
                        summary = row.answer,
                        matches = rebuiltMatches,
                        overlappingGaps = emptyList(),
                        createdAtMs = row.createdAtMs,
                    )
                }
                lastError = null
            } catch (e: Throwable) {
                databaseEncrypted = false
                dao = null
                lastError = "Encrypted database failed to open: ${e.javaClass.simpleName}: ${e.message}"
            }
            emitHealthLocked()
            _vaultReady.value = true
        }
    }

    private fun migratePhase0FilesIfPresent(activeDao: MemoryVaultDao) {
        val switchesFile = File(appContext.filesDir, "phase0_app_switches.json")
        val gapsFile = File(appContext.filesDir, "phase0_capture_gaps.json")
        val stateFile = File(appContext.filesDir, "phase0_capture_state.json")

        if (switchesFile.exists()) {
            runCatching {
                val arr = JSONArray(switchesFile.readText(Charsets.UTF_8))
                val entities = mutableListOf<MemoryEventEntity>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    entities.add(
                        MemoryEventEntity(
                            id = obj.getString("id"),
                            startTimeMs = obj.getLong("startTimeMs"),
                            endTimeMs = if (obj.has("endTimeMs") && !obj.isNull("endTimeMs")) {
                                obj.optLong("endTimeMs")
                            } else null,
                            timezoneId = obj.optString("timezoneId", ZoneId.systemDefault().id),
                            appLabel = obj.optString("appLabel", obj.getString("packageName")),
                            packageName = obj.getString("packageName"),
                            sourceOrigin = obj.optString("sourceOrigin", "usage_events"),
                            eventKind = "app_switch",
                        )
                    )
                }
                if (entities.isNotEmpty()) activeDao.upsertEvents(entities)
                switchesFile.delete()
            }
        }

        if (gapsFile.exists()) {
            runCatching {
                val arr = JSONArray(gapsFile.readText(Charsets.UTF_8))
                val gapEntities = mutableListOf<CaptureGapEntity>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    gapEntities.add(
                        CaptureGapEntity(
                            id = obj.getString("id"),
                            startTimeMs = obj.getLong("startTimeMs"),
                            endTimeMs = obj.getLong("endTimeMs"),
                            reason = obj.optString("reason", "service_stopped"),
                        )
                    )
                }
                if (gapEntities.isNotEmpty()) activeDao.upsertGaps(gapEntities)
                gapsFile.delete()
            }
        }

        if (stateFile.exists()) {
            runCatching {
                val obj = JSONObject(stateFile.readText(Charsets.UTF_8))
                activeDao.setMeta(CaptureMetaEntity(META_PAUSED, if (obj.optBoolean("paused", false)) "1" else "0"))
                if (obj.has("pausedAtMs") && !obj.isNull("pausedAtMs")) {
                    activeDao.setMeta(CaptureMetaEntity(META_PAUSED_AT_MS, obj.optLong("pausedAtMs").toString()))
                }
                if (obj.has("lastSyncMs") && !obj.isNull("lastSyncMs")) {
                    activeDao.setMeta(CaptureMetaEntity(META_LAST_SYNC_MS, obj.optLong("lastSyncMs").toString()))
                }
                stateFile.delete()
            }
        }
    }

    private fun closeLastOpenSwitchLocked(endTimeMs: Long) {
        val current = _switches.value.toMutableList()
        val last = current.lastOrNull() ?: return
        if (last.endTimeMs == null && endTimeMs >= last.startTimeMs) {
            val closed = last.copy(endTimeMs = endTimeMs)
            current[current.lastIndex] = closed
            runCatching { dao?.upsertEvent(closed.toEntity()) }
            _switches.value = current
        }
    }

    private fun appendGapLocked(gap: CaptureGapRecord) {
        val updated = (_gaps.value + gap).sortedByDescending { it.startTimeMs }.take(500)
        runCatching { dao?.upsertGap(gap.toEntity()) }
            .onFailure { lastError = "Failed to save gap to encrypted DB: ${it.message}" }
        _gaps.value = updated
    }

    private fun persistSwitchesLocked(normalized: List<AppSwitchRecord>, previousLast: AppSwitchRecord?) {
        val activeDao = dao ?: return
        try {
            val tail = normalized.takeLast(2).map { it.toEntity() }
            if (tail.isNotEmpty()) activeDao.upsertEvents(tail)
            if (previousLast != null && tail.none { it.id == previousLast.id }) {
                normalized.firstOrNull { it.id == previousLast.id }?.let { activeDao.upsertEvent(it.toEntity()) }
            }
        } catch (e: Throwable) {
            lastError = "Failed to write to encrypted DB: ${e.message}"
        }
    }

    private fun persistAllSwitchesLocked(records: List<AppSwitchRecord>) {
        val activeDao = dao ?: return
        try {
            activeDao.upsertEvents(records.map { it.toEntity() })
        } catch (e: Throwable) {
            lastError = "Failed to sync switches to encrypted DB: ${e.message}"
        }
    }

    private fun persistMetaLocked() {
        val activeDao = dao ?: return
        try {
            activeDao.setMeta(CaptureMetaEntity(META_PAUSED, if (paused) "1" else "0"))
            activeDao.setMeta(CaptureMetaEntity(META_PAUSED_AT_MS, pausedAtMs?.toString() ?: ""))
            activeDao.setMeta(CaptureMetaEntity(META_LAST_SYNC_MS, lastSyncMs?.toString() ?: ""))
        } catch (e: Throwable) {
            lastError = "Failed to save capture metadata: ${e.message}"
        }
    }

    private fun emitHealthLocked() {
        val last = _switches.value.lastOrNull()
        _health.value = CaptureHealthState(
            isPaused = paused,
            accessibilityConnected = accessibilityConnected,
            databaseEncrypted = databaseEncrypted,
            lastSwitchMs = last?.startTimeMs,
            lastAppLabel = last?.appLabel,
            lastPackageName = last?.packageName,
            lastSourceOrigin = last?.sourceOrigin,
            totalSwitches = _switches.value.size,
            lastSyncMs = lastSyncMs,
            lastPassNodes = lastPassNodes,
            lastPassMs = lastPassMs,
            lastError = lastError,
        )
    }

    private fun MemoryEventEntity.toSwitchDomain(): AppSwitchRecord = AppSwitchRecord(
        id = id,
        stepNumber = 0,
        packageName = packageName,
        appLabel = appLabel,
        startTimeMs = startTimeMs,
        endTimeMs = endTimeMs,
        timezoneId = timezoneId,
        sourceOrigin = sourceOrigin,
        screenTitle = screenTitle,
        accountOrChat = accountOrChat,
        folder = folder,
        urlOrDeepLink = urlOrDeepLink,
        linkOrigin = linkOrigin,
        openedViaLink = openedViaLink,
        searchWords = searchWords,
        skimmed = skimmed,
    )

    private fun MemoryEventEntity.toScreenItemDomain(): ScreenItemRecord = ScreenItemRecord(
        id = id,
        eventKind = eventKind,
        contentType = contentType ?: "item",
        packageName = packageName,
        appLabel = appLabel,
        title = screenTitle,
        caption = captionText,
        accountOrChannel = accountOrChat,
        folder = folder,
        fileName = fileName,
        urlOrDeepLink = urlOrDeepLink,
        linkOrigin = linkOrigin,
        searchWords = searchWords,
        startTimeMs = startTimeMs,
        endTimeMs = endTimeMs,
        timezoneId = timezoneId,
        sourceOrigin = sourceOrigin,
        uniqueImageId = uniqueImageId,
        encryptedSnapshotPath = encryptedSnapshotPath,
        mediaDurationMs = mediaDurationMs,
        mediaPositionMs = mediaPositionMs,
        skimmed = skimmed,
        uncertain = uncertain,
        engagement = app.mnemora.domain.EngagementMetrics(
            likes = likesCount,
            likesRaw = likesRaw,
            comments = commentsCount,
            commentsRaw = commentsRaw,
            shares = sharesCount,
            sharesRaw = sharesRaw,
            reposts = repostsCount,
            repostsRaw = repostsRaw,
            views = viewsCount,
            viewsRaw = viewsRaw,
        ).takeUnless { it.isEmpty() },
        postedDateText = postedDateText,
    )

    private fun AppSwitchRecord.toEntity(): MemoryEventEntity = MemoryEventEntity(
        id = id,
        startTimeMs = startTimeMs,
        endTimeMs = endTimeMs,
        timezoneId = timezoneId,
        appLabel = appLabel,
        packageName = packageName,
        screenTitle = screenTitle,
        folder = folder,
        accountOrChat = accountOrChat,
        urlOrDeepLink = urlOrDeepLink,
        linkOrigin = linkOrigin,
        openedViaLink = openedViaLink,
        searchWords = searchWords,
        sourceOrigin = sourceOrigin,
        skimmed = skimmed,
        eventKind = "app_switch",
    )

    private fun ScreenItemRecord.toEntity(): MemoryEventEntity = MemoryEventEntity(
        id = id,
        startTimeMs = startTimeMs,
        endTimeMs = endTimeMs,
        timezoneId = timezoneId,
        appLabel = appLabel,
        packageName = packageName,
        screenTitle = title,
        captionText = caption,
        folder = folder,
        fileName = fileName,
        accountOrChat = accountOrChannel,
        urlOrDeepLink = urlOrDeepLink,
        linkOrigin = linkOrigin,
        searchWords = searchWords,
        encryptedSnapshotPath = encryptedSnapshotPath,
        uniqueImageId = uniqueImageId,
        contentType = contentType,
        sourceOrigin = sourceOrigin,
        mediaDurationMs = mediaDurationMs,
        mediaPositionMs = mediaPositionMs,
        skimmed = skimmed,
        uncertain = uncertain,
        eventKind = eventKind,
        viewsCount = engagement?.views,
        viewsRaw = engagement?.viewsRaw,
        likesCount = engagement?.likes,
        likesRaw = engagement?.likesRaw,
        commentsCount = engagement?.comments,
        commentsRaw = engagement?.commentsRaw,
        sharesCount = engagement?.shares,
        sharesRaw = engagement?.sharesRaw,
        repostsCount = engagement?.reposts,
        repostsRaw = engagement?.repostsRaw,
        postedDateText = postedDateText,
    )

    private fun CaptureGapEntity.toDomain(): CaptureGapRecord = CaptureGapRecord(
        id = id,
        startTimeMs = startTimeMs,
        endTimeMs = endTimeMs,
        reason = reason,
    )

    private fun CaptureGapRecord.toEntity(): CaptureGapEntity = CaptureGapEntity(
        id = id,
        startTimeMs = startTimeMs,
        endTimeMs = endTimeMs,
        reason = reason,
    )

    private fun CapturedNotificationEntity.toDomain(): app.mnemora.domain.CapturedNotificationRecord =
        app.mnemora.domain.CapturedNotificationRecord(
            id = id,
            packageName = packageName,
            appLabel = appLabel,
            title = title,
            text = text,
            subText = subText,
            conversationTitle = conversationTitle,
            messagesSummary = messagesSummary,
            channelId = channelId,
            category = category,
            postedAtMs = postedAtMs,
            timezoneId = timezoneId,
            dedupKey = dedupKey,
            isRedacted = isRedacted,
        )

    private fun app.mnemora.domain.CapturedNotificationRecord.toEntity(): CapturedNotificationEntity =
        CapturedNotificationEntity(
            id = id,
            packageName = packageName,
            appLabel = appLabel,
            title = title,
            text = text,
            subText = subText,
            conversationTitle = conversationTitle,
            messagesSummary = messagesSummary,
            channelId = channelId,
            category = category,
            postedAtMs = postedAtMs,
            timezoneId = timezoneId,
            dedupKey = dedupKey,
            isRedacted = isRedacted,
        )

    companion object {
        private const val META_PAUSED = "paused"
        private const val META_PAUSED_AT_MS = "paused_at_ms"
        private const val META_LAST_SYNC_MS = "last_sync_ms"
        private const val META_PREFERRED_BROWSER = "preferred_browser_pkg"
        private const val META_FACE_GROUPING = "face_grouping_enabled"
        private const val META_PAUSE_UNTIL_MS = "pause_until_ms"
        private const val META_EXCLUDED_PKGS = "user_excluded_pkgs"
        private const val META_STORAGE_LIMIT_MB = "storage_limit_mb"
        private const val META_AUTO_DELETE_DAYS = "auto_delete_days"
        private const val META_BIOMETRIC_LOCK = "biometric_lock_enabled"
        private const val META_THEME_MODE = "theme_mode"
        private const val META_ONBOARDING_SEEN = "onboarding_seen"
        private const val META_FIRST_RUN_DONE = "first_run_exclusions_done"
        private const val META_CAPTURE_CHECK = "capture_check_last"
        private const val META_CAPTURE_MISSES = "capture_misses_log"
        private const val META_AUTO_UPDATE_CHECK = "auto_update_check_enabled"
        private const val META_AUTO_UPDATE_WIFI_DL = "auto_update_wifi_download"
        private const val META_LAST_NOTIFIED_UPDATE_BUILD = "last_notified_update_build"
        private const val META_INTRUDER_SELFIE_ENABLED = "intruder_selfie_enabled"
        private const val META_INTRUDER_ALERTS = "intruder_alerts_log"
        private const val META_ITEM_ENGAGEMENT = "item_engagement_map"
        private const val META_STARRED_ITEM_IDS = "starred_item_ids"
        private const val META_ITEM_NOTES = "item_notes_map"
        private const val META_ITEM_TAGS = "item_tags_map"
        private const val META_APP_PIN_SALT = "app_pin_salt"
        private const val META_APP_PIN_HASH = "app_pin_hash"
        private const val MAX_ITEM_NOTES = 500
        private const val MAX_ENGAGEMENT_ENTRIES = 500
        private const val MAX_CAPTURE_MISSES = 200
        private const val MAX_NOTIFICATIONS = 500

        @Volatile
        private var instance: AppSwitchStore? = null

        fun get(context: Context): AppSwitchStore =
            instance ?: synchronized(this) {
                instance ?: AppSwitchStore(context.applicationContext).also { instance = it }
            }
    }
}

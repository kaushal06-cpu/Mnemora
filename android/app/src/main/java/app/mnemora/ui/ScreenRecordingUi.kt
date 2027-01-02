package app.mnemora.ui

import android.content.Context
import android.content.ContextWrapper
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.mnemora.MainActivity
import app.mnemora.capture.ScreenVideoRecorderService
import app.mnemora.data.ScreenRecordingStore
import app.mnemora.domain.AppSwitchFormatter
import app.mnemora.domain.RecordingQuality
import app.mnemora.domain.ScreenRecordingRecord
import app.mnemora.domain.ScreenRecordingRules
import kotlinx.coroutines.delay
import java.io.File
import java.io.FileInputStream

/**
 * Tactile spring press scale used across cards and action pills for a buttery-smooth feel.
 */
@Composable
fun Modifier.smoothPressClickable(
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.975f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "press_scale",
    )
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            enabled = enabled,
            interactionSource = interactionSource,
            indication = androidx.compose.foundation.LocalIndication.current,
            onClick = onClick,
        )
}

fun Context.findMainActivity(): MainActivity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is MainActivity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/**
 * Compact live control card for starting, pausing, resuming, and stopping full-phone MP4 screen
 * recording, with one-tap jump into saved Recordings.
 */
@Composable
fun ScreenRecordingLiveBanner(
    onOpenRecordings: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val recStore = remember(context) { ScreenRecordingStore.get(context) }
    val state by recStore.runtimeState.collectAsState()
    val recordings by recStore.recordings.collectAsState()
    val quality by recStore.quality.collectAsState()

    val pulseAlpha = if (state.isRecording && !state.isPaused) {
        val transition = rememberInfiniteTransition(label = "rec_pulse")
        transition.animateFloat(
            initialValue = 1f,
            targetValue = 0.25f,
            animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
            label = "rec_alpha",
        ).value
    } else {
        1f
    }

    val borderColor = if (state.isRecording) Madder.copy(alpha = 0.65f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)
    val bgColor = if (state.isRecording) Madder.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surface

    DisableSelection {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow))
                .background(bgColor, RoundedCornerShape(10.dp))
                .border(1.dp, borderColor, RoundedCornerShape(10.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .alpha(pulseAlpha)
                            .clip(CircleShape)
                            .background(if (state.isRecording) Madder else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)),
                    )
                    Column {
                        Text(
                            text = when {
                                state.isRecording && state.isPaused -> "Screen video paused"
                                state.isRecording -> "Recording screen · ${ScreenRecordingRules.formatOffsetClock(state.elapsedMs)}"
                                else -> "Full-phone screen video"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (state.isRecording) Madder else MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = when {
                                state.isRecording -> "Segment ${state.segmentIndex} · ${quality.id} · saved privately on-device"
                                recordings.isNotEmpty() -> "${recordings.size} saved clip(s) · ${ScreenRecordingRules.formatFileSize(recStore.totalStorageBytes())}"
                                else -> "Records every app you open into replayable MP4 clips (Android asks once per session)."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (!state.lastError.isNullOrBlank()) {
                Text(
                    text = state.lastError.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = Weld,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.isRecording) {
                    OutlinedButton(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            ScreenVideoRecorderService.togglePause(context, pause = !state.isPaused)
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(if (state.isPaused) "Resume" else "Pause", maxLines = 1)
                    }
                    Button(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            ScreenVideoRecorderService.stop(context)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Madder),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text("Stop & save", maxLines = 1)
                    }
                } else {
                    Button(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            val activity = context.findMainActivity()
                            if (activity != null) {
                                activity.requestStartScreenRecording()
                            } else {
                                recStore.updateRuntimeState {
                                    it.copy(lastError = "Open Mnemora directly to grant the screen capture prompt.")
                                }
                            }
                        },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text("Record screen", maxLines = 1)
                    }
                    if (onOpenRecordings != null) {
                        OutlinedButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onOpenRecordings()
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                if (recordings.isNotEmpty()) "Videos (${recordings.size})" else "Videos",
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            Text(
                text = "Mnemora’s notification is minimized, but Android SystemUI controls the status-bar screen-cast icon and does not allow apps to hide it permanently.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.56f),
            )
        }
    }
}

@Composable
fun ScreenRecordingCard(
    recording: ScreenRecordingRecord,
    onPlay: (Long) -> Unit,
    onDelete: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val startLabel = remember(recording.startTimeMs) {
        AppSwitchFormatter.formatFullTimestamp(recording.startTimeMs)
    }
    val sizeLabel = remember(recording.fileSizeBytes) {
        ScreenRecordingRules.formatFileSize(recording.fileSizeBytes)
    }
    val durLabel = remember(recording.durationMs) {
        ScreenRecordingRules.formatOffsetClock(recording.durationMs)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f), RoundedCornerShape(10.dp))
            .smoothPressClickable {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onPlay(0L)
            }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Screen video · $durLabel",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = Woad,
            )
            Text(
                text = "$sizeLabel · ${recording.qualityId}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
            )
        }
        Text(
            text = startLabel,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
        )
        if (recording.markers.isNotEmpty()) {
            val previewApps = remember(recording.markers) {
                recording.markers.map { it.appLabel }.distinct().take(5).joinToString(" → ")
            }
            Text(
                text = "Timeline: $previewApps",
                style = MaterialTheme.typography.labelSmall,
                color = Verdigris,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            DisableSelection {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(
                        items = recording.markers.take(12),
                        key = { idx, marker -> "${recording.id}-$idx-${marker.offsetMs}-${marker.appLabel}" },
                    ) { _, marker ->
                        val chipText = buildString {
                            append(ScreenRecordingRules.formatOffsetClock(marker.offsetMs))
                            append(" ")
                            append(marker.appLabel)
                            marker.contentType?.let { append(" · $it") }
                        }
                        FilterChip(
                            selected = false,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onPlay(marker.offsetMs)
                            },
                            label = {
                                Text(chipText, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            },
                        )
                    }
                }
            }
        }
        DisableSelection {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { onPlay(0L) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text("Watch recording", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onDelete,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("Delete", color = Madder, maxLines = 1)
                }
            }
        }
    }
}

/**
 * In-app MP4 player using TextureView + MediaPlayer with native Compose controls (no
 * MediaController PopupWindow or SurfaceView overlay inside AlertDialog, which can crash on
 * Android 11–15 / OEM ROMs) plus duplicate-safe clickable timeline marker chips.
 */
@Composable
fun ScreenRecordingPlayerDialog(
    recording: ScreenRecordingRecord,
    initialSeekMs: Long = 0L,
    onDismiss: () -> Unit,
) {
    val file = remember(recording.filePath) { File(recording.filePath) }
    val fileExists = remember(recording.filePath) {
        runCatching { file.exists() && file.isFile && file.length() > 1024L }.getOrDefault(false)
    }
    var activeSeekMs by remember(recording.id, initialSeekMs) { mutableLongStateOf(initialSeekMs.coerceAtLeast(0L)) }
    var pendingSeekMs by remember(recording.id, initialSeekMs) { mutableLongStateOf(initialSeekMs.coerceAtLeast(0L)) }
    var isPrepared by remember(recording.id) { mutableStateOf(false) }
    var isPlaying by remember(recording.id) { mutableStateOf(false) }
    var isSeeking by remember(recording.id) { mutableStateOf(false) }
    var durationMs by remember(recording.id) { mutableLongStateOf(recording.durationMs.coerceAtLeast(0L)) }
    var positionMs by remember(recording.id) { mutableLongStateOf(initialSeekMs.coerceAtLeast(0L)) }
    var playbackError by remember(recording.id) { mutableStateOf<String?>(null) }
    var mediaPlayerRef by remember(recording.id) { mutableStateOf<MediaPlayer?>(null) }
    var surfaceRef by remember(recording.id) { mutableStateOf<Surface?>(null) }

    fun releasePlayer() {
        val mp = mediaPlayerRef
        mediaPlayerRef = null
        isPrepared = false
        isPlaying = false
        if (mp != null) {
            runCatching { mp.setOnPreparedListener(null) }
            runCatching { mp.setOnCompletionListener(null) }
            runCatching { mp.setOnErrorListener(null) }
            runCatching { mp.stop() }
            runCatching { mp.reset() }
            runCatching { mp.release() }
        }
        val surf = surfaceRef
        surfaceRef = null
        if (surf != null) {
            runCatching { surf.release() }
        }
    }

    fun seekToMs(targetMs: Long) {
        val maxDur = durationMs.coerceAtLeast(targetMs)
        val clamped = targetMs.coerceIn(0L, maxDur)
        activeSeekMs = clamped
        pendingSeekMs = clamped
        positionMs = clamped
        val mp = mediaPlayerRef
        if (mp != null && isPrepared) {
            runCatching {
                mp.seekTo(clamped.toInt())
                if (!mp.isPlaying) {
                    mp.start()
                    isPlaying = true
                }
            }.onFailure { err ->
                playbackError = "Could not jump to moment: ${err.message ?: "playback error"}"
            }
        }
    }

    fun startPlayerOnSurface(surfaceTexture: SurfaceTexture) {
        releasePlayer()
        if (!fileExists) return
        val result = runCatching {
            val surface = Surface(surfaceTexture)
            surfaceRef = surface
            val mp = MediaPlayer()
            mediaPlayerRef = mp
            mp.setSurface(surface)
            FileInputStream(file).use { fis ->
                mp.setDataSource(fis.fd)
            }
            mp.setOnPreparedListener { prepared ->
                if (mediaPlayerRef !== prepared) return@setOnPreparedListener
                isPrepared = true
                playbackError = null
                val actualDur = runCatching { prepared.duration.toLong() }.getOrDefault(0L)
                durationMs = if (actualDur > 0L) actualDur else recording.durationMs.coerceAtLeast(0L)
                val seekStart = pendingSeekMs.coerceIn(0L, durationMs.coerceAtLeast(0L))
                if (seekStart > 0L) {
                    runCatching { prepared.seekTo(seekStart.toInt()) }
                    positionMs = seekStart
                }
                runCatching {
                    prepared.start()
                    isPlaying = true
                }.onFailure { err ->
                    playbackError = "Could not start playback: ${err.message ?: "decoder error"}"
                }
            }
            mp.setOnCompletionListener { completed ->
                if (mediaPlayerRef !== completed) return@setOnCompletionListener
                isPlaying = false
                positionMs = durationMs
            }
            mp.setOnErrorListener { errored, what, extra ->
                if (mediaPlayerRef !== errored) return@setOnErrorListener true
                isPrepared = false
                isPlaying = false
                playbackError = "This recording could not be played on this device (code $what/$extra)."
                true
            }
            mp.prepareAsync()
        }
        result.onFailure { err ->
            releasePlayer()
            playbackError = "Could not open recording: ${err.message ?: "unreadable video file"}"
        }
    }

    LaunchedEffect(recording.id, isPrepared, isPlaying, isSeeking) {
        while (isPrepared && isPlaying && !isSeeking) {
            val mp = mediaPlayerRef ?: break
            val cur = runCatching { mp.currentPosition.toLong() }.getOrNull()
            if (cur != null && cur >= 0L) {
                positionMs = cur.coerceAtMost(durationMs.coerceAtLeast(cur))
            }
            delay(250L)
        }
    }

    DisposableEffect(recording.id) {
        onDispose {
            releasePlayer()
        }
    }

    AlertDialog(
        onDismissRequest = {
            releasePlayer()
            onDismiss()
        },
        title = {
            Text(
                text = "Screen video · ${ScreenRecordingRules.formatOffsetClock(durationMs)}",
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!fileExists) {
                    Text(
                        text = "This recording file is no longer on the device (or finished empty).",
                        style = MaterialTheme.typography.bodySmall,
                        color = Madder,
                    )
                } else {
                    val ratio = if (recording.width > 0 && recording.height > 0) {
                        (recording.width.toFloat() / recording.height.toFloat()).coerceIn(0.45f, 1.8f)
                    } else {
                        0.56f
                    }
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.onBackground),
                        contentAlignment = Alignment.Center,
                    ) {
                        val boxMaxW = maxWidth
                        val boxMaxH = 320.dp
                        val calcH = (boxMaxW / ratio).coerceAtMost(boxMaxH)
                        val calcW = (calcH * ratio).coerceAtMost(boxMaxW)
                        AndroidView(
                            factory = { ctx ->
                                TextureView(ctx).apply {
                                    isOpaque = true
                                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                        override fun onSurfaceTextureAvailable(
                                            surface: SurfaceTexture,
                                            width: Int,
                                            height: Int,
                                        ) {
                                            startPlayerOnSurface(surface)
                                        }

                                        override fun onSurfaceTextureSizeChanged(
                                            surface: SurfaceTexture,
                                            width: Int,
                                            height: Int,
                                        ) = Unit

                                        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                            releasePlayer()
                                            return true
                                        }

                                        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                                    }
                                    if (isAvailable) {
                                        surfaceTexture?.let { startPlayerOnSurface(it) }
                                    }
                                }
                            },
                            modifier = Modifier
                                .width(calcW)
                                .height(calcH),
                        )
                    }

                    if (playbackError != null) {
                        Text(
                            text = playbackError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = Madder,
                        )
                    } else {
                        val sliderMax = durationMs.coerceAtLeast(1L).toFloat()
                        Slider(
                            value = positionMs.coerceIn(0L, durationMs.coerceAtLeast(1L)).toFloat(),
                            onValueChange = { raw ->
                                isSeeking = true
                                positionMs = raw.toLong()
                            },
                            onValueChangeFinished = {
                                isSeeking = false
                                seekToMs(positionMs)
                            },
                            valueRange = 0f..sliderMax,
                            enabled = isPrepared,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${ScreenRecordingRules.formatOffsetClock(positionMs)} / ${ScreenRecordingRules.formatOffsetClock(durationMs)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                            )
                            OutlinedButton(
                                onClick = {
                                    val mp = mediaPlayerRef ?: return@OutlinedButton
                                    if (!isPrepared) return@OutlinedButton
                                    runCatching {
                                        if (mp.isPlaying) {
                                            mp.pause()
                                            isPlaying = false
                                        } else {
                                            if (durationMs > 0L && positionMs >= durationMs - 200L) {
                                                mp.seekTo(0)
                                                positionMs = 0L
                                            }
                                            mp.start()
                                            isPlaying = true
                                        }
                                    }
                                },
                                enabled = isPrepared,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                Text(if (isPlaying) "Pause" else "Play", maxLines = 1)
                            }
                        }
                    }
                }
                if (recording.markers.isNotEmpty()) {
                    Text(
                        text = "Jump to moment:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(
                            items = recording.markers,
                            key = { idx, marker -> "dlg-$idx-${marker.offsetMs}-${marker.appLabel}" },
                        ) { _, marker ->
                            val label = buildString {
                                append(ScreenRecordingRules.formatOffsetClock(marker.offsetMs))
                                append(" · ")
                                append(marker.appLabel)
                                marker.contentType?.let { append(" ($it)") }
                            }
                            FilterChip(
                                selected = kotlin.math.abs(activeSeekMs - marker.offsetMs) < 1_500L,
                                onClick = { seekToMs(marker.offsetMs) },
                                label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    releasePlayer()
                    onDismiss()
                },
            ) {
                Text("Close")
            }
        },
    )
}

@Composable
fun ScreenRecordingSettingsCard(context: Context) {
    val recStore = remember(context) { ScreenRecordingStore.get(context) }
    val quality by recStore.quality.collectAsState()
    val maxStorageMb by recStore.maxStorageMb.collectAsState()
    val segmentMinutes by recStore.segmentMinutes.collectAsState()
    val recordings by recStore.recordings.collectAsState()
    val usedLabel = remember(recordings) {
        ScreenRecordingRules.formatFileSize(recStore.totalStorageBytes())
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Full-phone screen video recording",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "Records your whole phone screen into private on-device MP4 clips with clickable app/reel timeline markers. Android requires your one-tap system permission each recording session (always-on silent recording is blocked by Android OS).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
        )
        ScreenRecordingLiveBanner()
        Text(
            text = "Video quality",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(RecordingQuality.entries, key = { it.id }) { option ->
                FilterChip(
                    selected = quality == option,
                    onClick = { recStore.setQuality(option) },
                    label = { Text(option.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                )
            }
        }
        Text(
            text = "Auto-split segment length",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(ScreenRecordingRules.segmentMinutesOptions, key = { "seg-$it" }) { mins ->
                FilterChip(
                    selected = segmentMinutes == mins,
                    onClick = { recStore.setSegmentMinutes(mins) },
                    label = { Text("$mins min", style = MaterialTheme.typography.labelSmall) },
                )
            }
        }
        Text(
            text = "Rolling storage limit (oldest clips auto-delete)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(ScreenRecordingRules.storageCapOptionsMb, key = { "cap-$it" }) { mb ->
                val lbl = if (mb >= 1024) "${mb / 1024} GB" else "$mb MB"
                FilterChip(
                    selected = maxStorageMb == mb,
                    onClick = { recStore.setMaxStorageMb(mb) },
                    label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Used: $usedLabel across ${recordings.size} clip(s)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
            )
            if (recordings.isNotEmpty()) {
                TextButton(onClick = { recStore.deleteAllRecordings() }) {
                    Text("Delete all", color = Madder, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

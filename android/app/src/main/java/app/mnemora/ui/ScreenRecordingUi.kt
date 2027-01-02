package app.mnemora.ui

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.mnemora.MainActivity
import app.mnemora.R
import app.mnemora.capture.ScreenVideoRecorderService
import app.mnemora.data.AppSwitchStore
import app.mnemora.data.ScreenRecordingStore
import app.mnemora.domain.AppPinRules
import app.mnemora.domain.AppSwitchFormatter
import app.mnemora.domain.RecordingFpsOption
import app.mnemora.domain.RecordingQuality
import app.mnemora.domain.RecordingStatus
import app.mnemora.domain.ScreenRecordingRecord
import app.mnemora.domain.ScreenRecordingRules
import kotlinx.coroutines.delay
import java.io.File
import java.io.FileInputStream
import java.util.Locale

private val ProtectedEmerald = Color(0xFF10B981)
private val ProtectedEmeraldSoft = Color(0xFF34D399)
private val ProtectedNavy = Color(0xFF0B1220)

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
 * Official Mnemora Protected shield-and-check icon (emerald accent on dark navy badge).
 */
@Composable
fun MnemoraProtectedIcon(
    size: Dp = 32.dp,
    modifier: Modifier = Modifier,
) {
    Image(
        painter = painterResource(id = R.drawable.ic_mnemora_protected_shield),
        contentDescription = "Mnemora Protected shield",
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.22f)),
    )
}

/**
 * Runs owner authentication (biometric / device credential / Mnemora PIN fallback) when
 * recording auth lock is enabled, otherwise runs [onAuthorized] immediately.
 */
fun runProtectedAuth(
    context: Context,
    title: String,
    subtitle: String,
    onRequirePinDialog: () -> Unit,
    onAuthorized: () -> Unit,
    onDenied: (String) -> Unit,
) {
    val recStore = ScreenRecordingStore.get(context)
    if (!recStore.requireAuthForRecordings.value) {
        onAuthorized()
        return
    }
    val activity = context.findMainActivity()
    if (activity == null) {
        onAuthorized()
        return
    }
    activity.authenticateOwner(
        title = title,
        subtitle = subtitle,
        onRequireAppPin = onRequirePinDialog,
        onResult = { ok, msg ->
            if (ok) onAuthorized() else onDenied(msg)
        },
    )
}

@Composable
fun ProtectedPinVerifyDialog(
    store: AppSwitchStore,
    title: String = "Confirm Mnemora PIN",
    onVerified: () -> Unit,
    onDismiss: () -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MnemoraProtectedIcon(size = 24.dp)
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Enter your Mnemora PIN to access protected recordings or security settings.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = pin,
                    onValueChange = { raw ->
                        pin = raw.filter { it in '0'..'9' }.take(AppPinRules.MAX_LENGTH)
                        error = null
                    },
                    label = { Text("Mnemora PIN") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (error != null) {
                    Text(error.orEmpty(), style = MaterialTheme.typography.labelSmall, color = Madder)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = pin.length >= AppPinRules.MIN_LENGTH,
                onClick = {
                    if (store.verifyAppPin(pin)) {
                        onVerified()
                    } else {
                        pin = ""
                        error = "Incorrect PIN. Try again."
                    }
                },
            ) {
                Text("Unlock")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/**
 * Mnemora Protected recording dashboard card showing live status, session metrics, encryption
 * state, and recording controls while keeping Android's OS indicator/stop controls untouched.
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
    val fpsOption by recStore.fpsOption.collectAsState()
    val encryptionEnabled by recStore.encryptionEnabled.collectAsState()
    val maxStorageMb by recStore.maxStorageMb.collectAsState()

    val isLive = state.status == RecordingStatus.RECORDING
    val isPaused = state.status == RecordingStatus.PAUSED
    val isSaving = state.status == RecordingStatus.SAVING

    val pulseAlpha = if (isLive) {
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

    val accentColor by animateColorAsState(
        targetValue = when (state.status) {
            RecordingStatus.RECORDING -> Madder
            RecordingStatus.PAUSED -> Weld
            RecordingStatus.SAVING -> Woad
            RecordingStatus.ERROR -> Madder
            RecordingStatus.READY, RecordingStatus.STOPPED -> ProtectedEmerald
        },
        label = "status_accent",
    )

    val usedBytes = remember(recordings, state.storageUsedBytes) {
        maxOf(state.storageUsedBytes, recStore.totalStorageBytes())
    }
    val availLabel = remember(state.availableStorageBytes) {
        if (state.availableStorageBytes > 0L) ScreenRecordingRules.formatFileSize(state.availableStorageBytes) else "—"
    }
    val startClockLabel = remember(state.startedAtMs) {
        state.startedAtMs?.let { AppSwitchFormatter.formatFullTimestamp(it) } ?: "Not started"
    }

    DisableSelection {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow))
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                .border(1.2.dp, accentColor.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Header row: Shield identity + live status badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    MnemoraProtectedIcon(size = 34.dp)
                    Column {
                        Text(
                            text = "Mnemora Protected",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = if (encryptionEnabled) "AES-256-GCM encrypted vault" else "Private app storage",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (encryptionEnabled) ProtectedEmerald else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(accentColor.copy(alpha = 0.14f))
                        .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .alpha(pulseAlpha)
                            .clip(CircleShape)
                            .background(accentColor),
                    )
                    Text(
                        text = if (isLive || isPaused) {
                            "${state.status.label} · ${ScreenRecordingRules.formatOffsetClock(state.elapsedMs)}"
                        } else {
                            state.status.label
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor,
                        maxLines = 1,
                    )
                }
            }

            // Session metrics grid
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.045f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                ProtectedStatCell(
                    label = "Resolution",
                    value = "${if (state.isRecording) state.resolutionLabel else quality.id} · ${if (state.isRecording) state.fps else fpsOption.fps}fps",
                    modifier = Modifier.weight(1f),
                )
                ProtectedStatCell(
                    label = "Used / Cap",
                    value = "${ScreenRecordingRules.formatFileSize(usedBytes)} / ${if (maxStorageMb >= 1024) "${maxStorageMb / 1024}GB" else "${maxStorageMb}MB"}",
                    modifier = Modifier.weight(1.1f),
                )
                ProtectedStatCell(
                    label = "Free space",
                    value = availLabel,
                    modifier = Modifier.weight(0.8f),
                )
            }

            if (state.isRecording || state.startedAtMs != null || state.fileStatus != "Ready") {
                Text(
                    text = if (state.isRecording) {
                        "Seg ${state.segmentIndex} · Started $startClockLabel · ${state.fileStatus}"
                    } else {
                        "Status: ${state.fileStatus}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (!state.lastError.isNullOrBlank()) {
                Text(
                    text = state.lastError.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (state.status == RecordingStatus.ERROR) Madder else Weld,
                )
            }

            // Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    isSaving -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = ProtectedEmerald)
                            Text("Saving & encrypting clip…", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    state.isRecording -> {
                        OutlinedButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                ScreenVideoRecorderService.togglePause(context, pause = !isPaused)
                            },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Text(if (isPaused) "Resume" else "Pause", maxLines = 1)
                        }
                        Button(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                ScreenVideoRecorderService.stop(context)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Madder),
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Text("Stop & save", maxLines = 1)
                        }
                    }
                    else -> {
                        Button(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                val activity = context.findMainActivity()
                                if (activity != null) {
                                    activity.requestStartScreenRecording()
                                } else {
                                    recStore.updateRuntimeState {
                                        it.copy(
                                            status = RecordingStatus.ERROR,
                                            lastError = "Open Mnemora directly to grant Android's screen capture prompt.",
                                        )
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ProtectedNavy,
                                contentColor = ProtectedEmeraldSoft,
                            ),
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Text("Start recording", maxLines = 1, fontWeight = FontWeight.SemiBold)
                        }
                        if (onOpenRecordings != null) {
                            OutlinedButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onOpenRecordings()
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    if (recordings.isNotEmpty()) "Library (${recordings.size})" else "Library",
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = "Uses official Android MediaProjection. SystemUI keeps OS recording indicators and stop controls visible while recording.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.56f),
            )
        }
    }
}

@Composable
private fun ProtectedStatCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
            maxLines = 1,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Recording library card displaying an async video thumbnail, date, duration, resolution/FPS,
 * file size, encryption/recovery status, clickable app markers, and Watch / Export / Delete.
 */
@Composable
fun ScreenRecordingCard(
    recording: ScreenRecordingRecord,
    onPlay: (Long) -> Unit,
    onDelete: () -> Unit,
    onExport: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val recStore = remember(context) { ScreenRecordingStore.get(context) }
    var thumbnail by remember(recording.id) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(recording.id) {
        recStore.loadThumbnailAsync(recording) { bmp ->
            thumbnail = bmp
        }
    }

    val startLabel = remember(recording.startTimeMs) {
        AppSwitchFormatter.formatFullTimestamp(recording.startTimeMs)
    }
    val sizeLabel = remember(recording.fileSizeBytes) {
        ScreenRecordingRules.formatFileSize(recording.fileSizeBytes)
    }
    val durLabel = remember(recording.durationMs) {
        ScreenRecordingRules.formatOffsetClock(recording.durationMs)
    }
    val resLabel = remember(recording.width, recording.height, recording.fps) {
        "${ScreenRecordingRules.formatResolution(recording.width, recording.height)} · ${recording.fps}fps"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
            .border(
                1.dp,
                if (recording.isCorrupted) Madder.copy(alpha = 0.5f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f),
                RoundedCornerShape(12.dp),
            )
            .smoothPressClickable {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onPlay(0L)
            }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(74.dp)
                    .height(92.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(ProtectedNavy),
                contentAlignment = Alignment.Center,
            ) {
                if (thumbnail != null) {
                    Image(
                        bitmap = thumbnail!!.asImageBitmap(),
                        contentDescription = "Recording thumbnail",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    MnemoraProtectedIcon(size = 28.dp)
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(ProtectedNavy.copy(alpha = 0.85f))
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = durLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = ProtectedEmeraldSoft,
                        maxLines = 1,
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (recording.isEncrypted) "Protected clip" else "Screen video",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                    Text(
                        text = when {
                            recording.isCorrupted -> "Corrupted"
                            recording.recoveredFromIncomplete -> "Recovered"
                            recording.isEncrypted -> "AES-256"
                            else -> "Local"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = when {
                            recording.isCorrupted -> Madder
                            recording.recoveredFromIncomplete -> Weld
                            recording.isEncrypted -> ProtectedEmerald
                            else -> Woad
                        },
                    )
                }
                Text(
                    text = startLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "$resLabel · $sizeLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                )
                recording.sha256Prefix?.let { hash ->
                    Text(
                        text = "SHA-256: $hash…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.48f),
                    )
                }
            }
        }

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
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Button(
                    onClick = { onPlay(0L) },
                    enabled = !recording.isCorrupted,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ProtectedNavy,
                        contentColor = ProtectedEmeraldSoft,
                    ),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    Text("Watch", maxLines = 1)
                }
                if (onExport != null) {
                    OutlinedButton(
                        onClick = onExport,
                        enabled = !recording.isCorrupted,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text("Export", maxLines = 1)
                    }
                }
                OutlinedButton(
                    onClick = onDelete,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text("Delete", color = Madder, maxLines = 1)
                }
            }
        }
    }
}

/**
 * In-app MP4 player supporting encrypted AES-256-GCM clips (decrypted briefly to private temp
 * storage and securely deleted on close), TextureView + MediaPlayer, seek bar, playback speed,
 * full-screen mode, video metadata, and clickable timeline marker chips.
 */
@Composable
fun ScreenRecordingPlayerDialog(
    recording: ScreenRecordingRecord,
    initialSeekMs: Long = 0L,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val recStore = remember(context) { ScreenRecordingStore.get(context) }

    var preparedFile by remember(recording.id) { mutableStateOf<Pair<File, Boolean>?>(null) }
    var decrypting by remember(recording.id) { mutableStateOf(true) }
    var activeSeekMs by remember(recording.id, initialSeekMs) { mutableLongStateOf(initialSeekMs.coerceAtLeast(0L)) }
    var pendingSeekMs by remember(recording.id, initialSeekMs) { mutableLongStateOf(initialSeekMs.coerceAtLeast(0L)) }
    var isPrepared by remember(recording.id) { mutableStateOf(false) }
    var isPlaying by remember(recording.id) { mutableStateOf(false) }
    var isSeeking by remember(recording.id) { mutableStateOf(false) }
    var isFullScreen by remember(recording.id) { mutableStateOf(false) }
    var playbackSpeed by remember(recording.id) { mutableFloatStateOf(1.0f) }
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

    fun cleanupAndDismiss() {
        releasePlayer()
        preparedFile?.let { (file, isTemp) ->
            recStore.releasePlaybackFile(file, isTemp)
        }
        preparedFile = null
        onDismiss()
    }

    fun applySpeed(speed: Float) {
        playbackSpeed = speed
        val mp = mediaPlayerRef
        if (mp != null && isPrepared) {
            runCatching {
                val params = PlaybackParams().apply { this.speed = speed }
                mp.playbackParams = params
            }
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

    fun startPlayerOnSurface(surfaceTexture: SurfaceTexture, targetFile: File) {
        releasePlayer()
        val result = runCatching {
            val surface = Surface(surfaceTexture)
            surfaceRef = surface
            val mp = MediaPlayer()
            mediaPlayerRef = mp
            mp.setSurface(surface)
            FileInputStream(targetFile).use { fis ->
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
                if (playbackSpeed != 1.0f) {
                    runCatching {
                        prepared.playbackParams = PlaybackParams().apply { speed = playbackSpeed }
                    }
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

    LaunchedEffect(recording.id) {
        decrypting = true
        playbackError = null
        recStore.preparePlaybackFile(
            record = recording,
            onReady = { file, isTemp ->
                preparedFile = file to isTemp
                decrypting = false
            },
            onError = { err ->
                playbackError = err
                decrypting = false
            },
        )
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
            preparedFile?.let { (file, isTemp) ->
                recStore.releasePlaybackFile(file, isTemp)
            }
        }
    }

    val ratio = if (recording.width > 0 && recording.height > 0) {
        (recording.width.toFloat() / recording.height.toFloat()).coerceIn(0.45f, 1.8f)
    } else {
        0.56f
    }

    @Composable
    fun PlayerBody(fullScreen: Boolean) {
        val targetFile = preparedFile?.first
        val maxVideoH = if (fullScreen) 560.dp else 300.dp
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (fullScreen) Modifier.fillMaxSize().background(ProtectedNavy).padding(16.dp) else Modifier),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (fullScreen) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MnemoraProtectedIcon(size = 24.dp)
                        Text(
                            text = "Protected Playback",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = { isFullScreen = false }) {
                            Text("Exit full", color = ProtectedEmeraldSoft)
                        }
                        TextButton(onClick = { cleanupAndDismiss() }) {
                            Text("Close", color = Color.White)
                        }
                    }
                }
            }

            when {
                decrypting -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(ProtectedNavy),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(color = ProtectedEmeraldSoft, strokeWidth = 2.5.dp)
                            Text(
                                text = if (recording.isEncrypted) "Decrypting recording securely…" else "Loading recording…",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.8f),
                            )
                        }
                    }
                }
                playbackError != null || targetFile == null -> {
                    Text(
                        text = playbackError ?: "Recording file unavailable.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Madder,
                    )
                }
                else -> {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (fullScreen) Modifier.weight(1f) else Modifier.heightIn(max = maxVideoH))
                            .clip(RoundedCornerShape(8.dp))
                            .background(ProtectedNavy),
                        contentAlignment = Alignment.Center,
                    ) {
                        val boxMaxW = maxWidth
                        val boxMaxH = if (fullScreen) maxHeight else maxVideoH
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
                                            startPlayerOnSurface(surface, targetFile)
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
                                        surfaceTexture?.let { startPlayerOnSurface(it, targetFile) }
                                    }
                                }
                            },
                            modifier = Modifier
                                .width(calcW)
                                .height(calcH),
                        )
                    }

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
                            color = if (fullScreen) Color.White.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (!fullScreen) {
                                TextButton(onClick = { isFullScreen = true }) {
                                    Text("Full screen", style = MaterialTheme.typography.labelSmall)
                                }
                            }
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

                    // Playback speed chips
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(ScreenRecordingRules.playbackSpeedOptions, key = { "spd-$it" }) { speed ->
                            val speedLabel = if (speed == 1.0f) "1×" else "${String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.')}×"
                            FilterChip(
                                selected = playbackSpeed == speed,
                                onClick = { applySpeed(speed) },
                                label = { Text(speedLabel, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                }
            }

            if (!fullScreen) {
                Text(
                    text = buildString {
                        append("${recording.width}×${recording.height} · ${recording.fps}fps · ${ScreenRecordingRules.formatFileSize(recording.fileSizeBytes)}")
                        append(if (recording.isEncrypted) " · AES-256-GCM" else " · Local MP4")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
                )
            }

            if (recording.markers.isNotEmpty() && !fullScreen) {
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
    }

    if (isFullScreen) {
        Dialog(
            onDismissRequest = { isFullScreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            PlayerBody(fullScreen = true)
        }
    } else {
        AlertDialog(
            onDismissRequest = { cleanupAndDismiss() },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MnemoraProtectedIcon(size = 22.dp)
                    Text(
                        text = "Protected clip · ${ScreenRecordingRules.formatOffsetClock(durationMs)}",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            },
            text = { PlayerBody(fullScreen = false) },
            confirmButton = {
                TextButton(onClick = { cleanupAndDismiss() }) {
                    Text("Close")
                }
            },
        )
    }
}

@Composable
fun ScreenRecordingSettingsCard(context: Context) {
    val recStore = remember(context) { ScreenRecordingStore.get(context) }
    val appStore = remember(context) { AppSwitchStore.get(context) }
    val quality by recStore.quality.collectAsState()
    val fpsOption by recStore.fpsOption.collectAsState()
    val maxStorageMb by recStore.maxStorageMb.collectAsState()
    val segmentMinutes by recStore.segmentMinutes.collectAsState()
    val encryptionEnabled by recStore.encryptionEnabled.collectAsState()
    val requireAuth by recStore.requireAuthForRecordings.collectAsState()
    val recordings by recStore.recordings.collectAsState()

    val maxSupportedFps = remember(context) { recStore.deviceMaxFps() }
    val estBytesPerMin = remember(quality, fpsOption, maxSupportedFps) {
        val effFps = ScreenRecordingRules.resolveEffectiveFps(fpsOption.fps, maxSupportedFps)
        ScreenRecordingRules.estimateBytesPerMinute(quality, effFps)
    }
    val usedLabel = remember(recordings) {
        ScreenRecordingRules.formatFileSize(recStore.totalStorageBytes())
    }
    val freeLabel = remember(recordings) {
        ScreenRecordingRules.formatFileSize(recStore.availableStorageBytes())
    }

    var pendingSecureAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showPinDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var securityNotice by remember { mutableStateOf<String?>(null) }

    fun gatedAction(title: String, action: () -> Unit) {
        runProtectedAuth(
            context = context,
            title = title,
            subtitle = "Confirm owner identity to change Mnemora Protected settings",
            onRequirePinDialog = {
                pendingSecureAction = action
                showPinDialog = true
            },
            onAuthorized = {
                securityNotice = null
                action()
            },
            onDenied = { msg -> securityNotice = msg },
        )
    }

    if (showPinDialog) {
        ProtectedPinVerifyDialog(
            store = appStore,
            onVerified = {
                showPinDialog = false
                pendingSecureAction?.invoke()
                pendingSecureAction = null
            },
            onDismiss = {
                showPinDialog = false
                pendingSecureAction = null
            },
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete all recordings?") },
            text = { Text("This securely wipes all ${recordings.size} saved recording(s) from this device and cannot be undone.") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = Madder),
                    onClick = {
                        showDeleteConfirm = false
                        gatedAction("Delete All Recordings") { recStore.deleteAllRecordings() }
                    },
                ) {
                    Text("Delete all")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
            .border(1.dp, ProtectedEmerald.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MnemoraProtectedIcon(size = 30.dp)
            Column {
                Text(
                    text = "Mnemora Protected Recorder",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Private on-device video vault with AES-256-GCM encryption & owner authentication",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                )
            }
        }

        ScreenRecordingLiveBanner()

        Text(
            text = "Video resolution",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(RecordingQuality.entries, key = { it.id }) { option ->
                FilterChip(
                    selected = quality == option,
                    onClick = { recStore.setQuality(option) },
                    label = { Text(option.id, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                )
            }
        }

        Text(
            text = "Frame rate (display max: ${maxSupportedFps}fps)",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(RecordingFpsOption.entries, key = { "fps-${it.fps}" }) { option ->
                FilterChip(
                    selected = fpsOption == option,
                    onClick = { recStore.setFpsOption(option) },
                    label = { Text(option.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                )
            }
        }
        Text(
            text = "Estimated size: ~${ScreenRecordingRules.formatFileSize(estBytesPerMin)}/min (adaptive bitrate)",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.64f),
        )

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
            Column(modifier = Modifier.weight(1f)) {
                Text("Encrypt saved recordings", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                Text("AES-256-GCM via Android Keystore", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
            }
            Switch(
                checked = encryptionEnabled,
                onCheckedChange = { want ->
                    if (!want) {
                        gatedAction("Disable Recording Encryption") { recStore.setEncryptionEnabled(false) }
                    } else {
                        recStore.setEncryptionEnabled(true)
                    }
                },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Require owner authentication", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                Text("Lock playback, export, and security settings", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
            }
            Switch(
                checked = requireAuth,
                onCheckedChange = { want ->
                    if (!want) {
                        gatedAction("Disable Recording Lock") { recStore.setRequireAuthForRecordings(false) }
                    } else {
                        recStore.setRequireAuthForRecordings(true)
                    }
                },
            )
        }

        if (securityNotice != null) {
            Text(securityNotice.orEmpty(), style = MaterialTheme.typography.labelSmall, color = Weld)
        }

        Spacer(Modifier.height(2.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Used: $usedLabel · Free: $freeLabel (${recordings.size} clips)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                modifier = Modifier.weight(1f),
            )
            if (recordings.isNotEmpty()) {
                TextButton(onClick = { showDeleteConfirm = true }) {
                    Text("Delete all", color = Madder, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

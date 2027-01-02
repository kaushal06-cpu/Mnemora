package app.mnemora.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mnemora.domain.AppSwitchFormatter
import app.mnemora.domain.AppSwitchRecord
import app.mnemora.domain.AppUsageTotal
import app.mnemora.domain.DayBookBuilder
import app.mnemora.domain.ScreenItemRecord
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayDateSelectorBar(
    selectedDate: LocalDate,
    onSelectDate: (LocalDate) -> Unit,
) {
    var showPicker by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = { onSelectDate(selectedDate.minusDays(1)) }) {
            Text("Prev")
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .weight(1f)
                .clickable { showPicker = true }
                .padding(vertical = 4.dp),
        ) {
            Text(
                text = DayBookBuilder.formatDateHeader(selectedDate),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Tap to pick date",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
            )
        }
        TextButton(
            onClick = { onSelectDate(selectedDate.plusDays(1)) },
            enabled = selectedDate < LocalDate.now(),
        ) {
            Text("Next")
        }
    }

    if (showPicker) {
        val initialMillis = selectedDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            val picked = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                            onSelectDate(picked)
                        }
                        showPicker = false
                    }
                ) {
                    Text("Open day")
                }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) {
                    Text("Cancel")
                }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }
}

@Composable
fun AppTotalsCard(
    appTotals: List<AppUsageTotal>,
    weeklyTotals: List<AppUsageTotal> = emptyList(),
) {
    if (appTotals.isEmpty() && weeklyTotals.isEmpty()) return
    var showWeek by remember { mutableStateOf(false) }
    val activeTotals = if (showWeek) weeklyTotals else appTotals

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f), RoundedCornerShape(8.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (showWeek) "Time per app · 7 days" else "Time per app · Day",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (weeklyTotals.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { showWeek = false }) {
                        Text(
                            text = "Day",
                            fontWeight = if (!showWeek) FontWeight.Bold else FontWeight.Normal,
                            color = if (!showWeek) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                        )
                    }
                    TextButton(onClick = { showWeek = true }) {
                        Text(
                            text = "Week",
                            fontWeight = if (showWeek) FontWeight.Bold else FontWeight.Normal,
                            color = if (showWeek) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                        )
                    }
                }
            }
        }
        if (activeTotals.isEmpty()) {
            Text(
                text = "No recorded app visits for this period.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
            )
        } else {
            activeTotals.take(10).forEachIndexed { idx, total ->
                if (idx > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = total.appLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${total.visitCount} visit(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                        )
                    }
                    Text(
                        text = if (total.totalDurationMs > 0L) {
                            AppSwitchFormatter.formatDuration(total.totalDurationMs)
                        } else {
                            "Active"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = Woad,
                    )
                }
            }
        }
    }
}

@Composable
fun NowLiveCard(
    openSwitch: AppSwitchRecord?,
    openItem: app.mnemora.domain.ScreenItemRecord?,
    isPaused: Boolean,
) {
    var nowMs by remember(openSwitch?.id, openItem?.id, isPaused) {
        mutableStateOf(System.currentTimeMillis())
    }
    androidx.compose.runtime.LaunchedEffect(openSwitch?.id, openItem?.id, isPaused) {
        while (!isPaused && openSwitch != null) {
            kotlinx.coroutines.delay(1_000L)
            nowMs = System.currentTimeMillis()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(
                1.dp,
                if (isPaused || openSwitch == null) {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)
                } else {
                    Verdigris.copy(alpha = 0.65f)
                },
                RoundedCornerShape(8.dp),
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Now",
                style = MaterialTheme.typography.labelMedium,
                color = if (isPaused || openSwitch == null) Woad else Verdigris,
                fontWeight = FontWeight.SemiBold,
            )
            if (!isPaused && openSwitch != null) {
                Text(
                    text = AppSwitchFormatter.formatDuration((nowMs - openSwitch.startTimeMs).coerceAtLeast(0L)),
                    style = MaterialTheme.typography.labelMedium,
                    color = Verdigris,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        when {
            isPaused -> Text(
                text = "Recording paused",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            openSwitch == null -> Text(
                text = "No active app session right now",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
            )
            else -> {
                Text(
                    text = openSwitch.appLabel,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val itemLine = openItem?.title ?: openItem?.caption ?: openItem?.fileName
                if (!itemLine.isNullOrBlank()) {
                    Text(
                        text = itemLine,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f),
                    )
                }
            }
        }
    }
}

@Composable
fun RewindSliderCard(
    dayItems: List<app.mnemora.domain.ScreenItemRecord>,
    daySessions: List<AppSwitchRecord>,
    store: app.mnemora.data.AppSwitchStore,
) {
    val entries = remember(dayItems, daySessions) {
        if (dayItems.isNotEmpty()) {
            dayItems.sortedBy { it.startTimeMs }.map { item ->
                RewindEntry(
                    label = "${item.appLabel} · ${item.contentType}",
                    detail = item.title ?: item.caption ?: item.fileName ?: "",
                    timestampMs = item.startTimeMs,
                    timezoneId = item.timezoneId,
                    encryptedPath = item.encryptedSnapshotPath,
                )
            }
        } else {
            daySessions.sortedBy { it.startTimeMs }.map { sw ->
                RewindEntry(
                    label = "#${sw.stepNumber} ${sw.appLabel}",
                    detail = sw.screenTitle ?: sw.packageName,
                    timestampMs = sw.startTimeMs,
                    timezoneId = sw.timezoneId,
                    encryptedPath = null,
                )
            }
        }
    }
    if (entries.size < 2) return

    var position by remember(entries.size) { mutableStateOf((entries.size - 1).toFloat()) }
    val index = kotlin.math.round(position).toInt().coerceIn(0, entries.lastIndex)
    val active = entries[index]

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Rewind day",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "${index + 1} / ${entries.size}",
                style = MaterialTheme.typography.labelSmall,
                color = Woad,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (!active.encryptedPath.isNullOrBlank()) {
            EncryptedSnapshotImage(
                store = store,
                encryptedPath = active.encryptedPath,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(170.dp)
                    .clip(RoundedCornerShape(6.dp)),
                maxDimPx = 640,
            )
        }
        Text(
            text = active.label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
        )
        if (active.detail.isNotBlank()) {
            Text(
                text = active.detail,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
            )
        }
        Text(
            text = AppSwitchFormatter.formatFullTimestamp(active.timestampMs, active.timezoneId),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
        )
        androidx.compose.material3.Slider(
            value = position,
            onValueChange = { position = it },
            valueRange = 0f..entries.lastIndex.toFloat(),
            steps = 0,
        )
    }
}

private data class RewindEntry(
    val label: String,
    val detail: String,
    val timestampMs: Long,
    val timezoneId: String,
    val encryptedPath: String?,
)

@Composable
fun SessionDetailDialog(
    record: AppSwitchRecord,
    sessionItems: List<ScreenItemRecord> = emptyList(),
    ledHereChain: List<AppSwitchRecord> = emptyList(),
    store: app.mnemora.data.AppSwitchStore? = null,
    onDismiss: () -> Unit,
) {
    val dur = record.durationMs()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val recStore = remember(ctx) { app.mnemora.data.ScreenRecordingStore.get(ctx) }
    val recordings by recStore.recordings.collectAsState()
    val sessionRecMatch = remember(record.startTimeMs, recordings) {
        app.mnemora.domain.ScreenRecordingRules.findRecordingForTimestamp(recordings, record.startTimeMs)
    }
    var inspectingItem by remember(record.id) { mutableStateOf<ScreenItemRecord?>(null) }
    var playingRec by remember(record.id) { mutableStateOf<app.mnemora.domain.RecordingMatch?>(null) }
    var pendingRecPinAction by remember(record.id) { mutableStateOf<(() -> Unit)?>(null) }
    var showRecPinDialog by remember(record.id) { mutableStateOf(false) }

    fun openProtectedMatch(match: app.mnemora.domain.RecordingMatch) {
        runProtectedAuth(
            context = ctx,
            title = "Open Protected Recording",
            subtitle = "Verify identity to play this clip",
            onRequirePinDialog = {
                pendingRecPinAction = { playingRec = match }
                showRecPinDialog = true
            },
            onAuthorized = { playingRec = match },
            onDenied = { },
        )
    }

    if (showRecPinDialog && store != null) {
        ProtectedPinVerifyDialog(
            store = store,
            onVerified = {
                showRecPinDialog = false
                pendingRecPinAction?.invoke()
                pendingRecPinAction = null
            },
            onDismiss = {
                showRecPinDialog = false
                pendingRecPinAction = null
            },
        )
    }

    playingRec?.let { match ->
        ScreenRecordingPlayerDialog(
            recording = match.recording,
            initialSeekMs = match.offsetMs,
            onDismiss = { playingRec = null },
        )
    }

    if (inspectingItem != null && store != null) {
        ScreenItemDetailDialog(
            store = store,
            item = inspectingItem!!,
            allItems = sessionItems,
            recordings = recordings,
            onPlayRecording = { rec, seekMs ->
                openProtectedMatch(app.mnemora.domain.RecordingMatch(rec, seekMs))
            },
            onDismiss = { inspectingItem = null },
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            MnemoraSelectionContainer {
                Text("#${record.stepNumber}  ${record.appLabel}")
            }
        },
        text = {
            MnemoraSelectionContainer {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DetailLine("App package", record.packageName)
                    DetailLine("Start time", AppSwitchFormatter.formatFullTimestamp(record.startTimeMs, record.timezoneId))
                    DetailLine(
                        "End time",
                        record.endTimeMs?.let { AppSwitchFormatter.formatFullTimestamp(it, record.timezoneId) } ?: "",
                    )
                    DetailLine("Duration", dur?.let { AppSwitchFormatter.formatDuration(it) } ?: "")
                    DetailLine("Time zone", record.timezoneId)
                    DetailLine("Captured by", record.sourceOrigin)
                    if (sessionRecMatch != null) {
                        DisableSelection {
                            OutlinedButton(
                                onClick = { openProtectedMatch(sessionRecMatch) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    "Watch screen video (${app.mnemora.domain.ScreenRecordingRules.formatOffsetClock(sessionRecMatch.offsetMs)})",
                                )
                            }
                        }
                    }
                    if (ledHereChain.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))
                        Text(
                            text = "What led me here",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val chainText = ledHereChain.joinToString(" → ") { prev ->
                            buildString {
                                append(prev.appLabel)
                                if (prev.openedViaLink) append(" (opened link)")
                            }
                        } + " → ${record.appLabel}" + if (record.openedViaLink) " (opened link)" else ""
                        Text(
                            text = chainText,
                            style = MaterialTheme.typography.bodySmall,
                            color = Woad,
                        )
                    }
                    if (sessionItems.isNotEmpty() && store != null) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))
                        Text(
                            text = "Items inside this session (${sessionItems.size}) · tap to open",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        sessionItems.take(20).forEach { item ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f), RoundedCornerShape(6.dp))
                                    .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f), RoundedCornerShape(6.dp))
                                    .clickable { inspectingItem = item }
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    text = buildString {
                                        append(item.contentType)
                                        if (item.skimmed) append(" · skimmed")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (item.skimmed) Weld else Woad,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (!item.title.isNullOrBlank()) {
                                    Text(item.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                }
                                if (!item.accountOrChannel.isNullOrBlank()) {
                                    Text(item.accountOrChannel, style = MaterialTheme.typography.labelSmall)
                                }
                                if (!item.folder.isNullOrBlank()) {
                                    Text("Folder: ${item.folder}", style = MaterialTheme.typography.labelSmall)
                                }
                                Text(
                                    text = AppSwitchFormatter.formatFullTimestamp(item.startTimeMs, item.timezoneId),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                                )
                                val badge = app.mnemora.domain.BrowserAndLinkRules.linkBadgeLabel(item.urlOrDeepLink, item.linkOrigin)
                                if (!item.urlOrDeepLink.isNullOrBlank()) {
                                    Text(
                                        text = "$badge: ${item.urlOrDeepLink}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (badge == "partial") Weld else Verdigris,
                                    )
                                } else {
                                    Text("link: not available · tap to find or paste", style = MaterialTheme.typography.labelSmall, color = Weld)
                                }
                            }
                        }
                    } else {
                        DetailLine("Item title", record.screenTitle.orEmpty())
                        DetailLine("Account / channel", record.accountOrChat.orEmpty())
                        DetailLine("Folder / file", record.folder.orEmpty())
                        DetailLine("Link", record.urlOrDeepLink.orEmpty())
                        DetailLine("How link obtained", record.linkOrigin.orEmpty())
                        DetailLine("Search words", record.searchWords.orEmpty())
                        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))
                        Text(
                            text = "No screen items captured inside this session. Empty fields stay empty.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                        )
                    }
                }
            }
        },
        confirmButton = {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            DisableSelection {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            app.mnemora.capture.IntentLaunchers.openApp(ctx, record.packageName, record.appLabel)
                        },
                    ) {
                        Text("Open ${record.appLabel}")
                    }
                    OutlinedButton(onClick = onDismiss) {
                        Text("Close")
                    }
                }
            }
        },
    )
}

@Composable
private fun DetailLine(label: String, value: String) {
    if (value.isBlank()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
            )
            Text(
                text = "—",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f),
            )
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

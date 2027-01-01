package app.mnemora.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mnemora.domain.AppSwitchFormatter
import app.mnemora.domain.AppSwitchRecord
import app.mnemora.domain.DayBookBuilder
import app.mnemora.domain.DayBookPage
import app.mnemora.domain.FlowArrow
import app.mnemora.domain.FlowEntry
import app.mnemora.domain.RelatedVisitLink
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

private enum class FlowMode { TIMELINE, RELATED }

/**
 * Phase 1 Flow graph:
 * - Top-to-bottom path of numbered steps (every return to an app adds a new step).
 * - Drawn arrows showing switch times and "opened link" when applicable.
 * - Broken/dashed lines representing capture gaps.
 * - Step-by-step Play replay.
 * - Second view listing fact-only related visits with explanations.
 */
@Composable
fun FlowGraphScreen(
    selectedDate: LocalDate,
    dayPage: DayBookPage,
    onSelectDate: (LocalDate) -> Unit,
    onOpenSession: (AppSwitchRecord) -> Unit,
) {
    var mode by remember { mutableStateOf(FlowMode.TIMELINE) }
    var isReplaying by remember { mutableStateOf(false) }
    var newestFirst by remember { mutableStateOf(true) }
    var hideNoise by remember { mutableStateOf(true) }
    var groupShort by remember { mutableStateOf(true) }
    var searchQuery by remember(selectedDate) { mutableStateOf("") }
    var expandedGroupIds by remember(selectedDate) { mutableStateOf(setOf<String>()) }
    var showLimit by remember(selectedDate) { mutableIntStateOf(40) }
    var replayIndex by remember(selectedDate, dayPage.sessions.size) { mutableIntStateOf(-1) }
    val listState = rememberLazyListState()
    val scrollScope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    val filteredSessions = remember(dayPage.sessions, hideNoise, searchQuery) {
        val base = if (!hideNoise) {
            dayPage.sessions
        } else {
            dayPage.sessions.filter { rec ->
                val dur = rec.durationMs()
                val isHome = app.mnemora.capture.AppAdapterRegistry.isHomeScreenPackage(rec.packageName) ||
                    rec.appLabel.contains("Home Screen", ignoreCase = true)
                !isHome && (dur == null || dur >= 2_000L)
            }
        }
        val q = searchQuery.trim().lowercase()
        val matched = if (q.isEmpty()) {
            base
        } else {
            base.filter { rec ->
                rec.appLabel.lowercase().contains(q) ||
                    rec.packageName.lowercase().contains(q) ||
                    rec.screenTitle.orEmpty().lowercase().contains(q)
            }
        }
        // Renumber strictly 1, 2, 3, ... so hiding Home Screen or <2s glitches never skips numbers.
        if (hideNoise || q.isNotEmpty()) DayBookBuilder.renumberSequentially(matched) else matched
    }
    val hiddenCount = (dayPage.sessions.size - filteredSessions.size).coerceAtLeast(0)
    val orderedSessions = remember(filteredSessions, newestFirst) {
        if (newestFirst) filteredSessions.asReversed() else filteredSessions
    }
    val flowEntries = remember(orderedSessions, groupShort) {
        if (groupShort) DayBookBuilder.groupConsecutiveShortSwitches(orderedSessions)
        else orderedSessions.map { FlowEntry.Single(it) }
    }
    val allGroupIds = remember(flowEntries) {
        flowEntries.filterIsInstance<FlowEntry.ShortGroup>().map { it.id }.toSet()
    }
    val allGroupsExpanded = allGroupIds.isNotEmpty() && expandedGroupIds.containsAll(allGroupIds)
    val displayedEntries = remember(flowEntries, showLimit) {
        flowEntries.take(showLimit)
    }
    val dayStartMs = remember(selectedDate) {
        selectedDate.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    LaunchedEffect(isReplaying, displayedEntries.size) {
        if (!isReplaying || displayedEntries.isEmpty()) return@LaunchedEffect
        val startIdx = if (replayIndex in displayedEntries.indices) replayIndex else 0
        for (idx in startIdx until displayedEntries.size) {
            replayIndex = idx
            runCatching { listState.animateScrollToItem(idx + 2) }
            delay(1_100L)
        }
        isReplaying = false
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Flow",
                    style = MaterialTheme.typography.headlineMedium,
                )
                DayDateSelectorBar(
                    selectedDate = selectedDate,
                    onSelectDate = {
                        isReplaying = false
                        replayIndex = -1
                        showLimit = 40
                        onSelectDate(it)
                    },
                )
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ModeButton(
                        label = "Timeline",
                        selected = mode == FlowMode.TIMELINE,
                        onClick = { mode = FlowMode.TIMELINE },
                    )
                    ModeButton(
                        label = "Related",
                        selected = mode == FlowMode.RELATED,
                        onClick = { mode = FlowMode.RELATED },
                    )
                }

                if (mode == FlowMode.TIMELINE && dayPage.sessions.isNotEmpty()) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = {
                            isReplaying = false
                            replayIndex = -1
                            searchQuery = it
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Filter Flow by app or title") },
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                DisableSelection {
                                    TextButton(onClick = { searchQuery = "" }) {
                                        Text("Clear", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        } else null,
                    )

                    DisableSelection {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    isReplaying = false
                                    replayIndex = -1
                                    newestFirst = !newestFirst
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            ) {
                                Text(if (newestFirst) "Newest" else "Oldest", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    isReplaying = false
                                    replayIndex = -1
                                    hideNoise = !hideNoise
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    if (hideNoise) "No <2s" else "All (${dayPage.sessions.size})",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    isReplaying = false
                                    replayIndex = -1
                                    groupShort = !groupShort
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    if (groupShort) "Grouped <10s" else "Ungrouped",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        DisableSelection {
                            Button(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (isReplaying) {
                                        isReplaying = false
                                    } else {
                                        if (replayIndex >= displayedEntries.lastIndex) replayIndex = -1
                                        isReplaying = true
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isReplaying) MaterialTheme.colorScheme.primary else Verdigris,
                                ),
                            ) {
                                Text(if (isReplaying) "Stop replay" else "Play day")
                            }
                        }
                        Text(
                            text = buildString {
                                if (groupShort && flowEntries.size != orderedSessions.size) {
                                    append("${flowEntries.size} row(s) · ")
                                }
                                append("${orderedSessions.size} step(s)")
                                if (hiddenCount > 0) append(" · $hiddenCount hidden")
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.72f),
                        )
                        if (replayIndex >= 0) {
                            DisableSelection {
                                OutlinedButton(
                                    onClick = {
                                        isReplaying = false
                                        replayIndex = -1
                                    }
                                ) {
                                    Text("Reset")
                                }
                            }
                        }
                    }

                    if (groupShort && allGroupIds.isNotEmpty()) {
                        DisableSelection {
                            OutlinedButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    expandedGroupIds = if (allGroupsExpanded) emptySet() else allGroupIds
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    if (allGroupsExpanded) "Collapse all (${allGroupIds.size} groups)" else "Expand all (${allGroupIds.size} groups)",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                if (mode == FlowMode.TIMELINE && flowEntries.size >= 2) {
                    DisableSelection {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Jump:",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                            )
                            listOf("6am" to 6, "12pm" to 12, "6pm" to 18).forEach { (label, hour) ->
                                val targetMs = dayStartMs + hour * 3_600_000L
                                OutlinedButton(
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        isReplaying = false
                                        val idx = flowEntries.indexOfFirst {
                                            if (newestFirst) it.anchorStartMs <= targetMs else it.anchorStartMs >= targetMs
                                        }.let { if (it < 0) 0 else it }
                                        if (idx >= showLimit) showLimit = idx + 30
                                        scrollScope.launch { listState.animateScrollToItem((idx + 2).coerceAtLeast(0)) }
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    isReplaying = false
                                    val target = if (newestFirst) 0 else flowEntries.lastIndex
                                    if (target >= showLimit) showLimit = flowEntries.size
                                    scrollScope.launch { listState.animateScrollToItem((target + 2).coerceAtLeast(0)) }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text("Latest", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        if (orderedSessions.isEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.onBackground.copy(alpha = 0.25f),
                            RoundedCornerShape(8.dp),
                        )
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("No steps match this view", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (hideNoise && dayPage.sessions.isNotEmpty()) {
                            "Only quick glances (<2s) or Home Screen visits were recorded today. Tap \"Quick glances hidden\" above to see them."
                        } else {
                            "Pick another date or switch through apps after granting permissions."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f),
                    )
                }
            }
        } else if (mode == FlowMode.TIMELINE) {
            itemsIndexed(
                items = displayedEntries,
                key = { _, entry -> entry.key },
                contentType = { _, entry ->
                    if (entry is app.mnemora.domain.FlowEntry.ShortGroup) "short_group" else "single_step"
                },
            ) { index, entry ->
                val active = replayIndex == index
                val visited = replayIndex > index
                Column(modifier = Modifier.fillMaxWidth()) {
                    when (entry) {
                        is app.mnemora.domain.FlowEntry.Single -> {
                            FlowStepNode(
                                session = entry.session,
                                isActive = active,
                                isVisited = visited,
                                onClick = { onOpenSession(entry.session) },
                            )
                        }
                        is app.mnemora.domain.FlowEntry.ShortGroup -> {
                            val expanded = entry.id in expandedGroupIds
                            FlowShortGroupNode(
                                group = entry,
                                expanded = expanded,
                                isActive = active,
                                isVisited = visited,
                                onToggle = {
                                    expandedGroupIds = if (expanded) {
                                        expandedGroupIds - entry.id
                                    } else {
                                        expandedGroupIds + entry.id
                                    }
                                },
                                onOpenSession = onOpenSession,
                            )
                        }
                    }
                    if (index < displayedEntries.lastIndex) {
                        val arrow = if (!newestFirst && !hideNoise && !groupShort && searchQuery.isBlank()) dayPage.arrows.getOrNull(index) else null
                        if (arrow != null) {
                            FlowArrowConnector(arrow = arrow)
                        } else {
                            val nextEntry = displayedEntries[index + 1]
                            val nextLabel = when (nextEntry) {
                                is app.mnemora.domain.FlowEntry.Single -> nextEntry.session.appLabel
                                is app.mnemora.domain.FlowEntry.ShortGroup -> "${nextEntry.sessions.size} quick switches"
                            }
                            val label = if (newestFirst) {
                                "↑ came from $nextLabel (${AppSwitchFormatter.formatClockTime(entry.anchorStartMs)})"
                            } else {
                                "↓ switched to $nextLabel (${AppSwitchFormatter.formatClockTime(nextEntry.anchorStartMs)})"
                            }
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.62f),
                                modifier = Modifier.padding(start = 18.dp, top = 2.dp, bottom = 2.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (flowEntries.size > displayedEntries.size) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { showLimit += 40 },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Show 40 more")
                        }
                        OutlinedButton(
                            onClick = { showLimit = flowEntries.size },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Show all (${flowEntries.size})")
                        }
                    }
                }
            }
        } else {
            item {
                Text(
                    text = "Related visits on ${dayPage.dateLabel} — apps you returned to or opened through a link.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f),
                )
            }
            if (dayPage.relatedLinks.isEmpty()) {
                item {
                    Text(
                        text = "No repeated visits or link-opened transitions recorded on this day yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            } else {
                itemsIndexed(
                    items = dayPage.relatedLinks,
                    key = { idx, item -> "rel-$idx-${item.fromStepNumber}-${item.toStepNumber}" },
                ) { _, link ->
                    RelatedLinkRow(link)
                }
            }
        }
    }
}

@Composable
private fun ModeButton(label: String, selected: Boolean, onClick: () -> Unit) {
    DisableSelection {
        if (selected) {
            Button(onClick = onClick) {
                Text(label)
            }
        } else {
            OutlinedButton(onClick = onClick) {
                Text(label)
            }
        }
    }
}

@Composable
private fun FlowShortGroupNode(
    group: app.mnemora.domain.FlowEntry.ShortGroup,
    expanded: Boolean,
    isActive: Boolean,
    isVisited: Boolean,
    onToggle: () -> Unit,
    onOpenSession: (AppSwitchRecord) -> Unit,
) {
    val borderColor = when {
        isActive -> MaterialTheme.colorScheme.primary
        isVisited -> Verdigris
        else -> Woad.copy(alpha = 0.45f)
    }
    val appSummary = remember(group.sessions) {
        val unique = group.sessions.map { it.appLabel }.distinct()
        if (unique.size <= 3) unique.joinToString(", ")
        else "${unique.take(3).joinToString(", ")} +${unique.size - 3}"
    }
    val firstTs = remember(group.sessions) { group.sessions.minOf { it.startTimeMs } }
    val lastTs = remember(group.sessions) { group.sessions.maxOf { it.startTimeMs } }
    val minStep = remember(group.sessions) { group.sessions.minOf { it.stepNumber } }
    val maxStep = remember(group.sessions) { group.sessions.maxOf { it.stepNumber } }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(if (isActive) 2.dp else 1.dp, borderColor, RoundedCornerShape(8.dp))
            .clickable { onToggle() }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = "#$minStep–#$maxStep · ${group.sessions.size} quick · $appSummary",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${AppSwitchFormatter.formatClockTime(firstTs)}–${AppSwitchFormatter.formatClockTime(lastTs)} · tap to ${if (expanded) "collapse" else "expand"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = AppSwitchFormatter.formatDuration(group.totalDurationMs),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = Woad,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                group.sessions.forEach { rec ->
                    FlowStepNode(
                        session = rec,
                        isActive = false,
                        isVisited = false,
                        onClick = { onOpenSession(rec) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FlowStepNode(
    session: AppSwitchRecord,
    isActive: Boolean,
    isVisited: Boolean,
    onClick: () -> Unit,
) {
    val borderColor = when {
        isActive -> MaterialTheme.colorScheme.primary
        isVisited -> Verdigris
        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f)
    }
    val borderWidth = if (isActive) 2.dp else 1.dp
    val dur = session.durationMs()

    val badgeBg = when {
        isActive -> MaterialTheme.colorScheme.primary
        isVisited -> Verdigris
        else -> MaterialTheme.colorScheme.onSurface
    }
    val badgeFg = if (isActive || isVisited) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.surface

    // Condensed: was 12dp padding + a 30dp badge + a "Tap details" hint repeated on every one of
    // what can be hundreds of steps in a day - each saved dp here multiplies across the whole
    // list. No information was removed, only the "Tap details" hint (the row is still clickable
    // and still visibly a card).
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(borderWidth, borderColor, RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .widthIn(min = 34.dp)
                .heightIn(min = 26.dp)
                .background(badgeBg, RoundedCornerShape(13.dp))
                .padding(horizontal = 7.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "${session.stepNumber}",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = badgeFg,
                maxLines = 1,
                softWrap = false,
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = session.appLabel,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = AppSwitchFormatter.formatFullTimestamp(session.startTimeMs, session.timezoneId),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = dur?.let { AppSwitchFormatter.formatDuration(it) } ?: "Active",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = Woad,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun FlowArrowConnector(arrow: FlowArrow) {
    val gap = arrow.gapBefore
    val lineColor: Color = when {
        gap != null -> Weld
        arrow.openedViaLink -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onBackground.copy(alpha = 0.9f)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Canvas(
            modifier = Modifier
                .width(20.dp)
                .height(if (gap != null) 34.dp else 22.dp),
        ) {
            val cx = size.width / 2f
            val tipY = size.height - 2.dp.toPx()
            val headHeight = 10.dp.toPx()
            val headHalfWidth = 7.dp.toPx()
            val effect = if (gap != null) {
                PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
            } else null

            drawLine(
                color = lineColor,
                start = Offset(cx, 0f),
                end = Offset(cx, tipY - headHeight + 1.dp.toPx()),
                strokeWidth = 2.6.dp.toPx(),
                cap = StrokeCap.Round,
                pathEffect = effect,
            )
            // Solid filled triangle arrowhead for clear visibility in both light and dark modes
            val head = Path().apply {
                moveTo(cx, tipY)
                lineTo(cx - headHalfWidth, tipY - headHeight)
                lineTo(cx + headHalfWidth, tipY - headHeight)
                close()
            }
            drawPath(path = head, color = lineColor)
        }

        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            if (gap != null) {
                Text(
                    text = "Gap: ${gap.reason.replace('_', ' ')} (${AppSwitchFormatter.formatDuration(gap.endTimeMs - gap.startTimeMs)})",
                    style = MaterialTheme.typography.labelSmall,
                    color = Weld,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = "Switched at ${AppSwitchFormatter.formatClockTime(arrow.switchTimeMs, arrow.timezoneId)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f),
            )
            if (arrow.openedViaLink) {
                Text(
                    text = "opened link",
                    style = MaterialTheme.typography.labelSmall,
                    color = Madder,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun RelatedLinkRow(link: RelatedVisitLink) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, Woad.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = "${link.appLabel}  (#${link.fromStepNumber} ↔ #${link.toStepNumber})",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = link.reason,
            style = MaterialTheme.typography.bodySmall,
            color = Woad,
        )
        Text(
            text = AppSwitchFormatter.formatFullTimestamp(link.timestampMs),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
        )
    }
}

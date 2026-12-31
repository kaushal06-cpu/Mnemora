package app.mnemora.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mnemora.domain.AppSwitchFormatter
import app.mnemora.domain.AppSwitchRecord
import app.mnemora.domain.DayBookPage
import app.mnemora.domain.FlowArrow
import app.mnemora.domain.RelatedVisitLink
import kotlinx.coroutines.delay
import java.time.LocalDate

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
    var replayIndex by remember(selectedDate, dayPage.sessions.size) { mutableIntStateOf(-1) }
    val listState = rememberLazyListState()

    LaunchedEffect(isReplaying, dayPage.sessions.size) {
        if (!isReplaying || dayPage.sessions.isEmpty()) return@LaunchedEffect
        val startIdx = if (replayIndex in dayPage.sessions.indices) replayIndex else 0
        for (idx in startIdx until dayPage.sessions.size) {
            replayIndex = idx
            // Header occupies 2 list items (date bar + controls).
            runCatching { listState.animateScrollToItem(idx + 2) }
            delay(1_100L)
        }
        isReplaying = false
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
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
                        onSelectDate(it)
                    },
                )
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ModeButton(
                        label = "Timeline path",
                        selected = mode == FlowMode.TIMELINE,
                        onClick = { mode = FlowMode.TIMELINE },
                    )
                    ModeButton(
                        label = "Related items",
                        selected = mode == FlowMode.RELATED,
                        onClick = { mode = FlowMode.RELATED },
                    )
                }

                if (mode == FlowMode.TIMELINE && dayPage.sessions.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = {
                                if (isReplaying) {
                                    isReplaying = false
                                } else {
                                    if (replayIndex >= dayPage.sessions.lastIndex) replayIndex = -1
                                    isReplaying = true
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isReplaying) Madder else Verdigris,
                            ),
                        ) {
                            Text(if (isReplaying) "Stop replay" else "Play day")
                        }
                        if (replayIndex >= 0) {
                            OutlinedButton(
                                onClick = {
                                    isReplaying = false
                                    replayIndex = -1
                                }
                            ) {
                                Text("Reset")
                            }
                            Text(
                                text = "Step ${replayIndex + 1} / ${dayPage.sessions.size}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f),
                            )
                        }
                    }
                }
            }
        }

        if (dayPage.sessions.isEmpty()) {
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
                    Text("No recorded steps for this day", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Pick another date or switch through apps after granting permissions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f),
                    )
                }
            }
        } else if (mode == FlowMode.TIMELINE) {
            itemsIndexed(
                items = dayPage.sessions,
                key = { _, rec -> "flow-${rec.id}-${rec.stepNumber}" },
            ) { index, session ->
                val active = replayIndex == index
                val visited = replayIndex > index
                Column(modifier = Modifier.fillMaxWidth()) {
                    FlowStepNode(
                        session = session,
                        isActive = active,
                        isVisited = visited,
                        onClick = { onOpenSession(session) },
                    )
                    val arrow = dayPage.arrows.getOrNull(index)
                    if (arrow != null) {
                        FlowArrowConnector(arrow = arrow)
                    }
                }
            }
        } else {
            item {
                Text(
                    text = "Related visits on ${dayPage.dateLabel}. Phase 1 links only recorded facts (revisits and link opens). Topic/image similarity links arrive in Phase 4.",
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

@Composable
private fun FlowStepNode(
    session: AppSwitchRecord,
    isActive: Boolean,
    isVisited: Boolean,
    onClick: () -> Unit,
) {
    val borderColor = when {
        isActive -> Madder
        isVisited -> Verdigris
        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f)
    }
    val borderWidth = if (isActive) 2.dp else 1.dp
    val dur = session.durationMs()

    val badgeBg = when {
        isActive -> Madder
        isVisited -> Verdigris
        else -> MaterialTheme.colorScheme.onSurface
    }
    val badgeFg = if (isActive || isVisited) SilkText else MaterialTheme.colorScheme.surface

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(borderWidth, borderColor, RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .background(badgeBg, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "${session.stepNumber}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = badgeFg,
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = session.appLabel,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (isActive) Madder else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = AppSwitchFormatter.formatFullTimestamp(session.startTimeMs, session.timezoneId),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = dur?.let { AppSwitchFormatter.formatDuration(it) } ?: "Active",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = Woad,
            )
            Text(
                text = "Tap details",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            )
        }
    }
}

@Composable
private fun FlowArrowConnector(arrow: FlowArrow) {
    val gap = arrow.gapBefore
    val lineColor: Color = when {
        gap != null -> Weld
        arrow.openedViaLink -> Madder
        else -> MaterialTheme.colorScheme.onBackground.copy(alpha = 0.9f)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Canvas(
            modifier = Modifier
                .width(26.dp)
                .height(if (gap != null) 48.dp else 36.dp),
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

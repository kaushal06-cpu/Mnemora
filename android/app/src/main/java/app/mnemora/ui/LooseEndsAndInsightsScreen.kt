package app.mnemora.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.AppSwitchFormatter
import app.mnemora.domain.AppSwitchRecord
import app.mnemora.domain.BrowserAndLinkRules
import app.mnemora.domain.ImageAnalysisResult
import app.mnemora.domain.MemoryQueryAnswer
import app.mnemora.domain.Phase5Insights
import app.mnemora.domain.Phase6Insights
import app.mnemora.domain.ScreenItemRecord
import java.time.LocalDate
import java.time.ZoneId

/**
 * Phase 5 Loose ends & insights view.
 * Every card is derived strictly from real recorded SQLCipher data — zero placeholders or invented facts.
 */
@Composable
fun LooseEndsAndInsightsScreen(
    store: AppSwitchStore,
    selectedDate: LocalDate,
    switches: List<AppSwitchRecord>,
    items: List<ScreenItemRecord>,
    askHistory: List<MemoryQueryAnswer>,
    analyses: Map<String, ImageAnalysisResult>,
) {
    val context = LocalContext.current
    val zoneId = ZoneId.systemDefault()
    val today = LocalDate.now()

    val continueList = remember(items) { Phase5Insights.continueItems(items) }
    val spells = remember(switches) { Phase5Insights.scrollingSpells(switches) }
    val repeated = remember(askHistory, items) { Phase5Insights.askedAgain(askHistory, items) }
    val daily = remember(selectedDate, switches, items) {
        Phase5Insights.dailyRecap(selectedDate, switches, items, zoneId)
    }
    val weekly = remember(today, switches, items) {
        Phase5Insights.weeklyStory(today, switches, items, zoneId)
    }
    val onThisDay = remember(today, switches) {
        Phase5Insights.onThisDay(today, switches, zoneId)
    }
    val moments = remember(items, analyses) {
        Phase6Insights.buildMoments(items, analyses)
    }
    val linkReadiness = remember(items) {
        val total = items.size
        val withDirectLink = items.count {
            it.linkOrigin != "profile_handle" && BrowserAndLinkRules.isDirectContentUrl(it.urlOrDeepLink)
        }
        val withCounts = items.count { it.engagement?.isEmpty() == false }
        val withAccount = items.count { !it.accountOrChannel.isNullOrBlank() }
        val googleCounts = items
            .map { it.appLabel }
            .filter { label ->
                label.startsWith("Google") || label in setOf(
                    "Chrome", "Gemini", "Gmail", "NotebookLM", "Firebase", "Firebase Studio",
                    "Files by Google", "YouTube", "YouTube Music", "YouTube Studio", "YouTube Kids",
                    "Find My Device", "Digital Wellbeing", "Gboard", "Pixel Screenshots",
                )
            }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(8)
        Triple(Triple(total, withDirectLink, withCounts), withAccount, googleCounts)
    }

    var detailItem by remember { mutableStateOf<ScreenItemRecord?>(null) }
    var compareLeftId by remember { mutableStateOf<String?>(null) }
    var compareRightId by remember { mutableStateOf<String?>(null) }

    val comparableItems = remember(items) { items.take(30) }
    val leftItem = comparableItems.firstOrNull { it.id == compareLeftId } ?: comparableItems.getOrNull(0)
    val rightItem = comparableItems.firstOrNull { it.id == compareRightId } ?: comparableItems.getOrNull(1)

    detailItem?.let { item ->
        ScreenItemDetailDialog(
            store = store,
            item = item,
            allItems = items,
            onDismiss = { detailItem = null },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Recap",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "Daily and weekly summaries, cross-app moments, unfinished items, long scrolling spells, and side-by-side compare.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f),
                )
            }
        }

        // Daily recap, Weekly story, On this day
        item {
            InsightCard(title = daily.title, detail = daily.detail)
        }
        item {
            InsightCard(title = weekly.title, detail = weekly.detail)
        }
        if (onThisDay != null) {
            item {
                InsightCard(title = onThisDay.title, detail = onThisDay.detail)
            }
        }
        if (items.isNotEmpty()) {
            item(key = "exact-link-readiness") {
                val (triple, withAccount, googleCounts) = linkReadiness
                val (total, withDirectLink, withCounts) = triple
                val pctLink = if (total > 0) (withDirectLink * 100) / total else 0
                val pctCounts = if (total > 0) (withCounts * 100) / total else 0
                val pctAcc = if (total > 0) (withAccount * 100) / total else 0
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                        .border(1.dp, Verdigris.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Exact-link & engagement readiness",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Direct links: $withDirectLink/$total ($pctLink%) · Counts (V/L/S/C/R): $withCounts/$total ($pctCounts%) · Accounts: $withAccount/$total ($pctAcc%)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f),
                    )
                    if (googleCounts.isNotEmpty()) {
                        Text(
                            text = "Google apps detected: " + googleCounts.joinToString(" · ") { "${it.key} (${it.value})" },
                            style = MaterialTheme.typography.labelSmall,
                            color = Woad,
                        )
                    }
                }
            }
        }

        // Moments (cross-app word-matched grouping)
        item {
            Text(
                text = "Moments (${moments.size})",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        if (moments.isEmpty()) {
            item {
                EmptySectionCard(
                    title = "No cross-app moments yet",
                    detail = "Items across two or more apps are grouped here only when actual recorded words match.",
                )
            }
        } else {
            items(moments.take(8), key = { it.id }) { group ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                        .border(1.dp, Woad.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = group.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = group.reason,
                        style = MaterialTheme.typography.labelSmall,
                        color = Woad,
                    )
                    group.items.take(4).forEach { entry ->
                        Text(
                            text = "• ${entry.appLabel}: ${entry.title ?: entry.caption ?: entry.contentType}",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clickable { detailItem = entry },
                        )
                    }
                }
            }
        }

        // Continue section
        item {
            Text(
                text = "Continue (${continueList.size})",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        if (continueList.isEmpty()) {
            item {
                EmptySectionCard(
                    title = "Nothing waiting to resume",
                    detail = "Unfinished videos with saved playback position and pages you did not skim will appear here automatically.",
                )
            }
        } else {
            items(continueList.take(12), key = { "cont-${it.id}" }) { item ->
                ContinueItemCard(
                    store = store,
                    item = item,
                    onInspect = { detailItem = item },
                    onOpen = {
                        val url = item.urlOrDeepLink
                        if (!url.isNullOrBlank() && BrowserAndLinkRules.isSafeWebUrl(url)) {
                            // Fix: this used to force every link into Mnemora's own in-app
                            // browser, so tapping "Open" on a captured YouTube/Instagram/
                            // Pinterest item never opened that real app. Route through the
                            // installed app first, exactly like the Seen/Ask detail dialogs do.
                            app.mnemora.capture.IntentLaunchers.openLink(
                                context = context,
                                appLabel = item.appLabel,
                                url = url,
                                packageName = item.packageName,
                            )
                        }
                    },
                )
            }
        }

        // Time truth (scrolling spells >= 10 min)
        item {
            Text(
                text = "Time truth · Scrolling spells ≥ 10 min (${spells.size})",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        if (spells.isEmpty()) {
            item {
                EmptySectionCard(
                    title = "No long scrolling spells recorded",
                    detail = "Feed sessions of 10 minutes or more in Instagram, Pinterest, YouTube, Reddit, or X are listed here.",
                )
            }
        } else {
            items(spells.take(10), key = { "spell-${it.appLabel}-${it.startTimeMs}" }) { spell ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                        .border(1.dp, Weld.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = spell.appLabel,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = AppSwitchFormatter.formatDuration(spell.durationMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = Weld,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = AppSwitchFormatter.formatFullTimestamp(spell.startTimeMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    )
                }
            }
        }

        // Asked again
        item {
            Text(
                text = "Asked again (${repeated.size})",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        if (repeated.isEmpty()) {
            item {
                EmptySectionCard(
                    title = "No repeated searches or questions",
                    detail = "Questions or searches you repeat at least twice will be grouped here with their real timestamps.",
                )
            }
        } else {
            items(repeated.take(10), key = { "rep-${it.normalizedQuery}" }) { group ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                        .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = group.originalQuery,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${group.count}×",
                            style = MaterialTheme.typography.labelMedium,
                            color = Woad,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = "Latest: ${AppSwitchFormatter.formatFullTimestamp(group.latestMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    )
                    Text(
                        text = "Previous: ${AppSwitchFormatter.formatFullTimestamp(group.previousMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                    )
                }
            }
        }

        // Compare two recorded items side-by-side
        item {
            Text(
                text = "Compare",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        if (leftItem == null || rightItem == null) {
            item {
                EmptySectionCard(
                    title = "Capture at least two items to compare",
                    detail = "Compare shows only recorded facts side by side (app, title, account, link origin, time, duration, and colours).",
                )
            }
        } else {
            item {
                CompareItemsCard(
                    store = store,
                    candidates = comparableItems,
                    left = leftItem,
                    right = rightItem,
                    analyses = analyses,
                    onCycleLeft = {
                        val idx = comparableItems.indexOfFirst { it.id == leftItem.id }
                        compareLeftId = comparableItems[(idx + 1) % comparableItems.size].id
                    },
                    onCycleRight = {
                        val idx = comparableItems.indexOfFirst { it.id == rightItem.id }
                        compareRightId = comparableItems[(idx + 1) % comparableItems.size].id
                    },
                )
            }
        }
    }
}

@Composable
private fun InsightCard(title: String, detail: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f),
        )
    }
}

@Composable
private fun EmptySectionCard(title: String, detail: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.onBackground.copy(alpha = 0.22f), RoundedCornerShape(8.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(text = title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.72f),
        )
    }
}

@Composable
private fun ContinueItemCard(
    store: AppSwitchStore,
    item: ScreenItemRecord,
    onInspect: () -> Unit,
    onOpen: () -> Unit,
) {
    val canOpenWeb = !item.urlOrDeepLink.isNullOrBlank() && BrowserAndLinkRules.isSafeWebUrl(item.urlOrDeepLink)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
            .clickable { onInspect() }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val snapPath = item.encryptedSnapshotPath
        if (!snapPath.isNullOrBlank()) {
            EncryptedSnapshotImage(
                store = store,
                encryptedPath = snapPath,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .clip(RoundedCornerShape(6.dp)),
            )
        }
        Text(
            text = "${item.appLabel} · ${item.contentType}",
            style = MaterialTheme.typography.labelMedium,
            color = Woad,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = item.title ?: item.caption ?: item.fileName ?: item.urlOrDeepLink ?: "Recorded item",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (item.mediaPositionMs != null && item.mediaDurationMs != null && item.mediaDurationMs > 0L) {
            Text(
                text = "Stopped at ${AppSwitchFormatter.formatDuration(item.mediaPositionMs)} of ${AppSwitchFormatter.formatDuration(item.mediaDurationMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = Verdigris,
                fontWeight = FontWeight.Medium,
            )
        }
        Text(
            text = AppSwitchFormatter.formatFullTimestamp(item.startTimeMs, item.timezoneId),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
        )
        DisableSelection {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (canOpenWeb) {
                    OutlinedButton(onClick = onOpen) {
                        Text(if (item.linkOrigin == "youtube_search") "Open (matched by search)" else "Open")
                    }
                } else {
                    Text(
                        text = "link not captured",
                        style = MaterialTheme.typography.labelSmall,
                        color = Weld,
                    )
                }
                OutlinedButton(onClick = onInspect) {
                    Text("Details")
                }
            }
        }
    }
}

@Composable
private fun CompareItemsCard(
    store: AppSwitchStore,
    candidates: List<ScreenItemRecord>,
    left: ScreenItemRecord,
    right: ScreenItemRecord,
    analyses: Map<String, ImageAnalysisResult>,
    onCycleLeft: () -> Unit,
    onCycleRight: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f), RoundedCornerShape(8.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Only recorded facts are compared (${candidates.size} recent items available). Empty fields stay —.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
        )
        DisableSelection {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = onCycleLeft, modifier = Modifier.weight(1f)) {
                    Text("Change A", maxLines = 1)
                }
                OutlinedButton(onClick = onCycleRight, modifier = Modifier.weight(1f)) {
                    Text("Change B", maxLines = 1)
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                if (!left.encryptedSnapshotPath.isNullOrBlank()) {
                    EncryptedSnapshotImage(
                        store = store,
                        encryptedPath = left.encryptedSnapshotPath,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(100.dp)
                            .clip(RoundedCornerShape(6.dp)),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                if (!right.encryptedSnapshotPath.isNullOrBlank()) {
                    EncryptedSnapshotImage(
                        store = store,
                        encryptedPath = right.encryptedSnapshotPath,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(100.dp)
                            .clip(RoundedCornerShape(6.dp)),
                    )
                }
            }
        }

        val leftColours = left.uniqueImageId?.let { analyses[it]?.dominantColours?.joinToString(", ") }.orEmpty()
        val rightColours = right.uniqueImageId?.let { analyses[it]?.dominantColours?.joinToString(", ") }.orEmpty()

        CompareRow("App", left.appLabel, right.appLabel)
        CompareRow("Type", left.contentType, right.contentType)
        CompareRow("Title", left.title.orEmpty(), right.title.orEmpty())
        CompareRow("Account", left.accountOrChannel.orEmpty(), right.accountOrChannel.orEmpty())
        CompareRow("Folder", left.folder.orEmpty(), right.folder.orEmpty())
        CompareRow("Link origin", left.linkOrigin.orEmpty(), right.linkOrigin.orEmpty())
        CompareRow(
            "Duration",
            left.durationMs()?.let { AppSwitchFormatter.formatDuration(it) }.orEmpty(),
            right.durationMs()?.let { AppSwitchFormatter.formatDuration(it) }.orEmpty(),
        )
        CompareRow("Colours", leftColours, rightColours)
        CompareRow(
            "Start",
            AppSwitchFormatter.formatClockTime(left.startTimeMs, left.timezoneId),
            AppSwitchFormatter.formatClockTime(right.startTimeMs, right.timezoneId),
        )
    }
}

@Composable
private fun CompareRow(label: String, a: String, b: String) {
    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = a.ifBlank { "—" },
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = b.ifBlank { "—" },
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

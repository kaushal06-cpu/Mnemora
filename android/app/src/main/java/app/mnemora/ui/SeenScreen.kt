package app.mnemora.ui

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mnemora.capture.AutoFindController
import app.mnemora.capture.IntentLaunchers
import app.mnemora.capture.PermissionHelpers
import app.mnemora.data.AppSwitchStore
import app.mnemora.data.ScreenRecordingStore
import app.mnemora.domain.AppSwitchFormatter
import app.mnemora.domain.AppSwitchRecord
import app.mnemora.domain.AutoFindCandidateSummary
import app.mnemora.domain.AutoFindTarget
import app.mnemora.domain.BrowserAndLinkRules
import app.mnemora.domain.CaptureCompleteness
import app.mnemora.domain.CaptureCompletenessRules
import app.mnemora.domain.CapturedNotificationRecord
import app.mnemora.domain.ContextReconstructor
import app.mnemora.domain.ExactFindAdapterRegistry
import app.mnemora.domain.NavigationTier
import app.mnemora.domain.NotificationCaptureRules
import app.mnemora.domain.ScreenItemRecord
import app.mnemora.domain.ScreenRecordingRecord
import app.mnemora.domain.ScreenRecordingRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class SeenSection { ITEMS, RECORDINGS, NOTIFICATIONS }

private val QUICK_TAGS = listOf("Watch later", "Important", "Study", "Ideas", "Shopping")

private val PINNED_SEEN_APPS = listOf(
    "WhatsApp",
    "Instagram",
    "LinkedIn",
    "Pinterest",
    "Reddit",
    "YouTube",
    "Chrome",
    "Google",
    "Google AI Studio",
    "Gemini",
    "Google Drive",
    "Google Slides",
    "Files by Google",
    "NetMirror",
)

private fun matchesSelectedApp(appLabel: String, packageName: String, selectedApp: String?): Boolean {
    if (selectedApp.isNullOrBlank()) return true
    val target = selectedApp.lowercase()
    val labelLower = appLabel.lowercase()
    val pkgLower = packageName.lowercase()
    return labelLower == target ||
        (target == "whatsapp" && pkgLower in setOf("com.whatsapp", "com.whatsapp.w4b")) ||
        (target == "instagram" && pkgLower == "com.instagram.android") ||
        (target == "linkedin" && pkgLower == "com.linkedin.android") ||
        (target == "pinterest" && pkgLower == "com.pinterest") ||
        (target == "reddit" && pkgLower == "com.reddit.frontpage") ||
        (target == "youtube" && pkgLower == "com.google.android.youtube") ||
        (target == "files by google" && pkgLower == "com.google.android.apps.nbu.files") ||
        (target == "gemini" && pkgLower in setOf("com.google.android.apps.bard", "com.google.android.apps.gemini")) ||
        (target == "google drive" && (pkgLower == "com.google.android.apps.docs" || labelLower == "google drive folder")) ||
        (target == "google slides" && pkgLower in setOf("com.google.android.apps.docs.editors.slides", "com.google.android.apps.docs.editors.punch")) ||
        (target == "netmirror" && pkgLower.contains("netmirror"))
}

private enum class SeenItemFilter(val label: String) {
    ALL("All"),
    SAVED("Saved"),
    STARRED("Starred"),
    TAGGED("Tagged"),
    EXACT("Exact links"),
    MOVIE_SERIES("Movies & Series"),
    VIDEO("Videos"),
    REEL("Reels"),
    POST("Posts"),
    STORY("Stories"),
    PIN("Pins"),
    PHOTO("Photos"),
    PAGE("Pages"),
    SEARCH("Searches"),
    AD("Ads"),
}

@Composable
internal fun AutoFindStatusBanner(
    statusMessage: String?,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Woad.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
            .border(1.dp, Woad.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = statusMessage ?: "Auto-Find is running…",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        DisableSelection {
            TextButton(onClick = onStop) {
                Text("Stop", color = Madder, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
internal fun AutoFindBestCandidateBanner(
    summary: AutoFindCandidateSummary,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val accent = if (summary.exactMatch) Verdigris else Weld
    val headerText = when {
        summary.exactMatch -> "Exact match verified (${summary.appLabel} · ${summary.tabName ?: summary.contentType})"
        summary.alternativeCandidates.size > 1 ->
            "${summary.alternativeCandidates.size} candidates fit — choose one (${summary.appLabel})"
        !summary.failedStep.isNullOrBlank() ->
            "Stopped at ${summary.failedStep} (${summary.appLabel})"
        else -> "Closest match seen (${summary.appLabel} · ${summary.tabName ?: "feed"})"
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(accent.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
            .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = headerText,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = accent,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            DisableSelection {
                TextButton(onClick = onDismiss) {
                    Text("Dismiss", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        if (summary.comparisonLine.isNotBlank()) {
            Text(
                text = summary.comparisonLine,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!summary.exactMatch && !summary.rejectionReason.isNullOrBlank() && summary.rejectionReason != summary.comparisonLine) {
            Text(
                text = "Reason: ${summary.rejectionReason}",
                style = MaterialTheme.typography.labelSmall,
                color = Madder,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (summary.matchedFields.isNotEmpty()) {
            Text(
                text = "Matched: ${summary.matchedFields.joinToString(", ")}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (summary.alternativeCandidates.size > 1) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                summary.alternativeCandidates.take(5).forEachIndexed { idx, candidate ->
                    val line = buildString {
                        append("${idx + 1}. ")
                        append(candidate.captionSnippet?.takeIf { it.isNotBlank() } ?: candidate.label)
                        if (!candidate.postedDateText.isNullOrBlank()) append(" (${candidate.postedDateText})")
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.75f))
                            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                            .clickable {
                                val copy = buildString {
                                    append(candidate.label)
                                    if (!candidate.captionSnippet.isNullOrBlank()) append(" — ${candidate.captionSnippet}")
                                    if (candidate.comparisonLine.isNotBlank()) append("\n${candidate.comparisonLine}")
                                }
                                IntentLaunchers.copyToClipboard(
                                    context = context,
                                    label = "Mnemora candidate",
                                    text = copy,
                                    toastMessage = "Candidate ${idx + 1} copied so you can open it in ${summary.appLabel}.",
                                )
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = line,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (candidate.comparisonLine.isNotBlank()) {
                            Text(
                                text = candidate.comparisonLine,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        if (!summary.exactMatch && summary.adapterLimits.isNotEmpty()) {
            Text(
                text = "App limit: ${summary.adapterLimits.first()}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun SeenScreen(
    store: AppSwitchStore,
    items: List<ScreenItemRecord>,
    notifications: List<CapturedNotificationRecord> = emptyList(),
    notificationListenerEnabled: Boolean = true,
    switches: List<AppSwitchRecord> = emptyList(),
    initialSection: String = "ITEMS",
    onSectionChanged: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val recStore = remember(context) { ScreenRecordingStore.get(context) }
    val recordings by recStore.recordings.collectAsState()
    val starredIds by store.starredItemIds.collectAsState()
    val itemNotes by store.itemNotes.collectAsState()
    val itemTags by store.itemTags.collectAsState()
    val autoFindRunning by AutoFindController.isRunning.collectAsState()
    val autoFindStatus by AutoFindController.statusMessage.collectAsState()
    val lastBestCandidate by AutoFindController.lastBestCandidate.collectAsState()

    fun parseSection(raw: String): SeenSection = when (raw) {
        "NOTIFICATIONS" -> SeenSection.NOTIFICATIONS
        "RECORDINGS" -> SeenSection.RECORDINGS
        else -> SeenSection.ITEMS
    }
    var section by remember { mutableStateOf(parseSection(initialSection)) }
    LaunchedEffect(initialSection) {
        section = parseSection(initialSection)
    }

    var selectedItem by remember { mutableStateOf<ScreenItemRecord?>(null) }
    var selectedNotification by remember { mutableStateOf<CapturedNotificationRecord?>(null) }
    var playingRecording by remember { mutableStateOf<Pair<ScreenRecordingRecord, Long>?>(null) }
    var pendingPinAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showPinVerify by remember { mutableStateOf(false) }
    var recordingFeedback by remember { mutableStateOf<String?>(null) }
    var itemQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(SeenItemFilter.ALL) }
    var activeApp by remember { mutableStateOf<String?>(null) }
    var activeAccount by remember { mutableStateOf<String?>(null) }
    var activeTag by remember { mutableStateOf<String?>(null) }
    var notificationQuery by remember { mutableStateOf("") }

    fun withOwnerAuth(title: String, subtitle: String, action: () -> Unit) {
        runProtectedAuth(
            context = context,
            title = title,
            subtitle = subtitle,
            onRequirePinDialog = {
                pendingPinAction = action
                showPinVerify = true
            },
            onAuthorized = action,
            onDenied = { msg -> recordingFeedback = msg },
        )
    }

    if (showPinVerify) {
        ProtectedPinVerifyDialog(
            store = store,
            onVerified = {
                showPinVerify = false
                pendingPinAction?.invoke()
                pendingPinAction = null
            },
            onDismiss = {
                showPinVerify = false
                pendingPinAction = null
            },
        )
    }

    playingRecording?.let { (rec, seekMs) ->
        ScreenRecordingPlayerDialog(
            recording = rec,
            initialSeekMs = seekMs,
            onDismiss = { playingRecording = null },
        )
    }

    selectedItem?.let { item ->
        ScreenItemDetailDialog(
            store = store,
            item = item,
            allItems = items,
            switches = switches,
            recordings = recordings,
            onPlayRecording = { rec, seekMs ->
                withOwnerAuth("Open Protected Recording", "Verify identity to play this clip") {
                    playingRecording = rec to seekMs
                }
            },
            onDismiss = { selectedItem = null },
        )
    }

    selectedNotification?.let { notif ->
        NotificationDetailDialog(
            notification = notif,
            onDismiss = { selectedNotification = null },
        )
    }

    // Hide legacy launcher/literal-"null" entries captured by older app versions.
    val visibleItems = remember(items) {
        items.filterNot { item ->
            val badTitle = item.title?.trim()?.lowercase() in setOf("null", "undefined") &&
                item.encryptedSnapshotPath.isNullOrBlank()
            val noisyPkg = app.mnemora.capture.AppAdapterRegistry.isNoisyScreenItemPackage(item.packageName) &&
                item.title?.trim()?.lowercase() in setOf("null", "undefined", null, "")
            badTitle || noisyPkg
        }
    }

    val availableApps = remember(visibleItems, notifications, section) {
        val discovered = if (section == SeenSection.ITEMS) {
            visibleItems.map { it.appLabel.trim() }
        } else {
            notifications.map { it.appLabel.trim() }
        }.filter { it.isNotBlank() && !it.contains('.') }
            .distinctBy { it.lowercase() }
            .filter { cand -> PINNED_SEEN_APPS.none { it.equals(cand, ignoreCase = true) } }
            .sortedBy { it.lowercase() }
        PINNED_SEEN_APPS + discovered
    }

    val topAccounts = remember(visibleItems, activeApp) {
        visibleItems
            .filter { matchesSelectedApp(it.appLabel, it.packageName, activeApp) }
            .mapNotNull { it.accountOrChannel?.trim()?.takeIf { s -> s.length >= 2 } }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(16)
            .map { it.key to it.value }
    }

    val filteredItems = remember(visibleItems, itemQuery, activeFilter, activeApp, activeAccount, activeTag, starredIds, itemNotes, itemTags) {
        val q = itemQuery.trim().lowercase()
        visibleItems.filter { item ->
            if (!matchesSelectedApp(item.appLabel, item.packageName, activeApp)) return@filter false
            if (!activeAccount.isNullOrBlank() && !item.accountOrChannel.equals(activeAccount, ignoreCase = true)) {
                return@filter false
            }
            val tags = itemTags[item.id].orEmpty()
            val matchesFilter = when (activeFilter) {
                SeenItemFilter.ALL -> true
                SeenItemFilter.SAVED -> item.engagement?.isSaved == true || item.engagement?.saved != null
                SeenItemFilter.STARRED -> item.id in starredIds
                SeenItemFilter.TAGGED -> tags.isNotEmpty()
                SeenItemFilter.EXACT -> !item.urlOrDeepLink.isNullOrBlank() &&
                    BrowserAndLinkRules.linkBadgeLabel(item.urlOrDeepLink, item.linkOrigin) in setOf("exact", "matched")
                SeenItemFilter.MOVIE_SERIES -> item.contentType in setOf("movie", "series") ||
                    BrowserAndLinkRules.isStreamingPackageOrLabel(item.packageName, item.appLabel)
                SeenItemFilter.VIDEO -> item.contentType == "video"
                SeenItemFilter.REEL -> item.contentType == "reel"
                SeenItemFilter.POST -> item.contentType == "post"
                SeenItemFilter.STORY -> item.contentType == "story"
                SeenItemFilter.PIN -> item.contentType == "pin"
                SeenItemFilter.PHOTO -> item.contentType == "photo"
                SeenItemFilter.PAGE -> item.contentType == "page"
                SeenItemFilter.SEARCH -> item.contentType == "search"
                SeenItemFilter.AD -> item.contentType == "ad"
            }
            if (!matchesFilter) return@filter false
            val wantedTag = activeTag
            if (wantedTag != null && wantedTag !in tags) return@filter false
            if (q.isEmpty()) return@filter true
            app.mnemora.domain.EngagementMetricsRules.matchesItemSearch(
                item = item,
                query = itemQuery,
                extraText = (itemNotes[item.id].orEmpty() + " " + tags.joinToString(" ")).trim(),
            )
        }
    }

    val filteredNotifications = remember(notifications, notificationQuery, activeApp) {
        NotificationCaptureRules.filterNotifications(
            notifications = notifications.filter { matchesSelectedApp(it.appLabel, it.packageName, activeApp) },
            query = notificationQuery,
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Seen",
                    style = MaterialTheme.typography.headlineMedium,
                )
                if (section == SeenSection.ITEMS && filteredItems.isNotEmpty()) {
                    DisableSelection {
                        OutlinedButton(
                            onClick = {
                                val header = buildString {
                                    append("Mnemora Report")
                                    activeApp?.let { append(" · $it") }
                                    if (activeFilter != SeenItemFilter.ALL) append(" · ${activeFilter.label}")
                                    append(" (${filteredItems.size} items)")
                                }
                                val body = filteredItems.take(25).joinToString("\n\n") { it ->
                                    val who = it.accountOrChannel?.takeIf { s -> s.isNotBlank() }?.let { " · $it" }.orEmpty()
                                    val title = it.title?.takeIf { s -> s.isNotBlank() } ?: it.caption?.take(80) ?: it.contentType
                                    val stats = it.engagement?.formatSummary()?.takeIf { s -> s.isNotBlank() }?.let { "\n   $it" }.orEmpty()
                                    val link = it.urlOrDeepLink?.takeIf { s -> s.isNotBlank() }?.let { "\n   $it" }.orEmpty()
                                    "• [${it.appLabel} ${it.contentType}]$who\n   $title$stats$link"
                                }
                                IntentLaunchers.shareText(context, "$header\n\n$body", "Mnemora Seen Report")
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text("Share list", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            DisableSelection {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val sections = listOf(
                        Triple(SeenSection.ITEMS, "Items (${visibleItems.size})", "ITEMS"),
                        Triple(SeenSection.RECORDINGS, "Videos (${recordings.size})", "RECORDINGS"),
                        Triple(SeenSection.NOTIFICATIONS, "Alerts (${notifications.size})", "NOTIFICATIONS"),
                    )
                    sections.forEach { (sec, label, key) ->
                        val active = section == sec
                        if (active) {
                            Button(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    section = sec
                                    onSectionChanged(key)
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                            ) {
                                Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                            }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    section = sec
                                    onSectionChanged(key)
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                            ) {
                                Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                // Pinned top bar of individual apps (WhatsApp, Instagram, LinkedIn, Pinterest, Reddit, YouTube + others).
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    item(key = "app-chip-all") {
                        val totalCount = if (section == SeenSection.ITEMS) visibleItems.size else notifications.size
                        FilterChip(
                            selected = activeApp == null,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                activeApp = null
                            },
                            label = {
                                Text(
                                    text = "All apps ($totalCount)",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                )
                            },
                        )
                    }
                    items(availableApps, key = { "app-chip-$it" }) { appName ->
                        val count = remember(visibleItems, notifications, section, appName) {
                            if (section == SeenSection.ITEMS) {
                                visibleItems.count { matchesSelectedApp(it.appLabel, it.packageName, appName) }
                            } else {
                                notifications.count { matchesSelectedApp(it.appLabel, it.packageName, appName) }
                            }
                        }
                        FilterChip(
                            selected = activeApp.equals(appName, ignoreCase = true),
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                activeApp = if (activeApp.equals(appName, ignoreCase = true)) null else appName
                            },
                            label = {
                                Text(
                                    text = if (count > 0) "$appName ($count)" else appName,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                )
                            },
                        )
                    }
                }
                if (activeApp == null && section == SeenSection.ITEMS && visibleItems.isNotEmpty()) {
                    val topAppsLine = remember(visibleItems) {
                        visibleItems
                            .groupingBy { it.appLabel.trim().ifBlank { "Other" } }
                            .eachCount()
                            .entries
                            .sortedByDescending { it.value }
                            .take(5)
                            .joinToString(" · ") { "${it.key} ${it.value}" }
                    }
                    if (topAppsLine.isNotBlank()) {
                        Text(
                            text = "Top captured: $topAppsLine",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.68f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "seen-header", contentType = "header") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (autoFindRunning) {
                    AutoFindStatusBanner(
                        statusMessage = autoFindStatus,
                        onStop = { AutoFindController.cancel(context, "Auto-find stopped.") },
                    )
                } else {
                    lastBestCandidate?.let { best ->
                        AutoFindBestCandidateBanner(
                            summary = best,
                            onDismiss = { AutoFindController.clearLastBestCandidate() },
                        )
                    }
                }
                Text(
                    text = when (section) {
                        SeenSection.ITEMS -> "Reels, videos, posts, stories, chats, and photos saved on-device. Use Find exact or Exact account right on any card."
                        SeenSection.RECORDINGS -> "Full-phone screen video recordings saved privately on-device with clickable app/reel timeline markers."
                        SeenSection.NOTIFICATIONS -> "Incoming notifications saved locally with exact app, sender, text, conversation, channel, and time. OTP/verification codes are hidden automatically."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f),
                )
            }
        }

        if (section == SeenSection.RECORDINGS) {
            item(key = "rec-live-banner", contentType = "rec_banner") {
                ScreenRecordingLiveBanner()
            }
            if (!recordingFeedback.isNullOrBlank()) {
                item(key = "rec-feedback", contentType = "banner") {
                    Text(
                        text = recordingFeedback.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.onBackground.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
                            .padding(10.dp),
                    )
                }
            }
            if (recordings.isEmpty()) {
                item(key = "rec-empty", contentType = "empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.onBackground.copy(alpha = 0.24f),
                                RoundedCornerShape(8.dp),
                            )
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("No protected recordings yet", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Tap Start recording above to capture your phone screen into AES-256-GCM encrypted clips using Android’s official MediaProjection prompt.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.8f),
                        )
                    }
                }
            } else {
                items(recordings, key = { it.id }, contentType = { "recording" }) { rec ->
                    ScreenRecordingCard(
                        recording = rec,
                        onPlay = { seekMs ->
                            withOwnerAuth("Open Protected Recording", "Verify identity to play this clip") {
                                playingRecording = rec to seekMs
                            }
                        },
                        onExport = {
                            withOwnerAuth("Export Protected Recording", "Verify identity to export decrypted MP4 to Movies") {
                                recordingFeedback = "Exporting clip to Movies/Mnemora Protected…"
                                recStore.exportToGallery(rec) { _, msg ->
                                    recordingFeedback = msg
                                }
                            }
                        },
                        onDelete = {
                            withOwnerAuth("Delete Recording", "Verify identity to delete this clip") {
                                recStore.deleteRecording(rec.id)
                                recordingFeedback = "Recording securely deleted."
                            }
                        },
                    )
                }
            }
        } else if (section == SeenSection.ITEMS) {
            item(key = "seen-item-filters", contentType = "filters") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = itemQuery,
                        onValueChange = { itemQuery = it },
                        label = { Text("Search link, domain, saved, views, likes, shares, comments, reposts, movies") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        trailingIcon = if (itemQuery.isNotEmpty()) {
                            {
                                DisableSelection {
                                    TextButton(onClick = { itemQuery = "" }) {
                                        Text("Clear", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        } else null,
                    )
                    DisableSelection {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(SeenItemFilter.entries, key = { it.name }) { filter ->
                                val count = remember(visibleItems, filter, starredIds, itemTags) {
                                    when (filter) {
                                        SeenItemFilter.ALL -> visibleItems.size
                                        SeenItemFilter.SAVED -> visibleItems.count { it.engagement?.isSaved == true || it.engagement?.saved != null }
                                        SeenItemFilter.STARRED -> visibleItems.count { it.id in starredIds }
                                        SeenItemFilter.TAGGED -> visibleItems.count { !itemTags[it.id].isNullOrEmpty() }
                                        SeenItemFilter.EXACT -> visibleItems.count {
                                            !it.urlOrDeepLink.isNullOrBlank() &&
                                                BrowserAndLinkRules.linkBadgeLabel(it.urlOrDeepLink, it.linkOrigin) in setOf("exact", "matched")
                                        }
                                        SeenItemFilter.MOVIE_SERIES -> visibleItems.count {
                                            it.contentType in setOf("movie", "series") ||
                                                BrowserAndLinkRules.isStreamingPackageOrLabel(it.packageName, it.appLabel)
                                        }
                                        SeenItemFilter.VIDEO -> visibleItems.count { it.contentType == "video" }
                                        SeenItemFilter.REEL -> visibleItems.count { it.contentType == "reel" }
                                        SeenItemFilter.POST -> visibleItems.count { it.contentType == "post" }
                                        SeenItemFilter.STORY -> visibleItems.count { it.contentType == "story" }
                                        SeenItemFilter.PIN -> visibleItems.count { it.contentType == "pin" }
                                        SeenItemFilter.PHOTO -> visibleItems.count { it.contentType == "photo" }
                                        SeenItemFilter.PAGE -> visibleItems.count { it.contentType == "page" }
                                        SeenItemFilter.SEARCH -> visibleItems.count { it.contentType == "search" }
                                        SeenItemFilter.AD -> visibleItems.count { it.contentType == "ad" }
                                    }
                                }
                                FilterChip(
                                    selected = activeFilter == filter,
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        activeFilter = filter
                                        if (filter != SeenItemFilter.TAGGED && activeTag != null) {
                                            activeTag = null
                                        }
                                    },
                                    label = {
                                        Text(
                                            text = if (count > 0 || filter == SeenItemFilter.ALL) "${filter.label} ($count)" else filter.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                        )
                                    },
                                )
                            }
                        }
                        if (activeFilter == SeenItemFilter.TAGGED || activeTag != null || itemTags.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(QUICK_TAGS, key = { "qtag-$it" }) { tag ->
                                    val tagCount = remember(visibleItems, itemTags, tag) {
                                        visibleItems.count { tag in itemTags[it.id].orEmpty() }
                                    }
                                    FilterChip(
                                        selected = activeTag == tag,
                                        onClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            activeTag = if (activeTag == tag) null else tag
                                        },
                                        label = {
                                            Text(
                                                text = if (tagCount > 0) "#$tag ($tagCount)" else "#$tag",
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                            )
                                        },
                                    )
                                }
                            }
                        }
                        if (topAccounts.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (!activeAccount.isNullOrBlank()) {
                                    item(key = "acc-clear") {
                                        FilterChip(
                                            selected = true,
                                            onClick = { activeAccount = null },
                                            label = { Text("Account: $activeAccount ×", style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                                        )
                                    }
                                }
                                items(topAccounts, key = { "acc-${it.first}" }) { (accountName, accCount) ->
                                    FilterChip(
                                        selected = activeAccount.equals(accountName, ignoreCase = true),
                                        onClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            activeAccount = if (activeAccount.equals(accountName, ignoreCase = true)) null else accountName
                                        },
                                        label = {
                                            Text(
                                                text = "$accountName ($accCount)",
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (filteredItems.isEmpty()) {
                item(key = "seen-empty", contentType = "empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.onBackground.copy(alpha = 0.24f),
                                RoundedCornerShape(8.dp),
                            )
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            if (visibleItems.isEmpty()) "No screen items captured yet" else "No matching items",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            if (visibleItems.isEmpty()) {
                                "Turn on Accessibility (and optional Notification access for YouTube info + Media access for Gallery). Open a video, reel, post, or photo and it will appear here."
                            } else {
                                "Try clearing your search or switching the filter chip above."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.8f),
                        )
                    }
                }
            } else {
                items(
                    items = filteredItems,
                    key = { it.id },
                    contentType = { "screen_item" },
                ) { item ->
                    val recMatch = remember(item.startTimeMs, recordings) {
                        ScreenRecordingRules.findRecordingForTimestamp(recordings, item.startTimeMs)
                    }
                    ScreenItemCard(
                        store = store,
                        item = item,
                        isStarred = item.id in starredIds,
                        note = itemNotes[item.id],
                        tags = itemTags[item.id].orEmpty(),
                        recordingMatch = recMatch,
                        autoFindRunning = autoFindRunning,
                        onPlayRecording = { match -> playingRecording = match.recording to match.offsetMs },
                        onClick = { selectedItem = item },
                    )
                }
            }
        } else {
            item(key = "notif-search", contentType = "search") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = notificationQuery,
                        onValueChange = { notificationQuery = it },
                        label = { Text("Search notifications (app, sender, text)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    if (!notificationListenerEnabled) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Weld.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                                .border(1.dp, Weld.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Notification access is off",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Weld,
                            )
                            Text(
                                text = "Allow Notification access so Mnemora can save non-excluded notification details locally.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            OutlinedButton(onClick = { PermissionHelpers.openNotificationListenerSettings(context) }) {
                                Text("Open Notification access")
                            }
                        }
                    }
                }
            }

            if (filteredNotifications.isEmpty()) {
                item(key = "notif-empty", contentType = "empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.onBackground.copy(alpha = 0.24f),
                                RoundedCornerShape(8.dp),
                            )
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            if (notificationQuery.isBlank()) "No notifications captured yet" else "No matching notifications",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            if (notificationQuery.isBlank()) {
                                "Excluded banking, payment, password manager, system ongoing, and group-summary alerts are skipped automatically."
                            } else {
                                "Try a different app name, sender, or keyword."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.8f),
                        )
                    }
                }
            } else {
                items(
                    items = filteredNotifications,
                    key = { it.id },
                    contentType = { "notification" },
                ) { notif ->
                    NotificationCard(
                        notification = notif,
                        onClick = { selectedNotification = notif },
                    )
                }
            }
        }
    }
    }
}

@Composable
private fun NotificationCard(
    notification: CapturedNotificationRecord,
    onClick: () -> Unit,
) {
    val formattedTime = remember(notification.postedAtMs, notification.timezoneId) {
        AppSwitchFormatter.formatFullTimestamp(notification.postedAtMs, notification.timezoneId)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(
                1.dp,
                if (notification.isRedacted) Weld.copy(alpha = 0.45f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f),
                RoundedCornerShape(8.dp),
            )
            .smoothPressClickable { onClick() }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = notification.appLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = Woad,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (notification.isRedacted) {
                Text(
                    text = "code hidden",
                    style = MaterialTheme.typography.labelSmall,
                    color = Weld,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                )
            } else if (!notification.category.isNullOrBlank()) {
                Text(
                    text = notification.category,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (!notification.conversationTitle.isNullOrBlank()) {
            Text(
                text = notification.conversationTitle,
                style = MaterialTheme.typography.labelSmall,
                color = Verdigris,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!notification.title.isNullOrBlank()) {
            Text(
                text = notification.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val bodyText = notification.messagesSummary ?: notification.text
        if (!bodyText.isNullOrBlank()) {
            Text(
                text = bodyText,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.84f),
            )
        }
        if (!notification.subText.isNullOrBlank()) {
            Text(
                text = notification.subText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.64f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = formattedTime,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.66f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun NotificationDetailDialog(
    notification: CapturedNotificationRecord,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val copyPayload = remember(notification) {
        NotificationCaptureRules.formatNotificationDetails(notification)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            SelectionContainer {
                Text("${notification.appLabel} notification")
            }
        },
        text = {
            SelectionContainer {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (notification.isRedacted) {
                        Text(
                            text = "Sensitive OTP / verification code was automatically hidden before saving.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Weld,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    ItemDetailField("App", "${notification.appLabel} (${notification.packageName})")
                    ItemDetailField("Conversation / group", notification.conversationTitle.orEmpty())
                    ItemDetailField("Title / sender", notification.title.orEmpty())
                    ItemDetailField("Message / text", notification.text.orEmpty())
                    ItemDetailField("Chat lines", notification.messagesSummary.orEmpty())
                    ItemDetailField("Subtext", notification.subText.orEmpty())
                    ItemDetailField("Notification channel", notification.channelId.orEmpty())
                    ItemDetailField("Category", notification.category.orEmpty())
                    ItemDetailField(
                        "Received time",
                        AppSwitchFormatter.formatFullTimestamp(notification.postedAtMs, notification.timezoneId),
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))
                    DisableSelection {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = {
                                    IntentLaunchers.openApp(context, notification.packageName, notification.appLabel)
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Open ${notification.appLabel}")
                            }
                            OutlinedButton(
                                onClick = {
                                    IntentLaunchers.copyToClipboard(
                                        context = context,
                                        label = "Mnemora notification",
                                        text = copyPayload,
                                        toastMessage = "Copied notification details",
                                    )
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Copy exact details")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            DisableSelection {
                OutlinedButton(onClick = onDismiss) {
                    Text("Close")
                }
            }
        },
    )
}

@Composable
fun ScreenItemCard(
    store: AppSwitchStore,
    item: ScreenItemRecord,
    isStarred: Boolean = false,
    note: String? = null,
    tags: Set<String> = emptySet(),
    recordingMatch: app.mnemora.domain.RecordingMatch? = null,
    autoFindRunning: Boolean = false,
    onPlayRecording: ((app.mnemora.domain.RecordingMatch) -> Unit)? = null,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val dur = item.durationMs()
    val formattedTime = remember(item.startTimeMs, item.timezoneId) {
        AppSwitchFormatter.formatFullTimestamp(item.startTimeMs, item.timezoneId)
    }
    val linkStatus = remember(item.urlOrDeepLink, item.linkOrigin) {
        formatLinkStatus(item)
    }
    val openAccountUrl = remember(item.appLabel, item.accountOrChannel, item.contentType) {
        BrowserAndLinkRules.buildOpenAccountUrl(
            appLabel = item.appLabel,
            accountOrChannel = item.accountOrChannel,
            contentType = item.contentType,
        )
    }
    val exactQueryText = remember(item.appLabel, item.contentType, item.title, item.accountOrChannel, item.caption, item.searchWords) {
        BrowserAndLinkRules.buildExactContentQuery(
            appLabel = item.appLabel,
            contentType = item.contentType,
            title = item.title,
            accountOrChannel = item.accountOrChannel,
            caption = item.caption,
            searchWords = item.searchWords,
        )
    }
    val directUrl = remember(item.urlOrDeepLink, item.linkOrigin) {
        item.urlOrDeepLink?.takeIf {
            item.linkOrigin != "profile_handle" &&
                BrowserAndLinkRules.isSafeWebUrl(it) &&
                BrowserAndLinkRules.isDirectContentUrl(it)
        }
    }
    val canAutoFind = !directUrl.isNullOrBlank() ||
        !item.accountOrChannel.isNullOrBlank() ||
        !item.title.isNullOrBlank() ||
        !item.caption.isNullOrBlank() ||
        !item.searchWords.isNullOrBlank()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f), RoundedCornerShape(10.dp))
            .smoothPressClickable { onClick() }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val snapPath = item.encryptedSnapshotPath
        if (!snapPath.isNullOrBlank()) {
            EncryptedSnapshotImage(
                store = store,
                encryptedPath = snapPath,
                maxDimPx = 640,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(170.dp)
                    .clip(RoundedCornerShape(6.dp)),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = (if (isStarred) "★ " else "") + "${item.appLabel} · ${item.contentType}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (isStarred) Weld else Woad,
            )
            if (item.skimmed) {
                Text(
                    text = "skimmed",
                    style = MaterialTheme.typography.labelSmall,
                    color = Weld,
                    fontWeight = FontWeight.SemiBold,
                )
            } else if (dur != null) {
                Text(
                    text = AppSwitchFormatter.formatDuration(dur),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        if (!item.title.isNullOrBlank()) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!item.accountOrChannel.isNullOrBlank()) {
            Text(
                text = item.accountOrChannel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!item.caption.isNullOrBlank() && item.caption != item.title) {
            Text(
                text = item.caption,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.76f),
            )
        }
        val engagementSummary = remember(item.engagement) {
            item.engagement?.formatSummary().orEmpty()
        }
        if (engagementSummary.isNotBlank()) {
            Text(
                text = engagementSummary,
                style = MaterialTheme.typography.labelSmall,
                color = Woad,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (tags.isNotEmpty()) {
            Text(
                text = tags.sorted().joinToString(" · ") { "#$it" },
                style = MaterialTheme.typography.labelSmall,
                color = Woad,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!note.isNullOrBlank()) {
            Text(
                text = "Note: $note",
                style = MaterialTheme.typography.labelSmall,
                color = Verdigris,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = formattedTime,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val completeness = remember(item) { CaptureCompletenessRules.assess(item) }
        val navTier = remember(item) {
            BrowserAndLinkRules.navigationTier(
                url = item.urlOrDeepLink,
                linkOrigin = item.linkOrigin,
                hasSearchableContent = !item.title.isNullOrBlank() ||
                    !item.accountOrChannel.isNullOrBlank() ||
                    !item.caption.isNullOrBlank() ||
                    !item.searchWords.isNullOrBlank(),
            )
        }
        Text(
            text = "${BrowserAndLinkRules.navigationTierLabel(navTier)} · $linkStatus",
            style = MaterialTheme.typography.labelSmall,
            color = when (navTier) {
                NavigationTier.EXACT_DESTINATION -> Verdigris
                NavigationTier.TARGETED_SEARCH -> Woad
                NavigationTier.NOT_CAPTURED -> Weld
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (completeness.level != CaptureCompleteness.COMPLETE) {
            Text(
                text = completeness.shortNote(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // Direct one-tap action bar right on the card so Exact Reel / Exact Account / Watch Video
        // are always visible without digging into the detail dialog.
        if (directUrl != null || canAutoFind || !openAccountUrl.isNullOrBlank() || recordingMatch != null) {
            DisableSelection {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (directUrl != null) {
                        item(key = "card-link-${item.id}") {
                            Button(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    IntentLaunchers.openLink(
                                        context = context,
                                        appLabel = item.appLabel,
                                        url = directUrl,
                                        packageName = item.packageName,
                                    )
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = if (item.contentType == "page") "Open exact page" else "Open exact ${item.contentType}",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    if (canAutoFind && directUrl == null) {
                        item(key = "card-af-${item.id}") {
                            Button(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (autoFindRunning) {
                                        AutoFindController.cancel(context, "Auto-find stopped.")
                                    } else {
                                        AutoFindController.start(
                                            context = context,
                                            target = AutoFindTarget(
                                                packageName = item.packageName,
                                                appLabel = item.appLabel,
                                                contentType = item.contentType,
                                                accountOrChannel = item.accountOrChannel,
                                                title = item.title,
                                                caption = item.caption,
                                                targetEngagement = item.engagement,
                                                searchQuery = exactQueryText,
                                                profileUrl = openAccountUrl,
                                                directUrl = directUrl,
                                                capturedAtMs = item.startTimeMs,
                                                postedDateText = item.postedDateText,
                                            ),
                                        )
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = if (autoFindRunning) "Stop" else "Find exact ${item.contentType}",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    if (!item.accountOrChannel.isNullOrBlank()) {
                        item(key = "card-acc-${item.id}") {
                            OutlinedButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (!openAccountUrl.isNullOrBlank()) {
                                        IntentLaunchers.openLink(
                                            context = context,
                                            appLabel = item.appLabel,
                                            url = openAccountUrl,
                                            packageName = item.packageName,
                                        )
                                    } else {
                                        IntentLaunchers.searchInApp(
                                            context = context,
                                            appLabel = item.appLabel,
                                            query = item.accountOrChannel,
                                            fallbackUrl = BrowserAndLinkRules.buildSearchUrl(item.appLabel, item.accountOrChannel),
                                            packageName = item.packageName,
                                        )
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text("Exact account", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                        }
                    }
                    if (recordingMatch != null && onPlayRecording != null) {
                        item(key = "card-vid-${item.id}") {
                            OutlinedButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onPlayRecording(recordingMatch)
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    "Video ${ScreenRecordingRules.formatOffsetClock(recordingMatch.offsetMs)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun EncryptedSnapshotImage(
    store: AppSwitchStore,
    encryptedPath: String,
    modifier: Modifier = Modifier,
    maxDimPx: Int = 0,
) {
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = encryptedPath, key2 = maxDimPx) {
        value = withContext(Dispatchers.IO) {
            store.decodeSnapshot(encryptedPath, maxDimPx)
        }
    }

    val bmp = bitmap
    if (bmp != null && !bmp.isRecycled) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = "Captured screen snapshot",
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    } else {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Encrypted snapshot",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            )
        }
    }
}

@Composable
fun ScreenItemDetailDialog(
    store: AppSwitchStore,
    item: ScreenItemRecord,
    allItems: List<ScreenItemRecord> = emptyList(),
    switches: List<AppSwitchRecord> = emptyList(),
    recordings: List<ScreenRecordingRecord> = emptyList(),
    onPlayRecording: ((ScreenRecordingRecord, Long) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val recMatch = remember(item.startTimeMs, recordings) {
        ScreenRecordingRules.findRecordingForTimestamp(recordings, item.startTimeMs)
    }
    val autoFindRunning by AutoFindController.isRunning.collectAsState()
    val autoFindStatus by AutoFindController.statusMessage.collectAsState()
    val starredIds by store.starredItemIds.collectAsState()
    val itemNotes by store.itemNotes.collectAsState()
    val itemTags by store.itemTags.collectAsState()
    var localOverride by remember(item.id) { mutableStateOf<ScreenItemRecord?>(null) }
    val activeItem = localOverride ?: allItems.firstOrNull { it.id == item.id } ?: item
    val isStarred = activeItem.id in starredIds
    val activeTags = itemTags[activeItem.id].orEmpty()
    val savedNote = itemNotes[activeItem.id].orEmpty()
    var noteDraft by remember(activeItem.id, savedNote) { mutableStateOf(savedNote) }
    val dur = activeItem.durationMs()
    var showSeenBefore by remember(activeItem.id) { mutableStateOf(false) }
    var showContextTimeline by remember(activeItem.id) { mutableStateOf(false) }
    val seenBeforeMatches = remember(activeItem.id, allItems) {
        app.mnemora.domain.Phase6Insights.seenBefore(activeItem, allItems)
    }
    val completeness = remember(activeItem) { CaptureCompletenessRules.assess(activeItem) }
    val navTier = remember(activeItem) {
        BrowserAndLinkRules.navigationTier(
            url = activeItem.urlOrDeepLink,
            linkOrigin = activeItem.linkOrigin,
            hasSearchableContent = !activeItem.title.isNullOrBlank() ||
                !activeItem.accountOrChannel.isNullOrBlank() ||
                !activeItem.caption.isNullOrBlank() ||
                !activeItem.searchWords.isNullOrBlank(),
        )
    }
    val reconstructed = remember(activeItem.id, allItems, switches) {
        ContextReconstructor.reconstructAround(
            targetId = activeItem.id,
            targetAppLabel = activeItem.appLabel,
            targetContentType = activeItem.contentType,
            targetSummary = activeItem.title ?: activeItem.caption ?: activeItem.accountOrChannel ?: activeItem.contentType,
            targetStartMs = activeItem.startTimeMs,
            targetEndMs = activeItem.endTimeMs,
            targetTimezoneId = activeItem.timezoneId,
            switches = switches,
            items = allItems,
        )
    }

    val openAccountUrl = remember(activeItem.appLabel, activeItem.accountOrChannel, activeItem.contentType) {
        BrowserAndLinkRules.buildOpenAccountUrl(
            appLabel = activeItem.appLabel,
            accountOrChannel = activeItem.accountOrChannel,
            contentType = activeItem.contentType,
        )
    }
    val exactQueryText = remember(
        activeItem.appLabel,
        activeItem.contentType,
        activeItem.title,
        activeItem.accountOrChannel,
        activeItem.caption,
        activeItem.searchWords,
    ) {
        BrowserAndLinkRules.buildExactContentQuery(
            appLabel = activeItem.appLabel,
            contentType = activeItem.contentType,
            title = activeItem.title,
            accountOrChannel = activeItem.accountOrChannel,
            caption = activeItem.caption,
            searchWords = activeItem.searchWords,
        )
    }
    val searchUrl = remember(activeItem.appLabel, exactQueryText) {
        BrowserAndLinkRules.buildSearchUrl(activeItem.appLabel, exactQueryText)
    }
    val findLabel = remember(activeItem.appLabel, activeItem.contentType) {
        BrowserAndLinkRules.findActionLabel(activeItem.appLabel, activeItem.contentType)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            MnemoraSelectionContainer {
                Text("${activeItem.appLabel} · ${activeItem.contentType}")
            }
        },
        text = {
            MnemoraSelectionContainer {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val snapPath = activeItem.encryptedSnapshotPath
                    if (!snapPath.isNullOrBlank()) {
                        EncryptedSnapshotImage(
                            store = store,
                            encryptedPath = snapPath,
                            maxDimPx = 960,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(210.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { showSeenBefore = !showSeenBefore },
                        )
                        Text(
                            text = if (seenBeforeMatches.isEmpty()) {
                                "Tap picture · Seen before: no other sightings"
                            } else {
                                "Tap picture · Seen before in ${seenBeforeMatches.size} other spot(s)"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (seenBeforeMatches.isEmpty()) {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f)
                            } else {
                                Woad
                            },
                        )
                        if (showSeenBefore && seenBeforeMatches.isNotEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f), RoundedCornerShape(6.dp))
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "Seen before",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                seenBeforeMatches.take(15).forEach { prev ->
                                    Text(
                                        text = "${prev.appLabel} · ${AppSwitchFormatter.formatFullTimestamp(prev.startTimeMs, prev.timezoneId)}",
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                        }
                    }
                    ItemDetailField("Item title", activeItem.title.orEmpty())
                    ItemDetailField("Account / channel / chat", activeItem.accountOrChannel.orEmpty())
                    ItemDetailField("Caption / snippet", activeItem.caption.orEmpty())
                    ItemDetailField("Search words", activeItem.searchWords.orEmpty())
                    ItemDetailField("Views / likes / shares / comments / reposts", activeItem.engagement?.formatSummary().orEmpty())
                    ItemDetailField("Posted date", activeItem.postedDateText.orEmpty())
                    ItemDetailField("Capture status", completeness.shortNote())
                    ItemDetailField("Navigation tier", BrowserAndLinkRules.navigationTierLabel(navTier))
                    ItemDetailField("Folder", activeItem.folder.orEmpty())
                    ItemDetailField("File name", activeItem.fileName.orEmpty())
                    ItemDetailField("Link", activeItem.urlOrDeepLink.orEmpty())
                    ItemDetailField("How link obtained", formatLinkOriginLabel(activeItem.linkOrigin))
                    ItemDetailField(
                        "Video length",
                        activeItem.mediaDurationMs?.let { AppSwitchFormatter.formatDuration(it) }.orEmpty(),
                    )
                    ItemDetailField(
                        "Playback position",
                        activeItem.mediaPositionMs?.let { AppSwitchFormatter.formatDuration(it) }.orEmpty(),
                    )
                    ItemDetailField("Start time", AppSwitchFormatter.formatFullTimestamp(activeItem.startTimeMs, activeItem.timezoneId))
                    ItemDetailField(
                        "End time",
                        activeItem.endTimeMs?.let { AppSwitchFormatter.formatFullTimestamp(it, activeItem.timezoneId) }.orEmpty(),
                    )
                    ItemDetailField("Duration", dur?.let { AppSwitchFormatter.formatDuration(it) }.orEmpty())
                    ItemDetailField("View flag", if (activeItem.skimmed) "skimmed (< 3 s)" else "")
                    ItemDetailField("Time zone", activeItem.timezoneId)
                    ItemDetailField("Captured by", activeItem.sourceOrigin)

                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))

                    DisableSelection {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        store.toggleStarItem(activeItem.id)
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(if (isStarred) "★ Starred" else "☆ Star", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        val summary = BrowserAndLinkRules.formatCopyableSummary(
                                            appLabel = activeItem.appLabel,
                                            accountOrChannel = activeItem.accountOrChannel,
                                            title = activeItem.title,
                                            caption = activeItem.caption,
                                            url = activeItem.urlOrDeepLink,
                                        )
                                        val payload = if (savedNote.isNotBlank()) "$summary\nNote: $savedNote" else summary
                                        IntentLaunchers.shareText(
                                            context = context,
                                            subject = "${activeItem.appLabel} · ${activeItem.contentType}",
                                            text = payload,
                                        )
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("Share", maxLines = 1)
                                }
                            }

                            Text(
                                text = "Quick tags",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(QUICK_TAGS, key = { "dlg-tag-$it" }) { tag ->
                                    FilterChip(
                                        selected = tag in activeTags,
                                        onClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            store.toggleItemTag(activeItem.id, tag)
                                        },
                                        label = {
                                            Text(
                                                text = "#$tag",
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                            )
                                        },
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = noteDraft,
                                onValueChange = { noteDraft = it.take(500) },
                                label = { Text("Personal note (searchable)") },
                                placeholder = { Text("e.g. Recipe to try this weekend") },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 1,
                                maxLines = 3,
                            )
                            if (noteDraft.trim() != savedNote) {
                                OutlinedButton(
                                    onClick = {
                                        store.setItemNote(activeItem.id, noteDraft)
                                        Toast.makeText(
                                            context,
                                            if (noteDraft.isBlank()) "Note cleared." else "Note saved.",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(if (noteDraft.isBlank()) "Clear note" else "Save note")
                                }
                            }

                            if (recMatch != null && onPlayRecording != null) {
                                Button(
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onPlayRecording(recMatch.recording, recMatch.offsetMs)
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Watch screen recording (${ScreenRecordingRules.formatOffsetClock(recMatch.offsetMs)})")
                                }
                            }

                            if (!activeItem.accountOrChannel.isNullOrBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (!openAccountUrl.isNullOrBlank()) {
                                            IntentLaunchers.openLink(
                                                context = context,
                                                appLabel = activeItem.appLabel,
                                                url = openAccountUrl,
                                                packageName = activeItem.packageName,
                                            )
                                        } else {
                                            IntentLaunchers.searchInApp(
                                                context = context,
                                                appLabel = activeItem.appLabel,
                                                query = activeItem.accountOrChannel,
                                                fallbackUrl = BrowserAndLinkRules.buildSearchUrl(activeItem.appLabel, activeItem.accountOrChannel),
                                                packageName = activeItem.packageName,
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Open exact account (${activeItem.accountOrChannel})")
                                }
                            }

                            if (!activeItem.urlOrDeepLink.isNullOrBlank() &&
                                activeItem.linkOrigin != "profile_handle" &&
                                BrowserAndLinkRules.isSafeWebUrl(activeItem.urlOrDeepLink)
                            ) {
                                Button(
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        IntentLaunchers.openLink(
                                            context = context,
                                            appLabel = activeItem.appLabel,
                                            url = activeItem.urlOrDeepLink,
                                            packageName = activeItem.packageName,
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        when (activeItem.linkOrigin) {
                                            "youtube_search" -> "Open matched video in ${activeItem.appLabel}"
                                            else -> "Open exact link in ${activeItem.appLabel}"
                                        },
                                    )
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    val clip = IntentLaunchers.readClipboardText(context)
                                    val pastedUrl = BrowserAndLinkRules.extractExactAttachableUrl(clip)
                                    if (pastedUrl != null) {
                                        store.updateItemLink(activeItem.id, pastedUrl, "exact_share", "exact link attached")
                                        localOverride = activeItem.copy(
                                            urlOrDeepLink = pastedUrl,
                                            linkOrigin = "exact_share",
                                        )
                                        Toast.makeText(context, "Exact link attached!", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(
                                            context,
                                            "Copy any web, post, reel, or video link first.",
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Paste exact link from clipboard")
                            }

                            if (!exactQueryText.isNullOrBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        val isWaChat = activeItem.appLabel.equals("WhatsApp", ignoreCase = true) ||
                                            activeItem.packageName in setOf("com.whatsapp", "com.whatsapp.w4b")
                                        val waContact = activeItem.accountOrChannel?.takeIf { it.isNotBlank() }
                                            ?: activeItem.title?.takeIf { it.isNotBlank() }
                                        if (isWaChat && waContact != null) {
                                            AutoFindController.startWhatsAppChat(
                                                context = context,
                                                contactName = waContact,
                                                messageSnippet = activeItem.caption,
                                                packageName = activeItem.packageName,
                                                contentType = activeItem.contentType,
                                            )
                                        } else {
                                            IntentLaunchers.searchInApp(
                                                context = context,
                                                appLabel = activeItem.appLabel,
                                                query = exactQueryText,
                                                fallbackUrl = searchUrl,
                                                packageName = activeItem.packageName,
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(findLabel)
                                }
                                Text(
                                    text = "Exact match: $exactQueryText",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                                )
                            }

                            if (!activeItem.accountOrChannel.isNullOrBlank() ||
                                !activeItem.title.isNullOrBlank() ||
                                !activeItem.caption.isNullOrBlank() ||
                                !activeItem.searchWords.isNullOrBlank()
                            ) {
                                val exactAdapter = ExactFindAdapterRegistry.forAppOrDefault(activeItem.packageName, activeItem.appLabel)
                                val strictSection = exactAdapter.strictSectionFor(activeItem.contentType)
                                val strictHint = if (strictSection != null) {
                                    "Strict path: Account header -> $strictSection only -> Views/Likes/Shares/Comments/Reposts"
                                } else {
                                    "No dedicated section for ${activeItem.appLabel} ${activeItem.contentType}"
                                }
                                Text(
                                    text = strictHint,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Woad,
                                )
                                Text(
                                    text = "Will compare: ${app.mnemora.domain.EngagementMetricsRules.formatTargetChecklist(activeItem.engagement)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                                )
                                Button(
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (autoFindRunning) {
                                            AutoFindController.cancel(context, "Auto-find stopped.")
                                        } else {
                                            AutoFindController.start(
                                                context = context,
                                                target = AutoFindTarget(
                                                    packageName = activeItem.packageName,
                                                    appLabel = activeItem.appLabel,
                                                    contentType = activeItem.contentType,
                                                    accountOrChannel = activeItem.accountOrChannel,
                                                    title = activeItem.title,
                                                    caption = activeItem.caption,
                                                    targetEngagement = activeItem.engagement,
                                                    searchQuery = exactQueryText,
                                                    profileUrl = openAccountUrl,
                                                    directUrl = activeItem.urlOrDeepLink?.takeIf {
                                                        activeItem.linkOrigin != "profile_handle" &&
                                                            BrowserAndLinkRules.isDirectContentUrl(it)
                                                    },
                                                    capturedAtMs = activeItem.startTimeMs,
                                                    postedDateText = activeItem.postedDateText,
                                                ),
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        if (autoFindRunning) "Stop auto-find"
                                        else "Auto-find exact ${activeItem.contentType}",
                                    )
                                }
                                if (autoFindRunning && !autoFindStatus.isNullOrBlank()) {
                                    Text(
                                        text = autoFindStatus.orEmpty(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Woad,
                                    )
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    val summary = BrowserAndLinkRules.formatCopyableSummary(
                                        appLabel = activeItem.appLabel,
                                        accountOrChannel = activeItem.accountOrChannel,
                                        title = activeItem.title,
                                        caption = activeItem.caption,
                                        url = activeItem.urlOrDeepLink,
                                    )
                                    IntentLaunchers.copyToClipboard(
                                        context = context,
                                        label = "Mnemora exact item",
                                        text = summary,
                                        toastMessage = "Copied exact details!",
                                    )
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Copy exact info")
                            }

                            OutlinedButton(
                                onClick = {
                                    IntentLaunchers.openApp(
                                        context = context,
                                        packageName = activeItem.packageName,
                                        appLabel = activeItem.appLabel,
                                    )
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Open ${activeItem.appLabel}")
                            }
                            if (!reconstructed.isEmpty()) {
                                OutlinedButton(
                                    onClick = { showContextTimeline = !showContextTimeline },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(if (showContextTimeline) "Hide before & after context" else "Show before & after context")
                                }
                                if (showContextTimeline) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f), RoundedCornerShape(6.dp))
                                            .padding(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        (reconstructed.before + reconstructed.target + reconstructed.after).forEach { step ->
                                            val prefix = when (step.relation) {
                                                "before" -> "Before"
                                                "target" -> "This item"
                                                else -> "After"
                                            }
                                            val t = AppSwitchFormatter.formatClockTime(step.timestampMs, step.timezoneId)
                                            Text(
                                                text = "$prefix · $t · ${step.appLabel}: ${step.summary}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = if (step.relation == "target") FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (step.relation == "target") Woad else MaterialTheme.colorScheme.onSurface,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Text(
                        text = "Tip: Share a video/post to Mnemora or tap \"Paste exact link from clipboard\" to save its exact URL. When no ID is shared, Mnemora searches using exact captured details instead of guessing a link.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    )
                }
            }
        },
        confirmButton = {
            DisableSelection {
                OutlinedButton(onClick = onDismiss) {
                    Text("Close")
                }
            }
        },
    )
}

@Composable
private fun ItemDetailField(label: String, value: String) {
    if (value.isBlank()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f))
            Text("—", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f))
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f))
            Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
        }
    }
}

private fun formatLinkStatus(item: ScreenItemRecord): String {
    val url = item.urlOrDeepLink
    val badge = BrowserAndLinkRules.linkBadgeLabel(url, item.linkOrigin)
    return if (url.isNullOrBlank() || badge == "not available") {
        if (!item.title.isNullOrBlank() || !item.accountOrChannel.isNullOrBlank()) {
            "exact link: not shared · tap to find"
        } else {
            "link: not available"
        }
    } else {
        "$badge: $url"
    }
}

private fun formatLinkOriginLabel(origin: String?): String = when (origin) {
    "chrome_bar" -> "exact (Chrome address bar)"
    "chrome_bar_partial" -> "partial (Chrome address bar)"
    "browser" -> "exact (built-in browser)"
    "default_browser" -> "exact (default browser link capture)"
    "exact_share" -> "exact (attached via Share)"
    "youtube_search" -> "matched (saved previously)"
    "profile_handle" -> "profile link (exact post URL not shared by app)"
    "mediastore" -> "exact (MediaStore URI)"
    "not_captured" -> "not available (app did not share post ID)"
    null, "" -> "unverified"
    else -> "unverified ($origin)"
}

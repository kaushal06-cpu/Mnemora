package app.mnemora.ui

import android.Manifest
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import app.mnemora.capture.AppUpdateManager
import app.mnemora.capture.CaptureKeepAliveService
import app.mnemora.capture.InstallLaunchResult
import app.mnemora.capture.IntentLaunchers
import app.mnemora.capture.IntruderCameraCapture
import app.mnemora.capture.PermissionHelpers
import app.mnemora.capture.PermissionSnapshot
import app.mnemora.capture.UpdateStatus
import app.mnemora.capture.UsageAndMediaImporter
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.AppSwitchFormatter
import app.mnemora.domain.AppSwitchRecord
import app.mnemora.domain.AppUpdateRules
import app.mnemora.domain.CaptureGapRecord
import app.mnemora.domain.CaptureHealthState
import app.mnemora.domain.CapturedNotificationRecord
import app.mnemora.domain.DayBookBuilder
import app.mnemora.domain.DayBookPage
import app.mnemora.domain.IntruderAlertRecord
import app.mnemora.domain.IntruderAlertRules
import app.mnemora.domain.NotificationCaptureRules
import app.mnemora.domain.Phase5Insights
import app.mnemora.domain.ScreenItemRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

enum class LoomTab(val label: String) {
    TODAY("Today"),
    FLOW("Flow"),
    SEEN("Seen"),
    ASK("Ask"),
    LOOSE_ENDS("Recap"),
    SETTINGS("Settings"),
}

class MnemoraViewModel(private val savedState: SavedStateHandle) : ViewModel() {
    val activeTab: StateFlow<String> = savedState.getStateFlow("active_tab", LoomTab.TODAY.name)
    val selectedDateIso: StateFlow<String> = savedState.getStateFlow(
        "selected_date_iso",
        LocalDate.now().toString(),
    )
    val askDraft: StateFlow<String> = savedState.getStateFlow("ask_draft", "")
    val seenSection: StateFlow<String> = savedState.getStateFlow("seen_section", "ITEMS")

    fun selectTab(tab: LoomTab) {
        savedState["active_tab"] = tab.name
    }

    fun selectSeenSection(section: String) {
        savedState["seen_section"] = section
    }

    fun openSeenSection(section: String) {
        savedState["seen_section"] = section
        savedState["active_tab"] = LoomTab.SEEN.name
    }

    fun selectDate(date: LocalDate) {
        savedState["selected_date_iso"] = date.toString()
    }

    fun updateAskDraft(text: String) {
        savedState["ask_draft"] = text
    }
}

@Composable
fun MnemoraApp(vm: MnemoraViewModel = viewModel()) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val store = remember(context) { AppSwitchStore.get(context) }

    val tabName by vm.activeTab.collectAsState()
    val selectedDateIso by vm.selectedDateIso.collectAsState()
    val askDraft by vm.askDraft.collectAsState()
    val seenSection by vm.seenSection.collectAsState()
    val currentTab = runCatching { LoomTab.valueOf(tabName) }.getOrDefault(LoomTab.TODAY)
    val selectedDate = runCatching { LocalDate.parse(selectedDateIso) }.getOrDefault(LocalDate.now())

    val switches by store.switches.collectAsState()
    val screenItems by store.screenItems.collectAsState()
    val notifications by store.notifications.collectAsState()
    val gaps by store.gaps.collectAsState()
    val askHistory by store.askHistory.collectAsState()
    val imageAnalyses by store.imageAnalyses.collectAsState()
    val health by store.health.collectAsState()
    val vaultReady by store.vaultReady.collectAsState()
    val onboardingSeen by store.onboardingSeen.collectAsState()
    val firstRunExclusionsDone by store.firstRunExclusionsDone.collectAsState()

    if (!vaultReady) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                FingerKnotLogo(size = 48.dp)
            }
        }
        return
    }

    if (!onboardingSeen) {
        OnboardingScreen(onDone = { store.setOnboardingSeen() })
        return
    }

    if (!firstRunExclusionsDone) {
        FirstRunExclusionsScreen(
            store = store,
            onDone = {
                val appCtx = context.applicationContext
                Thread {
                    val importer = UsageAndMediaImporter(appCtx)
                    importer.syncRecentUsageSwitches(store, hoursBack = 24)
                    importer.syncRecentCreatedMediaFiles(store, lookbackHours = 24)
                }.apply { isDaemon = true; name = "mnemora-initial-sync" }.start()
                CaptureKeepAliveService.ensureRunning(context)
            },
        )
        return
    }

    val dayPage = remember(selectedDate, switches, gaps) {
        DayBookBuilder.build(
            date = selectedDate,
            allRecords = switches,
            allGaps = gaps,
            zoneId = ZoneId.systemDefault(),
        )
    }
    val weeklyTotals = remember(selectedDate, switches) {
        DayBookBuilder.weeklyAppTotals(
            endDate = selectedDate,
            allRecords = switches,
            zoneId = ZoneId.systemDefault(),
        )
    }

    var permissions by remember { mutableStateOf(PermissionHelpers.checkAll(context)) }
    var selectedSession by remember { mutableStateOf<AppSwitchRecord?>(null) }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { _ ->
        permissions = PermissionHelpers.checkAll(context)
        CaptureKeepAliveService.ensureRunning(context)
    }

    val mediaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        permissions = PermissionHelpers.checkAll(context)
        val appCtx = context.applicationContext
        Thread {
            runCatching { UsageAndMediaImporter(appCtx).syncRecentCreatedMediaFiles(store, lookbackHours = 24) }
        }.apply { isDaemon = true; name = "mnemora-media-sync" }.start()
    }

    var lastResumeSyncMs by remember { mutableStateOf(0L) }

    fun refreshState(forceSync: Boolean = true) {
        permissions = PermissionHelpers.checkAll(context)
        val now = System.currentTimeMillis()
        if (!forceSync && (now - lastResumeSyncMs) < 20_000L) return
        lastResumeSyncMs = now
        val appCtx = context.applicationContext
        Thread {
            val importer = UsageAndMediaImporter(appCtx)
            runCatching { importer.syncRecentUsageSwitches(store, hoursBack = 24) }
            runCatching { importer.syncRecentCreatedMediaFiles(store, lookbackHours = 24) }
        }.apply { isDaemon = true; name = "mnemora-resume-sync" }.start()
        CaptureKeepAliveService.ensureRunning(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshState(forceSync = false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    selectedSession?.let { record ->
        val matchedItems = remember(record.id, record.packageName, record.startTimeMs, record.endTimeMs, screenItems) {
            val endBound = record.endTimeMs ?: Long.MAX_VALUE
            screenItems
                .filter { it.packageName == record.packageName && it.startTimeMs in record.startTimeMs..endBound }
                .sortedBy { it.startTimeMs }
        }
        val ledHere = remember(record.id, record.startTimeMs, switches) {
            Phase5Insights.whatLedMeHere(record.startTimeMs, switches)
        }
        SessionDetailDialog(
            record = record,
            sessionItems = matchedItems,
            ledHereChain = ledHere,
            store = store,
            onDismiss = { selectedSession = null },
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            DisableSelection {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    LoomTab.entries.forEach { tab ->
                        val selected = currentTab == tab
                        val tint = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                        }
                        NavigationBarItem(
                            selected = selected,
                            onClick = { vm.selectTab(tab) },
                            icon = { LoomTabIcon(tab = tab, tint = tint) },
                            label = {
                                Text(
                                    text = tab.label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding),
            color = MaterialTheme.colorScheme.background,
        ) {
            MnemoraSelectionContainer {
                AnimatedContent(
                    targetState = currentTab,
                    transitionSpec = {
                        val forward = targetState.ordinal >= initialState.ordinal
                        val offset = if (forward) 28 else -28
                        (fadeIn(tween(180)) + slideInHorizontally(tween(200)) { offset })
                            .togetherWith(fadeOut(tween(120)) + slideOutHorizontally(tween(160)) { -offset / 2 })
                    },
                    label = "tab_smooth_transition",
                ) { tab ->
                    when (tab) {
                        LoomTab.TODAY -> Phase1DayBookScreen(
                            context = context,
                            store = store,
                            selectedDate = selectedDate,
                            dayPage = dayPage,
                            weeklyTotals = weeklyTotals,
                            allSwitches = switches,
                            allScreenItems = screenItems,
                            notifications = notifications,
                            health = health,
                            permissions = permissions,
                            onSelectDate = vm::selectDate,
                            onOpenSession = { selectedSession = it },
                            onRefresh = { refreshState(forceSync = true) },
                            onTogglePause = {
                                CaptureKeepAliveService.setPaused(context, !health.isPaused)
                            },
                            onRequestNotifications = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    PermissionHelpers.openNotificationSettings(context)
                                }
                            },
                            onRequestMedia = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    mediaLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.READ_MEDIA_IMAGES,
                                            Manifest.permission.READ_MEDIA_VIDEO,
                                        )
                                    )
                                } else {
                                    mediaLauncher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE))
                                }
                            },
                            onOpenFlow = { vm.selectTab(LoomTab.FLOW) },
                            onOpenSeenItems = { vm.openSeenSection("ITEMS") },
                            onOpenSeenAlerts = { vm.openSeenSection("NOTIFICATIONS") },
                            onOpenRecordings = { vm.openSeenSection("RECORDINGS") },
                        )

                        LoomTab.FLOW -> FlowGraphScreen(
                            selectedDate = selectedDate,
                            dayPage = dayPage,
                            onSelectDate = vm::selectDate,
                            onOpenSession = { selectedSession = it },
                        )

                        LoomTab.SETTINGS -> Phase1SettingsScreen(
                            context = context,
                            store = store,
                            health = health,
                            permissions = permissions,
                            switches = switches,
                            items = screenItems,
                            notifications = notifications,
                            gaps = gaps,
                            onRefresh = { refreshState(forceSync = true) },
                            onTogglePause = {
                                CaptureKeepAliveService.setPaused(context, !health.isPaused)
                            },
                            onRequestNotifications = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    PermissionHelpers.openNotificationSettings(context)
                                }
                            },
                            onRequestMedia = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    mediaLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.READ_MEDIA_IMAGES,
                                            Manifest.permission.READ_MEDIA_VIDEO,
                                        )
                                    )
                                } else {
                                    mediaLauncher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE))
                                }
                            },
                        )

                        LoomTab.ASK -> AskScreen(
                            store = store,
                            draft = askDraft,
                            onDraftChange = vm::updateAskDraft,
                            switches = switches,
                            items = screenItems,
                            gaps = gaps,
                            analyses = imageAnalyses,
                            history = askHistory,
                            notifications = notifications,
                        )

                        LoomTab.SEEN -> SeenScreen(
                            store = store,
                            items = screenItems,
                            notifications = notifications,
                            notificationListenerEnabled = permissions.notificationListenerEnabled,
                            switches = switches,
                            initialSection = seenSection,
                            onSectionChanged = vm::selectSeenSection,
                        )

                        LoomTab.LOOSE_ENDS -> LooseEndsAndInsightsScreen(
                            store = store,
                            selectedDate = selectedDate,
                            switches = switches,
                            items = screenItems,
                            askHistory = askHistory,
                            analyses = imageAnalyses,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Phase1DayBookScreen(
    context: Context,
    store: AppSwitchStore,
    selectedDate: LocalDate,
    dayPage: DayBookPage,
    weeklyTotals: List<app.mnemora.domain.AppUsageTotal>,
    allSwitches: List<AppSwitchRecord>,
    allScreenItems: List<ScreenItemRecord>,
    notifications: List<CapturedNotificationRecord>,
    health: CaptureHealthState,
    permissions: PermissionSnapshot,
    onSelectDate: (LocalDate) -> Unit,
    onOpenSession: (AppSwitchRecord) -> Unit,
    onRefresh: () -> Unit,
    onTogglePause: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestMedia: () -> Unit,
    onOpenFlow: () -> Unit = {},
    onOpenSeenItems: () -> Unit = {},
    onOpenSeenAlerts: () -> Unit = {},
    onOpenRecordings: () -> Unit = {},
) {
    var newestFirst by remember { mutableStateOf(true) }
    var hideNoise by remember { mutableStateOf(true) }
    var activityQuery by remember(selectedDate) { mutableStateOf("") }
    var sessionLimit by remember(selectedDate) { mutableStateOf(25) }
    val themeMode by store.themeMode.collectAsState()
    val starredIds by store.starredItemIds.collectAsState()
    val itemTags by store.itemTags.collectAsState()
    val haptics = LocalHapticFeedback.current

    val dayItems = remember(selectedDate, allScreenItems) {
        val zoneId = ZoneId.systemDefault()
        val startMs = selectedDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val endMs = selectedDate.atTime(LocalTime.MAX).atZone(zoneId).toInstant().toEpochMilli()
        allScreenItems.filter { it.startTimeMs in startMs..endMs }
    }
    val itemsByPackage = remember(dayItems) {
        dayItems.groupBy { it.packageName }.mapValues { (_, list) -> list.sortedBy { it.startTimeMs } }
    }

    val filteredSessions = remember(dayPage.sessions, hideNoise, activityQuery, itemsByPackage) {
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
        val q = activityQuery.trim().lowercase()
        val matched = if (q.isEmpty()) {
            base
        } else {
            base.filter { rec ->
                val endBound = rec.endTimeMs ?: Long.MAX_VALUE
                val itemHit = itemsByPackage[rec.packageName]?.any { item ->
                    item.startTimeMs in rec.startTimeMs..endBound && (
                        item.title.orEmpty().lowercase().contains(q) ||
                            item.accountOrChannel.orEmpty().lowercase().contains(q) ||
                            item.caption.orEmpty().lowercase().contains(q)
                        )
                } == true
                rec.appLabel.lowercase().contains(q) ||
                    rec.packageName.lowercase().contains(q) ||
                    rec.screenTitle.orEmpty().lowercase().contains(q) ||
                    itemHit
            }
        }
        // Renumber strictly 1, 2, 3, ... so Today step numbers never skip.
        if (hideNoise || q.isNotEmpty()) DayBookBuilder.renumberSequentially(matched) else matched
    }
    val orderedSessions = remember(filteredSessions, newestFirst) {
        if (newestFirst) filteredSessions.asReversed() else filteredSessions
    }
    val displayedSessions = remember(orderedSessions, sessionLimit) {
        orderedSessions.take(sessionLimit)
    }

    val openSwitch = remember(allSwitches) { allSwitches.lastOrNull { it.endTimeMs == null } }
    val openItem = remember(allScreenItems, openSwitch?.packageName) {
        if (openSwitch == null) null
        else allScreenItems.firstOrNull { it.endTimeMs == null && it.packageName == openSwitch.packageName }
    }
    val dayNotificationsCount = remember(selectedDate, notifications) {
        NotificationCaptureRules.countForDate(notifications, selectedDate, ZoneId.systemDefault())
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FingerKnotLogo(size = 34.dp)
                        Text(
                            text = "Mnemora",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    DisableSelection {
                        OutlinedButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                val next = if (themeMode == "light") "dark" else "light"
                                store.setThemeMode(next)
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = if (themeMode == "light") "Dark mode" else "Light mode",
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                            )
                        }
                    }
                }
                DayDateSelectorBar(
                    selectedDate = selectedDate,
                    onSelectDate = onSelectDate,
                )
            }
        }

        val trackingStopped = !health.isPaused && (
            !permissions.accessibilityEnabled ||
                !health.accessibilityConnected ||
                !permissions.usageAccessGranted
            )
        if (trackingStopped) {
            item {
                TrackingStoppedWarningCard(
                    context = context,
                    permissions = permissions,
                    accessibilityConnected = health.accessibilityConnected,
                )
            }
        }

        item(key = "today-rec-banner") {
            ScreenRecordingLiveBanner(onOpenRecordings = onOpenRecordings)
        }

        item(key = "today-clipboard-link") {
            val todayLifecycle = LocalLifecycleOwner.current
            val latestItems by rememberUpdatedState(allScreenItems)
            var clipUrl by remember { mutableStateOf<Pair<String, String?>?>(null) }
            var dismissedUrl by remember { mutableStateOf<String?>(null) }
            DisposableEffect(todayLifecycle) {
                fun checkClipboard() {
                    val raw = IntentLaunchers.readClipboardText(context)
                    val parsed = app.mnemora.domain.BrowserAndLinkRules.extractShareableAnyUrl(raw)
                    val alreadySaved = parsed != null && latestItems.take(25).any { it.urlOrDeepLink == parsed.first }
                    clipUrl = if (parsed != null && !alreadySaved && parsed.first != dismissedUrl) parsed else null
                }
                checkClipboard()
                val obs = LifecycleEventObserver { _, ev ->
                    if (ev == Lifecycle.Event.ON_RESUME) checkClipboard()
                }
                todayLifecycle.lifecycle.addObserver(obs)
                onDispose { todayLifecycle.lifecycle.removeObserver(obs) }
            }
            val pendingClip = clipUrl
            if (pendingClip != null) {
                val (url, appHint) = pendingClip
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Woad.copy(alpha = 0.1f), RoundedCornerShape(8.dp))
                        .border(1.dp, Woad.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Copied exact link detected${if (appHint != null) " ($appHint)" else ""}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Woad,
                    )
                    Text(
                        text = url,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    DisableSelection {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    val attached = if (appHint != null) {
                                        store.attachExactLinkToRecentItem(url, appHint, windowMs = 24 * 60 * 60_000L) ||
                                            store.attachExactLinkToRecentAnyPage(url, windowMs = 24 * 60 * 60_000L)
                                    } else {
                                        store.attachExactLinkToRecentAnyPage(url, windowMs = 24 * 60 * 60_000L)
                                    }
                                    Toast.makeText(
                                        context,
                                        if (attached) "Exact link attached to your recent item!" else "No recent item found to attach this link to.",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                    dismissedUrl = url
                                    clipUrl = null
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text("Attach to recent item", style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(
                                onClick = {
                                    dismissedUrl = url
                                    clipUrl = null
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text("Dismiss", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }

        val starredQuickLaunch = allScreenItems.filter { it.id in starredIds }.take(8)
        if (starredQuickLaunch.isNotEmpty()) {
            item(key = "today-starred-quick-launch") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Starred quick-launch (${starredQuickLaunch.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(starredQuickLaunch, key = { "star-ql-${it.id}" }) { sItem ->
                            val sDirect = sItem.urlOrDeepLink?.takeIf {
                                sItem.linkOrigin != "profile_handle" &&
                                    app.mnemora.domain.BrowserAndLinkRules.isDirectContentUrl(it)
                            }
                            Column(
                                modifier = Modifier
                                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                    .clickable {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (sDirect != null) {
                                            IntentLaunchers.openLink(context, sItem.appLabel, sDirect, sItem.packageName)
                                        } else {
                                            val acctUrl = app.mnemora.domain.BrowserAndLinkRules.buildOpenAccountUrl(
                                                sItem.appLabel,
                                                sItem.accountOrChannel,
                                                sItem.contentType,
                                            )
                                            app.mnemora.capture.AutoFindController.start(
                                                context,
                                                app.mnemora.domain.AutoFindTarget(
                                                    packageName = sItem.packageName,
                                                    appLabel = sItem.appLabel,
                                                    contentType = sItem.contentType,
                                                    accountOrChannel = sItem.accountOrChannel,
                                                    title = sItem.title,
                                                    caption = sItem.caption,
                                                    targetEngagement = sItem.engagement,
                                                    searchQuery = app.mnemora.domain.BrowserAndLinkRules.buildExactContentQuery(
                                                        sItem.appLabel,
                                                        sItem.contentType,
                                                        sItem.title,
                                                        sItem.accountOrChannel,
                                                        sItem.caption,
                                                        sItem.searchWords,
                                                    ),
                                                    profileUrl = acctUrl,
                                                    directUrl = sDirect,
                                                    capturedAtMs = sItem.startTimeMs,
                                                    postedDateText = sItem.postedDateText,
                                                ),
                                            )
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = "${sItem.appLabel} · ${sItem.contentType}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Woad,
                                    maxLines = 1,
                                )
                                Text(
                                    text = (sItem.title ?: sItem.accountOrChannel ?: sItem.caption ?: "Saved item").take(26),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            AppUpdateBanner(context = context)
        }

        item {
            NowLiveCard(
                openSwitch = openSwitch,
                openItem = openItem,
                isPaused = health.isPaused,
            )
        }

        item {
            TodayStatsStrip(
                visitCount = orderedSessions.size,
                itemCount = dayItems.size,
                notificationCount = dayNotificationsCount,
                onTapVisits = onOpenFlow,
                onTapItems = onOpenSeenItems,
                onTapAlerts = onOpenSeenAlerts,
            )
        }

        item {
            DailyInsightsSummaryCard(
                dayItems = dayItems,
                daySessions = orderedSessions,
                starredIds = starredIds,
                itemTags = itemTags,
            )
        }

        item {
            HealthCard(
                health = health,
                permissions = permissions,
                onRefresh = onRefresh,
                onTogglePause = onTogglePause,
            )
        }

        if (!permissions.usageAccessGranted ||
            !permissions.accessibilityEnabled ||
            !permissions.notificationsGranted ||
            !permissions.batteryOptimizationExempt ||
            !permissions.notificationListenerEnabled ||
            !permissions.mediaReadGranted
        ) {
            item {
                PermissionGuideCard(
                    context = context,
                    permissions = permissions,
                    onRequestNotifications = onRequestNotifications,
                    onRequestMedia = onRequestMedia,
                )
            }
        }

        if (dayItems.size >= 2 || dayPage.sessions.size >= 2) {
            item {
                RewindSliderCard(
                    dayItems = dayItems,
                    daySessions = dayPage.sessions,
                    store = store,
                )
            }
        }

        if (dayPage.appTotals.isNotEmpty() || weeklyTotals.isNotEmpty()) {
            item {
                AppTotalsCard(
                    appTotals = dayPage.appTotals,
                    weeklyTotals = weeklyTotals,
                )
            }
        }

        if (dayPage.gaps.isNotEmpty()) {
            item {
                Text(
                    text = "Recorded gaps (${dayPage.gaps.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
            items(dayPage.gaps.take(8), key = { it.id }) { gap ->
                GapRow(gap)
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Activity (${orderedSessions.size})",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = "Tap for details",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                    )
                }
                if (dayPage.sessions.isNotEmpty()) {
                    OutlinedTextField(
                        value = activityQuery,
                        onValueChange = { activityQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Search today's activity (app, title, account)") },
                        trailingIcon = if (activityQuery.isNotEmpty()) {
                            {
                                DisableSelection {
                                    TextButton(onClick = { activityQuery = "" }) {
                                        Text("Clear", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        } else null,
                    )
                    DisableSelection {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    newestFirst = !newestFirst
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(if (newestFirst) "Newest first" else "Oldest first", style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    hideNoise = !hideNoise
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    if (hideNoise) "Quick glances hidden" else "Showing all (${dayPage.sessions.size})",
                                    style = MaterialTheme.typography.labelSmall,
                                )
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
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.25f),
                            shape = RoundedCornerShape(8.dp),
                        )
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (hideNoise && dayPage.sessions.isNotEmpty()) "Only quick glances today" else "No app sessions recorded on this day",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = if (hideNoise && dayPage.sessions.isNotEmpty()) {
                            "Tap \"Quick glances hidden\" above to view Home Screen and under-2-second visits."
                        } else {
                            "Switch through other apps after granting permissions, or pick another date above."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.8f),
                    )
                }
            }
        } else {
            items(displayedSessions.indices.toList(), key = { idx -> "${displayedSessions[idx].id}-${displayedSessions[idx].stepNumber}" }) { idx ->
                val record = displayedSessions[idx]
                val endBound = record.endTimeMs ?: Long.MAX_VALUE
                val sessionItems = remember(record.id, record.packageName, record.startTimeMs, endBound, itemsByPackage) {
                    itemsByPackage[record.packageName]
                        ?.filter { it.startTimeMs in record.startTimeMs..endBound }
                        .orEmpty()
                }
                Column(modifier = Modifier.fillMaxWidth()) {
                    AppSwitchRow(
                        record = record,
                        sessionItems = sessionItems,
                        store = store,
                        onClick = { onOpenSession(record) },
                    )
                    val next = displayedSessions.getOrNull(idx + 1)
                    if (next != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = if (newestFirst) "↑" else "↓",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = if (newestFirst) {
                                    "Opened from ${next.appLabel} at ${AppSwitchFormatter.formatClockTime(record.startTimeMs, record.timezoneId)}"
                                } else {
                                    "Switched to ${next.appLabel} at ${AppSwitchFormatter.formatClockTime(next.startTimeMs, next.timezoneId)}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f),
                            )
                        }
                    }
                }
            }
            if (orderedSessions.size > displayedSessions.size) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { sessionLimit += 25 },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Show 25 more")
                        }
                        OutlinedButton(
                            onClick = { sessionLimit = orderedSessions.size },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Show all (${orderedSessions.size})")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackingStoppedWarningCard(
    context: Context,
    permissions: PermissionSnapshot,
    accessibilityConnected: Boolean,
) {
    val message = when {
        !permissions.usageAccessGranted -> "Usage access is off — app order and durations cannot be recorded."
        !permissions.accessibilityEnabled -> "Accessibility service is off — screen items and screenshots are not being recorded."
        !accessibilityConnected -> "Tracking has stopped — Android disconnected the capture service."
        else -> "Tracking is not active."
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Madder.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
            .border(1.5.dp, Madder, RoundedCornerShape(8.dp))
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "Tracking stopped",
                style = MaterialTheme.typography.titleSmall,
                color = Madder,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        Button(
            onClick = {
                when {
                    !permissions.usageAccessGranted -> PermissionHelpers.openUsageAccessSettings(context)
                    else -> PermissionHelpers.openAccessibilitySettings(context)
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = Madder),
        ) {
            Text("Fix")
        }
    }
}

/**
 * Theme mode picker. The light theme already existed in LoomTheme but, with no in-app override,
 * was unreachable on a phone that stays in system dark mode - this card is that override.
 */
@Composable
private fun AppearanceCard(store: AppSwitchStore) {
    val mode by store.themeMode.collectAsState()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Appearance",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "Light is the default theme. Choose System to follow your phone's light/dark setting, or Dark to always use night mode.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("light" to "Light", "system" to "System", "dark" to "Dark").forEach { (value, label) ->
                val selected = mode == value
                OutlinedButton(
                    onClick = { store.setThemeMode(value) },
                    modifier = Modifier.weight(1f),
                    colors = if (selected) {
                        ButtonDefaults.outlinedButtonColors(
                            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                        )
                    } else {
                        ButtonDefaults.outlinedButtonColors()
                    },
                ) {
                    Text(label, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun HealthCard(
    health: CaptureHealthState,
    permissions: PermissionSnapshot,
    onRefresh: () -> Unit,
    onTogglePause: () -> Unit,
) {
    val statusColor = when {
        health.lastError != null -> Madder
        health.isPaused -> Weld
        permissions.accessibilityEnabled || permissions.usageAccessGranted -> Verdigris
        else -> Madder
    }
    val statusLabel = when {
        health.isPaused -> "Recording is paused"
        health.accessibilityConnected -> "Recording on"
        permissions.usageAccessGranted -> "App times only (turn on Accessibility for screens)"
        else -> "Setup needed to start recording"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, statusColor.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = statusLabel,
            style = MaterialTheme.typography.titleMedium,
            color = statusColor,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "Saved privately on this phone (${health.totalSwitches} visits). A visible status notification stays on while recording.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
        )
        if (health.lastAppLabel != null && health.lastSwitchMs != null) {
            Text(
                text = "Last seen: ${health.lastAppLabel} · ${AppSwitchFormatter.formatClockTime(health.lastSwitchMs)}",
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            Text(
                text = "Last seen: waiting for your first app switch",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
            )
        }
        health.lastError?.let { err ->
            Text(
                text = err,
                style = MaterialTheme.typography.bodySmall,
                color = Madder,
            )
        }
        val haptics = LocalHapticFeedback.current
        Spacer(modifier = Modifier.height(2.dp))
        DisableSelection {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onTogglePause()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (health.isPaused) Verdigris else MaterialTheme.colorScheme.primary,
                    ),
                ) {
                    Text(if (health.isPaused) "Turn recording on" else "Pause recording")
                }
                OutlinedButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onRefresh()
                    },
                ) {
                    Text("Refresh")
                }
            }
        }
    }
}

@Composable
private fun PermissionGuideCard(
    context: Context,
    permissions: PermissionSnapshot,
    onRequestNotifications: () -> Unit,
    onRequestMedia: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Permissions setup",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )

        PermissionStepRow(
            title = "1. Usage access",
            granted = permissions.usageAccessGranted,
            detail = "Reads ordered app switch history via UsageStatsManager.queryEvents.",
            actionLabel = "Open Usage access",
            onClick = { PermissionHelpers.openUsageAccessSettings(context) },
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "2. Allow restricted settings (Android 13+ sideloaded APK)",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = "If Accessibility is greyed out: tap below to open App info, tap the three-dot menu (⋮) in the top right, then tap \"Allow restricted settings\".",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
            )
            OutlinedButton(onClick = { PermissionHelpers.openAppDetailsForRestrictedSettings(context) }) {
                Text("Open App info")
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))

        PermissionStepRow(
            title = "3. Accessibility service",
            granted = permissions.accessibilityEnabled,
            detail = "Enable \"Mnemora Memory Capture\" to record app switches, screen items, and cropped pictures.",
            actionLabel = "Open Accessibility",
            onClick = { PermissionHelpers.openAccessibilitySettings(context) },
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))

        PermissionStepRow(
            title = "4. Persistent status notification",
            granted = permissions.notificationsGranted,
            detail = "Shows when recording is active with a one-tap Pause button.",
            actionLabel = "Allow notifications",
            onClick = onRequestNotifications,
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))

        PermissionStepRow(
            title = "5. Battery exemption",
            granted = permissions.batteryOptimizationExempt,
            detail = "Helps keep Mnemora running without the system stopping capture.",
            actionLabel = "Open Battery settings",
            onClick = { PermissionHelpers.openBatteryOptimizationSettings(context) },
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))

        PermissionStepRow(
            title = "6. Notification access (media & alerts)",
            granted = permissions.notificationListenerEnabled,
            detail = "Reads active MediaSession info (title, channel, length) and saves non-excluded incoming notifications locally with exact details. One-time verification/OTP codes are automatically hidden.",
            actionLabel = "Open Notification access",
            onClick = { PermissionHelpers.openNotificationListenerSettings(context) },
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))

        PermissionStepRow(
            title = "7. Photos & videos access (MediaStore)",
            granted = permissions.mediaReadGranted,
            detail = "Matches Gallery / Google Photos items to real filenames & folders and tracks newly saved files.",
            actionLabel = "Allow media access",
            onClick = onRequestMedia,
        )
    }
}

@Composable
private fun PermissionStepRow(
    title: String,
    granted: Boolean,
    detail: String,
    actionLabel: String,
    onClick: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = if (granted) "Granted" else "Needed",
                style = MaterialTheme.typography.labelMedium,
                color = if (granted) Verdigris else Madder,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
        )
        if (!granted) {
            OutlinedButton(onClick = onClick) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun AppSwitchRow(
    record: AppSwitchRecord,
    sessionItems: List<ScreenItemRecord>,
    store: AppSwitchStore,
    onClick: () -> Unit,
) {
    val dur = record.durationMs()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(6.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f), RoundedCornerShape(6.dp))
            .clickable { onClick() }
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "#${record.stepNumber}  ${record.appLabel}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = dur?.let { AppSwitchFormatter.formatDuration(it) } ?: "Active",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = Woad,
                maxLines = 1,
                softWrap = false,
            )
        }
        Text(
            text = buildString {
                append("Start: ")
                append(AppSwitchFormatter.formatFullTimestamp(record.startTimeMs, record.timezoneId))
                record.endTimeMs?.let {
                    append(" → ")
                    append(AppSwitchFormatter.formatClockTime(it, record.timezoneId))
                }
            },
            style = MaterialTheme.typography.bodySmall,
        )
        if (sessionItems.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Seen inside (${sessionItems.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = Woad,
                    fontWeight = FontWeight.SemiBold,
                )
                sessionItems.take(4).forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f), RoundedCornerShape(6.dp))
                            .padding(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!item.encryptedSnapshotPath.isNullOrBlank()) {
                            EncryptedSnapshotImage(
                                store = store,
                                encryptedPath = item.encryptedSnapshotPath,
                                modifier = Modifier
                                    .size(44.dp)
                                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), RoundedCornerShape(4.dp)),
                                maxDimPx = 220,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title ?: item.caption ?: item.fileName ?: item.contentType,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = buildString {
                                    append(item.contentType)
                                    if (!item.accountOrChannel.isNullOrBlank()) append(" · ${item.accountOrChannel}")
                                    append(" · ")
                                    append(app.mnemora.domain.BrowserAndLinkRules.linkBadgeLabel(item.urlOrDeepLink, item.linkOrigin))
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        Text(
            text = "Source: ${record.sourceOrigin} · ${record.packageName}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun GapRow(gap: CaptureGapRecord) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Weld.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = "Gap: ${gap.reason.replace('_', ' ')}",
            style = MaterialTheme.typography.labelMedium,
            color = Weld,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "${AppSwitchFormatter.formatFullTimestamp(gap.startTimeMs)} → ${AppSwitchFormatter.formatFullTimestamp(gap.endTimeMs)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f),
        )
    }
}

@Composable
private fun Phase1SettingsScreen(
    context: Context,
    store: AppSwitchStore,
    health: CaptureHealthState,
    permissions: PermissionSnapshot,
    switches: List<AppSwitchRecord>,
    items: List<ScreenItemRecord>,
    notifications: List<CapturedNotificationRecord>,
    gaps: List<CaptureGapRecord>,
    onRefresh: () -> Unit,
    onTogglePause: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestMedia: () -> Unit,
) {
    val externalBrowsers = remember(context) {
        app.mnemora.browser.LinkInterceptorActivity.listExternalBrowsers(context)
    }
    var selectedBrowserPkg by remember { mutableStateOf(store.getPreferredBrowserPackage().orEmpty()) }
    var showGuide by remember { mutableStateOf(false) }

    if (showGuide) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showGuide = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            OnboardingScreen(onDone = { showGuide = false })
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineMedium,
                )
                OutlinedButton(onClick = { showGuide = true }) {
                    Text("How it works")
                }
            }
        }
        item {
            AppearanceCard(store = store)
        }
        item {
            ScreenRecordingSettingsCard(context = context)
        }
        item {
            HealthCard(
                health = health,
                permissions = permissions,
                onRefresh = onRefresh,
                onTogglePause = onTogglePause,
            )
        }
        item {
            MemoryControlCenterCard(
                context = context,
                store = store,
                switches = switches,
                items = items,
                notifications = notifications,
                gaps = gaps,
            )
        }
        item {
            AppUpdatesCard(context = context, store = store)
        }
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                    .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Browser & exact links",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Internet is used only by the built-in browser and GitHub Release update checks. No memories ever leave your phone. Google blocks sign-in inside embedded browsers.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { app.mnemora.browser.MnemoraBrowserActivity.open(context, "https://duckduckgo.com") }
                    ) {
                        Text("Open Browser")
                    }
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(
                                    android.content.Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).apply {
                                        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                )
                            }
                        }
                    ) {
                        Text("Default browser")
                    }
                }
                OutlinedButton(
                    onClick = {
                        val linked = items.filter {
                            !it.urlOrDeepLink.isNullOrBlank() &&
                                app.mnemora.domain.BrowserAndLinkRules.isSafeWebUrl(it.urlOrDeepLink)
                        }
                        if (linked.isEmpty()) {
                            Toast.makeText(context, "No exact links saved yet to export.", Toast.LENGTH_SHORT).show()
                        } else {
                            val exportText = buildString {
                                appendLine("Mnemora Exact Links Backup (${linked.size} items)")
                                appendLine()
                                linked.take(200).forEach { entry ->
                                    appendLine("[${entry.appLabel} · ${entry.contentType}] ${entry.title ?: entry.accountOrChannel ?: "Untitled"}")
                                    entry.accountOrChannel?.takeIf { it.isNotBlank() }?.let { appendLine("Account: $it") }
                                    entry.engagement?.formatSummary()?.takeIf { it.isNotBlank() }?.let { appendLine("Counts: $it") }
                                    appendLine("Link: ${entry.urlOrDeepLink}")
                                    appendLine("Saved: ${AppSwitchFormatter.formatFullTimestamp(entry.startTimeMs, entry.timezoneId)}")
                                    appendLine()
                                }
                            }
                            runCatching {
                                val sendIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(android.content.Intent.EXTRA_SUBJECT, "Mnemora Exact Links Backup")
                                    putExtra(android.content.Intent.EXTRA_TEXT, exportText)
                                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(android.content.Intent.createChooser(sendIntent, "Export exact links").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                            }.onFailure {
                                IntentLaunchers.copyToClipboard(context, "Mnemora exact links", exportText, "Exact links copied to clipboard.")
                            }
                        }
                    },
                ) {
                    Text("Export exact links backup (${items.count { !it.urlOrDeepLink.isNullOrBlank() && app.mnemora.domain.BrowserAndLinkRules.isSafeWebUrl(it.urlOrDeepLink) }})")
                }
                if (externalBrowsers.isNotEmpty()) {
                    Text(
                        text = "Forward tapped links to:",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    externalBrowsers.take(6).forEach { browser ->
                        val active = selectedBrowserPkg == browser.packageName
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedBrowserPkg = browser.packageName
                                    store.setPreferredBrowserPackage(browser.packageName)
                                }
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(browser.label, style = MaterialTheme.typography.bodySmall)
                            Text(
                                text = if (active) "Selected" else "Choose",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (active) Verdigris else Woad,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Face grouping (not yet available)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Disabled because no on-device face-embedding model is bundled in this APK yet. Toggling this previously had no effect, so it is locked off until the model ships.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                        )
                    }
                    OutlinedButton(
                        enabled = false,
                        onClick = {},
                    ) {
                        Text("Off")
                    }
                }
            }
        }
        item {
            Phase5PrivacyControlsCard(context = context, store = store, onChanged = onRefresh)
        }
        item {
            SecurityAlertsCard(context = context, store = store)
        }
        item {
            CaptureCheckCard(store = store)
        }
        item {
            CaptureMissesCard(store = store)
        }
        item {
            EveningSummaryAndBackupCard(context = context, store = store)
        }
        item {
            PermissionGuideCard(
                context = context,
                permissions = permissions,
                onRequestNotifications = onRequestNotifications,
                onRequestMedia = onRequestMedia,
            )
        }
        item {
            Text(
                text = "Excluded automatically: banking, payment, wallet, UPI, password managers, and authenticator packages. Add private chat or custom apps above if you do not want them recorded.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.75f),
            )
        }
    }
}

@Composable
private fun MemoryControlCenterCard(
    context: Context,
    store: AppSwitchStore,
    switches: List<AppSwitchRecord>,
    items: List<ScreenItemRecord>,
    notifications: List<CapturedNotificationRecord>,
    gaps: List<CaptureGapRecord>,
) {
    val tierCounts = remember(items) {
        var exact = 0
        var search = 0
        var missing = 0
        items.forEach { item ->
            when (
                app.mnemora.domain.BrowserAndLinkRules.navigationTier(
                    url = item.urlOrDeepLink,
                    linkOrigin = item.linkOrigin,
                    hasSearchableContent = !item.title.isNullOrBlank() ||
                        !item.accountOrChannel.isNullOrBlank() ||
                        !item.caption.isNullOrBlank() ||
                        !item.searchWords.isNullOrBlank(),
                )
            ) {
                app.mnemora.domain.NavigationTier.EXACT_DESTINATION -> exact++
                app.mnemora.domain.NavigationTier.TARGETED_SEARCH -> search++
                app.mnemora.domain.NavigationTier.NOT_CAPTURED -> missing++
            }
        }
        Triple(exact, search, missing)
    }
    val completenessCounts = remember(items) {
        var complete = 0
        var partial = 0
        var limited = 0
        items.forEach { item ->
            when (app.mnemora.domain.CaptureCompletenessRules.assess(item).level) {
                app.mnemora.domain.CaptureCompleteness.COMPLETE -> complete++
                app.mnemora.domain.CaptureCompleteness.PARTIAL -> partial++
                app.mnemora.domain.CaptureCompleteness.LIMITED -> limited++
            }
        }
        Triple(complete, partial, limited)
    }
    val redactedCount = remember(notifications) { notifications.count { it.isRedacted } }
    val excludedCount = remember(store) { store.getUserExcludedPackages().size }
    var verifyNote by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "Memory Control Center",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "${switches.size} switches · ${items.size} items · ${notifications.size} alerts · ${gaps.size} gap(s) · $excludedCount custom excluded",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f),
        )
        Text(
            text = "Capture completeness: ${completenessCounts.first} complete · ${completenessCounts.second} partial · ${completenessCounts.third} limited",
            style = MaterialTheme.typography.labelSmall,
            color = Woad,
        )
        Text(
            text = "Link accuracy: ${tierCounts.first} exact · ${tierCounts.second} targeted search · ${tierCounts.third} not captured",
            style = MaterialTheme.typography.labelSmall,
            color = Verdigris,
        )
        Text(
            text = "Privacy protection: $redactedCount OTP/2FA alert(s) auto-redacted. Banking, UPI, wallet & password apps are always blocked.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.76f),
        )
        Text(
            text = "On-device processing: OCR, image labels, semantic search & context run locally. Note: Google ML Kit libraries may send non-content diagnostics to Google.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
        )
        OutlinedButton(
            onClick = {
                Thread {
                    val referencedPaths = items.mapNotNull { it.encryptedSnapshotPath }.toSet()
                    val snapDir = java.io.File(context.noBackupFilesDir, "snapshots")
                    val filesOnDisk = snapDir.listFiles()?.count { it.isFile } ?: 0
                    val orphaned = snapDir.listFiles()?.count { it.isFile && it.absolutePath !in referencedPaths } ?: 0
                    val usedMb = store.estimateSnapshotStorageMb()
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        verifyNote = "Verified: ${referencedPaths.size} referenced snapshot(s), $filesOnDisk file(s) on disk (%.2f MB), $orphaned unreferenced.".format(usedMb)
                    }
                }.start()
            },
        ) {
            Text("Verify vault & deletion")
        }
        verifyNote?.let { note ->
            Text(
                text = note,
                style = MaterialTheme.typography.labelSmall,
                color = Verdigris,
            )
        }
    }
}

@Composable
private fun Phase5PrivacyControlsCard(
    context: Context,
    store: AppSwitchStore,
    onChanged: () -> Unit,
) {
    var statusNote by remember { mutableStateOf<String?>(null) }
    var exclusionsNote by remember { mutableStateOf<String?>(null) }
    var exclusionsError by remember { mutableStateOf(false) }
    var excludedDraft by remember { mutableStateOf(store.getUserExcludedPackages().sorted().joinToString(", ")) }
    var storageRefreshKey by remember { mutableStateOf(0) }
    val biometricEnabled by store.biometricLockEnabledState.collectAsState()
    val usedMb by produceState(initialValue = 0f, key1 = storageRefreshKey) {
        value = withContext(Dispatchers.IO) {
            store.estimateSnapshotStorageMb()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Privacy & lock",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )

        OutlinedButton(
            onClick = {
                store.pauseFor1Hour()
                CaptureKeepAliveService.setPaused(context, true)
                statusNote = "Paused for 1 hour (auto-resumes)."
                onChanged()
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Pause capture for 1 hour", maxLines = 1)
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))

        val hostActivity = context as? app.mnemora.MainActivity
        val biometricReadiness = remember(context) {
            hostActivity?.getBiometricReadinessLabel() ?: "Biometric status unavailable outside main screen."
        }
        val intruderSelfieEnabled by store.intruderSelfieEnabled.collectAsState()
        var hasCamPerm by remember { mutableStateOf(IntruderCameraCapture.hasCameraPermission(context)) }
        val cameraPermLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission(),
        ) { granted ->
            hasCamPerm = granted
            if (granted) {
                store.setIntruderSelfieEnabled(true)
                statusNote = "Intruder selfie alert enabled."
            } else {
                store.setIntruderSelfieEnabled(false)
                statusNote = "Camera permission denied — intruder selfie remains off."
            }
        }

        val hasAppPin by store.hasAppPin.collectAsState()
        val hasAndroidLock = hostActivity?.hasAnyAndroidLock() == true
        var pinDraft by remember { mutableStateOf("") }
        var pinFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("App lock (biometric / PIN)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Locks Mnemora on launch using fingerprint, face (when exposed by Android), device PIN, or your Mnemora PIN. Status: $biometricReadiness",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    )
                }
                OutlinedButton(
                    onClick = {
                        val next = !biometricEnabled
                        if (next && !hasAndroidLock && !hasAppPin) {
                            statusNote = "Set a Mnemora PIN below (or add a screen lock in Android Settings) before turning on App lock."
                        } else {
                            store.setBiometricLockEnabled(next)
                            statusNote = if (next) {
                                "App lock enabled. Keep your Mnemora PIN set if your phone uses 2D camera face unlock."
                            } else {
                                "App lock disabled."
                            }
                        }
                    }
                ) {
                    Text(if (biometricEnabled) "On" else "Off")
                }
            }
            if (!hasAndroidLock) {
                Text(
                    text = "Heads up: 2D front-camera face unlock on many Android phones is not shared with apps by Android. Set a Mnemora PIN below so you can always unlock reliably.",
                    style = MaterialTheme.typography.labelSmall,
                    color = Weld,
                )
                OutlinedButton(
                    onClick = { hostActivity?.openAndroidSecuritySettings() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Open Android Security Settings")
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = if (hasAppPin) "Mnemora PIN (backup lock enabled)" else "Mnemora PIN (recommended 4–6 digit fallback)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                OutlinedTextField(
                    value = pinDraft,
                    onValueChange = { raw ->
                        pinDraft = raw.filter { it in '0'..'9' }.take(app.mnemora.domain.AppPinRules.MAX_LENGTH)
                    },
                    label = { Text(if (hasAppPin) "New 4–6 digit PIN" else "Choose 4–6 digit PIN") },
                    singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            if (store.setAppPin(pinDraft)) {
                                pinDraft = ""
                                pinFeedback = true to "Mnemora PIN saved (stored securely as a salted hash)."
                                statusNote = "Mnemora PIN ready."
                            } else {
                                pinFeedback = false to "Enter 4 to 6 digits."
                            }
                        },
                        enabled = pinDraft.length >= app.mnemora.domain.AppPinRules.MIN_LENGTH,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (hasAppPin) "Update PIN" else "Save PIN")
                    }
                    if (hasAppPin) {
                        OutlinedButton(
                            onClick = {
                                store.clearAppPin()
                                pinDraft = ""
                                pinFeedback = true to "Mnemora PIN removed."
                                if (biometricEnabled && !hasAndroidLock) {
                                    store.setBiometricLockEnabled(false)
                                    statusNote = "App lock turned off because no PIN or Android screen lock remains."
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Remove PIN", color = Madder)
                        }
                    }
                }
                pinFeedback?.let { (ok, msg) ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (ok) Verdigris else MaterialTheme.colorScheme.error,
                    )
                }
            }
            var biometricTestFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
            OutlinedButton(
                onClick = {
                    val act = hostActivity
                    if (act == null) {
                        val msg = "Could not launch biometric prompt from this screen."
                        biometricTestFeedback = false to msg
                        statusNote = msg
                    } else {
                        act.runBiometricTest { ok, msg ->
                            biometricTestFeedback = ok to msg
                            statusNote = msg
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Test biometric / device lock now")
            }
            biometricTestFeedback?.let { (ok, msg) ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (ok) Verdigris else MaterialTheme.colorScheme.error,
                )
            }
            if (biometricEnabled || hasAppPin) {
                Button(
                    onClick = { hostActivity?.lockNow() },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Lock Mnemora now")
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Intruder selfie alert (opt-in)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "If someone fails Mnemora's lock screen twice (or triggers lockout), saves one encrypted front-camera photo locally. Note: Android does not let apps silently wake the camera while the phone's own lock screen is off.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    )
                }
                Switch(
                    checked = intruderSelfieEnabled && hasCamPerm,
                    onCheckedChange = { wantOn ->
                        if (!wantOn) {
                            store.setIntruderSelfieEnabled(false)
                            statusNote = "Intruder selfie alert disabled."
                        } else if (IntruderCameraCapture.hasCameraPermission(context)) {
                            hasCamPerm = true
                            store.setIntruderSelfieEnabled(true)
                            statusNote = "Intruder selfie alert enabled."
                        } else {
                            cameraPermLauncher.launch(Manifest.permission.CAMERA)
                        }
                    },
                )
            }
            if (intruderSelfieEnabled && hasCamPerm) {
                OutlinedButton(
                    onClick = {
                        statusNote = "Taking encrypted test selfie…"
                        IntruderCameraCapture.captureEncryptedSelfieAsync(context) { path, err ->
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                if (path != null) {
                                    store.recordIntruderAlert(reason = "test", failedAttempts = 1, encryptedPhotoPath = path)
                                    statusNote = "Encrypted test alert saved under Security alerts below."
                                } else {
                                    statusNote = "Test capture failed: ${err ?: "unknown error"}"
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Test intruder selfie")
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))

        Text("Excluded apps (package names)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "Comma-separated (for example: com.whatsapp, org.telegram.messenger). Skipped by Accessibility and UsageEvents.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
        )
        androidx.compose.material3.OutlinedTextField(
            value = excludedDraft,
            onValueChange = {
                excludedDraft = it
                exclusionsNote = null
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Extra excluded packages") },
            singleLine = true,
        )
        OutlinedButton(
            onClick = {
                val rawTokens = excludedDraft.split(',').map { it.trim().lowercase() }.filter { it.isNotBlank() }
                val valid = rawTokens.filter { app.mnemora.capture.AppAdapterRegistry.isValidAndroidPackageName(it) }.toSet()
                val invalid = rawTokens.filterNot { app.mnemora.capture.AppAdapterRegistry.isValidAndroidPackageName(it) }
                store.setUserExcludedPackages(valid)
                excludedDraft = valid.sorted().joinToString(", ")
                exclusionsError = invalid.isNotEmpty()
                exclusionsNote = buildString {
                    append("Saved ${valid.size} excluded app(s).")
                    if (invalid.isNotEmpty()) {
                        append(" Skipped invalid: ${invalid.joinToString(", ")}")
                    }
                }
            }
        ) {
            Text("Save exclusions")
        }
        exclusionsNote?.let { note ->
            Text(
                text = note,
                style = MaterialTheme.typography.labelSmall,
                color = if (exclusionsError) Weld else Verdigris,
                fontWeight = FontWeight.Medium,
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))

        Text(
            text = "Encrypted snapshot storage: %.2f MB used".format(usedMb),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "Permanent archive: deletion and auto-delete are permanently disabled in Mnemora. All captured items, notifications, and snapshots remain stored encrypted on this device.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
        )

        statusNote?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = Verdigris)
        }
    }
}

@Composable
private fun CaptureCheckCard(store: AppSwitchStore) {
    val armed by store.captureCheckArmed.collectAsState()
    val rawReport by store.captureCheckReport.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Capture check",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "Inspects what Mnemora can read from the next app window you open, so adapters can be tuned for your app versions. Saved only when you start it.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.76f),
        )
        OutlinedButton(onClick = { store.armCaptureCheck() }) {
            Text(if (armed) "Armed — open an app" else "Check next app")
        }
        val reportText = rawReport
        if (!reportText.isNullOrBlank()) {
            val formatted = remember(reportText) {
                runCatching {
                    val o = org.json.JSONObject(reportText)
                    buildString {
                        append("App: ${o.optString("appLabel")} (${o.optString("windowPkg")})\n")
                        append("Event pkg: ${o.optString("eventPkg")}\n")
                        append("Read: ${o.optInt("nodesVisited")} nodes in ${o.optLong("elapsedMs")} ms · ${o.optInt("mediaBoundsCount")} media area(s)\n")
                        val ids = o.optJSONArray("viewIds")
                        if (ids != null && ids.length() > 0) {
                            append("View IDs (${ids.length()}): ")
                            append((0 until minOf(ids.length(), 10)).joinToString(", ") { ids.optString(it) })
                            append('\n')
                        }
                        val txts = o.optJSONArray("texts")
                        if (txts != null && txts.length() > 0) {
                            append("Sample texts (${txts.length()}): ")
                            append((0 until minOf(txts.length(), 8)).joinToString(" | ") { txts.optString(it).take(40) })
                        }
                    }
                }.getOrDefault(reportText)
            }
            Text(
                text = formatted,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
            )
        }
    }
}

@Composable
private fun CaptureMissesCard(store: AppSwitchStore) {
    val misses by store.captureMisses.collectAsState()
    val todayCount = remember(misses) {
        app.mnemora.domain.CaptureMissRules.countForDate(misses, LocalDate.now())
    }
    val grouped = remember(misses) {
        misses
            .groupingBy { "${it.packageName} · ${it.className}" }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(6)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Missed screens (zero usable nodes)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "Today: $todayCount",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (todayCount > 0) Weld else Verdigris,
            )
        }
        Text(
            text = "Counts every non-excluded accessibility pass that returned zero readable nodes, logging the window package and class name so gaps can be measured accurately.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.76f),
        )
        if (misses.isEmpty()) {
            Text(
                text = "No zero-node misses recorded yet (${misses.size} total).",
                style = MaterialTheme.typography.labelSmall,
                color = Verdigris,
            )
        } else {
            Text(
                text = "Top missed windows (${misses.size} total logged):",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
            grouped.forEach { (key, count) ->
                Text(
                    text = "• $count×  $key",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))
            Text(
                text = "Most recent:",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
            )
            misses.take(4).forEach { m ->
                Text(
                    text = "${AppSwitchFormatter.formatClockTime(m.timestampMs)} · ${m.packageName} (${m.className})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(onClick = { store.clearCaptureMisses() }) {
                Text("Clear miss log")
            }
        }
    }
}

@Composable
private fun EveningSummaryAndBackupCard(
    context: Context,
    store: AppSwitchStore,
) {
    var passphrase by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (passphrase.length < 6) {
            status = "Enter a passphrase of at least 6 characters first."
            return@rememberLauncherForActivityResult
        }
        Thread {
            val result = runCatching {
                val payload = store.exportBackupPayload()
                val encrypted = app.mnemora.data.EncryptedBackupManager.encryptBackup(payload, passphrase)
                context.contentResolver.openOutputStream(uri)?.use { it.write(encrypted) }
                    ?: error("Could not open file for writing.")
                "Exported ${payload.switches.size} switch(es), ${payload.items.size} item(s)."
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                status = result.getOrElse { "Export failed: ${it.message}" }
            }
        }.start()
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (passphrase.length < 6) {
            status = "Enter your backup passphrase first."
            return@rememberLauncherForActivityResult
        }
        Thread {
            val result = runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Could not read selected file.")
                val payload = app.mnemora.data.EncryptedBackupManager.decryptBackup(bytes, passphrase)
                store.mergeBackupPayload(payload)
                "Restored ${payload.switches.size} switch(es), ${payload.items.size} item(s), ${payload.gaps.size} gap(s)."
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                status = result.getOrElse { "Restore failed: ${it.message}" }
            }
        }.start()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Evening summary & encrypted backup",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "One daily notification around 9:00 pm with tracked apps and unfinished items.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.76f),
        )
        OutlinedButton(
            onClick = {
                val sent = app.mnemora.capture.EveningSummaryWorker.postSummaryNow(context)
                status = if (sent) "Evening summary sent." else "Allow notification permission first."
            },
        ) {
            Text("Send summary now")
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))

        Text(
            text = "Encrypted export & restore (metadata only; screenshot files stay on this device). Protected with PBKDF2 + AES-256-GCM.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.76f),
        )
        androidx.compose.material3.OutlinedTextField(
            value = passphrase,
            onValueChange = { passphrase = it },
            singleLine = true,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Backup passphrase (min 6 chars)") },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    if (passphrase.length < 6) {
                        status = "Enter a passphrase of at least 6 characters first."
                    } else {
                        exportLauncher.launch("mnemora-backup.mnbk")
                    }
                },
                modifier = Modifier.weight(1f),
            ) {
                Text("Export backup", maxLines = 1)
            }
            OutlinedButton(
                onClick = {
                    if (passphrase.length < 6) {
                        status = "Enter your backup passphrase first."
                    } else {
                        restoreLauncher.launch(arrayOf("*/*"))
                    }
                },
                modifier = Modifier.weight(1f),
            ) {
                Text("Restore backup", maxLines = 1)
            }
        }
        status?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = Verdigris)
        }
    }
}

@Composable
private fun LoomTabIcon(tab: LoomTab, tint: Color) {
    Canvas(modifier = Modifier.size(20.dp)) {
        val stroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        when (tab) {
            LoomTab.TODAY -> {
                drawLine(tint, Offset(w * 0.2f, h * 0.2f), Offset(w * 0.8f, h * 0.2f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.2f, h * 0.5f), Offset(w * 0.8f, h * 0.5f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.2f, h * 0.8f), Offset(w * 0.6f, h * 0.8f), stroke.width, StrokeCap.Round)
            }
            LoomTab.ASK -> {
                drawCircle(tint, radius = w * 0.3f, center = Offset(w * 0.44f, h * 0.44f), style = stroke)
                drawLine(tint, Offset(w * 0.66f, h * 0.66f), Offset(w * 0.86f, h * 0.86f), stroke.width, StrokeCap.Round)
            }
            LoomTab.SEEN -> {
                drawRect(tint, topLeft = Offset(w * 0.14f, h * 0.2f), size = Size(w * 0.72f, h * 0.6f), style = stroke)
                val path = Path().apply {
                    moveTo(w * 0.22f, h * 0.68f)
                    lineTo(w * 0.44f, h * 0.45f)
                    lineTo(w * 0.62f, h * 0.62f)
                    lineTo(w * 0.74f, h * 0.5f)
                    lineTo(w * 0.82f, h * 0.68f)
                }
                drawPath(path, tint, style = stroke)
            }
            LoomTab.FLOW -> {
                drawCircle(tint, radius = w * 0.12f, center = Offset(w * 0.5f, h * 0.2f), style = stroke)
                drawLine(tint, Offset(w * 0.5f, h * 0.32f), Offset(w * 0.5f, h * 0.66f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.36f, h * 0.54f), Offset(w * 0.5f, h * 0.68f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.64f, h * 0.54f), Offset(w * 0.5f, h * 0.68f), stroke.width, StrokeCap.Round)
                drawCircle(tint, radius = w * 0.12f, center = Offset(w * 0.5f, h * 0.82f), style = stroke)
            }
            LoomTab.LOOSE_ENDS -> {
                drawLine(tint, Offset(w * 0.18f, h * 0.32f), Offset(w * 0.82f, h * 0.32f), stroke.width, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.18f, h * 0.68f), Offset(w * 0.56f, h * 0.68f), stroke.width, StrokeCap.Round)
                drawCircle(tint, radius = w * 0.1f, center = Offset(w * 0.76f, h * 0.68f), style = stroke)
            }
            LoomTab.SETTINGS -> {
                drawLine(tint, Offset(w * 0.18f, h * 0.3f), Offset(w * 0.82f, h * 0.3f), stroke.width, StrokeCap.Round)
                drawCircle(tint, radius = w * 0.11f, center = Offset(w * 0.38f, h * 0.3f), style = stroke)
                drawLine(tint, Offset(w * 0.18f, h * 0.7f), Offset(w * 0.82f, h * 0.7f), stroke.width, StrokeCap.Round)
                drawCircle(tint, radius = w * 0.11f, center = Offset(w * 0.66f, h * 0.7f), style = stroke)
            }
        }
    }
}

@Composable
private fun TodayStatsStrip(
    visitCount: Int,
    itemCount: Int,
    notificationCount: Int,
    onTapVisits: () -> Unit = {},
    onTapItems: () -> Unit = {},
    onTapAlerts: () -> Unit = {},
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TodayStatTile(label = "Visits", value = visitCount.toString(), onClick = onTapVisits, modifier = Modifier.weight(1f))
        TodayStatTile(label = "Items", value = itemCount.toString(), onClick = onTapItems, modifier = Modifier.weight(1f))
        TodayStatTile(label = "Alerts", value = notificationCount.toString(), onClick = onTapAlerts, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun DailyInsightsSummaryCard(
    dayItems: List<ScreenItemRecord>,
    daySessions: List<AppSwitchRecord>,
    starredIds: Set<String>,
    itemTags: Map<String, Set<String>>,
) {
    val topApp = remember(dayItems, daySessions) {
        val byLabel = daySessions.groupingBy { it.appLabel }.eachCount()
        byLabel.maxByOrNull { it.value }?.let { "${it.key} (${it.value})" }
            ?: dayItems.groupingBy { it.appLabel }.eachCount().maxByOrNull { it.value }?.let { "${it.key} (${it.value})" }
            ?: "—"
    }
    val fastestGlance = remember(dayItems, daySessions) {
        val minItemMs = dayItems.mapNotNull { it.durationMs() }.filter { it > 0L }.minOrNull()
        val minSwitchMs = daySessions.mapNotNull { it.durationMs() }.filter { it > 0L }.minOrNull()
        val minMs = listOfNotNull(minItemMs, minSwitchMs).minOrNull()
        minMs?.let { AppSwitchFormatter.formatDuration(it) } ?: "—"
    }
    val starredCount = remember(dayItems, starredIds) { dayItems.count { it.id in starredIds } }
    val taggedCount = remember(dayItems, itemTags) { dayItems.count { !itemTags[it.id].isNullOrEmpty() } }
    val withMetrics = remember(dayItems) { dayItems.count { it.engagement != null && !it.engagement.isEmpty() } }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "Daily summary",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = Woad,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Top app", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.64f))
                Text(topApp, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Fastest glance", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.64f))
                Text(fastestGlance, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Starred / Tagged", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.64f))
                Text("$starredCount starred · $taggedCount tagged", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Counts captured", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.64f))
                Text(
                    if (dayItems.isEmpty()) "0 / 0" else "$withMetrics / ${dayItems.size}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun TodayStatTile(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun AppUpdateBanner(context: Context) {
    val updateState by AppUpdateManager.state.collectAsState()
    val info = updateState.availableUpdate ?: return
    val showBanner = updateState.status in setOf(
        UpdateStatus.AVAILABLE,
        UpdateStatus.DOWNLOADING,
        UpdateStatus.READY_TO_INSTALL,
        UpdateStatus.INSTALLING,
    ) || (updateState.status == UpdateStatus.FAILED && !updateState.statusMessage.isNullOrBlank())
    if (!showBanner) {
        return
    }
    val canInstall = remember(context, updateState.status) {
        runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(
                1.5.dp,
                if (updateState.status == UpdateStatus.FAILED) MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
                else MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                RoundedCornerShape(8.dp),
            )
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = when (updateState.status) {
                UpdateStatus.INSTALLING -> "Installing Build #${info.buildNumber}…"
                UpdateStatus.READY_TO_INSTALL -> "Update Build #${info.buildNumber} ready to install"
                UpdateStatus.DOWNLOADING -> "Downloading Build #${info.buildNumber} (${updateState.downloadProgressPct}%)"
                UpdateStatus.FAILED -> "Update Build #${info.buildNumber} needs attention"
                else -> "New Build #${info.buildNumber} available on GitHub"
            },
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (updateState.status == UpdateStatus.FAILED && !updateState.statusMessage.isNullOrBlank()) {
            Text(
                text = updateState.statusMessage.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (updateState.status == UpdateStatus.DOWNLOADING) {
            LinearProgressIndicator(
                progress = { (updateState.downloadProgressPct.coerceIn(0, 100)) / 100f },
                modifier = Modifier.fillMaxWidth(),
            )
        } else if (updateState.status == UpdateStatus.INSTALLING) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            DisableSelection {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        updateState.status == UpdateStatus.READY_TO_INSTALL && !canInstall -> {
                            Button(
                                onClick = { AppUpdateManager.openUnknownSourcesSettings(context) },
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Text("Allow auto-installs")
                            }
                        }
                        updateState.status == UpdateStatus.READY_TO_INSTALL -> {
                            Button(
                                onClick = { handleInstallClick(context) },
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Text("Install update")
                            }
                        }
                        updateState.status == UpdateStatus.FAILED -> {
                            OutlinedButton(
                                onClick = {
                                    IntentLaunchers.openLink(context, null, info.releasePageUrl, null)
                                },
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Text("Open GitHub release")
                            }
                        }
                        else -> {
                            Button(
                                onClick = {
                                    AppUpdateManager.downloadUpdateAsync(
                                        context = context,
                                        info = info,
                                        autoInstallAfterDownload = true,
                                    )
                                },
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                val sizeLabel = if (info.apkSizeBytes > 0L) {
                                    " (${AppUpdateRules.formatBytes(info.apkSizeBytes)})"
                                } else {
                                    ""
                                }
                                Text("Download & install$sizeLabel")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppUpdatesCard(
    context: Context,
    store: AppSwitchStore,
) {
    val updateState by AppUpdateManager.state.collectAsState()
    val autoCheckEnabled by store.autoUpdateEnabled.collectAsState()
    val autoDownloadWifi by store.autoDownloadOnWifi.collectAsState()
    val installedBuild = remember(context) { AppUpdateManager.currentBuildNumber(context) }
    val selfOwner = remember(context, updateState.isSelfUpdateOwner) {
        AppUpdateManager.isSelfUpdateOwner(context)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "GitHub auto-updates",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "Installed: Build #$installedBuild · Source: ${AppUpdateRules.GITHUB_OWNER}/${AppUpdateRules.GITHUB_REPO}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
        )
        Text(
            text = if (selfOwner) {
                "Automatic updates: Active (checks on launch, resume, and every hour; verifies SHA-256 and installs via PackageInstaller)."
            } else {
                "Checks on launch, resume, and every hour. Approve the first update once so Mnemora can install future GitHub releases automatically on Android 12+."
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (selfOwner) Verdigris else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
        )

        DisableSelection {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Check for updates automatically",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = autoCheckEnabled,
                    onCheckedChange = { store.setAutoUpdateEnabled(it) },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Auto-download & install on Wi-Fi",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = autoDownloadWifi,
                    onCheckedChange = { store.setAutoDownloadUpdatesEnabled(it) },
                )
            }
        }

        val info = updateState.availableUpdate
        if (info != null) {
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))
            Text(
                text = "Latest: ${info.title} (Build #${info.buildNumber})",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
            if (info.releaseNotes.isNotBlank()) {
                Text(
                    text = info.releaseNotes,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
                )
            }
            if (updateState.verifiedSha256) {
                Text(
                    text = "SHA-256 verified",
                    style = MaterialTheme.typography.labelSmall,
                    color = Verdigris,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        if (updateState.status == UpdateStatus.DOWNLOADING) {
            LinearProgressIndicator(
                progress = { (updateState.downloadProgressPct.coerceIn(0, 100)) / 100f },
                modifier = Modifier.fillMaxWidth(),
            )
        } else if (updateState.status == UpdateStatus.INSTALLING) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        updateState.statusMessage?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.labelSmall,
                color = when (updateState.status) {
                    UpdateStatus.FAILED -> MaterialTheme.colorScheme.error
                    UpdateStatus.READY_TO_INSTALL, UpdateStatus.UP_TO_DATE, UpdateStatus.INSTALLING -> Verdigris
                    else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)
                },
            )
        }

        DisableSelection {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    enabled = updateState.status != UpdateStatus.CHECKING &&
                        updateState.status != UpdateStatus.DOWNLOADING &&
                        updateState.status != UpdateStatus.INSTALLING,
                    onClick = {
                        AppUpdateManager.checkForUpdateAsync(
                            context = context,
                            force = true,
                            autoDownloadOnWifi = true,
                            autoDownloadOnAnyNetwork = true,
                            autoInstallWhenReady = true,
                        )
                    },
                ) {
                    Text(
                        when (updateState.status) {
                            UpdateStatus.CHECKING -> "Checking…"
                            UpdateStatus.DOWNLOADING -> "Updating…"
                            else -> "Check & update"
                        },
                    )
                }
                if (updateState.status == UpdateStatus.READY_TO_INSTALL) {
                    Button(onClick = { handleInstallClick(context) }) {
                        Text("Install update")
                    }
                } else if (updateState.status == UpdateStatus.AVAILABLE && info != null) {
                    Button(
                        onClick = {
                            AppUpdateManager.downloadUpdateAsync(
                                context = context,
                                info = info,
                                autoInstallAfterDownload = true,
                            )
                        },
                    ) {
                        Text("Download & install")
                    }
                }
            }
            val canInstallApps = remember(context, updateState.status) {
                runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
            }
            if (updateState.status == UpdateStatus.FAILED) {
                OutlinedButton(
                    onClick = { AppUpdateManager.clearUpdateCacheAndCheckAsync(context) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Clear cache & retry update")
                }
            }
            if (!canInstallApps) {
                OutlinedButton(
                    onClick = { AppUpdateManager.openUnknownSourcesSettings(context) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Allow automatic installs (Install unknown apps)")
                }
            }
            OutlinedButton(
                onClick = {
                    val targetUrl = info?.releasePageUrl ?: AppUpdateRules.RELEASES_PAGE_URL
                    IntentLaunchers.openLink(context, null, targetUrl, null)
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Open GitHub Releases")
            }
        }
    }
}

private fun handleInstallClick(context: Context) {
    when (AppUpdateManager.installReadyApk(context)) {
        InstallLaunchResult.INSTALLING -> {
            Toast.makeText(
                context,
                "Preparing verified update…",
                Toast.LENGTH_SHORT,
            ).show()
        }
        InstallLaunchResult.LAUNCHED -> Unit
        InstallLaunchResult.NEEDS_PERMISSION -> {
            Toast.makeText(
                context,
                "Allow 'Install unknown apps' for Mnemora, then tap Install update again.",
                Toast.LENGTH_LONG,
            ).show()
        }
        InstallLaunchResult.SIGNATURE_MISMATCH -> {
            Toast.makeText(
                context,
                "Signing key mismatch — add a fixed keystore secret in GitHub Actions for in-place updates.",
                Toast.LENGTH_LONG,
            ).show()
        }
        InstallLaunchResult.MISSING_FILE -> {
            Toast.makeText(
                context,
                "Update file missing — tap Check now to download again.",
                Toast.LENGTH_SHORT,
            ).show()
        }
        InstallLaunchResult.FAILED -> {
            Toast.makeText(
                context,
                "Could not start Android installer for this APK.",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
}

@Composable
private fun SecurityAlertsCard(
    context: Context,
    store: AppSwitchStore,
) {
    val alerts by store.intruderAlerts.collectAsState()
    var viewingAlert by remember { mutableStateOf<IntruderAlertRecord?>(null) }

    viewingAlert?.let { alert ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { viewingAlert = null },
            title = { Text("Security alert") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = IntruderAlertRules.formatReasonLabel(alert.reason, alert.failedAttempts),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = AppSwitchFormatter.formatFullTimestamp(alert.timestampMs, alert.timezoneId),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    val path = alert.encryptedPhotoPath
                    if (!path.isNullOrBlank()) {
                        EncryptedSnapshotImage(
                            store = store,
                            encryptedPath = path,
                            maxDimPx = 640,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(240.dp),
                        )
                    } else {
                        Text(
                            text = "No photo saved for this alert.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewingAlert = null }) { Text("Close") }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Security alerts (${alerts.size})",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        if (alerts.isEmpty()) {
            Text(
                text = "No failed-unlock alerts recorded. Photos are stored encrypted on this device only.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
            )
        } else {
            alerts.take(8).forEach { alert ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewingAlert = alert }
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = IntruderAlertRules.formatReasonLabel(alert.reason, alert.failedAttempts),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = AppSwitchFormatter.formatFullTimestamp(alert.timestampMs, alert.timezoneId),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                        )
                    }
                    Text(
                        text = if (alert.encryptedPhotoPath != null) "View" else "Log",
                        style = MaterialTheme.typography.labelSmall,
                        color = Woad,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}



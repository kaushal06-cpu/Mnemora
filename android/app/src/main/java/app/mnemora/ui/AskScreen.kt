package app.mnemora.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mnemora.capture.AutoFindController
import app.mnemora.capture.IntentLaunchers
import app.mnemora.data.AppSwitchStore
import app.mnemora.data.ImageAnalysisRunResult
import app.mnemora.domain.AppSwitchFormatter
import app.mnemora.domain.AppSwitchRecord
import app.mnemora.domain.AutoFindTarget
import app.mnemora.domain.BrowserAndLinkRules
import app.mnemora.domain.CaptureGapRecord
import app.mnemora.domain.CapturedNotificationRecord
import app.mnemora.domain.ContextReconstructor
import app.mnemora.domain.ImageAnalysisResult
import app.mnemora.domain.MemoryQueryAnswer
import app.mnemora.domain.MemoryQueryEngine
import app.mnemora.domain.NavigationTier
import app.mnemora.domain.QueryMatchItem
import app.mnemora.domain.ScreenItemRecord

@Composable
fun AskScreen(
    store: AppSwitchStore,
    draft: String,
    onDraftChange: (String) -> Unit,
    switches: List<AppSwitchRecord>,
    items: List<ScreenItemRecord>,
    gaps: List<CaptureGapRecord>,
    analyses: Map<String, ImageAnalysisResult>,
    history: List<MemoryQueryAnswer>,
    notifications: List<CapturedNotificationRecord> = emptyList(),
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var voiceNote by remember { mutableStateOf<String?>(null) }
    var isAnalyzing by remember { mutableStateOf(false) }
    var lastAnalysisResult by remember { mutableStateOf<ImageAnalysisRunResult?>(null) }
    var showAllAnalyzed by remember { mutableStateOf(false) }
    var historyFilter by remember { mutableStateOf("") }
    val autoFindRunning by AutoFindController.isRunning.collectAsState()
    val autoFindStatus by AutoFindController.statusMessage.collectAsState()
    val lastBestCandidate by AutoFindController.lastBestCandidate.collectAsState()

    val quickQueries = remember {
        listOf(
            "Today" to "What did I open today?",
            "Yesterday" to "What did I open yesterday?",
            "Saved" to "Show saved items",
            "Exact links" to "Items with exact links",
            "Most liked" to "Most liked posts across all apps",
            "Time spent" to "How long was I on my phone today?",
            "Top apps" to "Top apps today",
            "Top creators" to "Top creators today",
            "Notifications" to "What notifications did I get today?",
        )
    }

    val liveSuggestions = remember(draft, items, switches) {
        val q = draft.trim().lowercase()
        if (q.length < 2) return@remember emptyList<String>()
        val results = linkedSetOf<String>()
        if (q.startsWith("@")) {
            val handlePart = q.removePrefix("@")
            items.mapNotNull { it.accountOrChannel?.trim() }
                .filter { it.lowercase().removePrefix("@").contains(handlePart) }
                .distinct()
                .take(4)
                .forEach { acc ->
                    val clean = if (acc.startsWith("@")) acc else "@$acc"
                    results.add("Show items from $clean")
                }
        } else {
            switches.map { it.appLabel }.distinct()
                .filter { it.lowercase().contains(q) }
                .take(3)
                .forEach { app ->
                    results.add("How long was I on $app today?")
                    results.add("What did I open after $app?")
                }
            items.mapNotNull { it.title?.trim() }
                .filter { it.length in 3..45 && it.lowercase().contains(q) }
                .distinct()
                .take(2)
                .forEach { title -> results.add("\"$title\"") }
        }
        results.take(5).toList()
    }

    val filteredHistory = remember(history, historyFilter) {
        val q = historyFilter.trim().lowercase()
        if (q.isBlank()) history
        else history.filter {
            it.question.lowercase().contains(q) ||
                it.summary.lowercase().contains(q) ||
                it.directAnswer.orEmpty().lowercase().contains(q)
        }
    }

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
            if (!spoken.isNullOrBlank()) {
                onDraftChange(spoken)
                voiceNote = null
                val ans = MemoryQueryEngine.answer(
                    question = spoken,
                    switches = switches,
                    items = items,
                    gaps = gaps,
                    analysesByImageId = analyses,
                    previousAnswer = history.firstOrNull(),
                    notifications = notifications,
                )
                store.saveAskAnswer(ans)
            }
        }
    }

    fun submitQuestion(q: String) {
        val cleaned = q.trim()
        if (cleaned.isBlank()) return
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val ans = MemoryQueryEngine.answer(
            question = cleaned,
            switches = switches,
            items = items,
            gaps = gaps,
            analysesByImageId = analyses,
            previousAnswer = history.firstOrNull(),
            notifications = notifications,
        )
        store.saveAskAnswer(ans)
        onDraftChange("")
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "ask-header") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text = "Ask", style = MaterialTheme.typography.headlineMedium)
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
                    text = "Ask exact questions about apps, reels, \"quoted phrases\", @accounts, times, counts, or links — 100% offline.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f),
                )
                Text(
                    text = "Indexed locally: ${items.size} items · ${switches.size} visits · ${notifications.size} alerts · ${analyses.size} OCR",
                    style = MaterialTheme.typography.labelSmall,
                    color = Woad,
                )
            }
        }

        item(key = "ask-input") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    label = { Text("Ask anything (supports \"quotes\", @account, -exclude)") },
                    placeholder = { Text("e.g. How long was I on YouTube between 2 pm and 5 pm?") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submitQuestion(draft) }),
                    trailingIcon = if (draft.isNotEmpty()) {
                        {
                            DisableSelection {
                                TextButton(onClick = { onDraftChange("") }) {
                                    Text("Clear", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    } else null,
                )

                if (liveSuggestions.isNotEmpty()) {
                    DisableSelection {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(liveSuggestions, key = { "sug-$it" }) { suggestion ->
                                FilterChip(
                                    selected = false,
                                    onClick = { submitQuestion(suggestion) },
                                    label = {
                                        Text(suggestion, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                )
                            }
                        }
                    }
                }

                DisableSelection {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { submitQuestion(draft) },
                            enabled = draft.isNotBlank(),
                        ) {
                            Text("Ask")
                        }
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(
                                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                                    )
                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask Mnemora about your phone history")
                                }
                                runCatching { speechLauncher.launch(intent) }
                                    .onFailure { voiceNote = "No speech recognizer available on this device." }
                            },
                        ) {
                            Text("Speak")
                        }
                        OutlinedButton(
                            enabled = !isAnalyzing,
                            onClick = {
                                isAnalyzing = true
                                voiceNote = "Scanning captured pictures on-device (OCR, labels & colours)…"
                                store.runPendingImageAnalysisAsync { result ->
                                    isAnalyzing = false
                                    lastAnalysisResult = result
                                    showAllAnalyzed = result.newlyAnalyzed == 0
                                    voiceNote = when {
                                        result.busy -> "Analysis is already running — wait a moment."
                                        result.totalWithSnapshots == 0 -> "No captured screenshots yet — turn on Accessibility and open a video, reel, or post first."
                                        result.newlyAnalyzed > 0 && result.failed > 0 ->
                                            "Analyzed ${result.newlyAnalyzed} new image(s) (${result.alreadyAnalyzed + result.newlyAnalyzed} ready), ${result.failed} skipped: ${result.lastError ?: "unreadable snapshot"}."
                                        result.newlyAnalyzed > 0 ->
                                            "Analyzed ${result.newlyAnalyzed} new image(s) (${result.alreadyAnalyzed + result.newlyAnalyzed} total ready for search)."
                                        result.failed > 0 ->
                                            "Could not analyze ${result.failed} screenshot(s): ${result.lastError ?: "unreadable snapshot"}."
                                        else ->
                                            "All ${result.totalWithSnapshots} captured screenshot(s) are already analyzed."
                                    }
                                }
                            },
                        ) {
                            Text(if (isAnalyzing) "Analyzing…" else "Analyze")
                        }
                    }

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(quickQueries, key = { "qq-${it.first}" }) { (label, query) ->
                            FilterChip(
                                selected = false,
                                onClick = { submitQuestion(query) },
                                label = { Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                            )
                        }
                    }
                }

                voiceNote?.let { note ->
                    Text(
                        text = note,
                        style = MaterialTheme.typography.labelSmall,
                        color = Woad,
                    )
                }
                lastAnalysisResult?.let { analysisRun ->
                    if (analysisRun.readyItems.isNotEmpty()) {
                        AnalyzedItemsInspectorCard(
                            result = analysisRun,
                            analyses = analyses,
                            showAllReady = showAllAnalyzed,
                            onToggleShowAll = { showAllAnalyzed = !showAllAnalyzed },
                            onOpenItem = { record ->
                                val url = record.urlOrDeepLink?.takeIf { BrowserAndLinkRules.isSafeWebUrl(it) }
                                if (url != null) {
                                    IntentLaunchers.openLink(context, record.appLabel, url, record.packageName)
                                } else {
                                    val q = BrowserAndLinkRules.buildExactContentQuery(
                                        appLabel = record.appLabel,
                                        contentType = record.contentType,
                                        title = record.title,
                                        accountOrChannel = record.accountOrChannel,
                                        caption = record.caption,
                                        searchWords = record.searchWords,
                                    )
                                    if (!q.isNullOrBlank()) {
                                        IntentLaunchers.searchInApp(
                                            context = context,
                                            appLabel = record.appLabel,
                                            query = q,
                                            fallbackUrl = BrowserAndLinkRules.buildSearchUrl(record.appLabel, q, record.contentType),
                                            packageName = record.packageName,
                                        )
                                    } else {
                                        IntentLaunchers.openApp(context, record.packageName, record.appLabel)
                                    }
                                }
                            },
                            onDismiss = { lastAnalysisResult = null },
                        )
                    }
                }
            }
        }

        if (history.size >= 4) {
            item(key = "ask-history-filter") {
                OutlinedTextField(
                    value = historyFilter,
                    onValueChange = { historyFilter = it },
                    label = { Text("Filter past answers (${history.size})") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = if (historyFilter.isNotEmpty()) {
                        {
                            TextButton(onClick = { historyFilter = "" }) {
                                Text("Clear", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    } else null,
                )
            }
        }

        if (history.isEmpty()) {
            item(key = "ask-examples") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.onBackground.copy(alpha = 0.24f),
                            RoundedCornerShape(8.dp),
                        )
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Try exact questions", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    val categories = listOf(
                        "Time & Habits" to listOf(
                            "How long was I on YouTube today?",
                            "Top apps this week",
                            "What was my first app today?",
                        ),
                        "Exact Links & Engagement" to listOf(
                            "Show saved items with exact links",
                            "Top 5 most liked posts across all apps",
                            "How many reels did I watch today?",
                        ),
                        "Creators, Sequence & Alerts" to listOf(
                            "Top creators today",
                            "What did I open before YouTube?",
                            "What did I open after Telegram?",
                            "What notification did I get from WhatsApp?",
                        ),
                    )
                    DisableSelection {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            categories.forEach { (heading, prompts) ->
                                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(
                                        text = heading,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Woad,
                                    )
                                    prompts.forEach { example ->
                                        OutlinedButton(
                                            onClick = { submitQuestion(example) },
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(example, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            items(filteredHistory, key = { it.id }, contentType = { "answer" }) { answer ->
                AnswerCard(
                    store = store,
                    answer = answer,
                    switches = switches,
                    items = items,
                    onFollowUp = { q -> submitQuestion(q) },
                    onRerun = { submitQuestion(answer.question) },
                    onCopyAnswer = {
                        val copyText = buildString {
                            appendLine("Q: ${answer.question}")
                            answer.directAnswer?.let { appendLine("Answer: $it") }
                            appendLine(answer.summary)
                            if (answer.matches.isNotEmpty()) {
                                appendLine()
                                answer.matches.take(10).forEach { m ->
                                    val link = m.urlOrDeepLink?.let { " — $it" }.orEmpty()
                                    appendLine("• [${m.appLabel}] ${m.title}$link")
                                }
                            }
                        }.trimEnd()
                        IntentLaunchers.copyToClipboard(
                            context = context,
                            label = "Mnemora Answer",
                            text = copyText,
                            toastMessage = "Copied exact answer to clipboard.",
                        )
                    },
                    onOpenUrl = { match, url ->
                        IntentLaunchers.openLink(context, match.appLabel, url, match.packageName)
                    },
                    onFindInApp = { match ->
                        val isWaChat = match.appLabel.equals("WhatsApp", ignoreCase = true) ||
                            match.packageName in setOf("com.whatsapp", "com.whatsapp.w4b")
                        val waContact = match.accountOrChannel?.takeIf { it.isNotBlank() }
                            ?: match.title.takeIf { it.isNotBlank() }
                        if (isWaChat && waContact != null) {
                            AutoFindController.startWhatsAppChat(
                                context = context,
                                contactName = waContact,
                                messageSnippet = match.description,
                                packageName = match.packageName,
                            )
                        } else {
                            val q = BrowserAndLinkRules.buildExactContentQuery(
                                appLabel = match.appLabel,
                                contentType = match.contentType,
                                title = match.title,
                                accountOrChannel = match.accountOrChannel,
                                caption = match.description,
                                searchWords = null,
                            )
                            if (!q.isNullOrBlank()) {
                                IntentLaunchers.searchInApp(
                                    context = context,
                                    appLabel = match.appLabel,
                                    query = q,
                                    fallbackUrl = BrowserAndLinkRules.buildSearchUrl(match.appLabel, q),
                                    packageName = match.packageName,
                                )
                            } else {
                                IntentLaunchers.openApp(context, match.packageName, match.appLabel)
                            }
                        }
                    },
                    autoFindRunning = autoFindRunning,
                    onAutoFind = { match ->
                        if (autoFindRunning) {
                            AutoFindController.cancel(context, "Auto-find stopped.")
                        } else {
                            val sourceItem = items.firstOrNull { it.id == match.id }
                            AutoFindController.start(
                                context = context,
                                target = AutoFindTarget(
                                    packageName = match.packageName ?: sourceItem?.packageName,
                                    appLabel = match.appLabel,
                                    contentType = match.contentType,
                                    accountOrChannel = match.accountOrChannel ?: sourceItem?.accountOrChannel,
                                    title = match.title.takeIf { it.isNotBlank() } ?: sourceItem?.title,
                                    caption = sourceItem?.caption ?: match.description,
                                    targetEngagement = sourceItem?.engagement,
                                    searchQuery = BrowserAndLinkRules.buildExactContentQuery(
                                        appLabel = match.appLabel,
                                        contentType = match.contentType,
                                        title = match.title,
                                        accountOrChannel = match.accountOrChannel,
                                        caption = sourceItem?.caption ?: match.description,
                                        searchWords = sourceItem?.searchWords,
                                    ),
                                    profileUrl = if (match.linkOrigin == "profile_handle") {
                                        match.urlOrDeepLink
                                    } else {
                                        BrowserAndLinkRules.buildOpenAccountUrl(
                                            appLabel = match.appLabel,
                                            accountOrChannel = match.accountOrChannel ?: sourceItem?.accountOrChannel,
                                            contentType = match.contentType,
                                        )
                                    },
                                    directUrl = match.urlOrDeepLink?.takeIf {
                                        match.linkOrigin != "profile_handle" &&
                                            BrowserAndLinkRules.isDirectContentUrl(it)
                                    },
                                    capturedAtMs = sourceItem?.startTimeMs,
                                    postedDateText = sourceItem?.postedDateText,
                                ),
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun AnalyzedItemsInspectorCard(
    result: ImageAnalysisRunResult,
    analyses: Map<String, ImageAnalysisResult>,
    showAllReady: Boolean,
    onToggleShowAll: () -> Unit,
    onOpenItem: (ScreenItemRecord) -> Unit,
    onDismiss: () -> Unit,
) {
    val newlyIds = remember(result) { result.newlyAnalyzedItems.map { it.id }.toSet() }
    val visibleItems = remember(result, showAllReady) {
        if (showAllReady || result.newlyAnalyzedItems.isEmpty()) {
            result.readyItems.sortedByDescending { it.startTimeMs }
        } else {
            result.newlyAnalyzedItems.sortedByDescending { it.startTimeMs }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Woad.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
            .background(Woad.copy(alpha = 0.05f), RoundedCornerShape(8.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (showAllReady || result.newlyAnalyzedItems.isEmpty()) {
                    "Ready for search (${result.readyItems.size})"
                } else {
                    "Newly analyzed (${result.newlyAnalyzedItems.size} of ${result.readyItems.size})"
                },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = Woad,
            )
            DisableSelection {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (result.newlyAnalyzedItems.isNotEmpty() && result.readyItems.size > result.newlyAnalyzedItems.size) {
                        TextButton(onClick = onToggleShowAll) {
                            Text(if (showAllReady) "Show new" else "Show all ${result.readyItems.size}")
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Hide")
                    }
                }
            }
        }
        visibleItems.take(20).forEach { record ->
            val key = record.uniqueImageId ?: record.id
            val analysis = analyses[key]
            val isNew = record.id in newlyIds
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        1.dp,
                        if (isNew) Woad.copy(alpha = 0.45f) else MaterialTheme.colorScheme.onBackground.copy(alpha = 0.14f),
                        RoundedCornerShape(6.dp),
                    )
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = buildString {
                            if (isNew) append("NEW · ")
                            append(record.appLabel)
                            append(" · ")
                            append(record.contentType.uppercase())
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isNew) Woad else MaterialTheme.colorScheme.onBackground.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = AppSwitchFormatter.formatClockTime(record.startTimeMs, record.timezoneId),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.58f),
                    )
                }
                Text(
                    text = record.title ?: record.caption ?: record.fileName ?: "${record.appLabel} ${record.contentType}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                analysis?.let { an ->
                    val detailParts = buildList {
                        if (an.dominantColours.isNotEmpty()) add("Colours: ${an.dominantColours.take(3).joinToString(", ")}")
                        if (an.labels.isNotEmpty()) add("Labels: ${an.labels.take(4).joinToString(", ")}")
                    }
                    if (detailParts.isNotEmpty()) {
                        Text(
                            text = detailParts.joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.68f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (an.ocrText.isNotBlank()) {
                        Text(
                            text = "OCR: ${an.ocrText.replace('\n', ' ').take(120)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                record.urlOrDeepLink?.takeIf { BrowserAndLinkRules.isSafeWebUrl(it) }?.let { safeUrl ->
                    Text(
                        text = BrowserAndLinkRules.extractDomainLabel(safeUrl) ?: safeUrl.take(50),
                        style = MaterialTheme.typography.labelSmall,
                        color = Woad,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                DisableSelection {
                    OutlinedButton(
                        onClick = { onOpenItem(record) },
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text(
                            if (record.urlOrDeepLink != null && BrowserAndLinkRules.isDirectContentUrl(record.urlOrDeepLink)) {
                                "Open exact link"
                            } else {
                                "Open in ${record.appLabel}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        if (visibleItems.size > 20) {
            Text(
                text = "Showing newest 20 of ${visibleItems.size} analyzed items.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f),
            )
        }
    }
}

@Composable
private fun AnswerCard(
    store: AppSwitchStore,
    answer: MemoryQueryAnswer,
    switches: List<AppSwitchRecord>,
    items: List<ScreenItemRecord>,
    onFollowUp: (String) -> Unit,
    onRerun: () -> Unit,
    onCopyAnswer: () -> Unit,
    onOpenUrl: (QueryMatchItem, String) -> Unit,
    onFindInApp: (QueryMatchItem) -> Unit,
    autoFindRunning: Boolean,
    onAutoFind: (QueryMatchItem) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f), RoundedCornerShape(8.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = answer.question,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            answer.intentLabel?.let { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = Woad,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }

        if (!answer.directAnswer.isNullOrBlank()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Verdigris.copy(alpha = 0.09f), RoundedCornerShape(6.dp))
                    .border(1.dp, Verdigris.copy(alpha = 0.36f), RoundedCornerShape(6.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = answer.directAnswer,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Verdigris,
                )
                answer.statsLine?.let { stats ->
                    Text(
                        text = stats,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    )
                }
            }
        } else {
            Text(
                text = answer.summary,
                style = MaterialTheme.typography.bodySmall,
                color = if (answer.matches.isEmpty()) Weld else Verdigris,
            )
            answer.statsLine?.let { stats ->
                Text(
                    text = stats,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = AppSwitchFormatter.formatFullTimestamp(answer.createdAtMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
                modifier = Modifier.weight(1f),
            )
            DisableSelection {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    TextButton(onClick = onRerun, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("Re-run", style = MaterialTheme.typography.labelSmall)
                    }
                    TextButton(onClick = onCopyAnswer, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("Copy", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        answer.matches.forEach { match ->
            QueryMatchRow(
                store = store,
                match = match,
                switches = switches,
                items = items,
                onOpenUrl = { url -> onOpenUrl(match, url) },
                onFindInApp = { onFindInApp(match) },
                autoFindRunning = autoFindRunning,
                onAutoFind = { onAutoFind(match) },
            )
        }

        if (answer.suggestedFollowUps.isNotEmpty()) {
            DisableSelection {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(answer.suggestedFollowUps, key = { "fu-${answer.id}-$it" }) { follow ->
                        FilterChip(
                            selected = false,
                            onClick = { onFollowUp(follow) },
                            label = {
                                Text(follow, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QueryMatchRow(
    store: AppSwitchStore,
    match: QueryMatchItem,
    switches: List<AppSwitchRecord>,
    items: List<ScreenItemRecord>,
    onOpenUrl: (String) -> Unit,
    onFindInApp: () -> Unit,
    autoFindRunning: Boolean,
    onAutoFind: () -> Unit,
) {
    var showContext by remember(match.id) { mutableStateOf(false) }
    val reconstructed = remember(match.id, switches, items) {
        ContextReconstructor.reconstructAround(
            targetId = match.id,
            targetAppLabel = match.appLabel,
            targetContentType = match.contentType,
            targetSummary = match.title,
            targetStartMs = match.startTimeMs,
            targetEndMs = null,
            targetTimezoneId = match.timezoneId,
            switches = switches,
            items = items,
            maxStepsEachSide = 2,
        )
    }
    val pct = (match.confidence * 100).toInt().coerceIn(0, 100)
    val confLabel = when {
        pct >= 96 -> "Exact"
        pct >= 80 -> "$pct% match"
        else -> "Close ($pct%)"
    }
    val confColor = when {
        pct >= 96 -> Verdigris
        pct >= 80 -> Woad
        else -> Weld
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f), RoundedCornerShape(6.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val snapPath = match.encryptedSnapshotPath
        if (!snapPath.isNullOrBlank()) {
            EncryptedSnapshotImage(
                store = store,
                encryptedPath = snapPath,
                maxDimPx = 480,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .clip(RoundedCornerShape(6.dp)),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${match.appLabel} · ${match.contentType}",
                style = MaterialTheme.typography.labelSmall,
                color = Woad,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = confLabel,
                style = MaterialTheme.typography.labelSmall,
                color = confColor,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            text = match.matchReason,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = match.title,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!match.accountOrChannel.isNullOrBlank()) {
            Text(text = match.accountOrChannel, style = MaterialTheme.typography.labelSmall)
        }
        if (!match.highlightedSnippet.isNullOrBlank()) {
            Text(
                text = "“${match.highlightedSnippet}”",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        } else if (!match.description.isNullOrBlank()) {
            Text(
                text = match.description,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = AppSwitchFormatter.formatFullTimestamp(match.startTimeMs, match.timezoneId),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
        )
        val badge = BrowserAndLinkRules.linkBadgeLabel(match.urlOrDeepLink, match.linkOrigin)
        val navTier = remember(match) {
            BrowserAndLinkRules.navigationTier(
                url = match.urlOrDeepLink,
                linkOrigin = match.linkOrigin,
                hasSearchableContent = match.title.isNotBlank() || !match.accountOrChannel.isNullOrBlank(),
            )
        }
        Text(
            text = BrowserAndLinkRules.navigationTierLabel(navTier),
            style = MaterialTheme.typography.labelSmall,
            color = when (navTier) {
                NavigationTier.EXACT_DESTINATION -> Verdigris
                NavigationTier.TARGETED_SEARCH -> Woad
                NavigationTier.NOT_CAPTURED -> Weld
            },
        )
        DisableSelection {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!match.urlOrDeepLink.isNullOrBlank() && BrowserAndLinkRules.isSafeWebUrl(match.urlOrDeepLink)) {
                    val isDirect = match.linkOrigin != "profile_handle" && BrowserAndLinkRules.isDirectContentUrl(match.urlOrDeepLink)
                    OutlinedButton(onClick = { onOpenUrl(match.urlOrDeepLink) }) {
                        Text(
                            if (isDirect && match.contentType == "page") "Open exact page"
                            else if (isDirect) "Open exact link"
                            else "Open ($badge)",
                            maxLines = 1,
                        )
                    }
                }
                OutlinedButton(onClick = onFindInApp) {
                    Text(
                        if (match.contentType == "notification") "Open ${match.appLabel}"
                        else BrowserAndLinkRules.findActionLabel(match.appLabel, match.contentType),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (match.contentType != "notification" && match.packageName != "app.mnemora") {
                val context = androidx.compose.ui.platform.LocalContext.current
                val accountUrl = remember(match.appLabel, match.accountOrChannel, match.contentType) {
                    BrowserAndLinkRules.buildOpenAccountUrl(
                        appLabel = match.appLabel,
                        accountOrChannel = match.accountOrChannel,
                        contentType = match.contentType,
                    )
                }
                if (!match.accountOrChannel.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = {
                            if (!accountUrl.isNullOrBlank()) {
                                IntentLaunchers.openLink(context, match.appLabel, accountUrl, match.packageName)
                            } else {
                                IntentLaunchers.searchInApp(
                                    context = context,
                                    appLabel = match.appLabel,
                                    query = match.accountOrChannel,
                                    fallbackUrl = BrowserAndLinkRules.buildSearchUrl(match.appLabel, match.accountOrChannel),
                                    packageName = match.packageName,
                                )
                            }
                        },
                    ) {
                        Text("Open exact account", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (!match.accountOrChannel.isNullOrBlank() || match.title.isNotBlank() || !match.description.isNullOrBlank()) {
                    OutlinedButton(onClick = onAutoFind) {
                        Text(
                            if (autoFindRunning) "Stop auto-find"
                            else "Find exact ${match.contentType}",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (!reconstructed.isEmpty()) {
                OutlinedButton(onClick = { showContext = !showContext }) {
                    Text(if (showContext) "Hide sequence" else "Before & after")
                }
                if (showContext) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(6.dp))
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        (reconstructed.before + reconstructed.target + reconstructed.after).forEach { step ->
                            val prefix = when (step.relation) {
                                "before" -> "Before"
                                "target" -> "Match"
                                else -> "After"
                            }
                            val t = AppSwitchFormatter.formatClockTime(step.timestampMs, step.timezoneId)
                            Text(
                                text = "$prefix · $t · ${step.appLabel}: ${step.summary}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (step.relation == "target") FontWeight.SemiBold else FontWeight.Normal,
                                color = if (step.relation == "target") Woad else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                            )
                        }
                    }
                }
            }
        }
    }
}

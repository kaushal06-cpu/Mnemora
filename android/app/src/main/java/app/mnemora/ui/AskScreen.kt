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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mnemora.browser.MnemoraBrowserActivity
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.AppSwitchFormatter
import app.mnemora.domain.AppSwitchRecord
import app.mnemora.domain.BrowserAndLinkRules
import app.mnemora.domain.CaptureGapRecord
import app.mnemora.domain.ImageAnalysisResult
import app.mnemora.domain.MemoryQueryAnswer
import app.mnemora.domain.MemoryQueryEngine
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
) {
    val context = LocalContext.current
    var voiceNote by remember { mutableStateOf<String?>(null) }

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
                )
                store.saveAskAnswer(ans)
            }
        }
    }

    fun submitQuestion(q: String) {
        val cleaned = q.trim()
        if (cleaned.isBlank()) return
        val ans = MemoryQueryEngine.answer(
            question = cleaned,
            switches = switches,
            items = items,
            gaps = gaps,
            analysesByImageId = analyses,
            previousAnswer = history.firstOrNull(),
        )
        store.saveAskAnswer(ans)
        onDraftChange("")
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = "Ask", style = MaterialTheme.typography.headlineMedium)
                Text(
                    text = "Ask in plain words about apps, reels, photos, or times. Everything stays on your phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f),
                )
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    label = { Text("Ask a question (typed or spoken)") },
                    placeholder = { Text("e.g. What did I open after Telegram?") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submitQuestion(draft) }),
                )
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
                        onClick = {
                            store.runPendingImageAnalysisAsync()
                            voiceNote = "Scanning captured pictures on-device (OCR, labels & colours)…"
                        },
                    ) {
                        Text("Analyze")
                    }
                }
                voiceNote?.let { note ->
                    Text(
                        text = note,
                        style = MaterialTheme.typography.labelSmall,
                        color = Woad,
                    )
                }
            }
        }

        if (history.isEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.onBackground.copy(alpha = 0.24f),
                            RoundedCornerShape(8.dp),
                        )
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("Examples you can try", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    listOf(
                        "What am I doing now?",
                        "Which YouTube Short was I watching at 9 pm?",
                        "What was I doing in Pinterest yesterday?",
                        "Show the image I saw on Instagram this morning",
                        "What did I open after Telegram?",
                        "And after that?",
                    ).forEach { example ->
                        OutlinedButton(
                            onClick = { submitQuestion(example) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(example, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        } else {
            items(history, key = { it.id }) { answer ->
                AnswerCard(
                    store = store,
                    answer = answer,
                    onOpenUrl = { appLabel, url ->
                        app.mnemora.capture.IntentLaunchers.openLink(context, appLabel, url)
                    },
                )
            }
        }
    }
}

@Composable
private fun AnswerCard(
    store: AppSwitchStore,
    answer: MemoryQueryAnswer,
    onOpenUrl: (String?, String) -> Unit,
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
            text = answer.question,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = answer.summary,
            style = MaterialTheme.typography.bodySmall,
            color = if (answer.matches.isEmpty()) Weld else Verdigris,
        )
        Text(
            text = AppSwitchFormatter.formatFullTimestamp(answer.createdAtMs),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
        )
        answer.matches.forEach { match ->
            QueryMatchRow(store = store, match = match, onOpenUrl = { url -> onOpenUrl(match.appLabel, url) })
        }
    }
}

@Composable
private fun QueryMatchRow(
    store: AppSwitchStore,
    match: QueryMatchItem,
    onOpenUrl: (String) -> Unit,
) {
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
                text = match.matchReason,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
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
        if (!match.description.isNullOrBlank()) {
            Text(
                text = match.description,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
            )
        }
        Text(
            text = AppSwitchFormatter.formatFullTimestamp(match.startTimeMs, match.timezoneId),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
        )
        val badge = BrowserAndLinkRules.linkBadgeLabel(match.urlOrDeepLink, match.linkOrigin)
        if (!match.urlOrDeepLink.isNullOrBlank() && BrowserAndLinkRules.isSafeWebUrl(match.urlOrDeepLink)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(onClick = { onOpenUrl(match.urlOrDeepLink) }) {
                    Text("Open ($badge)")
                }
            }
        } else {
            Text(
                text = "link: not available",
                style = MaterialTheme.typography.labelSmall,
                color = Weld,
            )
        }
    }
}

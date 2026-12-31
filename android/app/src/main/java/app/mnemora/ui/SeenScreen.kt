package app.mnemora.ui

import android.graphics.Bitmap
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.AppSwitchFormatter
import app.mnemora.domain.ScreenItemRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SeenScreen(
    store: AppSwitchStore,
    items: List<ScreenItemRecord>,
) {
    var selectedItem by remember { mutableStateOf<ScreenItemRecord?>(null) }

    selectedItem?.let { item ->
        ScreenItemDetailDialog(
            store = store,
            item = item,
            allItems = items,
            onDismiss = { selectedItem = null },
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
                    text = "Seen",
                    style = MaterialTheme.typography.headlineMedium,
                )
                Text(
                    text = "Automatically captured screen items and AES-256-GCM encrypted pictures (${items.size}). Decrypted in memory only when viewed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f),
                )
            }
        }

        if (items.isEmpty()) {
            item {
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
                    Text("No screen items captured yet", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Enable Accessibility (and optionally Notification access for YouTube metadata and Media permission for Gallery matching). Open a YouTube video, Instagram reels, or Pinterest pins — they will appear here automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.8f),
                    )
                }
            }
        } else {
            items(items, key = { it.id }) { item ->
                ScreenItemCard(
                    store = store,
                    item = item,
                    onClick = { selectedItem = item },
                )
            }
        }
    }
}

@Composable
fun ScreenItemCard(
    store: AppSwitchStore,
    item: ScreenItemRecord,
    onClick: () -> Unit,
) {
    val dur = item.durationMs()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
            .clickable { onClick() }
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
                text = "${item.appLabel} · ${item.contentType}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = Woad,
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
        Text(
            text = AppSwitchFormatter.formatFullTimestamp(item.startTimeMs, item.timezoneId),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
        )
        Text(
            text = formatLinkStatus(item),
            style = MaterialTheme.typography.labelSmall,
            color = if (item.linkOrigin == "not_captured" || item.urlOrDeepLink.isNullOrBlank()) {
                Weld
            } else {
                Verdigris
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun EncryptedSnapshotImage(
    store: AppSwitchStore,
    encryptedPath: String,
    modifier: Modifier = Modifier,
) {
    val bitmap by produceState<Bitmap?>(initialValue = null, key1 = encryptedPath) {
        value = withContext(Dispatchers.IO) {
            store.decodeSnapshot(encryptedPath)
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
    onDismiss: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val dur = item.durationMs()
    var lookupStatus by remember(item.id) { mutableStateOf<String?>(null) }
    var lookingUp by remember(item.id) { mutableStateOf(false) }
    var topThree by remember(item.id) {
        mutableStateOf(app.mnemora.browser.YouTubeLookupClient.getSavedCandidates(store, item.id))
    }
    var showSeenBefore by remember(item.id) { mutableStateOf(false) }
    val seenBeforeMatches = remember(item.id, allItems) {
        app.mnemora.domain.Phase6Insights.seenBefore(item, allItems)
    }

    val openAccountUrl = remember(item.appLabel, item.accountOrChannel) {
        app.mnemora.domain.BrowserAndLinkRules.buildOpenAccountUrl(item.appLabel, item.accountOrChannel)
    }
    val searchQueryText = item.title ?: item.caption ?: item.accountOrChannel
    val searchUrl = remember(item.appLabel, searchQueryText) {
        app.mnemora.domain.BrowserAndLinkRules.buildSearchUrl(item.appLabel, searchQueryText)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("${item.appLabel} · ${item.contentType}")
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val snapPath = item.encryptedSnapshotPath
                if (!snapPath.isNullOrBlank()) {
                    EncryptedSnapshotImage(
                        store = store,
                        encryptedPath = snapPath,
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
                ItemDetailField("Item title", item.title.orEmpty())
                ItemDetailField("Account / channel", item.accountOrChannel.orEmpty())
                ItemDetailField("Caption", item.caption.orEmpty())
                ItemDetailField("Search words", item.searchWords.orEmpty())
                ItemDetailField("Folder", item.folder.orEmpty())
                ItemDetailField("File name", item.fileName.orEmpty())
                ItemDetailField("Link", item.urlOrDeepLink.orEmpty())
                ItemDetailField("How link obtained", formatLinkOriginLabel(item.linkOrigin))
                ItemDetailField(
                    "Video length",
                    item.mediaDurationMs?.let { AppSwitchFormatter.formatDuration(it) }.orEmpty(),
                )
                ItemDetailField(
                    "Playback position",
                    item.mediaPositionMs?.let { AppSwitchFormatter.formatDuration(it) }.orEmpty(),
                )
                ItemDetailField("Start time", AppSwitchFormatter.formatFullTimestamp(item.startTimeMs, item.timezoneId))
                ItemDetailField(
                    "End time",
                    item.endTimeMs?.let { AppSwitchFormatter.formatFullTimestamp(it, item.timezoneId) }.orEmpty(),
                )
                ItemDetailField("Duration", dur?.let { AppSwitchFormatter.formatDuration(it) }.orEmpty())
                ItemDetailField("View flag", if (item.skimmed) "skimmed (< 3 s)" else "")
                ItemDetailField("Time zone", item.timezoneId)
                ItemDetailField("Captured by", item.sourceOrigin)

                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f))

                if (!item.urlOrDeepLink.isNullOrBlank() &&
                    app.mnemora.domain.BrowserAndLinkRules.isSafeWebUrl(item.urlOrDeepLink)
                ) {
                    OutlinedButton(
                        onClick = { app.mnemora.browser.MnemoraBrowserActivity.open(context, item.urlOrDeepLink) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            if (item.linkOrigin == "youtube_search") "Open (matched by search)"
                            else "Open in Mnemora Browser",
                        )
                    }
                }

                if (item.appLabel == "YouTube" && item.urlOrDeepLink.isNullOrBlank() && !item.title.isNullOrBlank()) {
                    OutlinedButton(
                        enabled = !lookingUp,
                        onClick = {
                            lookingUp = true
                            lookupStatus = "Searching YouTube Data API…"
                            Thread {
                                val res = app.mnemora.browser.YouTubeLookupClient.lookupAndSave(
                                    store = store,
                                    itemId = item.id,
                                    title = item.title,
                                    channel = item.accountOrChannel,
                                    targetDurationMs = item.mediaDurationMs,
                                )
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    lookingUp = false
                                    lookupStatus = when (res) {
                                        is app.mnemora.browser.YouTubeLookupResult.Matched -> {
                                            topThree = emptyList()
                                            "matched${if (res.fromCache) " · cached" else ""}: ${res.url}"
                                        }
                                        is app.mnemora.browser.YouTubeLookupResult.UncertainTopThree -> {
                                            topThree = res.candidates
                                            "Unsure — pick from the top ${res.candidates.size} matches below."
                                        }
                                        is app.mnemora.browser.YouTubeLookupResult.NotConfigured -> res.message
                                        is app.mnemora.browser.YouTubeLookupResult.NotFound -> res.message
                                        is app.mnemora.browser.YouTubeLookupResult.Failed -> res.message
                                    }
                                }
                            }.start()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (lookingUp) "Searching…" else "Find YouTube link by search")
                    }
                }

                if (topThree.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f), RoundedCornerShape(6.dp))
                            .border(1.dp, Weld.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Possible YouTube matches (tap to attach)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Weld,
                        )
                        topThree.forEachIndexed { idx, match ->
                            OutlinedButton(
                                onClick = {
                                    app.mnemora.browser.YouTubeLookupClient.selectCandidate(store, item.id, match)
                                    topThree = emptyList()
                                    lookupStatus = "Attached matched link: ${match.candidate.url}"
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                val durText = match.candidate.durationMs?.let {
                                    " · ${AppSwitchFormatter.formatDuration(it)}"
                                }.orEmpty()
                                Text(
                                    text = "${idx + 1}. ${match.candidate.title} (${match.candidate.channelTitle}$durText)",
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }

                if (openAccountUrl != null) {
                    OutlinedButton(
                        onClick = {
                            val intent = android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(openAccountUrl),
                            ).apply { addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK) }
                            runCatching { context.startActivity(intent) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Open account")
                    }
                }

                if (searchUrl != null) {
                    OutlinedButton(
                        onClick = {
                            val intent = android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(searchUrl),
                            ).apply { addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK) }
                            runCatching { context.startActivity(intent) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Search in app")
                    }
                }

                lookupStatus?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = Woad,
                    )
                }

                Text(
                    text = "On-screen text is stored strictly as data. Empty fields stay empty.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                )
            }
        },
        confirmButton = {
            OutlinedButton(onClick = onDismiss) {
                Text("Close")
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
    val badge = app.mnemora.domain.BrowserAndLinkRules.linkBadgeLabel(url, item.linkOrigin)
    return if (url.isNullOrBlank() || badge == "not available") {
        "link: not available"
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
    "youtube_search" -> "matched (YouTube API search)"
    "mediastore" -> "exact (MediaStore URI)"
    "not_captured" -> "not available"
    else -> origin.orEmpty()
}

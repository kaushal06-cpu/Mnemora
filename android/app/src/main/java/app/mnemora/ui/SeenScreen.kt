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
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mnemora.capture.IntentLaunchers
import app.mnemora.capture.PermissionHelpers
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.AppSwitchFormatter
import app.mnemora.domain.BrowserAndLinkRules
import app.mnemora.domain.CapturedNotificationRecord
import app.mnemora.domain.NotificationCaptureRules
import app.mnemora.domain.ScreenItemRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class SeenSection { ITEMS, NOTIFICATIONS }

@Composable
fun SeenScreen(
    store: AppSwitchStore,
    items: List<ScreenItemRecord>,
    notifications: List<CapturedNotificationRecord> = emptyList(),
    notificationListenerEnabled: Boolean = true,
) {
    val context = LocalContext.current
    var section by remember { mutableStateOf(SeenSection.ITEMS) }
    var selectedItem by remember { mutableStateOf<ScreenItemRecord?>(null) }
    var selectedNotification by remember { mutableStateOf<CapturedNotificationRecord?>(null) }
    var notificationQuery by remember { mutableStateOf("") }

    selectedItem?.let { item ->
        ScreenItemDetailDialog(
            store = store,
            item = item,
            allItems = items,
            onDismiss = { selectedItem = null },
        )
    }

    selectedNotification?.let { notif ->
        NotificationDetailDialog(
            notification = notif,
            onDelete = {
                store.deleteNotification(notif.id)
                selectedNotification = null
            },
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

    val filteredNotifications = remember(notifications, notificationQuery) {
        NotificationCaptureRules.filterNotifications(notifications, notificationQuery)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "seen-header", contentType = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Seen",
                    style = MaterialTheme.typography.headlineMedium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (section == SeenSection.ITEMS) {
                        Button(onClick = { section = SeenSection.ITEMS }, modifier = Modifier.weight(1f)) {
                            Text("Items (${visibleItems.size})", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(onClick = { section = SeenSection.NOTIFICATIONS }, modifier = Modifier.weight(1f)) {
                            Text("Alerts (${notifications.size})", maxLines = 1, softWrap = false)
                        }
                    } else {
                        OutlinedButton(onClick = { section = SeenSection.ITEMS }, modifier = Modifier.weight(1f)) {
                            Text("Items (${visibleItems.size})", maxLines = 1, softWrap = false)
                        }
                        Button(onClick = { section = SeenSection.NOTIFICATIONS }, modifier = Modifier.weight(1f)) {
                            Text("Alerts (${notifications.size})", maxLines = 1, softWrap = false)
                        }
                    }
                }
                Text(
                    text = if (section == SeenSection.ITEMS) {
                        "Videos, reels, posts, stories, ads, chats, and photos saved automatically. Tap any card to open or search the exact content."
                    } else {
                        "Incoming notifications saved locally with exact app, sender, text, conversation, channel, and time. OTP/verification codes are hidden automatically."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.78f),
                )
            }
        }

        if (section == SeenSection.ITEMS) {
            if (visibleItems.isEmpty()) {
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
                        Text("No screen items captured yet", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Turn on Accessibility (and optional Notification access for YouTube info + Media access for Gallery). Open a video, reel, post, or photo and it will appear here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.8f),
                        )
                    }
                }
            } else {
                items(
                    items = visibleItems,
                    key = { it.id },
                    contentType = { "screen_item" },
                ) { item ->
                    ScreenItemCard(
                        store = store,
                        item = item,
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
            .clickable { onClick() }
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
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val copyPayload = remember(notification) {
        NotificationCaptureRules.formatNotificationDetails(notification)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${notification.appLabel} notification") },
        text = {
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
                OutlinedButton(
                    onClick = onDelete,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Delete this notification", color = Madder)
                }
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
fun ScreenItemCard(
    store: AppSwitchStore,
    item: ScreenItemRecord,
    onClick: () -> Unit,
) {
    val dur = item.durationMs()
    val formattedTime = remember(item.startTimeMs, item.timezoneId) {
        AppSwitchFormatter.formatFullTimestamp(item.startTimeMs, item.timezoneId)
    }
    val linkStatus = remember(item.urlOrDeepLink, item.linkOrigin) {
        formatLinkStatus(item)
    }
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
        Text(
            text = formattedTime,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = linkStatus,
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
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val dur = item.durationMs()
    var showSeenBefore by remember(item.id) { mutableStateOf(false) }
    val seenBeforeMatches = remember(item.id, allItems) {
        app.mnemora.domain.Phase6Insights.seenBefore(item, allItems)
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
    val searchUrl = remember(item.appLabel, exactQueryText) {
        BrowserAndLinkRules.buildSearchUrl(item.appLabel, exactQueryText)
    }
    val findLabel = remember(item.appLabel, item.contentType) {
        BrowserAndLinkRules.findActionLabel(item.appLabel, item.contentType)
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
                ItemDetailField("Item title", item.title.orEmpty())
                ItemDetailField("Account / channel / chat", item.accountOrChannel.orEmpty())
                ItemDetailField("Caption / snippet", item.caption.orEmpty())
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
                    BrowserAndLinkRules.isSafeWebUrl(item.urlOrDeepLink)
                ) {
                    Button(
                        onClick = {
                            IntentLaunchers.openLink(
                                context = context,
                                appLabel = item.appLabel,
                                url = item.urlOrDeepLink,
                                packageName = item.packageName,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            when (item.linkOrigin) {
                                "youtube_search" -> "Open matched video in ${item.appLabel}"
                                "profile_handle" -> if (item.contentType == "story") {
                                    "Open story in ${item.appLabel}"
                                } else {
                                    "Open profile in ${item.appLabel}"
                                }
                                else -> "Open exact link in ${item.appLabel}"
                            },
                        )
                    }
                }

                if (openAccountUrl != null && openAccountUrl != item.urlOrDeepLink) {
                    OutlinedButton(
                        onClick = {
                            IntentLaunchers.openLink(
                                context = context,
                                appLabel = item.appLabel,
                                url = openAccountUrl,
                                packageName = item.packageName,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            when {
                                item.appLabel == "Instagram" && item.contentType == "story" -> "Open ${item.accountOrChannel} story"
                                item.appLabel == "YouTube" -> "Open channel ${item.accountOrChannel}"
                                else -> "Open ${item.accountOrChannel ?: "account"} in ${item.appLabel}"
                            },
                        )
                    }
                }

                if (!exactQueryText.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = {
                            IntentLaunchers.searchInApp(
                                context = context,
                                appLabel = item.appLabel,
                                query = exactQueryText,
                                fallbackUrl = searchUrl,
                                packageName = item.packageName,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(findLabel)
                    }
                    OutlinedButton(
                        onClick = {
                            IntentLaunchers.copyToClipboard(
                                context = context,
                                label = "Mnemora captured text",
                                text = exactQueryText,
                                toastMessage = "Copied: ${exactQueryText.take(40)}",
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Copy exact text")
                    }
                }

                OutlinedButton(
                    onClick = {
                        IntentLaunchers.openApp(
                            context = context,
                            packageName = item.packageName,
                            appLabel = item.appLabel,
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Open ${item.appLabel}")
                }

                Text(
                    text = "Only verified saved links open directly. When an app does not share its internal post/video ID, Mnemora searches using the exact captured title, channel, author, or chat name instead of guessing a link.",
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
    else -> origin.orEmpty()
}

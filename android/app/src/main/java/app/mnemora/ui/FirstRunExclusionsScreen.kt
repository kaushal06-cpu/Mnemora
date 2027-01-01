package app.mnemora.ui

import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mnemora.capture.AppAdapterRegistry
import app.mnemora.data.AppSwitchStore

data class InstalledAppChoice(
    val packageName: String,
    val label: String,
    val alwaysExcluded: Boolean,
)

/**
 * First-run privacy gate shown BEFORE any automatic capture begins.
 * Uses a Scaffold with a pinned bottomBar strictly inside safeDrawingPadding() + imePadding()
 * so the Save button is always reachable and never hidden by SelectionContainer or system bars.
 */
@Composable
fun FirstRunExclusionsScreen(
    store: AppSwitchStore,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val installedApps = remember(context) { loadInstalledApps(context) }
    var search by remember { mutableStateOf("") }
    var selected by remember {
        mutableStateOf(
            store.getUserExcludedPackages() +
                installedApps.filter { it.alwaysExcluded }.map { it.packageName }
        )
    }

    val filtered = remember(installedApps, search) {
        val q = search.trim().lowercase()
        if (q.isEmpty()) installedApps
        else installedApps.filter {
            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .imePadding(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Button(
                        onClick = {
                            val userOnly = selected - installedApps
                                .filter { it.alwaysExcluded }
                                .map { it.packageName.lowercase() }
                                .toSet()
                            store.completeFirstRunExclusions(userOnly)
                            onDone()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        val extraCount = selected.count { pkg ->
                            installedApps.none { it.alwaysExcluded && it.packageName.equals(pkg, ignoreCase = true) }
                        }
                        Text(
                            if (extraCount > 0) "Save exclusions ($extraCount extra) & start"
                            else "Save & start recording"
                        )
                    }
                }
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MnemoraSelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            FingerKnotLogo(size = 32.dp)
                            Text(
                                text = "Choose apps to exclude",
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                        Text(
                            text = "No capture starts until you finish this step. PhonePe, Google Pay, SBI YONO, banking, wallet, UPI, and authenticator apps are always excluded.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.8f),
                        )
                    }
                }

                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Search installed apps") },
                    singleLine = true,
                )

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(filtered, key = { it.packageName }) { app ->
                        val checked = app.alwaysExcluded || app.packageName.lowercase() in selected
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                .border(
                                    1.dp,
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f),
                                    RoundedCornerShape(8.dp),
                                )
                                .clickable(enabled = !app.alwaysExcluded) {
                                    val key = app.packageName.lowercase()
                                    selected = if (key in selected) selected - key else selected + key
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Checkbox(
                                checked = checked,
                                enabled = !app.alwaysExcluded,
                                onCheckedChange = {
                                    if (!app.alwaysExcluded) {
                                        val key = app.packageName.lowercase()
                                        selected = if (it) selected + key else selected - key
                                    }
                                },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = app.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = app.packageName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (app.alwaysExcluded) {
                                Text(
                                    text = "Always excluded",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Verdigris,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun loadInstalledApps(context: android.content.Context): List<InstalledAppChoice> {
    val pm = context.packageManager
    val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
    }
    val matches = try {
        pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0))
    } catch (_: NoSuchMethodError) {
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(launcherIntent, 0)
    } catch (_: Throwable) {
        emptyList()
    }

    return matches
        .mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == context.packageName) return@mapNotNull null
            val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg).ifBlank { pkg }
            InstalledAppChoice(
                packageName = pkg,
                label = label,
                alwaysExcluded = AppAdapterRegistry.isAlwaysExcludedPackage(pkg),
            )
        }
        .distinctBy { it.packageName }
        .sortedWith(compareByDescending<InstalledAppChoice> { it.alwaysExcluded }.thenBy { it.label.lowercase() })
}

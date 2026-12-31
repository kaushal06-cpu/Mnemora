package app.mnemora.ui

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.StateFlow

enum class LoomTab(val label: String) {
    TODAY("Today"),
    ASK("Ask"),
    PHOTOS("Photos"),
    THREADS("Threads"),
    LOOSE_ENDS("Loose ends"),
    SETTINGS("Settings"),
}

/**
 * State persisted via SavedStateHandle so rotating, changing tabs, or process death
 * never drops typed questions, active tab, or filters.
 */
class MnemoraViewModel(private val savedState: SavedStateHandle) : ViewModel() {
    val activeTab: StateFlow<String> = savedState.getStateFlow("active_tab", LoomTab.TODAY.name)
    val askDraft: StateFlow<String> = savedState.getStateFlow("ask_draft", "")

    fun selectTab(tab: LoomTab) {
        savedState["active_tab"] = tab.name
    }

    fun updateAskDraft(text: String) {
        savedState["ask_draft"] = text
    }
}

@Composable
fun MnemoraApp(vm: MnemoraViewModel = viewModel()) {
    val context = LocalContext.current
    val tabName by vm.activeTab.collectAsStateCompat()
    val askDraft by vm.askDraft.collectAsStateCompat()
    val currentTab = runCatching { LoomTab.valueOf(tabName) }.getOrDefault(LoomTab.TODAY)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                listOf(LoomTab.TODAY, LoomTab.ASK, LoomTab.PHOTOS, LoomTab.THREADS, LoomTab.SETTINGS).forEach { tab ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { vm.selectTab(tab) },
                        icon = { Text(tab.label.take(1)) },
                        label = { Text(tab.label) },
                    )
                }
            }
        }
    ) { padding ->
        Surface(
            modifier = Modifier.fillMaxSize().padding(padding).padding(20.dp),
            color = MaterialTheme.colorScheme.background,
        ) {
            when (currentTab) {
                LoomTab.TODAY -> EmptyFirstRunScreen(context)
                LoomTab.ASK -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Ask", style = MaterialTheme.typography.headlineMedium)
                    OutlinedTextField(
                        value = askDraft,
                        onValueChange = vm::updateAskDraft,
                        label = { Text("Ask about what really happened on your phone") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "No records stored yet. Questions only search real events recorded after permissions are granted.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(currentTab.label, style = MaterialTheme.typography.headlineMedium)
                    Text("Empty — no demo or sample data is ever loaded.")
                }
            }
        }
    }
}

@Composable
private fun EmptyFirstRunScreen(context: Context) {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val batteryExempt = pm?.isIgnoringBatteryOptimizations(context.packageName) == true

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Today's cloth is empty", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Mnemora holds no sample data. Turn on the Android permissions below to start weaving real activity on your phone.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Button(onClick = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) {
            Text("Open Usage access settings")
        }
        Button(onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
            Text("Open Accessibility settings")
        }
        Button(onClick = { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }) {
            Text(if (batteryExempt) "Battery exemption active" else "Disable battery limits")
        }
    }
}

@Composable
private fun <T> StateFlow<T>.collectAsStateCompat(): androidx.compose.runtime.State<T> =
    this.collectAsState()

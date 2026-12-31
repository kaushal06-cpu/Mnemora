package app.mnemora

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import app.mnemora.ui.LoomTheme
import app.mnemora.ui.MnemoraApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            LoomTheme {
                MnemoraApp()
            }
        }
    }
}

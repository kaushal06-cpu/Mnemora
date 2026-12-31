package app.mnemora.capture

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.BrowserAndLinkRules

/**
 * Optional Share > Mnemora receiver strictly for attaching an exact Instagram or Pinterest URL
 * to an already-captured recent item. Never creates a manual memory entry.
 */
class AttachLinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            val parsed = BrowserAndLinkRules.extractShareableSocialUrl(sharedText)
            if (parsed == null) {
                Toast.makeText(
                    this,
                    "Mnemora only attaches shared Instagram or Pinterest links to captured items.",
                    Toast.LENGTH_LONG,
                ).show()
            } else {
                val (url, appLabel) = parsed
                val store = AppSwitchStore.get(this)
                val attached = store.attachExactLinkToRecentItem(url, appLabel)
                val message = if (attached) {
                    "Attached exact $appLabel link to your recent captured item."
                } else {
                    "No recent $appLabel item found to attach this link to. Nothing created."
                }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }
        }
        finish()
    }
}

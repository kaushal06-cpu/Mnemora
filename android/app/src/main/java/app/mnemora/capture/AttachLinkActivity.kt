package app.mnemora.capture

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.BrowserAndLinkRules

/**
 * Optional Share > Mnemora receiver strictly for attaching an exact URL from
 * YouTube, Instagram, Facebook, LinkedIn, Pinterest, Reddit, X, Threads, TikTok, or Spotify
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
                    "Share a link from YouTube, Instagram, Facebook, LinkedIn, Pinterest, Reddit, X, Threads, TikTok, or Spotify to attach it.",
                    Toast.LENGTH_LONG,
                ).show()
            } else {
                val (url, appLabel) = parsed
                val store = AppSwitchStore.get(this)
                val attached = store.attachExactLinkToRecentItem(url, appLabel, windowMs = 2 * 60 * 60_000L)
                val message = if (attached) {
                    "Attached exact $appLabel link to your recent captured item."
                } else {
                    "No recent $appLabel item found in the last 2 hours to attach this link to. Nothing created."
                }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }
        }
        finish()
    }
}

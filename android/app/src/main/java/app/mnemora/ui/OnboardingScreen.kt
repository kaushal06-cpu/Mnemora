package app.mnemora.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

private data class OnboardingPage(val title: String, val body: String, val bullets: List<String> = emptyList())

private val ONBOARDING_PAGES = listOf(
    OnboardingPage(
        title = "Mnemora is your own memory",
        body = "It quietly keeps track of what you did on your phone, so later you can ask it things like \"what was I reading on Pinterest yesterday at 4pm?\" and get the real answer - with the real time.",
    ),
    OnboardingPage(
        title = "What it records",
        body = "All automatic. Nothing is ever typed in by hand.",
        bullets = listOf(
            "Every app you open, in order, with start and end times",
            "Videos, reels, pins, posts, images and pages you view, with a picture and exact time",
            "A small, visible notification stays on screen the entire time recording is active - it cannot be hidden",
        ),
    ),
    OnboardingPage(
        title = "What it never records",
        body = "These are excluded automatically and cannot be turned on:",
        bullets = listOf(
            "Banking, payment, UPI and wallet apps",
            "Password managers and authenticator apps",
            "Anything while the phone is locked",
        ),
    ),
    OnboardingPage(
        title = "Around the app",
        body = "Six tabs, each answering a different question:",
        bullets = listOf(
            "Today — everything recorded today, newest first",
            "Flow — the order you moved between apps, with jump-to-time",
            "Seen — every captured picture, video, post, reel, and story",
            "Ask — ask what you were doing in plain words (including \"what am I doing now?\")",
            "Recap — unfinished items, moments, daily and weekly recaps",
            "Settings — light/dark theme, pause/resume, privacy, backup, and permissions",
        ),
    ),
)

/**
 * Shown once, before the excluded-apps picker, so recording never starts as a surprise.
 */
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    var pageIndex by remember { mutableIntStateOf(0) }
    val page = ONBOARDING_PAGES[pageIndex]
    val isLast = pageIndex == ONBOARDING_PAGES.lastIndex

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Spacer(modifier = Modifier.height(8.dp))
                FingerKnotLogo(size = 40.dp)
                Text(
                    text = page.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = page.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f),
                )
                page.bullets.forEach { bullet ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("•", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                        Text(
                            text = bullet,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f),
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    ONBOARDING_PAGES.indices.forEach { i ->
                        val active = i == pageIndex
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .height(8.dp)
                                .width(if (active) 20.dp else 8.dp)
                                .clip(CircleShape)
                                .background(if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground.copy(alpha = 0.25f)),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!isLast) {
                        OutlinedButton(onClick = onDone) {
                            Text("Skip")
                        }
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }
                    Button(onClick = {
                        if (isLast) onDone() else pageIndex++
                    }) {
                        Text(if (isLast) "Get started" else "Next")
                    }
                }
            }
        }
    }
}

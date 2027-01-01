package app.mnemora.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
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
 * Uses a Scaffold with pinned topBar (Logo + Skip) and bottomBar (Dots + Back/Next/Get started)
 * strictly inside safeDrawingPadding() so navigation controls are ALWAYS visible and never
 * overlap the system status bar or 3-button / gesture navigation bar.
 */
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    var pageIndex by remember { mutableIntStateOf(0) }
    val safeIndex = pageIndex.coerceIn(0, ONBOARDING_PAGES.lastIndex)
    val isLast = safeIndex == ONBOARDING_PAGES.lastIndex
    val haptics = LocalHapticFeedback.current

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FingerKnotLogo(size = 42.dp)
                    if (!isLast) {
                        TextButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onDone()
                            },
                        ) {
                            Text("Skip")
                        }
                    }
                }
            },
            bottomBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ONBOARDING_PAGES.indices.forEach { i ->
                            val active = i == safeIndex
                            val dotWidth by animateDpAsState(
                                targetValue = if (active) 22.dp else 8.dp,
                                animationSpec = tween(200),
                                label = "onboarding-dot",
                            )
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 4.dp)
                                    .height(8.dp)
                                    .width(dotWidth)
                                    .clip(CircleShape)
                                    .background(
                                        if (active) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onBackground.copy(alpha = 0.25f),
                                    ),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (safeIndex > 0) {
                            OutlinedButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    pageIndex = (safeIndex - 1).coerceAtLeast(0)
                                },
                            ) {
                                Text("Back")
                            }
                        } else {
                            Spacer(modifier = Modifier.width(1.dp))
                        }
                        Button(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (isLast) onDone() else pageIndex = (safeIndex + 1).coerceAtMost(ONBOARDING_PAGES.lastIndex)
                            },
                        ) {
                            Text(if (isLast) "Get started" else "Next")
                        }
                    }
                }
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                AnimatedContent(
                    targetState = safeIndex,
                    transitionSpec = {
                        val dir = if (targetState > initialState) 1 else -1
                        (slideInHorizontally(tween(220)) { it / 4 * dir } + fadeIn(tween(200))) togetherWith
                            (slideOutHorizontally(tween(220)) { -it / 4 * dir } + fadeOut(tween(180)))
                    },
                    label = "onboarding-page",
                ) { idx ->
                    val page = ONBOARDING_PAGES[idx]
                    // Wrap ONLY the static text block so selection can never affect Scaffold measurement and clears on Cancel.
                    MnemoraSelectionContainer {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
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
                                    Text(
                                        "•",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = bullet,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f),
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

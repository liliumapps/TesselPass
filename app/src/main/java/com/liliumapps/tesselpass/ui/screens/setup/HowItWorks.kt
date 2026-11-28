package com.liliumapps.tesselpass.ui.screens.setup

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.ui.design.IntroIllustration
import com.liliumapps.tesselpass.ui.design.PrimaryButton
import com.liliumapps.tesselpass.ui.design.QpTopBar
import com.liliumapps.tesselpass.ui.design.rememberAnimationsOff
import com.liliumapps.tesselpass.ui.theme.ext
import kotlinx.coroutines.launch

/**
 * "How Tessel Pass works" before the welcome screen on a fresh install: four cards to swipe
 * through (a moving picture, a title, a sentence or two), dots, Skip, and Next / "Get started".
 * Finishing or skipping calls [onDone].
 */
@Composable
fun HowItWorksIntro(onDone: () -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        IntroPages(onDone = onDone, finishLabel = stringResource(R.string.intro_get_started), onSkip = onDone)
    }
}

/** Settings › How Tessel Pass works: the same cards under a top bar, ending with Done. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HowItWorksScreen(onBack: () -> Unit) {
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = { QpTopBar(title = stringResource(R.string.how_it_works), onBack = onBack) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().navigationBarsPadding()) {
            IntroPages(onDone = onBack, finishLabel = stringResource(R.string.action_done), onSkip = null)
        }
    }
}

@Composable
private fun IntroPages(onDone: () -> Unit, finishLabel: String, onSkip: (() -> Unit)?) {
    val cards = IntroCard.entries
    val pager = rememberPagerState { cards.size }
    val scope = rememberCoroutineScope()
    val still = rememberAnimationsOff()
    val page = pager.currentPage
    val last = IntroCard.isLast(page)

    Box(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp)) {
        if (onSkip != null && !last) {
            TextButton(onClick = onSkip, modifier = Modifier.align(Alignment.CenterEnd)) {
                Text(stringResource(R.string.intro_skip), color = MaterialTheme.ext.textMed)
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { index ->
            val card = cards[index]
            Column(
                Modifier.fillMaxSize().padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                IntroIllustration(card.art, Modifier.size(200.dp), playing = pager.settledPage == index)
                Spacer(Modifier.height(36.dp))
                Text(
                    stringResource(card.title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.ext.textHigh,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(card.body),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.ext.textMed,
                    textAlign = TextAlign.Center,
                )
            }
        }
        Dots(count = cards.size, current = page, modifier = Modifier.align(Alignment.CenterHorizontally))
        Spacer(Modifier.height(24.dp))
        PrimaryButton(
            text = if (last) finishLabel else stringResource(R.string.intro_next),
            onClick = {
                if (last) {
                    onDone()
                } else {
                    scope.launch { if (still) pager.scrollToPage(page + 1) else pager.animateScrollToPage(page + 1) }
                }
            },
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Spacer(Modifier.height(24.dp))
    }
}

/** Which card is shown: a dot per card, the current one longer and in the accent. */
@Composable
private fun Dots(count: Int, current: Int, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.intro_page_of, current + 1, count)
    Row(modifier.semantics { contentDescription = description }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(count) { i ->
            val on = i == current
            val width by animateDpAsState(if (on) 22.dp else 8.dp, label = "dot")
            val color by animateColorAsState(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, label = "dot")
            Box(Modifier.height(8.dp).width(width).clip(CircleShape).background(color))
        }
    }
}

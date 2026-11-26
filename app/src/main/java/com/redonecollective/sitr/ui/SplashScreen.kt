package com.redonecollective.sitr.ui

import android.app.Activity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.redonecollective.sitr.R
import kotlinx.coroutines.delay

/** Timing and colour for the opening Red One Collective splash. */
internal object Splash {
    /** The logo is olive and red, drawn for a light background. */
    val BACKGROUND = Color(0xFFFFFFFF)
    const val FADE_IN_MS = 350
    const val HOLD_MS = 1_200L
    const val FADE_OUT_MS = 250
    const val CONTENT_DESCRIPTION = "Red One Collective"
}

/**
 * Shows the Red One Collective logo once when the app opens, then calls
 * [onDone]. A tap skips it. Only on screen; never in reports or exports.
 */
@Composable
fun SplashScreen(onDone: () -> Unit) {
    val finish by rememberUpdatedState(onDone)
    val fade = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        fade.animateTo(1f, tween(Splash.FADE_IN_MS))
        delay(Splash.HOLD_MS)
        fade.animateTo(0f, tween(Splash.FADE_OUT_MS))
        finish()
    }

    // Dark status and navigation bar icons while the background is white.
    val view = LocalView.current
    if (!view.isInEditMode) {
        DisposableEffect(Unit) {
            val window = (view.context as? Activity)?.window
            val bars = window?.let { WindowCompat.getInsetsController(it, view) }
            val oldStatus = bars?.isAppearanceLightStatusBars
            val oldNav = bars?.isAppearanceLightNavigationBars
            bars?.isAppearanceLightStatusBars = true
            bars?.isAppearanceLightNavigationBars = true
            onDispose {
                if (oldStatus != null) bars?.isAppearanceLightStatusBars = oldStatus
                if (oldNav != null) bars?.isAppearanceLightNavigationBars = oldNav
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Splash.BACKGROUND)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { finish() },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.roc_logo),
            contentDescription = Splash.CONTENT_DESCRIPTION,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth(0.72f)
                .alpha(fade.value),
        )
    }
}

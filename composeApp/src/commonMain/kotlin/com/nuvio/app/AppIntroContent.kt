package com.nuvio.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.player.Stereo3d
import com.nuvio.app.features.settings.AppBrandWordmark
import com.nuvio.app.features.settings.AppIconOption
import com.nuvio.app.features.settings.AppIconRepository
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.app_logo_wordmark
import org.jetbrains.compose.resources.imageResource
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val AppIntroMinDurationMs = 1300L
internal const val AppLaunchIntroMaxDurationMs = 5000L
internal const val QuestCinemaIntroHoldMs = 3250L
internal const val QuestCinemaIntroFadeMs = 750

@Composable
internal fun AppIntroContent(
    modifier: Modifier = Modifier,
    playIntro: Boolean = false,
    onIntroFinished: () -> Unit = {},
) {
    if (playIntro) {
        LaunchIntroContent(modifier = modifier, onIntroFinished = onIntroFinished)
        return
    }
    val wordmarkAlpha = remember { Animatable(0f) }
    val wordmarkScale = remember { Animatable(0.55f) }
    val glowAlpha = remember { Animatable(0f) }

    val driftAngle by rememberInfiniteTransition(label = "intro_glow_drift").animateFloat(
        initialValue = 0f,
        targetValue = (2 * kotlin.math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "intro_glow_drift_angle",
    )
    val density = LocalDensity.current
    val driftRadiusPx = with(density) { 36.dp.toPx() }

    LaunchedEffect(Unit) {
        launch {
            glowAlpha.animateTo(1f, tween(durationMillis = 600, easing = FastOutSlowInEasing))
        }
        launch {
            wordmarkAlpha.animateTo(1f, tween(durationMillis = 350, easing = FastOutSlowInEasing))
        }
        wordmarkScale.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = 120f,
            ),
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.nuvio.colors.background),
        contentAlignment = Alignment.Center,
    ) {
        val accent = MaterialTheme.nuvio.colors.accent
        Box(
            modifier = Modifier
                .size(190.dp)
                .graphicsLayer {
                    alpha = glowAlpha.value
                    translationX = cos(driftAngle) * driftRadiusPx
                    translationY = sin(driftAngle) * driftRadiusPx * 0.6f
                }
                .background(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to accent.copy(alpha = 0.28f),
                            0.35f to accent.copy(alpha = 0.14f),
                            0.7f to accent.copy(alpha = 0.03f),
                            1.0f to Color.Transparent,
                        ),
                    ),
                ),
        )
        AppBrandWordmark(
            modifier = Modifier
                .height(52.dp)
                .graphicsLayer {
                    alpha = wordmarkAlpha.value
                    scaleX = wordmarkScale.value
                    scaleY = wordmarkScale.value
                },
        )
    }
}

@Composable
private fun LaunchIntroContent(modifier: Modifier, onIntroFinished: () -> Unit) {
    val iconState by remember {
        AppIconRepository.ensureLoaded()
        AppIconRepository.state
    }.collectAsStateWithLifecycle()
    val launchIcon = if (isIos) AppIconOption.ORIGINAL else iconState.selected
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.nuvio.colors.background),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalLaunchIcon provides launchIcon) {
            LaunchAnimation(onFinished = onIntroFinished)
        }
    }
}

/**
 * Cold-start cinema entrance animation for Meta Quest ("Ícone → Wordmark"):
 * deep dark background with a subtle cyan/violet halo (50% strength), Play+VR icon popping in at
 * center and gliding left while revealing the `nuvio` wordmark, synchronized with the room house
 * lights rising from 0% to 80% over 1.0s before crossfading (0.75s) into the live app at 4.0s.
 */
@Composable
internal fun QuestCinemaIntroContent(modifier: Modifier = Modifier) {
    val wordmarkBitmap = imageResource(Res.drawable.app_logo_wordmark)
    var elapsedSec by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        Stereo3d.cinema?.onAppIntroStarted()
        val startNs = withFrameNanos { it }
        while (true) {
            val nowNs = withFrameNanos { it }
            elapsedSec = ((nowNs - startNs) / 1_000_000_000f).coerceAtLeast(0f)
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF04060A)),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val t = elapsedSec

        // 1. Ambient cyan + violet halo (haloStrength = 0.50)
        val haloIn = introSmoothstep(0.15f, 1.30f, t)
        val haloPulse = 1f + 0.05f * sin(t * 2.2f)
        val haloA = 0.50f * haloIn
        if (haloA > 0.005f) {
            val cyanCenter = Offset(w * 0.42f, h * 0.48f)
            val cyanRadius = (w * 0.34f * haloPulse).coerceAtLeast(1f)
            drawRect(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to Color(0xFF22D3EE).copy(alpha = haloA * 0.42f),
                        0.5f to Color(0xFF38BDF8).copy(alpha = haloA * 0.14f),
                        1.0f to Color.Transparent,
                    ),
                    center = cyanCenter,
                    radius = cyanRadius,
                ),
            )

            val purpleCenter = Offset(w * 0.58f, h * 0.54f)
            val purpleRadius = (w * 0.36f * haloPulse).coerceAtLeast(1f)
            drawRect(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to Color(0xFFA855F7).copy(alpha = haloA * 0.38f),
                        0.5f to Color(0xFF8B5CF6).copy(alpha = haloA * 0.12f),
                        1.0f to Color.Transparent,
                    ),
                    center = purpleCenter,
                    radius = purpleRadius,
                ),
            )
        }

        // 2. Icon -> Wordmark choreography
        val imgW = wordmarkBitmap.width
        val imgH = wordmarkBitmap.height
        if (imgW <= 0 || imgH <= 0) return@Canvas

        val baseH = h * 0.27f
        val baseW = baseH * (imgW.toFloat() / imgH.toFloat())
        val targetX = (w - baseW) / 2f
        val targetY = (h - baseH) / 2f

        val iconRatio = 0.34f
        val srcIconW = (imgW * iconRatio).roundToInt().coerceIn(1, imgW - 1)
        val dstIconW = baseW * iconRatio

        val iconPop = introEaseOutBack(((t - 0.25f) / 0.75f).coerceIn(0f, 1f))
        val iconAlpha = introSmoothstep(0.25f, 0.70f, t)
        val slide = introEaseOutCubic(((t - 1.05f) / 0.85f).coerceIn(0f, 1f))
        val textAlpha = introSmoothstep(1.25f, 1.95f, t)

        if (iconAlpha > 0.005f) {
            val iconCenterStart = (w - dstIconW) / 2f
            val iconX = iconCenterStart + (targetX - iconCenterStart) * slide
            val scale = 0.72f + 0.28f * iconPop
            val scaledIconW = dstIconW * scale
            val scaledIconH = baseH * scale
            val drawX = iconX + (dstIconW - scaledIconW) / 2f
            val drawY = targetY + (baseH - scaledIconH) / 2f

            drawImage(
                image = wordmarkBitmap,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(srcIconW, imgH),
                dstOffset = IntOffset(drawX.roundToInt(), drawY.roundToInt()),
                dstSize = IntSize(scaledIconW.roundToInt().coerceAtLeast(1), scaledIconH.roundToInt().coerceAtLeast(1)),
                alpha = iconAlpha,
            )
        }

        if (textAlpha > 0.005f) {
            val textSlideX = (1f - introEaseOutCubic(((t - 1.20f) / 0.75f).coerceIn(0f, 1f))) * (-24f * (w / 1024f))
            val textDrawX = targetX + dstIconW + textSlideX
            val textDrawW = baseW - dstIconW
            drawImage(
                image = wordmarkBitmap,
                srcOffset = IntOffset(srcIconW, 0),
                srcSize = IntSize(imgW - srcIconW, imgH),
                dstOffset = IntOffset(textDrawX.roundToInt(), targetY.roundToInt()),
                dstSize = IntSize(textDrawW.roundToInt().coerceAtLeast(1), baseH.roundToInt().coerceAtLeast(1)),
                alpha = textAlpha,
            )
        }
    }
}

private fun introSmoothstep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun introEaseOutCubic(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return 1f - (1f - t).pow(3)
}

private fun introEaseOutBack(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    val c1 = 1.25f
    val c3 = c1 + 1f
    return 1f + c3 * (t - 1f).pow(3) + c1 * (t - 1f).pow(2)
}

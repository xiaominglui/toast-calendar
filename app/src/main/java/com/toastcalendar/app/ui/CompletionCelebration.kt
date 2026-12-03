package com.toastcalendar.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.currentCoroutineContext
import com.toastcalendar.app.R

/** A transient decoration: it has no pointer input, focus, sound or saved state. */
@Composable
internal fun CompletionCelebration(
    eventToken: Long?,
    onFinished: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val finish by rememberUpdatedState(onFinished)
    val progress = remember(eventToken) { Animatable(0f) }
    val accent = Brand
    val palette = LocalToastPalette.current
    val awardShape = if (palette.arcade) CutCornerShape(10.dp) else RoundedCornerShape(28.dp)
    val particles = remember(eventToken, accent) { celebrationParticles(eventToken ?: 0L, accent) }
    var visible by remember(eventToken) {
        mutableStateOf(eventToken != null && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }

    // A return from the background must never replay a completed action's decoration.
    DisposableEffect(lifecycle, eventToken) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                visible = false
                eventToken?.let { finish(it) }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(eventToken, lifecycle) {
        val token = eventToken ?: return@LaunchedEffect
        if (!visible || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
            (currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f) <= 0f
        ) {
            finish(token)
            return@LaunchedEffect
        }
        // Animatable also observes live system duration-scale changes. Frame values are
        // consumed only in draw/graphics layers, rather than recomposing the task list.
        progress.animateTo(1f, tween(durationMillis = 1_100, easing = LinearEasing))
        visible = false
        finish(token)
    }

    if (eventToken == null || !visible) return
    Box(modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val p = progress.value
            val origin = Offset(size.width * .5f, size.height * .5f - 48.dp.toPx())
            val reach = min(size.width * .38f, 144.dp.toPx())
            particles.forEach { particle ->
                val t = ((p - particle.delay) / (1f - particle.delay)).coerceIn(0f, 1f)
                if (t > 0f && t < 1f) {
                    val alpha = (t / .06f).coerceAtMost(1f) *
                        (1f - ((t - .45f) / .55f).coerceIn(0f, 1f))
                    val x = origin.x + cos(particle.angle) * reach * particle.speed * t +
                        sin(t * 5f + particle.rotation) * 7.dp.toPx() * t
                    val y = origin.y + sin(particle.angle) * reach * particle.speed * t +
                        reach * .64f * t * t
                    val center = Offset(x, y)
                    val color = particle.color.copy(alpha = alpha * .92f)
                    val width = particle.width.dp.toPx()
                    if (particle.round) {
                        drawCircle(color, radius = width * .5f, center = center)
                    } else {
                        val height = width * particle.length
                        rotate(particle.rotation + particle.spin * t, pivot = center) {
                            drawRoundRect(color,
                                topLeft = Offset(x - width * .5f, y - height * .5f),
                                size = Size(width, height), cornerRadius = CornerRadius(1.dp.toPx()))
                        }
                    }
                }
            }
        }
        Box(
            modifier = Modifier.align(Alignment.Center).offset(y = (-48).dp).graphicsLayer {
                val p = progress.value
                val enter = FastOutSlowInEasing.transform((p / .22f).coerceIn(0f, 1f))
                val exit = ((p - .67f) / .33f).coerceIn(0f, 1f)
                alpha = enter * (1f - exit)
                scaleX = .94f + .06f * enter
                scaleY = scaleX
                translationY = 12.dp.toPx() * (1f - enter) - 6.dp.toPx() * p
            }.shadow(6.dp, awardShape, clip = false)
                .background(Panel, awardShape)
                .border(1.dp, if (palette.arcade) palette.rankOutline else BrandSoft, awardShape),
        ) {
            Row(Modifier.padding(start = 10.dp, end = 18.dp, top = 9.dp, bottom = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                ToastMark(Modifier.size(42.dp).graphicsLayer {
                    val pop = FastOutSlowInEasing.transform((progress.value / .28f).coerceIn(0f, 1f))
                    translationY = 13.dp.toPx() * (1f - pop)
                    rotationZ = -7f * (1f - pop)
                }, toasted = true)
                Text(stringResource(R.string.order_toast_ready), color = Ink, fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
    }
}

private data class CelebrationParticle(
    val angle: Float, val speed: Float, val delay: Float, val width: Float,
    val length: Float, val rotation: Float, val spin: Float, val color: Color, val round: Boolean,
)

private fun celebrationParticles(token: Long, accent: Color): List<CelebrationParticle> {
    val random = Random(token)
    val colors = listOf(accent, Color(0xFFD7953C), Color(0xFFF5BF69), Color(0xFFE6C28C))
    return List(22) { index ->
        CelebrationParticle(
            angle = Math.toRadians((-165f + random.nextFloat() * 150f).toDouble()).toFloat(),
            speed = .7f + random.nextFloat() * .6f, delay = random.nextFloat() * .055f,
            width = 2f + random.nextFloat() * 3.5f, length = 1f + random.nextFloat() * .45f,
            rotation = random.nextFloat() * 360f, spin = (random.nextFloat() - .5f) * 360f,
            color = colors[index % colors.size], round = index % 4 == 0,
        )
    }
}

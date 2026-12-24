package dev.shaaban.relay.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random

private val PhoneWidth = 30.dp
private val PhoneHeight = 54.dp
private val PhoneIconSize = 16.dp
private val ScreenWidth = 48.dp
private val ScreenMargin = 6.dp
private val DeviceGap = 4.dp

@Composable
fun ConnectionFlow(
    flowing: Boolean,
    @DrawableRes phoneIcon: Int?,
    modifier: Modifier = Modifier,
    between: @Composable BoxScope.() -> Unit = {},
) {
    val deviceColor = LocalContentColor.current

    // How far the particles get from the phone, so the stream sweeps across when the connection lands.
    val animatedReach by animateFloatAsState(if (flowing) 1f else 0f, tween(900), label = "reach")
    val seconds = rememberSeconds(running = flowing || animatedReach > 0f)

    Box(modifier.height(64.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val centerY = size.height / 2
            val phone = Size(PhoneWidth.toPx(), PhoneHeight.toPx())
            val screen = Size(ScreenWidth.toPx(), 37.dp.toPx())
            val screenLeft = size.width - screen.width - ScreenMargin.toPx()

            // The laptop stays dim until the particles arrive.
            val laptopAlpha = 0.35f + 0.65f * ((animatedReach - 0.4f) / 0.6f).coerceIn(0f, 1f)

            drawPhone(deviceColor, Offset(0f, centerY - phone.height / 2), phone)
            drawLaptop(deviceColor.copy(alpha = laptopAlpha), Offset(screenLeft, centerY - screen.height / 2), screen)

            drawParticles(
                seconds = seconds.floatValue,
                reach = animatedReach,
                from = deviceColor,
                to = deviceColor.copy(alpha = 0.45f),
                startX = phone.width + DeviceGap.toPx(),
                endX = screenLeft - DeviceGap.toPx(),
                startSpread = phone.height / 2 + 2.dp.toPx(),
                endSpread = screen.height / 2 + 4.dp.toPx(),
            )
        }

        if (phoneIcon != null) {
            Icon(
                painter = painterResource(phoneIcon),
                contentDescription = null,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = (PhoneWidth - PhoneIconSize) / 2)
                    .size(PhoneIconSize),
            )
        }

        Box(
            contentAlignment = Alignment.Center,
            content = between,
            modifier = Modifier
                .fillMaxSize()
                .padding(start = PhoneWidth + DeviceGap, end = ScreenWidth + ScreenMargin * 2 + DeviceGap),
        )
    }
}

/** Seconds spent [running], updated every frame and read only while drawing. */
@Composable
private fun rememberSeconds(running: Boolean): FloatState {
    val seconds = remember { mutableFloatStateOf(0f) }

    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect

        val start = withFrameNanos { it } - (seconds.floatValue * 1e9f).toLong()
        while (true) withFrameNanos { seconds.floatValue = (it - start) / 1e9f }
    }

    return seconds
}

private class Particle(
    val phase: Float,
    /** Position across the ribbon, -1..1. */
    val lane: Float,
    val jitter: Float,
    /** Crossings per second. */
    val speed: Float,
    val radiusDp: Float,
    val alpha: Float,
)

private val particles = Random(7).run {
    List(216) {
        Particle(
            phase = nextFloat(),
            lane = nextFloat() - nextFloat(), // Denser near the middle of the ribbon.
            jitter = nextFloat() * 2 - 1,
            speed = 1f / (6.7f + nextFloat() * 5.5f),
            radiusDp = 0.6f + nextFloat() * 1.3f,
            alpha = 0.35f + nextFloat() * 0.65f,
        )
    }
}

private fun DrawScope.drawParticles(
    seconds: Float,
    reach: Float,
    from: Color,
    to: Color,
    startX: Float,
    endX: Float,
    startSpread: Float,
    endSpread: Float,
) {
    if (reach <= 0f) return

    val centerY = size.height / 2
    val pi = PI.toFloat()

    particles.forEach { particle ->
        val travelled = particle.phase + seconds * particle.speed
        val progress = travelled - floor(travelled)

        val reached = ((reach * 1.15f - progress) / 0.15f).coerceIn(0f, 1f)
        if (reached == 0f) return@forEach

        // The ribbon makes half a turn on the way, so it is widest at the devices and pinched in the middle.
        val twist = cos(pi * progress)
        val middle = sin(pi * progress)
        val spread = startSpread + (endSpread - startSpread) * progress
        val sway = 3.dp.toPx() * sin(2 * pi * (progress * 0.75f - seconds * 0.108f)) * middle
        val y = centerY + sway + particle.lane * spread * twist + particle.jitter * 2.5.dp.toPx() * middle

        val edge = (minOf(progress, 1 - progress) / 0.08f).coerceAtMost(1f)
        val width = abs(twist)

        drawCircle(
            color = lerp(from, to, progress),
            radius = particle.radiusDp.dp.toPx() * (0.45f + 0.55f * width),
            center = Offset(startX + (endX - startX) * progress, y),
            alpha = particle.alpha * edge * reached * (0.5f + 0.5f * width),
        )
    }
}

private fun DrawScope.drawPhone(color: Color, topLeft: Offset, size: Size) {
    val corner = CornerRadius(8.dp.toPx())

    drawRoundRect(color, topLeft, size, corner, alpha = 0.08f)
    drawRoundRect(color, topLeft, size, corner, style = Stroke(2.dp.toPx()))

    val speakerY = topLeft.y + 6.dp.toPx()
    val centerX = topLeft.x + size.width / 2
    drawLine(color, Offset(centerX - 3.dp.toPx(), speakerY), Offset(centerX + 3.dp.toPx(), speakerY), 2.dp.toPx(), StrokeCap.Round)
}

private fun DrawScope.drawLaptop(color: Color, topLeft: Offset, screen: Size) {
    val corner = CornerRadius(6.dp.toPx())

    drawRoundRect(color.copy(alpha = color.alpha * 0.08f), topLeft, screen, corner)
    drawRoundRect(color, topLeft, screen, corner, style = Stroke(2.dp.toPx()))

    val baseY = topLeft.y + screen.height + 5.dp.toPx()
    val overhang = ScreenMargin.toPx() - 1.dp.toPx()
    drawLine(color, Offset(topLeft.x - overhang, baseY), Offset(topLeft.x + screen.width + overhang, baseY), 3.dp.toPx(), StrokeCap.Round)
}

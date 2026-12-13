package com.lifelive.streaming.ui

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.lifelive.streaming.director.FrameBus
import kotlinx.coroutines.delay
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer

/**
 * Live video preview of one bus (camera or program).
 *
 * [maxFps] limits how often the preview redraws. The small camera tiles don't need full
 * frame rate, and redrawing four of them at 30-60 fps on top of decoding, the program
 * monitor and the live encoder is what made the director phone slow and hot.
 */
@Composable
fun VideoView(
    bus: FrameBus,
    eglContext: EglBase.Context,
    modifier: Modifier = Modifier,
    fill: Boolean = false,
    maxFps: Float = Float.POSITIVE_INFINITY,
) {
    var renderer by remember { mutableStateOf<SurfaceViewRenderer?>(null) }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            SurfaceViewRenderer(ctx).apply {
                init(eglContext, null)
                setEnableHardwareScaler(true)
                if (maxFps.isFinite()) setFpsReduction(maxFps)
                setScalingType(
                    if (fill) RendererCommon.ScalingType.SCALE_ASPECT_FILL
                    else RendererCommon.ScalingType.SCALE_ASPECT_FIT
                )
                renderer = this
            }
        },
        onRelease = { it.release() },
    )
    DisposableEffect(bus, renderer) {
        val r = renderer
        if (r != null) bus.add(r)
        onDispose { if (r != null) bus.remove(r) }
    }
}

/** True while [bus] receives frames; re-evaluated twice a second. */
@Composable
fun rememberHasSignal(bus: FrameBus): Boolean {
    var has by remember { mutableStateOf(bus.hasSignal()) }
    LaunchedEffect(bus) {
        while (true) {
            has = bus.hasSignal()
            delay(500)
        }
    }
    return has
}

@Composable
fun SignalBars(bars: Int, modifier: Modifier = Modifier, color: Color = Studio.Green) {
    Row(modifier.height(14.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (i in 1..4) {
            val c = when {
                i > bars -> Color(0x33FFFFFF)
                bars <= 1 -> Studio.Red
                bars == 2 -> Studio.Amber
                else -> color
            }
            Box(
                Modifier
                    .width(4.dp)
                    .fillMaxHeight(i / 4f)
                    .clip(RoundedCornerShape(1.dp))
                    .background(c)
            )
        }
    }
}

@Composable
fun Chip(text: String, bg: Color = Color(0xAA000000), fg: Color = Studio.Text, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(text, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp, maxLines = 1)
    }
}

@Composable
fun BatteryChip(level: Int?, charging: Boolean) {
    if (level == null) return
    val color = when {
        charging -> Studio.Green
        level <= 15 -> Studio.Red
        level <= 30 -> Studio.Amber
        else -> Studio.Text
    }
    Chip(text = (if (charging) "⚡" else "") + "$level%", fg = color)
}

/** Red pulsing "LIVE 00:12:34" pill. */
@Composable
fun LiveBadge(since: Long, state: String) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(since) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(250)
        }
    }
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 1f, targetValue = 0.35f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a"
    )
    val (bg, label) = when (state) {
        "LIVE" -> Studio.Red to "LIVE"
        "CONNECTING" -> Studio.Amber to "CONNECTING"
        "RECONNECTING" -> Studio.Amber to "RECONNECTING"
        else -> Studio.PanelHi to "OFF AIR"
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(9.dp)
                .alpha(if (state == "OFFLINE") 1f else pulse)
                .clip(CircleShape)
                .background(if (state == "OFFLINE") Studio.Muted else Color.White)
        )
        Spacer(Modifier.width(7.dp))
        Text(label, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, letterSpacing = 1.sp)
        if (since > 0L) {
            Spacer(Modifier.width(8.dp))
            Text(formatDuration(now - since), color = Color.White, fontFamily = Studio.Mono, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
    }
}

fun formatDuration(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return "%02d:%02d:%02d".format(h, m, s)
}

/** Horizontal audio level meter (green / amber / red). */
@Composable
fun AudioMeter(level: Float, muted: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(3.dp))
            .background(Color(0x33FFFFFF))
    ) {
        val l = if (muted) 0f else level.coerceIn(0f, 1f)
        val color = when {
            l > 0.9f -> Studio.Red
            l > 0.6f -> Studio.Amber
            else -> Studio.Green
        }
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(l.coerceAtLeast(0.001f))
                .background(color)
        )
    }
}

@Composable
fun QrImage(text: String, modifier: Modifier = Modifier) {
    val bitmap = remember(text) { makeQr(text, 640) }
    Box(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White)
            .padding(10.dp)
    ) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "Pairing QR code",
            filterQuality = FilterQuality.None,
            modifier = Modifier.fillMaxSize()
        )
    }
}

private fun makeQr(text: String, size: Int): Bitmap {
    val hints = mapOf(EncodeHintType.MARGIN to 0)
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    val pixels = IntArray(size * size)
    for (y in 0 until size) {
        for (x in 0 until size) {
            pixels[y * size + x] = if (matrix.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

/** Thin border used as a tally light around previews. */
fun Modifier.tally(color: Color?, width: Int = 3): Modifier =
    if (color == null) this.border(1.dp, Studio.Line, RoundedCornerShape(10.dp))
    else this.border(width.dp, color, RoundedCornerShape(10.dp))

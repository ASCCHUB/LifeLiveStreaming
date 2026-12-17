package com.lifelive.streaming.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lifelive.streaming.director.AudioMode
import com.lifelive.streaming.director.CameraSlot
import com.lifelive.streaming.director.FrameBus
import com.lifelive.streaming.director.FrameRate
import com.lifelive.streaming.director.PairingInfo
import com.lifelive.streaming.director.Quality
import com.lifelive.streaming.director.SlotStatus
import com.lifelive.streaming.director.StudioSettings
import com.lifelive.streaming.director.Transition
import org.webrtc.EglBase
import kotlin.math.roundToInt

@Composable
fun StudioDialog(
    onClose: () -> Unit,
    title: String,
    maxWidth: Int = 720,
    content: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .padding(16.dp)
                .widthIn(max = maxWidth.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Studio.Panel)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 6.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, style = androidx.compose.material3.MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close", tint = Studio.Muted) }
            }
            HorizontalDivider(color = Studio.Line)
            Box(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) { content() }
        }
    }
}

private val urduStyle = TextStyle(textDirection = TextDirection.Rtl, textAlign = TextAlign.Right, lineHeight = 26.sp)

@Composable
fun UrduText(text: String, modifier: Modifier = Modifier) {
    Text(text, style = urduStyle, color = Studio.Muted, fontSize = 15.sp, modifier = modifier.fillMaxWidth())
}

// ---------------------------------------------------------------------------
// Pairing (Add camera)
// ---------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PairingDialog(
    pairing: PairingInfo?,
    slots: List<CameraSlot>,
    forScreen: Boolean = false,
    onNewCode: () -> Unit,
    onClose: () -> Unit,
) {
    StudioDialog(onClose = onClose, title = if (forScreen) "Add a screen (projector)" else "Add a camera phone") {
        if (pairing == null) {
            Text("Starting the pairing server…", color = Studio.Muted)
            return@StudioDialog
        }
        val url = pairing.url?.let { if (forScreen) "$it&s=1" else it }
        if (url == null) {
            Text("This phone is not on Wi-Fi.", fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text("Connect all phones to the same Wi-Fi router (or turn on this phone's hotspot and join it with the camera phones), then reopen this screen.", color = Studio.Muted)
            UrduText("تمام فون ایک ہی وائی فائی سے جوڑیں، پھر یہ صفحہ دوبارہ کھولیں۔")
            return@StudioDialog
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            QrImage(url, Modifier.size(230.dp))
            Column(Modifier.widthIn(min = 220.dp, max = 380.dp)) {
                Text("PAIRING CODE", color = Studio.Muted, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
                Text(
                    pairing.code.chunked(3).joinToString(" "),
                    fontSize = 40.sp, fontWeight = FontWeight.ExtraBold, fontFamily = Studio.Mono, letterSpacing = 4.sp
                )
                Spacer(Modifier.height(10.dp))
                if (forScreen) {
                    Step("1", "Put the laptop or phone on the same Wi-Fi.")
                    Step("2", "Laptop: scan this code with a phone and open the link on the laptop, or type the address below in Chrome or Edge. Pick Share screen, then the screen or window.")
                    Step("3", "Android phone: open Life Live Streaming › Camera mode › Share this phone's screen and scan this code, then tap Start now.")
                    Step("4", "If the browser warns “not private”, choose Advanced › Continue (it is this phone).")
                    Spacer(Modifier.height(8.dp))
                    UrduText("لیپ ٹاپ: یہ پتہ Chrome میں کھولیں اور Share screen منتخب کریں\nاینڈرائیڈ فون: Camera mode میں Share this phone's screen دبائیں اور یہ کوڈ اسکین کریں")
                    Text("iPhones can't share their screen this way.", color = Studio.Muted, fontSize = 12.sp)
                } else {
                Step("1", "Put the camera phone on the same Wi-Fi.")
                Step("2", "iPhone: open the Camera app and scan the QR code. Android: scan it, or open Life Live Streaming › Camera mode.")
                Step("3", "If Safari/Chrome warns “not private”, tap Show Details › visit this website (it is this phone).")
                Step("4", "Allow camera access, type a name, tap Start camera.")
                Step("5", "Projector or slides: on the computer that feeds the projector, open the address below in Chrome or Edge, choose Share screen, then pick the screen or window to show.")
                Spacer(Modifier.height(8.dp))
                UrduText("۱۔ کیمرہ فون کو اسی وائی فائی سے جوڑیں\n۲۔ QR کوڈ اسکین کریں\n۳۔ وارننگ آئے تو Show Details پھر visit this website دبائیں\n۴۔ کیمرہ کی اجازت دیں اور Start camera دبائیں")
                }
                Spacer(Modifier.height(8.dp))
                Text("Address: $url", color = Studio.Muted, fontSize = 12.sp, fontFamily = Studio.Mono)
                if (pairing.fingerprint.isNotBlank()) {
                    Text("Certificate: ${pairing.fingerprint}", color = Studio.Muted, fontSize = 11.sp, fontFamily = Studio.Mono)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = Studio.Line)
        Spacer(Modifier.height(12.dp))
        Text("CONNECTED CAMERAS", color = Studio.Muted, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
        Spacer(Modifier.height(6.dp))
        val connected = slots.filter { it.id != 0 && it.status != SlotStatus.EMPTY }
        if (connected.isEmpty()) {
            Text("None yet — up to 3 phones and 1 computer screen can join.", color = Studio.Muted)
        } else {
            for (s in connected) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)) {
                    Chip(s.label, bg = Studio.PanelHi)
                    Spacer(Modifier.width(8.dp))
                    Text("${s.name} · ${s.device}", modifier = Modifier.weight(1f))
                    Text(s.status.name.lowercase(), color = if (s.status == SlotStatus.CONNECTED) Studio.Green else Studio.Amber, fontSize = 12.sp)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        OutlinedButton(onClick = onNewCode) { Text("New code (disconnects all cameras)") }
    }
}

@Composable
private fun Step(n: String, text: String) {
    Row(Modifier.padding(vertical = 3.dp)) {
        Box(
            Modifier.size(20.dp).clip(RoundedCornerShape(10.dp)).background(Studio.Red),
            contentAlignment = Alignment.Center
        ) { Text(n, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White) }
        Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 13.sp)
    }
}

// ---------------------------------------------------------------------------
// Settings
// ---------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsDialog(
    settings: StudioSettings,
    isLive: Boolean,
    onSave: (StudioSettings) -> Unit,
    onClose: () -> Unit,
) {
    var url by remember { mutableStateOf(settings.rtmpUrl) }
    var key by remember { mutableStateOf(settings.streamKey) }
    var showKey by remember { mutableStateOf(false) }
    var quality by remember { mutableStateOf(settings.quality) }
    var frameRate by remember { mutableStateOf(settings.frameRate) }
    var portrait by remember { mutableStateOf(settings.portrait) }
    var fill by remember { mutableStateOf(settings.fill) }
    var audioMode by remember { mutableStateOf(settings.audioMode) }
    var noise by remember { mutableStateOf(settings.noiseSuppression) }
    var transition by remember { mutableStateOf(settings.transition) }
    var audioDelay by remember { mutableStateOf(settings.audioDelayMs.toFloat()) }
    val uri = LocalUriHandler.current

    fun save() {
        onSave(
            settings.copy(
                rtmpUrl = url.trim(), streamKey = key.trim(), quality = quality, frameRate = frameRate, portrait = portrait,
                fill = fill, audioMode = audioMode, noiseSuppression = noise,
                audioDelayMs = audioDelay.roundToInt(), transition = transition,
            )
        )
        onClose()
    }

    StudioDialog(onClose = onClose, title = "Studio settings") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (isLive) {
                Text(
                    "You are live: stream, resolution and orientation are locked until you stop.",
                    color = Studio.Amber, fontSize = 13.sp
                )
            }
            Section("FACEBOOK LIVE")
            Text(
                "Facebook › your Page › Live video › Streaming software › copy the Stream key and paste it here.",
                color = Studio.Muted, fontSize = 13.sp
            )
            UrduText("فیس بک پیج پر Live Video کھولیں، Stream Key کاپی کر کے یہاں پیسٹ کریں۔")
            OutlinedTextField(
                value = key, onValueChange = { key = it.trim() }, enabled = !isLive,
                label = { Text("Stream key") }, singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, "Show key")
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = url, onValueChange = { url = it }, enabled = !isLive,
                label = { Text("Server URL (RTMPS)") }, singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { url = StudioSettings.FACEBOOK_RTMPS }, enabled = !isLive) { Text("Use Facebook server") }
                TextButton(onClick = { try { uri.openUri("https://www.facebook.com/live/producer") } catch (_: Throwable) {} }) {
                    Text("Open Live Producer")
                }
            }
            Text("Your stream key is stored encrypted on this phone only.", color = Studio.Muted, fontSize = 12.sp)

            Section("OUTPUT")
            Text("Resolution", color = Studio.Muted, fontSize = 12.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (q in Quality.entries) {
                    Pick(q.label, quality == q, enabled = !isLive) { quality = q }
                }
            }
            Text("Frame rate", color = Studio.Muted, fontSize = 12.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (f in FrameRate.entries) {
                    Pick(f.label, frameRate == f, enabled = !isLive) { frameRate = f }
                }
            }
            val preview = settings.copy(quality = quality, frameRate = frameRate)
            Text(
                "Upload to Facebook: about %.1f Mbps. Your internet upload should be at least %.0f Mbps."
                    .format(preview.videoBitrate / 1_000_000f, kotlin.math.ceil(preview.videoBitrate * 1.6 / 1_000_000.0)),
                color = Studio.Muted, fontSize = 12.sp
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pick("Landscape 16:9", !portrait, enabled = !isLive) { portrait = false }
                Pick("Portrait 9:16", portrait, enabled = !isLive) { portrait = true }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pick("Fill frame (crop)", fill) { fill = true }
                Pick("Fit (black bars)", !fill) { fill = false }
            }
            Text(
                "480p for weak mobile internet, 720p for most streams, 1080p only on a strong connection. " +
                    "Use 25 fps if lights flicker on camera (50 Hz power). 60 fps needs newer phones.",
                color = Studio.Muted, fontSize = 12.sp
            )
            UrduText("کمزور انٹرنیٹ پر 480p، عام طور پر 720p۔ اگر روشنی جھلملائے تو 25 fps منتخب کریں۔")

            Section("CAMERA SWITCH")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (t in Transition.entries) {
                    Pick(t.label, transition == t) { transition = t }
                }
            }
            Text(
                "Fade blends smoothly from one camera to the next on the stream. Cut switches at once. " +
                    "You can change this while live.",
                color = Studio.Muted, fontSize = 12.sp
            )
            UrduText("Fade سے کیمرہ آہستہ سے بدلتا ہے، Cut سے فوراً۔")

            Section("AUDIO (director phone microphone)")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (m in AudioMode.entries) {
                    Pick(m.label, audioMode == m, enabled = !isLive) { audioMode = m }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Noise suppression", modifier = Modifier.weight(1f))
                Switch(
                    checked = noise, onCheckedChange = { noise = it }, enabled = !isLive,
                    colors = SwitchDefaults.colors(checkedTrackColor = Studio.Red)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Sound delay", modifier = Modifier.weight(1f))
                Text("${audioDelay.roundToInt()} ms", color = Studio.Muted, fontSize = 13.sp)
            }
            // Can be changed while live: tap SAVE and the new delay applies at once.
            Slider(
                value = audioDelay,
                onValueChange = { audioDelay = (it / 10f).roundToInt() * 10f },
                valueRange = 0f..StudioSettings.MAX_AUDIO_DELAY_MS.toFloat(),
                colors = SliderDefaults.colors(thumbColor = Studio.Red, activeTrackColor = Studio.Red),
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "If the sound is ahead of the picture (lips move after you hear the words), increase it. " +
                    "If the sound is late, decrease it. About 150 ms suits most Wi-Fi cameras; " +
                    "use 0 when only the director camera is used. You can change it while live.",
                color = Studio.Muted, fontSize = 12.sp
            )
            UrduText("اگر آواز تصویر سے پہلے آئے تو Sound delay بڑھائیں، اگر بعد میں آئے تو کم کریں۔")

            Spacer(Modifier.height(6.dp))
            Button(
                onClick = { save() },
                colors = ButtonDefaults.buttonColors(containerColor = Studio.Red),
                modifier = Modifier.fillMaxWidth().height(50.dp)
            ) { Text("SAVE", fontWeight = FontWeight.ExtraBold) }
        }
    }
}

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(4.dp))
    Text(title, color = Studio.Red, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
}

@Composable
private fun Pick(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    FilterChip(
        selected = selected, onClick = onClick, enabled = enabled,
        label = { Text(label) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = Studio.RedDeep,
            selectedLabelColor = Color.White,
        )
    )
}

// ---------------------------------------------------------------------------
// Camera options
// ---------------------------------------------------------------------------

@Composable
fun CameraMenuDialog(
    slot: CameraSlot,
    onFullscreen: () -> Unit,
    onFlip: () -> Unit,
    onTorch: () -> Unit,
    onDisconnect: () -> Unit,
    onClose: () -> Unit,
) {
    StudioDialog(onClose = onClose, title = "${slot.label}  ${slot.name}", maxWidth = 460) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Info("Device", slot.device.ifBlank { "—" })
            Info("Status", slot.status.name.lowercase())
            Info("Video", if (slot.width > 0) "${slot.width}×${slot.height} · ${slot.fps} fps" else "—")
            if (!slot.isLocal) Info("Wi-Fi bitrate", if (slot.kbps > 0) "%.1f Mbps".format(slot.kbps / 1000f) else "—")
            Info("Battery", slot.battery?.let { "$it%" + if (slot.charging) " (charging)" else "" } ?: "not reported (iPhone)")
            Info("Lens", slot.facing.ifBlank { "—" })
            Spacer(Modifier.height(6.dp))
            FlowRowButtons(slot, onFullscreen, onFlip, onTorch, onDisconnect)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowButtons(
    slot: CameraSlot,
    onFullscreen: () -> Unit,
    onFlip: () -> Unit,
    onTorch: () -> Unit,
    onDisconnect: () -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onFullscreen, enabled = slot.status != SlotStatus.EMPTY) { Text("Full screen") }
        OutlinedButton(onClick = onFlip, enabled = slot.status != SlotStatus.EMPTY) { Text("Switch lens") }
        if (!slot.isLocal) OutlinedButton(onClick = onTorch, enabled = slot.isOnline) { Text(if (slot.torch) "Light off" else "Light on") }
        Button(
            onClick = onDisconnect, enabled = slot.status != SlotStatus.EMPTY,
            colors = ButtonDefaults.buttonColors(containerColor = Studio.RedDeep)
        ) { Text(if (slot.isLocal) "Turn off" else "Disconnect", color = Color.White) }
    }
}

@Composable
private fun Info(label: String, value: String) {
    Row {
        Text(label, color = Studio.Muted, modifier = Modifier.width(110.dp), fontSize = 13.sp)
        Text(value, fontSize = 13.sp)
    }
}

// ---------------------------------------------------------------------------
// Full-screen preview + confirm
// ---------------------------------------------------------------------------

@Composable
fun FullscreenPreview(bus: FrameBus, egl: EglBase.Context, title: String, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            VideoView(bus, egl, Modifier.fillMaxSize())
            Row(
                Modifier.align(Alignment.TopStart).fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Chip(title, bg = Color(0xCC000000))
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
            }
        }
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Studio.Panel,
        title = { Text(title) },
        text = { Text(text, color = Studio.Muted) },
        confirmButton = {
            Button(onClick = onConfirm, colors = ButtonDefaults.buttonColors(containerColor = Studio.Red)) {
                Text(confirm, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---------------------------------------------------------------------------
// Projector / big-screen OUTPUT
// ---------------------------------------------------------------------------

/**
 * QR code for a laptop, TV or tablet that feeds a projector: scanning it opens a page that
 * shows the live PROGRAM picture full screen (what the Facebook audience sees).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScreenOutputDialog(
    pairing: PairingInfo?,
    viewers: Int,
    onClose: () -> Unit,
) {
    StudioDialog(onClose = onClose, title = "Show the program on a projector / big screen") {
        val url = pairing?.screenUrl
        if (url == null) {
            Text(
                if (pairing == null) "Starting the pairing server…" else "This phone is not on Wi-Fi.",
                color = Studio.Muted
            )
            return@StudioDialog
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            QrImage(url, Modifier.size(230.dp))
            Column(Modifier.widthIn(min = 220.dp, max = 380.dp)) {
                Text(
                    if (viewers > 0) "$viewers screen(s) showing the program" else "No screen connected yet",
                    color = if (viewers > 0) Studio.Green else Studio.Muted,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(10.dp))
                Step("1", "Connect the laptop / TV / tablet that feeds the projector to the same Wi-Fi.")
                Step("2", "Scan this QR code (or type the address below in its browser).")
                Step("3", "If the browser warns “not private”, choose Advanced › Proceed (it is this phone).")
                Step("4", "Click the picture once for full screen. It shows exactly what goes live.")
                Spacer(Modifier.height(8.dp))
                UrduText("۱۔ پروجیکٹر والا لیپ ٹاپ یا ٹی وی اسی وائی فائی پر رکھیں\n۲۔ یہ QR کوڈ اسکین کریں یا نیچے والا پتہ براؤزر میں لکھیں\n۳۔ وارننگ آئے تو Advanced پھر Proceed دبائیں\n۴۔ تصویر پر ایک بار کلک کریں، فل اسکرین ہو جائے گی")
                Spacer(Modifier.height(8.dp))
                Text("Address: $url", color = Studio.Muted, fontSize = 12.sp, fontFamily = Studio.Mono)
                Text("Code: ${pairing.code}", color = Studio.Muted, fontSize = 12.sp, fontFamily = Studio.Mono)
            }
        }
    }
}

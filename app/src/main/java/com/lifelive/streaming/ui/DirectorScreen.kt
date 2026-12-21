package com.lifelive.streaming.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifelive.streaming.director.CameraSlot
import com.lifelive.streaming.director.DirectorEngine
import com.lifelive.streaming.director.LiveStatus
import com.lifelive.streaming.director.SCREEN_SLOT
import com.lifelive.streaming.director.SLOT_ORDER
import com.lifelive.streaming.director.SlotStatus
import org.webrtc.EglBase

@Composable
fun DirectorScreen(engine: DirectorEngine, onExit: () -> Unit) {
    val slots by engine.slots.collectAsState()
    val programSlot by engine.programSlot.collectAsState()
    val live by engine.live.collectAsState()
    val liveSince by engine.liveSince.collectAsState()
    val settings by engine.settings.collectAsState()
    val pairing by engine.pairing.collectAsState()
    val micMuted by engine.micMuted.collectAsState()
    val audioLevel by engine.audioLevel.collectAsState()
    val uploadKbps by engine.uploadKbps.collectAsState()
    val netQuality by engine.netQuality.collectAsState()
    val inputs by engine.audioInputs.collectAsState()
    val selectedInput by engine.selectedInput.collectAsState()
    val screenViewers by engine.screenViewers.collectAsState()

    var showPairing by remember { mutableStateOf(false) }
    var pairingForScreen by remember { mutableStateOf(false) }
    var showScreen by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var confirmStop by remember { mutableStateOf(false) }
    var confirmExit by remember { mutableStateOf(false) }
    var menuSlot by remember { mutableStateOf<Int?>(null) }
    var fullscreen by remember { mutableStateOf<Int?>(null) } // -1 = program
    val snackbar = remember { SnackbarHostState() }
    val egl = engine.eglBase.eglBaseContext
    val isLive = live != LiveStatus.OFFLINE

    LaunchedEffect(Unit) {
        engine.start()
        engine.events.collect { snackbar.showSnackbar(it) }
    }

    BackHandler {
        if (isLive) confirmExit = true else {
            engine.shutdown(); onExit()
        }
    }

    val onCut: (Int) -> Unit = { id -> engine.cut(id) }
    val onTileTap: (CameraSlot) -> Unit = { slot ->
        when {
            slot.isOnline || slot.status == SlotStatus.RECONNECTING -> onCut(slot.id)
            slot.id == 0 -> engine.setLocalCamera(true)
            else -> { pairingForScreen = slot.id == SCREEN_SLOT; showPairing = true }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Studio.Bg)
            .safeDrawingPadding()
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val landscape = maxWidth > maxHeight
            Column(Modifier.fillMaxSize()) {
                TopBar(
                    live = live, liveSince = liveSince, uploadKbps = uploadKbps, netQuality = netQuality,
                    outputLabel = settings.outputLabel,
                    onBack = { if (isLive) confirmExit = true else { engine.shutdown(); onExit() } },
                    onSettings = { showSettings = true },
                )
                if (landscape) {
                    Row(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            ProgramMonitor(
                                engine = engine, egl = egl, slots = slots, programSlot = programSlot, live = live,
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                onFullscreen = { fullscreen = -1 },
                            )
                            Spacer(Modifier.height(8.dp))
                            SwitcherBar(slots, programSlot, live, onCut, onTileTap)
                            Spacer(Modifier.height(8.dp))
                            ControlBar(
                                live = live, micMuted = micMuted, audioLevel = audioLevel,
                                inputs = inputs.map { it.id to it.label }, selectedInput = selectedInput,
                                onMute = { engine.setMicMuted(!micMuted) },
                                onInput = { engine.selectAudioInput(it) },
                                onAddCamera = { pairingForScreen = false; showPairing = true },
                                screenViewers = screenViewers,
                                onScreen = { showScreen = true },
                                onGoLive = { engine.startLive() },
                                onStop = { confirmStop = true },
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(
                            Modifier
                                .width(270.dp)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (slot in visibleSlots(slots).map { slots[it] }) {
                                CameraTile(
                                    slot = slot, engine = engine, egl = egl, programSlot = programSlot, live = live,
                                    onTap = { onTileTap(slot) }, onMenu = { menuSlot = slot.id },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                } else {
                    Column(
                        Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ProgramMonitor(
                            engine = engine, egl = egl, slots = slots, programSlot = programSlot, live = live,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(if (settings.portrait) 3f / 4f else 16f / 9f),
                            onFullscreen = { fullscreen = -1 },
                        )
                        val order = visibleSlots(slots).map { slots[it] }
                        for (row in order.chunked(2)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (slot in row) {
                                    CameraTile(
                                        slot = slot, engine = engine, egl = egl, programSlot = programSlot, live = live,
                                        onTap = { onTileTap(slot) }, onMenu = { menuSlot = slot.id },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                        SwitcherBar(slots, programSlot, live, onCut, onTileTap)
                        ControlBar(
                            live = live, micMuted = micMuted, audioLevel = audioLevel,
                            inputs = inputs.map { it.id to it.label }, selectedInput = selectedInput,
                            onMute = { engine.setMicMuted(!micMuted) },
                            onInput = { engine.selectAudioInput(it) },
                            onAddCamera = { pairingForScreen = false; showPairing = true },
                            screenViewers = screenViewers,
                            onScreen = { showScreen = true },
                            onGoLive = { engine.startLive() },
                            onStop = { confirmStop = true },
                        )
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }

    if (showScreen) {
        ScreenOutputDialog(pairing = pairing, viewers = screenViewers, onClose = { showScreen = false })
    }
    if (showPairing) {
        PairingDialog(pairing = pairing, slots = slots, forScreen = pairingForScreen, onNewCode = { engine.newPairingCode() }, onClose = { showPairing = false })
    }
    if (showSettings) {
        SettingsDialog(
            settings = settings,
            isLive = isLive,
            onSave = { s -> engine.updateSettings { s } },
            onClose = { showSettings = false },
        )
    }
    menuSlot?.let { id ->
        CameraMenuDialog(
            slot = slots[id],
            onFullscreen = { menuSlot = null; fullscreen = id },
            onFlip = { if (id == 0) engine.flipLocalCamera() else engine.sendCommand(id, "flip") },
            onTorch = { engine.sendCommand(id, "torch") },
            onDisconnect = { menuSlot = null; engine.disconnectCamera(id) },
            onClose = { menuSlot = null },
        )
    }
    fullscreen?.let { which ->
        val bus = if (which == -1) engine.program.monitor else engine.buses[which]
        val title = if (which == -1) "PROGRAM · ${slots[programSlot].label}" else slots[which].label + " " + slots[which].name
        FullscreenPreview(bus = bus, egl = egl, title = title, onClose = { fullscreen = null })
    }
    if (confirmStop) {
        ConfirmDialog(
            title = "End the broadcast?",
            text = "Your Facebook audience will see the live video end.\nکیا آپ لائیو ختم کرنا چاہتے ہیں؟",
            confirm = "END LIVE",
            onConfirm = { confirmStop = false; engine.stopLive() },
            onDismiss = { confirmStop = false },
        )
    }
    if (confirmExit) {
        ConfirmDialog(
            title = "Stop live and leave?",
            text = "Leaving the control room ends the broadcast and disconnects all cameras.",
            confirm = "STOP & LEAVE",
            onConfirm = { confirmExit = false; engine.shutdown(); onExit() },
            onDismiss = { confirmExit = false },
        )
    }
}

// ---------------------------------------------------------------------------

@Composable
private fun TopBar(
    live: LiveStatus,
    liveSince: Long,
    uploadKbps: Int,
    netQuality: Int,
    outputLabel: String,
    onBack: () -> Unit,
    onSettings: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(Studio.Panel)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back", tint = Studio.Muted) }
        Box(Modifier.size(10.dp).clip(CircleShape).background(Studio.Red))
        Spacer(Modifier.width(8.dp))
        Text(
            "LIFE LIVE STREAMING", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, letterSpacing = 1.5.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
        )
        Spacer(Modifier.width(12.dp))
        LiveBadge(since = liveSince, state = live.name)
        Spacer(Modifier.weight(1f))
        if (live != LiveStatus.OFFLINE) {
            Column(horizontalAlignment = Alignment.End) {
                Text("UPLOAD", color = Studio.Muted, fontSize = 9.sp, letterSpacing = 1.sp)
                Text(
                    if (uploadKbps > 0) "%.1f Mbps".format(uploadKbps / 1000f) else "—",
                    fontFamily = Studio.Mono, fontSize = 12.sp, fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.width(8.dp))
            SignalBars(netQuality)
            Spacer(Modifier.width(10.dp))
        }
        Chip(outputLabel, bg = Studio.PanelHi, fg = Studio.Muted)
        IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Settings", tint = Studio.Text) }
    }
}

@Composable
private fun ProgramMonitor(
    engine: DirectorEngine,
    egl: EglBase.Context,
    slots: List<CameraSlot>,
    programSlot: Int,
    live: LiveStatus,
    modifier: Modifier,
    onFullscreen: () -> Unit,
) {
    val slot = slots[programSlot]
    val hasSignal = rememberHasSignal(engine.program.monitor)
    val onAir = live == LiveStatus.LIVE || live == LiveStatus.RECONNECTING
    Box(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black)
            .tally(if (onAir) Studio.Red else Studio.Green, width = if (onAir) 4 else 2)
    ) {
        VideoView(engine.program.monitor, egl, Modifier.fillMaxSize().padding(4.dp))
        if (!hasSignal) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("NO SIGNAL", color = Studio.Muted, fontWeight = FontWeight.ExtraBold, letterSpacing = 3.sp)
                Text(
                    if (slot.isOnline) "Waiting for ${slot.label}…" else "${slot.label} is not connected — tap + to add a camera",
                    color = Studio.Muted, fontSize = 12.sp, textAlign = TextAlign.Center
                )
            }
        }
        Row(Modifier.align(Alignment.TopStart).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip(if (onAir) "PROGRAM · ON AIR" else "PROGRAM", bg = if (onAir) Studio.Red else Studio.GreenDeep, fg = Color.White)
            Spacer(Modifier.width(6.dp))
            Chip(slot.label + if (slot.name.isNotBlank()) " · ${slot.name}" else "")
        }
        IconButton(onClick = onFullscreen, modifier = Modifier.align(Alignment.TopEnd)) {
            Icon(Icons.Filled.Fullscreen, "Fullscreen", tint = Color.White)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CameraTile(
    slot: CameraSlot,
    engine: DirectorEngine,
    egl: EglBase.Context,
    programSlot: Int,
    live: LiveStatus,
    onTap: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier,
) {
    val isProgram = slot.id == programSlot
    val onAir = isProgram && (live == LiveStatus.LIVE || live == LiveStatus.RECONNECTING)
    val tallyColor = when {
        onAir -> Studio.Red
        isProgram -> Studio.Green
        else -> null
    }
    val showVideo = slot.status != SlotStatus.EMPTY
    Box(
        modifier
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black)
            .tally(tallyColor, if (onAir) 4 else 3)
            .combinedClickable(onClick = onTap, onLongClick = onMenu)
    ) {
        if (showVideo) {
            VideoView(engine.buses[slot.id], egl, Modifier.fillMaxSize().padding(3.dp), maxFps = TILE_PREVIEW_FPS)
        } else {
            Column(
                Modifier.align(Alignment.Center).padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(if (slot.isLocal) Icons.Filled.Videocam else Icons.Filled.Add, null, tint = Studio.Muted)
                Text(
                    if (slot.isLocal) "Use this phone's camera" else if (slot.id == SCREEN_SLOT) "Add screen (laptop or phone)" else "Add camera",
                    color = Studio.Muted, fontSize = 11.sp, textAlign = TextAlign.Center
                )
            }
        }
        // overlays
        Row(Modifier.align(Alignment.TopStart).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip(
                slot.label,
                bg = when {
                    onAir -> Studio.Red
                    isProgram -> Studio.Green
                    else -> Color(0xCC000000)
                },
                fg = Color.White
            )
            if (slot.name.isNotBlank()) {
                Spacer(Modifier.width(4.dp))
                Chip(slot.name)
            }
        }
        if (showVideo) {
            Row(
                Modifier.align(Alignment.TopEnd).padding(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                BatteryChip(slot.battery, slot.charging)
                Box(
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0xAA000000))
                        .padding(horizontal = 5.dp, vertical = 3.dp)
                ) { SignalBars(slot.signalBars) }
            }
            Row(Modifier.align(Alignment.BottomStart).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                when (slot.status) {
                    SlotStatus.CONNECTING -> Chip("CONNECTING…", bg = Studio.Amber, fg = Color.Black)
                    SlotStatus.RECONNECTING -> Chip("RECONNECTING…", bg = Studio.Amber, fg = Color.Black)
                    else -> {
                        val res = maxOf(slot.width, slot.height)
                        val label = when {
                            res >= 1900 -> "1080p"
                            res >= 1200 -> "720p"
                            res > 0 -> "${minOf(slot.width, slot.height)}p"
                            else -> ""
                        }
                        if (label.isNotEmpty()) Chip("$label ${if (slot.fps > 0) "${slot.fps}fps" else ""}".trim())
                    }
                }
            }
            IconButton(onClick = onMenu, modifier = Modifier.align(Alignment.BottomEnd).size(36.dp)) {
                Icon(Icons.Filled.MoreVert, "Camera options", tint = Color.White)
            }
        }
    }
}

@Composable
private fun SwitcherBar(
    slots: List<CameraSlot>,
    programSlot: Int,
    live: LiveStatus,
    onCut: (Int) -> Unit,
    onTileTap: (CameraSlot) -> Unit,
) {
    val onAirState = live == LiveStatus.LIVE || live == LiveStatus.RECONNECTING
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Studio.Panel)
            .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "CUT", color = Studio.Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        for (id in visibleSlots(slots)) {
            val slot = slots[id]
            val isProgram = id == programSlot
            val available = slot.status != SlotStatus.EMPTY
            val bg = when {
                isProgram && onAirState -> Studio.Red
                isProgram -> Studio.Green
                available -> Studio.PanelHi
                else -> Studio.Bg
            }
            val fg = when {
                isProgram -> Color.White
                available -> Studio.Text
                else -> Color(0xFF4A5164)
            }
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 54.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(bg)
                    .tally(if (available && !isProgram) Studio.Line else null, 1)
                    .combinedClickableCompat { if (available) onCut(id) else onTileTap(slot) },
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(slot.shortLabel, color = fg, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                    Text(
                        when {
                            isProgram && onAirState -> "ON AIR"
                            isProgram -> "SELECTED"
                            available -> if (slot.status == SlotStatus.CONNECTED) "READY" else "WAIT"
                            else -> "—"
                        },
                        color = fg.copy(alpha = 0.8f), fontSize = 9.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun ControlBar(
    live: LiveStatus,
    micMuted: Boolean,
    audioLevel: Float,
    inputs: List<Pair<Int, String>>,
    selectedInput: Int?,
    onMute: () -> Unit,
    onInput: (Int?) -> Unit,
    onAddCamera: () -> Unit,
    screenViewers: Int,
    onScreen: () -> Unit,
    onGoLive: () -> Unit,
    onStop: () -> Unit,
) {
    var inputMenu by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Studio.Panel)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Microphone
        Box(
            Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (micMuted) Studio.RedDeep else Studio.PanelHi)
                .combinedClickableCompat(onMute),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (micMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                if (micMuted) "Unmute" else "Mute",
                tint = if (micMuted) Studio.Red else Studio.Text
            )
        }
        Column(Modifier.weight(1f)) {
            Box {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .combinedClickableCompat { inputMenu = true }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (micMuted) "MIC MUTED" else (inputs.firstOrNull { it.first == selectedInput }?.second ?: "Phone microphone"),
                        fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (micMuted) Studio.Red else Studio.Text
                    )
                    Icon(Icons.Filled.KeyboardArrowDown, "Choose microphone", tint = Studio.Muted, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = inputMenu, onDismissRequest = { inputMenu = false }) {
                    DropdownMenuItem(text = { Text("Automatic (phone microphone)") }, onClick = { onInput(null); inputMenu = false })
                    for ((id, label) in inputs) {
                        DropdownMenuItem(text = { Text(label) }, onClick = { onInput(id); inputMenu = false })
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            AudioMeter(
                if (live == LiveStatus.OFFLINE) 0f else audioLevel, micMuted,
                Modifier.fillMaxWidth().height(6.dp)
            )
        }
        TextButton(onClick = onAddCamera) {
            Icon(Icons.Filled.Add, null, tint = Studio.Text)
            Spacer(Modifier.width(4.dp))
            Text("CAMERA", color = Studio.Text, fontWeight = FontWeight.Bold)
        }
        TextButton(onClick = onScreen) {
            Icon(Icons.Filled.Cast, null, tint = if (screenViewers > 0) Studio.Green else Studio.Text)
            Spacer(Modifier.width(4.dp))
            Text(
                if (screenViewers > 0) "SCREEN $screenViewers" else "SCREEN",
                color = if (screenViewers > 0) Studio.Green else Studio.Text,
                fontWeight = FontWeight.Bold
            )
        }
        if (live == LiveStatus.OFFLINE) {
            Button(
                onClick = onGoLive,
                colors = ButtonDefaults.buttonColors(containerColor = Studio.Red),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.height(52.dp)
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(Color.White))
                Spacer(Modifier.width(8.dp))
                Text("GO LIVE", fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp)
            }
        } else {
            Button(
                onClick = onStop,
                colors = ButtonDefaults.buttonColors(containerColor = Studio.PanelHi),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.height(52.dp)
            ) {
                Box(Modifier.size(10.dp).background(Studio.Red))
                Spacer(Modifier.width(8.dp))
                Text("STOP LIVE", fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, color = Studio.Text)
            }
        }
    }
}

/** Plain click without ripple-heavy defaults; kept tiny for big switcher buttons. */
@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(onClick: () -> Unit): Modifier =
    this.combinedClickable(onClick = onClick)

/** Camera tiles redraw at this rate; the PROGRAM monitor and full screen stay at full rate. */
private const val TILE_PREVIEW_FPS = 15f

/**
 * The inputs shown as tiles and CUT buttons. The SCREEN input stays hidden until a laptop or
 * phone is actually sharing its screen, so the control room only shows the cameras.
 */
private fun visibleSlots(slots: List<CameraSlot>): List<Int> =
    SLOT_ORDER.filter { it != SCREEN_SLOT || slots[it].status != SlotStatus.EMPTY }

package com.lifelive.streaming.camera

import android.app.Activity
import android.content.Context
import android.media.projection.MediaProjectionManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifelive.streaming.ui.Studio
import com.lifelive.streaming.ui.UrduText

/** Shares this phone's screen (slides, photos, a video) with the director as the SCREEN input. */
@Composable
fun ScreenShareScreen(url: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val state by ScreenShareService.state.collectAsState()
    var asked by remember { mutableStateOf(false) }
    var declined by remember { mutableStateOf(false) }

    val projection = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            ScreenShareService.start(context, url, data)
        } else {
            declined = true
        }
    }
    fun ask() {
        declined = false
        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection.launch(mpm.createScreenCaptureIntent())
    }
    LaunchedEffect(Unit) {
        if (!asked && state.phase == ShareState.Phase.IDLE) { asked = true; ask() }
    }

    val active = state.phase == ShareState.Phase.CONNECTING || state.phase == ShareState.Phase.SHARING ||
        state.phase == ShareState.Phase.RETRYING
    fun leave() {
        if (active) ScreenShareService.stop(context)
        ScreenShareService.reset()
        onClose()
    }
    BackHandler { leave() }

    Box(Modifier.fillMaxSize().background(Studio.Bg).safeDrawingPadding().padding(24.dp)) {
        Column(
            Modifier.align(Alignment.Center).widthIn(max = 460.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            val onAir = state.tally == "live" || state.tally == "program"
            Box(
                Modifier.size(96.dp).clip(RoundedCornerShape(48.dp))
                    .background(if (onAir && state.phase == ShareState.Phase.SHARING) Studio.Red else Studio.Panel),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Filled.ScreenShare, null, Modifier.size(44.dp)) }
            Text(
                when {
                    declined -> "Screen sharing was not allowed"
                    state.phase == ShareState.Phase.SHARING && state.tally == "live" -> "ON AIR"
                    state.phase == ShareState.Phase.SHARING && state.tally == "program" -> "ON PROGRAM"
                    state.phase == ShareState.Phase.SHARING -> "Sharing your screen"
                    state.phase == ShareState.Phase.CONNECTING -> "Connecting…"
                    state.phase == ShareState.Phase.RETRYING -> "Reconnecting…"
                    state.phase == ShareState.Phase.FAILED -> "Could not share"
                    state.phase == ShareState.Phase.STOPPED -> "Sharing stopped"
                    else -> "Share this phone's screen"
                },
                fontWeight = FontWeight.ExtraBold, fontSize = 24.sp, textAlign = TextAlign.Center
            )
            if (state.slotLabel.isNotBlank() && active) Text("Shown on the director as ${state.slotLabel}", color = Studio.Muted)
            val msg = if (declined) "Tap Share screen and choose Start now (or Entire screen)." else state.message
            if (msg.isNotBlank()) Text(msg, color = Studio.Muted, textAlign = TextAlign.Center)
            if (state.phase == ShareState.Phase.SHARING) {
                Text(
                    "You can now open your slides, photos or any app. Everything on this phone's screen is shown, so turn on Do Not Disturb to hide messages.",
                    color = Studio.Muted, fontSize = 13.sp, textAlign = TextAlign.Center
                )
                UrduText("اب سلائیڈز یا کوئی بھی ایپ کھولیں۔ پیغامات چھپانے کے لیے Do Not Disturb آن کریں۔")
            }
            Spacer(Modifier.height(6.dp))
            if (active) {
                Button(
                    onClick = { leave() },
                    colors = ButtonDefaults.buttonColors(containerColor = Studio.Red),
                    modifier = Modifier.fillMaxWidth().height(54.dp)
                ) { Text("STOP SHARING", fontWeight = FontWeight.ExtraBold) }
            } else {
                Button(
                    onClick = { ScreenShareService.reset(); ask() },
                    colors = ButtonDefaults.buttonColors(containerColor = Studio.Red),
                    modifier = Modifier.fillMaxWidth().height(54.dp)
                ) { Text("SHARE SCREEN", fontWeight = FontWeight.ExtraBold) }
                OutlinedButton(onClick = { leave() }, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                    Text("BACK", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

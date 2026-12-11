package com.lifelive.streaming.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lifelive.streaming.BuildConfig

@Composable
fun HomeScreen(onDirector: () -> Unit, onCamera: () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF151024), Studio.Bg, Studio.Bg)))
            .safeDrawingPadding()
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth > 640.dp
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(14.dp).clip(CircleShape).background(Studio.Red))
                    Spacer(Modifier.width(10.dp))
                    Text("LIFE LIVE STREAMING", fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, letterSpacing = 3.sp)
                }
                Spacer(Modifier.height(6.dp))
                Text("Multi-camera control room for Facebook Live", color = Studio.Muted)
                UrduText("ایک سے زیادہ کیمروں کے ساتھ فیس بک لائیو", Modifier.widthIn(max = 420.dp))
                Spacer(Modifier.height(28.dp))

                val cards: @Composable (Modifier) -> Unit = { m ->
                    ModeCard(
                        icon = Icons.Filled.Tv,
                        title = "Director",
                        subtitle = "Main phone. See all cameras, switch with one tap and go live on Facebook.",
                        urdu = "مین فون: سب کیمرے دیکھیں، بدلیں اور لائیو جائیں",
                        accent = Studio.Red,
                        onClick = onDirector,
                        modifier = m
                    )
                }
                val camCard: @Composable (Modifier) -> Unit = { m ->
                    ModeCard(
                        icon = Icons.Filled.PhoneAndroid,
                        title = "Camera",
                        subtitle = "Turn this phone into a wireless camera for the director.",
                        urdu = "یہ فون وائرلیس کیمرہ بن جائے گا",
                        accent = Studio.Blue,
                        onClick = onCamera,
                        modifier = m
                    )
                }
                if (wide) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.widthIn(max = 860.dp)) {
                        cards(Modifier.weight(1f))
                        camCard(Modifier.weight(1f))
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.widthIn(max = 480.dp)) {
                        cards(Modifier.fillMaxWidth())
                        camCard(Modifier.fillMaxWidth())
                    }
                }
                Spacer(Modifier.height(24.dp))
                Text(
                    "iPhones don't need the app: scan the director's QR code with the iPhone camera.",
                    color = Studio.Muted, fontSize = 12.sp
                )
                UrduText("آئی فون پر ایپ کی ضرورت نہیں — ڈائریکٹر کا QR کوڈ اسکین کریں", Modifier.widthIn(max = 480.dp))
                Spacer(Modifier.height(8.dp))
                Text("v${BuildConfig.VERSION_NAME}", color = Color(0xFF4A5164), fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun ModeCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    urdu: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Studio.Panel)
            .border(1.dp, Studio.Line, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(22.dp)
    ) {
        Box(
            Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(accent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) { Icon(icon, null, tint = accent, modifier = Modifier.size(28.dp)) }
        Spacer(Modifier.height(14.dp))
        Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp)
        Spacer(Modifier.height(4.dp))
        Text(subtitle, color = Studio.Muted, fontSize = 14.sp)
        UrduText(urdu)
    }
}

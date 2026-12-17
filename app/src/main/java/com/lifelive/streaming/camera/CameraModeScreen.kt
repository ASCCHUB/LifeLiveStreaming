package com.lifelive.streaming.camera

import android.annotation.SuppressLint
import android.net.Uri
import android.net.http.SslError
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import androidx.activity.compose.rememberLauncherForActivityResult
import com.lifelive.streaming.ui.Studio
import com.lifelive.streaming.ui.UrduText

/**
 * Camera mode for Android phones. It uses exactly the same camera page that iPhones open
 * in Safari (served by the director), hosted in a WebView. The director can be found
 * automatically on the Wi-Fi, by QR code, or by typing its address and code.
 */
@Composable
fun CameraModeScreen(onExit: () -> Unit) {
    val context = LocalContext.current
    val discovery = remember { DirectorDiscovery(context) }
    val found by discovery.found.collectAsState()
    var url by rememberSaveable { mutableStateOf<String?>(null) }
    var screenUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var scanForScreen by rememberSaveable { mutableStateOf(false) }
    var manualHost by rememberSaveable { mutableStateOf("") }
    var manualCode by rememberSaveable { mutableStateOf("") }
    var pickFor by remember { mutableStateOf<FoundDirector?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        discovery.start()
        onDispose { discovery.stop() }
    }

    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val text = result.contents ?: return@rememberLauncherForActivityResult
        val uri = Uri.parse(text)
        if (uri.scheme == "https" && uri.getQueryParameter("c") != null) {
            // The director's SCREEN code (s=1), or the Share screen button, shares this phone's screen.
            if (scanForScreen || uri.getQueryParameter("s") == "1") screenUrl = text else url = text
        } else {
            error = "That QR code is not from a Life Live Streaming director."
        }
    }

    val sharing = screenUrl
    if (sharing != null) {
        ScreenShareScreen(sharing, onClose = { screenUrl = null })
        return
    }

    val current = url
    if (current != null) {
        BackHandler { url = null }
        CameraWebView(current, onClose = { url = null })
        return
    }

    BackHandler { onExit() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Studio.Bg)
            .safeDrawingPadding()
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onExit) { Icon(Icons.Filled.ArrowBack, "Back", tint = Studio.Muted) }
                Text("Camera mode", fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
            }
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = {
                        scanForScreen = false
                        scanner.launch(
                            ScanOptions()
                                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                .setPrompt("Scan the QR code on the director phone")
                                .setBeepEnabled(false)
                                .setOrientationLocked(false)
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Studio.Red),
                    modifier = Modifier.fillMaxWidth().height(56.dp)
                ) {
                    Icon(Icons.Filled.QrCodeScanner, null)
                    Spacer(Modifier.width(10.dp))
                    Text("SCAN DIRECTOR QR CODE", fontWeight = FontWeight.ExtraBold)
                }
                UrduText("ڈائریکٹر فون پر Add camera کھولیں اور QR کوڈ اسکین کریں")
                OutlinedButton(
                    onClick = {
                        scanForScreen = true
                        scanner.launch(
                            ScanOptions()
                                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                .setPrompt("Scan the QR code from the director's SCREEN tile")
                                .setBeepEnabled(false)
                                .setOrientationLocked(false)
                        )
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) { Text("SHARE THIS PHONE'S SCREEN", fontWeight = FontWeight.Bold) }
                Text("For slides or photos on this phone: tap SCREEN on the director, then scan its code.",
                    color = Studio.Muted, fontSize = 12.sp)
                error?.let { Text(it, color = Studio.Red, fontSize = 13.sp) }

                Text("DIRECTORS ON THIS WI-FI", color = Studio.Muted, fontSize = 11.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
                if (found.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Studio.Muted)
                        Spacer(Modifier.width(10.dp))
                        Text("Searching… open Director mode on the main phone.", color = Studio.Muted, fontSize = 13.sp)
                    }
                } else {
                    for (d in found) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Studio.Panel)
                                .clickable { pickFor = d; manualHost = d.key }
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Filled.Tv, null, tint = Studio.Red)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(d.name, fontWeight = FontWeight.Bold)
                                Text(d.key, color = Studio.Muted, fontSize = 12.sp)
                            }
                            Text(if (pickFor == d) "SELECTED" else "CONNECT", color = Studio.Red, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }

                Text("OR TYPE IT IN", color = Studio.Muted, fontSize = 11.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = manualHost, onValueChange = { manualHost = it.trim() },
                    label = { Text("Director address (e.g. 192.168.1.20:8443)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = manualCode, onValueChange = { v -> manualCode = v.filter { it.isDigit() }.take(6) },
                    label = { Text("6-digit pairing code") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        val host = manualHost.removePrefix("https://").removePrefix("http://").trimEnd('/')
                        if (host.isBlank() || manualCode.length != 6) {
                            error = "Enter the director address and the 6-digit code."
                        } else {
                            val withPort = if (host.contains(':')) host else "$host:8443"
                            url = "https://$withPort/?c=$manualCode"
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) { Text("CONNECT", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun CameraWebView(url: String, onClose: () -> Unit) {
    val host = remember(url) { Uri.parse(url).host }
    Box(Modifier.fillMaxSize().background(Studio.Bg)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.allowFileAccess = false
                    keepScreenOn = true
                    webViewClient = object : WebViewClient() {
                        @SuppressLint("WebViewClientOnReceivedSslError")
                        override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                            // Only the director's own self-signed certificate on the local network is accepted.
                            val errHost = error?.url?.let { Uri.parse(it).host }
                            if (errHost != null && errHost == host) handler?.proceed() else handler?.cancel()
                        }

                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            return request?.url?.host != host
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onPermissionRequest(request: PermissionRequest?) {
                            request ?: return
                            val wanted = request.resources.filter { it == PermissionRequest.RESOURCE_VIDEO_CAPTURE }
                            if (wanted.isNotEmpty()) request.grant(wanted.toTypedArray()) else request.deny()
                        }
                    }
                    loadUrl(url)
                }
            },
            onRelease = { wv ->
                wv.stopLoading()
                wv.loadUrl("about:blank")
                wv.destroy()
            }
        )
        IconButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = 6.dp)
        ) { Icon(Icons.Filled.ArrowBack, "Leave camera mode", tint = Studio.Muted) }
    }
}

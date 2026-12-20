# Life Live Streaming

Multi-camera Facebook Live control room for Android. Up to **3 phones (iPhone or Android)** act as
wireless cameras over Wi-Fi; the **Android director phone** shows every camera, switches between
them with one tap and streams the selected camera to Facebook over RTMPS, without ever stopping the
broadcast.

---

## اردو میں رہنمائی

### APK کیسے بنے گی (مفت، GitHub سے)
1. github.com پر مفت اکاؤنٹ بنائیں۔
2. نیا repository بنائیں (نام: `LifeLiveStreaming`، **Private** رکھیں)۔
3. اس فولڈر کی **تمام فائلیں** (بشمول `.github` فولڈر) اپلوڈ کریں۔
4. GitHub پر **Actions** ٹیب کھولیں — "Build APK" خود چلنا شروع ہو جائے گا (10–15 منٹ)۔
5. مکمل ہونے پر **Releases** میں `LifeLiveStreaming-v1.0.x.apk` ملے گی۔ فون پر ڈاؤن لوڈ کر کے انسٹال کریں
   (اگر فون پوچھے تو "Install unknown apps" کی اجازت دیں)۔

### استعمال کا طریقہ
1. تمام فون **ایک ہی وائی فائی** سے جوڑیں۔
2. مین اینڈرائیڈ فون پر ایپ کھولیں ← **Director**۔
3. ⚙ Settings میں فیس بک کی **Stream Key** ڈالیں اور Save کریں۔
4. **+ CAMERA** دبائیں — QR کوڈ نظر آئے گا۔
5. **آئی فون:** عام کیمرہ ایپ سے QR اسکین کریں ← Safari کھلے گا۔
   "This Connection Is Not Private" آئے تو **Show Details ← visit this website ← Visit Website** دبائیں
   (یہ آپ کا اپنا ڈائریکٹر فون ہے)۔ کیمرہ کی اجازت دیں اور **Start camera** دبائیں۔
6. **اینڈرائیڈ کیمرہ فون:** یہی ایپ ← **Camera** ← QR اسکین کریں (یا خودکار لسٹ سے ڈائریکٹر چنیں)۔
7. ڈائریکٹر پر **GO LIVE** دبائیں۔ اب کیمرہ 1، 2، 3 یا D (ڈائریکٹر کا اپنا کیمرہ) پر ٹیپ کریں —
   فیس بک پر فوراً وہی کیمرہ نظر آئے گا اور لائیو نہیں رکے گا۔

### اہم مشورے
- کیمرہ فونز کی اسکرین آن رکھیں اور Safari/ایپ کو بند نہ کریں (آئی فون: Settings ← Display ← Auto-Lock ← Never)۔
- کیمرہ فونز کو چارجر پر لگا کر رکھیں۔
- انٹرنیٹ کی اپلوڈ اسپیڈ کم ہو تو 720p یا 480p استعمال کریں۔ اگر ویڈیو میں روشنی جھلملائے تو Settings میں 25 fps چنیں۔
- آواز ڈائریکٹر فون کے مائیک (یا اس میں لگے USB/وائرڈ مائیک) سے جاتی ہے، کیمرہ بدلنے پر آواز نہیں رکتی۔

---

## How it works

```
 iPhone / Android camera page ──WebRTC (H.264, local Wi-Fi)──┐
 iPhone / Android camera page ──WebRTC──────────────────────┤
 iPhone / Android camera page ──WebRTC──────────────────────┤   Director (Android)
 Director's own camera (Camera2) ───────────────────────────┤   FrameBus per slot ─► previews
                                                             └─► ProgramRenderer (GPU, fixed 30 fps clock)
                                                                      │  one tap = move sink to another bus
 Director microphone ─► AAC ──────────────────────────────────────┐  ▼
                                                     H.264 MediaCodec encoder
                                                                   └─► RtmpClient ─► rtmps://live-api-s.facebook.com
```

* **Seamless switching** – the encoder and the RTMPS connection never restart. Switching just changes
  which camera bus feeds the program renderer, which holds the last frame if a camera hiccups, so
  Facebook never sees a gap. Audio is independent of video.
* **Transitions** – Settings › Camera switch: a crossfade (0.3 to 2 s) or a hard cut. During a fade both
  cameras keep moving and are blended on the GPU. A hard cut starts the new camera with a fresh keyframe.
* **Pairing** – the director runs a small HTTPS server (port 8443) with a per-device certificate
  (required for camera access in Safari). Cameras join with a 6-digit code (QR code or typed),
  brute-force protected. Android cameras can also find the director automatically (mDNS).
* **Quality** – Settings › Output offers 480p, 720p and 1080p at 25, 30 or 60 fps. The camera phones
  follow the director's choice automatically. The screen shows the upload speed each choice needs.
* **Reconnection** – camera phones re-negotiate automatically after Wi-Fi drops and keep the same
  camera number; the RTMPS output retries for as long as needed and adapts bitrate on congestion.
* **Security** – stream key encrypted with an Android Keystore AES-GCM key; the camera page only
  accepts the director's own certificate inside the in-app WebView.

## Projector screen

The director can switch to the projector picture (slides, a video, a laptop screen) like any camera.
On the computer that feeds the projector, open the camera address from the **Connect cameras** screen in
Chrome or Edge, accept the certificate warning, pick **Share screen** and press Start. The browser asks
which screen or window to share; it then shows up as **SCREEN** (button **S**) on the director.
The SCREEN tile appears on the director once a screen is shared, so the control room normally shows
only the cameras.

An Android phone can share its screen too: open Life Live Streaming › **Camera mode** › **Share this
phone's screen**, scan the SCREEN tile's QR code and tap **Start now**. iPhones can't share their screen
this way, and an HDMI capture card is not supported yet.

## Show the program on a projector / big screen (output)

The other direction: press **SCREEN** in the director's control bar and scan the QR code with the laptop,
TV or tablet connected to the projector (or type the address in its browser). After the certificate
warning, the page shows the live **PROGRAM** picture full screen — in the same landscape shape as
Facebook, with each camera cropped the same way — and follows every camera switch. Click once for full screen. Up to 4 screens at a time; no sound is sent
(the room already hears the speakers).

پروجیکٹر پر لائیو تصویر دکھانے کے لیے ڈائریکٹر پر **SCREEN** دبائیں اور پروجیکٹر والے لیپ ٹاپ/ٹی وی سے QR اسکین کریں۔

## Project layout

| Path | What |
|---|---|
| `director/DirectorEngine.kt` | slots, switching, pairing API, broadcast control |
| `director/WebRtcHub.kt` | receives camera video (WebRTC), director camera |
| `director/ProgramRenderer.kt` | the program bus: GPU scaling + constant-fps feed to the encoder |
| `director/Encoders.kt`, `LiveOutput.kt` | H.264 + AAC encoders, RTMPS client, retry, adaptive bitrate |
| `director/SignalServer.kt`, `CertManager.kt` | HTTPS signalling server + TLS certificate |
| `assets/web/camera.html` | the camera app (runs in Safari / Chrome / in-app WebView) |
| `camera/` | Android camera mode (QR scan, Wi-Fi discovery, WebView) |
| `ui/` | Jetpack Compose control room |

## Build locally

Android Studio (Ladybug or newer) → Open the folder → Build › Build APK(s).  
Command line: `./gradlew assembleRelease` → `app/build/outputs/apk/release/app-release.apk`.

### Signing key

Release APKs are signed with `keystore/lifelive-release-v2.p12`. Its password is never in the code:
GitHub reads it from the `SIGNING_PASSWORD` secret. One-time setup:

1. Make the repository private (Settings › General › Danger zone › Change visibility).
2. Add a secret named `SIGNING_PASSWORD` (Settings › Secrets and variables › Actions › New repository secret)
   with a long password of your own. Keep a copy somewhere safe, such as a password manager.
3. Run Actions › **Create signing key** › Run workflow. It makes the key, saves it in `keystore/`
   and builds a signed release.

Every future update must be signed with this same key, so never delete the key file or lose the
password. Without them, builds still work but are unsigned test builds and are not published.

To build a signed APK on your own computer, add `signingPassword=...` to `~/.gradle/gradle.properties`
(never to the project).

The old key (`keystore/lifelive-release.jks`) was public and is retired. Apps signed with it must be
uninstalled once before installing a build signed with the new key.

## Facebook

Uses the stream key from Facebook Live Producer (Page › Live video › Streaming software).
The default server is `rtmps://live-api-s.facebook.com:443/rtmp/`. Any other RTMP/RTMPS server
(YouTube, a restream service…) works too by changing the server URL in Settings.

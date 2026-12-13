package com.lifelive.streaming.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.lifelive.streaming.director.AudioMode
import com.lifelive.streaming.director.FrameRate
import com.lifelive.streaming.director.Quality
import com.lifelive.streaming.director.StudioSettings
import com.lifelive.streaming.director.Transition
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores studio settings. The Facebook stream key is encrypted with an AES key that lives
 * in the Android Keystore (hardware-backed on most phones), never in plain text.
 */
class SettingsRepo(context: Context) {
    private val prefs = context.getSharedPreferences("studio", Context.MODE_PRIVATE)

    fun load(): StudioSettings = StudioSettings(
        rtmpUrl = prefs.getString("rtmpUrl", null) ?: StudioSettings.FACEBOOK_RTMPS,
        streamKey = prefs.getString("streamKeyEnc", null)?.let { SecureBox.decrypt(it) } ?: "",
        quality = enumOr(prefs.getString("quality", null), Quality.HD720),
        frameRate = enumOr(prefs.getString("frameRate", null), FrameRate.FPS30),
        portrait = prefs.getBoolean("portrait", false),
        fill = prefs.getBoolean("fill", true),
        audioMode = enumOr(prefs.getString("audioMode", null), AudioMode.CAMCORDER),
        noiseSuppression = prefs.getBoolean("noiseSuppression", false),
        transition = enumOr(prefs.getString("transition", null), Transition.FADE_MEDIUM),
        audioDelayMs = prefs.getInt("audioDelayMs", StudioSettings.DEFAULT_AUDIO_DELAY_MS)
            .coerceIn(0, StudioSettings.MAX_AUDIO_DELAY_MS),
    )

    fun save(s: StudioSettings) {
        prefs.edit()
            .putString("rtmpUrl", s.rtmpUrl)
            .putString("streamKeyEnc", if (s.streamKey.isBlank()) null else SecureBox.encrypt(s.streamKey))
            .putString("quality", s.quality.name)
            .putString("frameRate", s.frameRate.name)
            .putBoolean("portrait", s.portrait)
            .putBoolean("fill", s.fill)
            .putString("audioMode", s.audioMode.name)
            .putBoolean("noiseSuppression", s.noiseSuppression)
            .putInt("audioDelayMs", s.audioDelayMs)
            .putString("transition", s.transition.name)
            .apply()
    }

    /** 6-digit pairing code, kept between app starts so already-paired phones can rejoin. */
    fun pairingCode(): String {
        prefs.getString("pairingCode", null)?.let { return it }
        return newPairingCode()
    }

    fun newPairingCode(): String {
        val code = (SecureRandom().nextInt(900_000) + 100_000).toString()
        prefs.edit().putString("pairingCode", code).apply()
        return code
    }

    private inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
        name?.let { n -> enumValues<T>().firstOrNull { it.name == n } } ?: default
}

object SecureBox {
    private const val ALIAS = "lifelive_stream_key"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    fun encrypt(plain: String): String? = try {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
    } catch (_: Throwable) {
        null
    }

    fun decrypt(stored: String): String? = try {
        val parts = stored.split(":")
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ct = Base64.decode(parts[1], Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        String(c.doFinal(ct), Charsets.UTF_8)
    } catch (_: Throwable) {
        null
    }
}

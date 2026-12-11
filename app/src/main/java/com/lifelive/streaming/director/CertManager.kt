package com.lifelive.streaming.director

import android.content.Context
import android.util.Log
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import javax.net.ssl.KeyManagerFactory

/**
 * Browsers (Safari on iPhone included) only allow camera access on HTTPS pages.
 * The director phone therefore serves the camera page over HTTPS with its own certificate,
 * generated once on the device for its current Wi-Fi IP address. It is kept between
 * sessions so phones only have to accept it once; a new one is made when the IP changes.
 *
 * The certificate follows Apple's rules for TLS server certs (SAN, serverAuth EKU,
 * < 825 days validity, RSA 2048 + SHA-256), otherwise iOS refuses to connect at all.
 */
object CertManager {
    private const val TAG = "CertManager"
    private val PASSWORD = "lifelive-local".toCharArray()
    private const val VALID_DAYS = 800L
    private const val DAY_MS = 86_400_000L

    data class Loaded(val keyStore: KeyStore, val keyManagerFactory: KeyManagerFactory, val sha256: String)

    @Synchronized
    fun load(context: Context, ip: String): Loaded {
        val dir = File(context.filesDir, "tls").apply { mkdirs() }
        val keyFile = File(dir, "key.der")
        val certFile = File(dir, "cert.der")
        val ipFile = File(dir, "ip.txt")

        var key: PrivateKey? = null
        var cert: X509Certificate? = null
        if (keyFile.exists() && certFile.exists() && ipFile.exists() && ipFile.readText() == ip) {
            try {
                key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                cert = CertificateFactory.getInstance("X.509")
                    .generateCertificate(ByteArrayInputStream(certFile.readBytes())) as X509Certificate
                if (cert.notAfter.time - System.currentTimeMillis() < 30 * DAY_MS) {
                    key = null; cert = null
                }
            } catch (t: Throwable) {
                Log.w(TAG, "stored certificate unusable, regenerating", t)
                key = null; cert = null
            }
        }
        if (key == null || cert == null) {
            val generated = generate(ip)
            key = generated.first
            cert = generated.second
            keyFile.writeBytes(key.encoded)
            certFile.writeBytes(cert.encoded)
            ipFile.writeText(ip)
        }

        val ks = KeyStore.getInstance(KeyStore.getDefaultType())
        ks.load(null, null)
        ks.setKeyEntry("tls", key, PASSWORD, arrayOf(cert))
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, PASSWORD)
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        val fingerprint = digest.take(6).joinToString(":") { "%02X".format(it) }
        return Loaded(ks, kmf, fingerprint)
    }

    private fun generate(ip: String): Pair<PrivateKey, X509Certificate> {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048, SecureRandom())
        val kp = kpg.generateKeyPair()
        val now = System.currentTimeMillis()
        val name = X500Name("CN=Life Live Streaming Director, O=Life Live Streaming")
        val builder = JcaX509v3CertificateBuilder(
            name,
            BigInteger(63, SecureRandom()).add(BigInteger.ONE),
            Date(now - DAY_MS),
            Date(now + VALID_DAYS * DAY_MS),
            name,
            kp.public,
        )
        val sans = GeneralNames(
            arrayOf(
                GeneralName(GeneralName.iPAddress, ip),
                GeneralName(GeneralName.dNSName, "lifelive.local"),
            )
        )
        builder.addExtension(Extension.subjectAlternativeName, false, sans)
        builder.addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth))
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(false))
        builder.addExtension(
            Extension.keyUsage, true,
            KeyUsage(KeyUsage.digitalSignature or KeyUsage.keyEncipherment)
        )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(kp.private)
        val holder = builder.build(signer)
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(holder.encoded)) as X509Certificate
        return kp.private to cert
    }
}

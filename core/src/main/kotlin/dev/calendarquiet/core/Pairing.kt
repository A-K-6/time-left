package dev.calendarquiet.core

import com.google.zxing.*
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.common.HybridBinarizer
import okhttp3.tls.HeldCertificate
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.*

object PairingQr {
    fun pixels(text: String, size: Int): IntArray {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        return IntArray(size * size) { if (matrix[it % size, it / size]) 0xff000000.toInt() else -1 }
    }
    fun read(pixels: IntArray, width: Int, height: Int): String {
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(width, height, pixels)))
        return com.google.zxing.qrcode.QRCodeReader().decode(bitmap).text
    }
}

internal fun File.atomicPrivateWrite(write: (java.io.OutputStream) -> Unit) {
    val tmp = Files.createTempFile(parentFile.toPath(), "nearby", ".tmp")
    try {
        Files.newOutputStream(tmp).use(write)
        Files.move(tmp, toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally { Files.deleteIfExists(tmp) }
}

internal fun digest(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding()
    .encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes))

internal class Identity(directory: File) {
    private val file = directory.resolve("nearby.pem")
    private val credentials = if (file.exists()) HeldCertificate.decode(file.readText()) else {
        HeldCertificate.Builder().commonName("Time Left").ecdsa256()
            .duration(3650, TimeUnit.DAYS).build().also { cert ->
                file.atomicPrivateWrite { it.write((cert.certificatePem() + cert.privateKeyPkcs8Pem()).toByteArray()) }
            }
    }
    val id = digest(credentials.certificate.encoded)
    private val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
        val store = KeyStore.getInstance(KeyStore.getDefaultType())
        store.load(null, null)
        store.setKeyEntry("device", credentials.keyPair.private, charArrayOf(), arrayOf(credentials.certificate))
        init(store, charArrayOf())
    }.keyManagers

    // Self-signed identities. Only the invitation window can admit a new client
    // to the pairing exchange. State transfer always requires saved approval.
    fun context(expected: String?, admitClient: (String) -> Boolean): SSLContext {
        val pins = object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            private fun verify(chain: Array<X509Certificate>, accept: (String) -> Boolean) {
                val cert = chain.firstOrNull() ?: throw CertificateException()
                cert.checkValidity()
                if (!accept(digest(cert.encoded))) throw CertificateException("Unpaired device")
            }
            override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = verify(chain, admitClient)
            override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) =
                verify(chain) { it == expected }
        }
        return SSLContext.getInstance("TLS").apply { init(keys, arrayOf(pins), null) }
    }
}

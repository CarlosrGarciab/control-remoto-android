package com.carlos.controltele

import android.content.Context
import android.annotation.SuppressLint
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.GeneralSecurityException
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

internal data class TvDevice(
    val name: String,
    val host: String,
    val serviceName: String,
)

internal data class SavedTelevision(
    val name: String,
    val host: String,
    val certificateFingerprint: String,
)

internal class AndroidTvRemoteClient(context: Context) {
    private val appContext = context.applicationContext
    private val keyAlias = "controltele-client"
    private val identityFile = File(appContext.filesDir, "remote-client-identity.p12")

    fun beginPairing(device: TvDevice): PairingSession {
        val observedCertificate = AtomicReference<X509Certificate?>()
        val socket = openTlsSocket(device.host, 6467, expectedFingerprint = null, observedCertificate)
        try {
            val input = DataInputStream(socket.inputStream)
            val output = DataOutputStream(socket.outputStream)

            val request = ProtoWriter()
                .string(1, "atvremote")
                .string(2, "Control Tele")
                .toByteArray()
            writeDelimited(output, outerMessage(10, request))
            requireResponse(readDelimited(input), expectedField = 11)

            val encoding = ProtoWriter().int(1, 3).int(2, 6).toByteArray()
            val options = ProtoWriter()
                .bytes(1, encoding)
                .int(3, 1)
                .toByteArray()
            writeDelimited(output, outerMessage(20, options))
            requireResponse(readDelimited(input), expectedField = 20)

            val configuration = ProtoWriter()
                .bytes(1, encoding)
                .int(2, 1)
                .toByteArray()
            writeDelimited(output, outerMessage(30, configuration))
            requireResponse(readDelimited(input), expectedField = 31)

            socket.soTimeout = 120_000
            val certificate = observedCertificate.get()
                ?: throw IOException("El televisor no presentó un certificado TLS.")
            return PairingSession(
                socket = socket,
                input = input,
                output = output,
                clientCertificate = clientKeyStore().getCertificate(keyAlias) as X509Certificate,
                serverCertificate = certificate,
            )
        } catch (error: IOException) {
            socket.close()
            throw error
        } catch (error: GeneralSecurityException) {
            socket.close()
            throw error
        }
    }

    fun connect(device: SavedTelevision): RemoteConnection {
        val socket = openTlsSocket(
            host = device.host,
            port = 6466,
            expectedFingerprint = device.certificateFingerprint,
            observedCertificate = AtomicReference(),
        )
        try {
            val connection = RemoteConnection(socket)
            connection.awaitReady()
            return connection
        } catch (error: IOException) {
            socket.close()
            throw error
        }
    }

    @SuppressLint("CustomX509TrustManager")
    private fun openTlsSocket(
        host: String,
        port: Int,
        expectedFingerprint: String?,
        observedCertificate: AtomicReference<X509Certificate?>,
    ): SSLSocket {
        val trustManager = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

            override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = Unit

            override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
                val certificate = chain.firstOrNull()
                    ?: throw CertificateException("El televisor no presentó un certificado.")
                observedCertificate.set(certificate)
                // Pairing confirms this first certificate using the TV's displayed code;
                // saved connections are subsequently restricted to its exact fingerprint.
                if (expectedFingerprint != null &&
                    !fingerprint(certificate).equals(expectedFingerprint, ignoreCase = true)
                ) {
                    throw CertificateException("El certificado del televisor cambió. Vuelve a emparejarlo.")
                }
            }
        }

        val keyStore = clientKeyStore()
        val keyManagerFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        keyManagerFactory.init(keyStore, null)
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(keyManagerFactory.keyManagers, arrayOf(trustManager), SecureRandom())

        val transport = Socket()
        try {
            transport.connect(InetSocketAddress(host, port), 8_000)
            transport.soTimeout = 10_000
            val secureSocket = sslContext.socketFactory.createSocket(transport, host, port, true) as SSLSocket
            secureSocket.useClientMode = true
            secureSocket.startHandshake()
            return secureSocket
        } catch (error: IOException) {
            transport.close()
            throw error
        }
    }

    @Synchronized
    private fun clientKeyStore(): KeyStore {
        val password = KEYSTORE_PASSWORD.toCharArray()
        val keyStore = KeyStore.getInstance("PKCS12")
        if (identityFile.exists()) {
            FileInputStream(identityFile).use { input -> keyStore.load(input, password) }
            if (keyStore.containsAlias(keyAlias)) return keyStore
            throw GeneralSecurityException("El certificado guardado del control no es válido.")
        }

        keyStore.load(null, password)
        val generator = KeyPairGenerator.getInstance("RSA")
        generator.initialize(2048, SecureRandom())
        val keyPair = generator.generateKeyPair()
        val certificate = createClientCertificate(keyPair)

        keyStore.setKeyEntry(keyAlias, keyPair.private, password, arrayOf(certificate))
        FileOutputStream(identityFile).use { output -> keyStore.store(output, password) }
        return keyStore
    }

    private fun fingerprint(certificate: X509Certificate): String =
        MessageDigest.getInstance("SHA-256")
            .digest(certificate.encoded)
            .joinToString("") { byte -> "%02x".format(byte) }

    private fun outerMessage(messageField: Int, message: ByteArray): ByteArray =
        ProtoWriter()
            .int(1, 2)
            .int(2, 200)
            .bytes(messageField, message)
            .toByteArray()

    private fun requireResponse(message: ByteArray, expectedField: Int) {
        val fields = ProtoReader(message).fields()
        val status = fields.firstOrNull { it.number == 2 }?.value
        if (status != 200L) {
            throw IOException("El televisor rechazó el emparejamiento (estado ${status ?: "desconocido"}).")
        }
        if (fields.none { it.number == expectedField && it.wireType == 2 }) {
            throw IOException("Respuesta inesperada del televisor durante el emparejamiento.")
        }
    }

    internal inner class PairingSession(
        private val socket: SSLSocket,
        private val input: DataInputStream,
        private val output: DataOutputStream,
        private val clientCertificate: X509Certificate,
        private val serverCertificate: X509Certificate,
    ) : Closeable {
        fun finish(pin: String): String {
            val normalizedPin = pin.trim().uppercase()
            if (!normalizedPin.matches(Regex("[0-9A-F]{6}"))) {
                throw IOException("Ingresa los 6 caracteres hexadecimales que muestra el televisor.")
            }

            val clientKey = clientCertificate.publicKey as? java.security.interfaces.RSAPublicKey
                ?: throw IOException("El certificado del control no usa RSA.")
            val serverKey = serverCertificate.publicKey as? java.security.interfaces.RSAPublicKey
                ?: throw IOException("El televisor presentó un certificado no compatible.")
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(unsignedBytes(clientKey.modulus))
            digest.update(unsignedBytes(clientKey.publicExponent))
            digest.update(unsignedBytes(serverKey.modulus))
            digest.update(unsignedBytes(serverKey.publicExponent))
            digest.update(hexBytes(normalizedPin.substring(2)))
            val secret = digest.digest()

            val displayedPrefix = normalizedPin.substring(0, 2).toInt(16)
            if ((secret[0].toInt() and 0xff) != displayedPrefix) {
                throw IOException("El código no coincide. Revisa el que aparece en el televisor.")
            }

            val secretMessage = ProtoWriter().bytes(1, secret).toByteArray()
            writeDelimited(output, outerMessage(40, secretMessage))
            requireResponse(readDelimited(input), expectedField = 41)
            socket.close()
            return fingerprint(serverCertificate)
        }

        override fun close() {
            socket.close()
        }
    }

    internal inner class RemoteConnection(private val socket: SSLSocket) : Closeable {
        private val input = DataInputStream(socket.inputStream)
        private val output = DataOutputStream(socket.outputStream)
        private val ready = CountDownLatch(1)
        private val failure = AtomicReference<IOException?>()
        private val writeLock = Any()
        private val activeFeatures = AtomicReference(0L)

        init {
            socket.soTimeout = 20_000
            Thread(::readMessages, "controltele-tv-reader").apply {
                isDaemon = true
                start()
            }
        }

        fun awaitReady() {
            if (!ready.await(10, TimeUnit.SECONDS)) {
                throw IOException("El televisor no respondió al iniciar el control remoto.")
            }
            failure.get()?.let { throw IOException("Se perdió la conexión con el televisor.", it) }
        }

        fun sendKey(keyCode: Int) {
            failure.get()?.let { throw IOException("No hay conexión con el televisor.", it) }
            val key = ProtoWriter().int(1, keyCode.toLong()).int(2, 3).toByteArray()
            sendRemoteMessage(10, key)
        }

        private fun readMessages() {
            try {
                while (!socket.isClosed) {
                    val message = try {
                        readDelimited(input)
                    } catch (_: java.net.SocketTimeoutException) {
                        continue
                    }
                    val fields = ProtoReader(message).fields()
                    when {
                        fields.any { it.number == 1 && it.wireType == 2 } -> {
                            val configure = fields.first { it.number == 1 && it.wireType == 2 }.bytes
                            val supported = ProtoReader(configure).fields()
                                .firstOrNull { it.number == 1 }?.value ?: 0L
                            val selected = supported and SUPPORTED_FEATURES
                            activeFeatures.set(selected)
                            val info = ProtoWriter()
                                .int(3, 1)
                                .string(4, "1")
                                .string(5, "atvremote")
                                .string(6, "1.0.0")
                                .toByteArray()
                            val response = ProtoWriter()
                                .int(1, selected)
                                .bytes(2, info)
                                .toByteArray()
                            sendRemoteMessage(1, response)
                        }
                        fields.any { it.number == 2 && it.wireType == 2 } -> {
                            val response = ProtoWriter()
                                .int(1, activeFeatures.get())
                                .toByteArray()
                            sendRemoteMessage(2, response)
                        }
                        fields.any { it.number == 8 && it.wireType == 2 } -> {
                            val ping = fields.first { it.number == 8 && it.wireType == 2 }.bytes
                            val value = ProtoReader(ping).fields().firstOrNull { it.number == 1 }?.value ?: 0L
                            sendRemoteMessage(9, ProtoWriter().int(1, value).toByteArray())
                        }
                        fields.any { it.number == 40 && it.wireType == 2 } -> ready.countDown()
                    }
                }
            } catch (error: IOException) {
                failure.set(error)
                ready.countDown()
            } finally {
                try {
                    socket.close()
                } catch (_: IOException) {
                    // The connection is already being torn down.
                }
            }
        }

        private fun sendRemoteMessage(messageField: Int, payload: ByteArray) {
            synchronized(writeLock) {
                writeDelimited(output, ProtoWriter().bytes(messageField, payload).toByteArray())
            }
        }

        override fun close() {
            socket.close()
        }
    }

    private fun unsignedBytes(value: BigInteger): ByteArray {
        val bytes = value.toByteArray()
        return if (bytes.size > 1 && bytes[0] == 0.toByte()) bytes.copyOfRange(1, bytes.size) else bytes
    }

    private fun hexBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { index ->
            hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }

    private companion object {
        const val KEYSTORE_PASSWORD = "ControlTeleLocalIdentity"
        const val SUPPORTED_FEATURES = 1L or 2L or 32L or 64L
    }
}

internal fun createClientCertificate(keyPair: KeyPair): X509Certificate {
    val now = System.currentTimeMillis()
    val subject = X500Name("CN=Control Tele")
    val certificateBuilder = JcaX509v3CertificateBuilder(
        subject,
        BigInteger(128, SecureRandom()),
        Date(now - TimeUnit.DAYS.toMillis(1)),
        Date(now + TimeUnit.DAYS.toMillis(3650)),
        subject,
        keyPair.public,
    )
        .addExtension(Extension.basicConstraints, false, BasicConstraints(false))
        .addExtension(
            Extension.subjectAlternativeName,
            false,
            GeneralNames(GeneralName(GeneralName.dNSName, "Control Tele")),
        )

    val certificate = JcaX509CertificateConverter()
        .getCertificate(certificateBuilder.build(JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private)))
    certificate.verify(keyPair.public)
    return certificate
}

internal data class ProtoField(
    val number: Int,
    val wireType: Int,
    val value: Long = 0,
    val bytes: ByteArray = byteArrayOf(),
)

internal class ProtoWriter {
    private val output = ByteArrayOutputStream()

    fun int(field: Int, value: Long): ProtoWriter {
        writeVarint((field shl 3).toLong())
        writeVarint(value)
        return this
    }

    fun bytes(field: Int, value: ByteArray): ProtoWriter {
        writeVarint(((field shl 3) or 2).toLong())
        writeVarint(value.size.toLong())
        output.write(value)
        return this
    }

    fun string(field: Int, value: String): ProtoWriter =
        bytes(field, value.toByteArray(StandardCharsets.UTF_8))

    fun toByteArray(): ByteArray = output.toByteArray()

    private fun writeVarint(value: Long) {
        var remaining = value
        while (remaining and -128L != 0L) {
            output.write(((remaining and 0x7f) or 0x80).toInt())
            remaining = remaining ushr 7
        }
        output.write(remaining.toInt())
    }
}

internal class ProtoReader(private val bytes: ByteArray) {
    fun fields(): List<ProtoField> {
        val fields = mutableListOf<ProtoField>()
        var offset = 0
        while (offset < bytes.size) {
            val tag = readVarint(bytes, offset)
            offset = tag.second
            val number = (tag.first ushr 3).toInt()
            val wireType = (tag.first and 7).toInt()
            if (number == 0) throw IOException("Mensaje del televisor no válido.")

            when (wireType) {
                0 -> {
                    val value = readVarint(bytes, offset)
                    fields += ProtoField(number, wireType, value.first)
                    offset = value.second
                }
                1 -> {
                    if (offset + 8 > bytes.size) throw IOException("Mensaje del televisor incompleto.")
                    offset += 8
                }
                2 -> {
                    val length = readVarint(bytes, offset)
                    offset = length.second
                    if (length.first > MAX_MESSAGE_SIZE || offset + length.first > bytes.size) {
                        throw IOException("Mensaje del televisor incompleto.")
                    }
                    val end = offset + length.first.toInt()
                    fields += ProtoField(number, wireType, bytes = bytes.copyOfRange(offset, end))
                    offset = end
                }
                5 -> {
                    if (offset + 4 > bytes.size) throw IOException("Mensaje del televisor incompleto.")
                    offset += 4
                }
                else -> throw IOException("Formato de mensaje del televisor no compatible.")
            }
        }
        return fields
    }

    private fun readVarint(buffer: ByteArray, start: Int): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        var offset = start
        while (offset < buffer.size && shift < 64) {
            val current = buffer[offset].toInt() and 0xff
            result = result or ((current and 0x7f).toLong() shl shift)
            offset++
            if (current and 0x80 == 0) return result to offset
            shift += 7
        }
        throw IOException("Mensaje del televisor incompleto.")
    }
}

internal fun writeDelimited(output: DataOutputStream, message: ByteArray) {
    if (message.size > MAX_MESSAGE_SIZE) throw IOException("El mensaje supera el tamaño permitido.")
    val prefix = ByteArrayOutputStream()
    var remaining = message.size.toLong()
    while (remaining and -128L != 0L) {
        prefix.write(((remaining and 0x7f) or 0x80).toInt())
        remaining = remaining ushr 7
    }
    prefix.write(remaining.toInt())
    synchronized(output) {
        output.write(prefix.toByteArray())
        output.write(message)
        output.flush()
    }
}

internal fun readDelimited(input: DataInputStream): ByteArray {
    var length = 0L
    var shift = 0
    while (shift < 35) {
        val current = input.read()
        if (current < 0) throw IOException("El televisor cerró la conexión.")
        length = length or ((current and 0x7f).toLong() shl shift)
        if (current and 0x80 == 0) {
            if (length > MAX_MESSAGE_SIZE) throw IOException("Mensaje del televisor demasiado grande.")
            val message = ByteArray(length.toInt())
            input.readFully(message)
            return message
        }
        shift += 7
    }
    throw IOException("Longitud del mensaje del televisor no válida.")
}

private const val MAX_MESSAGE_SIZE = 256 * 1024

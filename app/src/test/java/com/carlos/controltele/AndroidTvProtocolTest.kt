package com.carlos.controltele

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.KeyPairGenerator
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidTvProtocolTest {
    @Test
    fun generatedClientCertificateIsNotCertificateAuthority() {
        val keyPair = KeyPairGenerator.getInstance("RSA")
            .apply { initialize(2048) }
            .generateKeyPair()

        val certificate = createClientCertificate(keyPair)

        assertEquals(-1, certificate.basicConstraints)
        certificate.verify(keyPair.public)
    }

    @Test
    fun protoReaderDecodesVarintsAndLengthDelimitedFields() {
        val payload = byteArrayOf(0x00, 0x7f, 0xff.toByte())
        val encoded = ProtoWriter()
            .int(1, 150)
            .string(2, "Android TV")
            .bytes(3, payload)
            .toByteArray()

        val fields = ProtoReader(encoded).fields()

        assertEquals(listOf(1, 2, 3), fields.map { it.number })
        assertEquals(150L, fields[0].value)
        assertEquals("Android TV", fields[1].bytes.toString(Charsets.UTF_8))
        assertArrayEquals(payload, fields[2].bytes)
    }

    @Test
    fun delimitedMessagesRoundTripWithLengthPrefix() {
        val message = byteArrayOf(0x08, 0x01, 0x12, 0x02, 0x48, 0x69)
        val outputBytes = ByteArrayOutputStream()

        writeDelimited(DataOutputStream(outputBytes), message)

        assertArrayEquals(
            byteArrayOf(message.size.toByte()) + message,
            outputBytes.toByteArray(),
        )
        assertArrayEquals(
            message,
            readDelimited(DataInputStream(ByteArrayInputStream(outputBytes.toByteArray()))),
        )
    }

    @Test(expected = IOException::class)
    fun protoReaderRejectsTruncatedLengthDelimitedField() {
        ProtoReader(byteArrayOf(0x0a, 0x03, 0x01)).fields()
    }

    @Test(expected = IOException::class)
    fun delimitedReaderRejectsOversizedMessage() {
        readDelimited(DataInputStream(ByteArrayInputStream(byteArrayOf(0x81.toByte(), 0x80.toByte(), 0x10))))
    }
}

package com.sky.log.http

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class QuicSnifferTest {

    @Test
    fun parsesAQuicInitialHeader() {
        val dcid = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val scid = byteArrayOf(9, 10, 11, 12)
        val packet = byteArrayOf(
            0xC0.toByte(), 0, 0, 0, 1,
            8,
            *dcid,
            4,
            *scid,
            0,          // token length
            2,          // packet length
            0, 0,       // packet number / payload
        )
        val initial = QuicSniffer.parseInitial(packet)
        assertNotNull(initial)
        assertEquals(1, initial?.version)
        assertEquals("0102030405060708", initial?.destinationConnectionId)
        assertEquals("090a0b0c", initial?.sourceConnectionId)
    }

    @Test
    fun matchesRfc9001InitialKeys() {
        val dcid = hex("8394c8f03e515708")
        assertEquals("38762cf7f55934b34d179ae6a4c80cadccbb7f0a", hex(QuicSniffer.saltForTest()))
        assertEquals(
            "7db5df06e7a69e432496adedb00851923595221596ae2ae9fb8115c1e9ed0a44",
            hex(QuicSniffer.initialForTest(dcid)),
        )
        val (key, iv, hp) = QuicSniffer.clientKeysForTest(dcid)
        assertEquals("1f369613dd76d5467730efcbe3b1a22d", hex(key))
        assertEquals("fa044b2f42a3fd3b46fb255c", hex(iv))
        assertEquals("9f50449e04a0e810283a1e9933adedd2", hex(hp))
    }

    @Test
    fun ignoresShortHeaderPackets() {
        assertNull(QuicSniffer.parseInitial(byteArrayOf(0x40, 0, 0, 0, 1)))
    }

    private fun hex(value: String): ByteArray =
        value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun hex(value: ByteArray): String =
        value.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
}

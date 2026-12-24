package com.torve.android.ui.transfer

import org.junit.Assert.*
import org.junit.Test

class QrDeliveryTest {
    private val delivery = QrDelivery()
    private val codes = mutableListOf<String>()
    private var rejected = 0
    private val valid = "torve-signin:ABC123"

    private fun scan(vararg values: String) {
        delivery.offer(values.toList(), ::decodeTvSignInQr, { rejected++ }) { codes.add(it) }
    }

    @Test fun invalidThenValidInOneSession() {
        scan()
        scan("torve-pair:ABC123")
        scan("torve-signin:")
        scan("torve-signin:?")
        scan("torve-signin:ABC123extra")
        assertEquals(4, rejected)
        assertFalse(delivery.closed)
        scan(valid)
        scan(valid)
        assertEquals(listOf("ABC123"), codes)
    }

    @Test fun validCodeBesideAnUnrelatedCodeIsNotStarved() {
        scan("other", valid, valid)
        assertEquals(0, rejected)
        assertEquals(listOf("ABC123"), codes)
    }

    @Test fun cancelledSessionCannotClaimFromALateFrame() {
        delivery.cancel()
        scan(valid)
        assertTrue(codes.isEmpty())
    }

    @Test fun acceptedBeforeCallbackEvenOnReentry() {
        delivery.offer(listOf(valid), ::decodeTvSignInQr, { fail() }) { codes.add(it); scan(valid) }
        assertEquals(listOf("ABC123"), codes)
    }

    @Test fun otherScannerConsumersCanStillReceiveRawText() {
        delivery.offer(listOf("other", valid), { it }, { fail() }) { codes.add(it) }
        assertEquals(listOf("other"), codes)
    }
}

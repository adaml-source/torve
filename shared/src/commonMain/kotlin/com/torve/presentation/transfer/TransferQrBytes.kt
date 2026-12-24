package com.torve.presentation.transfer

/** Android and desktop render PNG here. Apple renders natively with CoreImage. */
expect object TransferQrBytes {
    fun renderPngBytes(payload: String): ByteArray
}

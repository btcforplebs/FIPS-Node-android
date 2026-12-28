package org.fips.node.ui

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.fips.node.PeerText
import org.junit.Assert.assertEquals
import org.junit.Test

class NpubQrTest {
    private val npub = "npub1qmc3cvfz0yu2hx96nq3gp55zdan2qclealn7xshgr448d3nh6lks7zel98"

    /** Drawn as the app draws it, read back by a scanner, and taken by Add a
     *  device. */
    @Test
    fun `the code scans back to the npub`() {
        val squares = NpubQr.squares(npub)
        val (scale, edge) = 6 to 24
        val side = squares.size * scale + 2 * edge
        val pixels = IntArray(side * side) { i ->
            val (x, y) = (i % side - edge) to (i / side - edge)
            val dark = x >= 0 && y >= 0 && squares.getOrNull(y / scale)?.getOrNull(x / scale) == true
            if (dark) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val image = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side, side, pixels)))
        val text = QRCodeReader().decode(image, mapOf(DecodeHintType.PURE_BARCODE to true)).text
        assertEquals(npub, text)
        assertEquals(PeerText(npub), PeerText.parse(text))
    }

    @Test
    fun `the npub under it is whole, on three lines`() {
        val lines = NpubQr.lines(npub).split("\n")
        assertEquals(3, lines.size)
        assertEquals(npub, lines.joinToString(""))
    }
}

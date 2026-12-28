package org.fips.node.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/** An npub as a QR code: the bare npub, which this app, the FIPS Node apps
 *  and Nostr apps all read. */
object NpubQr {
    /** The code's dark squares, row by row, without a white edge. */
    fun squares(npub: String): Array<BooleanArray> {
        val code = QRCodeWriter().encode(npub, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0))
        return Array(code.height) { y -> BooleanArray(code.width) { x -> code.get(x, y) } }
    }

    /** The npub on three even lines. */
    fun lines(npub: String): String = npub.chunked(21).joinToString("\n")
}

/** On Home, beside Copy. */
@Composable
fun ShowQrButton(npub: String) {
    var shows by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { shows = true }) {
        Text("Show QR", color = Look.cyan, fontSize = 13.sp, maxLines = 1)
    }
    if (shows) NpubQrDialog(npub) { shows = false }
}

@Composable
private fun NpubQrDialog(npub: String, onClose: () -> Unit) = Dialog(onDismissRequest = onClose) {
    val squares = remember(npub) { NpubQr.squares(npub) }
    Column(
        Modifier.background(Look.panel, RoundedCornerShape(20.dp)).verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Add this phone", color = Look.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.fillMaxWidth().semantics { heading() },
        )
        Canvas(
            // The white edge is what a camera needs to find the code on a dark page.
            Modifier.widthIn(max = 300.dp).fillMaxWidth().background(Color.White, Look.panelShape).padding(20.dp)
                .aspectRatio(1f).semantics { contentDescription = "QR code of this phone's npub" },
        ) {
            // Whole pixels, so no light lines show between the squares.
            val side = (size.width / squares.size).toInt().coerceAtLeast(1).toFloat()
            val edge = ((size.width - side * squares.size) / 2).toInt().toFloat()
            squares.forEachIndexed { y, row ->
                row.forEachIndexed { x, dark ->
                    if (dark) drawRect(Color.Black, Offset(edge + x * side, edge + y * side), Size(side, side))
                }
            }
        }
        Text(
            NpubQr.lines(npub), color = Look.textQuiet, fontFamily = Look.mono, fontSize = 12.sp,
            lineHeight = 17.sp, textAlign = TextAlign.Center,
        )
        Text(
            "On the other device, open Peers, tap Add a device, then Scan QR code, and point it at this code. " +
                "On an iPhone, tap Add to My Devices, then the camera.",
            color = Look.textQuiet, fontSize = 14.sp, lineHeight = 20.sp,
        )
        Button(
            onClick = onClose,
            colors = ButtonDefaults.buttonColors(containerColor = Look.cyan, contentColor = Look.page),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Done") }
    }
}

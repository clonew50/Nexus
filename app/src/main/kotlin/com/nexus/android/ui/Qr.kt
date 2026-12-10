package com.nexus.android.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

/**
 * Renders [text] as a QR bitmap. zxing core is the only dependency; no camera
 * or network service is involved.
 */
@Composable
fun QrImage(text: String, size: Int = 512, modifier: Modifier = Modifier) {
    val bitmap: Bitmap = remember(text, size) { qrBitmap(text, size) }
    Image(bitmap = bitmap.asImageBitmap(), contentDescription = text, modifier = modifier)
}

fun qrBitmap(text: String, size: Int = 512): Bitmap {
    val bits = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
    for (x in 0 until size) {
        for (y in 0 until size) {
            bitmap.setPixel(x, y, if (bits.get(x, y)) Color.BLACK else Color.WHITE)
        }
    }
    return bitmap
}
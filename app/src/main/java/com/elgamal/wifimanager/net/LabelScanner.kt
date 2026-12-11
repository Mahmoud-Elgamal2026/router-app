package com.elgamal.wifimanager.net

import android.content.Context
import android.net.Uri
import com.elgamal.wifimanager.core.LabelInfo
import com.elgamal.wifimanager.core.LabelParser
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await

/** Reads the router sticker on the phone itself (ML Kit, no internet). The photo is never kept. */
object LabelScanner {
    suspend fun scan(context: Context, uri: Uri): LabelInfo {
        val image = InputImage.fromFilePath(context, uri)
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val barcodes = BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
        try {
            val text = recognizer.process(image).await()
            val qr = runCatching { barcodes.process(image).await() }.getOrDefault(emptyList())
            // Read top to bottom, then left to right, so a value printed under its label comes next.
            val lines = text.textBlocks.flatMap { it.lines }
                .sortedWith(compareBy({ (it.boundingBox?.top ?: 0) / 12 }, { it.boundingBox?.left ?: 0 }))
                .map { it.text }
            return LabelParser.parse(lines, qr.mapNotNull { it.rawValue })
        } finally {
            recognizer.close(); barcodes.close()
        }
    }
}

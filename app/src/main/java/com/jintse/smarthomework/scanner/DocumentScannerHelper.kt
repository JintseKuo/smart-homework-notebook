package com.jintse.smarthomework.scanner

import android.app.Activity
import android.content.IntentSender
import android.net.Uri
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult

/**
 * Wraps Google ML Kit Document Scanner for automatic textbook edge detection,
 * perspective correction, and multi-page capture.
 */
object DocumentScannerHelper {

    fun buildOptions(maxPages: Int = 30): GmsDocumentScannerOptions =
        GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(maxPages)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()

    fun getStartScanIntentSender(
        activity: Activity,
        maxPages: Int = 30,
        onReady: (IntentSender) -> Unit,
        onError: (Exception) -> Unit,
    ) {
        val scanner = GmsDocumentScanning.getClient(buildOptions(maxPages))
        scanner.getStartScanIntent(activity)
            .addOnSuccessListener { intentSender -> onReady(intentSender) }
            .addOnFailureListener { e -> onError(e) }
    }

    fun extractScannedPageUris(data: android.content.Intent?): List<Uri> {
        val result = GmsDocumentScanningResult.fromActivityResultIntent(data) ?: return emptyList()
        return result.pages?.map { it.imageUri } ?: emptyList()
    }
}

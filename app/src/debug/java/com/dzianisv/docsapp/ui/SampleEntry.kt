package com.dzianisv.docsapp.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag

/**
 * DEBUG builds only: the sample-receipt entry point the emulator smoke
 * suite drives (it runs the real OCR -> naming pipeline on a generated
 * receipt, so the test needs no real file). The release source set
 * defines this same composable as an empty body — no sample/demo
 * affordance ships in the release APK (v0.1.12; Den's phone screenshot
 * of v0.1.6 showed "Try sample receipt" in the production Inbox, and it
 * was still there in v0.1.11).
 */
@Composable
fun SampleEntryButton(vm: AppViewModel) {
    OutlinedButton(
        border = SketchBorder,
        onClick = { vm.ingestSampleReceipt() },
        modifier = Modifier.fillMaxWidth().testTag("sample_button")
    ) {
        Icon(Icons.Filled.ReceiptLong, contentDescription = null)
        Text("Try sample receipt")
    }
}

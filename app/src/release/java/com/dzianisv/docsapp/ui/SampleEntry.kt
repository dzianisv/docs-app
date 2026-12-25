package com.dzianisv.docsapp.ui

import androidx.compose.runtime.Composable

/**
 * RELEASE builds: no sample/demo affordance ships. The debug source
 * set defines this same composable with the real "Try sample receipt"
 * button for the emulator smoke suite (v0.1.12).
 */
@Composable
fun SampleEntryButton(vm: AppViewModel) {
    // Intentionally empty in release builds.
}

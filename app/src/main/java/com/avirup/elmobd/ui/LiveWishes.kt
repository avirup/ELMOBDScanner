package com.avirup.elmobd.ui

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.avirup.elmobd.engine.ScannerRepository
import com.avirup.elmobd.engine.Wanted

// Asks for these values as long as the screen is visible.
@Composable
internal fun Ask(scanner: ScannerRepository, wanted: Wanted) {
    val activity = LocalContext.current as? Activity
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(scanner, owner, wanted) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { scanner.want(wanted) }
    }
    // While the phone is turned the wishes stay, or every value would go blank for a moment.
    LifecycleStartEffect(scanner, owner) {
        onStopOrDispose { if (activity?.isChangingConfigurations != true) scanner.want(Wanted()) }
    }
}

@Composable
internal fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

package io.ripiano.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext

/**
 * Counts the one-time secrets on screen (a new API or agent token, the two-step setup key and QR, recovery codes):
 * the window is secure (no screenshots, screen recording, or recent-apps preview) while at least one is shown.
 */
internal class NativeSecureCount {
    var shown = 0
        private set

    /** Returns true when the window must now become secure. */
    fun acquire(): Boolean = (++shown == 1)

    /** Returns true when the last secret went away and the window may be ordinary again. */
    fun release(): Boolean {
        if (shown == 0) return false
        return --shown == 0
    }
}

private val secureCounts = java.util.WeakHashMap<Window, NativeSecureCount>()

/** Marks the window secure for as long as the calling composable shows a one-time secret. */
@Composable
internal fun SecureWhileShown() {
    val context = LocalContext.current
    DisposableEffect(context) {
        val window = context.findActivity()?.window
        if (window != null && secureCounts.getOrPut(window) { NativeSecureCount() }.acquire())
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            if (window != null && secureCounts[window]?.release() == true)
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

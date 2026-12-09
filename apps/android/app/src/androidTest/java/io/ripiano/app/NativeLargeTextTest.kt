package io.ripiano.app

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Renders the Library header, intake row, Filters/Saved/Select row, selection bar, and bottom bar at font scale 1.0, 1.3, and 2.0
 * in English and Italian on the device's own screen width. Every section must stay inside the screen; a screenshot
 * of each case is kept in the app's external files folder (large-text-<lang>-<scale>.png) for a visual check.
 */
@RunWith(AndroidJUnit4::class)
class NativeLargeTextTest {
    @Test fun libraryControlsStayOnScreenWithLargeText() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(NativeActivity::class.java).use { scenario ->
            for (language in listOf("en", "it")) for (scale in listOf(1f, 1.3f, 2f)) {
                val right = ConcurrentHashMap<String, Float>()
                var screenWidth = 0
                var folder: File? = null
                scenario.onActivity { activity ->
                    screenWidth = activity.window.decorView.width
                    folder = activity.getExternalFilesDir(null)
                    val config = Configuration(activity.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
                    val localized = activity.createConfigurationContext(config)
                    val state = NativeState()
                    activity.setContent {
                        val base = LocalDensity.current
                        CompositionLocalProvider(LocalDensity provides Density(base.density, scale),
                            LocalContext provides localized, LocalConfiguration provides config) {
                            RipianoTheme(nativeRipianoColors(NativeThemePreference.LIGHT, false)) {
                                Surface(Modifier.fillMaxSize()) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        fun Modifier.track(name: String) = onGloballyPositioned { right[name] = it.boundsInWindow().right }
                                        Column(Modifier.track("header")) { LibraryHeader(state, scale >= NATIVE_LARGE_TEXT_SCALE, {}, {}) {} }
                                        Column(Modifier.track("intake")) {
                                            LibraryIntakeRow(false, scale >= NATIVE_INTAKE_GRID_SCALE, {}, {}, {}) { ReadQrButton({}, it) }
                                        }
                                        Column(Modifier.track("filters")) { LibraryFilterRow(true, false, true, {}, {}, {}) }
                                        Column(Modifier.track("selection")) { LibrarySelectionBar(3, 120, false, {}, {}, {}) }
                                        Column(Modifier.track("navigation")) { LibraryNavigationBar("actions", true) {} }
                                    }
                                }
                            }
                        }
                    }
                }
                instrumentation.waitForIdleSync()
                Thread.sleep(400)
                instrumentation.waitForIdleSync()
                val shot: Bitmap? = instrumentation.uiAutomation.takeScreenshot()
                if (shot != null) folder?.let { dir ->
                    File(dir, "large-text-$language-$scale.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
                assertTrue("$language $scale: all sections laid out ($right)", right.keys.containsAll(listOf("header", "intake", "filters", "selection", "navigation")))
                right.forEach { (name, edge) -> assertTrue("$language $scale: $name runs off screen ($edge > $screenWidth)", edge <= screenWidth + 1) }
            }
        }
    }
}

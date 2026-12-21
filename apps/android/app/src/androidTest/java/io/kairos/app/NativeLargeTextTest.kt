package io.kairos.app

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import org.junit.Assert.assertFalse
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
                            KairosTheme(nativeKairosColors(NativeThemePreference.LIGHT, false)) {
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

    /**
     * The document tab row at font scale 1.0, 1.3, and 2.0 in English and Italian with the detail screen's padding:
     * for an owner every tab, More included (also when it names an open section), is on screen with a 48dp target,
     * its role, and its selected state, and More stays tappable; a share has no More at all.
     * Screenshots: document-tabs-<owner|owner-pages|shared>-<lang>-<scale>.png in the app's external files folder.
     */
    @Test fun documentTabsStayOnScreenWithLargeText() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        ActivityScenario.launch(NativeActivity::class.java).use { scenario ->
            for (language in listOf("en", "it")) for (scale in listOf(1f, 1.3f, 2f)) for (variant in listOf("owner", "owner-pages", "shared")) {
                var width = 0
                var height = 0
                var folder: File? = null
                var labels = emptyList<String>()
                var more = ""
                val access = if (variant == "shared") "view" else "owner"
                val open = if (variant == "owner-pages") "pages" else "preview"
                scenario.onActivity { activity ->
                    width = activity.window.decorView.width
                    height = activity.window.decorView.height
                    folder = activity.getExternalFilesDir(null)
                    val config = Configuration(activity.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
                    val localized = activity.createConfigurationContext(config)
                    labels = listOf(R.string.preview, R.string.tab_details, R.string.notes, R.string.tab_history).map { localized.getString(it) }
                    more = if (open == "pages") localized.getString(R.string.tab_more_open, localized.getString(R.string.tab_pages))
                        else localized.getString(R.string.tab_more)
                    val document = NativeDocument("d1", "Example bill", "ready", "", "", access, "v1", "none", "", "", false)
                    activity.setContent {
                        val base = LocalDensity.current
                        CompositionLocalProvider(LocalDensity provides Density(base.density, scale),
                            LocalContext provides localized, LocalConfiguration provides config) {
                            KairosTheme(nativeKairosColors(NativeThemePreference.LIGHT, false)) {
                                Surface(Modifier.fillMaxSize()) {
                                    Column(Modifier.padding(24.dp)) { DocumentTabs(document, open) {} }
                                }
                            }
                        }
                    }
                }
                instrumentation.waitForIdleSync()
                Thread.sleep(400)
                instrumentation.waitForIdleSync()
                val shot: Bitmap? = automation.takeScreenshot()
                if (shot != null) folder?.let { dir ->
                    File(dir, "document-tabs-$variant-$language-$scale.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
                val case = "$variant $language $scale"
                // A selected tab drops its click action (it is already open), so a tab is the nearest clickable or selected node.
                fun AccessibilityNodeInfo.isTabChip() = isClickable || isSelected || isCheckable
                fun walk(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> =
                    sequenceOf(node) + (0 until node.childCount).asSequence().mapNotNull { node.getChild(it) }.flatMap { walk(it) }
                fun find(text: String): AccessibilityNodeInfo? {
                    repeat(10) {
                        automation.rootInActiveWindow?.let { root -> walk(root) }
                            ?.firstOrNull { node -> node.text?.toString() == text && generateSequence(node) { it.parent }.any { it.isTabChip() } }
                            ?.let { return it }
                        Thread.sleep(100)
                    }
                    return null
                }
                fun assertShown(text: String, selected: Boolean) {
                    // The accessibility tree can lag one frame behind a new setContent, so wait for the expected state.
                    var chip: AccessibilityNodeInfo? = null
                    for (attempt in 0 until 20) {
                        chip = find(text)?.let { label -> generateSequence(label) { it.parent }.first { it.isTabChip() } }
                        if (chip != null && (chip.isSelected || chip.isChecked) == selected) break
                        Thread.sleep(100)
                    }
                    assertTrue("$case: $text is not in the tab row", chip != null)
                    chip!!
                    val bounds = Rect().also { chip.getBoundsInScreen(it) }
                    assertTrue("$case: $text is not visible", chip.isVisibleToUser)
                    assertTrue("$case: $text runs off screen ($bounds, ${width}x$height)",
                        bounds.left >= 0 && bounds.top >= 0 && bounds.right <= width + 1 && bounds.bottom <= height + 1)
                    assertTrue("$case: $text is under 48dp tall (${bounds.height()})",
                        bounds.height() >= (48 * instrumentation.targetContext.resources.displayMetrics.density).toInt() - 1)
                    assertFalse("$case: $text is announced as a checkbox", chip.className?.toString() == "android.widget.CheckBox")
                    // Compose reports a tab's role description on a small child node of the merged chip; More is a drop-down (Spinner).
                    val roleNodes = listOf(chip) + (0 until chip.childCount).mapNotNull { chip.getChild(it) }
                    if (text == more) assertTrue("$case: More is not announced as a drop-down list",
                        roleNodes.any { it.className?.toString() == "android.widget.Spinner" })
                    else assertTrue("$case: $text is not announced as a tab",
                        roleNodes.any { it.extras.getCharSequence("AccessibilityNodeInfo.roleDescription") != null })
                    // Tabs report selection as "selected"; Compose reports it as "checked" for other roles such as the More drop-down.
                    assertTrue("$case: $text selected state is wrong", (chip.isSelected || chip.isChecked) == selected)
                    if (text == more) assertTrue("$case: More cannot be opened", chip.isClickable)
                }
                labels.forEachIndexed { index, text -> assertShown(text, index == 0 && open == "preview") }
                if (access == "owner") assertShown(more, open == "pages")
                else assertTrue("$case: a share must not see More", find(more) == null)
            }
        }
    }
}

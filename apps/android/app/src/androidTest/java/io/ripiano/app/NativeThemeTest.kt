package io.ripiano.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.max
import kotlin.math.min

@RunWith(AndroidJUnit4::class)
class NativeThemeTest {
    @Test fun parsesThemePreferenceLikeThePwa() {
        assertEquals(NativeThemePreference.SYSTEM, NativeThemePreference.parse(null))
        assertEquals(NativeThemePreference.SYSTEM, NativeThemePreference.parse(""))
        assertEquals(NativeThemePreference.SYSTEM, NativeThemePreference.parse("sepia"))
        assertEquals(NativeThemePreference.LIGHT, NativeThemePreference.parse("light"))
        assertEquals(NativeThemePreference.DARK, NativeThemePreference.parse(" Dark "))
        assertEquals(NativeThemePreference.AMOLED, NativeThemePreference.parse("amoled"))
        NativeThemePreference.entries.forEach { assertEquals(it, NativeThemePreference.parse(it.value)) }
    }

    @Test fun systemThemeFollowsTheDevice() {
        assertEquals(NativeThemePreference.DARK, NativeThemePreference.SYSTEM.resolve(systemDark = true))
        assertEquals(NativeThemePreference.LIGHT, NativeThemePreference.SYSTEM.resolve(systemDark = false))
        assertEquals(NativeThemePreference.LIGHT, NativeThemePreference.LIGHT.resolve(systemDark = true))
        assertEquals(NativeThemePreference.AMOLED, NativeThemePreference.AMOLED.resolve(systemDark = false))
    }

    @Test fun parsesLanguagePreferenceAndLocaleTags() {
        assertEquals(NativeLanguagePreference.SYSTEM, NativeLanguagePreference.parse(null))
        assertEquals(NativeLanguagePreference.SYSTEM, NativeLanguagePreference.parse("fr"))
        assertEquals(NativeLanguagePreference.ITALIAN, NativeLanguagePreference.parse("it"))
        assertEquals(NativeLanguagePreference.ENGLISH, NativeLanguagePreference.parse("EN"))
        assertEquals(NativeLanguagePreference.SYSTEM, NativeLanguagePreference.fromLocaleTags(""))
        assertEquals(NativeLanguagePreference.ITALIAN, NativeLanguagePreference.fromLocaleTags("it-IT,en"))
        assertEquals(NativeLanguagePreference.ENGLISH, NativeLanguagePreference.fromLocaleTags("en-GB"))
        assertEquals(NativeLanguagePreference.SYSTEM, NativeLanguagePreference.fromLocaleTags("de-DE"))
        assertEquals("", NativeLanguagePreference.SYSTEM.tag)
        assertEquals("it", NativeLanguagePreference.ITALIAN.tag)
    }

    @Test fun storeKeepsThemeChoice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = NativeAppearanceStore(context)
        val before = store.theme
        try {
            store.theme = NativeThemePreference.AMOLED
            assertEquals(NativeThemePreference.AMOLED, NativeAppearanceStore(context).theme)
            store.theme = NativeThemePreference.LIGHT
            assertEquals(NativeThemePreference.LIGHT, NativeAppearanceStore(context).theme)
        } finally {
            store.theme = before
        }
    }

    @Test fun picksPalettes() {
        assertEquals(RipianoLight, nativeRipianoColors(NativeThemePreference.SYSTEM, systemDark = false))
        assertEquals(RipianoDark, nativeRipianoColors(NativeThemePreference.SYSTEM, systemDark = true))
        assertEquals(RipianoLight, nativeRipianoColors(NativeThemePreference.LIGHT, systemDark = true))
        assertEquals(RipianoAmoled, nativeRipianoColors(NativeThemePreference.AMOLED, systemDark = false))
        assertEquals(Color.Black, RipianoAmoled.background)
        assertNotEquals(Color.Black, RipianoDark.background)
        assertFalse(RipianoLight.dark)
        assertTrue(RipianoDark.dark && RipianoAmoled.dark)
        assertEquals(Color.Black, RipianoAmoled.scheme().background)
        assertEquals(RipianoDark.ink, RipianoDark.scheme().onSurface)
    }

    private fun contrast(a: Color, b: Color): Double {
        val l1 = a.luminance() + 0.05
        val l2 = b.luminance() + 0.05
        return (max(l1, l2) / min(l1, l2)).toDouble()
    }

    @Test fun textStaysReadableOnEveryPalette() {
        listOf(RipianoLight, RipianoDark, RipianoAmoled).forEach { colors ->
            listOf(colors.background, colors.card).forEach { surface ->
                assertTrue("ink on $surface", contrast(colors.ink, surface) >= 7)
                assertTrue("muted on $surface", contrast(colors.muted, surface) >= 4.5)
                assertTrue("accent on $surface", contrast(colors.accent, surface) >= 4.5)
                assertTrue("danger on $surface", contrast(colors.danger, surface) >= 4.5)
            }
            assertTrue("danger on its container", contrast(colors.danger, colors.dangerContainer) >= 4.5)
            assertTrue("accent on notice", contrast(colors.accent, colors.successContainer) >= 4.5)
            assertTrue("ink on warning", contrast(colors.ink, colors.warningContainer) >= 4.5)
            assertTrue("ink on selected", contrast(colors.ink, colors.selected) >= 4.5)
        }
    }
}

package io.ripiano.app

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.compose.material3.ColorScheme
import androidx.core.content.edit
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import java.util.Locale

// ---- Preferences ----

/** Theme choice, stored as the same values the PWA uses ("system", "light", "dark", "amoled"). */
internal enum class NativeThemePreference(val value: String) {
    SYSTEM("system"), LIGHT("light"), DARK("dark"), AMOLED("amoled");

    /** Light or one of the dark palettes, after following the device for [SYSTEM]. */
    fun resolve(systemDark: Boolean): NativeThemePreference = when (this) {
        SYSTEM -> if (systemDark) DARK else LIGHT
        else -> this
    }

    companion object {
        fun parse(raw: String?): NativeThemePreference = entries.firstOrNull { it.value == raw?.trim()?.lowercase() } ?: SYSTEM
    }
}

/** App language: follow the device, or force English or Italian. [tag] is the BCP 47 tag, empty for the device. */
internal enum class NativeLanguagePreference(val value: String, val tag: String) {
    SYSTEM("system", ""), ENGLISH("en", "en"), ITALIAN("it", "it");

    companion object {
        fun parse(raw: String?): NativeLanguagePreference = entries.firstOrNull { it.value == raw?.trim()?.lowercase() } ?: SYSTEM

        /** The choice behind Android's per-app locale list ("it-IT,en" → Italian); anything else follows the device. */
        fun fromLocaleTags(tags: String): NativeLanguagePreference {
            val first = tags.split(',').firstOrNull()?.trim().orEmpty()
            if (first.isEmpty()) return SYSTEM
            return when (Locale.forLanguageTag(first).language) {
                "en" -> ENGLISH
                "it" -> ITALIAN
                else -> SYSTEM
            }
        }
    }
}

/**
 * Appearance and language choices kept in SharedPreferences. On Android 13+ the language is applied with the
 * platform's per-app locale (LocaleManager), which the system also shows in Settings; older versions wrap the
 * activity context in [NativeAppearanceStore.localized].
 */
internal class NativeAppearanceStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var theme: NativeThemePreference
        get() = NativeThemePreference.parse(prefs.getString(KEY_THEME, null))
        set(value) { prefs.edit { putString(KEY_THEME, value.value) } }

    val language: NativeLanguagePreference
        get() = if (Build.VERSION.SDK_INT >= 33) {
            val manager = app.getSystemService(LocaleManager::class.java)
            manager?.applicationLocales?.toLanguageTags()?.let(NativeLanguagePreference::fromLocaleTags)
                ?: NativeLanguagePreference.parse(prefs.getString(KEY_LANGUAGE, null))
        } else NativeLanguagePreference.parse(prefs.getString(KEY_LANGUAGE, null))

    /** Saves and applies the language. Returns true when the caller must recreate the activity (Android 12 and older). */
    fun setLanguage(value: NativeLanguagePreference): Boolean {
        prefs.edit { putString(KEY_LANGUAGE, value.value) }
        if (Build.VERSION.SDK_INT >= 33) {
            app.getSystemService(LocaleManager::class.java)?.applicationLocales =
                if (value.tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(value.tag)
            return false
        }
        return true
    }

    companion object {
        private const val FILE = "ripiano.appearance"
        private const val KEY_THEME = "theme"
        private const val KEY_LANGUAGE = "language"

        /** Android 12 and older: a context using the stored language, or [base] unchanged for the device language. */
        fun localized(base: Context): Context {
            if (Build.VERSION.SDK_INT >= 33) return base
            val choice = NativeLanguagePreference.parse(
                base.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_LANGUAGE, null))
            if (choice.tag.isEmpty()) return base
            val locale = Locale.forLanguageTag(choice.tag)
            Locale.setDefault(locale)
            val configuration = Configuration(base.resources.configuration)
            configuration.setLocales(LocaleList(locale))
            return base.createConfigurationContext(configuration)
        }
    }
}

// ---- Colours ----

/** Colours outside Material's scheme: muted text, errors, notices, and cards, in light and dark variants. */
@Immutable
internal data class RipianoColors(
    val background: Color,
    val card: Color,
    val selected: Color,
    val accent: Color,
    val muted: Color,
    val danger: Color,
    val dangerContainer: Color,
    val successContainer: Color,
    val warningContainer: Color,
    val divider: Color,
    val ink: Color,
    val dark: Boolean,
)

internal val RipianoLight = RipianoColors(
    background = Color(0xFFF8F7F2), card = Color.White, selected = Color(0xFFE2EFE1), accent = Color(0xFF28563E),
    muted = Color(0xFF52685A), danger = Color(0xFFA34F44), dangerContainer = Color(0xFFFFF0ED),
    successContainer = Color(0xFFE8F4E8), warningContainer = Color(0xFFFFF6E8), divider = Color(0xFFE5EBE2),
    ink = Color(0xFF20342D), dark = false,
)

/** The PWA's dark tokens (style.css): forest green on a deep green canvas. */
internal val RipianoDark = RipianoColors(
    background = Color(0xFF101A14), card = Color(0xFF1B291F), selected = Color(0xFF2C4D33), accent = Color(0xFF86C995),
    muted = Color(0xFFB3C6B5), danger = Color(0xFFF1AA9E), dangerContainer = Color(0xFF4D2C2B),
    successContainer = Color(0xFF24452B), warningContainer = Color(0xFF493B22), divider = Color(0xFF314638),
    ink = Color(0xFFE4EEE4), dark = true,
)

/** AMOLED: the dark palette on a pure black background with near-black cards. */
internal val RipianoAmoled = RipianoDark.copy(background = Color.Black, card = Color(0xFF0B100C),
    selected = Color(0xFF203D29), divider = Color(0xFF26382C))

internal fun nativeRipianoColors(preference: NativeThemePreference, systemDark: Boolean): RipianoColors =
    when (preference.resolve(systemDark)) {
        NativeThemePreference.DARK -> RipianoDark
        NativeThemePreference.AMOLED -> RipianoAmoled
        else -> RipianoLight
    }

internal fun RipianoColors.scheme(): ColorScheme = if (dark) darkColorScheme(
    primary = accent, onPrimary = Color(0xFF092010), primaryContainer = selected, onPrimaryContainer = ink,
    secondary = accent, onSecondary = Color(0xFF092010), secondaryContainer = selected, onSecondaryContainer = ink,
    background = background, onBackground = ink, surface = card, onSurface = ink,
    surfaceVariant = Color(0xFF263A2B), onSurfaceVariant = muted, surfaceContainerHigh = card,
    surfaceContainerHighest = Color(0xFF263A2B), surfaceContainer = card, surfaceContainerLow = card,
    error = danger, errorContainer = dangerContainer, outline = Color(0xFF5A785E), outlineVariant = divider,
) else lightColorScheme(
    primary = accent, secondary = accent, secondaryContainer = selected, onSecondaryContainer = ink,
    background = background, onBackground = ink, surface = card, onSurface = ink,
    error = danger, errorContainer = dangerContainer, outlineVariant = divider,
)

internal val LocalRipianoColors = staticCompositionLocalOf { RipianoLight }

/** Shorthand for the current [RipianoColors] in composables. */
internal object Tone {
    val card: Color @Composable @ReadOnlyComposable get() = LocalRipianoColors.current.card
    val selected: Color @Composable @ReadOnlyComposable get() = LocalRipianoColors.current.selected
    val accent: Color @Composable @ReadOnlyComposable get() = LocalRipianoColors.current.accent
    val muted: Color @Composable @ReadOnlyComposable get() = LocalRipianoColors.current.muted
    val danger: Color @Composable @ReadOnlyComposable get() = LocalRipianoColors.current.danger
    val dangerContainer: Color @Composable @ReadOnlyComposable get() = LocalRipianoColors.current.dangerContainer
    val successContainer: Color @Composable @ReadOnlyComposable get() = LocalRipianoColors.current.successContainer
    val warningContainer: Color @Composable @ReadOnlyComposable get() = LocalRipianoColors.current.warningContainer
    val divider: Color @Composable @ReadOnlyComposable get() = LocalRipianoColors.current.divider
    val ink: Color @Composable @ReadOnlyComposable get() = LocalRipianoColors.current.ink
    val background: Color @Composable @ReadOnlyComposable get() = LocalRipianoColors.current.background

    /** Printed labels are always dark ink on white paper, whatever the app theme (the web label's #183e32). */
    val labelInk: Int = 0xFF183E32.toInt()
    val labelPaper: Int = 0xFFFFFFFF.toInt()
    /** The light outline to cut along when a label is printed on an A4 sheet. */
    val labelCut: Int = 0xFFBBBBBB.toInt()
}

@Composable
internal fun RipianoTheme(colors: RipianoColors, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalRipianoColors provides colors) {
        MaterialTheme(colorScheme = colors.scheme(), content = content)
    }
}

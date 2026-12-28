package io.github.oluengo.mimamori.ui

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import io.github.oluengo.mimamori.R
import io.github.oluengo.mimamori.Store
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale

enum class Theme(@StringRes val label: Int) { AUTO(R.string.theme_system), LIGHT(R.string.theme_light), DARK(R.string.theme_dark) }

enum class Accent(@StringRes val label: Int, val light: Color, val lightSoft: Color, val dark: Color, val darkSoft: Color) {
    BLUE(R.string.accent_blue, Color(0xFF1D4ED8), Color(0xFFE1E9FC), Color(0xFF7EA6FF), Color(0xFF1B2542)),
    GREEN(R.string.accent_green, Color(0xFF0E7C6B), Color(0xFFDCEFEA), Color(0xFF3FBFA6), Color(0xFF1D332E)),
    VIOLET(R.string.accent_violet, Color(0xFF6D28D9), Color(0xFFEDE6FB), Color(0xFFA78BFA), Color(0xFF2A2142)),
    CORAL(R.string.accent_coral, Color(0xFFC2410C), Color(0xFFFDE9DF), Color(0xFFFF8A5B), Color(0xFF3A2318)),
}

class Colors(dark: Boolean, accent: Accent) {
    // Black: on the camera phone it saves battery and heat.
    val background = if (dark) Color(0xFF000000) else Color(0xFFF6F6F4)
    val card = if (dark) Color(0xFF16181A) else Color.White
    val text = if (dark) Color(0xFFE8E8E4) else Color(0xFF1C1C1A)
    val muted = if (dark) Color(0xFFA3A39E) else Color(0xFF5C5C58)
    val line = if (dark) Color(0xFF2D3135) else Color(0xFFDDDDD8)
    val accent = if (dark) accent.dark else accent.light
    val onAccent = if (dark) Color(0xFF0B0F0E) else Color.White
    val soft = if (dark) accent.darkSoft else accent.lightSoft
    val danger = if (dark) Color(0xFFFF8A80) else Color(0xFFB91C1C)
    val warning = if (dark) Color(0xFF33270D) else Color(0xFFFEF3C7)
    val onWarning = if (dark) Color(0xFFFBD38D) else Color(0xFF7A4B00)
}

private val LocalColors = staticCompositionLocalOf { Colors(false, Accent.BLUE) }

/** The colors of the current theme. */
object Palette {
    val background @Composable get() = LocalColors.current.background
    val card @Composable get() = LocalColors.current.card
    val text @Composable get() = LocalColors.current.text
    val muted @Composable get() = LocalColors.current.muted
    val line @Composable get() = LocalColors.current.line
    val accent @Composable get() = LocalColors.current.accent
    val onAccent @Composable get() = LocalColors.current.onAccent
    val soft @Composable get() = LocalColors.current.soft
    val danger @Composable get() = LocalColors.current.danger
    val warning @Composable get() = LocalColors.current.warning
    val onWarning @Composable get() = LocalColors.current.onWarning

    /** Behind video, in both themes. */
    val dark = Color(0xFF2B2D31)
}

/** Theme and color chosen in the settings, for the whole app. */
object Appearance {
    val theme = MutableStateFlow(Theme.AUTO)
    val accent = MutableStateFlow(Accent.BLUE)

    fun load(store: Store) {
        theme.value = store.theme
        accent.value = store.accent
    }

    /** Null for the phone's language. On older Android the activity has to be created again. */
    fun setLanguage(context: Context, store: Store, language: String?) {
        store.language = language
        if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java).applicationLocales =
                if (language == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(language)
        }
    }

    fun language(context: Context, store: Store): String? =
        if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java).applicationLocales.takeIf { !it.isEmpty }?.get(0)?.language
        } else {
            store.language
        }

    /** The context with the chosen language, where Android does not do it by itself. */
    fun wrap(context: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return context
        val language = Store(context).language ?: return context
        return context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale(language)) })
    }
}

@Composable
fun isDark(): Boolean {
    val theme by Appearance.theme.collectAsState()
    return when (theme) {
        Theme.AUTO -> isSystemInDarkTheme()
        Theme.LIGHT -> false
        Theme.DARK -> true
    }
}

@Composable
fun MimamoriTheme(content: @Composable () -> Unit) {
    val dark = isDark()
    val accent by Appearance.accent.collectAsState()
    val colors = Colors(dark, accent)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    CompositionLocalProvider(LocalColors provides colors) {
        MaterialTheme(
            base.copy(
                primary = colors.accent,
                onPrimary = colors.onAccent,
                background = colors.background,
                onBackground = colors.text,
                surface = colors.card,
                onSurface = colors.text,
                onSurfaceVariant = colors.muted,
                error = colors.danger,
                secondaryContainer = colors.soft,
                onSecondaryContainer = colors.accent,
                surfaceContainerHigh = colors.card,
                surfaceContainerHighest = colors.line,
                outline = Color(0xFF8A8A84),
            ),
            content = content,
        )
    }
}

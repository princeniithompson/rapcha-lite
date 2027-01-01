package com.princeniithompson.rapcha.service.floating

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.hct.Hct
import com.princeniithompson.rapcha.data.ThemeRepository
import com.princeniithompson.rapcha.ui.theme.getAppDynamicColorScheme
import kotlin.math.abs
import kotlin.math.min

/** The colours of the one box. Everything comes from the app's own colours, light or dark like the app. */
@Immutable
internal data class OneBoxColors(
    val box: Color,
    val edge: Color,
    val text: Color,
    val soft: Color,
    /** The square behind each icon in the row. */
    val cookie: Color,
    /** The coloured part under the open button, with the choices and the answer. */
    val tray: Color,
    val onTray: Color,
    val tile: Color,
    val onTile: Color,
    val main: Color,
    val onMain: Color,
    val clear: Color,
    val onClear: Color,
    val clearCookie: Color,
    val onClearCookie: Color,
    /** Behind the word that is read out loud right now, like a marker pen. */
    val marker: Color,
    val many: ManyInk
)

/** The blue of "Many". It is never the colour of the other buttons, so it always stands out. */
@Immutable
internal data class ManyInk(
    val rest: Int,
    val onRest: Int,
    val on: Int,
    val onOn: Int,
    /** Thin line around every message that can be picked. */
    val outline: Int
) {
    companion object {
        private const val BLUE = 235.0
        private const val TEAL = 190.0
        private const val AMBER = 75.0
        private const val FAR_ENOUGH = 45.0

        /** Blue. If the app itself is blue: teal, and after that amber. Never violet. */
        fun hueNextTo(primaryHue: Double, primaryChroma: Double): Double {
            if (primaryChroma < 8.0) return BLUE
            fun isFar(hue: Double): Boolean {
                val d = abs(hue - primaryHue) % 360.0
                return min(d, 360.0 - d) >= FAR_ENOUGH
            }
            return listOf(BLUE, TEAL, AMBER).first { isFar(it) || it == AMBER }
        }

        fun of(primaryArgb: Int, dark: Boolean): ManyInk {
            val primary = Hct.fromInt(primaryArgb)
            val hue = hueNextTo(primary.hue, primary.chroma)
            fun tone(chroma: Double, tone: Double) = Hct.from(hue, chroma, tone).toInt()
            val line = Hct.from(primary.hue, min(primary.chroma, 40.0), if (dark) 70.0 else 45.0).toInt()
            return if (dark) {
                ManyInk(tone(24.0, 28.0), tone(24.0, 91.0), tone(36.0, 80.0), tone(40.0, 20.0), line)
            } else {
                ManyInk(tone(24.0, 89.0), tone(40.0, 30.0), tone(44.0, 40.0), 0xFFFFFFFF.toInt(), line)
            }
        }

        /** For the picking layer, which is not a Compose screen. */
        fun read(context: Context): ManyInk {
            val live = context.applicationContext ?: context
            ThemeRepository.init(live)
            val dark = ThemeRepository.isDarkTheme.value
            return of(getAppDynamicColorScheme(live, dark).primary.toArgb(), dark)
        }
    }
}

@Composable
internal fun rememberOneBoxColors(): OneBoxColors {
    val scheme = MaterialTheme.colorScheme
    return remember(scheme.primary, scheme.surface, scheme.primaryContainer, scheme.outlineVariant) { oneBoxColors(scheme) }
}

internal fun oneBoxColors(s: ColorScheme): OneBoxColors {
    val dark = s.background.luminance() < 0.5f
    return OneBoxColors(
        box = s.surface,
        edge = s.outlineVariant,
        text = s.onSurface,
        soft = s.onSurfaceVariant,
        cookie = s.surfaceContainerHigh,
        tray = s.primaryContainer,
        onTray = s.onPrimaryContainer,
        tile = if (dark) s.surfaceContainerLow else s.surface,
        onTile = s.onSurface,
        main = s.primary,
        onMain = s.onPrimary,
        clear = s.errorContainer,
        onClear = s.onErrorContainer,
        clearCookie = s.error,
        onClearCookie = s.onError,
        marker = if (dark) Color(0xFF7A5A00) else Color(0xFFFFE08A),
        many = ManyInk.of(s.primary.toArgb(), dark)
    )
}

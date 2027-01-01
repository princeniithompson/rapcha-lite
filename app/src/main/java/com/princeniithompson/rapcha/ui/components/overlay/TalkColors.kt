package com.princeniithompson.rapcha.ui.components.overlay

import android.content.Context
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import com.materialkolor.hct.Hct
import com.princeniithompson.rapcha.ui.theme.resolveThemeSeedColor

/**
 * The colours of the three talking boxes. They come from the user's wallpaper, the same way Google's
 * keyboard takes them, so the boxes look like a part of the keyboard.
 */
@Immutable
internal data class TalkColors(
    /** The box behind everything. Solid. */
    val box: Color,
    /** The 1 dp line around it. */
    val edge: Color,
    val text: Color,
    val soft: Color,
    /** ✕ in every box, and ✓ in Pixel Glow. */
    val strong: Color,
    val onStrong: Color,
    /** The round keyboard button in Pixel Glow. */
    val quiet: Color,
    val onQuiet: Color,
    /** ✓ in Mini and Words. */
    val main: Color,
    val onMain: Color,
    /** The small dot that says "the microphone is on". */
    val recording: Color,
    /** The "no internet" cloud. */
    val warn: Color,
    val light: LightColors,
    val orange: LightColors,
    /** The light of Pixel Glow, normal and without internet. */
    val pixel: PixelLightColors,
    val pixelOrange: PixelLightColors
)

/** @param dark null = like the app. Pixel Glow asks for the colours that fit to the keyboard. */
@Composable
internal fun rememberTalkColors(dark: Boolean? = null): TalkColors {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    return remember(context, scheme.primary, scheme.surface, scheme.outlineVariant, dark) {
        TalkPalette.read(context, scheme, dark ?: (scheme.background.luminance() < 0.5f))
    }
}

internal object TalkPalette {
    fun read(context: Context, scheme: ColorScheme, dark: Boolean): TalkColors {
        val live = context.applicationContext ?: context
        val seed = Hct.fromInt(resolveThemeSeedColor(live).toArgb())
        val first = Wallpaper(live, third = false, hue = seed.hue, chroma = seed.chroma.coerceIn(8.0, 48.0))
        val third = Wallpaper(live, third = true, hue = (seed.hue + 60.0) % 360.0, chroma = 32.0)
        // The app never shows violet. A wallpaper whose third colour is violet uses its first colour.
        val glow = if (isViolet(third.tone(50))) first else third

        // On a light box the third colour of the phone is often a loud blue that does not fit to the box.
        // There the light stays in the colour of the box.
        return if (dark) dark(scheme, first, glow) else light(scheme, first, first)
    }

    private fun dark(s: ColorScheme, first: Wallpaper, glow: Wallpaper): TalkColors {
        val box = first.tone(10)
        // A little lighter than the other two boxes: the same as the bar of a dark keyboard.
        val pixelBox = VoiceLightMath.blend(box, first.tone(20), 0.7f)
        return TalkColors(
            box = Color(box),
            edge = s.outlineVariant,
            text = s.onSurface,
            soft = s.onSurfaceVariant,
            strong = Color(first.tone(40)),
            onStrong = Color.White,
            quiet = Color(first.tone(20)),
            onQuiet = Color(first.tone(90)),
            main = s.primary,
            onMain = s.onPrimary,
            recording = Color(0xFFFF5A4D),
            warn = Color(0xFFFFB77A),
            light = LightColors(
                c0 = box,
                c1 = VoiceLightMath.blend(box, glow.tone(30), 0.3f),
                c2 = VoiceLightMath.blend(glow.tone(30), glow.tone(40), 0.75f),
                c3 = glow.tone(80),
                c4 = glow.tone(90)
            ),
            orange = LightColors(box, 0xFF2B2410.toInt(), 0xFF7A4D1A.toInt(), 0xFFFFB77A.toInt(), 0xFFFFE6D0.toInt()),
            pixel = PixelLightColors(
                box = pixelBox,
                body = first.tone(50),
                edge = VoiceLightMath.blend(first.tone(80), first.tone(90), 0.35f),
                small = VoiceLightMath.blend(first.tone(80), first.tone(90), 0.7f),
                bright = first.tone(95),
                white = 0.55f
            ),
            pixelOrange = PixelLightColors(
                box = pixelBox,
                body = 0xFFA8621C.toInt(),
                edge = 0xFFFFC795.toInt(),
                small = 0xFFFFC28C.toInt(),
                bright = 0xFFFFE9D6.toInt(),
                white = 0.55f
            )
        )
    }

    private fun light(s: ColorScheme, first: Wallpaper, glow: Wallpaper): TalkColors {
        val box = first.tone(95)
        return TalkColors(
            box = Color(box),
            edge = s.outlineVariant,
            text = s.onSurface,
            soft = s.onSurfaceVariant,
            strong = Color(first.tone(40)),
            onStrong = Color.White,
            quiet = Color(first.tone(90)),
            onQuiet = Color(first.tone(30)),
            main = s.primary,
            onMain = s.onPrimary,
            recording = Color(0xFFC62828),
            warn = Color(0xFF8A4600),
            light = LightColors(
                c0 = box,
                c1 = VoiceLightMath.blend(box, glow.tone(80), 0.3f),
                c2 = glow.tone(80),
                c3 = glow.tone(60),
                c4 = VoiceLightMath.blend(glow.tone(50), glow.tone(40), 0.5f)
            ),
            orange = LightColors(box, 0xFFF6E6D0.toInt(), 0xFFF5C48D.toInt(), 0xFFE8862A.toInt(), 0xFFB85B00.toInt()),
            pixel = PixelLightColors(
                box = box,
                body = first.tone(80),
                edge = first.tone(50),
                small = first.tone(50),
                bright = first.tone(40),
                white = 0f
            ),
            pixelOrange = PixelLightColors(
                box = box,
                body = 0xFFF5C48D.toInt(),
                edge = 0xFFD9751A.toInt(),
                small = 0xFFD9751A.toInt(),
                bright = 0xFFA85200.toInt(),
                white = 0f
            )
        )
    }

    /** Violet, purple and pink. */
    fun isViolet(argb: Int): Boolean {
        val c = Hct.fromInt(argb)
        return c.chroma > 10.0 && c.hue in 282.0..352.0
    }
}

/**
 * One colour family of the phone, from very dark (10) to very light (95). On Android 12 and newer these
 * are the phone's own colours. On older phones the same steps are made from one colour.
 */
private class Wallpaper(
    private val context: Context,
    private val third: Boolean,
    private val hue: Double,
    private val chroma: Double
) {
    fun tone(tone: Int): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                return context.getColor(id(tone)) or (0xFF shl 24)
            } catch (_: Throwable) {
                // Test phones without a wallpaper.
            }
        }
        return Hct.from(hue, chroma, tone.toDouble()).toInt()
    }

    private fun id(tone: Int): Int = when (tone) {
        95 -> if (third) android.R.color.system_accent3_50 else android.R.color.system_accent1_50
        90 -> if (third) android.R.color.system_accent3_100 else android.R.color.system_accent1_100
        80 -> if (third) android.R.color.system_accent3_200 else android.R.color.system_accent1_200
        60 -> if (third) android.R.color.system_accent3_400 else android.R.color.system_accent1_400
        50 -> if (third) android.R.color.system_accent3_500 else android.R.color.system_accent1_500
        40 -> if (third) android.R.color.system_accent3_600 else android.R.color.system_accent1_600
        30 -> if (third) android.R.color.system_accent3_700 else android.R.color.system_accent1_700
        20 -> if (third) android.R.color.system_accent3_800 else android.R.color.system_accent1_800
        else -> if (third) android.R.color.system_accent3_900 else android.R.color.system_accent1_900
    }
}

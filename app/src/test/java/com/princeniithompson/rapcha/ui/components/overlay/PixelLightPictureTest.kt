package com.princeniithompson.rapcha.ui.components.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.princeniithompson.rapcha.screens.ScreensCheckTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Draws the light of Pixel Glow at twelve moments into one picture, dark on the left, light on the right. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class PixelLightPictureTest {
    private val dark = colours("00321e", "128a62", "8be4c1", "7efabc", "bafffa", 0.55f)
    private val darkOrange = colours("00321e", "a8621c", "ffc795", "ffc28c", "ffe9d6", 0.55f)
    private val light = colours("c8fad2", "70d696", "008c50", "00844a", "005c32", 0f)
    private val lightOrange = colours("c8fad2", "f5c48d", "d9751a", "d9751a", "a85200", 0f)

    private fun colours(box: String, body: String, edge: String, small: String, bright: String, white: Float) =
        PixelLightColors(hex(box), hex(body), hex(edge), hex(small), hex(bright), white)

    private fun hex(s: String) = Color.parseColor("#$s")

    private fun moment(loud: Float, strength: Float, wings: RainbowEnvelopeState, offline: Boolean = false): PixelLightFrame {
        val motion = PixelLightMotion()
        repeat(150) { motion.step(1f / 60f, loud, strength, offline) }
        motion.look({ loud * 0.9f }, wings)
        return motion.frame
    }

    private fun closing(seconds: Float): RainbowEnvelopeState {
        val controller = PixelGlowFinishController()
        val done = PixelGlowFinishSignal(PixelGlowFinishStage.INJECTED, 0.6f)
        repeat((seconds * 100f).toInt()) { controller.step(0.01f, done) }
        return controller.currentEnvelope
    }

    @Test
    fun the_light_at_twelve_moments() {
        val quiet = RainbowEnvelopeState()
        val moments = listOf(
            moment(0f, 0f, evalStartRainbowEnvelope(200f)),
            moment(0f, 0f, evalStartRainbowEnvelope(300f)),
            moment(0f, 0f, evalStartRainbowEnvelope(400f)),
            moment(0f, 0f, evalStartRainbowEnvelope(700f)),
            moment(0f, 0f, quiet),
            moment(0.5f, 0.15f, quiet),
            moment(0.9f, 1f, quiet),
            moment(0.9f, 1f, quiet, offline = true),
            moment(0.9f, 1f, closing(0.08f)),
            moment(0.9f, 1f, closing(0.24f)),
            moment(0.9f, 1f, closing(0.32f)),
            moment(0.9f, 1f, closing(0.38f))
        )
        val density = 2f
        val w = 380f * density
        val h = 46f * density
        val gap = 12
        val sheet = Bitmap.createBitmap((w * 2 + gap * 3).toInt(), ((h + gap) * moments.size + gap).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.DKGRAY)
        val renderer = PixelLightRenderer()
        moments.forEachIndexed { row, frame ->
            for ((column, c) in listOf(dark to darkOrange, light to lightOrange).withIndex()) {
                canvas.save()
                canvas.translate(gap + column * (w + gap), gap + row * (h + gap))
                renderer.draw(canvas, w, h, density, frame, c.first, c.second)
                canvas.restore()
            }
        }
        val folder = File(ScreensCheckTest.resolveProjectRoot(), "docs/outside_screens").apply { mkdirs() }
        val file = File(folder, "pixel_glow_light.png")
        file.outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }

        // How many different colours stand next to each other, in the middle of the light.
        fun busy(row: Int): Int {
            val y = (gap + row * (h + gap) + h * 0.72f).toInt()
            var changes = 0
            for (x in gap + 100 until gap + 660) {
                val a = sheet.getPixel(x, y)
                val b = sheet.getPixel(x + 1, y)
                if (kotlin.math.abs(Color.green(a) - Color.green(b)) > 6) changes++
            }
            return changes
        }
        assertEquals("silence has no diamonds", 0, busy(4))
        assertTrue("a soft voice has small diamonds: ${busy(5)}", busy(5) > 20)
        assertTrue("a loud voice has big diamonds: ${busy(6)}", busy(6) > 20)
        assertTrue(file.length() > 10_000L)
    }
}

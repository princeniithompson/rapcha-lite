package com.princeniithompson.rapcha.ui.components.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The light of Pixel Glow: wings in Google's colours, and a neat net of small and big diamonds. */
class PixelLightTest {
    private val flat = PixelLightMotion.Hills { 0.4f }
    private val talking = RainbowEnvelopeState()

    private fun after(seconds: Float, loud: Float, strength: Float): PixelLightFrame {
        val motion = PixelLightMotion()
        var left = seconds
        while (left > 0f) {
            motion.step(1f / 60f, loud, strength, offline = false)
            left -= 1f / 60f
        }
        motion.look(flat, talking)
        return motion.frame
    }

    @Test
    fun `silence has no diamonds, a soft voice small ones, a loud voice big ones`() {
        val silence = after(2f, loud = 0f, strength = 0f)
        val soft = after(2f, loud = 0.5f, strength = 0.2f)
        val loud = after(2f, loud = 0.9f, strength = 1f)
        assertEquals(0f, silence.clear, 0.001f)
        assertTrue("soft ${soft.clear}", soft.clear > 0.8f)
        assertTrue("loud ${loud.clear}", loud.clear > 0.8f)
        assertTrue("soft ${soft.size} loud ${loud.size}", soft.size < 0.55f && loud.size > 0.95f)
    }

    @Test
    fun `the size follows the voice over the noise of the room`() {
        assertEquals(0f, PixelLightMath.strength(-58f, -58f), 0f)
        assertEquals(0f, PixelLightMath.strength(-52f, -58f), 0f)
        assertEquals(1f, PixelLightMath.strength(-20f, -58f), 0f)
        assertTrue(PixelLightMath.strength(-42f, -58f) < PixelLightMath.strength(-34f, -58f))
        assertEquals(PixelLightMath.SMALLEST, PixelLightMath.sizeFor(0f), 0.0001f)
        assertEquals(1f, PixelLightMath.sizeFor(1f), 0.0001f)
    }

    @Test
    fun `diamonds are big at the bottom and get smaller to the top, and never touch the next one`() {
        var before = 2f
        for (up in 0..20) {
            val side = PixelLightMath.diamond(height = 1f, cover = 1f, v = up / 20f, size = 1f)
            assertTrue(side in 0f..1f)
            assertTrue("bigger again at $up", side <= before)
            before = side
        }
        assertEquals(0f, PixelLightMath.diamond(1f, 1f, 1f, 1f), 0.0001f)
    }

    @Test
    fun `every colour is solid, also with strange numbers`() {
        val c = PixelLightColors(0xFF00321E.toInt(), 0xFF128A62.toInt(), 0xFF8BE4C1.toInt(), 0xFF7EFABC.toInt(), 0xFFBAFFFA.toInt(), 0.55f)
        val motion = PixelLightMotion()
        for (ms in 0..1200 step 60) {
            motion.step(0.06f, 3f, 3f, offline = ms > 600)
            motion.look({ u -> u * 9f - 4f }, evalStartRainbowEnvelope(ms.toFloat()))
            for (x in 0..20) for (y in 0..10) {
                val colour = PixelLightMath.colour(x / 20f, y / 10f, motion.frame, c)
                assertEquals(0xFF, colour ushr 24)
            }
        }
    }

    @Test
    fun `stopping while the wings open never jumps`() {
        for (stoppedAt in listOf(0f, 200f, 300f, 400f, 700f, 1000f, 1199f, 1400f)) {
            val opening = evalStartRainbowEnvelope(stoppedAt)
            val controller = PixelGlowFinishController()
            val done = PixelGlowFinishSignal(PixelGlowFinishStage.INJECTED, 0.6f)
            var last = opening
            var pictures = 0
            while (!controller.isDismissFinished && pictures < 200) {
                val next = handOver(
                    opening,
                    controller.step(1f / 60f, done),
                    controller.totalElapsedSec / PixelGlowFinishController.CLOSING_WINGS_DURATION_SEC
                )
                if (pictures < 12) {
                    assertTrue("width at $stoppedAt: ${last.rainbowWidth} to ${next.rainbowWidth}", abs(next.rainbowWidth - last.rainbowWidth) < 0.16f)
                    assertTrue("light at $stoppedAt: ${last.rainbowAlpha} to ${next.rainbowAlpha}", next.rainbowAlpha >= last.rainbowAlpha - 0.001f)
                    assertEquals("the box stays at $stoppedAt", 1f, next.containerAlpha, 0.001f)
                }
                last = next
                pictures++
            }
            assertTrue("it must close, stopped at $stoppedAt", controller.isDismissFinished)
            assertTrue("it closes in less than a second: $pictures pictures", pictures < 55)
        }
    }
}

package com.princeniithompson.rapcha.ui.components.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The soft light at the bottom of the three talking boxes. */
class VoiceLightMathTest {
    private fun LightMotion.run(seconds: Float, voice: Float, writing: Boolean = false, offline: Boolean = false) {
        var left = seconds
        while (left > 0f) {
            step(1f / 60f, voice, writing, offline)
            left -= 1f / 60f
        }
    }

    private fun LightMotion.brightest(): Float {
        var most = 0f
        for (i in 0..100) most = maxOf(most, VoiceLightMath.brightness(i.toFloat(), 2f, 100f, 23f, frame))
        return most
    }

    @Test
    fun `a loud voice makes more light than silence`() {
        val quiet = LightMotion().apply { run(2f, voice = 0f) }
        val loud = LightMotion().apply { run(2f, voice = 0.8f) }
        assertTrue("quiet ${quiet.brightest()} loud ${loud.brightest()}", loud.brightest() > quiet.brightest())
    }

    @Test
    fun `all values stay between 0 and 1 and nothing breaks`() {
        for (voice in listOf(0f, 0.3f, 1f, 5f)) for (writing in listOf(false, true)) for (offline in listOf(false, true)) {
            val motion = LightMotion().apply { run(3f, voice, writing, offline) }
            for (x in 0..100 step 4) for (up in 0..46 step 4) {
                val b = VoiceLightMath.brightness(x.toFloat(), up.toFloat(), 100f, 23f, motion.frame)
                assertTrue("$b at $x,$up", b in 0f..1f)
            }
        }
    }

    @Test
    fun `above the highest light there is really nothing`() {
        for (voice in listOf(0f, 0.5f, 1f)) for (writing in listOf(false, true)) {
            val frame = LightMotion().apply { run(2.5f, voice, writing) }.frame
            val top = VoiceLightMath.highestLight(23f, frame)
            for (x in 0..360 step 6) {
                val b = VoiceLightMath.brightness(x.toFloat(), top + 0.5f, 360f, 23f, frame)
                assertTrue("$b at $x", b < 0.004f)
            }
        }
    }

    @Test
    fun `small noises make no light`() {
        assertEquals(0f, LightMotion.loudness(0.05f), 0f)
        assertEquals(1f, LightMotion.loudness(0.9f), 0f)
    }

    @Test
    fun `without internet the light turns to the orange colours`() {
        val own = LightColors(0xFF0000FF.toInt(), 0xFF0000FF.toInt(), 0xFF0000FF.toInt(), 0xFF0000FF.toInt(), 0xFF0000FF.toInt())
        val orange = LightColors(0xFFFF8800.toInt(), 0xFFFF8800.toInt(), 0xFFFF8800.toInt(), 0xFFFF8800.toInt(), 0xFFFF8800.toInt())
        assertEquals(own, VoiceLightMath.blend(own, orange, 0f))
        assertEquals(orange, VoiceLightMath.blend(own, orange, 1f))
    }
}

package com.princeniithompson.rapcha.ui.motion

import android.content.Context
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import java.io.File
import java.util.concurrent.TimeUnit

/** Rapcha's animations run on every phone, also when the phone has animations turned off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlwaysMovesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun animationsOff() = setPhoneAnimations(0f)

    @After
    fun animationsOn() {
        ShadowChoreographer.reset()
        setPhoneAnimations(1f)
    }

    /** Steps Robolectric's paused screen clock one 15ms frame at a time so vsync matches real Android. */
    private fun advanceFrames(totalMs: Long) {
        val looper = shadowOf(Looper.getMainLooper())
        repeat((totalMs / 15L).toInt().coerceAtLeast(1)) {
            looper.idleFor(15L, TimeUnit.MILLISECONDS)
        }
    }

    private fun setPhoneAnimations(scale: Float) {
        for (name in listOf(
            Settings.Global.ANIMATOR_DURATION_SCALE,
            Settings.Global.WINDOW_ANIMATION_SCALE,
            Settings.Global.TRANSITION_ANIMATION_SCALE
        )) {
            Settings.Global.putFloat(context.contentResolver, name, scale)
        }
    }

    @Test
    fun `every compose window moves at full speed when the phone has animations off`() {
        AlwaysMoves.start()
        var speed: Float? = null
        val seen = mutableListOf<Float>()
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContentView(
                    ComposeView(activity).apply {
                        setContent {
                            val move = remember { Animatable(0f) }
                            LaunchedEffect(Unit) {
                                speed = coroutineContext[MotionDurationScale]?.scaleFactor
                                move.animateTo(1f, tween(400)) { seen += value }
                            }
                        }
                    }
                )
            }
            shadowOf(Looper.getMainLooper()).idleFor(1_500L, TimeUnit.MILLISECONDS)
        }
        assertEquals("The window must not take its speed from the phone", 1f, speed)
        assertEquals("The movement must arrive", 1f, seen.last(), 0.001f)
        assertTrue("It must really move, not jump: $seen", seen.any { it > 0.1f && it < 0.9f })
    }

    @Test
    fun `a steady move takes its time when the phone has animations off`() {
        ShadowChoreographer.setPaused(true)
        val seen = mutableListOf<Float>()
        var ended = 0
        val move = SteadyMove(300L, onEnd = { ended++ }) { seen += it }.start()
        advanceFrames(120L)
        assertTrue("It must still be on its way: $seen", move.isRunning && ended == 0)
        advanceFrames(600L)
        assertFalse(move.isRunning)
        assertEquals(1, ended)
        assertEquals(1f, seen.last(), 0.0001f)
        assertEquals("It never goes back", seen.sorted(), seen)
        assertTrue("It must really move, not jump: $seen", seen.any { it > 0.1f && it < 0.9f })
    }

    @Test
    fun `a cancelled move stops and does not report an end`() {
        ShadowChoreographer.setPaused(true)
        var ended = 0
        val move = SteadyMove(300L, onEnd = { ended++ }) { }.start()
        advanceFrames(60L)
        move.cancel()
        advanceFrames(600L)
        assertFalse(move.isRunning)
        assertEquals(0, ended)
    }

    @Test
    fun `progress goes from 0 to 1 and never further`() {
        assertEquals(0f, SteadyMove.progress(0L, 200L), 0f)
        assertEquals(0.5f, SteadyMove.progress(100_000_000L, 200L), 0.0001f)
        assertEquals(1f, SteadyMove.progress(900_000_000L, 200L), 0f)
        assertEquals(1f, SteadyMove.progress(0L, 0L), 0f)
    }

    @Test
    fun `no code uses an animation that the phone can turn off`() {
        val canStop = Regex(
            """(ValueAnimator|ObjectAnimator)\s*\.\s*of|areAnimatorsEnabled|AnimatorSet\s*\(|\.animate\(\)\s*\.\s*(?!cancel)\w+"""
        )
        val bad = File("src/main/java").walkTopDown()
            .filter { it.extension == "kt" && it.name != "AlwaysMoves.kt" && canStop.containsMatchIn(it.readText()) }
            .map { it.name }
            .toList()
        assertTrue("Use SteadyMove or a Compose animation in $bad", bad.isEmpty())
    }

    @Test
    fun `the welcome pages do not stop either`() {
        val page = context.assets.open("onboarding/rapcha_onboarding.html").bufferedReader().readText()
        assertFalse(page.contains("@media (prefers-reduced-motion"))
        assertTrue(page.contains("/reduced-motion/.test("))
    }
}

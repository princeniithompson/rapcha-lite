package com.princeniithompson.rapcha.ui.screens

import android.content.Context
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.princeniithompson.rapcha.MainActivity
import com.princeniithompson.rapcha.data.OnboardingRepository
import com.princeniithompson.rapcha.service.autokey.AutoKeyPhase
import com.princeniithompson.rapcha.service.autokey.AutoKeySessionUiState
import com.princeniithompson.rapcha.service.autokey.ExternalBrowserAutoKeyCoordinator
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class AutoKeySuccessResetTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun setCoordinatorState(state: AutoKeySessionUiState) {
        val field = ExternalBrowserAutoKeyCoordinator::class.java.getDeclaredField("_state")
        field.isAccessible = true
        val flow = field.get(ExternalBrowserAutoKeyCoordinator) as MutableStateFlow<AutoKeySessionUiState>
        flow.value = state
    }

    @After
    fun tearDown() {
        ExternalBrowserAutoKeyCoordinator.resetToIdle()
    }

    @Test
    fun `handling auto key success resets phase to idle and recreate shows no key saved`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        OnboardingRepository.init(context)
        OnboardingRepository.completeOnboarding()

        setCoordinatorState(
            AutoKeySessionUiState(
                phase = AutoKeyPhase.SUCCESS,
                pillLabel = AutoKeyPhase.SUCCESS.pillLabel,
                isActive = false
            )
        )

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            composeRule.waitForIdle()
            assertEquals(AutoKeyPhase.IDLE, ExternalBrowserAutoKeyCoordinator.state.value.phase)

            scenario.recreate()
            composeRule.waitForIdle()
            assertEquals(AutoKeyPhase.IDLE, ExternalBrowserAutoKeyCoordinator.state.value.phase)
            composeRule.onNodeWithText("Key saved").assertDoesNotExist()
        }
    }
}

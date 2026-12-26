package com.princeniithompson.rapcha.ui.screens.onboarding

import android.content.Context
import android.os.Build
import android.os.Looper
import android.view.HapticFeedbackConstants
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import com.princeniithompson.rapcha.ui.theme.applyRapchaTonalPersonality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OnboardingWebViewBridgeTest {

    private fun hexScheme(seed: Color, isDark: Boolean): OnboardingThemePayload {
        val cs = dynamicColorScheme(
            seedColor = seed,
            isDark = isDark,
            isAmoled = false,
            style = PaletteStyle.TonalSpot,
            modifyColorScheme = { base -> applyRapchaTonalPersonality(base, seed, isDark) }
        )
        return OnboardingThemePayload.fromColorScheme(cs, isDarkTheme = isDark)
    }

    @Test
    fun `bridge dispatches all seven events on main thread`() {
        val events = mutableListOf<String>()
        val steps = mutableListOf<Int>()
        val haptics = mutableListOf<String>()

        val bridge = RapchaBridge(
            onReady = { events += "ready" },
            onStep = { steps += it; events += "step:$it" },
            onHaptic = { haptics += it; events += "haptic:$it" },
            onClose = { events += "close" },
            onRequestOverlay = { events += "requestOverlay" },
            onRequestAccessibility = { events += "requestAccessibility" },
            onPermissionsDone = { events += "permissionsDone" }
        )

        bridge.onEvent("ready", "{}")
        bridge.onEvent("step", """{"step":0}""")
        bridge.onEvent("step", """{"step":1}""")
        bridge.onEvent("step", """{"step":2}""")
        bridge.onEvent("step", """{"step":9}""") // ignored: out of bounds
        bridge.onEvent("haptic", """{"type":"tick"}""")
        bridge.onEvent("haptic", """{"type":"confirm"}""")
        bridge.onEvent("haptic", """{"type":"heavy"}""")
        bridge.onEvent("close", "{}")
        bridge.onEvent("requestOverlay", "{}")
        bridge.onEvent("requestAccessibility", "{}")
        bridge.onEvent("permissionsDone", "{}")
        bridge.onEvent("ready", "not-json") // still handled safely

        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf(0, 1, 2), steps)
        assertEquals(listOf("tick", "confirm", "heavy"), haptics)
        assertEquals(
            listOf(
                "ready",
                "step:0",
                "step:1",
                "step:2",
                "haptic:tick",
                "haptic:confirm",
                "haptic:heavy",
                "close",
                "requestOverlay",
                "requestAccessibility",
                "permissionsDone",
                "ready"
            ),
            events
        )
    }

    @Test
    fun `disposed bridge ignores queued and future events`() {
        var called = 0
        val bridge = RapchaBridge(
            onReady = { called++ },
            onStep = { called++ },
            onHaptic = { called++ },
            onClose = { called++ },
            onRequestOverlay = { called++ },
            onRequestAccessibility = { called++ },
            onPermissionsDone = { called++ }
        )

        bridge.onEvent("ready", "{}")
        bridge.isDisposed = true
        bridge.onEvent("permissionsDone", "{}")
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(0, called)
    }

    @Test
    fun `theme payloads work in light dark and alternate wallpaper color`() {
        val hexPattern = Regex("^#[0-9A-F]{6}$")
        val rapchaSeed = Color(0xFF00895B)
        val orangeWallpaperSeed = Color(0xFFE8650A)

        val lightDefault = hexScheme(rapchaSeed, isDark = false)
        val darkDefault = hexScheme(rapchaSeed, isDark = true)
        val lightOrange = hexScheme(orangeWallpaperSeed, isDark = false)
        val darkOrange = hexScheme(orangeWallpaperSeed, isDark = true)

        assertEquals("window.rapcha && window.rapcha.setTheme('light')", lightDefault.toSetThemeJs())
        assertEquals("window.rapcha && window.rapcha.setTheme('dark')", darkDefault.toSetThemeJs())
        assertNotEquals(lightDefault.background, darkDefault.background)
        assertNotEquals(lightDefault.primary, lightOrange.primary)
        assertNotEquals(darkDefault.primary, darkOrange.primary)
        assertNotEquals(lightDefault.background, lightOrange.background)

        listOf(lightDefault, darkDefault, lightOrange, darkOrange).forEach { payload ->
            listOf(
                payload.background,
                payload.surface,
                payload.surfaceLow,
                payload.surfaceHigh,
                payload.onSurface,
                payload.onSurfaceVariant,
                payload.primary,
                payload.onPrimary,
                payload.primaryContainer,
                payload.onPrimaryContainer
            ).forEach { hex ->
                assertTrue("Expected #RRGGBB but got $hex", hexPattern.matches(hex))
            }
            val js = payload.toSetColorsJs()
            assertTrue(js.contains("background:'${payload.background}'"))
            assertTrue(js.contains("surface:'${payload.surface}'"))
            assertTrue(js.contains("surfaceLow:'${payload.surfaceLow}'"))
            assertTrue(js.contains("surfaceHigh:'${payload.surfaceHigh}'"))
            assertTrue(js.contains("onSurface:'${payload.onSurface}'"))
            assertTrue(js.contains("onSurfaceVariant:'${payload.onSurfaceVariant}'"))
            assertTrue(js.contains("primary:'${payload.primary}'"))
            assertTrue(js.contains("onPrimary:'${payload.onPrimary}'"))
            assertTrue(js.contains("primaryContainer:'${payload.primaryContainer}'"))
            assertTrue(js.contains("onPrimaryContainer:'${payload.onPrimaryContainer}'"))
        }
    }

    @Test
    fun `status goto and haptic helpers match wiring spec`() {
        assertEquals(
            "window.rapcha && window.rapcha.setStatus({bubble:true, typing:false})",
            buildSetStatusJs(bubble = true, typing = false)
        )
        assertEquals("window.rapcha && window.rapcha.goTo(0)", buildGoToJs(-3))
        assertEquals("window.rapcha && window.rapcha.goTo(2)", buildGoToJs(2))
        assertEquals("window.rapcha && window.rapcha.goTo(2)", buildGoToJs(9))

        assertEquals(
            "window.rapcha && window.rapcha.setInsets({top:32, bottom:48})",
            buildSetInsetsJs(topDp = 32, bottomDp = 48)
        )
        assertEquals(
            "window.rapcha && window.rapcha.setInsets({top:0, bottom:0})",
            buildSetInsetsJs(topDp = -4, bottomDp = -10)
        )

        assertEquals(HapticFeedbackConstants.CLOCK_TICK, mapHapticConstant("tick", Build.VERSION_CODES.UPSIDE_DOWN_CAKE))
        assertEquals(HapticFeedbackConstants.CONFIRM, mapHapticConstant("confirm", Build.VERSION_CODES.R))
        assertEquals(HapticFeedbackConstants.VIRTUAL_KEY, mapHapticConstant("confirm", Build.VERSION_CODES.Q))
        assertEquals(HapticFeedbackConstants.LONG_PRESS, mapHapticConstant("heavy", Build.VERSION_CODES.UPSIDE_DOWN_CAKE))
    }

    @Test
    fun `onboarding html asset is bundled and exposes bridge hooks`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val html = context.assets.open("onboarding/rapcha_onboarding.html").bufferedReader().use { it.readText() }
        assertTrue(html.contains("window.RapchaBridge"))
        assertTrue(html.contains("window.rapcha="))
        assertTrue(html.contains("setTheme("))
        assertTrue(html.contains("setColors("))
        assertTrue(html.contains("setStatus("))
        assertTrue(html.contains("setInsets("))
        assertTrue(html.contains("goTo("))
    }

    @Test
    fun `asset interceptor serves onboarding html over https origin and blocks others`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val validUri = android.net.Uri.parse(ONBOARDING_ASSET_URL)
        val faviconUri = android.net.Uri.parse("https://$ONBOARDING_ASSET_HOST/favicon.ico")
        val externalUri = android.net.Uri.parse("https://example.com/assets/onboarding/rapcha_onboarding.html")

        assertTrue(isOnboardingAssetUri(validUri))
        assertTrue(!isOnboardingAssetUri(faviconUri))
        assertTrue(!isOnboardingAssetUri(externalUri))

        val htmlResponse = interceptOnboardingAssetRequest(context, validUri)
        assertEquals("text/html", htmlResponse?.mimeType)
        assertEquals(200, htmlResponse?.statusCode)
        val body = htmlResponse?.data?.bufferedReader()?.use { it.readText() }.orEmpty()
        assertTrue(body.contains("window.RapchaBridge"))

        val faviconResponse = interceptOnboardingAssetRequest(context, faviconUri)
        assertEquals(204, faviconResponse?.statusCode)

        assertEquals(null, interceptOnboardingAssetRequest(context, externalUri))
    }

    @Test
    fun `buildOnboardingUrl includes theme colors without hash insets and step and is accepted`() {
        val payload = hexScheme(Color(0xFF00895B), isDark = true)
        val url = buildOnboardingUrl(payload, topDp = 32, bottomDp = 24, step = 1)
        val uri = android.net.Uri.parse(url)

        assertTrue("Expected isOnboardingAssetUri to accept $url", isOnboardingAssetUri(uri))
        assertEquals(payload.theme, uri.getQueryParameter("theme"))
        assertEquals("32", uri.getQueryParameter("top"))
        assertEquals("24", uri.getQueryParameter("bottom"))
        assertEquals("1", uri.getQueryParameter("step"))

        val expectedColors = mapOf(
            "background" to payload.background,
            "surface" to payload.surface,
            "surfaceLow" to payload.surfaceLow,
            "surfaceHigh" to payload.surfaceHigh,
            "onSurface" to payload.onSurface,
            "onSurfaceVariant" to payload.onSurfaceVariant,
            "primary" to payload.primary,
            "onPrimary" to payload.onPrimary,
            "primaryContainer" to payload.primaryContainer,
            "onPrimaryContainer" to payload.onPrimaryContainer
        )
        expectedColors.forEach { (key, hexWithHash) ->
            val value = uri.getQueryParameter(key)
            assertEquals("Color $key mismatch", hexWithHash.removePrefix("#"), value)
            assertTrue("Color $key must not contain #", value?.contains("#") == false)
        }
    }

    @Test
    fun `asset interceptor serves onboarding html when url has extra query values`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val payload = hexScheme(Color(0xFF00895B), isDark = false)
        val uriWithQuery = android.net.Uri.parse(
            buildOnboardingUrl(payload, topDp = 28, bottomDp = 16, step = 0)
        )

        val response = interceptOnboardingAssetRequest(context, uriWithQuery)
        assertEquals("text/html", response?.mimeType)
        assertEquals(200, response?.statusCode)
        val body = response?.data?.bufferedReader()?.use { it.readText() }.orEmpty()
        assertTrue(body.contains("window.RapchaBridge"))
    }

    @Test
    fun `onboarding html embeds base64 webp poster image`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val html = context.assets.open("onboarding/rapcha_onboarding.html").bufferedReader().use { it.readText() }
        assertTrue(html.contains("<img id=\"poster\" src=\"data:image/webp;base64,"))
    }
}


package com.princeniithompson.rapcha.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.Message
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.MailOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TextFormat
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Shared custom vector icons for Rapcha.
 * Single-color vectors designed on a 24dp viewport so they adopt any Compose Icon tint cleanly.
 */
object RapchaIcons {

    private var _modules: ImageVector? = null

    /**
     * Shared Modules icon: a magnifying glass tilted to the left (thick round lens + short thick
     * rounded-end handle toward bottom-right) paired with three tiny four-point sparkles near
     * the top-right of the lens. Clean at both 16dp and 24dp.
     */
    val Modules: ImageVector
        get() {
            val cached = _modules
            if (cached != null) return cached

            val built = ImageVector.Builder(
                name = "RapchaIcons.Modules",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f
            ).apply {
                val ink = SolidColor(Color.Black)

                // Magnifying glass lens: thick ring positioned upper-left
                val cx = 9.6f
                val cy = 10.6f
                val r = 5.8f
                path(
                    stroke = ink,
                    strokeLineWidth = 2.5f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round
                ) {
                    moveTo(cx - r, cy)
                    arcToRelative(
                        a = r,
                        b = r,
                        theta = 0f,
                        isMoreThanHalf = true,
                        isPositiveArc = true,
                        dx1 = 2f * r,
                        dy1 = 0f
                    )
                    arcToRelative(
                        a = r,
                        b = r,
                        theta = 0f,
                        isMoreThanHalf = true,
                        isPositiveArc = true,
                        dx1 = -2f * r,
                        dy1 = 0f
                    )
                    close()
                }

                // Short thick handle extending to bottom-right with rounded ends
                path(
                    stroke = ink,
                    strokeLineWidth = 2.7f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round
                ) {
                    moveTo(13.8f, 14.8f)
                    lineTo(19.4f, 20.4f)
                }

                // Three very tiny four-point Gemini-style sparkles near the top-right of the lens
                path(
                    fill = ink,
                    pathFillType = PathFillType.NonZero
                ) {
                    // 1. Small primary four-point sparkle
                    addFourPointSparkle(cx = 19.2f, cy = 5.8f, radius = 2.3f, waist = 0.45f)
                    // 2. Tinier sparkle above top-right rim
                    addFourPointSparkle(cx = 15.2f, cy = 2.7f, radius = 1.35f, waist = 0.28f)
                    // 3. Tinier sparkle below-right of the main sparkle
                    addFourPointSparkle(cx = 20.8f, cy = 10.2f, radius = 1.25f, waist = 0.26f)
                }
            }.build()

            _modules = built
            return built
        }

    private var _multiSelect: ImageVector? = null

    /**
     * Multi-select icon: four rounded corner brackets framing two stacked message bars.
     * Instantly recognizable as multi-message selection (never confused with a camera)
     * and stays crisp at 16dp–24dp.
     */
    val MultiSelect: ImageVector
        get() {
            val cached = _multiSelect
            if (cached != null) return cached

            val built = ImageVector.Builder(
                name = "RapchaIcons.MultiSelect",
                defaultWidth = 24.dp,
                defaultHeight = 24.dp,
                viewportWidth = 24f,
                viewportHeight = 24f
            ).apply {
                val ink = SolidColor(Color.Black)

                // Four rounded corner brackets (top-left, top-right, bottom-left, bottom-right)
                path(
                    stroke = ink,
                    strokeLineWidth = 2.1f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round
                ) {
                    // Top-left bracket
                    moveTo(3.5f, 8.2f)
                    lineTo(3.5f, 5.5f)
                    quadTo(3.5f, 3.5f, 5.5f, 3.5f)
                    lineTo(8.2f, 3.5f)

                    // Top-right bracket
                    moveTo(15.8f, 3.5f)
                    lineTo(18.5f, 3.5f)
                    quadTo(20.5f, 3.5f, 20.5f, 5.5f)
                    lineTo(20.5f, 8.2f)

                    // Bottom-left bracket
                    moveTo(3.5f, 15.8f)
                    lineTo(3.5f, 18.5f)
                    quadTo(3.5f, 20.5f, 5.5f, 20.5f)
                    lineTo(8.2f, 20.5f)

                    // Bottom-right bracket
                    moveTo(15.8f, 20.5f)
                    lineTo(18.5f, 20.5f)
                    quadTo(20.5f, 20.5f, 20.5f, 18.5f)
                    lineTo(20.5f, 15.8f)
                }

                // Two stacked horizontal message bars inside the frame
                path(
                    stroke = ink,
                    strokeLineWidth = 2.2f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round
                ) {
                    moveTo(7.5f, 9.5f)
                    lineTo(16.5f, 9.5f)
                    moveTo(7.5f, 14.5f)
                    lineTo(13.8f, 14.5f)
                }
            }.build()

            _multiSelect = built
            return built
        }

    private var _hideKeyboard: ImageVector? = null
    private var _strongClose: ImageVector? = null
    private var _strongCheck: ImageVector? = null
    private var _putIn: ImageVector? = null

    /** Two arrows down: puts the keyboard away, like the button of Google's keyboard. */
    val HideKeyboard: ImageVector
        get() = _hideKeyboard ?: lines("HideKeyboard", 2.2f) {
            moveTo(6.6f, 6.3f)
            lineTo(12f, 11.5f)
            lineTo(17.4f, 6.3f)
            moveTo(6.6f, 12.5f)
            lineTo(12f, 17.7f)
            lineTo(17.4f, 12.5f)
        }.also { _hideKeyboard = it }

    /** ✕ and ✓ of the talking boxes: a little thicker, so they are easy to see while talking. */
    val StrongClose: ImageVector
        get() = _strongClose ?: lines("StrongClose", 2.8f) {
            moveTo(6.4f, 6.4f)
            lineTo(17.6f, 17.6f)
            moveTo(17.6f, 6.4f)
            lineTo(6.4f, 17.6f)
        }.also { _strongClose = it }

    val StrongCheck: ImageVector
        get() = _strongCheck ?: lines("StrongCheck", 2.8f) {
            moveTo(5f, 12.6f)
            lineTo(9.7f, 17.3f)
            lineTo(19.2f, 7.3f)
        }.also { _strongCheck = it }

    /** An arrow that goes into a box: Insert. */
    val PutIn: ImageVector
        get() = _putIn ?: lines("PutIn", 2.1f) {
            moveTo(4f, 8.4f)
            verticalLineTo(6.5f)
            quadTo(4f, 4f, 6.5f, 4f)
            horizontalLineTo(17.5f)
            quadTo(20f, 4f, 20f, 6.5f)
            verticalLineTo(17.5f)
            quadTo(20f, 20f, 17.5f, 20f)
            horizontalLineTo(6.5f)
            quadTo(4f, 20f, 4f, 17.5f)
            verticalLineTo(15.6f)
            moveTo(3.2f, 12f)
            horizontalLineTo(14.4f)
            moveTo(11f, 8.2f)
            lineTo(14.8f, 12f)
            lineTo(11f, 15.8f)
        }.also { _putIn = it }

    /** An icon that is only made of round lines. */
    private fun lines(name: String, width: Float, draw: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = "RapchaIcons.$name",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = draw
            )
        }.build()

    private fun PathBuilder.addFourPointSparkle(
        cx: Float,
        cy: Float,
        radius: Float,
        waist: Float
    ) {
        moveTo(cx, cy - radius)
        quadTo(cx + waist, cy - waist, cx + radius, cy)
        quadTo(cx + waist, cy + waist, cx, cy + radius)
        quadTo(cx - waist, cy + waist, cx - radius, cy)
        quadTo(cx - waist, cy - waist, cx, cy - radius)
        close()
    }

    // Shared Material Symbols (Rounded) mapped centrally for onboarding and core controls
    val Close: ImageVector get() = androidx.compose.material.icons.Icons.Rounded.Close
    val ArrowForward: ImageVector get() = androidx.compose.material.icons.Icons.AutoMirrored.Rounded.ArrowForward
    val Check: ImageVector get() = androidx.compose.material.icons.Icons.Rounded.Check
    val Exclamation: ImageVector get() = androidx.compose.material.icons.Icons.Rounded.PriorityHigh
    val Mic: ImageVector get() = androidx.compose.material.icons.Icons.Rounded.Mic
    val Bubble: ImageVector get() = androidx.compose.material.icons.Icons.Rounded.Layers
    val Typing: ImageVector get() = androidx.compose.material.icons.Icons.Rounded.AccessibilityNew
    val Key: ImageVector get() = androidx.compose.material.icons.Icons.Rounded.Key
    val Stop: ImageVector get() = androidx.compose.material.icons.Icons.Rounded.Stop
    val Visibility: ImageVector get() = androidx.compose.material.icons.Icons.Rounded.Visibility
    val TextFormat: ImageVector get() = androidx.compose.material.icons.Icons.Rounded.TextFormat
    val Search: ImageVector get() = androidx.compose.material.icons.Icons.Rounded.Search
    val Cloud: ImageVector get() = androidx.compose.material.icons.Icons.Rounded.Cloud
    val Keyboard: ImageVector get() = androidx.compose.material.icons.Icons.Rounded.Keyboard
    val Shield: ImageVector get() = androidx.compose.material.icons.Icons.Rounded.Shield
    val ChatFallback: ImageVector get() = androidx.compose.material.icons.Icons.AutoMirrored.Rounded.Chat
    val MailFallback: ImageVector get() = androidx.compose.material.icons.Icons.Rounded.MailOutline
    val MessageFallback: ImageVector get() = androidx.compose.material.icons.Icons.AutoMirrored.Rounded.Message
    val NotesFallback: ImageVector get() = androidx.compose.material.icons.Icons.Rounded.EditNote
}

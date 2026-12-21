package com.princeniithompson.rapcha.ui.screens.onboarding

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import com.google.android.filament.android.TextureHelper
import kotlin.math.floor
import kotlin.math.log2

/**
 * Generates crisp, anti-aliased 512x512 sRGB Filament textures for all 8 orbiting app tiles.
 * Builds all mipmap levels on the CPU via Bitmap.createScaledBitmap so no GPU generateMipmaps
 * driver call is needed (avoids OpenGL ES / emulator SRGB8_A8 driver crashes).
 */
internal object OnboardingAppIconTextures {

    private const val TEXTURE_SIZE_PX = 512
    private const val FACE_BACKGROUND_HEX = 0xFFF8F9FC.toInt()
    private const val ICON_SCALE_ON_FACE = 0.68f

    fun createAll(engine: Engine): Map<VideoOrbitApp, Texture> {
        val textures = LinkedHashMap<VideoOrbitApp, Texture>(VideoOrbitApp.entries.size)
        for (app in VideoOrbitApp.entries) {
            textures[app] = createTexture(engine, app)
        }
        return textures
    }

    fun destroyAll(engine: Engine, textures: Map<VideoOrbitApp, Texture>) {
        textures.values.forEach { texture ->
            runCatching { engine.destroyTexture(texture) }
        }
    }

    private fun createTexture(engine: Engine, app: VideoOrbitApp): Texture {
        val baseBitmap = renderIconBitmap(app)
        val mipLevels = (floor(log2(TEXTURE_SIZE_PX.toDouble())).toInt() + 1).coerceAtLeast(1)
        val texture = Texture.Builder()
            .width(TEXTURE_SIZE_PX)
            .height(TEXTURE_SIZE_PX)
            .levels(mipLevels)
            .sampler(Texture.Sampler.SAMPLER_2D)
            .format(Texture.InternalFormat.SRGB8_A8)
            .build(engine)

        // Upload CPU-downsampled mip chain (512 -> 256 -> ... -> 1) instead of GPU generateMipmaps
        var current = baseBitmap
        var dim = TEXTURE_SIZE_PX
        for (level in 0 until mipLevels) {
            // TextureHelper.setBitmap reads synchronously into a PixelBufferDescriptor copy
            TextureHelper.setBitmap(engine, texture, level, current)
            if (level < mipLevels - 1) {
                val nextDim = (dim / 2).coerceAtLeast(1)
                val next = Bitmap.createScaledBitmap(current, nextDim, nextDim, true)
                if (current !== next) {
                    current.recycle()
                }
                current = next
                dim = nextDim
            }
        }
        if (!current.isRecycled) {
            current.recycle()
        }
        return texture
    }

    private fun renderIconBitmap(app: VideoOrbitApp): Bitmap {
        val size = TEXTURE_SIZE_PX
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(FACE_BACKGROUND_HEX)

        val iconSize = size * ICON_SCALE_ON_FACE
        val inset = (size - iconSize) * 0.5f

        canvas.save()
        canvas.translate(inset, inset)
        drawAppEmblem(canvas, app, iconSize)
        canvas.restore()

        return bitmap
    }

    private fun drawAppEmblem(canvas: Canvas, app: VideoOrbitApp, s: Float) {
        val cx = s * 0.5f
        val cy = s * 0.5f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        when (app) {
            VideoOrbitApp.WHATSAPP -> {
                val green = 0xFF25D366.toInt()
                paint.style = Paint.Style.FILL
                paint.color = green
                canvas.drawCircle(cx, s * 0.49f, s * 0.42f, paint)

                val tail = Path().apply {
                    moveTo(s * 0.21f, s * 0.72f)
                    lineTo(s * 0.11f, s * 0.91f)
                    lineTo(s * 0.34f, s * 0.84f)
                    close()
                }
                canvas.drawPath(tail, paint)

                val handset = Path().apply {
                    moveTo(s * 0.35f, s * 0.33f)
                    quadTo(s * 0.31f, s * 0.50f, s * 0.48f, s * 0.63f)
                    quadTo(s * 0.59f, s * 0.70f, s * 0.67f, s * 0.62f)
                }
                paint.style = Paint.Style.STROKE
                paint.color = Color.WHITE
                paint.strokeWidth = s * 0.135f
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeJoin = Paint.Join.ROUND
                canvas.drawPath(handset, paint)
            }

            VideoOrbitApp.INSTAGRAM -> {
                paint.style = Paint.Style.FILL
                paint.shader = LinearGradient(
                    s * 0.08f, s * 0.92f, s * 0.92f, s * 0.08f,
                    intArrayOf(0xFFF58529.toInt(), 0xFFE1306C.toInt(), 0xFFFCBF49.toInt()),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(
                    RectF(s * 0.06f, s * 0.06f, s * 0.94f, s * 0.94f),
                    s * 0.26f, s * 0.26f, paint
                )

                paint.shader = null
                paint.style = Paint.Style.STROKE
                paint.color = Color.WHITE
                paint.strokeWidth = s * 0.078f
                canvas.drawRoundRect(
                    RectF(s * 0.23f, s * 0.23f, s * 0.77f, s * 0.77f),
                    s * 0.15f, s * 0.15f, paint
                )
                canvas.drawCircle(cx, cy, s * 0.135f, paint)

                paint.style = Paint.Style.FILL
                canvas.drawCircle(s * 0.65f, s * 0.35f, s * 0.044f, paint)
            }

            VideoOrbitApp.YOUTUBE -> {
                paint.style = Paint.Style.FILL
                paint.color = 0xFFFF0000.toInt()
                canvas.drawRoundRect(
                    RectF(s * 0.04f, s * 0.18f, s * 0.96f, s * 0.82f),
                    s * 0.20f, s * 0.20f, paint
                )

                val play = Path().apply {
                    moveTo(s * 0.405f, s * 0.355f)
                    lineTo(s * 0.665f, cy)
                    lineTo(s * 0.405f, s * 0.645f)
                    close()
                }
                paint.color = Color.WHITE
                canvas.drawPath(play, paint)
            }

            VideoOrbitApp.CHROME -> {
                val r = s * 0.44f
                val oval = RectF(cx - r, cy - r, cx + r, cy + r)
                paint.style = Paint.Style.FILL
                paint.color = 0xFFEA4335.toInt()
                canvas.drawArc(oval, -150f, 120f, true, paint)
                paint.color = 0xFFFBBC05.toInt()
                canvas.drawArc(oval, -30f, 120f, true, paint)
                paint.color = 0xFF34A853.toInt()
                canvas.drawArc(oval, 90f, 120f, true, paint)
                paint.color = Color.WHITE
                canvas.drawCircle(cx, cy, r * 0.50f, paint)
                paint.color = 0xFF4285F4.toInt()
                canvas.drawCircle(cx, cy, r * 0.37f, paint)
            }

            VideoOrbitApp.GMAIL -> {
                val stroke = s * 0.16f
                val leftX = s * 0.15f
                val rightX = s * 0.85f
                val topY = s * 0.27f
                val bottomY = s * 0.73f

                paint.style = Paint.Style.STROKE
                paint.strokeWidth = stroke
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeJoin = Paint.Join.ROUND

                paint.color = 0xFF4285F4.toInt()
                canvas.drawLine(leftX, bottomY, leftX, topY, paint)

                paint.color = 0xFF34A853.toInt()
                canvas.drawLine(rightX, bottomY, rightX, topY, paint)

                val mPath = Path().apply {
                    moveTo(leftX, topY + s * 0.02f)
                    lineTo(cx, s * 0.56f)
                    lineTo(rightX, topY + s * 0.02f)
                }
                paint.color = 0xFFEA4335.toInt()
                canvas.drawPath(mPath, paint)

                paint.color = 0xFFFBBC05.toInt()
                canvas.drawLine(rightX, topY, rightX, topY + s * 0.12f, paint)
            }

            VideoOrbitApp.DOCS -> {
                paint.style = Paint.Style.FILL
                val docPath = Path().apply {
                    moveTo(s * 0.19f, s * 0.08f)
                    lineTo(s * 0.61f, s * 0.08f)
                    lineTo(s * 0.81f, s * 0.28f)
                    lineTo(s * 0.81f, s * 0.92f)
                    lineTo(s * 0.19f, s * 0.92f)
                    close()
                }
                paint.color = 0xFF4285F4.toInt()
                canvas.drawPath(docPath, paint)

                val fold = Path().apply {
                    moveTo(s * 0.61f, s * 0.08f)
                    lineTo(s * 0.61f, s * 0.28f)
                    lineTo(s * 0.81f, s * 0.28f)
                    close()
                }
                paint.color = 0xFFAECBFB.toInt()
                canvas.drawPath(fold, paint)

                paint.style = Paint.Style.STROKE
                paint.color = Color.WHITE
                paint.strokeWidth = s * 0.07f
                paint.strokeCap = Paint.Cap.ROUND
                listOf(0.46f to 0.69f, 0.60f to 0.69f, 0.74f to 0.55f).forEach { (yFrac, endX) ->
                    canvas.drawLine(s * 0.31f, s * yFrac, s * endX, s * yFrac, paint)
                }
            }

            VideoOrbitApp.TELEGRAM -> {
                paint.style = Paint.Style.FILL
                paint.shader = LinearGradient(
                    cx, s * 0.06f, cx, s * 0.94f,
                    0xFF37AEE2.toInt(), 0xFF1E96C8.toInt(),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx, cy, s * 0.44f, paint)
                paint.shader = null

                val planeBody = Path().apply {
                    moveTo(s * 0.71f, s * 0.31f)
                    lineTo(s * 0.22f, s * 0.50f)
                    lineTo(s * 0.40f, s * 0.56f)
                    lineTo(s * 0.63f, s * 0.39f)
                    lineTo(s * 0.46f, s * 0.59f)
                    lineTo(s * 0.61f, s * 0.70f)
                    close()
                }
                paint.color = Color.WHITE
                canvas.drawPath(planeBody, paint)

                val wingFold = Path().apply {
                    moveTo(s * 0.40f, s * 0.56f)
                    lineTo(s * 0.43f, s * 0.69f)
                    lineTo(s * 0.49f, s * 0.62f)
                    close()
                }
                paint.color = 0xFFD0E8F5.toInt()
                canvas.drawPath(wingFold, paint)
            }

            VideoOrbitApp.TINDER -> {
                paint.style = Paint.Style.FILL
                paint.shader = LinearGradient(
                    cx, s * 0.09f, cx, s * 0.91f,
                    0xFFFF7854.toInt(), 0xFFFD297B.toInt(),
                    Shader.TileMode.CLAMP
                )
                val flame = Path().apply {
                    moveTo(cx, s * 0.91f)
                    cubicTo(s * 0.16f, s * 0.87f, s * 0.16f, s * 0.48f, s * 0.37f, s * 0.30f)
                    quadTo(s * 0.36f, s * 0.45f, s * 0.46f, s * 0.48f)
                    cubicTo(s * 0.51f, s * 0.31f, s * 0.48f, s * 0.16f, s * 0.51f, s * 0.09f)
                    cubicTo(s * 0.81f, s * 0.28f, s * 0.84f, s * 0.82f, cx, s * 0.91f)
                    close()
                }
                canvas.drawPath(flame, paint)
                paint.shader = null
            }
        }
    }
}

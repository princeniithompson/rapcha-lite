package com.princeniithompson.rapcha.screens

import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO

class ScreensArtifactsTest {

    companion object {
        private const val ARTIFACT_DIR =
            "/.aistudio/artifacts/brain/a6c1660d-08b3-4d65-baa4-e86f7a130723"
        private const val COLS = 4
        private const val ROWS = 3
        private const val PER_SHEET = COLS * ROWS
        private const val THUMB_W = 540
        private const val PAD = 28
        private const val CAPTION_H = 74
        private const val BORDER = 2
    }

    @Test
    fun generate_sheets_and_zip() {
        val root = ScreensCheckTest.resolveProjectRoot()
        val screensDir = File(root, "docs/screens")
        val outDir = File(ARTIFACT_DIR)
        outDir.mkdirs()

        val names = ScreensCheckTest.EXPECTED_NAMES
        require(names.size == 120) { "Expected 120 names, got ${names.size}" }

        // Probe first image aspect ratio to size thumbnail height cleanly
        val firstImg = ImageIO.read(File(screensDir, "${names.first()}.png"))
        val thumbH = (THUMB_W.toDouble() * firstImg.height / firstImg.width).toInt()
        val cellW = THUMB_W + PAD
        val cellH = thumbH + CAPTION_H + PAD
        val sheetW = COLS * cellW + PAD
        val sheetH = ROWS * cellH + PAD

        val sheetCount = (names.size + PER_SHEET - 1) / PER_SHEET
        for (sheetIdx in 0 until sheetCount) {
            val start = sheetIdx * PER_SHEET
            val end = (start + PER_SHEET).coerceAtMost(names.size)
            val canvas = BufferedImage(sheetW, sheetH, BufferedImage.TYPE_INT_RGB)
            val g = canvas.createGraphics()
            try {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

                g.color = Color.WHITE
                g.fillRect(0, 0, sheetW, sheetH)

                val labelFont = Font("SansSerif", Font.BOLD, 28)
                g.font = labelFont

                for (i in start until end) {
                    val slot = i - start
                    val col = slot % COLS
                    val row = slot / COLS
                    val x = PAD + col * cellW
                    val y = PAD + row * cellH
                    val baseName = names[i]
                    val file = File(screensDir, "$baseName.png")
                    assertTrue("Missing screenshot: ${file.absolutePath}", file.exists())
                    val src = ImageIO.read(file)

                    // Subtle border so light screenshots stand out crisply on white sheet
                    g.color = Color(0xD0, 0xD7, 0xDE)
                    g.fillRect(x - BORDER, y - BORDER, THUMB_W + BORDER * 2, thumbH + BORDER * 2)
                    g.drawImage(src, x, y, THUMB_W, thumbH, null)

                    // Big readable number + name underneath
                    val num = baseName.substringBefore("_")
                    val label = baseName.substringAfter("_").replace('_', ' ')
                    val text = "$num $label"
                    g.color = Color(0x11, 0x18, 0x27)
                    val fm = g.fontMetrics
                    val displayText = if (fm.stringWidth(text) > THUMB_W) {
                        var t = text
                        while (t.length > 4 && fm.stringWidth("$t...") > THUMB_W) {
                            t = t.dropLast(1)
                        }
                        "$t..."
                    } else {
                        text
                    }
                    val textX = x + (THUMB_W - fm.stringWidth(displayText)) / 2
                    val textY = y + thumbH + 46
                    g.drawString(displayText, textX, textY)
                }
            } finally {
                g.dispose()
            }
            val sheetNum = "%02d".format(sheetIdx + 1)
            val sheetFile = File(outDir, "Screens_Sheet_$sheetNum.png")
            ImageIO.write(canvas, "PNG", sheetFile)
            println("WROTE ${sheetFile.name} (${canvas.width}x${canvas.height}, ${sheetFile.length()} bytes)")
        }

        // Write zip of all 120 PNGs
        val zipFile = File(outDir, "Rapcha_All_Screens.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            names.forEach { baseName ->
                val f = File(screensDir, "$baseName.png")
                zos.putNextEntry(ZipEntry("$baseName.png"))
                f.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
        println("WROTE ${zipFile.name} (${zipFile.length()} bytes)")
    }
}

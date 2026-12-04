package com.princeniithompson.rapcha.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioRecorderMathTest {

    @Test
    fun `the capture buffer holds about one second even when the minimum is tiny`() {
        assertEquals(AudioRecorder.TARGET_BUFFER_BYTES, AudioRecorder.bufferSizeFor(640))
        assertEquals(32000, AudioRecorder.bufferSizeFor(1280))
        assertEquals(4 * 12000, AudioRecorder.bufferSizeFor(12000))
        assertTrue(AudioRecorder.bufferSizeFor(1) >= AudioRecorder.CHUNK_SIZE_BYTES * 2)
    }

    @Test
    fun `the last partial packet is flushed on Complete`() {
        val buf = ByteArray(AudioRecorder.CHUNK_SIZE_BYTES) { 1 }
        assertNull(AudioRecorder.tailPacket(buf, 0))
        assertNull(AudioRecorder.tailPacket(buf, 100))
        assertEquals(1280, AudioRecorder.tailPacket(buf, 1280)!!.size)
        // Odd byte counts are trimmed to whole 16-bit samples.
        assertEquals(1280, AudioRecorder.tailPacket(buf, 1281)!!.size)
    }

    @Test
    fun `speech-band meter passes 1 kHz voice and strongly attenuates 40 Hz rumble`() {
        fun sinePcm16(freqHz: Double, samples: Int, amplitude: Double = 10000.0): ByteArray {
            val out = ByteArray(samples * 2)
            for (n in 0 until samples) {
                val v = (kotlin.math.sin(2.0 * kotlin.math.PI * freqHz * n / AudioRecorder.SAMPLE_RATE) * amplitude)
                    .toInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                out[n * 2] = (v and 0xFF).toByte()
                out[n * 2 + 1] = ((v ushr 8) and 0xFF).toByte()
            }
            return out
        }

        val voiceMeter = SpeechBandMeter(AudioRecorder.SAMPLE_RATE, AudioRecorder.METER_FRAME_SAMPLES)
        val voicePcm = sinePcm16(freqHz = 1000.0, samples = AudioRecorder.METER_FRAME_SAMPLES * 4)
        var voiceDb = -96f
        for (frame in 0 until 4) {
            val db = voiceMeter.processSlice(voicePcm, frame * 640, 640)
            if (db != null) voiceDb = db
        }

        val rumbleMeter = SpeechBandMeter(AudioRecorder.SAMPLE_RATE, AudioRecorder.METER_FRAME_SAMPLES)
        val rumblePcm = sinePcm16(freqHz = 40.0, samples = AudioRecorder.METER_FRAME_SAMPLES * 6)
        var rumbleDb = -96f
        for (frame in 0 until 6) {
            val db = rumbleMeter.processSlice(rumblePcm, frame * 640, 640)
            if (db != null) rumbleDb = db
        }

        assertTrue("1 kHz voice must pass strongly (was $voiceDb dB)", voiceDb > -15f)
        assertTrue(
            "40 Hz rumble must be strongly attenuated vs 1 kHz voice (voice=$voiceDb dB, rumble=$rumbleDb dB)",
            voiceDb - rumbleDb >= 20f
        )
    }
}

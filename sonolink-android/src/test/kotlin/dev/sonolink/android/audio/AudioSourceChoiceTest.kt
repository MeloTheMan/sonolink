package dev.sonolink.android.audio

import dev.sonolink.android.VolumeRatio
import kotlin.test.Test
import kotlin.test.assertEquals

class AudioSourceChoiceTest {
    @Test
    fun unprocessedOnlyWhenPropertyIsTrue() {
        assertEquals(CaptureSource.UNPROCESSED, CaptureSource.choose("true"))
        assertEquals(CaptureSource.VOICE_RECOGNITION, CaptureSource.choose(null))
        assertEquals(CaptureSource.VOICE_RECOGNITION, CaptureSource.choose("false"))
        assertEquals(CaptureSource.VOICE_RECOGNITION, CaptureSource.choose(""))
    }

    @Test
    fun androidConstantsAreNeverMicOrVoiceCommunication() {
        // MediaRecorder.AudioSource: MIC = 1, VOICE_COMMUNICATION = 7, VOICE_RECOGNITION = 6, UNPROCESSED = 9.
        assertEquals(9, CaptureSource.UNPROCESSED.androidSource)
        assertEquals(6, CaptureSource.VOICE_RECOGNITION.androidSource)
    }

    @Test
    fun volumeRatioClamped() {
        assertEquals(0.5f, VolumeRatio.of(7, 14))
        assertEquals(1f, VolumeRatio.of(20, 15))
        assertEquals(0f, VolumeRatio.of(3, 0))
        assertEquals(0f, VolumeRatio.of(-1, 15))
    }
}

package com.focusguard.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.Random
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Simple low-volume white-noise generator. Audio is generated locally and stops
 * when stop() is called; no audio files or network access are used.
 */
class WhiteNoisePlayer {
    private val running = AtomicBoolean(false)
    private var worker: Thread? = null
    private var track: AudioTrack? = null

    @Synchronized
    fun start(volume: Float = 0.18f) {
        if (running.get()) return
        val sampleRate = 22050
        val minBytes = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBytes <= 0) return
        val bufferSize = maxOf(minBytes, 4096)
        val audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = audioTrack
        running.set(true)
        audioTrack.setVolume(volume.coerceIn(0f, 0.35f))
        audioTrack.play()
        worker = thread(name = "FocusGuardWhiteNoise", isDaemon = true) {
            val random = Random()
            val samples = ShortArray(bufferSize / 2)
            while (running.get()) {
                for (i in samples.indices) {
                    samples[i] = (random.nextInt(65536) - 32768).toShort()
                }
                val written = audioTrack.write(samples, 0, samples.size)
                if (written < 0) break
            }
        }
    }

    @Synchronized
    fun stop() {
        running.set(false)
        try { worker?.join(250) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        worker = null
        try { track?.pause() } catch (_: Exception) {}
        try { track?.flush() } catch (_: Exception) {}
        try { track?.release() } catch (_: Exception) {}
        track = null
    }
}

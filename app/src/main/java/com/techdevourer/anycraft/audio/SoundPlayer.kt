package com.techdevourer.anycraft.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.techdevourer.anycraft.proto.MuLaw
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Plays the craft's microphone. Radio packets arrive unevenly, so playback starts [BUFFER_MS] behind,
 * and anything that would push the delay past [MAX_DELAY_MS] is skipped.
 */
class SoundPlayer {
    private val queue = ArrayBlockingQueue<ShortArray>(32)
    @Volatile private var running = false
    private var worker: Thread? = null

    fun start() {
        if (running) return
        running = true
        worker = thread(name = "sound") { loop() }
    }

    fun stop() {
        running = false
        worker?.join()
        worker = null
        queue.clear()
    }

    fun play(samples: ShortArray) {
        if (!running) return
        while (!queue.offer(samples)) queue.poll()
    }

    private fun loop() {
        val format = AudioFormat.Builder()
            .setSampleRate(MuLaw.SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val minimum = AudioTrack.getMinBufferSize(
            MuLaw.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minimum, samplesIn(MAX_DELAY_MS) * 2 * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        try {
            track.play()
            var written = 0 // wraps the same way as playbackHeadPosition, so the difference stays right
            val silence = ShortArray(samplesIn(BUFFER_MS))
            while (running) {
                val samples = queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                val waiting = written - track.playbackHeadPosition
                if (waiting > samplesIn(MAX_DELAY_MS)) continue
                if (waiting <= 0) written += maxOf(track.write(silence, 0, silence.size), 0)
                written += maxOf(track.write(samples, 0, samples.size), 0)
            }
        } finally {
            track.release()
        }
    }

    private fun samplesIn(ms: Int) = MuLaw.SAMPLE_RATE * ms / 1000

    private companion object {
        const val BUFFER_MS = 150
        const val MAX_DELAY_MS = 400
    }
}

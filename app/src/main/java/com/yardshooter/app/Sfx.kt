package com.yardshooter.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** Sounds made in code, so there are no audio files to ship. */
class Sfx {

    private val rate = 22050
    private val shotTrack: AudioTrack? = build(makeShot())
    private val dingTrack: AudioTrack? = build(makeDing())

    fun shot() = play(shotTrack)

    fun ding() = play(dingTrack)

    fun release() {
        try {
            shotTrack?.release()
            dingTrack?.release()
        } catch (e: Exception) {
        }
    }

    private fun makeShot(): ShortArray {
        val n = (rate * 0.20).toInt()
        val rnd = Random(7)
        return ShortArray(n) { i ->
            val t = i / rate.toDouble()
            val noise = rnd.nextDouble() * 2.0 - 1.0
            val thump = sin(2.0 * PI * 90.0 * t)
            val v = (noise * 0.7 + thump * 0.5) * exp(-t * 26.0) * 0.9
            (v.coerceIn(-1.0, 1.0) * 32767.0).toInt().toShort()
        }
    }

    private fun makeDing(): ShortArray {
        val n = (rate * 0.12).toInt()
        return ShortArray(n) { i ->
            val t = i / rate.toDouble()
            val v = sin(2.0 * PI * 1500.0 * t) * exp(-t * 30.0) * 0.6
            (v * 32767.0).toInt().toShort()
        }
    }

    private fun build(data: ShortArray): AudioTrack? {
        return try {
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(data.size * 2)
                .build()
            track.write(data, 0, data.size)
            track
        } catch (e: Exception) {
            null
        }
    }

    private fun play(track: AudioTrack?) {
        if (track == null) return
        try {
            // A static track has to be stopped and rewound before it plays again.
            track.stop()
            track.reloadStaticData()
            track.play()
        } catch (e: Exception) {
        }
    }
}

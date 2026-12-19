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

    // One shot sound per weapon, in Weapon order: pistol crack, rifle snap, sniper boom.
    private val shotTracks: List<AudioTrack?> = listOf(
        build(makeShot(seconds = 0.18, decay = 28.0, thumpHz = 110.0, noise = 0.70, gain = 0.85)),
        build(makeShot(seconds = 0.12, decay = 42.0, thumpHz = 150.0, noise = 0.80, gain = 0.75)),
        build(makeShot(seconds = 0.50, decay = 10.0, thumpHz = 60.0, noise = 0.60, gain = 1.00))
    )
    private val dingTrack: AudioTrack? = build(makeDing())

    fun shot(weapon: Weapon) = play(shotTracks[weapon.ordinal])

    fun ding() = play(dingTrack)

    fun release() {
        try {
            shotTracks.forEach { it?.release() }
            dingTrack?.release()
        } catch (e: Exception) {
        }
    }

    private fun makeShot(seconds: Double, decay: Double, thumpHz: Double, noise: Double, gain: Double): ShortArray {
        val n = (rate * seconds).toInt()
        val rnd = Random(7)
        return ShortArray(n) { i ->
            val t = i / rate.toDouble()
            val hiss = rnd.nextDouble() * 2.0 - 1.0
            val thump = sin(2.0 * PI * thumpHz * t)
            val v = (hiss * noise + thump * 0.5) * exp(-t * decay) * gain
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

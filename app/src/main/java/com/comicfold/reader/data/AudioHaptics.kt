package com.comicfold.reader.data

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import uniffi.foldcomic_ffi.ffiSynthesizePaperRustle
import kotlin.concurrent.thread

/**
 * Native Android audio & haptic controller powered by Rust's procedural
 * pink-noise paper-rustle synthesizer.
 */
class AudioHaptics(private val context: Context) {

    private val sampleRate = 44100
    @Volatile
    private var cachedRustlePcm: ShortArray? = null

    fun prewarm() {
        if (cachedRustlePcm != null) return
        thread(isDaemon = true, name = "foldcomic-audio-init") {
            runCatching {
                val samples = ffiSynthesizePaperRustle(sampleRate.toUInt(), 1.0f)
                cachedRustlePcm = ShortArray(samples.size) { i ->
                    (samples[i].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
                }
            }
        }
    }

    fun playPaperRustle() {
        val pcm = cachedRustlePcm ?: return
        thread(isDaemon = true, name = "foldcomic-rustle") {
            runCatching {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcm.size * 2)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep(340)
                track.stop()
                track.release()
            }
        }
    }

    fun hapticTick(light: Boolean = true) {
        runCatching {
            val durationMs = if (light) 8L else 15L
            val amplitude = if (light) 90 else 180
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val mgr = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                mgr?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator?.hasVibrator() == true) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(durationMs, amplitude))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(durationMs)
                }
            }
        }
    }
}

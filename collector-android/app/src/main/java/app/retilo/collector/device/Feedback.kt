package app.retilo.collector.device

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import app.retilo.collector.core.Journal
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Trzy rozróżnialne sygnały jak na starym kolektorze: przyjęte, nie znaleziono, błąd. Pracownik słyszy wynik bez
 * patrzenia na ekran. Dźwięk nigdy nie może zatrzymać pracy, więc jego błąd idzie tylko do dziennika.
 */
class Feedback(context: Context, private val settings: Settings) {
    /** Częstotliwość (0 = cisza) i czas w ms. */
    private class Sound(vararg val tones: Pair<Int, Int>)

    private val player = Executors.newSingleThreadExecutor()
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Vibrator::class.java)
    }

    fun ok() = play(OK, 0)
    fun notFound() = play(NOT_FOUND, 400)
    fun error() = play(ERROR, 250)

    private fun play(sound: Sound, vibration: Long) {
        try {
            if (settings.vibrate && vibration > 0 && vibrator?.hasVibrator() == true) {
                vibrator.vibrate(VibrationEffect.createOneShot(vibration, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } catch (error: RuntimeException) {
            Journal.write("Wibracja", error)
        }
        val gain = GAINS[settings.volume]
        if (gain > 0) player.execute { sound(sound, gain) }
    }

    private fun sound(sound: Sound, gain: Double) {
        try {
            val samples = samples(sound, gain)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.size * 2).build()
            try {
                track.write(samples, 0, samples.size)
                track.play()
                Thread.sleep(samples.size * 1000L / RATE + 60)
            } finally {
                track.release()
            }
        } catch (error: Exception) {
            Journal.write("Dźwięk", error)
        }
    }

    private fun samples(sound: Sound, gain: Double): ShortArray {
        val result = ShortArray(sound.tones.sumOf { it.second * RATE / 1000 })
        var at = 0
        for ((frequency, length) in sound.tones) {
            val count = length * RATE / 1000
            for (i in 0 until count) {
                // Krótkie narastanie i wygaszanie, żeby sygnał nie trzaskał.
                val edge = min(1.0, min(i, count - i) / (RATE * 0.004))
                result[at++] = (sin(2 * PI * frequency * i / RATE) * edge * gain * Short.MAX_VALUE).toInt().toShort()
            }
        }
        return result
    }

    private companion object {
        const val RATE = 44_100
        val GAINS = listOf(0.0, 0.15, 0.45, 1.0)
        val OK = Sound(2000 to 70)
        val NOT_FOUND = Sound(1200 to 140, 0 to 40, 700 to 220)
        val ERROR = Sound(320 to 120, 0 to 60, 320 to 120, 0 to 60, 320 to 160)
    }
}

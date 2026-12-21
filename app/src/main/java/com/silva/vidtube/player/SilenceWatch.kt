package com.silva.vidtube.player

import android.os.Handler
import android.os.Looper
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Escucha el audio mientras suena (sin modificarlo).
 * - Silencio total de [DEAD_AIR_MS] o más (lo que deja YouTube al cortar canciones por
 *   derechos de autor): avisa con [onDeadAir] para saltarlo, y con [onSoundBack] cuando vuelve
 *   el sonido. La música o la voz reales nunca son silencio digital.
 * - Si dura más de [MIN_SILENCE_MS], avisa también una vez por video con [onLongSilence].
 */
object SilenceWatch : TeeAudioProcessor.AudioBufferSink {
    private const val DEAD_AIR_MS = 1_200L
    private const val MIN_SILENCE_MS = 2_000L
    private const val SILENT = 0.004f

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var sampleRate = 44_100
    @Volatile private var channels = 2
    @Volatile private var encoding = C.ENCODING_PCM_16BIT
    private var silentFrames = 0L
    @Volatile private var reported = false
    @Volatile private var inDeadAir = false
    /** Lo llama el reproductor cuando hay silencio largo; decide en el hilo principal. */
    @Volatile var onLongSilence: (() -> Unit)? = null
    /** Empezó un silencio total (hilo principal). */
    @Volatile var onDeadAir: (() -> Unit)? = null
    /** Volvió el sonido después de un silencio total (hilo principal). */
    @Volatile var onSoundBack: (() -> Unit)? = null

    /** Video nuevo: se vuelve a escuchar desde cero. */
    fun reset() {
        silentFrames = 0
        reported = false
        inDeadAir = false
    }

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        sampleRate = sampleRateHz.coerceAtLeast(1)
        channels = channelCount.coerceAtLeast(1)
        this.encoding = encoding
        // Al adelantar o cambiar de video no se arrastra el conteo. Si se estaba saltando un
        // silencio, se sigue hasta que vuelva el sonido.
        silentFrames = 0
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        if (onDeadAir == null && onLongSilence == null) return
        val b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        var loud = false
        var samples = 0
        when (encoding) {
            C.ENCODING_PCM_FLOAT -> {
                val f = b.asFloatBuffer()
                samples = f.remaining()
                while (f.hasRemaining()) if (abs(f.get()) > SILENT) { loud = true; break }
            }
            C.ENCODING_PCM_16BIT -> {
                val s = b.asShortBuffer()
                samples = s.remaining()
                val limit = (SILENT * 32768).toInt()
                while (s.hasRemaining()) if (abs(s.get().toInt()) > limit) { loud = true; break }
            }
            else -> return
        }
        if (loud) {
            silentFrames = 0
            if (inDeadAir) {
                inDeadAir = false
                main.post { onSoundBack?.invoke() }
            }
            return
        }
        silentFrames += samples / channels
        val silentMs = silentFrames * 1000L / sampleRate
        if (!inDeadAir && silentMs >= DEAD_AIR_MS) {
            inDeadAir = true
            main.post { onDeadAir?.invoke() }
        }
        if (!reported && silentMs >= MIN_SILENCE_MS) {
            reported = true
            main.post { onLongSilence?.invoke() }
        }
    }
}

package com.silva.vidtube.player

import android.os.Handler
import android.os.Looper
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Escucha el audio mientras suena (sin modificarlo). Si en medio de un mix o concierto aparece
 * silencio absoluto por más de [MIN_SILENCE_MS] —lo que deja YouTube al cortar canciones por
 * derechos de autor— avisa una vez por video. La música real nunca es silencio digital.
 */
object SilenceWatch : TeeAudioProcessor.AudioBufferSink {
    private const val MIN_SILENCE_MS = 2_000L
    private const val SILENT = 0.004f

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var sampleRate = 44_100
    @Volatile private var channels = 2
    @Volatile private var encoding = C.ENCODING_PCM_16BIT
    private var silentFrames = 0L
    @Volatile private var reported = false
    /** Lo llama el reproductor cuando hay silencio largo; decide en el hilo principal. */
    @Volatile var onLongSilence: (() -> Unit)? = null

    /** Video nuevo: se vuelve a escuchar desde cero. */
    fun reset() {
        silentFrames = 0
        reported = false
    }

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
        sampleRate = sampleRateHz.coerceAtLeast(1)
        channels = channelCount.coerceAtLeast(1)
        this.encoding = encoding
        silentFrames = 0 // al adelantar o cambiar de video no se arrastra el conteo
    }

    override fun handleBuffer(buffer: ByteBuffer) {
        if (reported || onLongSilence == null) return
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
        if (loud) { silentFrames = 0; return }
        silentFrames += samples / channels
        if (silentFrames * 1000L / sampleRate >= MIN_SILENCE_MS) {
            reported = true
            main.post { onLongSilence?.invoke() }
        }
    }
}

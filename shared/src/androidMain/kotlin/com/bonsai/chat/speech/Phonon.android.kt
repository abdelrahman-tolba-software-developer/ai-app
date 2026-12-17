package com.bonsai.chat.speech

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile

/** Called from native code with each block of 24 kHz mono PCM; return false to stop. */
internal fun interface PhononPcmCallback {
    fun onPcm(pcm: FloatArray, count: Int): Boolean
}

/**
 * JNI shell onto libbonsai-phonon (native/jni/phonon_jni.cpp), which dlopen()s
 * the Rust libptts_ffi.so on first use. Either library missing — an emulator
 * ABI not built, or native/phonon/build-android.sh never run — leaves
 * [isAvailable] false rather than crashing.
 */
internal object PhononNative {
    private val shimLoaded: Boolean = runCatching { System.loadLibrary("bonsai-phonon") }.isSuccess

    val isAvailable: Boolean by lazy { shimLoaded && nativeIsAvailable() }

    fun lastError(): String = if (shimLoaded) nativeLastError() else "libbonsai-phonon missing"

    @JvmStatic external fun nativeIsAvailable(): Boolean
    @JvmStatic external fun nativeLoad(dir: String, lang: String): Long
    @JvmStatic external fun nativeSpeak(handle: Long, text: String, callback: PhononPcmCallback): Boolean
    @JvmStatic external fun nativeSetVoice(handle: Long, name: String): Boolean
    @JvmStatic external fun nativeFree(handle: Long)
    @JvmStatic external fun nativeLastError(): String
}

private const val SAMPLE_RATE = 24_000

private class AndroidPhononBackend : PhononBackend {
    /** ptts calls block and must come from one thread at a time. */
    private val worker: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    override fun unavailableReason(): String? =
        if (PhononNative.isAvailable) null else "The natural voice is not included in this build."

    override suspend fun load(dir: String, lang: String): PhononVoice = withContext(worker) {
        val handle = PhononNative.nativeLoad(dir, lang)
        if (handle == 0L) throw IllegalStateException(PhononNative.lastError())
        // a checkpoint folder lists its default-voice.safetensors as "default"
        PhononNative.nativeSetVoice(handle, "default")
        AndroidPhononVoice(handle, worker)
    }
}

private class AndroidPhononVoice(
    private var handle: Long,
    private val worker: CoroutineDispatcher,
) : PhononVoice {

    @Volatile private var stopRequested = false
    @Volatile private var track: AudioTrack? = null

    override suspend fun speak(text: String) = withContext(worker) {
        check(handle != 0L) { "voice closed" }
        stopRequested = false
        val out = newTrack().also { track = it }
        val ctx = currentCoroutineContext()
        var written = 0
        try {
            out.play()
            val ok = PhononNative.nativeSpeak(handle, text) { pcm, count ->
                if (stopRequested || !ctx.isActive) return@nativeSpeak false
                // blocking write paces synthesis to playback through the
                // library's bounded buffers, so memory stays flat
                out.write(pcm, 0, count, AudioTrack.WRITE_BLOCKING)
                written += count
                !stopRequested
            }
            if (!ok && !stopRequested && ctx.isActive) {
                throw IllegalStateException(PhononNative.lastError())
            }
            ctx.ensureActive()
            if (!stopRequested) drain(out, written)
        } finally {
            track = null
            runCatching { out.stop() }
            out.release()
        }
    }

    /** Wait for the tail of the buffer to play out instead of clipping it. */
    private suspend fun drain(out: AudioTrack, written: Int) {
        while (!stopRequested && currentCoroutineContext().isActive) {
            val head = out.playbackHeadPosition
            if (head >= written || out.playState != AudioTrack.PLAYSTATE_PLAYING) break
            kotlinx.coroutines.delay(20)
        }
    }

    override fun stop() {
        stopRequested = true
        track?.let { runCatching { it.pause(); it.flush() } }
    }

    override suspend fun close() = withContext(worker) {
        if (handle != 0L) {
            PhononNative.nativeFree(handle)
            handle = 0L
        }
    }

    private fun newTrack(): AudioTrack {
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val minBuffer = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT,
        )
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM)
            // ~200 ms of headroom over the minimum keeps frames from underrunning
            .setBufferSizeInBytes(maxOf(minBuffer, SAMPLE_RATE / 5 * 4))
            .build()
    }
}

actual fun platformPhonon(): PhononBackend = AndroidPhononBackend()

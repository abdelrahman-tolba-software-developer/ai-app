package com.bonsai.chat.speech

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Voice input and output through the operating system's own speech stack.
 *
 * Nothing is bundled and nothing is uploaded: iOS uses `AVSpeechSynthesizer`
 * plus an on-device `SFSpeechRecognizer`, Android uses `TextToSpeech` plus
 * `createOnDeviceSpeechRecognizer`. Both are English-only today, which is why
 * the language tag is a constant rather than a setting — widening it means
 * passing a locale through here and re-checking which voices each OS actually
 * has installed, not just adding a picker.
 *
 * The interfaces exist so [SpeechController] (and its tests) can run against
 * fakes: the platform classes cannot be constructed in commonTest.
 */

/** BCP-47 tag used for both directions. */
const val SPEECH_LANGUAGE: String = "en-US"

/** One step of a dictation session. */
sealed interface SttEvent {
    /** Live hypothesis, replacing the previous partial in full. */
    data class Partial(val text: String) : SttEvent

    /** Accepted transcript. Terminal: exactly one follows a successful session. */
    data class Final(val text: String) : SttEvent

    /** Terminal failure. [message] is written for the user, not the log. */
    data class Failed(val message: String) : SttEvent
}

/** OS text-to-speech. */
interface TtsEngine {
    /** True from the moment audio starts until the queue drains or [stop] lands. */
    val isSpeaking: StateFlow<Boolean>

    /**
     * Queue [text] and suspend until it has finished playing. Cancelling the
     * caller must cut the audio off, not leave it playing unattended.
     *
     * @throws SpeechUnavailableException when the device cannot synthesise
     *   English at all, so the caller can say so instead of playing silence.
     */
    suspend fun speak(text: String)

    /** Cut off at the next word boundary. Safe to call when idle. */
    fun stop()
}

/**
 * The OS has no usable English voice. [message] is user-facing, so
 * [SpeechController] can show it verbatim as a notice.
 */
class SpeechUnavailableException(message: String) : Exception(message)

/** OS microphone-to-text. */
interface SttEngine {
    /** True while the microphone is open. */
    val isListening: StateFlow<Boolean>

    /**
     * Cold flow: collecting opens the microphone, cancelling closes it. Emits
     * any number of [SttEvent.Partial] then exactly one terminal event.
     */
    fun listen(): Flow<SttEvent>
}

/** Platform bindings. Both may report failure through their events rather than
 * throwing at construction, because a device can legitimately have no voice
 * (an emulator without a TTS engine, a Mac/iPad without on-device dictation). */
expect fun platformTts(): TtsEngine

expect fun platformStt(): SttEngine

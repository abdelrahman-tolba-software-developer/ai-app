package com.bonsai.chat.speech

/**
 * iOS has no Phonon binding yet. Upstream's Apple path is the PhononTTS Swift
 * package over a Core ML bundle (iOS 18+, ~96 MB), which neither loads the
 * CPU checkpoint this app downloads nor fits the iOS 15 deployment target;
 * wiring it means a Swift-side engine handed to Kotlin through the Swift
 * bridge. Until then the natural-voice option reports itself unavailable and
 * the OS voice keeps speaking.
 */
private object UnsupportedPhonon : PhononBackend {
    override fun unavailableReason(): String =
        "The natural voice is not available on iPhone yet — the system voice is used."

    override suspend fun load(dir: String, lang: String): PhononVoice =
        throw SpeechUnavailableException(unavailableReason())
}

actual fun platformPhonon(): PhononBackend = UnsupportedPhonon

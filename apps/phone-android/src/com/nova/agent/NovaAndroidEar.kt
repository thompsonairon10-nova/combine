package com.nova.agent

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** All recognizer operations stay on the main thread. Pause capture during playback. */
internal class NovaAndroidEar(
    private val context: Context,
    private val active: () -> Boolean,
    private val words: (String) -> Unit,
    private val failed: (String) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private var current: SpeechRecognizer? = null
    private var offline = Build.VERSION.SDK_INT >= 31 &&
        runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
    private var busyRetries = 0

    fun available() = offline || SpeechRecognizer.isRecognitionAvailable(context)

    fun pause() {
        main.post { release() }
    }

    private fun release() {
        val previous = current
        current = null
        runCatching { previous?.cancel() }
        runCatching { previous?.destroy() }
    }

    fun listen(delay: Long = 0) {
        main.postDelayed({
            if (!active() || current != null) return@postDelayed
            try {
                val sr = if (offline && Build.VERSION.SDK_INT >= 31)
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                else SpeechRecognizer.createSpeechRecognizer(context)
                current = sr
                sr.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onPartialResults(results: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                    override fun onError(error: Int) {
                        if (current !== sr) return
                        release()
                        if (!active()) return
                        when {
                            error == SpeechRecognizer.ERROR_NO_MATCH ||
                                error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> listen(400)
                            offline && error in 12..13 && SpeechRecognizer.isRecognitionAvailable(context) -> {
                                offline = false
                                listen(400)
                            }
                            error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY && busyRetries++ < 2 -> listen(750)
                            else -> failed("Android speech recognition failed (code $error)")
                        }
                    }
                    override fun onResults(results: Bundle?) {
                        if (current !== sr) return
                        release()
                        if (!active()) return
                        busyRetries = 0
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty()
                        if (text.isEmpty()) listen(400) else words(text)
                    }
                })
                sr.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, offline))
            } catch (_: Exception) {
                release()
                if (active()) failed("Android speech recognition could not start")
            }
        }, delay)
    }
}

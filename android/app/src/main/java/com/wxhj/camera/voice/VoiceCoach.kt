package com.wxhj.camera.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** 用系统语音读出提示。只在主线程使用。 */
class VoiceCoach(context: Context, private val onUnavailable: () -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    // 说话时把别的音乐压低，说完恢复。
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()

    private var isReady = false
    private val engine: TextToSpeech = TextToSpeech(context) { status -> prepare(status) }

    private fun prepare(status: Int) {
        val isSupported = status == TextToSpeech.SUCCESS &&
            engine.setLanguage(Locale.SIMPLIFIED_CHINESE) >= TextToSpeech.LANG_AVAILABLE
        if (!isSupported) {
            onUnavailable()
            return
        }
        engine.setAudioAttributes(attributes)
        engine.setSpeechRate(1.1f)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) = releaseFocus()

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = releaseFocus()
        })
        isReady = true
    }

    fun say(text: String) {
        if (!isReady) return
        audio.requestAudioFocus(focus)
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, text)
    }

    fun stop() {
        if (!isReady) return
        engine.stop()
        releaseFocus()
    }

    fun close() {
        stop()
        engine.shutdown()
    }

    private fun releaseFocus() {
        audio.abandonAudioFocusRequest(focus)
    }
}

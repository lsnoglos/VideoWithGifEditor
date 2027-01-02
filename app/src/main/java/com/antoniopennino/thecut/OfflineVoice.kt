package com.antoniopennino.thecut

import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.*
import java.io.File

internal object OfflineVoice {
    suspend fun speak(host: VideoEditingActivity, text: String, file: File) {
        val init = CompletableDeferred<Int>()
        val tts = TextToSpeech(host) { init.complete(it) }
        try {
            check(withTimeout(15000L) { init.await() } == TextToSpeech.SUCCESS)
            val voice = tts.voices.orEmpty().filter {
                it.locale.language=="es" && !it.isNetworkConnectionRequired &&
                    it.features?.contains("notInstalled") != true
            }.maxByOrNull { it.quality } ?: error("Instalá una voz de español sin conexión en Android")
            check(tts.setVoice(voice)==TextToSpeech.SUCCESS)
            val finished = CompletableDeferred<Boolean>()
            tts.setOnUtteranceProgressListener(object: UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { finished.complete(true) }
                override fun onError(id: String?) { finished.complete(false) }
            })
            check(tts.synthesizeToFile(text,android.os.Bundle(),file,"noel")==TextToSpeech.SUCCESS)
            check(withTimeout(180000L) { finished.await() })
        } finally { tts.stop(); tts.shutdown() }
    }
}
package com.unrealvision.session

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import com.unrealvision.Prefs
import com.unrealvision.adb.AccessLog
import com.unrealvision.core.input.AppNames
import com.unrealvision.core.input.IntentSink
import com.unrealvision.core.input.Spoken
import com.unrealvision.core.input.VoiceCommands
import com.unrealvision.ui.AppEntry
import com.unrealvision.ui.AppRepository

/**
 * Push to talk: listens from [start] until [stop] or until the speaker pauses, does what was
 * said, and types what is no command. Never listens by itself.
 *
 * Russian on the phone itself where its maker installed that, otherwise through the phone's
 * usual recogniser. Everything here happens on the main thread, as the recogniser demands.
 */
class Voice(context: Context, private val prefs: Prefs, private val sink: IntentSink, private val host: Host) {
    interface Host {
        /** Listening; [heard] is what was understood so far, empty at first. */
        fun onListening(heard: String)

        /** Over; [said] is what was understood, and [used] whether anything came of it. */
        fun onListened(said: String, used: Boolean)

        /** Something the user has to know, once. */
        fun showMessage(text: String)

        fun launch(app: AppEntry)

        /** Puts [text] into the field that has the focus; false when there is none. */
        fun type(text: String): Boolean
    }

    private val app = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val player = IntentPlayer(handler, sink)
    private var recognizer: SpeechRecognizer? = null

    /** The phone can do Russian by itself; null while that has not been asked. */
    private var onDevice: Boolean? = null
    private val told = HashSet<String>()

    var listening = false
        private set
    private var heard = ""

    /** Some recognisers fail without a word; the microphone must not stay open for that. */
    private val giveUp = Runnable {
        note("распознаватель не ответил за ${LIMIT_MS / 1000} с")
        finish("", used = false)
        drop()
    }

    /** Asks once what the phone can recognise, so that the first [start] need not wait for it. */
    fun prepare() {
        if (!prefs.voice) {
            // Switched off: that counts at once, also for what is being said.
            release()
            return
        }
        if (onDevice != null || Build.VERSION.SDK_INT < 33) return
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(app)) {
            onDevice = false
            note("распознавания на самом телефоне нет, есть обычное: ${SpeechRecognizer.isRecognitionAvailable(app)}")
            return
        }
        askSupport()
    }

    @RequiresApi(33)
    private fun askSupport() {
        onDevice = false
        try {
            val asked = SpeechRecognizer.createOnDeviceSpeechRecognizer(app)
            asked.checkRecognitionSupport(intent(), app.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(support: RecognitionSupport) {
                    onDevice = support.installedOnDeviceLanguages.any { it.startsWith("ru") }
                    note(
                        "на телефоне установлено ${support.installedOnDeviceLanguages}, " +
                            "можно скачать ${support.supportedOnDeviceLanguages.filter { it.startsWith("ru") }}",
                    )
                    asked.destroy()
                }

                override fun onError(error: Int) {
                    note("проверка языков на телефоне: ошибка $error")
                    asked.destroy()
                }
            })
        } catch (t: Throwable) {
            note("проверка языков на телефоне: $t")
        }
    }

    private fun intent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANGUAGE)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 4)
        if (Build.VERSION.SDK_INT >= 33) {
            putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(VoiceCommands.phrases))
        }
    }

    /** Listens. Asked again while listening, it ends that: a key that is no use to hold is a switch. */
    fun start() {
        if (listening) {
            stop()
            return
        }
        val hindrance = when {
            !prefs.voice -> "Голос выключен. Включите его в настройках управления."
            app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                NO_MICROPHONE
            onDevice != true && !SpeechRecognizer.isRecognitionAvailable(app) -> "На телефоне нет распознавания речи."
            else -> null
        }
        if (hindrance != null) {
            if (told.add(hindrance)) host.showMessage(hindrance)
            return
        }
        try {
            val current = recognizer ?: create().also { recognizer = it }
            listening = true
            heard = ""
            current.startListening(intent())
            handler.postDelayed(giveUp, LIMIT_MS)
            host.onListening("")
        } catch (t: Throwable) {
            note("не запустилось: $t")
            finish("", used = false)
            drop()
        }
    }

    /** What was said until now counts; the result comes a moment later. */
    fun stop() {
        if (listening) recognizer?.stopListening()
    }

    /** The session ends: nothing is listened to and nothing is done any more. */
    fun release() {
        player.stop()
        if (listening) finish("", used = false)
        drop()
    }

    private fun create(): SpeechRecognizer {
        val made = if (onDevice == true && Build.VERSION.SDK_INT >= 31) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(app)
        } else {
            SpeechRecognizer.createSpeechRecognizer(app)
        }
        made.setRecognitionListener(Listener(made))
        return made
    }

    private fun drop() {
        recognizer?.destroy()
        recognizer = null
    }

    private fun finish(said: String, used: Boolean) {
        handler.removeCallbacks(giveUp)
        if (!listening) return
        listening = false
        host.onListened(said, used)
    }

    private inner class Listener(private val source: SpeechRecognizer) : RecognitionListener {
        private val current: Boolean get() = listening && recognizer === source

        private fun words(results: Bundle?): List<String> =
            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().filter { it.isNotBlank() }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!current) return
            val text = words(partialResults).firstOrNull() ?: return
            if (text == heard) return
            heard = text
            host.onListening(text)
        }

        override fun onResults(results: Bundle?) {
            if (!current) return
            val guesses = words(results).ifEmpty { listOf(heard).filter { it.isNotEmpty() } }
            val best = guesses.firstOrNull()
            if (best == null) finish("", used = false) else understand(guesses, best)
        }

        override fun onError(error: Int) {
            if (!current) return
            var trouble: String? = null
            when (error) {
                // Nothing was said, or nothing that makes words: no fault of anybody.
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {}
                ERROR_LANGUAGE_NOT_SUPPORTED, ERROR_LANGUAGE_UNAVAILABLE -> {
                    note("${if (onDevice == true) "на телефоне" else "обычное распознавание"}: нет $LANGUAGE (ошибка $error)")
                    if (onDevice == true) onDevice = false else trouble = "Распознавание не знает русского языка. Скачайте его в настройках голосового ввода телефона."
                }
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> {
                    note("нет связи (ошибка $error)")
                    trouble = "Распознавание речи этого телефона не работает без интернета."
                }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    val allowed = app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    note("микрофон не дали (ошибка $error), разрешение ${if (allowed) "есть" else "нет"}")
                    trouble = if (allowed) "Телефон не дал включить микрофон." else NO_MICROPHONE
                }
                else -> note("ошибка $error")
            }
            finish(heard, used = false)
            drop()
            // Last, or "not understood" would cover it.
            trouble?.let { complain(it) }
        }

        override fun onReadyForSpeech(params: Bundle?) {}

        override fun onBeginningOfSpeech() {}

        override fun onRmsChanged(rmsdB: Float) {}

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {}

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun understand(guesses: List<String>, best: String) {
        val used = when (val spoken = VoiceCommands.choose(guesses)) {
            is Spoken.Do -> {
                sink.act(spoken.act, spoken.argument)
                true
            }
            is Spoken.Click -> {
                player.click(spoken.button, spoken.times)
                true
            }
            is Spoken.Scroll -> {
                player.scroll(spoken.vertical)
                true
            }
            is Spoken.Type -> host.type(spoken.text)
            is Spoken.Open -> {
                open(spoken.app, best)
                return
            }
            null -> host.type(best)
        }
        finish(best, used)
    }

    private fun open(name: String, said: String) = AppRepository.load(app) { apps ->
        // The apps may take a while to be read, and the session may have ended meanwhile.
        if (!listening) return@load
        val found = apps.getOrNull(AppNames.find(name, apps.map { it.label }))
        // "Open the window, please" is no app but may well be something to type.
        val used = if (found != null) {
            host.launch(found)
            true
        } else {
            host.type(said)
        }
        finish(said, used)
    }

    private fun complain(text: String) {
        if (told.add(text)) host.showMessage(text)
    }

    private fun note(line: String) {
        if (told.add(line)) AccessLog.add("голос: $line")
    }

    private companion object {
        const val LANGUAGE = "ru-RU"
        const val LIMIT_MS = 20_000L
        const val NO_MICROPHONE = "Нет разрешения на микрофон. Выключите голос в настройках и включите снова: телефон его спросит."

        // SpeechRecognizer has names for these from Android 12 on.
        const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
        const val ERROR_LANGUAGE_UNAVAILABLE = 13
    }
}

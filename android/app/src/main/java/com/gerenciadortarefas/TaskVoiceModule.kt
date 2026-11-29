package com.gerenciadortarefas

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Debug
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.facebook.react.bridge.Callback
import com.facebook.react.bridge.LifecycleEventListener
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.gerenciadortarefas.reminders.NativeTaskVoiceSpec
import java.util.concurrent.Executors

class TaskVoiceModule(private val context: ReactApplicationContext) :
    NativeTaskVoiceSpec(context), LifecycleEventListener {
  companion object { const val NAME = "NativeTaskVoice" }

  private val main = Handler(Looper.getMainLooper())
  private var current: Session? = null
  private val vosk = VoskTaskRecognizer(context)
  private val recognitionWorker = Executors.newSingleThreadExecutor()
  private var offline: VoskTaskRecognizer.Session? = null
  private val offlineCancellation = mutableListOf<Promise>()
  private var invalidated = false

  init { context.addLifecycleEventListener(this) }

  override fun getName() = NAME

  private fun onDeviceAvailable() = Build.VERSION.SDK_INT >= 31 &&
      SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

  override fun isAvailable(result: Promise) {
    main.post {
      try {
        result.resolve(onDeviceAvailable())
      } catch (_: RuntimeException) {
        result.resolve(false)
      }
    }
  }

  override fun start(result: Promise) {
    main.post {
      try {
        when {
          invalidated || current != null || offline != null -> result.reject("BUSY", "Já existe uma sessão de voz.")
          !onDeviceAvailable() ->
            result.reject("UNAVAILABLE", "Reconhecimento on-device indisponível.")
          context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
            result.reject("PERMISSION", "Microfone não autorizado.")
          else -> startLocal(result)
        }
      } catch (_: RuntimeException) {
        result.reject("START_FAILED", "Não foi possível iniciar o reconhecimento local.")
      }
    }
  }

  private fun onlineServiceAvailable() = Build.VERSION.SDK_INT == Build.VERSION_CODES.R &&
      SpeechRecognizer.isRecognitionAvailable(context)

  private fun hasValidatedInternet(): Boolean {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
    val network = manager.activeNetwork ?: return false
    return manager.getNetworkCapabilities(network)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
  }

  override fun isOnlineAvailable(result: Promise) {
    main.post {
      try {
        result.resolve(onlineServiceAvailable() && hasValidatedInternet())
      } catch (_: RuntimeException) {
        result.resolve(false)
      }
    }
  }

  override fun startOnline(result: Promise) {
    main.post {
      try {
        when {
          invalidated || current != null || offline != null -> result.reject("BUSY", "Já existe uma sessão de voz.")
          !onlineServiceAvailable() ->
            result.reject("UNAVAILABLE", "Reconhecimento online indisponível. Você pode digitar a tarefa.")
          !hasValidatedInternet() ->
            result.reject("NETWORK", "Conecte-se à internet ou continue digitando.")
          context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
            result.reject("PERMISSION", "Microfone não autorizado.")
          else -> listen(SpeechRecognizer.createSpeechRecognizer(context), result, online = true)
        }
      } catch (_: RuntimeException) {
        result.reject("START_FAILED", "Não foi possível iniciar o reconhecimento online. Você pode digitar a tarefa.")
      }
    }
  }

  @android.annotation.TargetApi(31)
  private fun startLocal(result: Promise) {
    val recognizer = try {
      SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
    } catch (_: RuntimeException) {
      result.reject("START_FAILED", "Não foi possível criar o reconhecedor local.")
      return
    }
    listen(recognizer, result, online = false)
  }

  private fun listen(recognizer: SpeechRecognizer, result: Promise, online: Boolean) {
    val session = Session(recognizer, result, online)
    current = session
    val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    try {
      recognizer.setRecognitionListener(session)
      main.postDelayed(session.timeout, 18_000)
      recognizer.startListening(request)
    } catch (_: RuntimeException) {
      finish(session, code = "START_FAILED", message = "Não foi possível iniciar a captura.")
    }
  }

  private fun voskAvailable() = Build.VERSION.SDK_INT == Build.VERSION_CODES.R &&
      Build.SUPPORTED_ABIS.any { it == "armeabi-v7a" || it == "arm64-v8a" } && vosk.hasModel()

  override fun isVoskAvailable(result: Promise) {
    main.post { result.resolve(!invalidated && voskAvailable()) }
  }

  override fun startVosk(onReady: Callback, result: Promise) {
    main.post {
      when {
        invalidated || current != null || offline != null ->
          result.reject("BUSY", "Já existe uma sessão de voz.")
        !voskAvailable() ->
          result.reject("UNAVAILABLE", "O modelo de voz offline está indisponível.")
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
          result.reject("PERMISSION", "Microfone não autorizado.")
        else -> {
          val session = VoskTaskRecognizer.Session()
          offline = session
          recognitionWorker.execute {
            val outcome = try {
              Result.success(vosk.recognize(session) {
                main.post {
                  if (offline === session && session.listening && !invalidated) onReady.invoke()
                }
              })
            } catch (error: Exception) {
              Result.failure(error)
            } catch (error: LinkageError) {
              Result.failure(error)
            }
            Log.i("TaskVoiceVosk", "capture_released cancelled=${session.cancelled} pss_kib=${Debug.getPss()}")
            main.post {
              offline = null
              val text = outcome.getOrNull()
              when {
                invalidated || session.cancelled -> result.reject("CANCELLED", "Captura cancelada.")
                outcome.isFailure -> {
                  Log.w(NAME, "Falha no Vosk: ${outcome.exceptionOrNull()?.javaClass?.simpleName}")
                  result.reject("VOSK_FAILED", "Não foi possível reconhecer a fala offline. Você pode continuar digitando.")
                }
                text.isNullOrBlank() -> result.reject("EMPTY", "Nenhuma fala reconhecida.")
                else -> result.resolve(text)
              }
              offlineCancellation.forEach { it.resolve(null) }
              offlineCancellation.clear()
            }
          }
        }
      }
    }
  }

  override fun finishVosk(result: Promise) {
    main.post {
      offline?.finish()
      result.resolve(null)
    }
  }

  override fun cancel(result: Promise) {
    main.post {
      val session = offline
      cancelCurrent()
      if (session == null) result.resolve(null) else offlineCancellation.add(result)
    }
  }

  private fun cancelCurrent() {
    offline?.cancel()
    current?.let { finish(it, code = "CANCELLED", message = "Captura cancelada.") }
  }

  private fun finish(session: Session, text: String? = null, code: String = "", message: String = "") {
    if (current !== session) return
    current = null
    main.removeCallbacks(session.timeout)
    try {
      if (text == null) session.recognizer.cancel()
    } catch (_: RuntimeException) {
      Log.w(NAME, "Falha ao cancelar o reconhecedor.")
    } finally {
      try {
        session.recognizer.destroy()
      } catch (_: RuntimeException) {
        Log.w(NAME, "Falha ao liberar o reconhecedor.")
      } finally {
        if (text == null) session.result.reject(code, message) else session.result.resolve(text)
      }
    }
  }

  override fun onHostResume() = Unit
  override fun onHostPause() { main.post { cancelCurrent() } }
  override fun onHostDestroy() { main.post { cancelCurrent() } }

  override fun invalidate() {
    context.removeLifecycleEventListener(this)
    main.post {
      invalidated = true
      cancelCurrent()
      recognitionWorker.shutdown()
    }
    super.invalidate()
  }

  private inner class Session(val recognizer: SpeechRecognizer, val result: Promise, val online: Boolean) : RecognitionListener {
    val timeout = Runnable { finish(this, code = "TIMEOUT", message = "A captura terminou sem resultado.") }
    override fun onReadyForSpeech(params: Bundle?) = Unit
    override fun onBeginningOfSpeech() = Unit
    override fun onRmsChanged(rmsdB: Float) = Unit
    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEndOfSpeech() = Unit
    override fun onPartialResults(partialResults: Bundle?) = Unit
    override fun onEvent(eventType: Int, params: Bundle?) = Unit

    override fun onError(error: Int) {
      val explanation = when {
        online && (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) ->
          "O serviço de voz não conseguiu se conectar. Você pode continuar digitando."
        else -> recognitionError(error)
      }
      finish(this, code = "ANDROID_$error", message = explanation)
    }

    private fun recognitionError(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Nenhuma fala detectada."
        SpeechRecognizer.ERROR_NO_MATCH -> "Nenhuma transcrição reconhecida."
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
          "O modelo de português do Brasil está indisponível. Você pode continuar digitando."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microfone não autorizado."
        SpeechRecognizer.ERROR_AUDIO -> "Não foi possível usar o microfone."
        else -> "O reconhecedor encerrou a captura."
    }

    override fun onResults(results: Bundle?) {
      val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
      if (text.isNullOrBlank()) {
        finish(this, code = "EMPTY", message = "O serviço retornou uma transcrição vazia.")
      } else {
        finish(this, text = text)
      }
    }
  }
}

package com.gerenciadortarefas

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipInputStream
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

internal class VoskTaskRecognizer(private val context: Context) {
  private companion object {
    const val TAG = "TaskVoiceVosk"
    const val MODEL = "vosk-model-small-pt-0.3"
    const val SAMPLE_RATE = 16_000
    const val LIMIT_MS = 20_000L
  }

  enum class Command { LISTEN, FINISH, CANCEL }

  class Session {
    private val command = AtomicReference(Command.LISTEN)
    val cancelled: Boolean get() = command.get() == Command.CANCEL
    val listening: Boolean get() = command.get() == Command.LISTEN
    fun finish() { command.compareAndSet(Command.LISTEN, Command.FINISH) }
    fun cancel() { command.set(Command.CANCEL) }
  }

  fun hasModel(): Boolean = try {
    context.assets.open("model.zip").close()
    true
  } catch (_: IOException) {
    false
  }

  // The TurboModule checks RECORD_AUDIO before scheduling this worker.
  @SuppressLint("MissingPermission")
  fun recognize(session: Session, onReady: () -> Unit): String? {
    val started = SystemClock.elapsedRealtime()
    Log.i(TAG, "capture_baseline pss_kib=${Debug.getPss()}")
    val directory = prepareModel()
    if (!session.listening) return null
    val loading = SystemClock.elapsedRealtime()
    return Model(directory.absolutePath).use { model ->
      Log.i(TAG, "model_ready unpack_ms=${loading - started} load_ms=${SystemClock.elapsedRealtime() - loading}")
      if (!session.listening) return null
      Recognizer(model, SAMPLE_RATE.toFloat()).use { recognizer ->
        if (!session.listening) return null
        val bufferSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(bufferSize > 0)
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(bufferSize, 6400))
        val samples = ShortArray(1600)
        val segments = mutableListOf<String>()
        try {
          check(recorder.state == AudioRecord.STATE_INITIALIZED)
          if (!session.listening) return null
          recorder.startRecording()
          check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
          val listening = SystemClock.elapsedRealtime()
          Log.i(TAG, "capture_ready ms=${listening - started} pss_kib=${Debug.getPss()}")
          onReady()
          var sampled = false
          while (session.listening && SystemClock.elapsedRealtime() - listening < LIMIT_MS) {
            val count = recorder.read(samples, 0, samples.size)
            check(count >= 0)
            if (count > 0 && !session.cancelled && recognizer.acceptWaveForm(samples, count)) {
              addText(segments, recognizer.result)
            }
            if (!sampled && SystemClock.elapsedRealtime() - listening >= 1_000) {
              sampled = true
              Log.i(TAG, "capture_active pss_kib=${Debug.getPss()}")
            }
          }
        } finally {
          try {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
          } finally {
            samples.fill(0)
            recorder.release()
          }
        }
        if (session.cancelled) return null
        val finalizing = SystemClock.elapsedRealtime()
        addText(segments, recognizer.finalResult)
        Log.i(TAG, "capture_final final_ms=${SystemClock.elapsedRealtime() - finalizing}")
        segments.joinToString(" ")
      }
    }
  }

  private fun addText(segments: MutableList<String>, json: String) {
    val text = JSONObject(json).optString("text").trim()
    if (text.isNotEmpty()) segments.add(text)
  }

  private fun prepareModel(): File {
    val parent = context.noBackupFilesDir
    val model = File(parent, MODEL)
    if (model.isDirectory) return model
    val staging = Files.createTempDirectory(parent.toPath(), "vosk-stage-").toFile()
    try {
      ZipInputStream(context.assets.open("model.zip")).use { zip ->
        val prefix = staging.canonicalPath + File.separator
        generateSequence { zip.nextEntry }.forEach { entry ->
          val path = File(staging, entry.name)
          check(path.canonicalPath.startsWith(prefix))
          if (entry.isDirectory) {
            Files.createDirectories(path.toPath())
          } else {
            Files.createDirectories(path.toPath().parent)
            Files.copy(zip, path.toPath())
          }
          zip.closeEntry()
        }
      }
      Files.move(File(staging, MODEL).toPath(), model.toPath(), StandardCopyOption.ATOMIC_MOVE)
      return model
    } finally {
      staging.deleteRecursively()
    }
  }
}

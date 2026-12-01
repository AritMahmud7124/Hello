package com.example.calls

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.example.data.preferences.CallerVoiceMode
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

fun sanitizeCallerSpeechName(rawName: String): String {
  var working = rawName.trim()
  if (working.isBlank()) return "Someone"

  // Strip URLs
  working = working.replace(Regex("https?://\\S+", RegexOption.IGNORE_CASE), " ")

  // Convert emails to readable local name portion
  if (working.contains("@") && Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$").matches(working)) {
    working = working.substringBefore("@")
  }

  // Detect pure or mostly phone-number strings so TTS does not read huge digit counts awkwardly
  val letterCount = working.count { it.isLetter() }
  val digitCount = working.count { it.isDigit() }
  if (digitCount >= 5 && letterCount <= 1) {
    return "Unknown Caller"
  }

  // Strip inline phone numbers / long numeric IDs while preserving spoken names
  working = working.replace(Regex("(?:\\+?\\d[\\d\\s().-]{4,}\\d|\\b\\d{4,}\\b)"), " ")

  // Replace common handle separators and punctuation with spaces, strip emojis/symbols
  working = working
    .replace(Regex("[_.#@*+~|/\\\\\\[\\]{}()<>!?,;:=\"`]+"), " ")
    .replace(Regex("[^\\p{L}\\p{N}\\s'-]"), " ")
    .replace(Regex("\\s+"), " ")
    .trim()
    .take(60)

  val cleanedLetters = working.count { it.isLetter() }
  val cleanedDigits = working.count { it.isDigit() }
  if (working.isBlank() || (cleanedLetters == 0 && cleanedDigits > 0)) {
    return if (digitCount >= 4) "Unknown Caller" else "Someone"
  }
  return working
}

fun buildCallerAnnouncementScript(
  callerName: String,
  isVideoCall: Boolean,
  mode: CallerVoiceMode
): String {
  val name = sanitizeCallerSpeechName(callerName)
  return when (mode) {
    CallerVoiceMode.BOSS -> if (isVideoCall) {
      "Hello Boss, $name is calling on video. Please pick up or ignore this call."
    } else {
      "Hello Boss, $name is calling. Please pick up or ignore this call."
    }
    CallerVoiceMode.VIP -> if (isVideoCall) {
      "Priority VIP alert. $name is calling on video. Please pick up or ignore this call."
    } else {
      "Priority VIP alert. $name is calling. Please pick up or ignore this call."
    }
    CallerVoiceMode.STANDARD -> if (isVideoCall) {
      "Incoming video call from $name. Please pick up or ignore this call."
    } else {
      "Incoming call from $name. Please pick up or ignore this call."
    }
  }
}

/**
 * Prevents speaker audio bleed from the TTS announcement sentence
 * ("Please pick up or ignore this call.") from accidentally triggering IgnoreCall.
 */
fun isCallerAnnouncementEchoTranscript(transcript: String): Boolean {
  val clean = transcript.trim().lowercase(Locale.US)
  if (clean.isBlank()) return false
  return clean.contains("pick up") ||
    clean.contains("pickup") ||
    clean.contains("is calling") ||
    clean.contains("hello boss") ||
    clean.contains("vip alert") ||
    clean.contains("priority vip") ||
    clean.contains("incoming call") ||
    clean.contains("incoming video")
}

fun voiceScoreForMode(
  voiceName: String,
  language: String,
  country: String,
  isNetworkRequired: Boolean,
  quality: Int,
  mode: CallerVoiceMode
): Int {
  if (!language.equals("en", ignoreCase = true)) return -1
  val lower = voiceName.lowercase(Locale.US)
  var score = 0
  if (!isNetworkRequired) score += 50
  if (quality >= Voice.QUALITY_HIGH) score += 35 else if (quality >= Voice.QUALITY_NORMAL) score += 15
  if (lower.contains("neural") || lower.contains("wavenet") || lower.contains("natural") || lower.contains("studio")) {
    score += 30
  }
  if (country.equals("US", ignoreCase = true) || country.equals("GB", ignoreCase = true)) {
    score += 15
  }
  if (mode == CallerVoiceMode.VIP && (lower.contains("gb") || lower.contains("en-gb"))) {
    score += 8
  }
  if (mode == CallerVoiceMode.BOSS && (lower.contains("us") || lower.contains("en-us"))) {
    score += 6
  }
  if (lower.contains("compact") || lower.contains("legacy")) {
    score -= 25
  }
  return score
}

private data class VoiceTuning(
  val speechRate: Float,
  val pitch: Float,
  val initialDelayMs: Long,
  val repeatDelayMs: Long
)

private fun tuningForMode(mode: CallerVoiceMode): VoiceTuning = when (mode) {
  CallerVoiceMode.BOSS -> VoiceTuning(
    speechRate = 0.92f,
    pitch = 0.94f,
    initialDelayMs = 450L,
    repeatDelayMs = 3600L
  )
  CallerVoiceMode.VIP -> VoiceTuning(
    speechRate = 0.97f,
    pitch = 1.04f,
    initialDelayMs = 350L,
    repeatDelayMs = 3100L
  )
  CallerVoiceMode.STANDARD -> VoiceTuning(
    speechRate = 1.00f,
    pitch = 1.00f,
    initialDelayMs = 500L,
    repeatDelayMs = 4000L
  )
}

/**
 * Natural on-device TextToSpeech caller announcement controller.
 * Only instantiated/started when Caller Voice Announcement is explicitly enabled in Settings.
 */
class CallerVoiceAnnouncer(private val context: Context) {
  private val lock = Any()
  private val handler = Handler(Looper.getMainLooper())
  private val stopped = AtomicBoolean(true)
  private val speakCount = AtomicInteger(0)
  private val sessionGen = AtomicInteger(0)

  private var tts: TextToSpeech? = null
  private var activeSpeakingCallback: ((Boolean) -> Unit)? = null
  private var activeScript: String = ""
  private var activeMode: CallerVoiceMode = CallerVoiceMode.BOSS

  fun start(
    callerName: String,
    isVideoCall: Boolean,
    mode: CallerVoiceMode,
    onSpeakingChanged: (Boolean) -> Unit = {}
  ) {
    stop()
    val currentGen = sessionGen.incrementAndGet()
    synchronized(lock) {
      stopped.set(false)
      speakCount.set(0)
      activeMode = mode
      activeSpeakingCallback = onSpeakingChanged
      activeScript = buildCallerAnnouncementScript(callerName, isVideoCall, mode)

      var createdEngine: TextToSpeech? = null
      val engine = runCatching {
        TextToSpeech(context.applicationContext) { status ->
          val alive = status == TextToSpeech.SUCCESS && !stopped.get() && sessionGen.get() == currentGen
          if (!alive) {
            runCatching { createdEngine?.setOnUtteranceProgressListener(null) }
            runCatching { createdEngine?.stop() }
            runCatching { createdEngine?.shutdown() }
            if (sessionGen.get() == currentGen) {
              stop()
            }
            return@TextToSpeech
          }
          configureAndScheduleLocked(currentGen)
        }.also { createdEngine = it }
      }.getOrNull()

      if (engine == null) {
        stopped.set(true)
        activeSpeakingCallback = null
        return
      }
      tts = engine
    }
  }

  private fun configureAndScheduleLocked(expectedGen: Int) {
    val tuning = tuningForMode(activeMode)
    val engine = synchronized(lock) {
      if (stopped.get() || sessionGen.get() != expectedGen) null else tts
    } ?: return

    runCatching {
      engine.setAudioAttributes(
        AudioAttributes.Builder()
          .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
          .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
          .build()
      )

      val bestVoice = runCatching {
        engine.voices
          ?.mapNotNull { voice ->
            val score = voiceScoreForMode(
              voiceName = voice.name.orEmpty(),
              language = voice.locale?.language.orEmpty(),
              country = voice.locale?.country.orEmpty(),
              isNetworkRequired = voice.isNetworkConnectionRequired,
              quality = voice.quality,
              mode = activeMode
            )
            if (score >= 0) voice to score else null
          }
          ?.maxByOrNull { it.second }
          ?.first
      }.getOrNull()

      if (bestVoice != null) {
        engine.voice = bestVoice
      } else {
        engine.language = Locale.US
      }

      engine.setSpeechRate(tuning.speechRate)
      engine.setPitch(tuning.pitch)

      engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
          if (!stopped.get() && sessionGen.get() == expectedGen) {
            HelloCallRuntimeState.setCallerVoiceSpeaking(true)
            handler.post {
              if (!stopped.get() && sessionGen.get() == expectedGen) {
                runCatching { activeSpeakingCallback?.invoke(true) }
              }
            }
          }
        }

        override fun onDone(utteranceId: String?) {
          HelloCallRuntimeState.setCallerVoiceSpeaking(false)
          handler.post {
            runCatching { activeSpeakingCallback?.invoke(false) }
            if (!stopped.get() && sessionGen.get() == expectedGen && speakCount.get() < MAX_REPEAT_ANNOUNCEMENTS) {
              handler.postDelayed({ speakOnce(expectedGen) }, tuning.repeatDelayMs)
            }
          }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
          HelloCallRuntimeState.setCallerVoiceSpeaking(false)
          handler.post { runCatching { activeSpeakingCallback?.invoke(false) } }
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
          HelloCallRuntimeState.setCallerVoiceSpeaking(false)
          handler.post { runCatching { activeSpeakingCallback?.invoke(false) } }
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
          HelloCallRuntimeState.setCallerVoiceSpeaking(false)
          handler.post { runCatching { activeSpeakingCallback?.invoke(false) } }
        }
      })
    }

    handler.postDelayed({ speakOnce(expectedGen) }, tuning.initialDelayMs)
  }

  private fun speakOnce(expectedGen: Int) {
    val engine = synchronized(lock) {
      if (stopped.get() || sessionGen.get() != expectedGen) null else tts
    } ?: return

    val index = speakCount.incrementAndGet()
    if (index > MAX_REPEAT_ANNOUNCEMENTS) return

    val utteranceId = "hello_caller_voice_${expectedGen}_$index"
    val params = Bundle().apply {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
        putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
      }
    }
    runCatching {
      engine.speak(activeScript, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
    }.onFailure {
      HelloCallRuntimeState.setCallerVoiceSpeaking(false)
      handler.post { runCatching { activeSpeakingCallback?.invoke(false) } }
    }
  }

  fun stop() {
    sessionGen.incrementAndGet()
    stopped.set(true)
    HelloCallRuntimeState.setCallerVoiceSpeaking(false)
    handler.removeCallbacksAndMessages(null)
    val callback = synchronized(lock) {
      val cb = activeSpeakingCallback
      activeSpeakingCallback = null
      val engine = tts
      tts = null
      if (engine != null) {
        runCatching { engine.setOnUtteranceProgressListener(null) }
        runCatching { engine.stop() }
        runCatching { engine.shutdown() }
      }
      cb
    }
    if (callback != null) {
      if (Looper.myLooper() == Looper.getMainLooper()) {
        runCatching { callback.invoke(false) }
      } else {
        handler.post { runCatching { callback.invoke(false) } }
      }
    }
  }

  companion object {
    private const val MAX_REPEAT_ANNOUNCEMENTS = 6
  }
}

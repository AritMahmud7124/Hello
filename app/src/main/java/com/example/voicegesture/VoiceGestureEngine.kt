package com.example.voicegesture

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.example.calls.isCallerAnnouncementEchoTranscript
import com.example.ui.navigation.HelloRoutes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.hypot

data class MotionSample(
  val x: Float,
  val y: Float,
  val timeMs: Long
)

class VoiceGestureEngine(
  context: Context,
  private val onAction: (VoiceGestureAction) -> Unit
) {
  private val appContext = context.applicationContext
  private val mainHandler = Handler(Looper.getMainLooper())
  private var analysisExecutor: ExecutorService? = null

  private val _status = MutableStateFlow(VoiceGestureStatus())
  val status: StateFlow<VoiceGestureStatus> = _status.asStateFlow()

  private var speechRecognizer: SpeechRecognizer? = null
  private var pendingSpeechRestart: Runnable? = null
  private var preferOfflineFallback = false
  private var networkFailures = 0

  private var cameraProvider: ProcessCameraProvider? = null
  private var boundLifecycleOwner: LifecycleOwner? = null
  private var boundPreviewView: PreviewView? = null

  private var isStarted = false
  private var isPaused = false
  private var cameraScanEnabled = true
  @Volatile private var incomingCallRinging = false
  @Volatile private var callListeningOnly = false
  private val speechSessionGen = AtomicInteger(0)
  private val cameraSessionGen = AtomicInteger(0)
  private var lastSpeechActionMs = 0L
  private var lastSpeechActionKey = ""
  private var lastMatchedWasPartial = false
  private var actedActionKeyInSession: String? = null
  private var lastGestureMs = 0L
  private var nextCooldownMs = 800L
  private var lastRmsUpdateMs = 0L
  private var actionSeq = 0L

  // Rotation-aware, illumination-normalized, EMA-smoothed hand tracker
  private var lastFrameSampleMs = 0L
  private var prevGrid: IntArray? = null
  private var prevMeanLuma = 128f
  private var bgGrid: FloatArray? = null
  private var smoothX = 0.5f
  private var smoothY = 0.5f
  private var hasSmoothCentroid = false
  private val motionTrail = ArrayDeque<MotionSample>(14)
  private var fgHoldOriginX = 0f
  private var fgHoldOriginY = 0f
  private var largeSpreadHoldStartMs = 0L
  private var compactHoldFrames = 0
  private var lastHoldCue = ""
  private var lastHoldProgress = 0f

  fun start(
    lifecycleOwner: LifecycleOwner,
    previewView: PreviewView? = null,
    enableCameraScan: Boolean = cameraScanEnabled
  ) {
    val ownerChanged = boundLifecycleOwner !== lifecycleOwner
    val previewChanged = previewView != null && boundPreviewView !== previewView
    boundLifecycleOwner = lifecycleOwner
    if (previewView != null) {
      boundPreviewView = previewView
    }
    cameraScanEnabled = enableCameraScan
    val micOk = hasPermission(Manifest.permission.RECORD_AUDIO)
    val camOk = hasPermission(Manifest.permission.CAMERA)

    val wasStarted = isStarted
    isStarted = true
    _status.update {
      it.copy(
        isEnabled = true,
        isPaused = isPaused,
        isCameraScanEnabled = cameraScanEnabled,
        hasMicPermission = micOk,
        hasCameraPermission = camOk
      )
    }

    if (isPaused) {
      _status.update { it.copy(voiceState = "Paused", gestureState = "Paused", holdProgress = 0f, gestureCue = "") }
      return
    }

    if (micOk) {
      if (!wasStarted || speechRecognizer == null) {
        startSpeechLoop()
      }
    } else {
      stopSpeechOnly()
      _status.update { it.copy(voiceState = "Mic permission needed") }
    }

    val effectiveCamera = cameraScanEnabled && !callListeningOnly
    if (!effectiveCamera) {
      stopCameraOnly()
    } else if (camOk) {
      if (!wasStarted || cameraProvider == null || ownerChanged || previewChanged) {
        startCameraAnalysis(lifecycleOwner, boundPreviewView)
      }
    } else {
      stopCameraOnly()
      _status.update { it.copy(gestureState = "Camera permission needed") }
    }
  }

  fun attachPreview(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
    val changed = boundPreviewView !== previewView || boundLifecycleOwner !== lifecycleOwner
    boundLifecycleOwner = lifecycleOwner
    boundPreviewView = previewView
    if (isStarted && !isPaused && cameraScanEnabled && !callListeningOnly && hasPermission(Manifest.permission.CAMERA) && changed) {
      startCameraAnalysis(lifecycleOwner, previewView)
    }
  }

  fun setIncomingCallRinging(ringing: Boolean) {
    incomingCallRinging = ringing
  }

  fun setCallListeningOnly(speechOnly: Boolean) {
    if (callListeningOnly == speechOnly) return
    callListeningOnly = speechOnly
    if (speechOnly) {
      stopCameraOnly()
      if (isPaused) {
        setPaused(false)
      } else {
        val owner = boundLifecycleOwner
        if (isStarted && owner != null && hasPermission(Manifest.permission.RECORD_AUDIO) && speechRecognizer == null) {
          startSpeechLoop()
        }
      }
    } else {
      val owner = boundLifecycleOwner
      if (isStarted && !isPaused && owner != null && cameraScanEnabled && hasPermission(Manifest.permission.CAMERA)) {
        startCameraAnalysis(owner, boundPreviewView)
      }
    }
  }

  fun setCameraScanEnabled(enabled: Boolean) {
    if (cameraScanEnabled == enabled && (!enabled || cameraProvider != null)) {
      _status.update { it.copy(isCameraScanEnabled = enabled) }
      return
    }
    cameraScanEnabled = enabled
    _status.update { it.copy(isCameraScanEnabled = enabled) }
    if (!enabled) {
      stopCameraOnly()
      return
    }
    val owner = boundLifecycleOwner
    if (isStarted && !isPaused && !callListeningOnly && owner != null) {
      if (hasPermission(Manifest.permission.CAMERA)) {
        _status.update { it.copy(hasCameraPermission = true) }
        startCameraAnalysis(owner, boundPreviewView)
      } else {
        _status.update { it.copy(hasCameraPermission = false, gestureState = "Camera permission needed") }
      }
    }
  }

  fun setPaused(paused: Boolean) {
    if (isPaused == paused) return
    isPaused = paused
    if (paused) {
      stopHardwareOnly()
      _status.update {
        it.copy(
          isPaused = true,
          isListening = false,
          isGestureDetected = false,
          voiceRms = 0f,
          holdProgress = 0f,
          gestureCue = "",
          voiceState = "Paused",
          gestureState = if (cameraScanEnabled) "Paused" else "Off"
        )
      }
    } else {
      _status.update { it.copy(isPaused = false) }
      val owner = boundLifecycleOwner
      if (isStarted && owner != null) {
        start(owner, boundPreviewView, cameraScanEnabled)
      }
    }
  }

  fun togglePaused() {
    if (!isStarted) return
    setPaused(!isPaused)
  }

  fun stop() {
    isStarted = false
    isPaused = false
    incomingCallRinging = false
    callListeningOnly = false
    boundLifecycleOwner = null
    boundPreviewView = null
    preferOfflineFallback = false
    networkFailures = 0
    stopHardwareOnly()
    _status.value = VoiceGestureStatus(isCameraScanEnabled = cameraScanEnabled)
  }

  private fun stopHardwareOnly() {
    stopSpeechOnly()
    stopCameraOnly()
  }

  private fun cancelPendingSpeechRestart() {
    pendingSpeechRestart?.let { mainHandler.removeCallbacks(it) }
    pendingSpeechRestart = null
  }

  private fun destroySpeechRecognizerNow() {
    runCatching { speechRecognizer?.setRecognitionListener(null) }
    runCatching { speechRecognizer?.stopListening() }
    runCatching { speechRecognizer?.cancel() }
    runCatching { speechRecognizer?.destroy() }
    speechRecognizer = null
  }

  private fun stopSpeechOnly() {
    val gen = speechSessionGen.incrementAndGet()
    cancelPendingSpeechRestart()
    if (Looper.myLooper() == Looper.getMainLooper()) {
      destroySpeechRecognizerNow()
    } else {
      mainHandler.post {
        if (speechSessionGen.get() == gen) {
          destroySpeechRecognizerNow()
        }
      }
    }
  }

  private fun stopCameraOnly() {
    val gen = cameraSessionGen.incrementAndGet()
    val unbindAction = Runnable {
      if (cameraSessionGen.get() == gen) {
        runCatching { cameraProvider?.unbindAll() }
      }
    }
    if (Looper.myLooper() == Looper.getMainLooper()) {
      unbindAction.run()
    } else {
      mainHandler.post(unbindAction)
    }
    runCatching { analysisExecutor?.shutdownNow() }
    analysisExecutor = null
    resetMotionTracker(keepBackground = false)
    _status.update {
      it.copy(
        isGestureDetected = false,
        holdProgress = 0f,
        gestureCue = "",
        gestureState = "Off"
      )
    }
  }

  private fun hasPermission(permission: String): Boolean {
    return ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED
  }

  private fun createSpeechIntent(): Intent =
    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
      putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
      putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
      putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
      putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
      putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
      putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 950L)
      putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 650L)
      putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 300L)
      if (preferOfflineFallback) {
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
      }
    }

  private fun createBestSpeechRecognizer(): SpeechRecognizer? {
    return when {
      SpeechRecognizer.isRecognitionAvailable(appContext) -> {
        SpeechRecognizer.createSpeechRecognizer(appContext)
      }
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext) -> {
        preferOfflineFallback = true
        SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
      }
      else -> null
    }
  }

  private fun startSpeechLoop() {
    cancelPendingSpeechRestart()
    val gen = speechSessionGen.incrementAndGet()
    mainHandler.post {
      if (speechSessionGen.get() != gen || !isStarted || isPaused || !hasPermission(Manifest.permission.RECORD_AUDIO)) return@post
      val recognizer = runCatching { createBestSpeechRecognizer() }.getOrNull()
      if (recognizer == null) {
        _status.update { it.copy(voiceState = "Speech unavailable on device") }
        return@post
      }
      runCatching {
        destroySpeechRecognizerNow()
        recognizer.setRecognitionListener(object : RecognitionListener {
          override fun onReadyForSpeech(params: Bundle?) {
            actedActionKeyInSession = null
            if (speechSessionGen.get() == gen && isStarted && !isPaused) {
              _status.update { it.copy(voiceState = "Listening", isListening = false, voiceRms = 0f) }
            }
          }

          override fun onBeginningOfSpeech() {
            if (speechSessionGen.get() == gen && isStarted && !isPaused) {
              _status.update { it.copy(isListening = true) }
            }
          }

          override fun onRmsChanged(rmsdB: Float) {
            if (speechSessionGen.get() != gen || !isStarted || isPaused) return
            val now = System.currentTimeMillis()
            if (now - lastRmsUpdateMs < 90L) return
            lastRmsUpdateMs = now
            val normalized = ((rmsdB + 2f) / 11f).coerceIn(0f, 1f)
            if (abs(normalized - _status.value.voiceRms) >= 0.08f) {
              _status.update { it.copy(voiceRms = normalized) }
            }
          }

          override fun onBufferReceived(buffer: ByteArray?) {}

          override fun onEndOfSpeech() {
            if (speechSessionGen.get() == gen && isStarted && !isPaused) {
              _status.update { it.copy(isListening = false, voiceRms = 0f) }
            }
          }

          override fun onError(error: Int) {
            if (speechSessionGen.get() != gen || !isStarted || isPaused) return
            when (error) {
              SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                _status.update {
                  it.copy(
                    hasMicPermission = false,
                    isListening = false,
                    voiceRms = 0f,
                    voiceState = "Mic permission denied"
                  )
                }
              }
              SpeechRecognizer.ERROR_NETWORK,
              SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> {
                networkFailures++
                if (networkFailures >= 2) {
                  preferOfflineFallback = true
                }
                _status.update { it.copy(isListening = false, voiceRms = 0f, voiceState = "Reconnecting mic...") }
                scheduleSpeechRestart(650L, recreate = true)
              }
              SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
              SpeechRecognizer.ERROR_CLIENT,
              SpeechRecognizer.ERROR_AUDIO,
              SpeechRecognizer.ERROR_SERVER -> {
                _status.update { it.copy(isListening = false, voiceRms = 0f, voiceState = "Reconnecting mic...") }
                scheduleSpeechRestart(550L, recreate = true)
              }
              SpeechRecognizer.ERROR_NO_MATCH,
              SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                _status.update { it.copy(isListening = false, voiceRms = 0f, voiceState = "Listening...") }
                scheduleSpeechRestart(180L, recreate = false)
              }
              else -> {
                _status.update { it.copy(isListening = false, voiceRms = 0f, voiceState = "Listening...") }
                scheduleSpeechRestart(500L, recreate = true)
              }
            }
          }

          override fun onResults(results: Bundle?) {
            if (speechSessionGen.get() != gen) return
            networkFailures = 0
            val matches = runCatching {
              results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            }.getOrDefault(emptyList())
            handleSpokenMatches(matches, isPartial = false)
            actedActionKeyInSession = null
            if (speechSessionGen.get() == gen && isStarted && !isPaused) {
              scheduleSpeechRestart(160L, recreate = false)
            }
          }

          override fun onPartialResults(partialResults: Bundle?) {
            if (speechSessionGen.get() != gen) return
            val matches = runCatching {
              partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            }.getOrDefault(emptyList())
            handleSpokenMatches(matches, isPartial = true)
          }

          override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        speechRecognizer = recognizer
        recognizer.startListening(createSpeechIntent())
        _status.update { it.copy(voiceState = "Listening...") }
      }.onFailure {
        runCatching { recognizer.destroy() }
        speechRecognizer = null
        _status.update { it.copy(voiceState = "Speech unavailable") }
      }
    }
  }

  private fun scheduleSpeechRestart(delayMs: Long, recreate: Boolean = false) {
    cancelPendingSpeechRestart()
    val expectedGen = speechSessionGen.get()
    val runnable = Runnable {
      pendingSpeechRestart = null
      if (speechSessionGen.get() != expectedGen || !isStarted || isPaused || !hasPermission(Manifest.permission.RECORD_AUDIO)) return@Runnable
      if (recreate || speechRecognizer == null) {
        startSpeechLoop()
        return@Runnable
      }
      runCatching {
        speechRecognizer?.startListening(createSpeechIntent())
      }.onFailure {
        startSpeechLoop()
      }
    }
    pendingSpeechRestart = runnable
    mainHandler.postDelayed(runnable, delayMs)
  }

  private fun handleSpokenMatches(matches: List<String>, isPartial: Boolean) {
    val matchedPair = matches.firstNotNullOfOrNull { phrase ->
      val clean = phrase.trim().lowercase(Locale.US)
      if (clean.isBlank()) {
        null
      } else {
        val cmd = parseVoiceCommand(clean) ?: return@firstNotNullOfOrNull null
        if (cmd is VoiceGestureAction.IgnoreCall) {
          // Guard against TTS self-trigger bleed and accidental non-ringing background words
          if (!incomingCallRinging || isCallerAnnouncementEchoTranscript(clean)) {
            return@firstNotNullOfOrNull null
          }
        }
        clean to cmd
      }
    } ?: return

    val (_, parsed) = matchedPair
    val now = System.currentTimeMillis()
    val actionKey = parsed.toString()
    if (actionKey == actedActionKeyInSession) {
      return
    }
    val cooldownMs = if (parsed is VoiceGestureAction.IgnoreCall) 1800L else 800L
    if (actionKey == lastSpeechActionKey && now - lastSpeechActionMs < cooldownMs && (parsed is VoiceGestureAction.IgnoreCall || isPartial || lastMatchedWasPartial)) {
      return
    }
    actedActionKeyInSession = actionKey
    lastSpeechActionMs = now
    lastSpeechActionKey = actionKey
    lastMatchedWasPartial = isPartial

    if (parsed is VoiceGestureAction.IgnoreCall) {
      // Quietly dismiss incoming call with zero extra HUD pill/text overlays
      incomingCallRinging = false
      _status.update { it.copy(isListening = false, voiceRms = 0f) }
      runCatching { onAction(parsed) }
      return
    }

    val label = labelForAction(parsed)
    val seq = ++actionSeq
    _status.update {
      it.copy(
        isListening = false,
        voiceRms = 0f,
        lastCommand = label,
        statusToast = label,
        statusToastKind = "voice",
        statusToastSeq = seq,
        lastActionSeq = seq
      )
    }
    runCatching { onAction(parsed) }
  }

  private fun startCameraAnalysis(lifecycleOwner: LifecycleOwner, previewView: PreviewView?) {
    if (!cameraScanEnabled || callListeningOnly) return
    val gen = cameraSessionGen.incrementAndGet()
    val providerFuture = ProcessCameraProvider.getInstance(appContext)
    providerFuture.addListener({
      if (cameraSessionGen.get() != gen || !isStarted || isPaused || callListeningOnly || !cameraScanEnabled || !hasPermission(Manifest.permission.CAMERA)) {
        return@addListener
      }
      if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) {
        return@addListener
      }
      runCatching {
        val provider = providerFuture.get()
        cameraProvider = provider
        provider.unbindAll()

        val executor = analysisExecutor?.takeIf { !it.isShutdown }
          ?: Executors.newSingleThreadExecutor().also { analysisExecutor = it }

        val analysis = ImageAnalysis.Builder()
          .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
          .build()
        analysis.setAnalyzer(executor) { imageProxy ->
          analyzeCameraFrame(imageProxy)
        }

        val selector = CameraSelector.DEFAULT_FRONT_CAMERA
        if (previewView != null) {
          val preview = Preview.Builder().build().also {
            it.surfaceProvider = previewView.surfaceProvider
          }
          provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
        } else {
          provider.bindToLifecycle(lifecycleOwner, selector, analysis)
        }
        _status.update { it.copy(gestureState = "Hand Camera Active") }
      }.onFailure {
        _status.update { it.copy(gestureState = "Camera unavailable") }
      }
    }, ContextCompat.getMainExecutor(appContext))
  }

  private fun analyzeCameraFrame(imageProxy: ImageProxy) {
    try {
      if (!isStarted || isPaused || !cameraScanEnabled) return
      val now = System.currentTimeMillis()
      if (now - lastFrameSampleMs < 52L) return
      lastFrameSampleMs = now

      val plane = imageProxy.planes.firstOrNull() ?: return
      val width = imageProxy.width
      val height = imageProxy.height
      if (width <= 0 || height <= 0) return

      val buffer = plane.buffer
      val rowStride = plane.rowStride
      val pixelStride = plane.pixelStride
      val rotation = ((imageProxy.imageInfo.rotationDegrees % 360) + 360) % 360

      // Sample into a rotation-corrected, front-camera mirrored 24x18 display-space grid
      val cols = 24
      val rows = 18
      val totalCells = cols * rows
      val currentGrid = IntArray(totalCells)
      var lumaSum = 0L

      for (r in 0 until rows) {
        val sy = (r + 0.5f) / rows.toFloat()
        for (c in 0 until cols) {
          val sx = 1f - (c + 0.5f) / cols.toFloat()
          val (u, v) = when (rotation) {
            90 -> sy to (1f - sx)
            180 -> (1f - sx) to (1f - sy)
            270 -> (1f - sy) to sx
            else -> sx to sy
          }
          val px = (u * width).toInt().coerceIn(0, width - 1)
          val py = (v * height).toInt().coerceIn(0, height - 1)
          val idx = py * rowStride + px * pixelStride
          val luma = if (idx in 0 until buffer.limit()) {
            buffer.get(idx).toInt() and 0xFF
          } else 0
          currentGrid[r * cols + c] = luma
          lumaSum += luma
        }
      }

      val currMeanLuma = lumaSum.toFloat() / totalCells.toFloat()
      val previous = prevGrid
      val background = bgGrid
      prevGrid = currentGrid
      if (previous == null || background == null) {
        prevMeanLuma = currMeanLuma
        bgGrid = FloatArray(totalCells) { i -> currentGrid[i].toFloat() }
        return
      }

      // Normalize sudden exposure / room-lighting shifts before motion thresholding
      val exposureShift = (currMeanLuma - prevMeanLuma).coerceIn(-35f, 35f)
      prevMeanLuma = currMeanLuma

      var motionCount = 0
      var motionSumX = 0f
      var motionSumY = 0f
      var fgCount = 0
      var fgSumX = 0f
      var fgSumY = 0f
      var fgMinX = cols
      var fgMaxX = 0
      var fgMinY = rows
      var fgMaxY = 0

      for (r in 0 until rows) {
        for (c in 0 until cols) {
          val i = r * cols + c
          val curr = currentGrid[i]
          val motionDiff = abs((curr - exposureShift) - previous[i])
          val fgDiff = abs(curr - background[i])
          val normX = (c + 0.5f) / cols.toFloat()
          val normY = (r + 0.5f) / rows.toFloat()
          if (motionDiff > 15f) {
            motionCount++
            motionSumX += normX
            motionSumY += normY
          }
          if (fgDiff > 19f || motionDiff > 15f) {
            fgCount++
            fgSumX += normX
            fgSumY += normY
            if (c < fgMinX) fgMinX = c
            if (c > fgMaxX) fgMaxX = c
            if (r < fgMinY) fgMinY = r
            if (r > fgMaxY) fgMaxY = r
          }
        }
      }

      val motionFraction = motionCount.toFloat() / totalCells.toFloat()
      val fgFraction = fgCount.toFloat() / totalCells.toFloat()
      val bgAlpha = when {
        abs(exposureShift) > 6f -> 0.14f
        fgFraction < 0.08f -> 0.055f
        else -> 0.015f
      }
      for (i in 0 until totalCells) {
        background[i] = background[i] * (1f - bgAlpha) + currentGrid[i] * bgAlpha
      }

      if (now - lastGestureMs < nextCooldownMs) {
        motionTrail.clear()
        hasSmoothCentroid = false
        largeSpreadHoldStartMs = 0L
        compactHoldFrames = 0
        publishHoldProgress(0f, "")
        return
      }

      val activeFraction = maxOf(motionFraction, fgFraction)
      if (activeFraction < 0.032f) {
        val lastT = motionTrail.lastOrNull()?.timeMs ?: 0L
        if (now - lastT > 320L) {
          motionTrail.clear()
          hasSmoothCentroid = false
          largeSpreadHoldStartMs = 0L
          compactHoldFrames = 0
          publishHoldProgress(0f, "")
          if (_status.value.isGestureDetected) {
            _status.update { it.copy(isGestureDetected = false) }
          }
        }
        return
      }

      if (!_status.value.isGestureDetected) {
        _status.update { it.copy(isGestureDetected = true) }
      }

      val rawCx = if (motionCount >= 10) motionSumX / motionCount.toFloat() else fgSumX / fgCount.toFloat()
      val rawCy = if (motionCount >= 10) motionSumY / motionCount.toFloat() else fgSumY / fgCount.toFloat()
      val fgCx = if (fgCount > 0) fgSumX / fgCount.toFloat() else rawCx
      val fgCy = if (fgCount > 0) fgSumY / fgCount.toFloat() else rawCy
      val spreadX = (fgMaxX - fgMinX + 1).toFloat() / cols.toFloat()
      val spreadY = (fgMaxY - fgMinY + 1).toFloat() / rows.toFloat()
      val fgArea = spreadX * spreadY

      // Smooth centroid with EMA (alpha = 0.52) to eliminate hand jitter
      if (!hasSmoothCentroid) {
        smoothX = rawCx
        smoothY = rawCy
        hasSmoothCentroid = true
      } else {
        smoothX += (rawCx - smoothX) * 0.52f
        smoothY += (rawCy - smoothY) * 0.52f
      }

      if (motionCount >= 9) {
        motionTrail.addLast(MotionSample(smoothX, smoothY, now))
        while (motionTrail.isNotEmpty() && now - motionTrail.first().timeMs > 440L) {
          motionTrail.removeFirst()
        }
        val swipe = evaluateSwipeTrajectory(motionTrail.toList(), now)
        if (swipe != null) {
          emitGesture(swipe, now, cooldownMs = 750L)
          return
        }
      } else {
        while (motionTrail.isNotEmpty() && now - motionTrail.first().timeMs > 440L) {
          motionTrail.removeFirst()
        }
      }

      // Open Palm steady hold (~0.55s) with live progress arc
      if (fgArea > 0.21f && fgFraction in 0.13f..0.78f) {
        if (largeSpreadHoldStartMs == 0L) {
          largeSpreadHoldStartMs = now
          fgHoldOriginX = fgCx
          fgHoldOriginY = fgCy
        }
        if (abs(fgCx - fgHoldOriginX) < 0.14f && abs(fgCy - fgHoldOriginY) < 0.14f) {
          val elapsed = now - largeSpreadHoldStartMs
          val progress = (elapsed.toFloat() / 540f).coerceIn(0f, 1f)
          publishHoldProgress(progress, "Palm")
          if (elapsed >= 540L) {
            emitGesture(VoiceGestureAction.GesturePalm, now, cooldownMs = 1050L)
            return
          }
        } else {
          largeSpreadHoldStartMs = 0L
          publishHoldProgress(0f, "")
        }
      } else {
        largeSpreadHoldStartMs = 0L
        if (compactHoldFrames == 0) publishHoldProgress(0f, "")
      }

      // Compact Pinch / Thumbs-Up held steadily near center (3 consecutive frames)
      if (fgFraction in 0.032f..0.17f && fgArea in 0.012f..0.17f && fgCx in 0.18f..0.82f && fgCy in 0.18f..0.88f) {
        compactHoldFrames++
        publishHoldProgress((compactHoldFrames / 3f).coerceIn(0f, 1f), "Pinch")
        if (compactHoldFrames >= 3) {
          emitGesture(VoiceGestureAction.Like, now, cooldownMs = 1050L)
        }
      } else {
        compactHoldFrames = 0
        if (largeSpreadHoldStartMs == 0L) publishHoldProgress(0f, "")
      }
    } finally {
      imageProxy.close()
    }
  }

  private fun publishHoldProgress(progress: Float, cue: String) {
    val cleanProgress = progress.coerceIn(0f, 1f)
    if (abs(cleanProgress - lastHoldProgress) >= 0.12f || cue != lastHoldCue || (cleanProgress == 0f && lastHoldProgress > 0f)) {
      lastHoldProgress = cleanProgress
      lastHoldCue = cue
      _status.update { it.copy(holdProgress = cleanProgress, gestureCue = cue) }
    }
  }

  private fun emitGesture(action: VoiceGestureAction, nowMs: Long, cooldownMs: Long) {
    lastGestureMs = nowMs
    nextCooldownMs = cooldownMs
    resetMotionTracker(keepBackground = true)
    val label = labelForAction(action)
    val seq = ++actionSeq
    mainHandler.post {
      if (!isStarted || isPaused) return@post
      _status.update {
        it.copy(
          isGestureDetected = true,
          holdProgress = 0f,
          gestureCue = "",
          lastCommand = label,
          statusToast = label,
          statusToastKind = "gesture",
          statusToastSeq = seq,
          lastActionSeq = seq
        )
      }
      onAction(action)
    }
  }

  private fun resetMotionTracker(keepBackground: Boolean) {
    motionTrail.clear()
    hasSmoothCentroid = false
    largeSpreadHoldStartMs = 0L
    compactHoldFrames = 0
    lastHoldProgress = 0f
    lastHoldCue = ""
    if (!keepBackground) {
      lastFrameSampleMs = 0L
      prevGrid = null
      bgGrid = null
      prevMeanLuma = 128f
    }
  }

  companion object {
    fun evaluateSwipeTrajectory(samples: List<MotionSample>, nowMs: Long): VoiceGestureAction? {
      if (samples.size < 3) return null
      val first = samples.first()
      val last = samples.last()
      val spanMs = last.timeMs - first.timeMs
      if (spanMs < 95L || nowMs - last.timeMs > 220L) return null

      val dx = last.x - first.x
      val dy = last.y - first.y
      val netDist = hypot(dx, dy)
      if (netDist < 0.145f) return null

      var pathLen = 0f
      for (i in 1 until samples.size) {
        pathLen += hypot(samples[i].x - samples[i - 1].x, samples[i].y - samples[i - 1].y)
      }
      val straightness = if (pathLen > 0.001f) netDist / pathLen else 1f
      if (straightness < 0.62f) return null

      return when {
        abs(dx) > 0.145f && abs(dx) > abs(dy) * 1.25f -> {
          if (dx < 0f) VoiceGestureAction.MediaNext else VoiceGestureAction.MediaPrevious
        }
        abs(dy) > 0.165f && abs(dy) > abs(dx) * 1.30f -> {
          if (dy < 0f) VoiceGestureAction.MediaNext else VoiceGestureAction.MediaPrevious
        }
        else -> null
      }
    }

    fun labelForAction(action: VoiceGestureAction): String = when (action) {
      is VoiceGestureAction.Navigate -> action.label
      is VoiceGestureAction.Scroll -> when {
        action.toTop -> "Top"
        action.direction > 0 -> "Scroll Down"
        else -> "Scroll Up"
      }
      VoiceGestureAction.Back -> "Back"
      VoiceGestureAction.MediaNext -> "Next"
      VoiceGestureAction.MediaPrevious -> "Previous"
      VoiceGestureAction.MediaPlayPause -> "Play / Pause"
      VoiceGestureAction.GesturePalm -> "Open Palm"
      VoiceGestureAction.Like -> "Like"
      VoiceGestureAction.Select -> "Select"
      VoiceGestureAction.CameraOn -> "Camera On"
      VoiceGestureAction.CameraOff -> "Camera Off"
      VoiceGestureAction.IgnoreCall -> "Ignore Call"
      VoiceGestureAction.Disable -> "Control Off"
    }

    private fun stripConversationalFillers(raw: String): String {
      return raw.trim().lowercase()
        .replace(Regex("^(hey\\s+hello|ok\\s+hello|hello|please|can\\s+you|could\\s+you|take\\s+me\\s+to|switch\\s+to|show\\s+me)\\s+"), "")
        .trim()
    }

    fun parseVoiceCommand(rawText: String): VoiceGestureAction? {
      val clean = rawText.trim().lowercase()
      if (clean.isBlank()) return null
      if (isCallerAnnouncementEchoTranscript(clean)) return null
      val t = stripConversationalFillers(clean).ifBlank { clean }

      val isShortOrExplicitIgnore = (t.split(Regex("\\s+")).size <= 5 || t.contains("call"))
      if (isShortOrExplicitIgnore && hasAny(
          t,
          "ignore this call",
          "ignore incoming call",
          "ignore the call",
          "ignore call",
          "ignor call",
          "dismiss call",
          "silence call",
          "mute call",
          "ignore",
          "ignor",
          "বাদ দাও",
          "কল বাদ"
        )
      ) {
        return VoiceGestureAction.IgnoreCall
      }

      return when {
        hasAny(t, "stop voice", "disable voice", "turn off voice", "voice off", "stop hands free", "stop listening", "বন্ধ করো") ->
          VoiceGestureAction.Disable
        hasAny(t, "camera off", "turn off camera", "stop camera", "close camera", "hide camera", "disable camera") ->
          VoiceGestureAction.CameraOff
        hasAny(t, "camera on", "turn on camera", "start camera", "open camera", "show camera", "enable camera") ->
          VoiceGestureAction.CameraOn
        hasAny(t, "scroll to top", "go to top", "back to top", "top") ->
          VoiceGestureAction.Scroll(direction = -1, toTop = true)
        hasAny(t, "scroll down", "move down", "page down", "down", "নিচে") ->
          VoiceGestureAction.Scroll(direction = 1)
        hasAny(t, "scroll up", "move up", "page up", "up", "উপরে") ->
          VoiceGestureAction.Scroll(direction = -1)
        hasAny(t, "next reel", "next video", "next post", "swipe left", "skip reel", "skip", "next", "পরের") ->
          VoiceGestureAction.MediaNext
        hasAny(t, "previous reel", "previous video", "prev reel", "last reel", "swipe right", "previous", "prev", "আগের") ->
          VoiceGestureAction.MediaPrevious
        hasAny(t, "pause video", "pause", "play video", "resume video", "play", "resume", "পজ", "চালাও") ->
          VoiceGestureAction.MediaPlayPause
        hasAny(t, "go back", "back", "পিছনে") ->
          VoiceGestureAction.Back
        hasAny(t, "like post", "like", "love this", "heart", "লাইক") ->
          VoiceGestureAction.Like
        hasAny(t, "open comments", "comments", "select", "open post", "open item", "click") ->
          VoiceGestureAction.Select
        hasAny(t, "open secret love", "secret love", "crush") ->
          VoiceGestureAction.Navigate(HelloRoutes.SECRET_LOVE, "Secret Love")
        hasAny(t, "open profile", "go to profile", "my profile", "profile", "প্রোফাইল") ->
          VoiceGestureAction.Navigate(HelloRoutes.PROFILE, "Profile")
        hasAny(t, "open notifications", "notifications", "alerts") ->
          VoiceGestureAction.Navigate(HelloRoutes.NOTIFICATIONS, "Notifications")
        hasAny(t, "open settings", "go to settings", "settings", "setting", "সেটিংস") ->
          VoiceGestureAction.Navigate(HelloRoutes.SETTINGS, "Settings")
        hasAny(t, "open messenger", "open chat", "open messages", "messenger", "messages", "chat", "মেসেঞ্জার", "চ্যাট") ->
          VoiceGestureAction.Navigate(HelloRoutes.MESSENGER, "Messenger")
        hasAny(t, "open marketplace", "go to marketplace", "marketplace", "market", "shop", "মার্কেট", "বাজার") ->
          VoiceGestureAction.Navigate(HelloRoutes.MARKETPLACE, "Marketplace")
        hasAny(t, "open reels", "go to reels", "reels", "reel", "shorts", "রিলস", "রিল") ->
          VoiceGestureAction.Navigate(HelloRoutes.REELS, "Reels")
        hasAny(t, "open stories", "open story", "stories", "story", "স্টোরি") ->
          VoiceGestureAction.Navigate(HelloRoutes.STORIES, "Stories")
        hasAny(t, "open friends", "open friend", "friends", "friend", "বন্ধু") ->
          VoiceGestureAction.Navigate(HelloRoutes.FRIENDS, "Friends")
        hasAny(t, "open groups", "open group", "groups", "group", "গ্রুপ") ->
          VoiceGestureAction.Navigate(HelloRoutes.GROUPS, "Groups")
        hasAny(t, "open events", "open event", "events", "event") ->
          VoiceGestureAction.Navigate(HelloRoutes.EVENTS, "Events")
        hasAny(t, "open pages", "open page", "pages", "page", "পেজ") ->
          VoiceGestureAction.Navigate(HelloRoutes.PAGES, "Pages")
        hasAny(t, "open search", "search", "খুঁজুন") ->
          VoiceGestureAction.Navigate(HelloRoutes.SEARCH, "Search")
        hasAny(t, "open sos", "sos", "emergency") ->
          VoiceGestureAction.Navigate(HelloRoutes.SOS, "SOS")
        hasAny(t, "open hub", "hub", "menu") ->
          VoiceGestureAction.Navigate(HelloRoutes.HUB, "Hub Menu")
        hasAny(t, "open home", "go home", "go to home", "home", "feed", "হোম", "বাড়ি") ->
          VoiceGestureAction.Navigate(HelloRoutes.HOME, "Home")
        else -> null
      }
    }

    private fun hasAny(text: String, vararg phrases: String): Boolean {
      return phrases.any { phrase ->
        if (phrase.any { it.code > 127 }) {
          text.contains(phrase)
        } else {
          Regex("\\b${Regex.escape(phrase)}\\b").containsMatchIn(text) || text == phrase
        }
      }
    }
  }
}

// Voice & Hand Gesture Control for HELLO Web App
// Pro-grade Web Speech API + smoothed front-camera MediaPipe HandLandmarker (with illumination-normalized optical motion fallback).

const STORAGE_KEY = 'hello_voice_gesture_enabled';
const CAMERA_STORAGE_KEY = 'hello_gesture_camera_enabled';
const MP_VISION_URL = 'https://cdn.jsdelivr.net/npm/@mediapipe/tasks-vision@0.10.14/vision_bundle.mjs';
const MP_WASM_URL = 'https://cdn.jsdelivr.net/npm/@mediapipe/tasks-vision@0.10.14/wasm';
const MP_MODEL_URL = 'https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task';

export function isVoiceGestureStoredEnabled() {
  try {
    return localStorage.getItem(STORAGE_KEY) === 'true';
  } catch {
    return false;
  }
}

export function setVoiceGestureStoredEnabled(enabled) {
  try {
    localStorage.setItem(STORAGE_KEY, enabled ? 'true' : 'false');
  } catch {
    // Ignore storage quota errors
  }
}

export function isGestureCameraStoredEnabled() {
  try {
    return localStorage.getItem(CAMERA_STORAGE_KEY) !== 'false';
  } catch {
    return true;
  }
}

export function setGestureCameraStoredEnabled(enabled) {
  try {
    localStorage.setItem(CAMERA_STORAGE_KEY, enabled ? 'true' : 'false');
  } catch {
    // Ignore storage quota errors
  }
}

function stripFillers(raw) {
  return String(raw || '')
    .trim()
    .toLowerCase()
    .replace(/^(hey\s+hello|ok\s+hello|hello|please|can\s+you|could\s+you|take\s+me\s+to|switch\s+to|show\s+me)\s+/i, '')
    .trim();
}

function isCallerAnnouncementEchoTranscript(raw) {
  const clean = String(raw || '').trim().toLowerCase();
  if (!clean) return false;
  return (
    clean.includes('pick up') ||
    clean.includes('pickup') ||
    clean.includes('is calling') ||
    clean.includes('hello boss') ||
    clean.includes('vip alert') ||
    clean.includes('priority vip') ||
    clean.includes('incoming call') ||
    clean.includes('incoming video')
  );
}

export function parseVoiceCommand(rawText) {
  const clean = String(rawText || '').trim().toLowerCase();
  if (!clean) return null;
  if (isCallerAnnouncementEchoTranscript(clean)) return null;
  const text = stripFillers(clean) || clean;

  const words = text.split(/\s+/).filter(Boolean);
  if (
    (words.length <= 5 || text.includes('call')) &&
    /(\bignore\s+this\s+call\b|\bignore\s+incoming\s+call\b|\bignore\s+the\s+call\b|\bignore\s+call\b|\bignor\s+call\b|\bdismiss\s+call\b|\bsilence\s+call\b|\bmute\s+call\b|\bignore\b|\bignor\b|বাদ দাও|কল বাদ)/.test(text)
  ) {
    return { type: 'call', action: 'ignore', label: 'Ignore Call' };
  }

  if (/(turn off|disable|stop)\s+(voice|gesture|control|hands\s*free|listening)/.test(text)) {
    return { type: 'disable', label: 'Turn Off Control' };
  }
  if (/(turn off|disable|stop|close|hide)\s+(cam|camera|scan|scanner)/.test(text) || /^camera\s*off$/.test(text)) {
    return { type: 'cameraToggle', enabled: false, label: 'Camera Off' };
  }
  if (/(turn on|enable|start|open|show)\s+(cam|camera|scan|scanner)/.test(text) || /^camera\s*on$/.test(text)) {
    return { type: 'cameraToggle', enabled: true, label: 'Camera On' };
  }
  if (/(scroll\s*down|move\s*down|go\s*down|page\s*down|\bdown\b|নিচে)/.test(text)) {
    return { type: 'scroll', delta: 440, label: 'Scroll Down' };
  }
  if (/(scroll\s*up|move\s*up|go\s*up|page\s*up|\bup\b|উপরে)/.test(text)) {
    return { type: 'scroll', delta: -440, label: 'Scroll Up' };
  }
  if (/(scroll\s*(to\s*)?top|go\s*to\s*top|back\s*to\s*top|\btop\b)/.test(text)) {
    return { type: 'scrollTop', label: 'Top of Page' };
  }
  if (/(\bgo\s*back\b|\bback\b|পিছনে|ফিরে যাও)/.test(text)) {
    return { type: 'back', label: 'Back' };
  }
  if (/(\bnext\b|\bskip\b|swipe\s*left|পরের)/.test(text)) {
    return { type: 'media', action: 'next', label: 'Next' };
  }
  if (/(\bprevious\b|\bprev\b|swipe\s*right|আগের)/.test(text)) {
    return { type: 'media', action: 'prev', label: 'Previous' };
  }
  if (/(\bpause\b|\bstop video\b|থামাও)/.test(text)) {
    return { type: 'media', action: 'pause', label: 'Pause' };
  }
  if (/(\bplay\b|\bresume\b|চালাও)/.test(text)) {
    return { type: 'media', action: 'play', label: 'Play' };
  }
  if (/(\blike\b|\blove this\b|\bheart\b|লাইক)/.test(text)) {
    return { type: 'interact', action: 'like', label: 'Like' };
  }
  if (/(\bselect\b|\bclick\b|\bopen item\b|\bopen post\b|\bopen comments\b|\bcomments\b|ওপেন আইটেম)/.test(text)) {
    return { type: 'interact', action: 'select', label: 'Select' };
  }

  // Ordered specifically so "open profile page" resolves to Profile, not Pages
  const tabRoutes = [
    { re: /(open\s+|go\s+to\s+|show\s+)?(secret\s*love|\bcrush\b)/, tab: 'secretlove', label: 'Secret Love' },
    { re: /(open\s+|go\s+to\s+|show\s+)?(\bmy\s+profile\b|\bprofile\b|\bmy account\b|প্রোফাইল)/, tab: 'profile', label: 'Profile' },
    { re: /(open\s+|go\s+to\s+|show\s+)?(\bnotifications?\b|\balerts?\b)/, tab: 'notifications', label: 'Notifications' },
    { re: /(open\s+|go\s+to\s+|show\s+)?(\bsettings?\b|সেটিংস)/, tab: 'settings', label: 'Settings' },
    { re: /(open\s+|go\s+to\s+|show\s+)?(\bmessenger\b|\bmessages?\b|\bchat\b|\binbox\b|মেসেজ|চ্যাট)/, tab: 'messenger', label: 'Messenger' },
    { re: /(open\s+|go\s+to\s+|show\s+)?(\bmarketplace\b|\bmarket\b|\bshop\b|মার্কেট|বাজার)/, tab: 'marketplace', label: 'Marketplace' },
    { re: /(open\s+|go\s+to\s+|show\s+)?(\breels?\b|\bshorts?\b|\bvideos?\b|রিল)/, tab: 'reels', label: 'Reels' },
    { re: /(open\s+|go\s+to\s+|show\s+)?(\bfriends?\b|ফ্রেন্ড|বন্ধু)/, tab: 'friends', label: 'Friends' },
    { re: /(open\s+|go\s+to\s+|show\s+)?(\bgroups?\b|গ্রুপ)/, tab: 'groups', label: 'Groups' },
    { re: /(open\s+|go\s+to\s+|show\s+)?(\bevents?\b|ইভেন্ট)/, tab: 'events', label: 'Events' },
    { re: /(open\s+|go\s+to\s+|show\s+)?(\bpages?\b|পেজ)/, tab: 'pages', label: 'Pages' },
    { re: /(open\s+|go\s+to\s+|show\s+)?(\bsearch\b|সার্চ)/, tab: 'search', label: 'Search' },
    { re: /(open\s+|go\s+to\s+|show\s+)?(\bsos\b|emergency)/, tab: 'sos', label: 'SOS' },
    { re: /(open\s+|go\s+to\s+|show\s+)?(\bhub\b|\bexplore\b|\bmenu\b)/, tab: 'hub', label: 'Hub' },
    { re: /(open\s+|go\s+to\s+|show\s+)?(\bhome\b|\bfeed\b|হোম)/, tab: 'home', label: 'Home' }
  ];
  for (const r of tabRoutes) {
    if (r.re.test(text)) {
      return { type: 'navigate', tab: r.tab, label: r.label };
    }
  }
  return null;
}

export function createVoiceGestureController({ onCommand, onDisableRequest, onCameraToggleChange, isIncomingCallRinging } = {}) {
  let enabled = false;
  let paused = false;
  let cameraScanEnabled = isGestureCameraStoredEnabled();
  let callListeningOnly = false;
  let incomingCallActive = false;
  let speechSessionGen = 0;
  let cameraSessionGen = 0;
  let hudEl = null;
  let labelEl = null;
  let pillTimer = null;
  let videoEl = null;
  let mediaStream = null;
  let recognition = null;
  let restartTimer = null;
  let rafId = null;
  let handLandmarker = null;
  let landmarkerLoading = false;
  let detectorMode = 'idle'; // 'mediapipe' | 'motion' | 'none' | 'idle'
  let voiceStatus = 'Off';
  let gestureStatus = 'Off';
  let lastCommandText = '';
  let lastVoiceExecAt = 0;
  let lastVoiceCmdKey = '';
  let lastMatchedSessionIdx = -1;
  let lastGestureAt = 0;
  let nextCooldownMs = 800;
  let palmHoldStartAt = 0;
  let fgHoldOriginX = 0;
  let fgHoldOriginY = 0;
  let compactHoldFrames = 0;
  let landmarkPinchFrames = 0;
  let isHolding = false;
  let smoothX = 0.5;
  let smoothY = 0.5;
  let hasSmooth = false;
  let prevMeanLuma = 128;
  let prevFrameData = null;
  let bgFrameData = null;
  let offscreenCanvas = null;
  let offscreenCtx = null;
  let speechHearing = false;
  let handDetected = false;
  let lastSpeechError = '';
  let gestureWakeAttached = false;

  // Smoothed motion trajectory: { x, y, t }
  const motionHistory = [];

  function flashHudLabel(text, durationMs = 1800) {
    if (!hudEl || !labelEl) return;
    clearTimeout(pillTimer);
    if (!text) {
      labelEl.textContent = '';
      hudEl.classList.remove('has-label');
      return;
    }
    labelEl.textContent = text;
    hudEl.classList.add('has-label');
    if (durationMs > 0) {
      pillTimer = setTimeout(() => {
        if (hudEl && labelEl && !paused) {
          labelEl.textContent = '';
          hudEl.classList.remove('has-label');
        }
      }, durationMs);
    }
  }

  function notify(msg, source = 'voice') {
    lastCommandText = msg;
    const prefix = source === 'gesture' ? '✋' : (source === 'system' ? '⏸️' : '🎙️');
    flashHudLabel(`${prefix} ${msg}`, paused ? 0 : 1800);
  }

  function ensureHud() {
    if (hudEl && document.body.contains(hudEl)) return hudEl;
    hudEl = document.createElement('button');
    hudEl.type = 'button';
    hudEl.id = 'hello-vg-hud';
    hudEl.className = 'vg-mini-indicator';
    hudEl.title = 'Voice & Gesture Control (tap to pause or resume)';
    hudEl.setAttribute('aria-label', 'Voice and gesture control status. Tap to pause or resume.');
    hudEl.innerHTML = '<span class="vg-mini-dot"></span><span class="vg-mini-label"></span>';
    labelEl = hudEl.querySelector('.vg-mini-label');
    hudEl.addEventListener('click', (e) => {
      e.preventDefault();
      e.stopPropagation();
      togglePause();
    });
    document.body.appendChild(hudEl);
    return hudEl;
  }

  function ensureHiddenVideo() {
    if (videoEl && document.body.contains(videoEl)) return videoEl;
    videoEl = document.createElement('video');
    videoEl.className = 'vg-cam-hidden';
    videoEl.autoplay = true;
    videoEl.playsInline = true;
    videoEl.muted = true;
    videoEl.setAttribute('aria-hidden', 'true');
    document.body.appendChild(videoEl);
    return videoEl;
  }

  function removeHiddenVideo() {
    if (videoEl) {
      try { videoEl.pause(); videoEl.srcObject = null; } catch {}
      if (videoEl.parentNode) videoEl.parentNode.removeChild(videoEl);
      videoEl = null;
    }
  }

  function removeHud() {
    clearTimeout(pillTimer);
    pillTimer = null;
    removeHiddenVideo();
    if (hudEl && hudEl.parentNode) {
      hudEl.parentNode.removeChild(hudEl);
    }
    hudEl = null;
    labelEl = null;
  }

  function updateHud() {
    if (!hudEl) return;
    const camActiveNow = !paused && !callListeningOnly && cameraScanEnabled;
    hudEl.classList.toggle('is-paused', paused);
    hudEl.classList.toggle('is-camera', camActiveNow);
    hudEl.classList.toggle('is-listening', !paused && speechHearing);
    hudEl.classList.toggle('is-detecting', camActiveNow && handDetected);
    hudEl.classList.toggle('is-holding', camActiveNow && isHolding);
  }

  function hasActiveIncomingCall() {
    if (typeof isIncomingCallRinging === 'function') {
      try {
        return Boolean(isIncomingCallRinging());
      } catch (_) {}
    }
    return incomingCallActive;
  }

  function dispatchVoiceText(rawText, resultIndex = -1) {
    const clean = String(rawText || '').trim().toLowerCase();
    if (!clean) return;
    const match = parseVoiceCommand(clean);
    if (!match) return;
    const isIgnore = match.type === 'call' && match.action === 'ignore';
    if (isIgnore && (!hasActiveIncomingCall() || isCallerAnnouncementEchoTranscript(clean))) {
      return;
    }
    const cmdKey = `${match.type}:${match.tab || match.action || match.delta || match.enabled || ''}`;
    const now = Date.now();
    if (resultIndex >= 0 && resultIndex === lastMatchedSessionIdx && cmdKey === lastVoiceCmdKey) return;
    const cooldownMs = isIgnore ? 1800 : 850;
    if (cmdKey === lastVoiceCmdKey && now - lastVoiceExecAt < cooldownMs) return;
    lastMatchedSessionIdx = resultIndex;
    lastVoiceCmdKey = cmdKey;
    lastVoiceExecAt = now;

    if (isIgnore) {
      incomingCallActive = false;
      try { onCommand?.(match); } catch (_) {}
      return;
    }

    notify(match.label || clean, 'voice');
    if (match.type === 'disable') {
      stop();
      setVoiceGestureStoredEnabled(false);
      if (typeof onDisableRequest === 'function') onDisableRequest();
      return;
    }
    if (match.type === 'cameraToggle') {
      setCameraScanEnabled(Boolean(match.enabled));
      if (typeof onCameraToggleChange === 'function') onCameraToggleChange(Boolean(match.enabled));
      return;
    }
    if (typeof onCommand === 'function') {
      try { onCommand(match); } catch (_) {}
    }
  }

  function handleUserGestureWake() {
    detachUserGestureWake();
    if (!enabled || paused) return;
    if (!recognition && voiceStatus !== 'Unsupported browser' && voiceStatus !== 'Mic denied') {
      startVoice();
    }
    if (cameraScanEnabled && !callListeningOnly && !mediaStream && gestureStatus !== 'Camera denied') {
      startCameraAndGestures();
    }
  }

  function attachUserGestureWake() {
    if (gestureWakeAttached) return;
    gestureWakeAttached = true;
    window.addEventListener('pointerdown', handleUserGestureWake, { once: true, passive: true });
    window.addEventListener('keydown', handleUserGestureWake, { once: true, passive: true });
  }

  function detachUserGestureWake() {
    if (!gestureWakeAttached) return;
    gestureWakeAttached = false;
    window.removeEventListener('pointerdown', handleUserGestureWake);
    window.removeEventListener('keydown', handleUserGestureWake);
  }

  function startVoice() {
    const SpeechRec = window.SpeechRecognition || window.webkitSpeechRecognition;
    if (!SpeechRec) {
      voiceStatus = 'Unsupported browser';
      updateHud();
      return;
    }
    stopVoice();
    const myGen = ++speechSessionGen;
    lastSpeechError = '';
    try {
      recognition = new SpeechRec();
      recognition.continuous = true;
      recognition.interimResults = true;
      recognition.lang = navigator.language || 'en-US';
      recognition.maxAlternatives = 3;

      recognition.onstart = () => {
        if (myGen !== speechSessionGen) return;
        lastSpeechError = '';
        voiceStatus = 'Listening';
        updateHud();
      };

      recognition.onspeechstart = () => {
        if (myGen !== speechSessionGen) return;
        speechHearing = true;
        updateHud();
      };

      recognition.onspeechend = () => {
        if (myGen !== speechSessionGen) return;
        speechHearing = false;
        updateHud();
      };

      recognition.onresult = (event) => {
        if (myGen !== speechSessionGen || !enabled || paused) return;
        try {
          for (let i = event.resultIndex; i < event.results.length; i++) {
            const res = event.results[i];
            const alts = [];
            for (let a = 0; a < res.length; a++) {
              const tr = res[a]?.transcript || '';
              if (tr.trim()) alts.push(tr);
            }
            if (res.isFinal) {
              speechHearing = false;
              updateHud();
              for (const alt of alts) {
                if (parseVoiceCommand(alt)) {
                  dispatchVoiceText(alt, i);
                  break;
                }
              }
            } else {
              const first = alts[0] || '';
              if (first.trim().split(/\s+/).length <= 5 && parseVoiceCommand(first)) {
                dispatchVoiceText(first, i);
              }
            }
          }
        } catch (_) {}
      };

      recognition.onerror = (event) => {
        if (myGen !== speechSessionGen) return;
        speechHearing = false;
        const err = event?.error || 'error';
        lastSpeechError = err;
        if (err === 'not-allowed' || err === 'service-not-allowed') {
          voiceStatus = 'Mic denied';
          attachUserGestureWake();
          updateHud();
          return;
        }
        if (err === 'no-speech' || err === 'aborted') {
          updateHud();
          return;
        }
        voiceStatus = `Mic: ${err}`;
        updateHud();
      };

      recognition.onend = () => {
        if (myGen !== speechSessionGen) return;
        speechHearing = false;
        if (enabled && !paused && document.visibilityState === 'visible' && voiceStatus !== 'Mic denied') {
          clearTimeout(restartTimer);
          const delay = (lastSpeechError === 'network' || lastSpeechError === 'audio-capture') ? 1300 : 220;
          restartTimer = setTimeout(() => {
            if (myGen === speechSessionGen && enabled && !paused) startVoice();
          }, delay);
        } else if (!enabled || paused) {
          voiceStatus = paused ? 'Paused' : 'Off';
          updateHud();
        }
      };

      recognition.start();
    } catch {
      voiceStatus = 'Mic unavailable';
      attachUserGestureWake();
      updateHud();
    }
  }

  function stopVoice() {
    speechSessionGen += 1;
    clearTimeout(restartTimer);
    restartTimer = null;
    speechHearing = false;
    if (recognition) {
      try {
        recognition.onstart = null;
        recognition.onspeechstart = null;
        recognition.onspeechend = null;
        recognition.onend = null;
        recognition.onresult = null;
        recognition.onerror = null;
        recognition.abort();
      } catch {}
      recognition = null;
    }
    voiceStatus = 'Off';
  }

  async function initMediaPipeLandmarker() {
    if (handLandmarker || landmarkerLoading) return handLandmarker;
    landmarkerLoading = true;
    try {
      const vision = await import(/* @vite-ignore */ MP_VISION_URL);
      const fileset = await vision.FilesetResolver.forVisionTasks(MP_WASM_URL);
      handLandmarker = await vision.HandLandmarker.createFromOptions(fileset, {
        baseOptions: {
          modelAssetPath: MP_MODEL_URL,
          delegate: 'GPU'
        },
        runningMode: 'VIDEO',
        numHands: 1,
        minHandDetectionConfidence: 0.58,
        minHandPresenceConfidence: 0.58,
        minTrackingConfidence: 0.58
      });
      detectorMode = 'mediapipe';
      gestureStatus = 'MediaPipe Ready';
      updateHud();
      return handLandmarker;
    } catch {
      detectorMode = 'motion';
      gestureStatus = 'Optical Motion Ready';
      updateHud();
      return null;
    } finally {
      landmarkerLoading = false;
    }
  }

  async function startCameraAndGestures() {
    if (!navigator.mediaDevices?.getUserMedia) {
      gestureStatus = 'Camera unsupported';
      detectorMode = 'none';
      updateHud();
      return;
    }
    if (callListeningOnly) return;
    stopCamera();
    const myCamGen = ++cameraSessionGen;
    try {
      const stream = await navigator.mediaDevices.getUserMedia({
        video: { facingMode: 'user', width: { ideal: 320 }, height: { ideal: 240 }, frameRate: { ideal: 24 } },
        audio: false
      });
      if (myCamGen !== cameraSessionGen || !enabled || !cameraScanEnabled || paused || callListeningOnly) {
        try { stream.getTracks().forEach((t) => { try { t.stop(); } catch {} }); } catch {}
        return;
      }
      mediaStream = stream;
      ensureHud();
      const hiddenVid = ensureHiddenVideo();
      hiddenVid.srcObject = mediaStream;
      await hiddenVid.play().catch(() => {});
      gestureStatus = 'Active (loading AI...)';
      detectorMode = 'motion';
      updateHud();

      initMediaPipeLandmarker();
      runDetectionLoop();
    } catch (err) {
      if (myCamGen !== cameraSessionGen) return;
      gestureStatus = err?.name === 'NotAllowedError' ? 'Camera denied' : 'Camera unavailable';
      detectorMode = 'none';
      updateHud();
    }
  }

  function stopCamera() {
    cameraSessionGen += 1;
    if (rafId) {
      cancelAnimationFrame(rafId);
      rafId = null;
    }
    if (mediaStream) {
      try {
        mediaStream.getTracks().forEach((t) => { try { t.stop(); } catch {} });
      } catch {}
      mediaStream = null;
    }
    removeHiddenVideo();
    motionHistory.length = 0;
    hasSmooth = false;
    palmHoldStartAt = 0;
    compactHoldFrames = 0;
    landmarkPinchFrames = 0;
    handDetected = false;
    isHolding = false;
    prevFrameData = null;
    bgFrameData = null;
    gestureStatus = 'Off';
  }

  function emitGesture(type, label, cooldownMs = 800) {
    const now = Date.now();
    if (now - lastGestureAt < nextCooldownMs) return;
    lastGestureAt = now;
    nextCooldownMs = cooldownMs;
    motionHistory.length = 0;
    hasSmooth = false;
    palmHoldStartAt = 0;
    compactHoldFrames = 0;
    landmarkPinchFrames = 0;
    isHolding = false;
    updateHud();
    notify(label, 'gesture');
    if (typeof onCommand === 'function') {
      if (type === 'swipe_left') {
        onCommand({ type: 'gesture', gesture: 'swipe_left', label });
      } else if (type === 'swipe_right') {
        onCommand({ type: 'gesture', gesture: 'swipe_right', label });
      } else if (type === 'open_palm') {
        onCommand({ type: 'gesture', gesture: 'open_palm', label });
      } else if (type === 'thumbs_pinch') {
        onCommand({ type: 'gesture', gesture: 'thumbs_pinch', label });
      }
    }
  }

  function dist(a, b) {
    return Math.hypot((a.x || 0) - (b.x || 0), (a.y || 0) - (b.y || 0));
  }

  function evaluateSwipeSamples(now) {
    if (motionHistory.length < 3) return null;
    const first = motionHistory[0];
    const last = motionHistory[motionHistory.length - 1];
    if (last.t - first.t < 90 || now - last.t > 200) return null;
    const dx = last.x - first.x;
    const dy = last.y - first.y;
    const net = Math.hypot(dx, dy);
    if (net < 0.145) return null;
    let path = 0;
    for (let i = 1; i < motionHistory.length; i++) {
      path += Math.hypot(motionHistory[i].x - motionHistory[i - 1].x, motionHistory[i].y - motionHistory[i - 1].y);
    }
    if (path > 0.001 && net / path < 0.62) return null;

    if (Math.abs(dx) > 0.145 && Math.abs(dx) > Math.abs(dy) * 1.25) {
      return dx > 0 ? 'left' : 'right'; // mirrored front camera
    }
    if (Math.abs(dy) > 0.165 && Math.abs(dy) > Math.abs(dx) * 1.30) {
      return dy < 0 ? 'left' : 'right'; // swipe up -> Next/Down, swipe down -> Prev/Up
    }
    return null;
  }

  function setHoldingState(nextHold) {
    if (isHolding !== nextHold) {
      isHolding = nextHold;
      updateHud();
    }
  }

  function analyzeLandmarks(landmarks, now) {
    if (Date.now() - lastGestureAt < nextCooldownMs) {
      motionHistory.length = 0;
      hasSmooth = false;
      palmHoldStartAt = 0;
      landmarkPinchFrames = 0;
      setHoldingState(false);
      return;
    }
    if (!landmarks || !landmarks.length) {
      palmHoldStartAt = 0;
      landmarkPinchFrames = 0;
      hasSmooth = false;
      setHoldingState(false);
      if (handDetected) {
        handDetected = false;
        updateHud();
      }
      return;
    }
    if (!handDetected) {
      handDetected = true;
      updateHud();
    }
    const lm = landmarks[0];
    const wrist = lm[0];
    const indexMcp = lm[5];
    const palmScale = Math.max(0.05, dist(wrist, indexMcp));

    const indexExt = lm[8].y < lm[6].y - 0.02;
    const middleExt = lm[12].y < lm[10].y - 0.02;
    const ringExt = lm[16].y < lm[14].y - 0.02;
    const pinkyExt = lm[20].y < lm[18].y - 0.02;
    const thumbUp = lm[4].y < lm[3].y - 0.03 && lm[4].y < lm[5].y - 0.03;

    // 1. Stabilized Pinch / Thumbs-Up (2 consecutive frames to reject 1-frame blips)
    const pinchDist = dist(lm[4], lm[8]) / palmScale;
    const isPinch = pinchDist < 0.37 && (!middleExt || !ringExt);
    const isThumbsUp = thumbUp && !indexExt && !middleExt && !ringExt && !pinkyExt;
    if (isPinch || isThumbsUp) {
      landmarkPinchFrames++;
      setHoldingState(true);
      if (landmarkPinchFrames >= 2) {
        emitGesture('thumbs_pinch', isThumbsUp ? 'Thumbs Up -> Like' : 'Pinch -> Like', 1050);
        return;
      }
    } else {
      landmarkPinchFrames = 0;
    }

    // 2. EMA-smoothed Swipe Left/Right/Up/Down on palm center
    const rawX = (lm[0].x + lm[9].x) * 0.5;
    const rawY = (lm[0].y + lm[9].y) * 0.5;
    if (!hasSmooth) {
      smoothX = rawX;
      smoothY = rawY;
      hasSmooth = true;
    } else {
      smoothX += (rawX - smoothX) * 0.48;
      smoothY += (rawY - smoothY) * 0.48;
    }
    motionHistory.push({ x: smoothX, y: smoothY, t: now });
    while (motionHistory.length > 0 && now - motionHistory[0].t > 440) {
      motionHistory.shift();
    }
    const dir = evaluateSwipeSamples(now);
    if (dir === 'left') {
      emitGesture('swipe_left', 'Swipe -> Next / Down', 750);
      return;
    }
    if (dir === 'right') {
      emitGesture('swipe_right', 'Swipe -> Prev / Up', 750);
      return;
    }

    // 3. Steady Open Palm hold (~560ms)
    if (indexExt && middleExt && ringExt && pinkyExt) {
      if (!palmHoldStartAt) palmHoldStartAt = now;
      setHoldingState(true);
      if (now - palmHoldStartAt >= 560) {
        emitGesture('open_palm', 'Open Palm -> Pause / Back', 1050);
      }
    } else {
      palmHoldStartAt = 0;
      if (!landmarkPinchFrames) setHoldingState(false);
    }
  }

  function analyzeMotionFallback(now) {
    if (!videoEl || videoEl.readyState < 2) return;
    if (!offscreenCanvas) {
      offscreenCanvas = document.createElement('canvas');
      offscreenCanvas.width = 64;
      offscreenCanvas.height = 48;
      offscreenCtx = offscreenCanvas.getContext('2d', { willReadFrequently: true });
    }
    if (!offscreenCtx) return;
    offscreenCtx.drawImage(videoEl, 0, 0, 64, 48);
    const frame = offscreenCtx.getImageData(0, 0, 64, 48).data;

    let lumaSum = 0;
    const total = 64 * 48;
    for (let i = 0; i < frame.length; i += 4) {
      lumaSum += (frame[i] + frame[i + 1] + frame[i + 2]) / 3;
    }
    const currMeanLuma = lumaSum / total;

    if (!prevFrameData || !bgFrameData) {
      prevMeanLuma = currMeanLuma;
      prevFrameData = new Uint8ClampedArray(frame);
      bgFrameData = new Float32Array(frame.length);
      for (let i = 0; i < frame.length; i++) bgFrameData[i] = frame[i];
      return;
    }

    const exposureShift = Math.max(-35, Math.min(35, currMeanLuma - prevMeanLuma));
    prevMeanLuma = currMeanLuma;

    let motionSumX = 0;
    let motionSumY = 0;
    let motionCount = 0;
    let fgSumX = 0;
    let fgSumY = 0;
    let fgCount = 0;
    let minX = 64;
    let maxX = 0;
    let minY = 48;
    let maxY = 0;

    for (let y = 0; y < 48; y++) {
      for (let x = 0; x < 64; x++) {
        const idx = (y * 64 + x) * 4;
        const motionDiff =
          Math.abs((frame[idx] - exposureShift) - prevFrameData[idx]) +
          Math.abs((frame[idx + 1] - exposureShift) - prevFrameData[idx + 1]) +
          Math.abs((frame[idx + 2] - exposureShift) - prevFrameData[idx + 2]);
        const fgDiff =
          Math.abs(frame[idx] - bgFrameData[idx]) +
          Math.abs(frame[idx + 1] - bgFrameData[idx + 1]) +
          Math.abs(frame[idx + 2] - bgFrameData[idx + 2]);
        if (motionDiff > 64) {
          motionSumX += x / 64;
          motionSumY += y / 48;
          motionCount++;
        }
        if (fgDiff > 78 || motionDiff > 64) {
          fgSumX += x / 64;
          fgSumY += y / 48;
          fgCount++;
          if (x < minX) minX = x;
          if (x > maxX) maxX = x;
          if (y < minY) minY = y;
          if (y > maxY) maxY = y;
        }
      }
    }
    prevFrameData.set(frame);

    const fgFrac = fgCount / total;
    const bgAlpha = Math.abs(exposureShift) > 6 ? 0.14 : (fgFrac < 0.08 ? 0.055 : 0.015);
    for (let i = 0; i < frame.length; i += 4) {
      bgFrameData[i] = bgFrameData[i] * (1 - bgAlpha) + frame[i] * bgAlpha;
      bgFrameData[i + 1] = bgFrameData[i + 1] * (1 - bgAlpha) + frame[i + 1] * bgAlpha;
      bgFrameData[i + 2] = bgFrameData[i + 2] * (1 - bgAlpha) + frame[i + 2] * bgAlpha;
    }

    if (Date.now() - lastGestureAt < nextCooldownMs) {
      motionHistory.length = 0;
      hasSmooth = false;
      palmHoldStartAt = 0;
      compactHoldFrames = 0;
      setHoldingState(false);
      return;
    }

    if (fgCount > 80 || motionCount > 52) {
      if (!handDetected) {
        handDetected = true;
        updateHud();
      }
      if (motionCount > 52) {
        const rawX = motionSumX / motionCount;
        const rawY = motionSumY / motionCount;
        if (!hasSmooth) {
          smoothX = rawX;
          smoothY = rawY;
          hasSmooth = true;
        } else {
          smoothX += (rawX - smoothX) * 0.50;
          smoothY += (rawY - smoothY) * 0.50;
        }
        motionHistory.push({ x: smoothX, y: smoothY, t: now });
        while (motionHistory.length > 0 && now - motionHistory[0].t > 440) {
          motionHistory.shift();
        }
        const dir = evaluateSwipeSamples(now);
        // Raw canvas x isn't flipped like MediaPipe front cam (video is unmirrored pixels): move right in pixel coords = swipe right in front of cam
        if (dir === 'left') { emitGesture('swipe_left', 'Swipe -> Next / Down', 750); return; }
        if (dir === 'right') { emitGesture('swipe_right', 'Swipe -> Prev / Up', 750); return; }
      }

      const fgCx = fgCount > 0 ? fgSumX / fgCount : 0.5;
      const fgCy = fgCount > 0 ? fgSumY / fgCount : 0.5;
      const fgArea = ((maxX - minX + 1) / 64) * ((maxY - minY + 1) / 48);

      // Steady Open Palm hold (~560ms)
      if (fgArea > 0.21 && fgFrac >= 0.13 && fgFrac <= 0.78) {
        if (!palmHoldStartAt) {
          palmHoldStartAt = now;
          fgHoldOriginX = fgCx;
          fgHoldOriginY = fgCy;
        }
        if (Math.abs(fgCx - fgHoldOriginX) < 0.14 && Math.abs(fgCy - fgHoldOriginY) < 0.14) {
          setHoldingState(true);
          if (now - palmHoldStartAt >= 560) {
            emitGesture('open_palm', 'Open Palm -> Pause / Back', 1050);
            return;
          }
        } else {
          palmHoldStartAt = 0;
          setHoldingState(false);
        }
      } else {
        palmHoldStartAt = 0;
      }

      // Compact Pinch / Thumbs-Up near center
      if (fgFrac >= 0.032 && fgFrac <= 0.17 && fgArea >= 0.012 && fgArea <= 0.17 && fgCx >= 0.18 && fgCx <= 0.82 && fgCy >= 0.18 && fgCy <= 0.86) {
        compactHoldFrames++;
        setHoldingState(true);
        if (compactHoldFrames >= 3) {
          emitGesture('thumbs_pinch', 'Pinch -> Like', 1050);
        }
      } else {
        compactHoldFrames = 0;
        if (!palmHoldStartAt) setHoldingState(false);
      }
    } else {
      palmHoldStartAt = 0;
      compactHoldFrames = 0;
      hasSmooth = false;
      setHoldingState(false);
      if (handDetected) {
        handDetected = false;
        updateHud();
      }
    }
  }

  let lastDetectFrameAt = 0;
  function runDetectionLoop() {
    if (!enabled || paused || !mediaStream) return;
    const now = performance.now();
    if (now - lastDetectFrameAt >= 52 && videoEl && videoEl.readyState >= 2) {
      lastDetectFrameAt = now;
      if (handLandmarker && detectorMode === 'mediapipe') {
        try {
          const result = handLandmarker.detectForVideo(videoEl, now);
          analyzeLandmarks(result?.landmarks, now);
        } catch {
          detectorMode = 'motion';
          gestureStatus = 'Optical Motion Ready';
          updateHud();
        }
      } else {
        analyzeMotionFallback(now);
      }
    }
    rafId = requestAnimationFrame(runDetectionLoop);
  }

  function handleVisibilityChange() {
    if (!enabled) return;
    if (document.visibilityState === 'hidden') {
      stopVoice();
      stopCamera();
      updateHud();
    } else if (document.visibilityState === 'visible' && !paused) {
      startVoice();
      if (cameraScanEnabled && !callListeningOnly) startCameraAndGestures();
    }
  }

  function setIncomingCallActive(active) {
    incomingCallActive = Boolean(active);
  }

  function setCallListeningOnly(speechOnly) {
    const next = Boolean(speechOnly);
    if (callListeningOnly === next) return;
    callListeningOnly = next;
    if (!enabled) return;
    if (next) {
      stopCamera();
      if (paused) {
        paused = false;
      }
      if (!recognition && voiceStatus !== 'Unsupported browser' && voiceStatus !== 'Mic denied') {
        startVoice();
      }
    } else if (!paused && cameraScanEnabled) {
      startCameraAndGestures();
    }
    updateHud();
  }

  function setPaused(nextPaused, { silent = false } = {}) {
    if (!enabled || paused === Boolean(nextPaused)) return;
    paused = Boolean(nextPaused);
    if (paused) {
      stopVoice();
      stopCamera();
      if (!silent) notify('Paused', 'system');
    } else {
      if (!silent) notify('Resumed', 'voice');
      startVoice();
      if (cameraScanEnabled && !callListeningOnly) startCameraAndGestures();
    }
    updateHud();
  }

  function togglePause() {
    if (!enabled) return;
    setPaused(!paused);
  }

  async function setCameraScanEnabled(next) {
    cameraScanEnabled = Boolean(next);
    setGestureCameraStoredEnabled(cameraScanEnabled);
    if (!cameraScanEnabled) {
      stopCamera();
      detectorMode = 'idle';
      updateHud();
      return;
    }
    if (enabled && !paused && !callListeningOnly) {
      await startCameraAndGestures();
    }
    updateHud();
  }

  async function start() {
    if (enabled) return;
    enabled = true;
    paused = false;
    cameraScanEnabled = isGestureCameraStoredEnabled();
    ensureHud();
    document.addEventListener('visibilitychange', handleVisibilityChange);
    window.addEventListener('pagehide', stop);
    startVoice();
    if (cameraScanEnabled && !callListeningOnly) {
      await startCameraAndGestures();
    } else {
      gestureStatus = 'Off';
      detectorMode = 'idle';
    }
    updateHud();
  }

  function stop() {
    enabled = false;
    paused = false;
    callListeningOnly = false;
    incomingCallActive = false;
    detachUserGestureWake();
    document.removeEventListener('visibilitychange', handleVisibilityChange);
    window.removeEventListener('pagehide', stop);
    stopVoice();
    stopCamera();
    if (handLandmarker) {
      try { handLandmarker.close(); } catch {}
      handLandmarker = null;
    }
    detectorMode = 'idle';
    removeHud();
  }

  return {
    isEnabled: () => enabled,
    isPaused: () => paused,
    isCameraEnabled: () => cameraScanEnabled,
    getStatus: () => ({ enabled, paused, cameraScanEnabled, voiceStatus, gestureStatus, detectorMode, lastCommandText }),
    start,
    stop,
    setPaused,
    setIncomingCallActive,
    setCallListeningOnly,
    togglePause,
    setCameraScanEnabled,
    setEnabled(next) {
      setVoiceGestureStoredEnabled(!!next);
      if (next) return start();
      stop();
      return Promise.resolve();
    }
  };
}

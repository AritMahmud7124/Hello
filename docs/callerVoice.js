const CALLER_VOICE_ENABLED_KEY = 'hello_caller_voice_enabled';
const CALLER_VOICE_MODE_KEY = 'hello_caller_voice_mode';

export const CALLER_VOICE_MODES = [
  { id: 'boss', label: 'Boss Mode', sample: '"Hello Boss, Alex is calling. Please pick up or ignore this call."' },
  { id: 'vip', label: 'VIP Mode', sample: '"Priority VIP alert. Alex is calling. Please pick up or ignore this call."' },
  { id: 'standard', label: 'Standard', sample: '"Incoming call from Alex. Please pick up or ignore this call."' }
];

export function normalizeCallerVoiceMode(mode) {
  const clean = String(mode || '').trim().toLowerCase();
  if (clean === 'boss' || clean === 'vip' || clean === 'standard') return clean;
  return 'boss';
}

export function isCallerVoiceStoredEnabled() {
  try {
    return localStorage.getItem(CALLER_VOICE_ENABLED_KEY) === '1';
  } catch (_) {
    return false;
  }
}

export function setCallerVoiceStoredEnabled(enabled) {
  try {
    localStorage.setItem(CALLER_VOICE_ENABLED_KEY, enabled ? '1' : '0');
  } catch (_) {}
}

export function getCallerVoiceStoredMode() {
  try {
    return normalizeCallerVoiceMode(localStorage.getItem(CALLER_VOICE_MODE_KEY));
  } catch (_) {
    return 'boss';
  }
}

export function setCallerVoiceStoredMode(mode) {
  const normalized = normalizeCallerVoiceMode(mode);
  try {
    localStorage.setItem(CALLER_VOICE_MODE_KEY, normalized);
  } catch (_) {}
  return normalized;
}

export function sanitizeCallerSpeechName(rawName) {
  let working = String(rawName || '').trim();
  if (!working) return 'Someone';

  // Remove URLs
  working = working.replace(/https?:\/\/\S+/gi, ' ');

  // Convert email handles to readable name portion
  if (/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(working)) {
    working = working.split('@')[0];
  }

  // Detect pure or mostly raw phone numbers so TTS never reads huge numbers awkwardly
  const letterCount = (working.match(/\p{L}/gu) || []).length;
  const digitCount = (working.match(/\d/g) || []).length;
  if (digitCount >= 5 && letterCount <= 1) {
    return 'Unknown Caller';
  }

  // Strip inline phone numbers or long numeric IDs while preserving spoken names
  working = working.replace(/(?:\+?\d[\d\s().-]{4,}\d|\b\d{4,}\b)/g, ' ');

  // Clean special symbols, underscores, and handle punctuation
  working = working
    .replace(/[_.#@*+~|/\\[\]{}()<>!?,;:=`"]+/g, ' ')
    .replace(/[^\p{L}\p{N}\s'-]/gu, ' ')
    .replace(/\s+/g, ' ')
    .trim()
    .slice(0, 60);

  const cleanedLetters = (working.match(/\p{L}/gu) || []).length;
  const cleanedDigits = (working.match(/\d/g) || []).length;
  if (!working || (cleanedLetters === 0 && cleanedDigits > 0)) {
    return digitCount >= 4 ? 'Unknown Caller' : 'Someone';
  }
  return working;
}

export function buildCallerAnnouncementScript(callerName, callType, mode) {
  const name = sanitizeCallerSpeechName(callerName);
  const isVideo = String(callType || '').toLowerCase() === 'video';
  const resolvedMode = normalizeCallerVoiceMode(mode);
  if (resolvedMode === 'boss') {
    return isVideo
      ? `Hello Boss, ${name} is calling on video. Please pick up or ignore this call.`
      : `Hello Boss, ${name} is calling. Please pick up or ignore this call.`;
  }
  if (resolvedMode === 'vip') {
    return isVideo
      ? `Priority VIP alert. ${name} is calling on video. Please pick up or ignore this call.`
      : `Priority VIP alert. ${name} is calling. Please pick up or ignore this call.`;
  }
  return isVideo
    ? `Incoming video call from ${name}. Please pick up or ignore this call.`
    : `Incoming call from ${name}. Please pick up or ignore this call.`;
}

export function pickNaturalSpeechVoice(voices, mode) {
  if (!Array.isArray(voices) || voices.length === 0) return null;
  const resolvedMode = normalizeCallerVoiceMode(mode);
  let best = null;
  let bestScore = -999;
  for (const voice of voices) {
    const lang = String(voice?.lang || '').toLowerCase();
    const name = String(voice?.name || '').toLowerCase();
    if (!lang.startsWith('en')) continue;
    let score = 0;
    if (voice?.localService) score += 20;
    if (name.includes('natural') || name.includes('neural') || name.includes('google') || name.includes('samantha') || name.includes('daniel') || name.includes('aria') || name.includes('jenny')) {
      score += 45;
    }
    if (lang.includes('en-us') || lang.includes('en-gb')) score += 15;
    if (resolvedMode === 'vip' && lang.includes('en-gb')) score += 8;
    if (resolvedMode === 'boss' && lang.includes('en-us')) score += 6;
    if (name.includes('espeak') || name.includes('compact')) score -= 40;
    if (score > bestScore) {
      bestScore = score;
      best = voice;
    }
  }
  return best;
}

function tuningForMode(mode) {
  const resolvedMode = normalizeCallerVoiceMode(mode);
  if (resolvedMode === 'boss') {
    return { rate: 0.92, pitch: 0.94, initialDelayMs: 450, repeatDelayMs: 3600 };
  }
  if (resolvedMode === 'vip') {
    return { rate: 0.97, pitch: 1.04, initialDelayMs: 350, repeatDelayMs: 3100 };
  }
  return { rate: 1.0, pitch: 1.0, initialDelayMs: 500, repeatDelayMs: 4000 };
}

export function createCallerVoiceController({ onDuckChange } = {}) {
  let activeCallId = null;
  let activeMode = 'boss';
  let startTimer = null;
  let repeatTimer = null;
  let spokenCount = 0;
  let stopped = true;
  let speakingNow = false;
  let sessionGen = 0;

  function setDuck(speaking) {
    speakingNow = Boolean(speaking);
    try {
      onDuckChange?.(speakingNow);
    } catch (_) {}
  }

  function clearTimers() {
    if (startTimer) {
      clearTimeout(startTimer);
      startTimer = null;
    }
    if (repeatTimer) {
      clearTimeout(repeatTimer);
      repeatTimer = null;
    }
  }

  function stop() {
    sessionGen += 1;
    stopped = true;
    activeCallId = null;
    spokenCount = 0;
    clearTimers();
    setDuck(false);
    try {
      window.speechSynthesis?.cancel?.();
    } catch (_) {}
  }

  function speakOnce(callerName, callType, mode, expectedCallId, expectedGen) {
    if (stopped || sessionGen !== expectedGen || activeCallId !== expectedCallId) return;
    if (spokenCount >= 6) return;
    const synth = typeof window !== 'undefined' ? window.speechSynthesis : null;
    const Utterance = typeof window !== 'undefined' ? window.SpeechSynthesisUtterance : null;
    if (!synth || !Utterance) return;

    spokenCount += 1;
    const text = buildCallerAnnouncementScript(callerName, callType, mode);
    let utt;
    try {
      utt = new Utterance(text);
    } catch (_) {
      setDuck(false);
      return;
    }
    const resolvedMode = normalizeCallerVoiceMode(mode);
    const tuning = tuningForMode(resolvedMode);
    const voices = (() => {
      try { return synth.getVoices?.() || []; } catch (_) { return []; }
    })();
    const voice = pickNaturalSpeechVoice(voices, resolvedMode);
    if (voice) utt.voice = voice;
    utt.lang = voice?.lang || 'en-US';
    utt.volume = 1.0;
    utt.rate = tuning.rate;
    utt.pitch = tuning.pitch;

    utt.onstart = () => {
      if (!stopped && sessionGen === expectedGen && activeCallId === expectedCallId) {
        setDuck(true);
      }
    };
    const scheduleNext = () => {
      if (sessionGen !== expectedGen) return;
      setDuck(false);
      if (stopped || activeCallId !== expectedCallId || spokenCount >= 6) return;
      repeatTimer = setTimeout(() => {
        speakOnce(callerName, callType, mode, expectedCallId, expectedGen);
      }, tuning.repeatDelayMs);
    };
    utt.onend = scheduleNext;
    utt.onerror = () => {
      if (sessionGen === expectedGen) setDuck(false);
    };

    try {
      synth.cancel();
      synth.speak(utt);
    } catch (_) {
      setDuck(false);
    }
  }

  function start({ callId, callerName, callType, mode }) {
    if (!callId) return;
    const resolvedMode = normalizeCallerVoiceMode(mode);
    if (!stopped && activeCallId === callId && activeMode === resolvedMode) {
      return;
    }
    stop();
    const currentGen = sessionGen;
    const tuning = tuningForMode(resolvedMode);
    stopped = false;
    activeCallId = callId;
    activeMode = resolvedMode;
    spokenCount = 0;

    startTimer = setTimeout(() => {
      speakOnce(callerName, callType, resolvedMode, callId, currentGen);
    }, tuning.initialDelayMs);
  }

  return {
    start,
    stop,
    isSpeaking: () => speakingNow
  };
}

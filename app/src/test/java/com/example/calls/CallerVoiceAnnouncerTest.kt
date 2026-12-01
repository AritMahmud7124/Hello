package com.example.calls

import android.speech.tts.Voice
import com.example.data.preferences.CallerVoiceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallerVoiceAnnouncerTest {

  @Test
  fun callerVoiceMode_fromValue_defaultsToBossAndMapsAllModes() {
    assertEquals(CallerVoiceMode.BOSS, CallerVoiceMode.fromValue(null))
    assertEquals(CallerVoiceMode.BOSS, CallerVoiceMode.fromValue("unknown"))
    assertEquals(CallerVoiceMode.BOSS, CallerVoiceMode.fromValue("boss"))
    assertEquals(CallerVoiceMode.VIP, CallerVoiceMode.fromValue("vip"))
    assertEquals(CallerVoiceMode.STANDARD, CallerVoiceMode.fromValue("standard"))
  }

  @Test
  fun buildCallerAnnouncementScript_formatsNaturalLinesForBossVipAndStandard() {
    assertEquals(
      "Hello Boss, Arit Mahmud is calling. Please pick up or ignore this call.",
      buildCallerAnnouncementScript("Arit_Mahmud", isVideoCall = false, CallerVoiceMode.BOSS)
    )
    assertEquals(
      "Hello Boss, Arit Mahmud is calling on video. Please pick up or ignore this call.",
      buildCallerAnnouncementScript("@Arit  Mahmud", isVideoCall = true, CallerVoiceMode.BOSS)
    )
    assertEquals(
      "Priority VIP alert. Sarah is calling. Please pick up or ignore this call.",
      buildCallerAnnouncementScript("Sarah", isVideoCall = false, CallerVoiceMode.VIP)
    )
    assertEquals(
      "Incoming video call from Someone. Please pick up or ignore this call.",
      buildCallerAnnouncementScript("   ", isVideoCall = true, CallerVoiceMode.STANDARD)
    )
  }

  @Test
  fun sanitizeCallerSpeechName_cleansPhoneNumbersEmailsAndSpecialCharacters() {
    assertEquals("Unknown Caller", sanitizeCallerSpeechName("+880 1712-345678"))
    assertEquals("Unknown Caller", sanitizeCallerSpeechName("+1 (555) 234-5678"))
    assertEquals("alex smith", sanitizeCallerSpeechName("alex_smith@gmail.com"))
    assertEquals("Sarah", sanitizeCallerSpeechName("Sarah +15551234567 🔥"))
    assertEquals("Someone", sanitizeCallerSpeechName("...___!!!"))
  }

  @Test
  fun isCallerAnnouncementEchoTranscript_blocksAnnouncementSelfEcho() {
    assertTrue(
      isCallerAnnouncementEchoTranscript(
        "Hello Boss, Alex is calling. Please pick up or ignore this call."
      )
    )
    assertTrue(isCallerAnnouncementEchoTranscript("please pick up or ignore"))
    assertFalse(isCallerAnnouncementEchoTranscript("ignore"))
    assertFalse(isCallerAnnouncementEchoTranscript("ignore this call"))
  }

  @Test
  fun voiceScoreForMode_prefersHighQualityLocalNaturalVoicesOverLegacy() {
    val neuralLocal = voiceScoreForMode(
      voiceName = "en-us-x-tpf-neural",
      language = "en",
      country = "US",
      isNetworkRequired = false,
      quality = Voice.QUALITY_HIGH,
      mode = CallerVoiceMode.BOSS
    )
    val legacyCompact = voiceScoreForMode(
      voiceName = "en-us-compact-legacy",
      language = "en",
      country = "US",
      isNetworkRequired = true,
      quality = Voice.QUALITY_LOW,
      mode = CallerVoiceMode.BOSS
    )
    val nonEnglish = voiceScoreForMode(
      voiceName = "fr-fr-x-vlf-local",
      language = "fr",
      country = "FR",
      isNetworkRequired = false,
      quality = Voice.QUALITY_HIGH,
      mode = CallerVoiceMode.BOSS
    )
    assertTrue(neuralLocal > legacyCompact)
    assertEquals(-1, nonEnglish)
  }
}

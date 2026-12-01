package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray

private val Context.helloPrefsDataStore: DataStore<Preferences> by preferencesDataStore(name = "hello_settings")

enum class ThemeMode(val value: String, val label: String) {
  SYSTEM("system", "System Default"),
  LIGHT("light", "Light Mode"),
  DARK("dark", "Dark Mode");

  companion object {
    fun fromValue(v: String?): ThemeMode = entries.firstOrNull { it.value == v } ?: SYSTEM
  }
}

enum class AppLanguage(val code: String, val label: String, val greetingWord: String) {
  EN("en", "English", "Hello"),
  ES("es", "Español", "Hola"),
  FR("fr", "Français", "Bonjour"),
  HI("hi", "हिन्दी", "नमस्ते"),
  BN("bn", "বাংলা", "হ্যালো");

  companion object {
    fun fromCode(code: String?): AppLanguage = entries.firstOrNull { it.code == code } ?: EN
  }
}

enum class CallerVoiceMode(val value: String, val label: String, val sampleLine: String) {
  BOSS("boss", "Boss Mode", "\"Hello Boss, Alex is calling. Please pick up or ignore this call.\""),
  VIP("vip", "VIP Mode", "\"Priority VIP alert. Alex is calling. Please pick up or ignore this call.\""),
  STANDARD("standard", "Standard", "\"Incoming call from Alex. Please pick up or ignore this call.\"");

  companion object {
    fun fromValue(v: String?): CallerVoiceMode = entries.firstOrNull { it.value == v } ?: BOSS
  }
}

data class AppPreferencesSnapshot(
  val themeMode: ThemeMode = ThemeMode.SYSTEM,
  val language: AppLanguage = AppLanguage.EN,
  val searchHistory: List<String> = emptyList(),
  val reelsAutoAdvance: Boolean = true,
  val reelsRegion: String = "GLOBAL",
  val incognitoHideStatus: Boolean = false,
  val incognitoPrivateViewing: Boolean = false,
  val disappearingChat24h: Boolean = false,
  val voiceGestureEnabled: Boolean = false,
  val gestureCameraEnabled: Boolean = true,
  val callerVoiceAnnouncementEnabled: Boolean = false,
  val callerVoiceMode: CallerVoiceMode = CallerVoiceMode.BOSS
) {
  val incognitoAnyActive: Boolean
    get() = incognitoHideStatus || incognitoPrivateViewing || disappearingChat24h
}

class AppPreferences(private val context: Context) {
  private val themeKey = stringPreferencesKey("theme_mode")
  private val langKey = stringPreferencesKey("app_language")
  private val searchHistoryKey = stringPreferencesKey("search_history_json")
  private val reelsAutoAdvanceKey = booleanPreferencesKey("reels_auto_advance")
  private val reelsRegionKey = stringPreferencesKey("reels_feed_region")
  private val incognitoHideStatusKey = booleanPreferencesKey("incognito_hide_status")
  private val incognitoPrivateViewingKey = booleanPreferencesKey("incognito_private_viewing")
  private val disappearingChat24hKey = booleanPreferencesKey("disappearing_chat_24h")
  private val voiceGestureEnabledKey = booleanPreferencesKey("voice_gesture_enabled")
  private val gestureCameraEnabledKey = booleanPreferencesKey("gesture_camera_enabled")
  private val callerVoiceAnnouncementEnabledKey = booleanPreferencesKey("caller_voice_announcement_enabled")
  private val callerVoiceModeKey = stringPreferencesKey("caller_voice_mode")

  val themeMode: Flow<ThemeMode> = context.helloPrefsDataStore.data.map { prefs ->
    ThemeMode.fromValue(prefs[themeKey])
  }

  val language: Flow<AppLanguage> = context.helloPrefsDataStore.data.map { prefs ->
    AppLanguage.fromCode(prefs[langKey])
  }

  val searchHistory: Flow<List<String>> = context.helloPrefsDataStore.data.map { prefs ->
    decodeHistory(prefs[searchHistoryKey])
  }

  val reelsAutoAdvance: Flow<Boolean> = context.helloPrefsDataStore.data.map { prefs ->
    prefs[reelsAutoAdvanceKey] ?: true
  }

  val reelsRegion: Flow<String> = context.helloPrefsDataStore.data.map { prefs ->
    prefs[reelsRegionKey] ?: "GLOBAL"
  }

  val incognitoHideStatus: Flow<Boolean> = context.helloPrefsDataStore.data.map { prefs ->
    prefs[incognitoHideStatusKey] ?: false
  }

  val incognitoPrivateViewing: Flow<Boolean> = context.helloPrefsDataStore.data.map { prefs ->
    prefs[incognitoPrivateViewingKey] ?: false
  }

  val disappearingChat24h: Flow<Boolean> = context.helloPrefsDataStore.data.map { prefs ->
    prefs[disappearingChat24hKey] ?: false
  }

  val voiceGestureEnabled: Flow<Boolean> = context.helloPrefsDataStore.data.map { prefs ->
    prefs[voiceGestureEnabledKey] ?: false
  }

  val gestureCameraEnabled: Flow<Boolean> = context.helloPrefsDataStore.data.map { prefs ->
    prefs[gestureCameraEnabledKey] ?: true
  }

  val callerVoiceAnnouncementEnabled: Flow<Boolean> = context.helloPrefsDataStore.data.map { prefs ->
    prefs[callerVoiceAnnouncementEnabledKey] ?: false
  }

  val callerVoiceMode: Flow<CallerVoiceMode> = context.helloPrefsDataStore.data.map { prefs ->
    CallerVoiceMode.fromValue(prefs[callerVoiceModeKey])
  }

  val incognitoAnyActive: Flow<Boolean> = context.helloPrefsDataStore.data.map { prefs ->
    (prefs[incognitoHideStatusKey] == true) ||
      (prefs[incognitoPrivateViewingKey] == true) ||
      (prefs[disappearingChat24hKey] == true)
  }

  val settingsSnapshot: Flow<AppPreferencesSnapshot> = context.helloPrefsDataStore.data
    .map { prefs -> mapSnapshot(prefs) }
    .distinctUntilChanged()

  suspend fun readInitialSnapshot(): AppPreferencesSnapshot =
    mapSnapshot(context.helloPrefsDataStore.data.first())

  private fun mapSnapshot(prefs: Preferences): AppPreferencesSnapshot =
    AppPreferencesSnapshot(
      themeMode = ThemeMode.fromValue(prefs[themeKey]),
      language = AppLanguage.fromCode(prefs[langKey]),
      searchHistory = decodeHistory(prefs[searchHistoryKey]),
      reelsAutoAdvance = prefs[reelsAutoAdvanceKey] ?: true,
      reelsRegion = prefs[reelsRegionKey] ?: "GLOBAL",
      incognitoHideStatus = prefs[incognitoHideStatusKey] ?: false,
      incognitoPrivateViewing = prefs[incognitoPrivateViewingKey] ?: false,
      disappearingChat24h = prefs[disappearingChat24hKey] ?: false,
      voiceGestureEnabled = prefs[voiceGestureEnabledKey] ?: false,
      gestureCameraEnabled = prefs[gestureCameraEnabledKey] ?: true,
      callerVoiceAnnouncementEnabled = prefs[callerVoiceAnnouncementEnabledKey] ?: false,
      callerVoiceMode = CallerVoiceMode.fromValue(prefs[callerVoiceModeKey])
    )

  suspend fun setThemeMode(mode: ThemeMode) {
    context.helloPrefsDataStore.edit { it[themeKey] = mode.value }
  }

  suspend fun setLanguage(language: AppLanguage) {
    context.helloPrefsDataStore.edit { it[langKey] = language.code }
  }

  suspend fun setReelsAutoAdvance(enabled: Boolean) {
    context.helloPrefsDataStore.edit { it[reelsAutoAdvanceKey] = enabled }
  }

  suspend fun setReelsRegion(regionCode: String) {
    context.helloPrefsDataStore.edit { it[reelsRegionKey] = regionCode.trim().uppercase().ifBlank { "GLOBAL" } }
  }

  suspend fun setIncognitoModeAll(enabled: Boolean) {
    context.helloPrefsDataStore.edit { prefs ->
      prefs[incognitoHideStatusKey] = enabled
      prefs[incognitoPrivateViewingKey] = enabled
      prefs[disappearingChat24hKey] = enabled
    }
  }

  suspend fun setIncognitoHideStatus(enabled: Boolean) {
    context.helloPrefsDataStore.edit { it[incognitoHideStatusKey] = enabled }
  }

  suspend fun setIncognitoPrivateViewing(enabled: Boolean) {
    context.helloPrefsDataStore.edit { it[incognitoPrivateViewingKey] = enabled }
  }

  suspend fun setDisappearingChat24h(enabled: Boolean) {
    context.helloPrefsDataStore.edit { it[disappearingChat24hKey] = enabled }
  }

  suspend fun setVoiceGestureEnabled(enabled: Boolean) {
    context.helloPrefsDataStore.edit { it[voiceGestureEnabledKey] = enabled }
  }

  suspend fun setGestureCameraEnabled(enabled: Boolean) {
    context.helloPrefsDataStore.edit { it[gestureCameraEnabledKey] = enabled }
  }

  suspend fun setCallerVoiceAnnouncementEnabled(enabled: Boolean) {
    context.helloPrefsDataStore.edit { it[callerVoiceAnnouncementEnabledKey] = enabled }
  }

  suspend fun setCallerVoiceMode(mode: CallerVoiceMode) {
    context.helloPrefsDataStore.edit { it[callerVoiceModeKey] = mode.value }
  }

  suspend fun addSearchHistory(query: String) {
    val clean = query.trim().take(80)
    if (clean.isBlank()) return
    context.helloPrefsDataStore.edit { prefs ->
      val current = decodeHistory(prefs[searchHistoryKey])
      val updated = (listOf(clean) + current.filterNot { it.equals(clean, ignoreCase = true) }).take(12)
      prefs[searchHistoryKey] = encodeHistory(updated)
    }
  }

  suspend fun removeSearchHistoryItem(query: String) {
    context.helloPrefsDataStore.edit { prefs ->
      val current = decodeHistory(prefs[searchHistoryKey])
      val updated = current.filterNot { it.equals(query, ignoreCase = true) }
      prefs[searchHistoryKey] = encodeHistory(updated)
    }
  }

  suspend fun clearSearchHistory() {
    context.helloPrefsDataStore.edit { prefs ->
      prefs.remove(searchHistoryKey)
    }
  }

  private fun decodeHistory(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val item = arr.optString(i).trim()
          if (item.isNotBlank()) add(item)
        }
      }
    }.getOrDefault(emptyList())
  }

  private fun encodeHistory(items: List<String>): String {
    val arr = JSONArray()
    items.forEach { arr.put(it) }
    return arr.toString()
  }
}

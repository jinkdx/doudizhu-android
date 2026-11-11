package com.example.doudizhu.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 本地设置（纯本地 DataStore，无网络）。
 * 覆盖：主题风格（写实/现代）、音效、震动、记牌器、提示。
 */
private val Context.dataStore by preferencesDataStore(name = "ddz_settings")

data class GameSettings(
    val theme: String = "CLASSIC",  // CLASSIC=传统写实, MODERN=简洁现代
    val sound: Boolean = true,
    val music: Boolean = true,      // 背景音乐独立开关
    val vibration: Boolean = true,
    val counter: Boolean = true,    // 记牌器
    val hint: Boolean = true,       // 提示出牌
    val keepScreenOn: Boolean = false // 屏幕常亮（对局时不熄屏）
)

class SettingsRepository(private val context: Context) {

    /** 暴露 applicationContext 给诊断模块使用（不持有 Activity 引用，避免内存泄漏）。 */
    val appContext: Context get() = context.applicationContext

    private object Keys {
        val THEME = stringPreferencesKey("theme")
        val SOUND = booleanPreferencesKey("sound")
        val MUSIC = booleanPreferencesKey("music")
        val VIBRATION = booleanPreferencesKey("vibration")
        val COUNTER = booleanPreferencesKey("counter")
        val HINT = booleanPreferencesKey("hint")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
    }

    val settings: Flow<GameSettings> = context.dataStore.data.map { prefs ->
        GameSettings(
            theme = prefs[Keys.THEME] ?: "CLASSIC",
            sound = prefs[Keys.SOUND] ?: true,
            music = prefs[Keys.MUSIC] ?: true,
            vibration = prefs[Keys.VIBRATION] ?: true,
            counter = prefs[Keys.COUNTER] ?: true,
            hint = prefs[Keys.HINT] ?: true,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: false
        )
    }

    suspend fun save(s: GameSettings) {
        context.dataStore.edit { prefs ->
            prefs[Keys.THEME] = s.theme
            prefs[Keys.SOUND] = s.sound
            prefs[Keys.MUSIC] = s.music
            prefs[Keys.VIBRATION] = s.vibration
            prefs[Keys.COUNTER] = s.counter
            prefs[Keys.HINT] = s.hint
            prefs[Keys.KEEP_SCREEN_ON] = s.keepScreenOn
        }
    }
}

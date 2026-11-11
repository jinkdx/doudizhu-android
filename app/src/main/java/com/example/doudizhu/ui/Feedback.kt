package com.example.doudizhu.ui

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator

/**
 * 本地反馈：音效（ToneGenerator 合成，无需音频资源）+ 震动。
 *
 * ToneGenerator 复用单个实例：部分机型上频繁创建/释放会导致初始化失败，
 * 表现为"音效不起作用"。音量提到 85、时长适当加长，保证听得见。
 */
object Feedback {
    private var toneGen: ToneGenerator? = null

    private fun generator(): ToneGenerator? {
        toneGen?.let { return it }
        return try {
            ToneGenerator(AudioManager.STREAM_MUSIC, 85).also { toneGen = it }
        } catch (_: Exception) {
            null
        }
    }

    private fun tone(enabled: Boolean, tone: Int, ms: Int) {
        if (!enabled) return
        val g = generator() ?: return
        try {
            g.startTone(tone, ms)
        } catch (_: Exception) {
        }
    }

    fun vibrate(context: Context, enabled: Boolean) {
        if (!enabled) return
        val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            v.vibrate(VibrationEffect.createOneShot(25, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(25)
        }
    }

    fun click(context: Context, enabled: Boolean) =
        tone(enabled, ToneGenerator.TONE_PROP_BEEP2, 70)

    fun deal(context: Context, enabled: Boolean) =
        tone(enabled, ToneGenerator.TONE_CDMA_PIP, 90)

    fun win(context: Context, enabled: Boolean) =
        tone(enabled, ToneGenerator.TONE_CDMA_CONFIRM, 250)

    fun lose(context: Context, enabled: Boolean) =
        tone(enabled, ToneGenerator.TONE_CDMA_ABBR_ALERT, 250)
}

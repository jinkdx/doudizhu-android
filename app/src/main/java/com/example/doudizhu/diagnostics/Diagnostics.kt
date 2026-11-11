package com.example.doudizhu.diagnostics

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 自诊断信息收集器（纯本地、不联网）。
 *
 * 能力：
 *  - [install] 安装全局崩溃处理器；
 *  - [writeReport] 把设备信息 + 游戏状态快照 + 异常堆栈 + 环形日志 写入应用私有目录的 .txt 文件；
 *  - [pendingReports] 列出历史报告（崩溃/非致命异常），供启动时提示用户；
 *  - [shareReport] 通过系统分享面板把报告文本发出去（用户自行选择邮件/微信等），不依赖任何网络。
 *
 * 游戏状态快照由对局中的 ViewModel 通过 [gameSnapshotProvider] 注册，使报告包含出事时的牌局上下文。
 */
object Diagnostics {

    private const val DIR_NAME = "diagnostics"

    /** 由 ViewModel 注册：返回当前牌局的可读快照（可能抛异常，调用方已保护）。 */
    var gameSnapshotProvider: (() -> String)? = null

    // 防止非致命异常短时间内刷屏写文件
    @Volatile private var lastNonFatalTs = 0L

    fun install(context: Context) {
        CrashHandler.install(context)
    }

    internal fun dir(context: Context): File {
        val d = File(context.filesDir, DIR_NAME)
        if (!d.exists()) d.mkdirs()
        return d
    }

    /** 历史报告，按修改时间倒序（最新在前）。 */
    fun pendingReports(context: Context): List<File> {
        val d = dir(context)
        return (d.listFiles()?.filter { it.isFile && it.length() > 0 } ?: emptyList())
            .sortedByDescending { it.lastModified() }
    }

    fun writeReport(context: Context, kind: String, ex: Throwable?, thread: Thread? = null): File {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(dir(context), "${kind}_${ts}.txt")
        file.writeText(buildReport(context, kind, ex, thread))
        DdzLog.i("Diag", "已写入报告: ${file.name}")
        return file
    }

    /** 记录一次非致命异常（被代码 catch 住但仍想留痕），带节流。 */
    fun recordNonFatal(context: Context, ex: Throwable, where: String) {
        DdzLog.e("NonFatal", "$where: ${ex.message}", ex)
        val now = System.currentTimeMillis()
        if (now - lastNonFatalTs < 30_000) return
        lastNonFatalTs = now
        try {
            writeReport(context, "nonfatal", ex, Thread.currentThread())
        } catch (ignored: Throwable) {
            // swallow
        }
    }

    @Suppress("DEPRECATION")
    fun buildReport(context: Context, kind: String, ex: Throwable?, thread: Thread? = null): String {
        val sb = StringBuilder()
        sb.appendLine("==== 单机斗地主 自诊断报告 ====")
        sb.appendLine("类型: $kind")
        sb.appendLine("时间: ${Date()}")
        sb.appendLine()
        sb.appendLine("---- 设备信息 ----")
        sb.appendLine(deviceInfo(context))
        sb.appendLine()
        sb.appendLine("---- 游戏状态快照 ----")
        try {
            sb.appendLine(gameSnapshotProvider?.invoke() ?: "(未注册快照)")
        } catch (t: Throwable) {
            sb.appendLine("(快照生成失败: ${t.message})")
        }
        sb.appendLine()
        if (ex != null) {
            sb.appendLine("---- 异常 ----")
            sb.appendLine("线程: ${thread?.name ?: "?"} (id=${thread?.id})")
            sb.appendLine(ex.stackTraceToString())
        }
        sb.appendLine()
        sb.appendLine("---- 近期日志 (最多 ${600} 行) ----")
        sb.appendLine(DdzLog.snapshot())
        return sb.toString()
    }

    @Suppress("DEPRECATION")
    fun deviceInfo(context: Context): String = buildString {
        val pi = try {
            context.packageManager.getPackageInfo(context.packageName, 0)
        } catch (t: Throwable) {
            null
        }
        appendLine("应用: ${context.packageName} / v${pi?.versionName} (code=${pi?.versionCode})")
        appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("型号: ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("设备: ${Build.DEVICE} / 产品: ${Build.PRODUCT} / 硬件: ${Build.HARDWARE}")
        appendLine("CPU_ABI: ${Build.SUPPORTED_ABIS?.joinToString()}")
        appendLine("品牌: ${Build.BRAND}")
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / 1048576L
        appendLine("内存: 已用≈${usedMb}MB / 最大${rt.maxMemory() / 1048576L}MB")
        appendLine("可用存储: ${context.filesDir.freeSpace / 1048576L}MB")
        appendLine("Locale: ${Locale.getDefault()}")
    }

    /** 通过系统分享面板发送诊断文本（不联网，由用户选择目标）。 */
    fun shareReport(context: Context, text: String, title: String = "单机斗地主诊断信息") {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TITLE, title)
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(intent, "发送诊断信息")
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }
}

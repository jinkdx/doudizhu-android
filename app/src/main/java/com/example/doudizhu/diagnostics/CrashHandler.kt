package com.example.doudizhu.diagnostics

import android.os.Process
import java.io.File

/**
 * 全局未捕获异常处理器。
 *
 * 作用：在 App 因任何未捕获异常崩溃时，先落盘一份诊断报告（设备信息 + 游戏快照 + 堆栈 + 近期日志），
 * 再把异常交给系统默认处理器（通常终止进程）。下次启动时 [Diagnostics] 会检出该报告并提示用户分享。
 *
 * 绝不联网、绝不弹第三方广告；仅写应用私有目录文件。
 */
class CrashHandler private constructor(
    private val context: android.content.Context
) : Thread.UncaughtExceptionHandler {

    private val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()

    override fun uncaughtException(thread: Thread, ex: Throwable) {
        // 即使诊断自身出错也不能影响系统默认的崩溃处理
        try {
            DdzLog.e("Crash", "uncaught exception on ${thread.name}", ex)
            Diagnostics.writeReport(context, "crash", ex, thread)
        } catch (ignored: Throwable) {
            // swallow
        }
        if (defaultHandler != null) {
            defaultHandler.uncaughtException(thread, ex)
        } else {
            Process.killProcess(Process.myPid())
            System.exit(10)
        }
    }

    companion object {
        fun install(context: android.content.Context) {
            val handler = CrashHandler(context.applicationContext)
            Thread.setDefaultUncaughtExceptionHandler(handler)
            DdzLog.i("Crash", "全局崩溃处理器已安装")
        }
    }
}

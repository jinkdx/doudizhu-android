package com.example.doudizhu

import android.app.Application
import com.example.doudizhu.diagnostics.Diagnostics

/**
 * 应用入口：尽早安装全局崩溃/异常诊断处理器（在任意界面与协程启动前生效）。
 */
class DoudizhuApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Diagnostics.install(this)
    }
}

package com.example.doudizhu.diagnostics

import android.util.Log
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * 轻量、线程安全的环形日志缓冲，用于崩溃/异常时附带上下文。
 *
 * 设计原则（保持单机纯净）：
 *  - 仅驻留内存，不写外部文件、不联网；
 *  - 上限 [CAPACITY] 行，超出自动淘汰最旧记录；
 *  - 崩溃时由 [Diagnostics] 把缓冲区内容写入报告文件，便于排查。
 */
object DdzLog {
    private const val CAPACITY = 600
    private val lock = Any()
    private val buffer = ArrayDeque<String>(CAPACITY)
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun v(tag: String, msg: String) = write("V", tag, msg)
    fun d(tag: String, msg: String) = write("D", tag, msg)
    fun i(tag: String, msg: String) = write("I", tag, msg)
    fun w(tag: String, msg: String) = write("W", tag, msg)
    fun e(tag: String, msg: String, t: Throwable? = null) {
        write("E", tag, msg)
        t?.let { write("E", tag, Log.getStackTraceString(it)) }
    }

    private fun write(level: String, tag: String, msg: String) {
        val line = "${fmt.format(Date())} $level/$tag: $msg"
        synchronized(lock) {
            if (buffer.size >= CAPACITY) buffer.removeFirst()
            buffer.addLast(line)
        }
    }

    /** 返回当前缓冲区的全部日志（旧→新），供诊断报告使用。 */
    fun snapshot(): String = synchronized(lock) { buffer.joinToString("\n") }

    fun clear() = synchronized(lock) { buffer.clear() }
}

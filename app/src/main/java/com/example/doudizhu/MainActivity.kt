package com.example.doudizhu

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.doudizhu.audio.AudioEngine
import com.example.doudizhu.data.GameSettings
import com.example.doudizhu.data.SettingsRepository
import com.example.doudizhu.diagnostics.Diagnostics
import com.example.doudizhu.ui.GameScreen
import com.example.doudizhu.ui.GameViewModel
import com.example.doudizhu.ui.GameViewModelFactory
import com.example.doudizhu.ui.theme.DdzTheme
import com.example.doudizhu.ui.theme.ThemeStyle
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {
    private val repo by lazy { SettingsRepository(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android 16：强制边到边（edge-to-edge）
        enableEdgeToEdge()
        setContent {
            val settings by repo.settings.collectAsState(initial = GameSettings())
            App(repo, settings, this)
        }
    }
}

@Composable
fun App(repo: SettingsRepository, settings: GameSettings, context: Context) {
    val style = if (settings.theme == "MODERN") ThemeStyle.MODERN else ThemeStyle.CLASSIC
    val scope = rememberCoroutineScope()
    val vm: GameViewModel = viewModel(factory = GameViewModelFactory(repo))

    var showExitConfirm by remember { mutableStateOf(false) }
    var pendingReports by remember { mutableStateOf(emptyList<File>()) }
    var viewingReport by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(Unit) {
        pendingReports = Diagnostics.pendingReports(context)
    }

    // 初始化音频引擎（预加载全部音效/语音），并用当前设置同步开关。
    // 合并到同一 effect：确保 init（设置 appContext）先于 startBgm，避免首启 BGM 不响。
    val appCtx = (context.applicationContext ?: context)
    LaunchedEffect(Unit) {
        AudioEngine.init(appCtx)
        AudioEngine.setSoundEnabled(settings.sound)
        AudioEngine.setMusicEnabled(settings.music)
    }
    LaunchedEffect(settings.sound) { AudioEngine.setSoundEnabled(settings.sound) }
    LaunchedEffect(settings.music) { AudioEngine.setMusicEnabled(settings.music) }

    // 切后台暂停 BGM，回前台恢复，避免音乐在后台继续播放
    DisposableEffect(Unit) {
        val owner = context as? androidx.lifecycle.LifecycleOwner
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> AudioEngine.pauseBgm()
                Lifecycle.Event.ON_RESUME -> AudioEngine.resumeBgm()
                else -> {}
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }

    // 屏幕常亮：根据设置对窗口添加/移除 FLAG_KEEP_SCREEN_ON（与全屏/隐藏状态栏互不干扰）。
    LaunchedEffect(settings.keepScreenOn) {
        val act = context as? Activity
        act?.window?.let { w ->
            if (settings.keepScreenOn) {
                w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    // 进入应用即横屏：直接进牌桌（默认经典 / 普通）
    DisposableEffect(Unit) {
        val act = context as? Activity
        act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            act?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    DdzTheme(style) {
        // Android 16：预测返回（predictive back）
        BackHandler { showExitConfirm = true }

        GameScreen(
            vm = vm,
            settings = settings,
            onExit = { showExitConfirm = true },
            onSettingChange = { s -> scope.launch { repo.save(s) } },
            onExportDiagnostics = {
                val report = Diagnostics.buildReport(context, "manual", ex = null)
                Diagnostics.shareReport(context, report)
            },
            context = context
        )

        // 退出确认
        if (showExitConfirm) {
            AlertDialog(
                onDismissRequest = { showExitConfirm = false },
                title = { Text("退出游戏") },
                text = { Text("确定要退出单机斗地主吗？") },
                confirmButton = {
                    TextButton(onClick = { (context as? Activity)?.finish() }) { Text("退出") }
                },
                dismissButton = {
                    TextButton(onClick = { showExitConfirm = false }) { Text("继续玩") }
                }
            )
        }

        // 历史崩溃/异常报告提示
        if (pendingReports.isNotEmpty() && viewingReport == null) {
            val file = pendingReports.first()
            AlertDialog(
                onDismissRequest = { pendingReports = pendingReports.drop(1) },
                confirmButton = {
                    TextButton(onClick = { viewingReport = file.name to file.readText() }) { Text("查看") }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = {
                            Diagnostics.shareReport(context, file.readText(), "崩溃诊断: ${file.name}")
                        }) { Text("分享") }
                        TextButton(onClick = {
                            file.delete(); pendingReports = pendingReports.filter { it != file }
                        }) { Text("删除") }
                        TextButton(onClick = { pendingReports = pendingReports.drop(1) }) { Text("忽略") }
                    }
                },
                title = { Text("检测到历史诊断报告") },
                text = {
                    Text(
                        "上次运行生成了报告：${file.name}\n" +
                            "可在查看后通过系统分享发送，便于排查。仅本地文件，不上传任何服务器。"
                    )
                }
            )
        }

        // 报告详情查看（可滚动）
        if (viewingReport != null) {
            val (name, content) = viewingReport!!
            AlertDialog(
                onDismissRequest = { viewingReport = null },
                confirmButton = { TextButton(onClick = { viewingReport = null }) { Text("关闭") } },
                title = { Text(name, style = MaterialTheme.typography.titleSmall) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(content, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    }
                }
            )
        }
    }
}

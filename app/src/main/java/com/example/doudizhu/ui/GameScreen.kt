package com.example.doudizhu.ui

import com.example.doudizhu.audio.AudioEngine
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.app.Activity
import android.content.res.Configuration
import android.os.Build
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import com.example.doudizhu.BuildConfig
import com.example.doudizhu.data.GameSettings
import com.example.doudizhu.domain.*
import com.example.doudizhu.ui.components.CardBack
import com.example.doudizhu.ui.components.CardView
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 牌桌文字统一为深色，保证浅色背景上清晰可读。 */
private val TABLE_TEXT = Color(0xFF12372A)
private val TABLE_SUBTEXT = Color(0xFF2F6B47)
private val LANDLORD_RED = Color(0xFFD23232)

/** 结算表格的一行：玩家名 / 本局得分 / 总分 / 是否地主。 */
private data class ScoreRow(
    val name: String,
    val round: Int,
    val total: Int,
    val isLandlord: Boolean
)

// 头像符号：地主皇冠 / 农民麦穗；记牌器按钮
private const val ICON_LANDLORD = "\uD83D\uDC51"
private const val ICON_FARMER = "\uD83C\uDF3E"
private const val ICON_COUNTER = "\uD83C\uDCCF"

/**
 * 牌桌对战界面（参考欢乐斗地主布局）：
 *
 *  - **真全屏**：进入牌局隐藏状态栏，牌桌铺满整屏；
 *  - 左上角：退出 / 记牌器 / 倍数 / 设置；**右上角显示时间**；
 *  - **谁出牌就显示在谁那边**（左上=上家、右上=下家、下方=我），
 *    因此不需要再写"XX 出牌"文字，看位置即可分辨；
 *  - **记牌器 + 底牌同一行**（底牌跟在记牌器后面），点「记牌器」展开/收起；
 *  - 上家左上、下家右上（逆时针），出牌按钮居中于手牌上方，手牌大横排贴底。
 */
@Composable
fun GameScreen(
    vm: GameViewModel,
    settings: GameSettings,
    onExit: () -> Unit,
    onSettingChange: (GameSettings) -> Unit,
    onExportDiagnostics: () -> Unit,
    context: android.content.Context
) {
    val state by vm.state.collectAsState()
    // names[0]=你；names[1]=下家(右上)；names[2]=上家(左上)
    val names = listOf("你", state.aiNames.getOrElse(0) { "电脑甲" }, state.aiNames.getOrElse(1) { "电脑乙" })
    val humanTurn = state.current == 0 && state.winner == null &&
            (state.phase == Phase.PLAY || state.phase == Phase.BID)
    var showSettings by remember { mutableStateOf(false) }
    var counterOpen by remember { mutableStateOf(false) }
    // 玩法 / 难度 / 残局关卡：默认「经典 · 普通」，统一在齿轮设置里调整
    var mode by remember { mutableStateOf(GameMode.CLASSIC) }
    var difficulty by remember { mutableStateOf(Difficulty.NORMAL) }
    var preset by remember { mutableIntStateOf(0) }
    // 结算：先亮对手剩余的牌，稍作停顿再弹积分对话框
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(state.phase) {
        if (state.phase == Phase.OVER) {
            delay(2200)
            showResult = true
            // 结算音效：胜利奏喜庆锣鼓并播"合作愉快"，失败奏低沉二胡
            if (state.humanWon) {
                AudioEngine.onWin()
                AudioEngine.onCooperate()
            } else {
                AudioEngine.onLose()
            }
        } else {
            showResult = false
        }
    }

    // 叫完地主：底牌在桌面正中央短暂居中展示，让玩家看清底盘
    var showBottomReveal by remember { mutableStateOf(false) }
    var prevPhase by remember { mutableStateOf<Phase?>(null) }
    LaunchedEffect(state.phase, state.landlord) {
        if (prevPhase == Phase.BID && state.phase == Phase.PLAY && state.landlord != null) {
            showBottomReveal = true
            delay(1800)
            showBottomReveal = false
        }
        prevPhase = state.phase
    }

    // 真全屏：进入牌局隐藏状态栏（及导航栏），退出时恢复。
    // 使用 BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE：下拉通知栏后状态栏会短暂出现并自动隐藏，
    // 不会像默认行为那样永久停留。
    fun hideSystemBars(window: android.view.Window?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val controller = window?.insetsController
            controller?.systemBarsBehavior =
                WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
        } else {
            @Suppress("DEPRECATION")
            window?.setFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN
            )
        }
    }
    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        hideSystemBars(window)
        onDispose {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window?.insetsController?.show(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            } else {
                @Suppress("DEPRECATION")
                window?.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            }
        }
    }
    // 任一弹窗（结算 / 设置 / 歧义选择）关闭后，重新隐藏系统栏，避免其残留显示。
    LaunchedEffect(showResult, showSettings, state.pendingAmbiguous.isEmpty()) {
        if (!showResult && !showSettings && state.pendingAmbiguous.isEmpty()) {
            hideSystemBars((context as? Activity)?.window)
        }
    }

    // 右上角时间
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(20_000)
        }
    }
    val timeText = remember(now) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(now))
    }

    // 牌桌背景：浅色系——传统写实为浅绿径向渐变，简洁现代为浅蓝竖向渐变
    val isClassic = settings.theme != "MODERN"
    val tableBrush = if (isClassic) {
        Brush.radialGradient(
            colors = listOf(Color(0xFFEAF6EE), Color(0xFFBFE0C8)),
            center = Offset(0.5f, 0.35f),
            radius = 1100f
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(Color(0xFFEAF1FB), Color(0xFFC6D6EF))
        )
    }
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    // 设置抽屉：从左侧滑出，字体更饱满、分区卡片带质感
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    LaunchedEffect(showSettings) {
        if (showSettings) drawerState.open() else drawerState.close()
    }
    LaunchedEffect(drawerState.currentValue) {
        if (drawerState.currentValue == DrawerValue.Closed) showSettings = false
    }
    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = true,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = Color.White,
                modifier = Modifier.widthIn(max = 340.dp)
            ) {
                CompositionLocalProvider(
                    LocalTextStyle provides TextStyle(fontWeight = FontWeight.Medium)
                ) {
                    SettingsDrawerContent(
                        settings = settings,
                        mode = mode,
                        difficulty = difficulty,
                        preset = preset,
                        inGame = state.phase != Phase.DEAL,
                        onModeChange = { mode = it },
                        onDifficultyChange = { difficulty = it },
                        onPresetChange = { preset = it },
                        onSettingChange = onSettingChange,
                        onExportDiagnostics = onExportDiagnostics,
                        onApplyRestart = {
                            vm.startGame(mode, difficulty, preset)
                            showSettings = false
                        },
                        onDismiss = { showSettings = false }
                    )
                }
            }
        }
    ) {
    Scaffold(containerColor = Color.Transparent) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .background(tableBrush)
                .padding(padding)
        ) {
            // ---- 左上角工具行：退出 / 记牌器 / 倍数 / 设置 ----
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 4.dp, top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(onClick = onExit) {
                    Text("←", fontSize = 18.sp, color = TABLE_TEXT)
                }
                if (settings.counter) {
                    // 记牌器开关按钮：点击展开/收起记牌器与底牌
                    Surface(
                        onClick = { counterOpen = !counterOpen },
                        shape = RoundedCornerShape(14.dp),
                        color = if (counterOpen) MaterialTheme.colorScheme.primary.copy(alpha = 0.9f)
                        else Color.White.copy(alpha = 0.65f)
                    ) {
                        Text(
                            "$ICON_COUNTER 记牌器",
                            fontSize = 11.sp,
                            color = if (counterOpen) Color.White else TABLE_TEXT,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                }
                Text(
                    "倍数 x${state.multiplier}",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = TABLE_TEXT,
                    modifier = Modifier.padding(start = 4.dp)
                )
                IconButton(onClick = { showSettings = true }) {
                    Icon(Icons.Filled.Settings, contentDescription = "对局设置", tint = TABLE_TEXT)
                }
            }

            // ---- 右上角：时间 ----
            Text(
                timeText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = TABLE_TEXT,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 12.dp, top = 10.dp)
            )

            // ---- 上家(左上) / 下家(右上) ----
            OpponentPanel(
                state, index = 2, name = names[2], active = state.current == 2,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 10.dp, top = 44.dp)
            )
            OpponentPanel(
                state, index = 1, name = names[1], active = state.current == 1,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 10.dp, top = 44.dp)
            )

            // ---- 记牌器 + 底牌：同一行（底牌跟在记牌器后面），可折叠 ----
            if (settings.counter && counterOpen) {
                Row(
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 36.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (state.laiziRank != null) {
                        val laiLabel = when (state.laiziRank) {
                            11 -> "J"; 12 -> "Q"; 13 -> "K"; 14 -> "A"; 15 -> "2"
                            else -> state.laiziRank.toString()
                        }
                        Text(
                            "癞子：$laiLabel",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF7C3AED)
                        )
                    }
                    CounterBar(
                        initial = state.initialCards,
                        played = state.playedCards,
                        hand = state.humanHand,
                        laiziRank = state.laiziRank
                    )
                    if (state.landlord != null && state.bottomCards.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                "底牌",
                                fontSize = 9.sp,
                                color = TABLE_SUBTEXT,
                                modifier = Modifier.padding(end = 2.dp)
                            )
                            state.bottomCards.forEach { c ->
                                CardView(card = c, width = 18.dp, height = 25.dp)
                            }
                        }
                    }
                }
            }

            // ---- 谁出牌就显示在谁那边（不再写"XX 出牌"） ----
            val played = state.lastPlayCards
            if (played.isNotEmpty()) {
                when (state.lastPlayBy) {
                    2 -> PlayedCards( // 上家：左上
                        played,
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 16.dp, top = 148.dp)
                    )
                    1 -> PlayedCards( // 下家：右上
                        played,
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(end = 16.dp, top = 148.dp)
                    )
                    0 -> PlayedCards( // 我：手牌上方
                        played,
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = if (isLandscape) 134.dp else 148.dp)
                    )
                }
            }

            // ---- 结算亮牌：对手没出完的牌，牌多时自动换行（FlowRow），避免一排看不清 ----
            if (state.phase == Phase.OVER) {
                state.revealHands.getOrNull(0)?.takeIf { it.isNotEmpty() }?.let {
                    RevealHand(
                        it,
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(end = 12.dp, top = 150.dp)
                    )
                }
                state.revealHands.getOrNull(1)?.takeIf { it.isNotEmpty() }?.let {
                    RevealHand(
                        it,
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 12.dp, top = 150.dp)
                    )
                }
            }

            // ---- 叫完地主：底牌居中短暂展示，让玩家看清底盘 ----
            if (showBottomReveal && state.bottomCards.isNotEmpty()) {
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = 0.92f))
                        .padding(16.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("底牌", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = TABLE_TEXT)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.bottomCards.forEach { c ->
                                CardView(card = c, width = 52.dp, height = 74.dp)
                            }
                        }
                    }
                }
            }

            // ---- 操作按钮：手牌上方居中（不出 / 提示 / 出牌 / 重发） ----
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (isLandscape) 84.dp else 94.dp)
            ) {
                ControlBar(
                    state = state,
                    humanTurn = humanTurn,
                    hintEnabled = settings.hint,
                    onPlay = { vm.humanPlay() },
                    onPass = { vm.humanPass() },
                    onHint = { vm.hint() },
                    onBid = { vm.humanBid(it) },
                    onRedeal = { vm.continueGame() }
                )
            }

            // ---- 我的资料：左下角（先绘制，使手牌覆盖其上，避免遮挡手牌） ----
            MyProfile(
                state,
                active = state.current == 0,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 8.dp, bottom = 4.dp)
            )

            // ---- 手牌：底部居中（支持滑动连续选牌，绘制在资料卡之上） ----
            HandStrip(
                hand = state.humanHand,
                selection = state.selection,
                isLandscape = isLandscape,
                onToggle = { c -> vm.toggle(c) },
                onSound = { Feedback.click(context, settings.sound) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 2.dp)
            )

            // ---- 未开始：显示「准备」按钮，点击后才发牌 ----
            if (state.phase == Phase.DEAL) {
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.45f))
                        .padding(horizontal = 24.dp, vertical = 16.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "${modeLabel(mode)} · ${diffLabel(difficulty)}",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = TABLE_TEXT
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = { vm.startGame(mode, difficulty, preset) },
                            modifier = Modifier
                                .height(52.dp)
                                .defaultMinSize(minWidth = 150.dp)
                        ) {
                            Text("准备", fontSize = 20.sp)
                        }
                    }
                }
            }

            // ---- 结算（亮牌停顿后弹出积分统计） ----
            if (state.phase == Phase.OVER && showResult) {
                val won = state.humanWon
                // 真人是农民且由队友走完时，额外说明一句，避免"我没出完怎么算赢"的困惑
                val teammateFinished = state.landlord != null && state.landlord != 0 &&
                        state.winner != null && state.winner != 0 && won
                AlertDialog(
                    onDismissRequest = {},
                    // 半透明：避免遮挡桌面亮出的牌（透明度比之前再加大一点）
                    containerColor = Color.White.copy(alpha = 0.68f),
                    title = {
                        Text(
                            if (won) "胜利" else "失败",
                            fontWeight = FontWeight.Bold,
                            color = if (won) LANDLORD_RED else TABLE_SUBTEXT
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            // 本局结果（地主/农民胜、倍数）
                            Text(state.resultText, fontSize = 12.sp, color = TABLE_SUBTEXT)
                            if (teammateFinished) {
                                Text(
                                    "队友 ${names[state.winner!!]} 先出完，农民阵营获胜（你同样计分）",
                                    fontSize = 12.sp, color = LANDLORD_RED
                                )
                            }
                            // 无边框表格：每位玩家一行（玩家 | 本局得分 | 总分）
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "玩家", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = TABLE_TEXT,
                                    modifier = Modifier.weight(1.4f)
                                )
                                Text(
                                    "本局", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = TABLE_TEXT,
                                    modifier = Modifier.weight(1f), textAlign = TextAlign.End
                                )
                                Text(
                                    "总分", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = TABLE_TEXT,
                                    modifier = Modifier.weight(1f), textAlign = TextAlign.End
                                )
                            }
                            HorizontalDivider(color = TABLE_SUBTEXT.copy(alpha = 0.25f))
                            val rows = listOf(
                                ScoreRow(names[0], state.roundScores.getOrElse(0) { 0 }, state.scores.getOrElse(0) { 0 }, state.landlord == 0),
                                ScoreRow(names[1], state.roundScores.getOrElse(1) { 0 }, state.scores.getOrElse(1) { 0 }, state.landlord == 1),
                                ScoreRow(names[2], state.roundScores.getOrElse(2) { 0 }, state.scores.getOrElse(2) { 0 }, state.landlord == 2)
                            )
                            rows.forEach { (nm, r, t, isL) ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(Modifier.weight(1.4f), verticalAlignment = Alignment.CenterVertically) {
                                        if (isL) Text(ICON_LANDLORD, fontSize = 14.sp, modifier = Modifier.padding(end = 3.dp))
                                        Text(
                                            nm, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                                            color = if (isL) LANDLORD_RED else TABLE_TEXT
                                        )
                                    }
                                    Text(
                                        if (r >= 0) "+$r" else "$r",
                                        fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                        color = if (r >= 0) LANDLORD_RED else TABLE_SUBTEXT,
                                        modifier = Modifier.weight(1f), textAlign = TextAlign.End
                                    )
                                    Text(
                                        "$t", fontSize = 14.sp, color = TABLE_TEXT,
                                        modifier = Modifier.weight(1f), textAlign = TextAlign.End
                                    )
                                }
                            }
                        }
                    },
                    confirmButton = {
                        Button(onClick = {
                            // 玩法/难度改过则开新局，否则沿用当前局（保留累计比分）
                            if (state.mode != mode || state.difficulty != difficulty) {
                                vm.startGame(mode, difficulty, preset)
                            } else {
                                vm.continueGame()
                            }
                        }) { Text("再来一局") }
                    },
                    dismissButton = { OutlinedButton(onClick = onExit) { Text("退出") } }
                )
            }

            // ---- 歧义选择：所选牌有多种合法解释时，让玩家指定（如三带一 vs 炸弹） ----
            if (state.pendingAmbiguous.isNotEmpty()) {
                AmbiguityDialog(
                    options = state.pendingAmbiguous,
                    onChoose = { vm.resolveAmbiguous(it) },
                    onDismiss = { vm.cancelAmbiguous() }
                )
            }

            // ---- 对局内设置已改为左侧滑出抽屉（见下方 ModalNavigationDrawer） ----
        }
    }
    }
}

/** 打出的牌（显示在出牌者那一侧，不带文字说明；牌与牌几乎贴合，带淡入）。 */
@Composable
private fun PlayedCards(cards: List<Card>, modifier: Modifier = Modifier) {
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(cards) { appeared = true }
    val alpha by animateFloatAsState(if (appeared) 1f else 0.15f, label = "playedFade")
    LazyRow(
        modifier = modifier
            .height(46.dp)
            .graphicsLayer { this.alpha = alpha },
        horizontalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        items(cards) { c ->
            CardView(card = c, width = 30.dp, height = 44.dp)
        }
    }
}

/**
 * 结算亮牌专用：对手剩余手牌。
 * 用 [FlowRow] 自动换行（宽度受限到 300dp），牌多（如 17 张）时分成 2 行显示，
 * 不再挤成一排导致看不清；牌少时自然单行。仅在 Phase.OVER 时渲染。
 */
@Composable
private fun RevealHand(cards: List<Card>, modifier: Modifier = Modifier) {
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(cards) { appeared = true }
    val alpha by animateFloatAsState(if (appeared) 1f else 0.15f, label = "revealFade")
    FlowRow(
        modifier = modifier
            .widthIn(max = 300.dp)
            .graphicsLayer { this.alpha = alpha },
        horizontalArrangement = Arrangement.spacedBy(1.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        cards.forEach { c ->
            CardView(card = c, width = 30.dp, height = 42.dp)
        }
    }
}

/**
 * 歧义选择弹窗：所选牌在当前局面下有 ≥2 种合法解释（如 3 真 + 1 癞：三带一 / 软炸），
 * 列出每种解释的中文描述与小牌预览，由玩家点选指定；取消则不出。
 */
@Composable
private fun AmbiguityDialog(
    options: List<CardPattern>,
    onChoose: (CardPattern) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择出牌方式") },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    "这组牌有多种合法出法，请选择：",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                options.forEach { p ->
                    Surface(
                        onClick = { onChoose(p) },
                        shape = RoundedCornerShape(8.dp),
                        color = Color.White.copy(alpha = 0.6f),
                        border = BorderStroke(1.dp, TABLE_SUBTEXT.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                p.describe(),
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = TABLE_TEXT,
                                modifier = Modifier.width(86.dp)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                                p.cards.forEach { c ->
                                    CardView(card = c, width = 22.dp, height = 32.dp)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/**
 * 手牌条：支持**手指滑动连续选牌**。
 *
 * 按下第一张牌决定本次手势是"起牌"还是"落牌"，
 * 之后手指划过的牌按同一模式连续切换。单击同样有效。
 */
@Composable
private fun HandStrip(
    hand: List<Card>,
    selection: Set<Card>,
    isLandscape: Boolean,
    onToggle: (Card) -> Unit,
    onSound: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currentHand by rememberUpdatedState(hand)
    val currentSel by rememberUpdatedState(selection)

    // 稍微紧凑：轻微重叠（只压住牌边缘，牌面点数花色仍完整可读），
    // 保证地主 20 张也能整排显示、无需滑动
    val cardW = 40.dp
    val cardH = if (isLandscape) 64.dp else 62.dp
    val spacing = if (isLandscape) (-12).dp else (-18).dp
    val step = cardW + spacing
    val pad = 4.dp
    val density = LocalDensity.current
    val cardWpx = with(density) { cardW.toPx() }
    val stepPx = with(density) { step.toPx() }
    val padPx = with(density) { pad.toPx() }
    val height = if (isLandscape) 72.dp else 76.dp
    val listState = rememberLazyListState()

    fun applySelect(card: Card, wantSelect: Boolean): Boolean {
        val has = currentSel.contains(card)
        return if (wantSelect && !has) {
            onToggle(card); true
        } else if (!wantSelect && has) {
            onToggle(card); true
        } else false
    }

    /** 命中第几张牌：把横向滚动偏移计入，滚动后点/滑也不会选错。 */
    fun idxAt(x: Float): Int {
        val n = currentHand.size
        if (n <= 0) return -1
        val scroll = listState.firstVisibleItemScrollOffset.toFloat()
        val rel = x + scroll - padPx
        if (rel < 0f) return -1
        for (i in n - 1 downTo 0) {
            val left = i * stepPx
            if (rel >= left && rel <= left + cardWpx) return i
        }
        return -1
    }

    Box(
        modifier = modifier
            .height(height)
            .pointerInput(cardWpx, stepPx, padPx) {
                awaitPointerEventScope {
                    while (true) {
                        // 等待一次按下（手写检测，避免依赖 awaitFirstDown）
                        val down = awaitPointerEvent()
                            .changes
                            .firstOrNull { it.changedToDownIgnoreConsumed() }
                            ?: continue
                        down.consume()
                        val startIdx = idxAt(down.position.x)
                        if (startIdx < 0) continue
                        val wantSelect = !currentSel.contains(currentHand[startIdx])
                        if (applySelect(currentHand[startIdx], wantSelect)) onSound()
                        var lastIdx = startIdx
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: break
                            if (change.changedToUpIgnoreConsumed()) break
                            val idx = idxAt(change.position.x)
                            if (idx >= 0 && idx != lastIdx) {
                                applySelect(currentHand[idx], wantSelect)
                                lastIdx = idx
                            }
                            change.consume()
                        }
                    }
                }
            }
    ) {
        LazyRow(
            state = listState,
            contentPadding = PaddingValues(pad),
            horizontalArrangement = Arrangement.spacedBy(spacing),
            modifier = Modifier.height(height)
        ) {
            items(hand) { c ->
                CardView(
                    card = c,
                    width = cardW,
                    height = cardH,
                    selected = selection.contains(c),
                    enabled = false // 点击/滑动统一由外层手势处理，避免一次操作触发两次
                )
            }
        }
    }
}

/** 根据横坐标算出落在第几张牌上（重叠时取最上层，即索引最大的那张）。 */
private fun indexAt(x: Float, count: Int, cardW: Float, step: Float, pad: Float): Int {
    if (count <= 0) return -1
    for (i in count - 1 downTo 0) {
        val left = pad + i * step
        if (x >= left && x <= left + cardW) return i
    }
    return -1
}

/** 身份头像：地主皇冠、农民麦穗。 */
@Composable
private fun RoleAvatar(isLandlord: Boolean, active: Boolean, size: Dp = 32.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(if (isLandlord) LANDLORD_RED else Color(0xFF2E7D32))
            .border(
                if (active) 2.dp else 1.dp,
                if (active) MaterialTheme.colorScheme.secondary else Color.White.copy(alpha = 0.6f),
                CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (isLandlord) ICON_LANDLORD else ICON_FARMER,
            fontSize = 16.sp
        )
    }
}

@Composable
private fun OpponentPanel(
    state: GameUiState,
    index: Int,
    name: String,
    active: Boolean,
    modifier: Modifier = Modifier
) {
    val isLandlord = state.landlord == index
    val left = state.handCounts.getOrElse(index) { 0 }
    val score = state.scores.getOrElse(index) { 0 }
    val act = state.actions[index]
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .border(
                if (active) 2.dp else 0.dp,
                if (active) MaterialTheme.colorScheme.secondary else Color.Transparent,
                RoundedCornerShape(8.dp)
            )
            .background(Color.White.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
            .padding(horizontal = 6.dp, vertical = 3.dp)
            .widthIn(min = 92.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.height(28.dp)
        ) {
            RoleAvatar(isLandlord = isLandlord, active = active, size = 28.dp)
            Spacer(Modifier.width(4.dp))
            Column {
                Text(name, fontWeight = FontWeight.Bold, fontSize = 11.sp, color = TABLE_TEXT)
                Text(
                    if (isLandlord) "地主" else "农民",
                    fontSize = 9.sp,
                    color = if (isLandlord) LANDLORD_RED else TABLE_SUBTEXT
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy((-10).dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.height(20.dp)
        ) {
            repeat(left.coerceAtMost(13)) { CardBack(size = 14.dp) }
        }
        // 轮到谁出牌由面板边框高亮表示，不再加文字提示
        Text(
            buildString {
                append("剩").append(left).append(" · ").append(score).append("分")
                if (act != null) append(" · ").append(act)
            },
            fontSize = 10.sp,
            color = TABLE_SUBTEXT
        )
    }
}

/** 左下角：我的资料（紧凑小框：头像 / 称呼 / 身份 / 剩余+分数）。轮到我用框高亮表示。 */
@Composable
private fun MyProfile(state: GameUiState, active: Boolean, modifier: Modifier = Modifier) {
    val isLandlord = state.landlord == 0
    val left = state.handCounts.getOrElse(0) { 0 }
    val score = state.scores.getOrNull(0) ?: 0
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .border(
                if (active) 2.dp else 0.dp,
                if (active) MaterialTheme.colorScheme.secondary else Color.Transparent,
                RoundedCornerShape(6.dp)
            )
            .background(Color.White.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .width(58.dp)
    ) {
        RoleAvatar(isLandlord = isLandlord, active = active, size = 26.dp)
        Text("你", fontWeight = FontWeight.Bold, fontSize = 11.sp, color = TABLE_TEXT)
        Text(
            if (isLandlord) "地主" else "农民",
            fontSize = 9.sp,
            color = if (isLandlord) LANDLORD_RED else TABLE_SUBTEXT
        )
        Text("$left 张 · $score", fontSize = 9.sp, color = TABLE_SUBTEXT)
    }
}

/**
 * 记牌器横条（参考欢乐斗地主样式）：从大到小一列列牌面，
 * 下方标注剩余数量，为 0 时灰显。癞子点数行用紫色高亮并标“癞”。
 */
@Composable
private fun CounterBar(
    initial: List<Card>,
    played: List<Card>,
    hand: List<Card>,
    laiziRank: Int? = null
) {
    val remain = initial.groupingBy { it.rank }.eachCount().toMutableMap()
    played.forEach { remain[it.rank] = (remain[it.rank] ?: 0) - 1 }
    hand.forEach { remain[it.rank] = (remain[it.rank] ?: 0) - 1 }
    // 从大到小：大王、小王、2、A ... 3（癞子归属其本点数，单独高亮）
    val ranks = (17 downTo 3).toList()
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = 0.85f))
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ranks.forEach { r ->
            val left = remain[r] ?: 0
            val isLai = laiziRank == r
            val label = when (r) {
                17 -> "大王"; 16 -> "小王"
                else -> if (r in 11..15) listOf("J", "Q", "K", "A", "2")[r - 11] else r.toString()
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (isLai) Color(0xFF7C3AED) else Color(0xFFFDFDFD))
                        .border(
                            1.dp,
                            if (isLai) Color(0xFF7C3AED) else Color(0x22000000),
                            RoundedCornerShape(3.dp)
                        )
                        .padding(horizontal = 3.dp, vertical = 1.dp)
                ) {
                    Text(
                        label,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isLai) Color.White
                        else if (r == 15 || r == 14 || r == 17) LANDLORD_RED else Color(0xFF1A1A1A)
                    )
                }
                Text(
                    if (isLai) "癞$left" else "$left",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isLai) Color(0xFF7C3AED)
                    else if (left == 0) Color(0xFF9AA5A0) else TABLE_TEXT
                )
            }
        }
    }
}

/**
 * 操作按钮（居中，手牌上方）：叫分阶段为 不叫/叫1/叫2/叫3，
 * 出牌阶段为 不出/提示/出牌（参考欢乐斗地主）。
 */
@Composable
private fun ControlBar(
    state: GameUiState,
    humanTurn: Boolean,
    hintEnabled: Boolean,
    onPlay: () -> Unit,
    onPass: () -> Unit,
    onHint: () -> Unit,
    onBid: (Int) -> Unit,
    onRedeal: () -> Unit
) {
    val accent = MaterialTheme.colorScheme.primary
    val filledColors = ButtonDefaults.buttonColors(
        disabledContainerColor = accent.copy(alpha = 0.3f),
        disabledContentColor = Color.White
    )
    val outlineColors = ButtonDefaults.outlinedButtonColors(
        disabledContentColor = TABLE_SUBTEXT,
        disabledContainerColor = Color.White.copy(alpha = 0.45f)
    )
    // 重发（黄色描边）区别于普通操作按钮，强调"重新发牌开局"
    val redealColors = ButtonDefaults.outlinedButtonColors(
        contentColor = Color(0xFFB8860B),
        disabledContentColor = Color(0xFFB8860B).copy(alpha = 0.5f),
        disabledContainerColor = Color(0xFFFFF3D0).copy(alpha = 0.4f)
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        when {
            state.phase == Phase.BID && humanTurn -> {
                OutlinedButton(
                    onClick = { onBid(0) },
                    modifier = Modifier.height(42.dp).defaultMinSize(minWidth = 84.dp),
                    colors = outlineColors
                ) { Text("不叫", maxLines = 1, fontSize = 14.sp) }
                (1..3).forEach { s ->
                    Button(
                        enabled = s > state.highestBid,
                        onClick = { onBid(s) },
                        modifier = Modifier.height(42.dp).defaultMinSize(minWidth = 84.dp),
                        colors = filledColors
                    ) { Text("叫 $s 分", maxLines = 1, fontSize = 14.sp) }
                }
                OutlinedButton(
                    onClick = onRedeal,
                    modifier = Modifier.height(42.dp).defaultMinSize(minWidth = 84.dp),
                    colors = redealColors,
                    border = BorderStroke(1.5.dp, Color(0xFFB8860B))
                ) { Text("重发", maxLines = 1, fontSize = 14.sp) }
            }
            state.phase == Phase.PLAY -> {
                OutlinedButton(
                    enabled = humanTurn && state.lastPlayCards.isNotEmpty(),
                    onClick = onPass,
                    modifier = Modifier.height(42.dp).defaultMinSize(minWidth = 88.dp),
                    colors = outlineColors
                ) { Text("不出", maxLines = 1, fontSize = 14.sp) }
                if (hintEnabled) {
                    OutlinedButton(
                        enabled = humanTurn,
                        onClick = onHint,
                        modifier = Modifier.height(42.dp).defaultMinSize(minWidth = 88.dp),
                        colors = outlineColors
                    ) { Text("提示", maxLines = 1, fontSize = 14.sp) }
                }
                Button(
                    enabled = humanTurn && state.selection.isNotEmpty(),
                    onClick = onPlay,
                    modifier = Modifier.height(42.dp).defaultMinSize(minWidth = 96.dp),
                    colors = filledColors
                ) { Text("出牌", maxLines = 1, fontSize = 14.sp) }
                OutlinedButton(
                    onClick = onRedeal,
                    modifier = Modifier.height(42.dp).defaultMinSize(minWidth = 84.dp),
                    colors = redealColors,
                    border = BorderStroke(1.5.dp, Color(0xFFB8860B))
                ) { Text("重发", maxLines = 1, fontSize = 14.sp) }
            }
        }
    }
}

/**
 * 设置面板（抽屉内容）：分区卡片 + 更饱满字体，带质感。
 * 由 [ModalNavigationDrawer] 的抽屉承载，从左侧滑出。
 */
@Composable
private fun SettingsDrawerContent(
    settings: GameSettings,
    mode: GameMode,
    difficulty: Difficulty,
    preset: Int,
    inGame: Boolean,
    onModeChange: (GameMode) -> Unit,
    onDifficultyChange: (Difficulty) -> Unit,
    onPresetChange: (Int) -> Unit,
    onSettingChange: (GameSettings) -> Unit,
    onExportDiagnostics: () -> Unit,
    onApplyRestart: () -> Unit,
    onDismiss: () -> Unit
) {
        var showAbout by remember { mutableStateOf(false) }
        var showModeInfo by remember { mutableStateOf(false) }
        Column(
            Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 标题栏：标题 + 关闭按钮
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("设置", fontSize = 22.sp, fontWeight = FontWeight.Black, color = TABLE_TEXT)
            IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "关闭", tint = TABLE_TEXT)
            }
        }

        Section(
            title = "玩法",
            trailing = {
                IconButton(onClick = { showModeInfo = true }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Info, contentDescription = "玩法说明", tint = TABLE_TEXT)
                }
            }
        ) {
            OptionRow(
                options = listOf("经典", "癞子", "不洗牌", "残局"),
                selected = mode.ordinal
            ) { i -> onModeChange(GameMode.values()[i]) }
            Spacer(Modifier.height(6.dp))
            Text(modeIntro(mode), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "切换玩法后，下一局自动以新玩法开始（累计总分清零）。",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Section("难度") {
            OptionRow(
                options = listOf("简单", "普通", "困难"),
                selected = difficulty.ordinal
            ) { i -> onDifficultyChange(Difficulty.values()[i]) }
            Spacer(Modifier.height(6.dp))
            Text(diffIntro(difficulty), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        if (mode == GameMode.ENDGAME) {
            Section("残局关卡") {
                val levels = EndgamePresets.themeNames
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (i in levels.indices step 2) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OptionChip(levels[i], preset == i, Modifier.weight(1f)) { onPresetChange(i) }
                            if (i + 1 < levels.size) {
                                OptionChip(levels[i + 1], preset == i + 1, Modifier.weight(1f)) { onPresetChange(i + 1) }
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        Section("外观风格") {
            OptionRow(
                options = listOf("传统绿桌", "现代蓝桌"),
                selected = if (settings.theme == "MODERN") 1 else 0
            ) { i -> onSettingChange(settings.copy(theme = if (i == 1) "MODERN" else "CLASSIC")) }
        }

        Section("功能开关") {
            SettingsToggleRow("记牌器", "左上角「记牌器」按钮展开/收起", settings.counter) { onSettingChange(settings.copy(counter = it)) }
            SettingsToggleRow("提示出牌", "可点按钮自动选牌", settings.hint) { onSettingChange(settings.copy(hint = it)) }
            SettingsToggleRow("音效", "出牌/操作提示音与语音播报", settings.sound) { onSettingChange(settings.copy(sound = it)) }
            SettingsToggleRow("背景音乐", "国风轻快循环 BGM（音量低于音效）", settings.music) { onSettingChange(settings.copy(music = it)) }
            SettingsToggleRow("震动", "操作震动反馈", settings.vibration) { onSettingChange(settings.copy(vibration = it)) }
            SettingsToggleRow("屏幕常亮", "对局时保持屏幕常亮不熄屏", settings.keepScreenOn) { onSettingChange(settings.copy(keepScreenOn = it)) }
        }

        Section("诊断与调试") {
            OutlinedButton(
                onClick = onExportDiagnostics,
                modifier = Modifier.fillMaxWidth().height(44.dp)
            ) { Text("导出诊断信息（设备/日志/崩溃）", fontSize = 13.sp) }
            Text(
                "如遇异常，可导出并通过系统分享发送，便于排查。仅本地生成，不上传任何服务器。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Section("关于") {
            OutlinedButton(
                onClick = { showAbout = true },
                modifier = Modifier.fillMaxWidth().height(44.dp)
            ) { Text("关于单机斗地主", fontSize = 13.sp) }
            Text(
                "查看版本号、玩法特性与系统适配信息。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (showAbout) {
        AlertDialog(
            onDismissRequest = { showAbout = false },
            containerColor = Color.White.copy(alpha = 0.96f),
            title = { Text("🂡 单机斗地主", fontWeight = FontWeight.Bold) },
            text = {
                val features = listOf(
                    "四种玩法：经典 / 癞子 / 不洗牌 / 残局闯关",
                    "国风 BGM、全套音效与中文语音播报",
                    "可调难度的启发式 AI 对手",
                    "记牌器、出牌提示、屏幕常亮等辅助",
                    "适配 Android 16 边到边与预测返回"
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "纯净单机斗地主：无广告、不联网验证、不登录，专注本地对战体验。",
                        fontSize = 13.sp
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))
                    features.forEach { f -> Text("· $f", fontSize = 13.sp) }
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))
                    Text(
                        "版本 v${BuildConfig.VERSION_NAME}（versionCode ${BuildConfig.VERSION_CODE}）\n适配 Android 16（API 36）· minSdk 26（Android 8.0+）",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = { TextButton(onClick = { showAbout = false }) { Text("知道了") } }
        )
    }

    if (showModeInfo) {
        AlertDialog(
            onDismissRequest = { showModeInfo = false },
            containerColor = Color.White.copy(alpha = 0.96f),
            title = { Text("🎮 玩法说明", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    modeDetails.forEach { Text("· $it", fontSize = 13.sp) }
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))
                    Text(
                        "切换玩法/难度后，当前对局不会立即改变；下一局自动以新玩法开始（累计总分清零）。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                if (inGame) {
                    Button(onClick = { showModeInfo = false; onApplyRestart() }) {
                        Text("⚡ 立即以该玩法重开")
                    }
                } else {
                    TextButton(onClick = { showModeInfo = false }) { Text("知道了") }
                }
            },
            dismissButton = if (inGame) {
                { TextButton(onClick = { showModeInfo = false }) { Text("知道了") } }
            } else null
        )
    }
}

/** 分区卡片：标题 + 浅色内容卡片（细边），让设置更有质感。 */
@Composable
private fun Section(
    title: String,
    trailing: @Composable (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = TABLE_TEXT)
            if (trailing != null) {
                Spacer(Modifier.weight(1f))
                trailing()
            }
        }
        Spacer(Modifier.height(8.dp))
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFFF4F7F4),
            border = BorderStroke(1.dp, Color(0xFFE2EAE4)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content
            )
        }
    }
}

/** 一行选项芯片（玩法 / 难度 / 背景）。 */
@Composable
private fun OptionRow(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEachIndexed { i, label ->
            OptionChip(label, i == selected, Modifier.weight(1f)) { onSelect(i) }
        }
    }
}

@Composable
private fun OptionChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                label,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
            )
        },
        modifier = modifier
    )
}

@Composable
private fun SettingsToggleRow(label: String, desc: String, value: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text(label)
            Text(desc, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = value, onCheckedChange = onToggle)
    }
}

private fun modeLabel(m: GameMode) = when (m) {
    GameMode.CLASSIC -> "经典"; GameMode.WILD -> "癞子"
    GameMode.NO_SHUFFLE -> "不洗牌"; GameMode.ENDGAME -> "残局"
}

private fun diffLabel(d: Difficulty) = when (d) {
    Difficulty.EASY -> "简单"; Difficulty.NORMAL -> "普通"; Difficulty.HARD -> "困难"
}

/** 玩法选项下方常驻的一句话简介（不打断操作）。 */
private fun modeIntro(m: GameMode) = when (m) {
    GameMode.CLASSIC -> "经典：标准 3 人玩法，叫分抢地主，先出完者胜。"
    GameMode.WILD -> "癞子：随机一张牌可作任意牌（百搭），变化无穷。"
    GameMode.NO_SHUFFLE -> "不洗牌：固定牌序循环切牌，连发顺手、更考记牌。"
    GameMode.ENDGAME -> "残局：主题固定（如炸弹开局），牌局每局随机生成且保证可解。"
}

/** 难度选项下方常驻的一句话简介。 */
private fun diffIntro(d: Difficulty) = when (d) {
    Difficulty.EASY -> "简单：AI 出牌偏保守，适合上手。"
    Difficulty.NORMAL -> "普通：AI 均衡，标准挑战。"
    Difficulty.HARD -> "困难：AI 更会算牌与农民配合。"
}

/** 玩法说明弹窗里的四玩法详解。 */
private val modeDetails = listOf(
    "经典：标准 3 人斗地主，叫分抢地主，先出完者胜。",
    "癞子（百搭）：每局随机一张为癞子，可作任意牌，牌型变化多端。",
    "不洗牌：固定牌序、每局循环切牌，连发顺手、更考验记牌。",
    "残局闯关：6 个固定主题（如炸弹开局/王炸压轴），每局在主题下随机发牌，且保证存在必胜解，烧脑挑战。"
)

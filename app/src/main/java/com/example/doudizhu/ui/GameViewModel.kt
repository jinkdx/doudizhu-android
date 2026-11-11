package com.example.doudizhu.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.doudizhu.audio.AudioEngine
import com.example.doudizhu.data.SettingsRepository
import com.example.doudizhu.diagnostics.DdzLog
import com.example.doudizhu.diagnostics.Diagnostics
import com.example.doudizhu.domain.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 对战 ViewModel：持有 [GameEngine]，驱动 AI 回合，向 UI 暴露 [GameUiState]。
 */
data class GameUiState(
    val phase: Phase = Phase.DEAL,
    val mode: GameMode = GameMode.CLASSIC,
    val difficulty: Difficulty = Difficulty.NORMAL,
    val humanHand: List<Card> = emptyList(),
    val selection: Set<Card> = emptySet(),
    val handCounts: List<Int> = listOf(0, 0, 0),
    val bottomCards: List<Card> = emptyList(),
    val landlord: Int? = null,
    val current: Int = 0,
    val lastPlayCards: List<Card> = emptyList(),
    val lastPlayBy: Int = -1,
    val multiplier: Int = 1,
    val scores: List<Int> = listOf(0, 0, 0),
    val playedCards: List<Card> = emptyList(),
    val initialCards: List<Card> = emptyList(),
    val winner: Int? = null,
    /** 真人所在阵营是否获胜（农民局中队友先出完也算赢）。 */
    val humanWon: Boolean = false,
    val resultText: String = "",
    val highestBid: Int = 0,
    val actions: Map<Int, String> = emptyMap(),
    /** 两个 AI 对手的随机人名（每次开局重新抽取），索引 1、2 对应电脑甲/乙。 */
    val aiNames: List<String> = listOf("电脑甲", "电脑乙"),
    /** 结算时公开的 AI 剩余手牌：[0]=下家(P1)，[1]=上家(P2)。 */
    val revealHands: List<List<Card>> = emptyList(),
    /** 癞子点数（WILD 模式随机确定）；非癞子模式为 null。 */
    val laiziRank: Int? = null,
    /** 歧义候选：所选牌有多种合法解释时挂起（弹窗让玩家选）；空表示无歧义/未触发。 */
    val pendingAmbiguous: List<CardPattern> = emptyList(),
    /** 每位玩家本局得分增减（相对开局前累计总分）；索引对应 0/1/2。仅结算时有效。 */
    val roundScores: List<Int> = emptyList(),
    /** 本局结算：真人本局得分增减（正数=赢分，负数=输分）；仅结算时有效。 */
    val roundScore: Int = 0
)

/** 随机人名池（男女混合），每次开局随机抽两个，模拟真人对战观感。 */
object NamePool {
    private val male = listOf("大鹏", "阿强", "建国", "子轩", "浩然", "伟杰", "志远", "俊辉", "国栋", "文博")
    private val female = listOf("小雅", "梦琪", "佳怡", "雨晴", "欣怡", "诗涵", "婉清", "若曦", "思颖", "语桐")
    val all = male + female
}

class GameViewModel(private val repo: SettingsRepository) : ViewModel() {

    private val _state = MutableStateFlow(GameUiState())
    val state = _state.asStateFlow()

    private var engine: GameEngine? = null
    private var initialCards = emptyList<Card>()
    private val rng = java.util.Random()
    private var aiJob: Job? = null
    private val actions = mutableMapOf<Int, String>()
    /** 本局开局前三位玩家的累计总分（用于结算时算出每人"本局得分"增减）。 */
    private var preRoundScores = listOf(0, 0, 0)
    /** 上一次同步时的倍数，用于检测"倍数提升"触发加倍音效。 */
    private var prevMultiplier = 1
    /** 连续 AI 出牌计数与"快点"催促是否已播（避免重复催促）。 */
    private var aiStreak = 0
    private var hurried = false
    /** 本局结算日志是否已记录（避免重复刷新时刷屏）。 */
    private var loggedResult = false

    /** 轮循提示状态：候选牌型列表与当前索引；hintActive 控制是否沿用本轮排序。 */
    private var hintActive = false
    private var hintCycle: List<List<Card>> = emptyList()
    private var hintIdx = -1
    /** 轮循提示最多展示的候选手数（仅轮循优选前几手）。 */
    private val HINT_CYCLE_MAX = 6

    private fun resetHint() {
        hintActive = false
        hintCycle = emptyList()
        hintIdx = -1
    }

    fun startGame(mode: GameMode, difficulty: Difficulty, presetIndex: Int = 0) {
        aiJob?.cancel()
        engine = GameEngine(mode, difficulty, rng)
        engine!!.newGame(presetIndex)
        initialCards = engine!!.initialDeck
        // 全新开局：累计总分清零，本局结算相对 0 计算
        preRoundScores = listOf(0, 0, 0)
        prevMultiplier = 1
        aiStreak = 0
        hurried = false
        AudioEngine.onDeal()
        actions.clear()
        resetHint()
        _state.value = _state.value.copy(aiNames = pickNames())
        HeuristicAi.assignPersonas(rng)
        registerSnapshot()
        loggedResult = false
        DdzLog.i(
            "Game",
            "开局 mode=$mode difficulty=$difficulty preset=$presetIndex 手牌数=${engine!!.hands[0].size} " +
                "对手=${_state.value.aiNames} 性格=P1:${HeuristicAi.personaOf(1)} P2:${HeuristicAi.personaOf(2)}"
        )
        sync()
        scheduleAi()
    }

    /** 再来一局（保留累计比分）。 */
    fun continueGame() {
        val eng = engine ?: return
        aiJob?.cancel()
        // 记录开局前三家累计总分，结算时算出各自本局增减
        preRoundScores = eng.scores.toList()
        eng.newGame()
        initialCards = eng.initialDeck
        prevMultiplier = 1
        aiStreak = 0
        hurried = false
        actions.clear()
        AudioEngine.onDeal()
        resetHint()
        clearSelection()
        // 再来一局保留当前对手名字：只有退出牌局重新进入(startGame)才换人
        HeuristicAi.assignPersonas(rng)
        registerSnapshot()
        loggedResult = false
        DdzLog.i(
            "Game",
            "再来一局 mode=${eng.mode} 对手=${_state.value.aiNames} " +
                "性格=P1:${HeuristicAi.personaOf(1)} P2:${HeuristicAi.personaOf(2)}"
        )
        sync()
        scheduleAi()
    }

    /** 从人名池随机抽两个（java.util.Random 配合 Collections.shuffle）。 */
    private fun pickNames(): List<String> {
        val list = NamePool.all.toMutableList()
        java.util.Collections.shuffle(list, rng)
        return list.take(2)
    }

    /** 注册游戏状态快照，供崩溃/异常报告附带上下文。 */
    private fun registerSnapshot() {
        Diagnostics.gameSnapshotProvider = { buildSnapshot() }
    }

    private fun buildSnapshot(): String {
        val eng = engine ?: return "(无对局)"
        return buildString {
            appendLine("模式=${eng.mode} 难度=${eng.difficulty} 阶段=${eng.phase}")
            appendLine("地主=${eng.landlord} 当前出牌=${eng.current} 最高叫分=${eng.highestBid} 倍数=${eng.multiplier}")
            appendLine("各玩家剩余: ${eng.hands.mapIndexed { i, h -> "P$i=${h.size}" }.joinToString(" ")}")
            eng.lastPlay?.let { appendLine("上一次出牌: P${eng.lastPlayer} -> ${it.cards}") }
            appendLine("真人手牌: ${eng.hands.getOrNull(0)?.joinToString(" ") ?: "-"}")
            appendLine("已出牌堆: ${eng.playedCards.size} 张")
        }
    }

    fun toggle(card: Card) {
        resetHint()   // 手动选牌则重置轮循，下次提示重新排序
        val sel = _state.value.selection
        _state.value = _state.value.copy(
            selection = if (sel.contains(card)) sel - card else sel + card
        )
    }

    fun clearSelection() {
        _state.value = _state.value.copy(selection = emptySet())
    }

    fun humanPlay() {
        val eng = engine ?: return
        if (eng.current != 0 || eng.phase != Phase.PLAY) return
        val sel = _state.value.selection.toList()
        if (sel.isEmpty()) return
        // 歧义检测：所选牌在当前局面下有 ≥2 种合法解释（如 3 真 + 1 癞：三带一 / 软炸），
        // 挂起弹窗让玩家指定，不替玩家默认。
        val opts = eng.alternatives(0, sel)
        if (opts.size <= 1) {
            val wasCover = eng.lastPlay != null   // 出牌前判断：是否压过上家
            if (eng.play(0, sel)) {
                actions[0] = "出牌"
                DdzLog.i("Human", "出牌 ${sel}")
                proceedAfterPlay(wasCover)
            } else {
                DdzLog.w("Human", "非法出牌 ${sel}")
            }
        } else {
            _state.value = _state.value.copy(pendingAmbiguous = opts)
        }
    }

    /** 歧义弹窗中选择某一种解释出牌。 */
    fun resolveAmbiguous(pattern: CardPattern) {
        val eng = engine ?: return
        _state.value = _state.value.copy(pendingAmbiguous = emptyList())
        val wasCover = eng.lastPlay != null   // 出牌前判断：是否压过上家
        if (eng.play(0, pattern)) {
            actions[0] = "出牌"
            DdzLog.i("Human", "出牌(歧义选定) ${pattern.describe()} ${pattern.cards}")
            proceedAfterPlay(wasCover)
        } else {
            DdzLog.w("Human", "非法出牌(歧义) ${pattern.describe()}")
        }
    }

    /** 取消歧义选择（等同不出，保留当前选择供继续操作）。 */
    fun cancelAmbiguous() {
        _state.value = _state.value.copy(pendingAmbiguous = emptyList())
    }

    /** 出牌成功后：重置轮循、清选、同步、调度 AI。isCover 表示本次出牌是否压过上家。 */
    private fun proceedAfterPlay(isCover: Boolean) {
        aiStreak = 0
        hurried = false
        AudioEngine.onPlay(engine?.lastPlay, isCover)
        resetHint()
        clearSelection()
        sync()
        scheduleAi()
    }

    fun humanPass() {
        val eng = engine ?: return
        if (eng.current != 0 || eng.phase != Phase.PLAY) return
        if (eng.pass(0)) {
            actions[0] = "不出"
            DdzLog.i("Human", "不出")
            aiStreak = 0
            hurried = false
            AudioEngine.onPass()
            resetHint()
            sync()
            scheduleAi()
        }
    }

    fun humanBid(score: Int) {
        val eng = engine ?: return
        if (eng.current != 0 || eng.phase != Phase.BID) return
        eng.callBid(score)
        actions[0] = if (score == 0) "不叫" else "叫 $score 分"
        aiStreak = 0
        hurried = false
        AudioEngine.onBid(score)
        DdzLog.i("Human", "叫分=$score")
        sync()
        scheduleAi()
    }

    /**
     * 轮循提示：每次点按跳到"下一手"优选牌型，循环往复；
     * 跟牌时末项为"不出"（清空选择）。手动选牌或出牌/不出后自动重置排序。
     */
    fun hint() {
        val eng = engine ?: return
        if (eng.current != 0 || eng.phase != Phase.PLAY) return
        val moves = eng.legalMoves(0)
        if (moves.isEmpty()) {
            resetHint()
            clearSelection()   // 无牌可出 → 建议不出
            return
        }
        // 首次进入本轮（或上一轮已重置）→ 重建候选：取结构感知评分最高的前几手
        if (!hintActive) {
            hintCycle = HeuristicAi.rankMoves(eng, 0).take(HINT_CYCLE_MAX).map { it.cards }
            hintIdx = -1
            hintActive = true
        }
        // 跟牌时才允许"不出"作为末项（领出必须出牌）
        val hasPass = eng.lastPlay != null
        val total = hintCycle.size + if (hasPass) 1 else 0
        if (total == 0) return
        hintIdx = (hintIdx + 1) % total
        if (hasPass && hintIdx == hintCycle.size) {
            clearSelection()   // 末项：建议不出
        } else {
            _state.value = _state.value.copy(selection = hintCycle[hintIdx].toSet())
        }
    }

    private fun sync() {
        val eng = engine ?: return
        _state.value = _state.value.copy(
            phase = eng.phase,
            mode = eng.mode,
            difficulty = eng.difficulty,
            humanHand = eng.hands[0],
            handCounts = eng.hands.map { it.size },
            bottomCards = if (eng.phase == Phase.PLAY || eng.phase == Phase.OVER) eng.bottom else emptyList(),
            landlord = eng.landlord,
            current = eng.current,
            lastPlayCards = eng.lastPlay?.cards ?: emptyList(),
            lastPlayBy = eng.lastPlayer,
            multiplier = eng.multiplier,
            scores = eng.scores,
            playedCards = eng.playedCards.toList(),
            initialCards = initialCards,
            winner = eng.winner,
            humanWon = eng.humanSideWon(),
            resultText = eng.resultText,
            highestBid = eng.highestBid,
            actions = actions.toMap(),
            revealHands = if (eng.phase == Phase.OVER) listOf(
                eng.hands.getOrElse(1) { emptyList() },
                eng.hands.getOrElse(2) { emptyList() }
            ) else emptyList(),
            laiziRank = eng.laiziRank,
            pendingAmbiguous = emptyList(),
            roundScores = eng.scores.mapIndexed { i, s -> s - preRoundScores.getOrElse(i) { 0 } },
            roundScore = eng.scores[0] - preRoundScores.getOrElse(0) { 0 }
        )
        // 倍数提升（炸弹/王炸）时播"加倍"叮叮节奏音效
        if (eng.phase == Phase.PLAY && eng.multiplier > prevMultiplier) {
            AudioEngine.onMultiplierUp(if (eng.multiplier >= 4) 2 else 1)
        }
        prevMultiplier = eng.multiplier
        // 结算只记一行：区分「真人走完」与「队友走完」，便于诊断阵营判定是否正确
        if (eng.phase == Phase.OVER && !loggedResult) {
            loggedResult = true
            val w = eng.winner
            val l = eng.landlord
            val whoOut = when (w) {
                0 -> "你"
                1 -> _state.value.aiNames.getOrElse(0) { "电脑甲" }
                2 -> _state.value.aiNames.getOrElse(1) { "电脑乙" }
                else -> "?"
            }
            val side = when {
                w == null || l == null -> "未定"
                l == 0 -> if (w == 0) "地主胜(你)" else "农民胜"
                else -> if (w == l) "地主胜" else "农民胜(你)"
            }
            DdzLog.i(
                "Game",
                "结算 先出完=$whoOut(P$w) 地主=P$l 结果=$side 倍数=x${eng.multiplier} " +
                    "本局得分=${eng.scores.mapIndexed { i, s -> s - preRoundScores.getOrElse(i) { 0 } }} " +
                    "累计=${eng.scores}"
            )
        }
        // 连续两个 AI 出牌后轮到真人，且尚未催促过 → 播"快点吧我等的花都谢了"
        if (eng.phase == Phase.PLAY && eng.current == 0 && aiStreak >= 2 && !hurried) {
            AudioEngine.onHurry()
            hurried = true
        }
    }

    private fun scheduleAi() {
        val eng = engine ?: return
        if (eng.phase == Phase.BID && eng.current != 0) {
            aiJob?.cancel()
            aiJob = viewModelScope.launch {
                try {
                    delay(bidDelay())
                    val me = eng.current
                    val score = HeuristicAi.decideBid(eng.hands[me], eng.highestBid, eng.difficulty, rng, me)
                    eng.callBid(score)
                    actions[me] = if (score == 0) "不叫" else "叫 $score 分"
                    DdzLog.d("AI", "P$me 叫分=$score")
                    AudioEngine.onBid(score)
                    aiStreak = 0
                    sync()
                    scheduleAi()
                } catch (t: Throwable) {
                    Diagnostics.recordNonFatal(repo.appContext, t, "AI叫分 P${eng.current}")
                }
            }
        } else if (eng.phase == Phase.PLAY && eng.current != 0) {
            aiJob?.cancel()
            aiJob = viewModelScope.launch {
                try {
                    delay(thinkDelay())
                    // 先记录当前玩家：play/pass 后 current 会推进到下一位，
                    // 之后打印会显示成下一位，历史上造成 "P0 出牌" 的误读
                    val me = eng.current
                    val wasCover = eng.lastPlay != null   // 出牌前判断：是否压过上家
                    when (val action = HeuristicAi.decideMove(eng, me, rng)) {
                        is HeuristicAi.AiAction.Play -> {
                            eng.play(me, action.cards)
                            actions[me] = "出牌"
                            DdzLog.d("AI", "P$me 出 ${action.cards}")
                            aiStreak++
                            AudioEngine.onPlay(eng.lastPlay, wasCover)
                        }
                        HeuristicAi.AiAction.Pass -> {
                            eng.pass(me)
                            actions[me] = "不出"
                            DdzLog.d("AI", "P$me 不出")
                            aiStreak++
                            AudioEngine.onPass()
                        }
                    }
                    sync()
                    scheduleAi()
                } catch (t: Throwable) {
                    Diagnostics.recordNonFatal(repo.appContext, t, "AI出牌 P${eng.current}")
                }
            }
        }
    }

    /**
     * AI 出牌/不出的思考停顿：1~3 秒随机（真人节奏，避免 AI 快得跟不上，又不过于拖沓）。
     * 覆盖出牌与不出两个分支，叫分同样使用该延时（见 [bidDelay]）。
     */
    private fun thinkDelay(): Long = 1000L + rng.nextInt(2001)

    /** 叫分停顿：与出牌一致，1~3 秒随机，让玩家看清每位玩家的叫分过程。 */
    private fun bidDelay(): Long = 1000L + rng.nextInt(2001)

    override fun onCleared() {
        aiJob?.cancel()
    }
}

class GameViewModelFactory(private val repo: SettingsRepository) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return GameViewModel(repo) as T
    }
}

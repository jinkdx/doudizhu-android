package com.example.doudizhu.domain

import org.junit.Assert.*
import org.junit.Test
import java.util.Random

/**
 * AI 策略改造（v1.10）测试：
 *  - clone 深拷贝独立性（对局模拟的基础）
 *  - 全模式 × 全难度下 AI 对局均能正常结束、动作合法
 *  - HARD 难度决策性能基准（对局模拟 + 两层搜索不应过慢）
 */
class AiStrategyTest {

    /** clone 必须深拷贝：修改克隆不影响原引擎，原引擎仍可正常推进。 */
    @Test
    fun cloneIsIndependent() {
        val rng = Random(1)
        val e = GameEngine(GameMode.CLASSIC, Difficulty.NORMAL, rng)
        e.newGame()
        val h0 = e.hands[0].toList()
        val clone = e.clone()
        // 修改克隆
        clone.hands[0].clear()
        clone.current = (clone.current + 1) % 3
        // 原引擎不受影响
        assertEquals(h0, e.hands[0])
        assertNotEquals(clone.current, e.current)
        // 原引擎仍可正常决策
        assertNotNull(HeuristicAi.decideMove(e, e.current, rng))
    }

    /** 各模式 × 各难度下，AI 对局都能正常结束且动作合法。 */
    @Test
    fun fullGameAllModesAndDifficulties() {
        val modes = listOf(GameMode.CLASSIC, GameMode.WILD, GameMode.NO_SHUFFLE)
        val diffs = listOf(Difficulty.EASY, Difficulty.NORMAL, Difficulty.HARD)
        var idx = 0L
        for (m in modes) for (d in diffs) {
            playFull(m, d, seed = 1000L + idx)
            idx += 7
        }
    }

    private fun playFull(mode: GameMode, difficulty: Difficulty, seed: Long, preset: Int = 0) {
        val rng = Random(seed)
        val e = GameEngine(mode, difficulty, rng)
        e.newGame(preset)
        var guard = 0
        while (e.phase == Phase.BID && guard++ < 100) {
            val bid = HeuristicAi.decideBid(
                e.hands[e.current], e.highestBid, difficulty, rng, e.current
            )
            e.callBid(bid)
        }
        assertEquals(Phase.PLAY, e.phase)
        guard = 0
        while (e.phase == Phase.PLAY && guard++ < 3000) {
            val me = e.current
            when (val act = HeuristicAi.decideMove(e, me, rng)) {
                is HeuristicAi.AiAction.Play -> assertTrue("AI 出了非法牌", e.play(me, act.cards))
                HeuristicAi.AiAction.Pass -> assertTrue("AI 在不能过牌时选择过牌", e.pass(me))
            }
        }
        assertEquals("对局未能结束", Phase.OVER, e.phase)
        assertNotNull(e.winner)
        assertTrue(e.hands[e.winner!!].isEmpty())
    }

    // ---------------------------------------------------------------- 行为回归（v1.11）

    private fun stagedEngine(mode: GameMode = GameMode.CLASSIC, seed: Long = 1L, landlord: Int = 0): GameEngine {
        val e = GameEngine(mode, Difficulty.HARD, Random(seed))
        e.newGame()
        e.landlord = landlord
        e.phase = Phase.PLAY
        e.current = 1
        return e
    }

    /** 三带一/三带二：带牌必须挑最小的散牌，不能把 2/王 当带牌送出去。 */
    @Test
    fun triplet_carries_smallest_not_big_card() {
        val e = stagedEngine()
        e.hands[1].clear()
        e.hands[1].addAll(
            listOf(Card(5, 0), Card(5, 1), Card(5, 2), Card(3, 0), Card(17, -1))
        )
        e.lastPlay = null
        when (val act = HeuristicAi.decideMove(e, 1, Random(2))) {
            is HeuristicAi.AiAction.Play -> {
                val ranks = act.cards.map { it.rank }
                assertFalse("三带一不应把大王带出去", ranks.contains(17))
                if (act.cards.size == 4) assertTrue("带牌应为最小的 3", ranks.contains(3))
            }
            HeuristicAi.AiAction.Pass -> fail("领出不应过牌")
        }
    }

    /** 癞子不能浪费在"配小对子"上：有真对子时优先用真对子。 */
    @Test
    fun wild_not_wasted_on_small_pair() {
        val e = stagedEngine(GameMode.WILD)
        e.laiziRank = 8
        e.hands[1].clear()
        e.hands[1].addAll(
            listOf(Card(4, 0), Card(8, 1, isWild = true), Card(9, 0), Card(9, 1), Card(13, 0))
        )
        e.lastPlayer = 0
        e.lastPlay = CardPattern(PatternType.PAIR, 3, 1, listOf(Card(3, 0), Card(3, 1)))

        // 提示排序（确定性）：真对子 99 应排在"4+癞子"这类癞子小对之前
        val ranked = HeuristicAi.rankMoves(e, 1)
        val idxReal = ranked.indexOfFirst { it.cards.none { c -> c.isWild } && it.type == PatternType.PAIR }
        val idxWild = ranked.indexOfFirst { it.cards.any { c -> c.isWild } && it.type == PatternType.PAIR }
        assertTrue("应存在真对子候选", idxReal >= 0)
        if (idxWild >= 0) assertTrue("癞子配小对应排在真对子之后", idxReal < idxWild)

        // AI 决策：压对 3 时不应消耗癞子
        val act = HeuristicAi.decideMove(e, 1, Random(3))
        if (act is HeuristicAi.AiAction.Play && act.cards.any { it.isWild }) {
            assertTrue("用癞子也该配大牌型而非陪小对", act.cards.maxOf { it.rank } >= 9)
        }
    }

    /** 地主只剩 1~2 张领出小牌时，农民必须"顶"大牌，不能送最小的牌让人走完。 */
    @Test
    fun farmer_tops_up_when_landlord_about_to_finish() {
        val e = stagedEngine()
        // 地主 P0 出完 3 后只剩 1 张 2
        e.hands[0].clear()
        e.hands[0].addAll(listOf(Card(15, 0)))
        e.lastPlayer = 0
        e.lastPlay = CardPattern(PatternType.SINGLE, 3, 1, listOf(Card(3, 1)))
        // 农民 P1：小牌 + 小王；大王在 P2 手里（故小王此刻无人能压）
        e.hands[1].clear()
        e.hands[1].addAll(listOf(Card(4, 0), Card(5, 0), Card(16, -1)))
        e.hands[2].clear()
        e.hands[2].addAll(listOf(Card(17, -1), Card(9, 0)))

        val act = HeuristicAi.decideMove(e, 1, Random(5))
        assertTrue("应当顶牌而不是放过", act is HeuristicAi.AiAction.Play)
        val rank = (act as HeuristicAi.AiAction.Play).cards.first().rank
        assertEquals("地主只剩 1 张，农民应用小王顶住而非送小牌", 16, rank)
    }

    /** 农民稳赢且队友即将走完：应主动丢炸弹追求翻倍。 */
    @Test
    fun farmer_drops_bomb_for_double_when_teammate_about_to_win() {
        val e = stagedEngine()
        // 农民 P1：炸弹 7777 + 一张 9
        e.hands[1].clear()
        e.hands[1].addAll(listOf(Card(7, 0), Card(7, 1), Card(7, 2), Card(7, 3), Card(9, 0)))
        // 队友 P2 只剩 1 张（下一手就可能走完）
        e.hands[2].clear()
        e.hands[2].addAll(listOf(Card(10, 0)))
        // 地主还有 3 张，翻不了盘
        e.hands[0].clear()
        e.hands[0].addAll(listOf(Card(13, 0), Card(14, 0), Card(15, 0)))
        e.lastPlay = null

        val act = HeuristicAi.decideMove(e, 1, Random(7))
        assertTrue("稳赢局应主动丢炸翻倍", act is HeuristicAi.AiAction.Play)
        val cards = (act as HeuristicAi.AiAction.Play).cards
        assertTrue("领出的应是炸弹", cards.size == 4 && cards.all { it.rank == 7 })
    }

    /** 性能基准：HARD 难度连续决策的平均耗时应在合理范围（对局模拟 + 两层搜索）。 */
    @Test
    fun decideMovePerformanceHard() {
        val rng = Random(99)
        val e = GameEngine(GameMode.CLASSIC, Difficulty.HARD, rng)
        e.newGame()
        var guard = 0
        while (e.phase == Phase.BID && guard++ < 100) {
            e.callBid(
                HeuristicAi.decideBid(e.hands[e.current], e.highestBid, Difficulty.HARD, rng, e.current)
            )
        }
        val samples = 24
        var totalNs = 0L
        var n = 0
        while (e.phase == Phase.PLAY && n < samples) {
            val me = e.current
            val t0 = System.nanoTime()
            val act = HeuristicAi.decideMove(e, me, rng)
            totalNs += System.nanoTime() - t0
            n++
            when (act) {
                is HeuristicAi.AiAction.Play -> e.play(me, act.cards)
                HeuristicAi.AiAction.Pass ->
                    if (!e.pass(me)) e.play(me, listOf(e.hands[me].first()))
            }
        }
        val avgMs = totalNs / 1_000_000.0 / n
        println("decideMove(HARD) avg = ${"%.2f".format(avgMs)}ms over $n samples")
        assertTrue("HARD 决策过慢: $avgMs ms", avgMs < 100.0)
    }

    /** 领出时有三条 + 可随手带掉的散小单，应优先三带一而非三不带（v1.11.1 修复）。 */
    @Test
    fun triplet_prefers_kicker_over_bare() {
        val e = stagedEngine()
        e.hands[1].clear()
        e.hands[1].addAll(listOf(
            Card(13,0), Card(13,1), Card(13,2),   // KKK
            Card(3,0),                            // 散小单（可带）
            Card(7,0), Card(8,0), Card(9,0)
        ))
        e.hands[0].clear()
        e.hands[0].addAll(listOf(Card(5,0), Card(6,0), Card(10,0), Card(11,0), Card(12,0), Card(14,0), Card(15,0)))
        e.hands[2].clear()
        e.hands[2].addAll(listOf(Card(4,0), Card(9,1), Card(11,1), Card(12,1), Card(14,1), Card(16,-1), Card(17,-1)))
        e.lastPlay = null

        val act = HeuristicAi.decideMove(e, 1, Random(2)) as HeuristicAi.AiAction.Play
        val ranks = act.cards.map { it.rank }
        val hasK = ranks.count { it == 13 } == 3
        assertTrue("有散小单时应优先三带一而非三不带，实际 ranks=$ranks", hasK && act.cards.size == 4)
    }

    /** 散小单是顺子的一部分时，不应为带牌而拆顺子：仍保留三不带。 */
    @Test
    fun triplet_bare_kept_when_single_part_of_straight() {
        val e = stagedEngine()
        e.hands[1].clear()
        e.hands[1].addAll(listOf(
            Card(13,0), Card(13,1), Card(13,2),   // KKK
            Card(3,0), Card(4,0), Card(5,0), Card(6,0), Card(7,0) // 34567 顺子（含可带单 3）
        ))
        e.hands[0].clear()
        e.hands[0].addAll(listOf(Card(8,0), Card(9,0), Card(10,0), Card(11,0), Card(12,0), Card(14,0), Card(15,0)))
        e.hands[2].clear()
        e.hands[2].addAll(listOf(Card(16,-1), Card(17,-1), Card(2,0), Card(2,1), Card(9,1)))
        e.lastPlay = null

        val act = HeuristicAi.decideMove(e, 1, Random(3)) as HeuristicAi.AiAction.Play
        val ranks = act.cards.map { it.rank }
        // 不应为拆顺子而三带一（KKK+3 会破坏 34567 顺子）
        assertFalse("散单属顺子时不应拆顺子去三带一，实际 ranks=$ranks",
            ranks.count { it == 13 } == 3 && act.cards.size == 4)
    }
}

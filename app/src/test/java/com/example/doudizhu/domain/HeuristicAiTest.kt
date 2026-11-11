package com.example.doudizhu.domain

import org.junit.Assert.*
import org.junit.Test
import java.util.Random

/** AI 测试：手牌拆分是否合理、决策是否合法、完整对局能否正常结束。 */
class HeuristicAiTest {

    private fun c(rank: Int, suit: Int = 0) = Card(rank, suit)

    @Test
    fun decompose_empty_and_single() {
        assertEquals(0, HeuristicAi.decomposeTurns(emptyList()))
        assertEquals(1, HeuristicAi.decomposeTurns(listOf(c(5))))
    }

    @Test
    fun decompose_straight_is_one_turn() {
        val straight = (3..7).map { c(it) }
        assertEquals(1, HeuristicAi.decomposeTurns(straight))
    }

    @Test
    fun decompose_double_straight_is_one_turn() {
        val ds = (3..5).flatMap { listOf(c(it, 0), c(it, 1)) }
        assertEquals(1, HeuristicAi.decomposeTurns(ds))
    }

    @Test
    fun decompose_separate_singles() {
        val hand = listOf(c(3), c(7), c(11))
        assertEquals(3, HeuristicAi.decomposeTurns(hand))
    }

    @Test
    fun decompose_bomb_is_one_turn() {
        val bomb = (0..3).map { c(9, it) }
        assertEquals(1, HeuristicAi.decomposeTurns(bomb))
    }

    /** 跑一整局：叫分 + 出牌全部交给 AI，必须正常结束且产生赢家。 */
    private fun playFullGame(mode: GameMode, difficulty: Difficulty, seed: Long, preset: Int = 0) {
        val rng = Random(seed)
        val e = GameEngine(mode, difficulty, rng)
        e.newGame(preset)

        var guard = 0
        while (e.phase == Phase.BID && guard++ < 100) {
            val bid = HeuristicAi.decideBid(e.hands[e.current], e.highestBid, difficulty, rng, e.current)
            e.callBid(bid)
        }
        assertEquals(Phase.PLAY, e.phase)

        guard = 0
        while (e.phase == Phase.PLAY && guard++ < 1000) {
            val me = e.current
            when (val act = HeuristicAi.decideMove(e, me, rng)) {
                is HeuristicAi.AiAction.Play -> {
                    assertTrue("AI 出了非法牌", e.play(me, act.cards))
                }
                HeuristicAi.AiAction.Pass -> {
                    assertTrue("AI 在不能过牌时选择了过牌", e.pass(me))
                }
            }
        }
        assertEquals("对局未能结束", Phase.OVER, e.phase)
        assertNotNull(e.winner)
        // 三家手牌总数守恒：赢家为空，其余两家加起来等于剩余牌
        assertTrue(e.hands[e.winner!!].isEmpty())
    }

    @Test
    fun full_game_classic_normal() {
        playFullGame(GameMode.CLASSIC, Difficulty.NORMAL, seed = 42)
    }

    @Test
    fun full_game_classic_hard() {
        playFullGame(GameMode.CLASSIC, Difficulty.HARD, seed = 7)
    }

    @Test
    fun full_game_classic_easy() {
        playFullGame(GameMode.CLASSIC, Difficulty.EASY, seed = 99)
    }

    @Test
    fun full_game_wild_mode() {
        playFullGame(GameMode.WILD, Difficulty.NORMAL, seed = 2024)
    }

    @Test
    fun full_game_no_shuffle_mode() {
        playFullGame(GameMode.NO_SHUFFLE, Difficulty.NORMAL, seed = 555)
    }

    @Test
    fun full_game_endgame_all_levels() {
        for (i in EndgamePresets.themeNames.indices) {
            playFullGame(GameMode.ENDGAME, Difficulty.NORMAL, seed = 3L + i, preset = i)
        }
    }

    @Test
    fun personas_are_assigned_and_differ() {
        val rng = Random(11)
        HeuristicAi.assignPersonas(rng)
        val p1 = HeuristicAi.personaOf(1)
        val p2 = HeuristicAi.personaOf(2)
        assertNotNull(p1)
        assertNotNull(p2)
        assertNotEquals(p1, p2)
    }

    /**
     * 提示不应随手拆牌：跟一张单 5，手里是 77 对子 + 单 9 + 单 3。
     * 旧逻辑会挑 rank 最小的可压单张（7），拆掉对子；
     * 新逻辑应建议出不拆对子的单 9。
     */
    @Test
    fun suggestMove_does_not_break_pair_when_following() {
        val e = GameEngine(GameMode.CLASSIC, Difficulty.NORMAL, Random(1))
        e.newGame()
        e.phase = Phase.PLAY
        e.current = 0
        e.lastPlayer = 1
        e.lastPlay = recognize(listOf(c(5)))!!
        e.hands[0].clear()
        e.hands[0].addAll(listOf(c(7, 0), c(7, 1), c(9, 0), c(3, 0)))
        e.hands[1].addAll(listOf(c(6, 0)))
        e.hands[2].addAll(listOf(c(8, 0)))

        val move = HeuristicAi.suggestMove(e, 0)
        assertNotNull(move)
        // 必须是不拆对子的单张（rank 9），而非拆 77 出的 7
        assertEquals(1, move!!.cards.size)
        assertEquals(9, move.cards.first().rank)
    }

    /**
     * 领出时提示绝不能拆散已成型牌组：手里 555 三张 + 单 9 + 单 K，
     * 提示不应把三张 5 拆成单张 5 去打（可以领单 9 / 三张 / 三带一，都不算拆牌）。
     */
    @Test
    fun suggestMove_lead_never_breaks_formed_group() {
        val e = GameEngine(GameMode.CLASSIC, Difficulty.NORMAL, Random(1))
        e.newGame()
        e.phase = Phase.PLAY
        e.current = 0
        e.lastPlayer = -1
        e.lastPlay = null   // 领出
        e.hands[0].clear()
        e.hands[0].addAll(listOf(c(5, 0), c(5, 1), c(5, 2), c(9, 0), c(13, 0)))
        e.hands[1].addAll(listOf(c(6, 0)))
        e.hands[2].addAll(listOf(c(8, 0)))

        val move = HeuristicAi.suggestMove(e, 0)
        assertNotNull(move)
        // 不能把三张 5 拆成单张 5 去打
        assertFalse(
            "提示不应拆散三张 5 去打单张",
            move!!.cards.size == 1 && move.cards.first().rank == 5
        )
    }

    /**
     * 轮循提示的数据源 rankMoves：应按结构感知评分降序排列，
     * 跟牌时优先"不拆对子的单张 9"而非"拆 77 出的单 7"，且结果个数受上限约束。
     */
    @Test
    fun rankMoves_orders_by_structure_and_caps_size() {
        val e = GameEngine(GameMode.CLASSIC, Difficulty.NORMAL, Random(1))
        e.newGame()
        e.phase = Phase.PLAY
        e.current = 0
        e.lastPlayer = 1
        e.lastPlay = CardPattern(PatternType.SINGLE, 5, 1, listOf(c(5, 0))) // 上家出单 5
        e.hands[0].clear()
        e.hands[0].addAll(listOf(c(7, 0), c(7, 1), c(9, 0)))   // 77 + 单 9
        e.hands[1].addAll(listOf(c(6, 0)))
        e.hands[2].addAll(listOf(c(8, 0)))

        val ranked = HeuristicAi.rankMoves(e, 0)
        assertTrue(ranked.isNotEmpty())
        // 第一手应是单 9（不拆 77），而非拆对出的单 7
        assertEquals(9, ranked.first().cards.first().rank)
        assertEquals(1, ranked.first().cards.size)
        // 个数不超过轮循上限（此处候选少于上限，应等于全部合法牌型）
        assertTrue(ranked.size <= 6)
    }

    /**
     * 跟牌"最小代价压牌"：地主跟单 5，手里有单 7 / 单 K / 单 2。
     * 无论蒙特卡洛与性格如何，现在都应严格选最小能压的点数（单 7），不再乱甩大牌。
     */
    @Test
    fun decideMove_follow_uses_minimum_rank_single() {
        val e = GameEngine(GameMode.CLASSIC, Difficulty.HARD, Random(1))
        e.newGame()
        e.landlord = 0
        e.phase = Phase.PLAY
        e.current = 0
        e.lastPlayer = 1            // 上家是农民（对手），不会触发队友让牌
        e.lastPlay = CardPattern(PatternType.SINGLE, 5, 1, listOf(c(5, 0)))
        e.hands[0].clear()
        e.hands[0].addAll(listOf(c(7, 0), c(13, 0), c(15, 0)))  // 单 7 / K / 2
        e.hands[1].addAll((1..8).map { c(3 + it, 0) })          // 8 张，使 threat>4
        e.hands[2].addAll((1..8).map { c(3 + it, 1) })

        val act = HeuristicAi.decideMove(e, 0, Random(1))
        assertTrue(act is HeuristicAi.AiAction.Play)
        assertEquals(7, (act as HeuristicAi.AiAction.Play).cards.first().rank)
        assertEquals(1, act.cards.size)
    }

    /**
     * 跟牌"最小代价压牌"对子版：地主跟对 5，手里有对 7 / 对 K / 对 2。
     * 应严格选最小能压的对子（对 7）。
     */
    @Test
    fun decideMove_follow_uses_minimum_rank_pair() {
        val e = GameEngine(GameMode.CLASSIC, Difficulty.HARD, Random(1))
        e.newGame()
        e.landlord = 0
        e.phase = Phase.PLAY
        e.current = 0
        e.lastPlayer = 1
        e.lastPlay = CardPattern(PatternType.PAIR, 5, 1, listOf(c(5, 0), c(5, 1)))
        e.hands[0].clear()
        e.hands[0].addAll(listOf(c(7, 0), c(7, 1), c(13, 0), c(13, 1), c(15, 0), c(15, 1))) // 77/KK/22
        e.hands[1].addAll((1..8).map { c(3 + it, 0) })
        e.hands[2].addAll((1..8).map { c(3 + it, 1) })

        val act = HeuristicAi.decideMove(e, 0, Random(1))
        assertTrue(act is HeuristicAi.AiAction.Play)
        assertEquals(7, (act as HeuristicAi.AiAction.Play).cards.first().rank)
        assertEquals(2, act.cards.size)
    }

    /**
     * F1 用炸纪律：地主只剩"王炸"能压农民的三带一，但农民还有 3 张且并非一把能走完
     * （{6,2,2} 拆成两张手数），地主应保留王炸、选择不出（对应第4局被诊断的场景）。
     */
    @Test
    fun decideMove_landlord_saves_rocket_when_farmer_not_closing() {
        val e = GameEngine(GameMode.CLASSIC, Difficulty.HARD, Random(1))
        e.newGame()
        e.landlord = 0
        e.phase = Phase.PLAY
        e.current = 0
        e.lastPlayer = 1                 // 上家是农民
        // 农民领出"三带一·三个A带一张"（rank=14 的三张）
        e.lastPlay = CardPattern(PatternType.TRIPLE_WITH_SINGLE, 14, 1,
            listOf(c(14, 0), c(14, 1), c(14, 2), c(3, 0)))
        e.hands[0].clear()
        // 地主手牌：只有王炸能压三带一（无三张2、无四炸），且还有很多散牌
        e.hands[0].addAll(listOf(
            c(16, -1), c(17, -1),        // 小王、大王 = 王炸
            c(3, 1), c(4, 1), c(5, 1), c(7, 1), c(8, 1), c(9, 1),
            c(10, 1), c(11, 1), c(12, 1), c(13, 1), c(14, 3)
        ))
        e.hands[1].clear()
        e.hands[1].addAll(listOf(c(6, 0), c(15, 0), c(15, 1)))  // 农民剩余 {6,2,2} = 2 手
        e.hands[2].addAll((1..8).map { c(3 + it, 2) })

        val act = HeuristicAi.decideMove(e, 0, Random(1))
        assertTrue("地主不应浪费王炸去压并非将走完的农民", act is HeuristicAi.AiAction.Pass)
    }

    /**
     * F1 用炸纪律（反向）：农民将走完（剩 2 张），地主只剩王炸能压，应果断用炸拦截。
     */
    @Test
    fun decideMove_landlord_bombs_when_farmer_closing() {
        val e = GameEngine(GameMode.CLASSIC, Difficulty.HARD, Random(1))
        e.newGame()
        e.landlord = 0
        e.phase = Phase.PLAY
        e.current = 0
        e.lastPlayer = 1                 // 上家是农民
        e.lastPlay = CardPattern(PatternType.TRIPLE_WITH_SINGLE, 14, 1,
            listOf(c(14, 0), c(14, 1), c(14, 2), c(3, 0)))
        e.hands[0].clear()
        e.hands[0].addAll(listOf(
            c(16, -1), c(17, -1),        // 王炸
            c(3, 1), c(4, 1), c(5, 1)
        ))
        e.hands[1].clear()
        e.hands[1].addAll(listOf(c(8, 0), c(9, 0)))   // 农民仅剩 2 张 → 将走完
        e.hands[2].addAll((1..8).map { c(3 + it, 2) })

        val act = HeuristicAi.decideMove(e, 0, Random(1))
        assertTrue("农民将走完，地主应果断用炸拦截", act is HeuristicAi.AiAction.Play)
        val cards = (act as HeuristicAi.AiAction.Play).cards.map { it.rank }.toSet()
        assertTrue("应打出王炸", cards.contains(16) && cards.contains(17))
    }

    /**
     * 收官领出：对手（与我不同阵营）仅剩 2 张将走完时，不应再领出最弱的散牌把领出权送人。
     * 手里有单 5 / 单 9 / 单 2，且双王已出（单 2 为"无人能压"的锁牌）；
     * 期望不选单 5，而选更稳的 2（或 9）。
     */
    @Test
    fun decideMove_lead_avoids_weakest_single_when_opponent_closing() {
        val e = GameEngine(GameMode.CLASSIC, Difficulty.HARD, Random(1))
        e.newGame()
        e.landlord = 0                 // 我是地主，另外两家是对手
        e.phase = Phase.PLAY
        e.current = 0
        e.lastPlayer = -1
        e.lastPlay = null              // 领出
        // 双王已出，使手里的单张 2 成为"无人能压"的锁牌
        e.playedCards.clear()
        e.playedCards.addAll(listOf(c(16, -1), c(17, -1)))
        e.hands[0].clear()
        e.hands[0].addAll(listOf(c(5, 0), c(9, 0), c(15, 0)))   // 单 5 / 单 9 / 单 2
        e.hands[1].clear()
        e.hands[1].addAll(listOf(c(3, 1), c(13, 1)))            // 对手仅剩 2 张 → 将走完
        e.hands[2].clear()
        e.hands[2].addAll((1..8).map { c(3 + it, 2) })

        val act = HeuristicAi.decideMove(e, 0, Random(1))
        assertTrue(act is HeuristicAi.AiAction.Play)
        val cards = (act as HeuristicAi.AiAction.Play).cards
        assertFalse(
            "对手将走完时不应领出最弱的散牌单 5（等于送领出权）",
            cards.size == 1 && cards.first().rank == 5
        )
    }
}

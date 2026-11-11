package com.example.doudizhu.domain

import org.junit.Assert.*
import org.junit.Test
import java.util.Random

/** 引擎流程测试：发牌、叫分、出牌合法性、胜负计分、残局。 */
class GameEngineTest {

    private fun newEngine(mode: GameMode = GameMode.CLASSIC, seed: Long = 1L): GameEngine {
        val e = GameEngine(mode, Difficulty.NORMAL, Random(seed))
        e.newGame()
        return e
    }

    @Test
    fun classic_deal_counts() {
        val e = newEngine()
        assertEquals(3, e.hands.size)
        e.hands.forEach { assertEquals(17, it.size) }
        assertEquals(3, e.bottom.size)
        assertEquals(54, e.initialDeck.size)
        // 无重复牌
        assertEquals(54, e.initialDeck.toSet().size)
    }

    @Test
    fun wild_mode_has_wild_card() {
        val e = newEngine(GameMode.WILD)
        assertTrue(e.initialDeck.any { it.isWild })
        assertEquals(54, e.initialDeck.toSet().size)
    }

    @Test
    fun no_shuffle_mode_deals() {
        val e = newEngine(GameMode.NO_SHUFFLE)
        assertEquals(3, e.bottom.size)
        assertEquals(54, e.initialDeck.toSet().size)
    }

    @Test
    fun no_shuffle_changes_each_round() {
        // 同引擎实例连续开局：循环切牌应使各局分布不同（修复此前每局完全相同的问题）
        val e = GameEngine(GameMode.NO_SHUFFLE, Difficulty.NORMAL, Random(1))
        e.newGame()
        val first = e.hands.map { it.toList() }
        e.newGame()
        val second = e.hands.map { it.toList() }
        assertNotEquals(first, second)
    }

    @Test
    fun bidding_sets_landlord_and_bottom() {
        val e = newEngine()
        assertEquals(Phase.BID, e.phase)
        e.callBid(3) // 直接叫满，立即定地主
        assertEquals(Phase.PLAY, e.phase)
        val lord = e.landlord
        assertNotNull(lord)
        assertEquals(20, e.hands[lord!!].size) // 17 + 3 底牌
        assertEquals(lord, e.current)          // 地主先出
    }

    @Test
    fun play_rejects_wrong_player_and_empty() {
        val e = newEngine()
        e.callBid(3)
        val lord = e.landlord!!
        val other = (lord + 1) % 3
        // 非当前玩家不能出
        assertFalse(e.play(other, listOf(e.hands[other].first())))
        // 空牌不能出
        assertFalse(e.play(lord, emptyList()))
    }

    @Test
    fun cannot_pass_when_leading() {
        val e = newEngine()
        e.callBid(3)
        assertFalse(e.pass(e.current)) // 领出不允许不出
    }

    @Test
    fun endgame_preset_loads_solvable_and_playable() {
        val e = GameEngine(GameMode.ENDGAME, Difficulty.NORMAL, Random(1))
        e.newGame(1) // 第2关：玩家（0 家）为地主，随机发牌但保证可解
        assertEquals(Phase.PLAY, e.phase)
        assertEquals(0, e.landlord)
        assertEquals(0, e.current)

        // 残局每局随机发牌，但保证玩家（地主）存在必胜线
        assertTrue(EndgameSolver.canLandlordWin(e, Random(2)))
        // 玩家领出至少有一种合法走法
        assertTrue(e.legalMoves(0).isNotEmpty())
    }

    @Test
    fun played_cards_are_recorded() {
        val e = newEngine()
        e.callBid(3)
        val lord = e.landlord!!
        val card = e.hands[lord].first()
        assertTrue(e.play(lord, listOf(card)))
        assertTrue(e.playedCards.contains(card))
        assertNotNull(e.lastPlay)
        assertEquals(lord, e.lastPlayer)
    }

    @Test
    fun first_bidder_is_random_per_game() {
        // 每局单独随机首家，不应被硬编码为某一玩家（如总是玩家 0）
        val seen = mutableSetOf<Int>()
        repeat(30) { i ->
            val e = GameEngine(GameMode.CLASSIC, Difficulty.NORMAL, Random(i * 7L + 3L))
            e.newGame()
            seen.add(e.current)
        }
        assertEquals("首家叫分应每局随机，覆盖 0/1/2", 3, seen.size)
    }

    @Test
    fun farmer_teammate_finishing_counts_as_human_win() {
        // 回归：真人是农民时，队友(P2)先出完 = 农民阵营胜，应判定真人「赢」
        // （旧逻辑 winner==0 会误判为失败）
        val e = newEngine()
        e.callBid(3)
        e.landlord = 1                 // 强制地主为 P1，真人(P0)是农民
        e.phase = Phase.PLAY
        e.current = 2
        e.lastPlay = null
        e.hands[2].clear()
        e.hands[2].add(Card(3, SUIT_SPADE))
        assertTrue(e.play(2, listOf(Card(3, SUIT_SPADE))))

        assertEquals(Phase.OVER, e.phase)
        assertEquals(2, e.winner)
        assertTrue("队友先出完，真人所在农民阵营应算赢", e.humanSideWon())
        assertTrue("农民胜：真人也应加分", e.scores[0] > 0)
        assertTrue("农民胜：地主应扣分", e.scores[1] < 0)
        assertTrue(e.resultText.contains("农民胜"))
    }

    @Test
    fun landlord_human_lost_when_farmer_finishes() {
        // 真人是地主、农民先走完 → 应判定真人「输」
        val e = newEngine()
        e.callBid(3)
        e.landlord = 0
        e.phase = Phase.PLAY
        e.current = 1
        e.lastPlay = null
        e.hands[1].clear()
        e.hands[1].add(Card(3, SUIT_SPADE))
        assertTrue(e.play(1, listOf(Card(3, SUIT_SPADE))))

        assertEquals(Phase.OVER, e.phase)
        assertEquals(1, e.winner)
        assertFalse("地主(真人)被农民走完应算输", e.humanSideWon())
        assertTrue("地主败：真人应扣分", e.scores[0] < 0)
    }

    @Test
    fun wild_ambiguity_offers_bomb_and_triplet() {
        // 癞子模式：3 张真 9 + 1 张癞(本点数 9) 既可是「三带一」也可是「软炸」。
        // alternatives 应给出 ≥2 种解释，且 playExact(炸弹) 能按炸弹出。
        val e = GameEngine(GameMode.WILD, Difficulty.NORMAL, Random(1))
        e.newGame()
        e.laiziRank = 9
        e.phase = Phase.PLAY
        e.current = 0
        e.lastPlay = null
        e.landlord = 0
        val cards = listOf(
            Card(9, SUIT_SPADE), Card(9, SUIT_HEART), Card(9, SUIT_CLUB),
            Card(9, SUIT_DIAMOND, isWild = true)
        )
        e.hands[0].clear()
        e.hands[0].addAll(cards)

        val opts = e.alternatives(0, cards)
        assertTrue("癞子 3+1 应存在歧义（三带一 / 软炸）", opts.size >= 2)
        val hasBomb = opts.any { it.isBomb && it.bombKind == BombKind.SOFT }
        val hasTriplet = opts.any { it.type == PatternType.TRIPLE_WITH_SINGLE }
        assertTrue("应包含软炸解释", hasBomb)
        assertTrue("应包含三带一解释", hasTriplet)

        // 指定出「软炸」
        val bomb = opts.first { it.isBomb && it.bombKind == BombKind.SOFT }
        assertTrue("playExact(软炸) 应成功", e.play(0, bomb))
        assertTrue("出的应为炸弹", e.lastPlay!!.isBomb)
        assertEquals(BombKind.SOFT, e.lastPlay!!.bombKind)
    }
}

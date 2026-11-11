package com.example.doudizhu.domain

import org.junit.Assert.*
import org.junit.Test

class CardPatternTest {

    private fun c(rank: Int, suit: Int = 0) = Card(rank, suit)
    private fun w(rank: Int, suit: Int = 0) = Card(rank, suit, isWild = true)
    private fun rep(rank: Int, n: Int) = List(n) { c(rank, it) }

    @Test
    fun single_pair_triple() {
        assertEquals(PatternType.SINGLE, recognize(listOf(c(5)))!!.type)
        assertEquals(PatternType.PAIR, recognize(rep(5, 2))!!.type)
        assertEquals(PatternType.TRIPLE, recognize(rep(5, 3))!!.type)
    }

    @Test
    fun bomb_and_rocket() {
        assertEquals(PatternType.BOMB, recognize(rep(7, 4))!!.type)
        assertEquals(PatternType.ROCKET, recognize(listOf(c(16), c(17)))!!.type)
    }

    @Test
    fun triple_with_attachments() {
        assertEquals(PatternType.TRIPLE_WITH_SINGLE, recognize(rep(5, 3) + listOf(c(9)))!!.type)
        assertEquals(PatternType.TRIPLE_WITH_PAIR, recognize(rep(5, 3) + rep(9, 2))!!.type)
    }

    @Test
    fun straight_valid_and_invalid() {
        val s = recognize((3..7).map { c(it) })
        assertEquals(PatternType.STRAIGHT, s!!.type)
        assertEquals(5, s.length)
        // 含 2（rank15）不能成顺子
        assertNull(recognize((11..14).map { c(it) } + listOf(c(15))))
        // 长度不足 5 不是顺子
        assertNull(recognize((3..6).map { c(it) }))
    }

    @Test
    fun double_straight() {
        val ds = recognize((3..5).flatMap { rep(it, 2) })
        assertEquals(PatternType.DOUBLE_STRAIGHT, ds!!.type)
        assertEquals(3, ds.length)
    }

    @Test
    fun plane() {
        val p = recognize(rep(3, 3) + rep(4, 3))
        assertEquals(PatternType.PLANE, p!!.type)
        assertEquals(2, p.length)
        val ps = recognize(rep(3, 3) + rep(4, 3) + listOf(c(7), c(8)))
        assertEquals(PatternType.PLANE_WITH_SINGLES, ps!!.type)
    }

    @Test
    fun can_beat_rules() {
        val triple = recognize(rep(5, 3))!!
        val bomb = recognize(rep(9, 4))!!
        val rocket = recognize(listOf(c(16), c(17)))!!
        assertTrue(GameRules.canBeat(triple, bomb))
        assertTrue(GameRules.canBeat(bomb, rocket))
        assertFalse(GameRules.canBeat(rocket, bomb))
        val tripleHigh = recognize(rep(8, 3))!!
        assertTrue(GameRules.canBeat(triple, tripleHigh))
        assertFalse(GameRules.canBeat(tripleHigh, triple))
        // 不同型不能压
        assertFalse(GameRules.canBeat(triple, tripleHigh.copy(type = PatternType.PAIR)))
    }

    @Test
    fun wild_interpretation() {
        // 三张 5 + 一张癞子：既可作软炸，也可作三带一
        val cards = rep(5, 3) + listOf(w(5))
        val results = interpret(cards)
        assertTrue(results.isNotEmpty())
        assertTrue(results.any { it.type == PatternType.TRIPLE_WITH_SINGLE } ||
                   results.any { it.type == PatternType.BOMB })
    }

    @Test
    fun single_wild_is_face_rank_only() {
        // 单张癞子（本点数 7）只能当 7，不能当万能牌
        val results = interpret(listOf(w(7)))
        assertEquals(1, results.size)
        assertEquals(7, results[0].rank)
        assertEquals(PatternType.SINGLE, results[0].type)
        // 癞子 7 压不过单张 9，但能压单张 5
        val single7 = results[0]
        val single9 = recognize(listOf(c(9)))!!
        val single5 = recognize(listOf(c(5)))!!
        assertFalse(GameRules.canBeat(single9, single7))
        assertTrue(GameRules.canBeat(single5, single7))
    }

    @Test
    fun laizi_deal_produces_four_wilds() {
        val deal = Deck.deal(3, wildRank = 7, java.util.Random(1))
        val all = deal.hands.flatten() + deal.bottom
        assertEquals(4, all.count { it.isWild })
        assertTrue(all.filter { it.isWild }.all { it.rank == 7 })
        assertEquals(54, all.size)
    }

    @Test
    fun bomb_kind_classification() {
        // 硬炸：四张真 5
        val hard = CardPattern(PatternType.BOMB, 5, 1, rep(5, 4), BombKind.HARD)
        assertEquals(BombKind.HARD, hard.bombKind)
        // 软炸：三张真 5 + 一张癞子 5
        val soft = CardPattern(PatternType.BOMB, 5, 1, rep(5, 3) + listOf(w(5)), BombKind.SOFT)
        assertEquals(BombKind.SOFT, soft.bombKind)
        // 纯癞子炸：四张癞子
        val pure = CardPattern(PatternType.BOMB, 5, 1, listOf(w(5), w(5), w(5), w(5)), BombKind.PURE)
        assertEquals(BombKind.PURE, pure.bombKind)
    }

    @Test
    fun bomb_ordering_soft_hard_pure_long() {
        val soft4 = CardPattern(PatternType.BOMB, 5, 1, List(4) { c(5) }, BombKind.SOFT)
        val hard4 = CardPattern(PatternType.BOMB, 5, 1, List(4) { c(5) }, BombKind.HARD)
        val pure4 = CardPattern(PatternType.BOMB, 5, 1, listOf(w(5), w(5), w(5), w(5)), BombKind.PURE)
        val soft5 = CardPattern(PatternType.BOMB, 6, 1, List(5) { c(6) }, BombKind.SOFT)
        // 四软 < 四硬 < 四癞子 < 五软
        assertTrue(GameRules.canBeat(soft4, hard4))
        assertTrue(GameRules.canBeat(hard4, pure4))
        assertTrue(GameRules.canBeat(pure4, soft5))
        assertFalse(GameRules.canBeat(hard4, soft4))
    }

    @Test
    fun bomb_multiplier_by_kind() {
        val soft4 = CardPattern(PatternType.BOMB, 5, 1, List(4) { c(5) }, BombKind.SOFT)
        val hard4 = CardPattern(PatternType.BOMB, 5, 1, List(4) { c(5) }, BombKind.HARD)
        val pure4 = CardPattern(PatternType.BOMB, 5, 1, listOf(w(5), w(5), w(5), w(5)), BombKind.PURE)
        val rocket = CardPattern(PatternType.ROCKET, 17, 1, listOf(c(16), c(17)))
        assertEquals(2, GameRules.bombMultiplier(soft4))
        assertEquals(4, GameRules.bombMultiplier(hard4))
        assertEquals(4, GameRules.bombMultiplier(pure4))
        assertEquals(4, GameRules.bombMultiplier(rocket))
    }

    @Test
    fun move_generator_basic() {
        val hand = rep(3, 3) + rep(4, 2) + rep(9, 4) + listOf(c(16), c(17)) + rep(6, 1)
        val moves = MoveGenerator.generateAllMoves(hand)
        assertTrue(moves.any { it.type == PatternType.TRIPLE })
        assertTrue(moves.any { it.type == PatternType.BOMB })
        assertTrue(moves.any { it.type == PatternType.ROCKET })
        assertTrue(moves.any { it.type == PatternType.PAIR })
    }
}

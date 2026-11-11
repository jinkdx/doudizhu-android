package com.example.doudizhu.domain

/**
 * 牌型比较与倍数规则。
 */
object GameRules {

    /**
     * cur 是否能压过 prev。
     * - 王炸最大；
     * - 炸弹可压非炸弹；炸弹之间按层级比较
     *   （四软 < 四硬 < 四癞子 < 五软 < 五癞子 < … < 八软 < 王炸）；
     * - 其余必须同型、同长度、主牌更大。
     */
    fun canBeat(prev: CardPattern, cur: CardPattern): Boolean {
        if (cur.isRocket) return true
        if (prev.isRocket) return false
        val curBomb = cur.isBombLike
        val prevBomb = prev.isBombLike
        if (curBomb && prevBomb) return bombKey(cur) > bombKey(prev)
        if (curBomb) return true
        if (prevBomb) return false
        if (cur.type != prev.type) return false
        if (cur.length != prev.length) return false
        return cur.rank > prev.rank
    }

    /**
     * 炸弹层级键（越大越强）：
     * 四软(0) < 四硬(1) < 四癞子(2) < 五软(5) < 六软(7) < 七软(9) < 八软(11)。
     * 同层级内再用点数 rank 区分大小。
     */
    private fun bombKey(p: CardPattern): Int {
        val tier = when {
            p.bombKind == BombKind.PURE && p.cards.size == 4 -> 2
            p.bombKind == BombKind.HARD && p.cards.size == 4 -> 1
            p.bombKind == BombKind.SOFT && p.cards.size == 4 -> 0
            p.bombKind == BombKind.SOFT -> 2 * (p.cards.size - 4) + 3
            else -> 0
        }
        return tier * 100 + p.rank
    }

    /** 给定的一手牌中，是否存在能压过 prev 的牌型（用于 AI/提示）。 */
    fun anyBeats(moves: List<CardPattern>, prev: CardPattern): Boolean =
        moves.any { canBeat(prev, it) }

    /**
     * 计算本局倍数增量（欢乐斗地主癞子场）：
     * 软炸 ×2、硬炸 ×4、纯癞子炸 ×4、王炸 ×4。
     */
    fun bombMultiplier(pattern: CardPattern): Int =
        when {
            pattern.isRocket -> 4
            pattern.bombKind == BombKind.PURE -> 4
            pattern.bombKind == BombKind.SOFT -> 2
            pattern.bombKind == BombKind.HARD -> 4
            else -> 1
        }

    /** 是否春天：地主出完且农民一张未出（或反之）。 */
    fun isSpring(landlordPlayedAll: Boolean, farmerPlayedAny: Boolean): Boolean =
        landlordPlayedAll && !farmerPlayedAny
}

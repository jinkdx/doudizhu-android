package com.example.doudizhu.domain

/**
 * 合法出牌生成器：从一手牌枚举所有可出的牌型，供 AI 决策与“提示”使用。
 * 同时支持经典（无癞子）与百变（癞子）模式。
 *
 * 说明：为控制复杂度，M2 的 AI 生成覆盖单/对/三/三带/炸弹/王炸/顺子/连对；
 * 飞机类由玩家手动选择（引擎 [interpret] 仍可识别），AI 在 M3 会补齐飞机生成。
 */
object MoveGenerator {

    private data class HandIndex(
        val byRank: Map<Int, List<Card>>,
        val wilds: List<Card>
    ) {
        fun get(rank: Int, k: Int): List<Card>? {
            val l = byRank[rank] ?: return null
            return if (l.size >= k) l.take(k) else null
        }
        fun getWild(k: Int): List<Card>? = if (wilds.size >= k) wilds.take(k) else null
        val wildCount: Int get() = wilds.size
    }

    private fun index(hand: List<Card>): HandIndex {
        val wilds = hand.filter { it.isWild }
        val byRank = hand.filter { !it.isWild }
            .groupBy { it.rank }
            .mapValues { it.value.sortedBy { c -> c.rank } }
        return HandIndex(byRank, wilds)
    }

    fun generateAllMoves(hand: List<Card>): List<CardPattern> {
        val idx = index(hand)
        val moves = mutableListOf<CardPattern>()
        val add: (List<Card>) -> Unit = { cards -> recognize(cards)?.let { moves.add(it) } }

        // 单张（含癞子单）
        for (c in hand) add(listOf(c))

        // 对子
        for ((rank, list) in idx.byRank) {
            if (list.size >= 2) add(list.take(2))
            if (list.size >= 1 && idx.wildCount >= 1) add(list.take(1) + idx.wilds.take(1))
        }
        if (idx.wildCount >= 2) add(idx.wilds.take(2))

        // 三张 / 三带一 / 三带二
        for ((rank, list) in idx.byRank) {
            val tripleSources = mutableListOf<List<Card>>()
            if (list.size >= 3) tripleSources.add(list.take(3))
            if (list.size >= 2 && idx.wildCount >= 1) tripleSources.add(list.take(2) + idx.wilds.take(1))
            if (list.size >= 1 && idx.wildCount >= 2) tripleSources.add(list.take(1) + idx.wilds.take(2))
            for (triple in tripleSources) {
                add(triple)
                // 三带一：最小的剩余单张
                val single = pickSingle(idx, excludeRanks = setOf(rank), excludeCards = triple.toSet())
                if (single != null) add(triple + single)
                // 三带二：最小的剩余对子
                val pair = pickPair(idx, excludeRanks = setOf(rank), excludeCards = triple.toSet())
                if (pair != null) add(triple + pair)
            }
        }

        // 炸弹（软/硬/纯癞子炸，含 5~8 张长炸）
        val w = idx.wildCount
        // 硬炸：4 张同点真牌
        for ((rank, list) in idx.byRank) {
            if (list.size >= 4) moves.add(
                CardPattern(PatternType.BOMB, rank, 1, list.take(4), BombKind.HARD)
            )
        }
        // 软炸：k 张真牌 + ww 张癞子（1<=ww，4<=k+ww<=8）
        for ((rank, list) in idx.byRank) {
            val maxK = list.size.coerceAtMost(4)
            for (k in 1..maxK) {
                for (ww in 1..w) {
                    val size = k + ww
                    if (size >= 4 && size <= 8) {
                        moves.add(
                            CardPattern(
                                PatternType.BOMB, rank, 1,
                                list.take(k) + idx.wilds.take(ww), BombKind.SOFT
                            )
                        )
                    }
                }
            }
        }
        // 纯癞子炸：4 张癞子
        if (w >= 4) moves.add(
            CardPattern(PatternType.BOMB, idx.wilds.first().rank, 1, idx.wilds.take(4), BombKind.PURE)
        )

        // 王炸
        val small = idx.byRank[RANK_SMALL_JOKER]
        val big = idx.byRank[RANK_BIG_JOKER]
        if (small != null && big != null && small.isNotEmpty() && big.isNotEmpty()) {
            add(listOf(small.first(), big.first()))
        }

        // 顺子（含癞子补位）
        generateChains(idx, pairMode = false) { add(it) }
        // 连对（含癞子补位）
        generateChains(idx, pairMode = true) { add(it) }

        return moves.distinct()
    }

    /** 跟牌：返回所有能压过 prev 的合法出牌。prev 为 null 表示领出（返回全部）。 */
    fun generateBeats(hand: List<Card>, prev: CardPattern?): List<CardPattern> {
        val all = generateAllMoves(hand)
        if (prev == null) return all
        return all.filter { GameRules.canBeat(prev, it) }
    }

    /**
     * 选"带牌"用的单张：优先**点数最小的散牌**，绝不把 2/王 当带牌送出去。
     *
     * 注意：手牌是降序排列的，直接遍历 byRank 会先拿到 2/王 之类的大牌，
     * 这正是"三带一把大牌带出去"的原因。这里显式按点数升序挑选：
     *   ① 该点数只有 1 张的真散牌（不拆散自己的对子/三张），点数最小；
     *   ② 退而求其次：点数最小的真牌（仍避开 2/王）；
     *   ③ 只有手里全是 2/王 时才动用大牌；最后才考虑癞子（癞子留着做炸/补顺更值）。
     */
    private fun pickSingle(idx: HandIndex, excludeRanks: Set<Int>, excludeCards: Set<Card>): List<Card>? {
        val real = idx.byRank.entries
            .filter { it.key !in excludeRanks }
            .flatMap { (_, list) -> list }
            .filter { it !in excludeCards }
            // 大牌（2/王）排到最后，小牌在前并按点数升序
            .sortedWith(compareBy<Card>({ if (it.rank >= 15) 1 else 0 }, { it.rank }))
        if (real.isNotEmpty()) {
            val loose = real.firstOrNull { (idx.byRank[it.rank]?.size ?: 0) == 1 && it.rank < 15 }
            return listOf(loose ?: real.first())
        }
        return if (idx.wildCount >= 1) idx.wilds.take(1) else null
    }

    /**
     * 选"带牌"用的对子：按点数升序取最小的一对，并避开 A 对/2 对（要留着控场）。
     * 实在没有真对子才用两张癞子。
     */
    private fun pickPair(idx: HandIndex, excludeRanks: Set<Int>, excludeCards: Set<Card>): List<Card>? {
        val pairs = idx.byRank.entries
            .filter { it.key !in excludeRanks && it.value.size >= 2 }
            .sortedBy { it.key }
        val cheap = pairs.firstOrNull { it.key < 14 }          // A(14)/2(15) 对不当带牌
        if (cheap != null) return cheap.value.take(2)
        if (pairs.isNotEmpty()) return pairs.first().value.take(2)
        return if (idx.wildCount >= 2) idx.wilds.take(2) else null
    }

    /** 生成顺子（pairMode=false）或连对（pairMode=true），用癞子补位。 */
    private fun generateChains(idx: HandIndex, pairMode: Boolean, emit: (List<Card>) -> Unit) {
        val per = if (pairMode) 2 else 1
        val minLen = if (pairMode) 3 else 5
        for (start in 3..(RANK_MAX_CHAIN - minLen + 1)) {
            for (len in minLen..(RANK_MAX_CHAIN - start + 1)) {
                val end = start + len - 1
                val selected = mutableListOf<Card>()
                var needWild = 0
                var ok = true
                for (r in start..end) {
                    val got = idx.get(r, per)
                    if (got != null) selected.addAll(got)
                    else {
                        if (idx.wildCount - needWild >= per) needWild += per
                        else { ok = false; break }
                    }
                }
                if (!ok) continue
                if (needWild > 0) selected.addAll(idx.wilds.take(needWild))
                emit(selected)
            }
        }
    }
}

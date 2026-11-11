package com.example.doudizhu.domain

/**
 * 牌型定义与识别（支持癞子/百变通配）。
 *
 * 识别入口：
 *  - [recognize]：返回首个合法牌型（经典模式够用）。
 *  - [interpret]：返回所有合法解释（癞子模式下一手牌可能有多种含义）。
 */
enum class PatternType {
    SINGLE,                 // 单张
    PAIR,                   // 对子
    TRIPLE,                 // 三张
    TRIPLE_WITH_SINGLE,     // 三带一
    TRIPLE_WITH_PAIR,       // 三带二
    STRAIGHT,               // 顺子（>=5 连单）
    DOUBLE_STRAIGHT,        // 连对（>=3 连对）
    PLANE,                  // 飞机（>=2 连三，不带）
    PLANE_WITH_SINGLES,     // 飞机带单
    PLANE_WITH_PAIRS,       // 飞机带对
    FOUR_WITH_TWO_SINGLES,  // 四带二（两单）
    FOUR_WITH_TWO_PAIRS,    // 四带两对
    BOMB,                   // 炸弹（四张及以上）
    ROCKET                  // 王炸（双王）
}

/** 炸弹类型（用于大小关系与倍数分级）。 */
enum class BombKind {
    NONE,   // 非炸弹
    HARD,   // 硬炸：四张同点真牌
    SOFT,   // 软炸：癞子 + 真牌凑成（含 5 张及以上长炸）
    PURE    // 纯癞子炸：四张癞子
}

data class CardPattern(
    val type: PatternType,
    val rank: Int,     // 主牌点数（用于同型比较）
    val length: Int,   // 序列长度（顺子/连对/飞机用）
    val cards: List<Card>,
    val bombKind: BombKind = BombKind.NONE
) {
    val isBomb: Boolean get() = type == PatternType.BOMB
    val isRocket: Boolean get() = type == PatternType.ROCKET
    val isBombLike: Boolean get() = isBomb || isRocket
}

/** 把一组牌转换为 rank->数量 的计数表（忽略癞子），仅统计普通牌。 */
private fun toCounts(cards: List<Card>): MutableMap<Int, Int> {
    val m = mutableMapOf<Int, Int>()
    for (c in cards) if (!c.isWild) m[c.rank] = m.getOrDefault(c.rank, 0) + 1
    return m
}

/** 连续牌型判定：ranks 是否严格递增 1。 */
private fun isConsecutive(ranks: List<Int>): Boolean {
    if (ranks.size < 2) return false
    for (i in 1 until ranks.size) if (ranks[i] != ranks[i - 1] + 1) return false
    return true
}

/**
 * 在“已解析的计数表”上匹配牌型（不含癞子逻辑，纯计数匹配）。
 * @param counts rank->数量（已含癞子赋值后的完整计数）
 * @param cards 原始牌列表（用于回填到 CardPattern）
 */
private fun matchResolved(counts: Map<Int, Int>, cards: List<Card>): CardPattern? {
    val n = counts.values.sum()
    if (n == 0) return null
    val ranks = counts.keys.sorted()
    val countList = counts.values.sorted()

    // 王炸
    if (n == 2 && counts[RANK_SMALL_JOKER] == 1 && counts[RANK_BIG_JOKER] == 1) {
        return CardPattern(PatternType.ROCKET, RANK_BIG_JOKER, 1, cards)
    }

    val wildInCards = cards.count { it.isWild }
    val allWild = wildInCards == cards.size

    // 纯癞子炸弹：全部为癞子且 >=4 张（一局最多 4 张癞子）
    if (allWild && n >= 4) {
        return CardPattern(PatternType.BOMB, cards.first().rank, 1, cards, BombKind.PURE)
    }

    // 炸弹 / 长炸弹：所有牌同点数且 >=4 张（癞子参与则软炸）
    if (ranks.size == 1 && n >= 4) {
        val r = ranks[0]
        val kind = if (wildInCards > 0) BombKind.SOFT else BombKind.HARD
        return CardPattern(PatternType.BOMB, r, 1, cards, kind)
    }

    if (n == 1) return CardPattern(PatternType.SINGLE, ranks[0], 1, cards)
    if (n == 2 && countList == listOf(2)) return CardPattern(PatternType.PAIR, ranks[0], 1, cards)
    if (n == 3 && countList == listOf(3)) return CardPattern(PatternType.TRIPLE, ranks[0], 1, cards)
    if (n == 4 && countList == listOf(1, 3)) {
        val r = counts.filterValues { it == 3 }.keys.first()
        return CardPattern(PatternType.TRIPLE_WITH_SINGLE, r, 1, cards)
    }
    if (n == 5 && countList == listOf(2, 3)) {
        val r = counts.filterValues { it == 3 }.keys.first()
        return CardPattern(PatternType.TRIPLE_WITH_PAIR, r, 1, cards)
    }
    if (n == 6 && countList == listOf(1, 1, 4)) {
        val r = counts.filterValues { it == 4 }.keys.first()
        return CardPattern(PatternType.FOUR_WITH_TWO_SINGLES, r, 1, cards)
    }
    if (n == 8 && countList == listOf(2, 2, 4)) {
        val r = counts.filterValues { it == 4 }.keys.first()
        return CardPattern(PatternType.FOUR_WITH_TWO_PAIRS, r, 1, cards)
    }
    // 顺子
    if (n >= 5 && countList.all { it == 1 } && isConsecutive(ranks) && ranks.maxOrNull()!! <= RANK_MAX_CHAIN) {
        return CardPattern(PatternType.STRAIGHT, ranks.last(), n, cards)
    }
    // 连对
    if (n >= 6 && countList.all { it == 2 } && isConsecutive(ranks) && ranks.maxOrNull()!! <= RANK_MAX_CHAIN) {
        return CardPattern(PatternType.DOUBLE_STRAIGHT, ranks.last(), ranks.size, cards)
    }
    // 飞机（连续三张）
    val tripleRanks = ranks.filter { counts[it]!! >= 3 }
    if (tripleRanks.size >= 2 && isConsecutive(tripleRanks) && tripleRanks.maxOrNull()!! <= RANK_MAX_CHAIN) {
        val k = tripleRanks.size
        val consumed = 3 * k
        val leftover = n - consumed
        val remaining = counts.mapValues { (rk, c) -> if (rk in tripleRanks) c - 3 else c }
        return when {
            leftover == 0 ->
                CardPattern(PatternType.PLANE, tripleRanks.last(), k, cards)
            leftover == k && remaining.values.all { it in 0..2 } && remaining.values.sum() == k ->
                CardPattern(PatternType.PLANE_WITH_SINGLES, tripleRanks.last(), k, cards)
            leftover == 2 * k && remaining.values.all { it == 0 || it == 2 } && remaining.values.sum() == 2 * k ->
                CardPattern(PatternType.PLANE_WITH_PAIRS, tripleRanks.last(), k, cards)
            else -> null
        }
    }
    return null
}

/** 返回一手牌的所有合法牌型解释（癞子模式下可能多个）。 */
fun interpret(cards: List<Card>): List<CardPattern> {
    if (cards.isEmpty()) return emptyList()
    val wilds = cards.filter { it.isWild }
    val normals = cards.filter { !it.isWild }
    if (wilds.isEmpty()) {
        return matchResolved(toCounts(normals), cards)?.let { listOf(it) } ?: emptyList()
    }
    // 单张癞子：严格只当本点数（欢乐斗地主规则：癞子单独出不能当万能牌）
    if (wilds.size == 1 && normals.isEmpty()) {
        return listOf(CardPattern(PatternType.SINGLE, wilds[0].rank, 1, cards))
    }
    // 癞子：枚举每个癞子可替代的普通点数（3..15），暴力求所有合法解释
    val base = toCounts(normals)
    val results = mutableListOf<CardPattern>()
    val wildN = wilds.size
    val targets = (3..15).toList()
    fun rec(idx: Int, acc: MutableMap<Int, Int>) {
        if (idx == wildN) {
            matchResolved(acc, cards)?.let {
                if (results.none { p -> p.type == it.type && p.rank == it.rank && p.length == it.length }) {
                    results.add(it)
                }
            }
            return
        }
        for (t in targets) {
            acc[t] = acc.getOrDefault(t, 0) + 1
            rec(idx + 1, acc)
            acc[t] = acc.getOrDefault(t, 0) - 1
            if (acc[t] == 0) acc.remove(t)
        }
    }
    rec(0, base)
    return results
}

/** 返回首个合法牌型（经典模式便捷方法）。 */
fun recognize(cards: List<Card>): CardPattern? = interpret(cards).firstOrNull()

/** 点数 → 中文/字母标签（大王/小王/J/Q/K/A/2）。 */
private fun rankLabel(r: Int): String = when (r) {
    17 -> "大王"; 16 -> "小王"
    11 -> "J"; 12 -> "Q"; 13 -> "K"; 14 -> "A"; 15 -> "2"
    else -> r.toString()
}

/** 牌型的中文简述，用于「歧义选择」弹窗（如：三带一 9 / 软炸 9）。 */
fun CardPattern.describe(): String {
    val rl = rankLabel(rank)
    return when (type) {
        PatternType.SINGLE -> "单张 $rl"
        PatternType.PAIR -> "对子 $rl"
        PatternType.TRIPLE -> "三张 $rl"
        PatternType.TRIPLE_WITH_SINGLE -> "三带一 $rl"
        PatternType.TRIPLE_WITH_PAIR -> "三带二 $rl"
        PatternType.STRAIGHT -> "${length}连顺"
        PatternType.DOUBLE_STRAIGHT -> "${length}连对"
        PatternType.PLANE -> "${length}飞机"
        PatternType.PLANE_WITH_SINGLES -> "${length}飞机带单"
        PatternType.PLANE_WITH_PAIRS -> "${length}飞机带对"
        PatternType.FOUR_WITH_TWO_SINGLES -> "四带二 $rl"
        PatternType.FOUR_WITH_TWO_PAIRS -> "四带两对 $rl"
        PatternType.BOMB -> when (bombKind) {
            BombKind.HARD -> "炸弹 $rl"
            BombKind.SOFT -> "软炸 $rl"
            BombKind.PURE -> "纯癞子炸 $rl"
            else -> "炸弹 $rl"
        }
        PatternType.ROCKET -> "王炸"
    }
}

package com.example.doudizhu.domain

/**
 * 扑克牌模型（纯 Kotlin，与 UI 无关，可单元测试）。
 *
 * 点数权重 rank：
 *   3..10 -> 自身数值
 *   J=11, Q=12, K=13, A=14, 2=15
 *   小王=16, 大王=17（王无花色）
 */
const val RANK_SMALL_JOKER = 16
const val RANK_BIG_JOKER = 17

const val SUIT_SPADE = 0
const val SUIT_HEART = 1
const val SUIT_CLUB = 2
const val SUIT_DIAMOND = 3
const val SUIT_NONE = -1

/** 可用于顺子/连对的最大点数（A=14），2 与王不参与连续牌型。 */
const val RANK_MAX_CHAIN = 14

data class Card(
    val rank: Int,
    val suit: Int = SUIT_NONE,
    val isWild: Boolean = false
) : Comparable<Card> {

    val isJoker: Boolean get() = rank >= RANK_SMALL_JOKER && !isWild

    /** 癞子（百变牌）：保留其本点数 rank，仅用 isWild 标记，因此单张癞子即本点数单牌。 */
    val display: String
        get() = when {
            isWild -> {
                val r = when (rank) {
                    11 -> "J"; 12 -> "Q"; 13 -> "K"; 14 -> "A"; 15 -> "2"
                    else -> rank.toString()
                }
                "癞$r"
            }
            rank == RANK_SMALL_JOKER -> "🃏小"
            rank == RANK_BIG_JOKER -> "🃏大"
            else -> {
                val r = when (rank) {
                    11 -> "J"; 12 -> "Q"; 13 -> "K"; 14 -> "A"; 15 -> "2"
                    else -> rank.toString()
                }
                val s = when (suit) {
                    SUIT_SPADE -> "♠"; SUIT_HEART -> "♥"
                    SUIT_CLUB -> "♣"; else -> "♦"
                }
                s + r
            }
        }

    override fun compareTo(other: Card): Int = rank.compareTo(other.rank)
}

/** 癞子（百变牌）曾用的占位 rank 值；现已改为用 [Card.isWild] 标记、保留本点数。 */
const val WILD_RANK = 100

object Deck {
    /** 生成一副标准 54 张牌（不含癞子）。 */
    fun standard(): List<Card> {
        val cards = mutableListOf<Card>()
        for (suit in listOf(SUIT_SPADE, SUIT_HEART, SUIT_CLUB, SUIT_DIAMOND)) {
            for (rank in 3..15) {
                cards.add(Card(rank, suit))
            }
        }
        cards.add(Card(RANK_SMALL_JOKER))
        cards.add(Card(RANK_BIG_JOKER))
        return cards
    }

    /**
     * 洗牌发牌。
     * @param wildRank 癞子点数（百变玩法）：该点数全部 4 张牌变为癞子（保留本点数/花色）。
     *                 null 表示经典玩法、无癞子。
     * @param rng 可注入随机源，便于测试。
     */
    fun deal(
        players: Int = 3,
        wildRank: Int? = null,
        rng: java.util.Random = java.util.Random()
    ): DealResult {
        val base = standard().toMutableList()
        val wilds = mutableListOf<Card>()
        if (wildRank != null) {
            // 该点数全部 4 张牌变为癞子（欢乐斗地主规则：点数相同的 4 张都为癞子）
            val it = base.listIterator()
            while (it.hasNext()) {
                val c = it.next()
                if (c.rank == wildRank) {
                    wilds.add(Card(c.rank, c.suit, isWild = true))
                    it.remove()
                }
            }
        }
        val all = (base + wilds).shuffled(rng)
        val hands = List(players) { mutableListOf<Card>() }
        var i = 0
        // 每人 17 张（3 人），其余 3 张作底牌
        val perPlayer = if (players == 3) 17 else all.size / players
        while (i < perPlayer * players && i < all.size) {
            hands[i % players].add(all[i])
            i++
        }
        val bottom = all.drop(perPlayer * players)
        return DealResult(hands.map { it.sortedDescending() }, bottom.sortedDescending(), wilds)
    }
}

data class DealResult(
    val hands: List<List<Card>>,
    val bottom: List<Card>,
    val wilds: List<Card>
)

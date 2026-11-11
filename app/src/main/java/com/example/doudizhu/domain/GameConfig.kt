package com.example.doudizhu.domain

import java.util.Random

/**
 * 玩法模式与难度。
 */
enum class GameMode { CLASSIC, WILD, NO_SHUFFLE, ENDGAME }
enum class Difficulty { EASY, NORMAL, HARD }

enum class Role { LANDLORD, FARMER }

/**
 * 游戏阶段。
 */
enum class Phase { DEAL, BID, PLAY, OVER }

/**
 * 一局残局预设（ENDGAME 模式用）。
 */
data class EndgamePreset(
    val name: String,
    val hands: List<List<Card>>, // 3 家手牌（玩家固定为第 0 家）
    val bottom: List<Card>,
    val landlord: Int             // 预设地主
)

object EndgamePresets {
    /** 残局主题（关卡名，固定不变）：每关只决定「教学主题」，牌局每次随机生成。 */
    val themeNames: List<String> = listOf(
        "第1关 农民配合",
        "第2关 顺子冲刺",
        "第3关 炸弹开局",
        "第4关 三带收官",
        "第5关 连对突破",
        "第6关 王炸压轴"
    )

    /** 生成重试次数：连续多次都不可解时回退到手搓固定残局，保证永不发死局。 */
    private const val RETRY = 80

    private fun card(vararg specs: Pair<Int, Int>): List<Card> =
        specs.map { (rank, suit) -> Card(rank, suit) }

    /**
     * 按主题随机生成一副残局（玩家恒为地主，索引 0）：
     * - 先抽走该主题的标志性牌（炸弹 / 顺子 / 王炸 等）给地主；
     * - 剩余牌按点数升序，两家农民取最小（偏弱），地主补牌取最大（偏强），提高可解率；
     * - 既保留主题签名，又每次牌局不同。
     */
    private fun buildRandom(index: Int, rng: Random): EndgamePreset {
        val name = themeNames[index]
        val pool = Deck.standard().shuffled(rng).toMutableList()
        fun take(rank: Int, suit: Int): Card =
            pool.first { it.rank == rank && it.suit == suit }.also { pool.remove(it) }
        fun takeAny(): Card = pool.removeAt(0)

        val landlord = mutableListOf<Card>()
        val f1 = mutableListOf<Card>()
        val f2 = mutableListOf<Card>()

        when (index) {
            0 -> { // 农民配合：地主持一个炸弹 + 少量控牌，需要破两家农民的配合
                val r = 3 + rng.nextInt(13)
                for (s in 0..3) landlord.add(take(r, s))
                repeat(3) { landlord.add(takeAny()) }
            }
            1 -> { // 顺子冲刺：一条顺子（5~7 张）
                val len = 5 + rng.nextInt(3)
                val start = 3 + rng.nextInt(13 - len)
                for (k in 0 until len) landlord.add(take(start + k, rng.nextInt(4)))
                repeat(2) { landlord.add(takeAny()) }
            }
            2 -> { // 炸弹开局：四张同点炸弹
                val r = 3 + rng.nextInt(13)
                for (s in 0..3) landlord.add(take(r, s))
                repeat(2) { landlord.add(takeAny()) }
            }
            3 -> { // 三带收官：三张同点
                val r = 3 + rng.nextInt(13)
                for (s in 0..2) landlord.add(take(r, s))
                repeat(3) { landlord.add(takeAny()) }
            }
            4 -> { // 连对突破：2~3 组连续对子
                val n = 2 + rng.nextInt(2)
                val start = 3 + rng.nextInt(13 - n)
                for (k in 0 until n) {
                    val rk = start + k
                    val s1 = rng.nextInt(4)
                    var s2 = rng.nextInt(4)
                    while (s2 == s1) s2 = rng.nextInt(4)
                    landlord.add(take(rk, s1))
                    landlord.add(take(rk, s2))
                }
                repeat(2) { landlord.add(takeAny()) }
            }
            5 -> { // 王炸压轴：双王（火箭）
                landlord.add(take(RANK_SMALL_JOKER, SUIT_NONE))
                landlord.add(take(RANK_BIG_JOKER, SUIT_NONE))
                repeat(3) { landlord.add(takeAny()) }
            }
        }

        // 剩余牌按点数升序：农民取最小（偏弱），地主补牌取最大（偏强）
        val rest = pool.sortedBy { it.rank }.toMutableList()
        val fSize = 4 + rng.nextInt(3) // 4~6 张
        repeat(fSize) { f1.add(rest.removeAt(0)) }
        repeat(fSize) { f2.add(rest.removeAt(0)) }
        val extra = when (index) { 0 -> 3; 1 -> 2; 2 -> 2; 3 -> 3; 4 -> 2; 5 -> 3; else -> 2 }
        repeat(extra) { landlord.add(rest.removeAt(rest.lastIndex)) }

        return EndgamePreset(name, listOf(landlord, f1, f2), emptyList(), 0)
    }

    /** 生成一副可解残局：随机生成 + 解法搜索校验，多次失败回退固定模板。 */
    fun buildPreset(index: Int, rng: Random): EndgamePreset {
        val theme = ((index % themeNames.size) + themeNames.size) % themeNames.size
        repeat(RETRY) {
            val p = buildRandom(theme, rng)
            if (isSolvable(p, rng)) return p
        }
        return fallbackPresets[theme]
    }

    /** 用轻量解法搜索校验：玩家（地主）是否存在必胜线。 */
    private fun isSolvable(p: EndgamePreset, rng: Random): Boolean {
        val eng = GameEngine(GameMode.ENDGAME, Difficulty.NORMAL, rng)
        eng.applyPreset(p)
        return EndgameSolver.canLandlordWin(eng, rng)
    }

    /**
     * 手搓固定残局（旧版），仅作生成失败时的回退模板，保证永不发死局。
     * 注意：第1关为「玩家=农民」的协作局（landlord=1），其余玩家=地主。
     */
    private val fallbackPresets: List<EndgamePreset> = listOf(
        EndgamePreset(
            name = "第1关 农民配合",
            hands = listOf(
                card(3 to 0, 3 to 1, 4 to 0, 5 to 0, 6 to 0, 7 to 0, 9 to 0, 9 to 1, 11 to 0, 15 to 0, 16 to 0),
                card(4 to 2, 5 to 2, 6 to 2, 7 to 2, 8 to 0, 8 to 1, 10 to 0, 10 to 1, 12 to 0, 13 to 0, 14 to 0, 15 to 1, 17 to 0),
                card(3 to 2, 3 to 3, 4 to 3, 8 to 2, 8 to 3, 9 to 2, 10 to 2, 11 to 1, 11 to 2, 12 to 1, 12 to 2, 13 to 1, 14 to 1, 15 to 2)
            ),
            bottom = card(2 to 2, 2 to 3, 6 to 3),
            landlord = 1
        ),
        EndgamePreset(
            name = "第2关 顺子冲刺",
            hands = listOf(
                card(3 to 0, 4 to 0, 5 to 0, 6 to 0, 7 to 0),
                card(8 to 0, 9 to 0, 10 to 0),
                card(11 to 0, 12 to 0, 13 to 0)
            ),
            bottom = emptyList(),
            landlord = 0
        ),
        EndgamePreset(
            name = "第3关 炸弹开局",
            hands = listOf(
                card(5 to 0, 5 to 1, 5 to 2, 5 to 3, 17 to -1),
                card(8 to 1, 9 to 1, 10 to 1, 11 to 1),
                card(12 to 1, 13 to 1, 14 to 1, 15 to 1)
            ),
            bottom = emptyList(),
            landlord = 0
        ),
        EndgamePreset(
            name = "第4关 三带收官",
            hands = listOf(
                card(8 to 0, 8 to 1, 8 to 2, 3 to 0),
                card(9 to 2, 10 to 2, 11 to 2, 12 to 2),
                card(13 to 2, 14 to 2, 15 to 2, 16 to -1)
            ),
            bottom = emptyList(),
            landlord = 0
        ),
        EndgamePreset(
            name = "第5关 连对突破",
            hands = listOf(
                card(3 to 0, 3 to 1, 4 to 0, 4 to 1, 5 to 0, 5 to 1),
                card(6 to 2, 6 to 3, 7 to 2, 7 to 3),
                card(9 to 2, 10 to 2, 11 to 2, 12 to 2)
            ),
            bottom = emptyList(),
            landlord = 0
        ),
        EndgamePreset(
            name = "第6关 王炸压轴",
            hands = listOf(
                card(16 to -1, 17 to -1, 15 to 0, 15 to 1),
                card(3 to 3, 4 to 3, 5 to 3, 6 to 3, 7 to 3),
                card(8 to 3, 9 to 3, 10 to 3, 11 to 3)
            ),
            bottom = emptyList(),
            landlord = 0
        )
    )
}

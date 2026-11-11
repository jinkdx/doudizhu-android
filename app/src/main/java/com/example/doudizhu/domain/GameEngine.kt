package com.example.doudizhu.domain

import java.util.Random

/**
 * 斗地主游戏状态机（纯 Kotlin，可单元测试，不依赖 Android）。
 *
 * 流程：发牌(DEAL) → 叫分(BID) → 出牌(PLAY) → 结算(OVER)
 * 玩家索引：0=真人，1、2=AI。
 */
class GameEngine(
    val mode: GameMode,
    val difficulty: Difficulty,
    private val rng: Random = Random()
) {
    var hands: MutableList<MutableList<Card>> = mutableListOf()
    var bottom: List<Card> = emptyList()
    var landlord: Int? = null
    var phase: Phase = Phase.DEAL
    var current: Int = 0
    var lastPlay: CardPattern? = null
    var lastPlayer: Int = -1
    var passCount: Int = 0
    var multiplier: Int = 1
    var baseBid: Int = 1

    var highestBid: Int = 0
    private var landlordCandidate: Int? = null
    private var bidOrder: List<Int> = emptyList()
    private var bidIndex: Int = 0

    var scores: MutableList<Int> = mutableListOf(0, 0, 0)
    val playedCards: MutableList<Card> = mutableListOf()
    /** 本局全部牌的集合（用于记牌器计算剩余）。 */
    var initialDeck: List<Card> = emptyList()
    /** 癞子点数（WILD 模式随机确定，最多 4 张癞子共享此点数）；非癞子模式为 null。 */
    var laiziRank: Int? = null
    var winner: Int? = null
    var resultText: String = ""
    var landlordPlayedCount: Int = 0
    var farmerPlayedAny: Boolean = false

    /**
     * 不洗牌模式：固定的确定性牌序（按点数分组、同点数内按花色固定次序）。
     * 不每局随机洗牌，玩家可记忆/推算分布；同点数扎堆也让手牌更整齐（对子、三带一更多）。
     */
    private val stableOrder: List<Card> =
        Deck.standard().sortedWith(compareBy({ it.rank }, { it.suit }))
    /** 不洗牌局数（同引擎实例内累加），用于每局循环切牌偏移。 */
    private var noShuffleRound = 0

    /** 开局（ENDGAME 用 presetIndex 指定关卡）。 */
    fun newGame(presetIndex: Int = 0) {
        playedCards.clear()
        lastPlay = null
        lastPlayer = -1
        passCount = 0
        multiplier = 1
        baseBid = 1
        highestBid = 0
        landlordCandidate = null
        landlord = null
        winner = null
        resultText = ""
        landlordPlayedCount = 0
        farmerPlayedAny = false
        laiziRank = null

        if (mode == GameMode.ENDGAME) {
            applyPreset(EndgamePresets.buildPreset(presetIndex, rng))
            return
        }
        val deal = when (mode) {
            GameMode.WILD -> {
                val wr = rng.nextInt(13) + 3   // 随机点数 3..15 作为癞子
                laiziRank = wr
                Deck.deal(3, wildRank = wr, rng)
            }
            GameMode.NO_SHUFFLE -> {
                noShuffleRound++
                dealNoShuffle()
            }
            GameMode.CLASSIC -> Deck.deal(3, wildRank = null, rng)
            GameMode.ENDGAME -> error("不可达")
        }
        hands = deal.hands.map { it.toMutableList() }.toMutableList()
        bottom = deal.bottom
        initialDeck = deal.hands.flatten() + deal.bottom

        // 叫分流程：每局单独随机首家（不参考上局，纯随机）
        val first = rng.nextInt(3)
        bidOrder = (first until first + 3).map { it % 3 }
        bidIndex = 0
        phase = Phase.BID
        current = bidOrder.first()
    }

    /**
     * 按残局预设直接配置对局状态（ENDGAME 模式用）：清场、把底牌并入地主、进入出牌阶段。
     * 供 [newGame] 与解法搜索（EndgameSolver）共用，避免重复发牌逻辑。
     */
    fun applyPreset(p: EndgamePreset) {
        playedCards.clear()
        lastPlay = null
        lastPlayer = -1
        passCount = 0
        multiplier = 1
        baseBid = 1
        highestBid = 0
        landlordCandidate = null
        winner = null
        resultText = ""
        landlordPlayedCount = 0
        farmerPlayedAny = false
        laiziRank = null
        bottom = p.bottom
        hands = p.hands.map { it.toMutableList() }.toMutableList()
        initialDeck = hands.flatten() + bottom
        landlord = p.landlord
        hands[landlord!!].addAll(bottom)
        hands[landlord!!] = hands[landlord!!].sortedDescending().toMutableList()
        phase = Phase.PLAY
        current = landlord!!
    }

    /** 深拷贝当前状态，供解法搜索逐分支推演（rng 共享引用，搜索中不依赖引擎自带 rng）。 */
    fun clone(): GameEngine {
        val c = GameEngine(mode, difficulty, rng)
        c.hands = hands.map { it.toMutableList() }.toMutableList()
        c.bottom = bottom.toList()
        c.landlord = landlord
        c.phase = phase
        c.current = current
        c.lastPlay = lastPlay
        c.lastPlayer = lastPlayer
        c.passCount = passCount
        c.multiplier = multiplier
        c.baseBid = baseBid
        c.highestBid = highestBid
        c.landlordCandidate = landlordCandidate
        c.bidOrder = bidOrder.toList()
        c.bidIndex = bidIndex
        c.scores = scores.toMutableList()
        c.playedCards.clear()
        c.playedCards.addAll(playedCards)
        c.initialDeck = initialDeck.toList()
        c.laiziRank = laiziRank
        c.winner = winner
        c.resultText = resultText
        c.landlordPlayedCount = landlordPlayedCount
        c.farmerPlayedAny = farmerPlayedAny
        return c
    }

    /**
     * 不洗牌发牌：用固定的 [stableOrder]，每局按互质步长（17 与 54 互质）循环切牌偏移，
     * 使各局三家分布不同但仍可被记忆推算（还原 QQ「不洗牌」：不洗牌、按序切牌发、可算牌）。
     */
    private fun dealNoShuffle(): DealResult {
        val offset = (noShuffleRound - 1) * 17 % 54
        val taken = List(54) { stableOrder[(offset + it) % 54] }
        val hands = List(3) { mutableListOf<Card>() }
        var i = 0
        while (i < 51) { hands[i % 3].add(taken[i]); i++ }
        return DealResult(
            hands.map { it.sortedDescending() },
            taken.drop(51).sortedDescending(),
            emptyList()
        )
    }

    /** 叫分：score=0 表示不叫；1..3 表示叫分。 */
    fun callBid(score: Int) {
        require(phase == Phase.BID) { "当前不是叫分阶段" }
        if (score in 1..3 && score > highestBid) {
            highestBid = score
            landlordCandidate = current
        }
        bidIndex++
        if (bidIndex >= bidOrder.size || highestBid == 3) {
            finalizeBidding()
        } else {
            current = bidOrder[bidIndex]
        }
    }

    private fun finalizeBidding() {
        landlord = landlordCandidate ?: bidOrder.first()
        baseBid = highestBid.coerceAtLeast(1)
        multiplier = baseBid
        hands[landlord!!].addAll(bottom)
        hands[landlord!!] = hands[landlord!!].sortedDescending().toMutableList()
        phase = Phase.PLAY
        current = landlord!!
        lastPlay = null
        lastPlayer = -1
        passCount = 0
    }

    fun roleOf(player: Int): Role =
        if (player == landlord) Role.LANDLORD else Role.FARMER

    /** 校验并出牌；返回是否成功。跟牌时自动选能压上家的解释，领出优先非炸弹。 */
    fun play(player: Int, cards: List<Card>): Boolean {
        val opts = alternatives(player, cards)
        if (opts.isEmpty()) return false
        val pattern = if (lastPlay == null) {
            opts.firstOrNull { !it.isBombLike } ?: opts.first()
        } else {
            opts.first()
        }
        return applyPlay(player, cards, pattern)
    }

    /**
     * 所选牌在当前局面下的所有合法解释（用于「歧义选择」弹窗）：
     * 领出时返回全部解释；跟牌时只返回能压过上家的解释。
     * 不满足出牌前提（非出牌阶段 / 非轮到该玩家 / 牌不在手中 / 无合法解释）返回空。
     */
    fun alternatives(player: Int, cards: List<Card>): List<CardPattern> {
        if (phase != Phase.PLAY) return emptyList()
        if (player != current) return emptyList()
        if (cards.isEmpty()) return emptyList()
        val hand = hands[player]
        if (!cards.all { it in hand }) return emptyList()
        val options = interpret(cards).ifEmpty { return emptyList() }
        return if (lastPlay == null) {
            options
        } else {
            options.filter { GameRules.canBeat(lastPlay!!, it) }
        }
    }

    /**
     * 按指定牌型出牌（歧义弹窗让玩家选定具体解释后调用）。
     * 仅当该解释确实属于所选牌的合法解释时才成功。
     */
    fun play(player: Int, pattern: CardPattern): Boolean {
        if (phase != Phase.PLAY) return false
        if (player != current) return false
        val cards = pattern.cards
        if (cards.isEmpty()) return false
        val chosen = alternatives(player, cards).firstOrNull { samePattern(it, pattern) } ?: return false
        return applyPlay(player, cards, chosen)
    }

    private fun samePattern(a: CardPattern, b: CardPattern): Boolean =
        a.type == b.type && a.rank == b.rank && a.length == b.length &&
                a.cards.size == b.cards.size && a.bombKind == b.bombKind

    /** 真正执行出牌状态变更（移除手牌、更新倍数/出牌人、判定胜负）。 */
    private fun applyPlay(player: Int, cards: List<Card>, pattern: CardPattern): Boolean {
        val hand = hands[player]
        hand.removeAll(cards.toSet())
        playedCards.addAll(cards)
        lastPlay = pattern
        lastPlayer = player
        passCount = 0
        if (player == landlord) landlordPlayedCount++ else farmerPlayedAny = true
        multiplier *= GameRules.bombMultiplier(pattern)

        if (hand.isEmpty()) {
            endGame(player)
        } else {
            current = (current + 1) % 3
        }
        return true
    }

    /** 不出（过牌）。领出时不允许过。 */
    fun pass(player: Int): Boolean {
        require(phase == Phase.PLAY) { "当前不是出牌阶段" }
        if (player != current) return false
        if (lastPlay == null) return false
        passCount++
        if (passCount >= 2) {
            current = lastPlayer
            lastPlay = null
            passCount = 0
        } else {
            current = (current + 1) % 3
        }
        return true
    }

    private fun endGame(winnerPlayer: Int) {
        phase = Phase.OVER
        winner = winnerPlayer
        var mult = multiplier
        val isLandlordWin = (winnerPlayer == landlord)
        if (isLandlordWin && !farmerPlayedAny) mult *= 2   // 春天
        if (!isLandlordWin && landlordPlayedCount <= 1) mult *= 2 // 反春天

        val unit = baseBid * mult
        for (i in 0..2) {
            scores[i] += if (i == landlord) {
                if (isLandlordWin) 2 * unit else -2 * unit
            } else {
                if (isLandlordWin) -unit else unit
            }
        }
        resultText = buildString {
            append(if (isLandlordWin) "地主胜！" else "农民胜！")
            append("（倍数 x$mult，本局得分已计入）")
        }
    }

    /**
     * 真人（P0）所在阵营是否获胜。
     *
     * 斗地主是阵营对抗：地主一人成军，两名农民同阵营，
     * 所以**队友先出完也算真人这一方赢**。UI 若直接用 `winner == 0`
     * 会出现「我是农民、队友走完、赢了却显示失败」的错误。
     */
    fun humanSideWon(): Boolean {
        val w = winner ?: return false
        val l = landlord ?: return w == 0
        return if (l == 0) w == 0 else w != l
    }

    /** AI/提示用：当前玩家可出的所有合法牌型（跟牌时已过滤能压过的）。 */
    fun legalMoves(player: Int): List<CardPattern> {
        val hand = hands[player]
        return MoveGenerator.generateBeats(hand, lastPlay)
    }
}

package com.example.doudizhu.domain

/**
 * 拟人 AI（M4 搜索版）。
 *
 * 相比纯启发式，新增"会算路"的能力：
 *  1. **手牌拆分** [decomposeTurns]：贪心把牌拆成顺子/连对/三带/对子/单张，
 *     准确估算"还剩几手能走完"（比简单按牌阶计数准得多）；
 *  2. **蒙特卡洛抽样** [mcWinRate]：把"未知的牌"随机分发给两个对手，
 *     重复多次，估算"我方先出完"的概率；
 *  3. **搜索式选牌**：先由启发式筛出前几个候选，再用蒙特卡洛复评选最优——
 *     因此 AI 会考虑对手可能的应对，而不是只看自己出完这手牌好不好看。
 *
 * 其余拟人能力：角色策略（农民拦地主/送风）、拆牌保护、记牌推断、
 * 性格风格（激进/均衡/保守）、拟人采样（偶尔不走最优）、难度分级。
 *
 * 全部为确定性搜索，无需训练、无外部依赖，手机上毫秒级完成。
 */
object HeuristicAi {

    sealed class AiAction {
        data class Play(val cards: List<Card>) : AiAction()
        data object Pass : AiAction()
    }

    /** AI 性格。不同数值代表不同的出牌倾向。 */
    enum class Persona(
        val bidBias: Int,
        val rankPenalty: Double,
        val lengthBonus: Double,
        val bombEagerness: Double,
        val passBias: Double
    ) {
        AGGRESSIVE(bidBias = 2, rankPenalty = 0.12, lengthBonus = 1.3, bombEagerness = 1.6, passBias = -0.4),
        BALANCED(bidBias = 0, rankPenalty = 0.35, lengthBonus = 1.0, bombEagerness = 1.0, passBias = 0.0),
        CONSERVATIVE(bidBias = -2, rankPenalty = 0.7, lengthBonus = 0.75, bombEagerness = 0.55, passBias = 0.5)
    }

    private val FULL_DECK: List<Card> = Deck.standard()
    private val personas = mutableMapOf<Int, Persona>()

    /** 每局开局时为两个电脑对手分配不同性格，让对局风格有变化。 */
    fun assignPersonas(rng: java.util.Random) {
        val pool = Persona.values().toMutableList()
        java.util.Collections.shuffle(pool, rng)
        personas[1] = pool[0]
        personas[2] = pool[1]
    }

    fun personaOf(player: Int): Persona = personas[player] ?: Persona.BALANCED

    // ---------------------------------------------------------------- 手牌拆分

    /** 找最长连续可用段：每阶至少 per 张、长度至少 minLen。 */
    private fun longestChain(counts: Map<Int, Int>, per: Int, minLen: Int): List<Int>? {
        var best: List<Int>? = null
        var start = 3
        while (start <= RANK_MAX_CHAIN) {
            if ((counts[start] ?: 0) >= per) {
                var end = start
                while (end + 1 <= RANK_MAX_CHAIN && (counts[end + 1] ?: 0) >= per) end++
                val len = end - start + 1
                if (len >= minLen && (best == null || len > best!!.size)) best = (start..end).toList()
                start = end + 1
            } else {
                start++
            }
        }
        return best
    }

    /**
     * 贪心把手牌拆成若干"手"，返回最少手数。
     * 顺序：炸弹 → 顺子 → 连对 → 三张(带牌) → 对子 → 单张。
     * 癞子按"万能补位"处理：每张可节省约 1 手（保守估计，避免高估）。
     */
    fun decomposeTurns(hand: List<Card>): Int {
        if (hand.isEmpty()) return 0
        val wilds = hand.count { it.isWild }
        val counts = hand.filter { !it.isWild }
            .groupingBy { it.rank }.eachCount().toMutableMap()
        var turns = 0

        // 炸弹：四张一起出算 1 手（王不算）
        for (r in counts.keys.toList()) {
            val c = counts[r] ?: continue
            if (c >= 4 && r <= RANK_MAX_CHAIN) {
                val left = c - 4
                if (left <= 0) counts.remove(r) else counts[r] = left
                turns++
            }
        }

        // 顺子（>=5 连续）
        while (true) {
            val chain = longestChain(counts, 1, 5) ?: break
            for (r in chain) {
                val left = (counts[r] ?: 0) - 1
                if (left <= 0) counts.remove(r) else counts[r] = left
            }
            turns++
        }

        // 连对（>=3 连续对）
        while (true) {
            val chain = longestChain(counts, 2, 3) ?: break
            for (r in chain) {
                val left = (counts[r] ?: 0) - 2
                if (left <= 0) counts.remove(r) else counts[r] = left
            }
            turns++
        }

        // 三张：1 手，并尽量带一张最小的散牌
        for (r in counts.keys.toList()) {
            val c = counts[r] ?: continue
            if (c >= 3) {
                val left = c - 3
                if (left <= 0) counts.remove(r) else counts[r] = left
                turns++
                val single = counts.filter { it.value == 1 }.keys.minOrNull()
                if (single != null) counts.remove(single)
            }
        }

        // 对子
        for (r in counts.keys.toList()) {
            val c = counts[r] ?: continue
            if (c >= 2) {
                val left = c - 2
                if (left <= 0) counts.remove(r) else counts[r] = left
                turns++
            }
        }

        // 剩余单张，每张 1 手
        turns += counts.values.sum()
        // 癞子灵活性：每张可约省 1 手
        val eff = (turns - wilds).coerceAtLeast(0)
        return maxOf(1, eff)
    }

    /** 手牌价值：手数越少、控牌越多、有炸弹/癞子，评分越高。 */
    private fun evaluate(hand: List<Card>): Double {
        if (hand.isEmpty()) return 1000.0 // 出完即胜利
        val wilds = hand.count { it.isWild }
        val counts = hand.filter { !it.isWild }.groupingBy { it.rank }.eachCount()
        val turns = decomposeTurns(hand)
        val control = hand.count { it.rank >= 14 }              // A / 2 / 双王（含本点数为 2 的癞子）
        val bombs = counts.count { it.value == 4 }             // 硬炸（四张真牌）
        val jokers = hand.count { it.isJoker }
        return -turns * 2.2 + control * 1.2 + bombs * 4.0 + jokers * 1.2 + wilds * 3.0
    }

    // ---------------------------------------------------------------- 领出/配合辅助

    /** 领出价值：越小越该先出。散单张最早出，2/王/炸弹留后控场。 */
    private fun leadValue(m: CardPattern): Double {
        if (m.cards.size == 1) {
            return when (m.rank) {
                in 16..17 -> 8.0   // 王
                15 -> 5.0           // 2
                14 -> 3.0           // A
                else -> 0.0         // 小单张：最先出
            }
        }
        if (m.isBombLike) return 9.0
        return 1.0
    }

    /** 队友这手是否"安全"（2/王/炸弹难被压），可放心让牌。 */
    private fun isBigLead(move: CardPattern?): Boolean =
        move != null && (move.rank >= 15 || move.isBombLike)

    /** 我方是否有接管能力（手里有 2/王，能在队友之后压回）。 */
    private fun canMeTakeOver(engine: GameEngine, me: Int): Boolean =
        engine.hands[me].any { it.rank >= 15 || it.isJoker }

    // ---------------------------------------------------------------- 代价

    /** 打出大牌（2/王/A）的代价：避免开局就把控牌当"带牌"送出去。癞子万能不计代价。 */
    private fun bigCardPenalty(cards: List<Card>): Double =
        cards.sumOf { c ->
            if (c.isWild) 0.0
            else when {
                c.rank >= 16 -> 6.0   // 双王
                c.rank == 15 -> 3.0   // 2
                c.rank == 14 -> 1.5   // A
                else -> 0.0
            }
        }

    /**
     * 癞子使用代价（百变模式）：癞子是"万能牌"，配成小牌型（对子/三带/单张）极不划算，
     * 应留给炸弹、顺子补位或收官大牌。牌型点数越小越亏——用癞子去压一对 3 是最亏的打法。
     */
    private fun wildUsagePenalty(m: CardPattern, persona: Persona): Double {
        val w = m.cards.count { it.isWild }
        if (w == 0) return 0.0
        if (m.isBombLike) return 0.0                  // 癞子做炸弹：值这个价
        val base = when (m.type) {
            PatternType.STRAIGHT, PatternType.DOUBLE_STRAIGHT -> 1.0   // 补顺子：可接受
            else -> 4.5                                                 // 配小牌型：很亏
        }
        val smallness = (RANK_MAX_CHAIN - m.rank).coerceIn(0, 12) * 0.25
        return w * (base + smallness) * (0.6 + persona.rankPenalty)
    }

    /** 手里是否真有炸弹/王炸（判断是否"能翻倍"用）。 */
    private fun hasBombInHand(hand: List<Card>): Boolean {
        val wilds = hand.count { it.isWild }
        val counts = hand.filter { !it.isWild }.groupingBy { it.rank }.eachCount()
        if ((counts[RANK_SMALL_JOKER] ?: 0) >= 1 && (counts[RANK_BIG_JOKER] ?: 0) >= 1) return true
        if (wilds >= 4) return true
        return counts.any { it.value + wilds >= 4 }
    }

    /**
     * 农民是否值得"主动丢炸弹追求翻倍"：
     * 当我方（自己或队友）大概率能走完、而地主还有一手以上时，
     * 把炸弹打出去既清路又翻倍（赢则多赢），比攥到最后更有价值。
     */
    private fun wantsDouble(engine: GameEngine, me: Int, persona: Persona): Boolean {
        if (engine.roleOf(me) != Role.FARMER) return false
        if (!hasBombInHand(engine.hands[me])) return false
        val mateRemain = otherFarmerRemaining(engine, me)
        if (mateRemain == Int.MAX_VALUE) return false
        val landlordRemain = (0..2).firstOrNull { engine.roleOf(it) == Role.LANDLORD }
            ?.let { engine.hands[it].size } ?: Int.MAX_VALUE
        if (landlordRemain <= 2) return false      // 地主马上走完，翻倍风险太大
        val myTurns = decomposeTurns(engine.hands[me])
        // 队友即将走完（队友收官，翻倍稳赚）；或自己两手内可走完且队友也不拖后腿
        return (mateRemain <= 2) || (myTurns <= 2 && mateRemain <= 5)
    }

    /**
     * 拆牌代价：打出的牌把手中成型的牌型拆散时扣分，
     * 避免"用对子拆一张去压小牌""拆炸弹去管单张"这类新手式打法。
     * 癞子为万能牌，不参与"拆散"判定（避免把软炸误判为拆炸弹）。
     */
    private fun breakPenalty(hand: List<Card>, move: CardPattern): Double {
        val counts = hand.filter { !it.isWild }.groupingBy { it.rank }.eachCount()
        val used = move.cards.filter { !it.isWild }.groupingBy { it.rank }.eachCount()
        var p = 0.0
        for ((r, c) in used) {
            val total = counts[r] ?: 0
            when {
                total >= 4 && c < 4 -> p += 5.0   // 拆炸弹
                total == 3 && c < 3 -> p += 1.8   // 拆三张
                total == 2 && c == 1 -> p += 1.2  // 拆对子
            }
        }
        return p
    }

    // ---------------------------------------------------------------- 记牌推断

    /**
     * 判断这手牌是否已经"无人能压"：
     * 用全部牌 − 已出牌 − 自己手牌 = 未知牌，若不存在更大的同型牌，则本手牌是场上最大。
     */
    private fun unbeatable(move: CardPattern, engine: GameEngine, player: Int): Boolean {
        val size = move.cards.size
        if (size !in 1..3) return false // 仅对单牌/对子/三张做判断
        val known = HashSet<Card>(engine.playedCards)
        known.addAll(engine.hands[player])
        val rank = move.rank
        val unknownCounts = FULL_DECK
            .filter { it.rank > rank }
            .groupingBy { it.rank }
            .eachCount()
        for ((r, total) in unknownCounts) {
            val knownCount = known.count { it.rank == r }
            if (total - knownCount >= size) return false
        }
        return true
    }

    /** 某点数在手里能延展出的最长连续顺子长度（3..14，不含癞子）。 */
    private fun straightRunLen(hand: List<Card>, rank: Int): Int {
        if (rank < 3 || rank > 14) return 0
        if (hand.none { !it.isWild && it.rank == rank }) return 0
        var lo = rank
        while (lo - 1 >= 3 && hand.any { !it.isWild && it.rank == lo - 1 }) lo--
        var hi = rank
        while (hi + 1 <= 14 && hand.any { !it.isWild && it.rank == hi + 1 }) hi++
        return hi - lo + 1
    }

    /** 手里"可随手带掉的散小单"点数集合：count==1、点数 3..13、且不属任何顺子(≥5 连)。 */
    private fun looseSmallSingles(hand: List<Card>): Set<Int> {
        val counts = hand.filter { !it.isWild }.groupingBy { it.rank }.eachCount()
        return counts.filter { (r, c) -> c == 1 && r in 3..13 && straightRunLen(hand, r) < 5 }.keys
    }

    /** 手里"可随手带掉的散小对"点数集合：count==2、点数 3..13。 */
    private fun looseSmallPairs(hand: List<Card>): Set<Int> {
        val counts = hand.filter { !it.isWild }.groupingBy { it.rank }.eachCount()
        return counts.filter { (r, c) -> c == 2 && r in 3..13 }.keys
    }

    /**
     * 结构识别"三条系列"牌型，避免直接引用枚举常量（规避特定环境下枚举常量按位置解析的怪异问题）。
     * 返回：三条的点数 tripletRank、带牌点数列表 kickerRanks（按点数升序）、种类 kind（3=三不带 / 4=三带一 / 5=三带二）。
     * 非三条系列（含炸弹）返回 null。
     */
    private fun tripletInfo(m: CardPattern): Triple<Int, List<Int>, Int>? {
        if (m.isBombLike) return null
        val counts = m.cards.groupingBy { it.rank }.eachCount()
        val triple = counts.entries.firstOrNull { it.value == 3 } ?: return null
        val kickers = counts.filter { it.value != 3 }.flatMap { (r, c) -> List(c) { r } }.sorted()
        return when {
            m.cards.size == 3 && kickers.isEmpty() -> Triple(triple.key, emptyList(), 3)
            m.cards.size == 4 && kickers.size == 1 -> Triple(triple.key, kickers, 4)
            m.cards.size == 5 && kickers.size == 2 && kickers[0] == kickers[1] -> Triple(triple.key, kickers, 5)
            else -> null
        }
    }

    // ---------------------------------------------------------------- 蒙特卡洛

    // ---------------------------------------------------------------- 对局模拟（替代静态手数比大小）

    /**
     * 轻量对手模型：基于 decomposeTurns + 最小代价压牌，确定性、不递归胜率估计。
     * 供 simulateGame 模拟两家对手使用，避免"模拟里再模拟"的性能爆炸。
     */
    private fun greedyMove(engine: GameEngine, player: Int, rng: java.util.Random): AiAction {
        val moves = engine.legalMoves(player)
        if (moves.isEmpty()) return AiAction.Pass
        if (engine.lastPlay == null) {
            val pool = moves.filter { !it.isBombLike }.ifEmpty { moves }
            return AiAction.Play(pool.maxBy { evaluate(engine.hands[player].filter { c -> c !in it.cards }) }.cards)
        }
        val nonBomb = moves.filter { !it.isBombLike }
        if (nonBomb.isEmpty()) {
            val oppThreat = engine.hands[engine.lastPlayer].size
            return if (oppThreat <= 3 || (engine.roleOf(engine.lastPlayer) == Role.LANDLORD && oppThreat <= 5))
                AiAction.Play(moves.first().cards) else AiAction.Pass
        }
        val minRank = nonBomb.minOf { it.rank }
        return AiAction.Play(nonBomb.first { it.rank == minRank }.cards)
    }

    /**
     * 在克隆引擎上真打一局：me 用 [myModel]（1 层，不递归胜率估计），对手用 [greedyMove]。
     * 返回 winner 玩家或 null（步数超限平局）。
     */
    private fun simulateGame(base: GameEngine, me: Int, myModel: (GameEngine, Int) -> AiAction, rng: java.util.Random): Int? {
        val eng = base.clone()
        var steps = 0
        while (eng.phase == Phase.PLAY && steps < MAX_SIM_STEPS) {
            val p = eng.current
            val action = if (p == me) myModel(eng, p) else greedyMove(eng, p, rng)
            when (action) {
                is AiAction.Play -> if (!eng.play(p, action.cards)) eng.pass(p)
                is AiAction.Pass -> eng.pass(p)
            }
            steps++
        }
        return if (eng.phase == Phase.OVER) eng.winner else null
    }

    /** 我方 1 层模型：启发式 + 最小代价压牌，但不递归调用胜率估计（供模拟内使用）。 */
    private fun myOneStepModel(engine: GameEngine, player: Int): AiAction {
        val moves = engine.legalMoves(player)
        if (moves.isEmpty()) return AiAction.Pass
        if (engine.lastPlay == null) {
            val pool = moves.filter { !it.isBombLike }.ifEmpty { moves }
            return AiAction.Play(pool.maxBy { evaluate(engine.hands[player].filter { c -> c !in it.cards }) }.cards)
        }
        val last = engine.lastPlayer
        if (last != player && engine.roleOf(last) == Role.FARMER && engine.roleOf(player) == Role.FARMER)
            return AiAction.Pass
        val nonBomb = moves.filter { !it.isBombLike }
        if (nonBomb.isEmpty()) {
            val threat = engine.hands[last].size
            return if (threat <= 3 || (engine.roleOf(last) == Role.LANDLORD && threat <= 5))
                AiAction.Play(moves.first().cards) else AiAction.Pass
        }
        val minRank = nonBomb.minOf { it.rank }
        val best = nonBomb.first { it.rank == minRank }
        // 仅当压了不拆炸弹才压，否则过（模拟内简化）
        return if (breakPenalty(engine.hands[player], best) >= 5.0 && engine.hands[last].size > 3) AiAction.Pass
               else AiAction.Play(best.cards)
    }

    /**
     * 胜率估计（替代 mcWinRate）：把未知牌随机分给两对手，在克隆引擎上真打 [samples] 局，
     * 统计 me 先出完的比例。[afterMove] 非 null 时先让 me 打出该手再模拟后续。
     * EASY 档故意不走模拟、用启发式手数差，使简单难度明显偏弱、易犯错。
     */
    private fun winRateEstimate(engine: GameEngine, me: Int, afterMove: CardPattern?, rng: java.util.Random): Double {
        if (engine.difficulty == Difficulty.EASY) {
            val myRemain = if (afterMove == null) engine.hands[me]
                           else engine.hands[me].filter { it !in afterMove.cards }
            if (myRemain.isEmpty()) return 1.0
            val turns = decomposeTurns(myRemain)
            return (0.55 - (turns - 4) * 0.04).coerceIn(0.05, 0.95)
        }
        val myRemain = if (afterMove == null) engine.hands[me]
                       else engine.hands[me].filter { it !in afterMove.cards }
        if (myRemain.isEmpty()) return 1.0
        val known = HashSet<Card>(engine.playedCards).apply { addAll(engine.hands[me]) }
        val unknown = FULL_DECK.filter { it !in known }
        val others = (0..2).filter { it != me }
        val n1 = engine.hands[others[0]].size
        val n2 = engine.hands[others[1]].size
        if (unknown.size < n1 + n2) return 0.5

        val samples = mcSamples(engine.difficulty)
        var wins = 0; var decided = 0
        repeat(samples) {
            val s = unknown.shuffled(rng)
            val test = engine.clone().apply {
                hands[others[0]] = s.take(n1).toMutableList()
                hands[others[1]] = s.drop(n1).take(n2).toMutableList()
            }
            if (afterMove != null) {
                if (!test.play(me, afterMove.cards)) return@repeat
            }
            val w = simulateGame(test, me, ::myOneStepModel, rng)
            if (w != null) { decided++; if (w == me) wins++ }
        }
        return if (decided == 0) 0.5 else wins.toDouble() / decided
    }

    /**
     * 控制权判断：me 打出 [move] 后，接下来两家能否立刻反压（已知手牌 + 记牌推断未知）。
     * 用于领出/跟牌评分——避免"白出送控制权"。
     */
    private fun opponentCanBeat(engine: GameEngine, me: Int, move: CardPattern): Boolean {
        val known = HashSet<Card>(engine.playedCards).apply { addAll(engine.hands[me]) }
        val unknown = FULL_DECK.filter { it !in known }   // 两家对手手里
        return canFormBeat(unknown, move)
    }

    /** 给定一组牌，能否组成能压 [move] 的牌型（记牌推断用，保守估计）。 */
    private fun canFormBeat(cards: List<Card>, move: CardPattern): Boolean {
        val counts = cards.filter { !it.isWild }.groupingBy { it.rank }.eachCount()
        val wilds = cards.count { it.isWild }
        fun rankHas(r: Int, need: Int) = (counts[r] ?: 0) + wilds >= need
        return when (move.type) {
            PatternType.SINGLE -> (move.rank + 1..RANK_BIG_JOKER).any { rankHas(it, 1) } ||
                    counts.any { it.value >= 4 } || wilds >= 2
            PatternType.PAIR -> (move.rank + 1..RANK_MAX_CHAIN).any { rankHas(it, 2) } ||
                    counts.any { it.value >= 4 } || wilds >= 2
            PatternType.TRIPLE, PatternType.TRIPLE_WITH_SINGLE, PatternType.TRIPLE_WITH_PAIR ->
                (move.rank + 1..RANK_MAX_CHAIN).any { rankHas(it, 3) } || counts.any { it.value >= 4 } || wilds >= 3
            PatternType.STRAIGHT -> consecutiveAtLeast(counts, move.rank + 1, move.length, 1)
            PatternType.DOUBLE_STRAIGHT -> consecutiveAtLeast(counts, move.rank + 1, move.length, 2)
            else -> true   // 炸弹/飞机/王炸：保守认为对手有炸总能压
        }
    }

    private fun consecutiveAtLeast(counts: Map<Int, Int>, from: Int, len: Int, per: Int): Boolean {
        var run = 0
        for (r in from..RANK_MAX_CHAIN) {
            if ((counts[r] ?: 0) >= per) { run++; if (run >= len) return true } else run = 0
        }
        return false
    }

    /** 模拟对局步数上限：超过判平局（按手数少者优），防长局拖慢。 */
    private const val MAX_SIM_STEPS = 45
    /** 进入胜率复评的候选数量（控制计算量）。 */
    private const val MC_CANDIDATES = 6

    private fun mcSamples(difficulty: Difficulty): Int = when (difficulty) {
        Difficulty.EASY -> 4      // EASY 不调 simulateGame（见 winRateEstimate，走启发式）
        Difficulty.NORMAL -> 6
        Difficulty.HARD -> 10
    }

    // ---------------------------------------------------------------- 决策

    private fun handStrength(hand: List<Card>): Int {
        val counts = hand.groupingBy { it.rank }.eachCount()
        var s = 0
        for ((rank, c) in counts) {
            when {
                c == 4 -> s += 7
                c == 3 -> s += 3
                c == 2 -> s += 1
            }
            when (rank) {
                RANK_BIG_JOKER -> s += 5
                RANK_SMALL_JOKER -> s += 4
                15 -> s += 2 * c
                14 -> s += 1 * c
            }
        }
        return s
    }

    /** 叫分决策：0=不叫，1..3=叫分。受性格与难度影响。 */
    fun decideBid(
        hand: List<Card>,
        highestBid: Int,
        difficulty: Difficulty,
        rng: java.util.Random,
        player: Int = 1
    ): Int {
        var strength = handStrength(hand)
        strength += personaOf(player).bidBias
        strength += when (difficulty) {
            Difficulty.EASY -> -3
            Difficulty.NORMAL -> 0
            Difficulty.HARD -> 3
        }
        val want = when {
            strength >= 15 -> 3
            strength >= 11 -> 2
            strength >= 7 -> 1
            else -> 0
        }
        // 偶尔保守（更像真人）
        val noise = when (difficulty) {
            Difficulty.EASY -> if (rng.nextFloat() < 0.3) -1 else 0
            Difficulty.NORMAL -> if (rng.nextFloat() < 0.12) -1 else 0
            Difficulty.HARD -> 0
        }
        val bid = (want + noise).coerceIn(0, 3)
        return if (bid > highestBid) bid else 0
    }

    /**
     * 是否值得用炸弹/王炸去压上家（F1）：
     * 只在"对手即将获胜（拿到领出权就能一把走完 / 剩 <=2 张）"或"我方牌很少（<=2 张）"时才值得，
     * 否则保留炸弹/王炸。地主面对农民更谨慎（避免把王炸浪费在还有手的农民身上），
     * 农民面对地主更积极（地主领出威胁大，<=4 张就该拦）。
     */
    private fun worthBomb(engine: GameEngine, me: Int, lastPlayer: Int): Boolean {
        if (engine.hands[me].size <= 2) return true   // 我方牌很少，炸了马上能走完
        val role = engine.roleOf(me)
        val lastIsLandlord = engine.roleOf(lastPlayer) == Role.LANDLORD
        val oppRemain = engine.hands[lastPlayer].size
        return when {
            role == Role.FARMER && lastIsLandlord && oppRemain <= 4 -> true   // 地主快走完，农民必须拦
            role == Role.LANDLORD && !lastIsLandlord && oppRemain <= 2 -> true // 农民将走完，地主值得拦
            else -> false
        }
    }

    /** 另一名农民（队友）的剩余牌数；当前玩家不是农民或没有队友时返回无穷大。 */
    private fun otherFarmerRemaining(engine: GameEngine, player: Int): Int {
        val t = (0..2).firstOrNull { it != player && engine.roleOf(it) == Role.FARMER } ?: return Int.MAX_VALUE
        return engine.hands[t].size
    }

    /** 出牌决策：启发式筛选 + 蒙特卡洛复评 + 角色策略 + 记牌推断。 */
    fun decideMove(engine: GameEngine, player: Int, rng: java.util.Random): AiAction {
        val moves = engine.legalMoves(player)
        if (moves.isEmpty()) return AiAction.Pass

        val hand = engine.hands[player]
        val persona = personaOf(player)
        val role = engine.roleOf(player)

        // 能一手走完，立刻走
        moves.firstOrNull { it.cards.size == hand.size }?.let { return AiAction.Play(it.cards) }

        // 残局：手牌很少时更积极
        val endgame = hand.size <= 4

        // 领出
        if (engine.lastPlay == null) {
            return AiAction.Play(chooseLead(moves, hand, engine, player, persona, role, rng))
        }

        // 农民配合：队友出的牌，若队友安全/我能接管则让；自己能一把走完就走
        val lastPlayer = engine.lastPlayer
        val isTeammate = lastPlayer != player &&
            engine.roleOf(lastPlayer) == Role.FARMER &&
            role == Role.FARMER
        if (isTeammate) {
            val mateSafe = engine.hands[lastPlayer].size <= 2 ||
                isBigLead(engine.lastPlay) ||
                canMeTakeOver(engine, player)
            val iCanFinish = engine.legalMoves(player).any { it.cards.size == hand.size }
            if (mateSafe || !iCanFinish) return AiAction.Pass
        }

        // 对手威胁：出牌者还剩几张（地主快走完时农民必须拦）
        val threat = engine.hands[lastPlayer].size
        val lastIsLandlord = engine.roleOf(lastPlayer) == Role.LANDLORD
        val mustBlock = role == Role.FARMER && lastIsLandlord && threat <= 5
        val urgent = threat <= 3 || (role == Role.LANDLORD && threat <= 4)

        val nonBomb = moves.filter { !it.isBombLike }
        val bombOnly = nonBomb.isEmpty()
        // 对手（不同阵营）即将走完：防守方必须"顶住"——不能只挑最小点数去送，
        // 而要把所有能压的牌（含 2/王）都纳入考虑，选真正压得住的一手。
        val oppCriticalFollow = threat <= 3 && engine.roleOf(lastPlayer) != role
        val pool = if (bombOnly) moves else nonBomb

        // 最小代价压牌：在能压的牌型里只取"最低点数"的一组，避免乱甩大牌显弱智
        val minRank = pool.minOf { it.rank }
        val cheapPool = if (oppCriticalFollow) pool else pool.filter { it.rank == minRank }
        // 农民优势局：愿意丢炸弹翻倍
        val wantsDouble = wantsDouble(engine, player, persona)

        // F2：地主夺回控制权——农民领出、地主能用非炸牌压、且不拆炸弹时，积极夺回节奏
        // （旧逻辑只有对手<=4张才算 urgent，导致地主常把节奏拱手让给农民）
        val controlBonus = if (role == Role.LANDLORD && !lastIsLandlord && nonBomb.isNotEmpty()
            && breakPenalty(hand, cheapPool.first()) < 5.0) 0.15 else 0.0
        // F4：农民帮队友——队友(另一农民)牌很少时更积极拦地主，即便 threat>5
        val mateRemain = otherFarmerRemaining(engine, player)
        val mateHelpBonus = if (role == Role.FARMER && lastIsLandlord && mateRemain <= 4
            && nonBomb.isNotEmpty() && breakPenalty(hand, cheapPool.first()) < 5.0) 0.15 else 0.0

        // 只有炸弹能压：除非"值得用炸"（拦截对手/我方即将获胜/优势局追求翻倍），否则保留炸弹（F1）
        if (bombOnly && !worthBomb(engine, player, lastPlayer) && !wantsDouble) return AiAction.Pass

        // 对手打出这手后即将获胜（剩 <=2 张）：必须"顶"，不再讲最小代价。
        // 否则会出现"地主剩一小一大、领出小牌，农民却跟一张更小的牌把它送走"。
        if (threat <= 2 && engine.roleOf(lastPlayer) != role) {
            val topUp = pool.filter { !it.isBombLike }
                .sortedWith(
                    compareByDescending<CardPattern> { if (unbeatable(it, engine, player)) 1 else 0 }
                        .thenByDescending { it.rank }
                )
                .firstOrNull()
            if (topUp != null) return AiAction.Play(topUp.cards)
        }

        val turnsBefore = decomposeTurns(hand)
        val scored = cheapPool.map { m ->
            val remain = hand.filter { it !in m.cards }
            var s = evaluate(remain)
            s += (turnsBefore - decomposeTurns(remain)) * 2.0
            // 对手即将走完时"顶牌"是必要支出，大牌代价大幅打折
            s -= bigCardPenalty(m.cards) * persona.rankPenalty * if (oppCriticalFollow) 0.25 else 1.0
            s -= breakPenalty(hand, m)
            s -= wildUsagePenalty(m, persona)          // 别把癞子浪费在小牌型上
            if (unbeatable(m, engine, player)) s += if (oppCriticalFollow) 8.0 else 3.0
            if (m.isBombLike) s -= if (wantsDouble) 2.0 else 12.0 / persona.bombEagerness
            s
        }

        // 启发式取前几个候选，再用对局模拟复评（把对手可能的应对算进去）
        val topK = scored.indices.sortedByDescending { scored[it] }.take(MC_CANDIDATES)

        fun mcOf(i: Int): Double = try {
            winRateEstimate(engine, player, afterMove = cheapPool[i], rng)
        } catch (_: Throwable) {
            0.5
        }

        var bestIdx = topK.first()
        var bestTotal = Double.NEGATIVE_INFINITY
        var bestMc = 0.0
        for (i in topK) {
            val mc = mcOf(i)
            val total = mc + scored[i] * 0.004   // 胜率为主，启发式做微调
            if (total > bestTotal) {
                bestTotal = total
                bestMc = mc
                bestIdx = i
            }
        }

        // HARD：两层搜索——模拟对手回应一步后，再估我方后续胜率
        if (engine.difficulty == Difficulty.HARD && topK.size > 1) {
            val deeper = topK.take(3).mapNotNull { i ->
                val test = engine.clone()
                if (!test.play(player, cheapPool[i].cards)) return@mapNotNull null
                when (val opp = greedyMove(test, test.current, rng)) {
                    is AiAction.Play -> if (!test.play(test.current, opp.cards)) test.pass(test.current)
                    is AiAction.Pass -> test.pass(test.current)
                }
                val mc2 = try { winRateEstimate(test, player, afterMove = null, rng) } catch (_: Throwable) { 0.5 }
                i to mc2
            }
            deeper.maxByOrNull { it.second }?.let { bestIdx = it.first }
        }

        // 过牌：保留手牌，同样用模拟估算"这轮不出"的胜率
        val passMc = try {
            winRateEstimate(engine, player, afterMove = null, rng)
        } catch (_: Throwable) {
            0.5
        }
        val blockBonus = when {
            mustBlock -> 0.30   // 地主快走完，农民必须拦
            urgent -> 0.20
            endgame -> 0.12
            else -> 0.0
        }
        if (bestMc + blockBonus + controlBonus + mateHelpBonus < passMc + persona.passBias * 0.15) return AiAction.Pass

        // 拟人采样：普通/简单难度偶尔选次优解
        val noise = when (engine.difficulty) {
            Difficulty.EASY -> 0.22f
            Difficulty.NORMAL -> 0.08f
            Difficulty.HARD -> 0f
        }
        if (noise > 0f && rng.nextFloat() < noise && topK.size > 1) {
            return AiAction.Play(cheapPool[topK[rng.nextInt(topK.size)]].cards)
        }
        return AiAction.Play(cheapPool[bestIdx].cards)
    }

    private fun chooseLead(
        moves: List<CardPattern>,
        hand: List<Card>,
        engine: GameEngine,
        player: Int,
        persona: Persona,
        role: Role,
        rng: java.util.Random
    ): List<Card> {
        val turnsBefore = decomposeTurns(hand)
        // 农民：识别队友剩余牌数，精确"送牌型"让其一把走完
        val teammate = (0..2).firstOrNull { it != player && engine.roleOf(it) == Role.FARMER }
        val mateRemain = if (role == Role.FARMER && teammate != null) engine.hands[teammate].size else Int.MAX_VALUE
        val mateFew = mateRemain <= 3
        val mateCritical = mateRemain in 1..2
        // 地主剩余：判断"翻倍"是否安全（地主马上走完时炸了可能替对手翻倍）
        val landlordRemain = (0..2).firstOrNull { engine.roleOf(it) == Role.LANDLORD }
            ?.let { engine.hands[it].size } ?: Int.MAX_VALUE
        val wantsDouble = wantsDouble(engine, player, persona)
        // 对手（与我不同阵营的那一家/两家）是否将走完：领出时不能再送"对手能压过"的牌，
        // 否则等于把领出权送人、让人一把走完（队友将走完时以送队友为先，故互斥）。
        val oppMin = (0..2).filter { it != player && engine.roleOf(it) != role }
            .minOfOrNull { engine.hands[it].size } ?: Int.MAX_VALUE
        val oppCritical = oppMin <= 2 && !mateCritical
        // 可随手带掉的散小单/散小对（不属任何顺子、点数 3..13）：领出三条时应优先带掉而非留着。
        val looseSingles = looseSmallSingles(hand)
        val loosePairs = looseSmallPairs(hand)

        // 困难档硬规则：有可带散牌时，绝不领"三不带"这种低级失误。
        // 若某三条本可带牌（且三条不是炸弹拆分），则把裸三条升级为对应的三带一/二。
        fun hardUpgrade(m: CardPattern): CardPattern? {
            val ti = tripletInfo(m)
            if (ti == null || ti.third != 3) return null
            val tr = ti.first
            if (hand.count { !it.isWild && it.rank == tr } >= 4) return null // 炸弹拆分保护：4 张同点留作炸弹
            if (looseSingles.isEmpty() && loosePairs.isEmpty()) return null
            return moves.firstOrNull { nm ->
                val nti = tripletInfo(nm)
                nti != null && nti.third in setOf(4, 5) && nti.first == tr
            }
        }

        val scored = moves.map { m ->
            val remain = hand.filter { it !in m.cards }
            var s = evaluate(remain)
            s += (turnsBefore - decomposeTurns(remain)) * 4.0   // 更强调多甩牌（领出时优先甩长牌/组合）
            s -= bigCardPenalty(m.cards) * persona.rankPenalty
            s -= breakPenalty(hand, m)
            s -= wildUsagePenalty(m, persona)          // 癞子留作炸/补顺，别配小牌型
            s -= leadValue(m)                          // 先出难出的散牌、留控牌/炸弹
            if (opponentCanBeat(engine, player, m)) s -= if (oppCritical) 4.5 else 2.0   // 避免送控制权（对手将赢时更重）
            if (oppCritical && m.cards.size >= 2) s += 1.5   // 对手将赢：优先领组合（更难被压、一次甩多张）
            // 避免领出"中张单牌"（6..13）：既非要甩的垃圾、也非能控场的2/王，易被反压
            if (m.cards.size == 1 && m.rank in 6..13) s -= 1.2
            if (mateFew) {
                // 仍然偏好低点数（不把大牌送给对手）
                s -= m.rank * 0.3
                if (mateCritical) {
                    // 队友即将走完：剩 1 张送单、剩 2 张送对，让其一把出完
                    when (mateRemain) {
                        1 -> if (m.cards.size == 1) s += 6.0
                        2 -> if (m.cards.size == 2 && m.cards.map { it.rank }.distinct().size == 1) s += 6.0
                    }
                } else if (m.cards.size == 1) {
                    s += 2.0
                }
            }
            if (unbeatable(m, engine, player)) s += if (oppCritical) 6.0 else 3.0
            // 三带优先：手里有可随手带掉的散小单/散小对时，领出三条应优先"带掉"而非"三不带"留着拖慢胜率。
            // 仅当散牌真·孤立（不属顺子、点数<14）才适用——若散牌是顺子的一部分则保留三不带（不拆顺子）。
            // 扣分按难度分级：困难档坚决避免（绝不低级失误）；普通/简单档保留一定概率，以体现难度梯度。
            val ti = tripletInfo(m)
            if (ti != null) {
                val tripMult = when (engine.difficulty) {
                    Difficulty.HARD -> 1.0    // 困难：满扣分，且噪声=0，绝不出三不带
                    Difficulty.NORMAL -> 0.5  // 普通：弱扣分，偶尔在随机池内被选中
                    Difficulty.EASY -> 0.0    // 简单：不扣分，保留"随手三不带"的笨拙手感
                }
                when (ti.third) {
                    3 -> { // 三不带
                        val base = when {
                            looseSingles.any { it != ti.first } -> 3.0
                            loosePairs.any { it != ti.first } -> 2.0
                            else -> 0.0
                        }
                        s -= base * tripMult
                    }
                    4 -> { // 三带一：带掉了散小单
                        if (ti.second.first() in looseSingles) s += 2.0
                    }
                    5 -> { // 三带二：带掉了散小对
                        if (ti.second.first() in loosePairs) s += 2.0
                    }
                }
            }
            // 正常情况下绝不领炸弹；但农民优势局可主动丢炸追求翻倍
            if (m.isBombLike) s -= if (wantsDouble) 2.0 else 15.0
            s
        }

        // 农民稳赢且队友即将走完：此时是丢炸翻倍的最后窗口（队友一走完游戏就结束了），
        // 直接把炸弹打出去——既清路又把倍数翻倍，赢面下是白捡的收益。
        if (wantsDouble && mateCritical && landlordRemain >= 3) {
            val bombIdx = moves.indices
                .filter { moves[it].isBombLike }
                .maxByOrNull { scored[it] }
            if (bombIdx != null) return moves[bombIdx].cards
        }

        // 对手将走完（<=2 张）：优先直接领出"无人能压"的锁牌。
        // 注：opponentCanBeat 因"未知牌里可能有炸弹"几乎恒为 true、无法区分，
        // 而 unbeatable 是基于已知牌的可靠判定，故此处以锁牌为强规则，避免把领出权送人。
        if (oppCritical) {
            val lockIdx = moves.indices
                .filter { !moves[it].isBombLike && unbeatable(moves[it], engine, player) }
                .maxByOrNull { scored[it] }
            if (lockIdx != null) {
                // 困难档：即便锁牌也不犯"三不带"的低级失误——有可带散牌就带上
                val up = if (engine.difficulty == Difficulty.HARD) hardUpgrade(moves[lockIdx]) else null
                return (up ?: moves[lockIdx]).cards
            }
        }

        // 启发式候选 → 对局模拟复评
        val topK = scored.indices.sortedByDescending { scored[it] }.take(MC_CANDIDATES)
        var bestIdx = topK.first()
        var bestMc = -1.0
        for (i in topK) {
            val mc = try {
                winRateEstimate(engine, player, afterMove = moves[i], rng)
            } catch (_: Throwable) {
                0.5
            }
            if (mc > bestMc) {
                bestMc = mc
                bestIdx = i
            }
        }
        // 领出随机同样按难度分级（与 decideMove 的拟人噪声口径一致）：
        // HARD 近乎确定性，避免"随手领出大王/弱牌"这类失误；简单档保留更多变化。
        val leadNoise = when (engine.difficulty) {
            Difficulty.EASY -> 0.30f
            Difficulty.NORMAL -> 0.15f
            Difficulty.HARD -> 0.0f
        }
        if (leadNoise > 0f && topK.size > 1 && rng.nextFloat() < leadNoise) {
            // 只在"近最优"候选里随机挑（与最佳启发分差 ≤ 2.5），避免抽到被压制的劣手（如该带牌时却三不带）
            val bestHeu = scored[topK.first()]
            val pool = topK.filter { scored[it] >= bestHeu - 2.5 }
            return moves[pool[rng.nextInt(pool.size)]].cards
        }
        // 困难档最终兜底：绝不允许"有牌可带却领三不带"
        if (engine.difficulty == Difficulty.HARD) {
            hardUpgrade(moves[bestIdx])?.let { return it.cards }
        }
        return moves[bestIdx].cards
    }

    /**
     * 提示用"结构感知"评分：手牌拆分 [decomposeTurns] + 拆牌惩罚 [breakPenalty] +
     * 大牌代价 [bigCardPenalty] + 记牌推断 [unbeatable]。确定性、不含性格随机。
     */
    private fun scoreForHint(
        m: CardPattern,
        engine: GameEngine,
        player: Int,
        hand: List<Card>,
        turnsBefore: Int
    ): Double {
        val remain = hand.filter { it !in m.cards }
        var s = evaluate(remain)
        s += (turnsBefore - decomposeTurns(remain)) * 2.0
        s -= bigCardPenalty(m.cards) * 0.35
        s -= breakPenalty(hand, m)
        s -= wildUsagePenalty(m, Persona.BALANCED)
        if (unbeatable(m, engine, player)) s += 3.0
        if (m.isBombLike) s -= 12.0
        // 三带优先：散小单/散小对可随手带掉时，三带一/三带二优于三不带
        val ti = tripletInfo(m)
        if (ti != null) {
            when (ti.third) {
                3 -> {
                    if (looseSmallSingles(hand).any { it != ti.first }) s -= 3.0
                    else if (looseSmallPairs(hand).any { it != ti.first }) s -= 2.0
                }
                4 -> { if (ti.second.first() in looseSmallSingles(hand)) s += 2.0 }
                5 -> { if (ti.second.first() in looseSmallPairs(hand)) s += 2.0 }
            }
        }
        return s
    }

    /**
     * 提示用：把指定玩家的所有合法牌型按"结构感知"评分从高到低排序，
     * 供轮循提示逐手展示。同一分数时优先：非炸弹 → 张数少 → rank 小（更克制）。
     */
    fun rankMoves(engine: GameEngine, player: Int): List<CardPattern> {
        val moves = engine.legalMoves(player)
        if (moves.isEmpty()) return emptyList()
        val hand = engine.hands[player]
        val turnsBefore = decomposeTurns(hand)
        return moves
            .map { it to scoreForHint(it, engine, player, hand, turnsBefore) }
            .sortedWith(
                compareByDescending<Pair<CardPattern, Double>> { it.second }
                    .thenBy { it.first.isBombLike }
                    .thenBy { it.first.cards.size }
                    .thenBy { it.first.rank }
            )
            .map { it.first }
    }

    /**
     * 提示用：为指定玩家推荐一手牌（确定性、不含性格随机）。
     *
     * 复用与 AI 出牌相同的"结构感知"评分（见 [rankMoves]），因此提示会优先打整组牌、
     * 跟牌时尽量不拆散已有牌型，而不是随手拆牌。
     *
     * 返回 null 表示"建议不出"（无牌可压，或只能拆炸弹/强牌去压且对手并不紧急）。
     */
    fun suggestMove(engine: GameEngine, player: Int): CardPattern? {
        val ranked = rankMoves(engine, player)
        if (ranked.isEmpty()) return null
        // 领出：直接取结构性最优（rankMoves 已把整组牌排前、炸弹垫后）
        if (engine.lastPlay == null) return ranked.first()
        // 跟牌：优先非炸弹，选对剩余手牌结构破坏最小的一手
        val pool = ranked.filter { !it.isBombLike }.ifEmpty { ranked }
        val best = pool.first()
        // 若最优出牌要拆散炸弹(强牌)且对手并不紧急，则建议不出更划算
        val urgent = engine.hands[engine.lastPlayer].size <= 3
        if (breakPenalty(engine.hands[player], best) >= 5.0 && !urgent) return null
        return best
    }
}

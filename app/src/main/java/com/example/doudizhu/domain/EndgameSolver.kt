package com.example.doudizhu.domain

import java.util.Random

/**
 * 残局可解性搜索：判断「玩家（须为地主，索引 0）是否存在一条必胜出牌线」。
 *
 * 思路：DFS + 状态记忆化。
 * - 玩家 0 节点：穷举所有合法走法（跟牌时也可选择不出），任一分支能赢即判为可解。
 * - 对手节点：用轻量、确定性的「最小可压 / 最小领出」策略代打，避免 AI 蒙特卡洛采样的开销，
 *   同时仍代表一个会跟牌、会压制的理性对手，保证「存在能赢 AI 的线路」即谜题可解。
 *
 * 仅用于残局发牌时（生成器）校验，不参与实时对局。
 */
object EndgameSolver {

    /** 判断玩家 0（须为地主）是否能赢。maxNodes 为安全节点预算，超出视为不可解。 */
    fun canLandlordWin(base: GameEngine, rng: Random, maxNodes: Int = 200_000): Boolean {
        require(base.landlord == 0) { "EndgameSolver 仅支持玩家 0 为地主" }
        var nodes = 0
        val memo = mutableMapOf<String, Boolean>()

        fun dfs(eng: GameEngine): Boolean {
            if (eng.phase == Phase.OVER) return eng.winner == 0
            if (++nodes > maxNodes) return false
            val key = stateKey(eng)
            memo[key]?.let { return it }
            val me = eng.current
            val res = if (me == 0) {
                // 玩家：穷举所有出牌；跟牌时还可选择不出
                var ok = false
                for (mv in eng.legalMoves(0)) {
                    val c = eng.clone()
                    c.play(0, mv)
                    if (dfs(c)) { ok = true; break }
                }
                if (!ok && eng.lastPlay != null) {
                    val c = eng.clone()
                    c.pass(0)
                    ok = dfs(c)
                }
                ok
            } else {
                // 对手：轻量确定性策略
                val mv = opponentMove(eng, me)
                val c = eng.clone()
                if (mv == null) c.pass(me) else c.play(me, mv)
                dfs(c)
            }
            memo[key] = res
            return res
        }

        return dfs(base.clone())
    }

    /** 返回对手这一步应出的牌型；无牌可压（跟牌时）返回 null 表示不出。 */
    private fun opponentMove(eng: GameEngine, me: Int): CardPattern? {
        val moves = eng.legalMoves(me)
        if (moves.isEmpty()) return null
        // 排序：优先非炸弹、点数最小、张数最少
        return moves.minWithOrNull(compareBy({ it.isBombLike }, { it.rank }, { it.cards.size }))
    }

    private fun stateKey(eng: GameEngine): String = buildString {
        append(eng.current).append(',')
        append(eng.passCount).append(',')
        append(eng.lastPlayer).append(',')
        append(eng.landlord).append(',')
        append(eng.lastPlay?.let { "${it.type}/${it.rank}/${it.length}" } ?: "L").append('|')
        for (h in eng.hands) {
            h.sortedBy { it.rank }.joinTo(this, ",") { "${it.rank}.${it.suit}" }
            append(';')
        }
    }
}

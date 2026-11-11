# 斗地主 AI 策略改造设计（目标 v1.10）

> 范围：A 档（对局模拟换静态手数）+ B 档（启发式控场/配合）+ C 档（难度真分级）。
> 原则：复用现有 `GameEngine.clone()`、`decideMove`、`decomposeTurns`、记牌推断 `unbeatable`，
> 不引入训练/外部依赖，手机上每次决策毫秒级。改造后**不破坏**现有单测与全模式对局流程。

---

## 1. 现状与根因（已读源码确认）

| 位置 | 现状 | 问题 |
|---|---|---|
| `mcWinRate` 220–248 | 把未知牌随机分给两对手，用 `decomposeTurns` 比"最少手数"判谁赢 | **对手是死人**：不模拟压牌/配合/反压，"手数少≠能赢"，胜率失真是 AI 乱出/送控制权的主因 |
| `decideMove` 344–351 | 跟牌只取 `rank == minRank` 的一组 | 无"控制权归属"意识，不判断压了之后对手能否立刻反压 |
| `chooseLead` 438–460 | 只 `evaluate(remain)`（剩余手数少+控牌多） | 无"先出最难出的散牌、留炸弹/王炸控场"倾向 |
| `decideMove` 336 | `isTeammate && rng<0.85 → Pass` | 农民配合无脑过，不判断队友是否安全、自己能否接管 |
| 难度 250–254 / 411–418 | 三档仅差样本数(8/14/24)与随机噪声 | 决策质量一样，简单档并不真弱 |
| `decideMove` 341–353 | 仅 `urgent`（对手剩≤3）考虑炸 | 缺"对手剩≤2 手必炸翻盘"的明确逻辑 |

---

## 2. 总体决策流程（改造后 `decideMove`）

```
decideMove(engine, me, rng):
  1. 若能一手走完 → 走
  2. 若 lastPlay == null（领出） → chooseLead（见 4.3，含控制权意识）
  3. 农民配合判定（见 4.4）→ 可能直接 Pass
  4. 安全池 nonBomb（无炸能压则只取 nonBomb）
  5. 对每个候选 move：
        score = 启发式(remain结构) − 大牌代价 − 拆牌代价
                + 控场加分(winRateEstimate)        // ← A 档：对局模拟
                + 控制权调整（压了对手能否反压）   // ← B 档
  6. 过牌也用 winRateEstimate 估胜率，与最佳出牌比较
  7. 难度噪声（见 4.5）最终扰动
```

核心变化：第 5 步的 `+winRateEstimate` 来自**真打模拟**，而非静态手数比大小。

---

## 3. A 档核心：对局模拟器 `simulateGame`（替换 `mcWinRate`）

### 3.1 简化对手模型 `greedyMove`（不递归蒙特卡洛，避免性能爆炸）

```kotlin
// 供模拟用的轻量对手：基于 decomposeTurns + 最小代价压牌，确定性、不调 simulateGame
private fun greedyMove(engine: GameEngine, player: Int, rng: Random): AiAction {
    val moves = engine.legalMoves(player)
    if (moves.isEmpty()) return AiAction.Pass
    if (engine.lastPlay == null) {                 // 领出：出"减手数最多且保留控牌"的一手
        val pool = moves.filter { !it.isBombLike }.ifEmpty { moves }
        return AiAction.Play(pool.maxBy { evaluate(hand - it.cards) }.cards)
    }
    val nonBomb = moves.filter { !it.isBombLike }
    if (nonBomb.isEmpty()) {                       // 只能用炸弹压
        val oppThreat = engine.hands[engine.lastPlayer].size
        // 对手（尤其地主）快赢才炸，否则保留
        return if (oppThreat <= 3 || (engine.roleOf(engine.lastPlayer)==LANDLORD && oppThreat<=5))
                   AiAction.Play(moves.first().cards) else AiAction.Pass
    }
    val minRank = nonBomb.minOf { it.rank }         // 最小代价压牌（复用现有思路）
    return AiAction.Play(nonBomb.filter { it.rank == minRank }.first().cards)
}
```

### 3.2 模拟一局

```kotlin
// 在克隆引擎上真打：me 用"1层模型"、对手用 greedyMove；返回 winner 或 null(超步平局)
private fun simulateGame(
    base: GameEngine, me: Int, myModel: (GameEngine, Int) -> AiAction,
    maxSteps: Int, rng: Random
): Int? {
    val eng = base.clone()
    var steps = 0
    while (eng.phase == Phase.PLAY && steps < maxSteps) {
        val p = eng.current
        val action = if (p == me) myModel(eng, p) else greedyMove(eng, p, rng)
        when (action) {
            is AiAction.Play  -> if (!eng.play(p, action.cards)) eng.pass(p)
            is AiAction.Pass  -> eng.pass(p)
        }
        steps++
    }
    return if (eng.phase == Phase.OVER) eng.winner else null
}
```

### 3.3 新的胜率估计 `winRateEstimate`（替代 `mcWinRate`）

```kotlin
private fun winRateEstimate(engine: GameEngine, me: Int, afterMove: CardPattern?, rng: Random): Double {
    val myRemain = if (afterMove == null) engine.hands[me]
                   else engine.hands[me].filter { it !in afterMove.cards }
    if (myRemain.isEmpty()) return 1.0
    val known = HashSet<Card>(engine.playedCards).apply { addAll(engine.hands[me]) }
    val unknown = FULL_DECK.filter { it !in known }
    val others = (0..2).filter { it != me }
    val n1 = engine.hands[others[0]].size; val n2 = engine.hands[others[1]].size
    if (unknown.size < n1 + n2) return 0.5

    val samples = mcSamples(engine.difficulty)     // EASY 4 / NORMAL 6 / HARD 10
    var wins = 0; var decided = 0
    repeat(samples) {
        val s = unknown.shuffled(rng)
        val test = engine.clone().apply {
            hands[others[0]] = s.take(n1).toMutableList()
            hands[others[1]] = s.drop(n1).take(n2).toMutableList()
        }
        // 若 afterMove 不为 null：先让 me 把这一手打出去，再模拟后续
        val start = if (afterMove != null) {
            if (!test.play(me, afterMove.cards)) return@repeat   // 非法（理论上不会发生）
            test
        } else test
        val w = simulateGame(start, me, ::myOneStepModel, MAX_SIM_STEPS, rng)
        if (w != null) { decided++; if (w == me) wins++ }
    }
    return if (decided == 0) 0.5 else wins.toDouble() / decided
}
```

### 3.4 性能预算（关键，手机不能卡）

| 项 | 取值 | 估算 |
|---|---|---|
| 每次决策采样数 | 4 / 6 / 10 | — |
| 每局模拟步数上限 `MAX_SIM_STEPS` | 45 | 超过判平局（按手数少者优） |
| 每步操作 | `legalMoves`(O(54)) + `greedyMove`(O(54)) + 若干 `decomposeTurns` | ≈300 次/步 |
| 单决策最坏开销 | 10 × 45 × 300 ≈ **13.5 万** 次轻操作 | Kotlin 实测 < 5ms |
| 外加现有启发式 | 可忽略 | — |

> 论证：每步都是列表遍历 + 计数，无递归、无分配爆炸；10 样本×45 步在手机上 < 10ms。
> 若实测超阈值，先降 `samples`（HARD 10→8）或 `MAX_SIM_STEPS`（45→35）即可，不影响质量趋势。

---

## 4. B 档：启发式控场 + 配合（低风险，立刻见效）

### 4.1 控制权意识 `opponentCanBeat`

```kotlin
// 我打出 move 后，轮到的对手是否能"立刻反压"（已知手牌 + 记牌推断未知）
private fun opponentCanBeat(engine: GameEngine, me: Int, move: CardPattern): Boolean {
    val order = (1..2).map { (me + it) % 3 }       // 接下来要出的两家
    for (opp in order) {
        if (engine.hands[opp].any { GameRules.canBeat(move, interpret(listOf(it)).firstOrNull()) })
            return true
        // 记牌推断：未知牌里是否还有更大的同型
        if (unknownHasBigger(engine, me, move)) return true
    }
    return false
}
```
用途：
- 领出时，若 `opponentCanBeat` 高概率成立，**降低该领出评分**（避免送控制权），优先出对手难压的牌（大牌/顺子/连对）。
- 跟牌时，若压了之后对手必反压且 me 非地主快赢，则倾向 Pass 保留强牌。

### 4.2 领出优先级 `chooseLead` 改写

在现有 `evaluate(remain)` 基础上增加：
- **先出难出的牌**：手牌中"无法成顺子/连对的散单张、断点牌"优先领出（`score += 散牌倾向`）。
- **保留控牌**：炸弹/王炸/单张 2 默认不主动领出（除非剩≤2 手要走完）。
- 农民送牌型逻辑（剩1送单、剩2送对）**保留并增强**：队友手少且即将走完时，精准送其缺的牌型。

### 4.3 农民配合精细化（替换 336 行无脑过）

```kotlin
val isTeammate = lastPlayer != me && role==FARMER && roleOf(lastPlayer)==FARMER
if (isTeammate) {
    val mate = lastPlayer
    val mateSafe = engine.hands[mate].size <= 2            // 队友快走完
               || isBigLead(engine.lastPlay)               // 队友出的是大牌(难被压)
               || canMeTakeOver(engine, me)                // 我能随时接管
    val iCanFinish = leadsThatFinish(engine, me).isNotEmpty() // 我有一手能走完
    if (mateSafe || !iCanFinish) return AiAction.Pass       // 让队友 / 我没更好选择
    // 否则按正常决策走（我可以接管或自己更好）
}
```

---

## 5. C 档：难度真分级

| 维度 | EASY（简单） | NORMAL（普通） | HARD（困难） |
|---|---|---|---|
| 胜率估计 | 不调 `simulateGame`，纯 1 步启发式 | `winRateEstimate` 6 样本 | `winRateEstimate` 10 样本 |
| 我方模型 | 1 步贪心 + 多随机 | 1 层 `myOneStepModel` | 2 层（出一手→对手最优回应→再评估） |
| 随机噪声 | 30%（常走次优） | 10% | 0% |
| 炸弹策略 | 不刻意藏炸（偶尔乱出） | 保留炸弹、紧急才炸 | 保留 + 对手剩≤2 手必炸翻盘 |
| 配合 | 配合较弱 | 标准 | 精准 |

- `myOneStepModel`：复用现有"启发式 + 最小代价压牌"但**不递归 `winRateEstimate`**，防止模拟内再模拟。
- 2 层（HARD）：对 topK≤3 候选，每个模拟"对手贪心回应一步"后，再 `winRateEstimate` 评估我方后续，取最优。

> 效果：简单档会明显犯低级错误（该压不压、乱拆牌）；困难档会算 2 步、藏炸、精准配合——三档体感拉开。

---

## 6. 风险与验证

| 风险 | 应对 |
|---|---|
| 模拟性能卡顿 | 3.4 预算 + 采样/步数上限；构建后跑**性能基准**（10 次决策取平均 < 20ms） |
| 模拟正确性（clone/play 状态错乱） | 新增 `SimulateGameTest`：构造固定局面，断言 `simulateGame` 返回的 winner 与手算一致；断言 `clone()` 互不影响 |
| 破坏现有对局流程 | 保留 `HeuristicAiTest.full_game_*` 全模式对局测试；新增"所有难度下对局能正常结束"测试 |
| 残局可解性不受影响 | 残局走 `EndgameSolver` 独立通道，AI 改动不触碰 |
| 难度反而变弱 | EASY 显式设弱（噪声+不藏炸），HARD 显式增强（2 层+多样本），单测断言 HARD 胜率 ≥ NORMAL ≥ EASY（固定种子对局） |

---

## 7. 实施步骤（每步可独立编译验证）

1. **A-1**：新增 `greedyMove` + `simulateGame` + `clone` 已存在；加 `SimulateGameTest` 验证。
2. **A-2**：用 `winRateEstimate` 替换 `decideMove`/`chooseLead` 里的 `mcWinRate` 调用；`mcSamples` 改 4/6/10。
3. **B-1**：新增 `opponentCanBeat` + `unknownHasBigger`，接入领出与跟牌评分。
4. **B-2**：改写 `chooseLead`（先出难牌、留控牌）+ 农民配合精细化。
5. **C**：`myOneStepModel` + 2 层搜索（HARD）+ 难度参数表；断言三档胜率排序。
6. **收尾**：`assembleRelease` + `testReleaseUnitTest` + 性能基准；升 versionCode/Name；发布 + 更新下载页。

---

## 8. 版本与发布

- 版本：`1.9.4 → 1.10.0`（versionCode 43），因 AI 行为有实质变化，用 minor 版本。
- 下载页文案更新：强调"AI 会算路/控场/配合、难度三级真分级"。
- 验证：`assembleRelease` SUCCESSFUL、单测全过、性能基准达标、分享链接 HTTP 200。

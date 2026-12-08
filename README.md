# 单机斗地主（Android）· v1.11.2

纯本地斗地主：无广告 · 不联网 · 不登录 · 不验证。AI 会算路、控场、配合，且难度三级真分级。

- **形态**：单机 App，零网络请求、零第三方 SDK。
- **平台**：`compileSdk / targetSdk = 36`（Android 16），`minSdk = 26`（Android 8.0+）。
- **语言/UI**：Kotlin 2.2.0 + Jetpack Compose（Material 3），AGP 8.11.0 / Gradle 8.13。
- **依赖**：纯官方 Jetpack 依赖，无广告/统计/支付 SDK；纯 Kotlin、无 native 依赖，天然满足 16KB 内存页要求。

## 下载

预编译 APK 见本仓库 [Releases](https://github.com/jinkdx/doudizhu-android/releases)，直接下载 `doudizhu-v1.11.2.apk` 安装即可（Android 8.0+）。

---

## 功能

### 玩法模式（主菜单可选）
| 模式 | 说明 |
|---|---|
| 经典 | 标准三人斗地主：17 张手牌 + 3 张底牌，叫分 1/2/3 定地主 |
| 癞子 | 随机百变牌（癞子）可替代任意牌，一手牌支持多种解释 |
| 不洗牌 | 固定种子牌序循环发牌，模拟"连发"手感 |
| 残局 | 6 个教学主题关卡（农民配合 / 顺子冲刺 / 炸弹开局 / 三带收官 / 连对突破 / 王炸压轴）：关卡名固定、**牌局按主题随机生成且保证可解**（生成时用 `EndgameSolver` 搜索校验，失败回退固定模板，永不出死局） |

难度：**简单 / 普通 / 困难**。

### 规则引擎（纯 Kotlin，可单测）
- 完整牌型：单、对、三、三带一、三带二、顺子、连对、飞机（带单/带对）、四带二、炸弹、王炸。
- 癞子通配识别：枚举癞子替代点数，支持一手牌多种解释。
- 牌型比较、倍数（炸弹/王炸翻倍、春天/反春天）。

### 拟人 AI（v1.10 起真分级）
- **对局模拟选优**：用 `simulateGame` 真打若干采样估胜率（`winRateEstimate`），替代早期静态比手数；手机端每次决策毫秒级。
- **控制权意识**：判断我压牌后对手能否反压（`opponentCanBeat`），避免白送控制权。
- **性格风格**：每局为两个电脑对手随机分配激进 / 均衡 / 保守三种 `Persona`，叫分倾向、拆牌代价、炸弹欲望、跟牌保守度各不同，打法有变化。
- **农民配合**：识别队友与安全牌，不无脑压牌，能接管或自己能走完时才出。
- **策略**：不盲目拆炸弹/王、保留 2 与王控场、该炸时炸（对手快走完）、叫分按手牌强度打分、以最小代价跟牌。
- **难度真分级**：简单档用少量采样 + 高随机噪声（会犯低级错误）；困难档多样本 + 更优模型；三档体感明显拉开。
- **提示**：`suggestMove` / `rankMoves` 给当前局面推荐出牌。

### UI 与辅助
- 记牌器：左上角「记牌器」按钮展开/收起，与底牌同一行显示。
- 双主题：传统绿桌 / 现代蓝桌，牌桌齿轮里切换。
- 音效（出牌/操作提示音与语音播报）、背景音乐（国风轻快循环 BGM）、震动反馈。
- 屏幕常亮、右上角时钟、叫分(1/2/3/不叫)/不出/提示/出牌/重发等完整操作。
- **诊断导出**：全局崩溃处理器，把设备信息 + 游戏状态快照 + 异常堆栈 + 环形日志写入应用私有目录，设置里可一键导出诊断信息，方便反馈问题。

### Android 16 适配
- Edge-to-edge：内容绘制在状态栏/导航栏之下（`enableEdgeToEdge()` + Compose `Scaffold` 安全区）。
- Predictive Back：Compose `BackHandler` 接管返回。
- 16KB 内存页：纯 Kotlin，无 native 依赖。
- 大屏自适应：Compose 响应式布局，折叠屏/平板可用。

---

## 工程结构

```
app/src/main/java/com/example/doudizhu/
├── MainActivity.kt / DoudizhuApp.kt   # 入口 / Application（安装崩溃处理器）
├── domain/                            # 纯 Kotlin 规则与 AI 核心（可单测）
│   ├── Card.kt / CardPattern.kt       # 牌模型、牌型识别
│   ├── GameRules.kt / MoveGenerator.kt# 合法性、倍数、合法出牌枚举
│   ├── GameEngine.kt                  # 状态机（发牌→叫分→出牌→结算）、clone
│   ├── GameConfig.kt                  # GameMode / Difficulty / 残局预设与随机生成
│   ├── EndgameSolver.kt               # 残局可解性搜索（生成期校验）
│   └── HeuristicAi.kt                 # 启发式 AI（Persona、对局模拟、控场、配合）
├── data/SettingsRepository.kt         # DataStore 本地设置（7 项）
├── audio/AudioEngine.kt               # 音效与 BGM（ToneGenerator 合成）
├── diagnostics/                       # 崩溃处理、日志、诊断导出
└── ui/
    ├── MainMenuScreen.kt              # 玩法/难度/关卡选择
    ├── GameScreen.kt                  # 牌桌、记牌器、出牌操作、设置面板
    ├── GameViewModel.kt               # 对局状态与交互
    ├── Feedback.kt                    # 音效/震动反馈
    ├── components/CardView.kt         # 牌面渲染
    └── theme/Theme.kt                 # Material 3 双主题
app/src/test/java/com/example/doudizhu/domain/   # JUnit 单测
```

---

## 构建

仓库**不含 Gradle Wrapper**，需本地 Gradle 8.13 + Android SDK（API 36）。release 用 `release-key.jks` 签名；该 keystore 未纳入版本库（`.gitignore` 排除 `*.jks`），自行构建时请用你自己的签名文件，或修改 `app/build.gradle.kts` 的 `signingConfigs`。

```bash
cd <仓库根目录>
<GRADLE_HOME>/bin/gradle :app:assembleRelease
```

真机架构过滤为 `arm64-v8a` / `armeabi-v7a`（不含模拟器 x86），故 release APK 体积较小。

用 Android Studio（Narwhal 2025.1+ / AGP 8.11）打开工程根目录也可直接构建运行。

---

## 测试

```bash
cd <仓库根目录>
<GRADLE_HOME>/bin/gradle :app:testDebugUnitTest
```

共 **58** 个 JUnit 单测（纯 JVM，规则引擎与 AI 核心）：

| 测试类 | 数量 | 覆盖 |
|---|---|---|
| `CardPatternTest` | 14 | 牌型识别、比较、癞子通配 |
| `GameEngineTest` | 13 | 状态机、叫分、倍数、结算 |
| `HeuristicAiTest` | 20 | AI 决策、全难度全模式自对弈 |
| `AiStrategyTest` | 9 | 对局模拟、控场、难度分级 |
| `EndgamePresetsTest` | 2 | 残局主题生成与可解性 |

---

## 说明

- 设计文档：《斗地主开发方案.md》（初始方案）、《AI策略改造设计.md》（v1.10 AI 改造目标与验收）。
- 纯本地应用，无后台服务、无账号体系；所有设置存于设备本地 DataStore。

# 单机斗地主（Android 16）

纯本地斗地主：无广告 · 不联网 · 不登录 · 不验证。AI 拟人化、玩法多样。

- **形态**：单机 App，零网络请求、零第三方 SDK。
- **平台**：compileSdk / targetSdk = 36（Android 16），minSdk = 26。
- **语言/UI**：Kotlin + Jetpack Compose（Material 3）。

---

## 已实现（M1 + M2）

- **规则引擎（纯 Kotlin，可单测）**
  - 完整牌型：单、对、三、三带一/二、顺子、连对、飞机（带单/带对）、四带二、炸弹、王炸。
  - 癞子（百变）通配识别：暴力枚举癞子替代点数，支持一手牌多种解释。
  - 牌型比较、倍数（炸弹/王炸翻倍、春天/反春天）。
- **玩法模式**：经典 / 癞子百变 / 不洗牌连发 / 残局闯关（内置 1 关示例）。
- **难度**：简单 / 普通 / 困难（影响 AI 强度与随机性）。
- **基础 AI（规则驱动）**：叫分打分、领出甩牌、最小压制跟牌、农民之间不互压（配合）、难度噪声（更像真人）。
- **UI / 辅助（你确认要的全都有）**
  - 记牌器（显示各家剩余牌）✅
  - 提示出牌按钮 ✅
  - 双主题：**传统写实**（赌场绿）／**简洁现代**（清爽蓝），可在菜单切换 ✅
  - 音效（ToneGenerator 合成，无需音频文件）✅
  - 震动反馈 ✅
- **Android 16 适配**
  - Edge-to-edge 强制：内容绘制在状态栏/导航栏之下（`enableEdgeToEdge()` + Compose `Scaffold` 安全区）。
  - Predictive Back：用 Compose `BackHandler` 接管返回。
  - 16KB 内存页：纯 Kotlin，无 native 依赖，天然合规。
  - 大屏自适应：Compose 响应式布局，折叠屏/平板可用。

---

## 工程结构

```
app/src/main/java/com/example/doudizhu/
 ├─ domain/      规则核心（Card / CardPattern / GameRules / MoveGenerator / GameEngine / HeuristicAi / GameConfig）
 ├─ data/        SettingsRepository（DataStore 本地设置）
 └─ ui/          Compose 界面（MainMenu / GameScreen / GameViewModel / CardView / Feedback / theme）
app/src/test/    CardPatternTest（牌型与比较的 JUnit 测试）
```

---

## 构建与运行

1. 用 **Android Studio（Narwhal 2025.1+ / AGP 8.11）** 打开本工程根目录。
2. 确认已安装 Android SDK（API 36 / Android 16）及构建工具。
3. 连接 Android 16 设备或启动 API 36 模拟器。
4. 运行 `app` 模块（生成 APK / AAB）。

> 依赖版本：Kotlin 2.2.0、AGP 8.11.0、Gradle 8.13、Compose BOM 2025.06.00。
> 纯官方 Jetpack 依赖，无广告/统计/支付 SDK。

### 运行单元测试（验证规则引擎）

规则引擎为纯 Kotlin，可在 JVM 直接测试：

```bash
# 需 Kotlin 编译器（kotlinc）与 junit
kotlinc app/src/main/java/com/example/doudizhu/domain/*.kt \
        app/src/test/java/com/example/doudizhu/domain/CardPatternTest.kt \
        -include-runtime -d engine.jar
java -jar engine.jar org.junit.runner.JUnitCore com.example.doudizhu.domain.CardPatternTest
```

---

## 已知限制（M2 范围，将在后续迭代补齐）

- **AI 拟人升级（M3）**：当前为基础规则 AI；M3 将加入手牌评估函数、蒙特卡洛选优、性格风格（稳健/激进/保守/记牌）、更完善的记牌推断与农民配合。
- **飞机生成**：AI 在 M2 暂不会主动拆出飞机（玩家仍可手动出飞机）；M3 补齐。
- **残局关卡**：当前内置 1 关示例，后续扩展关卡数据与编辑器。
- **不洗牌模式**：以固定种子牌序循环发牌模拟“连发”手感，后续可加入更完整的连发规则与积分。
- **动画/特效**：M2 以功能正确为主，出牌/炸弹等动效在 M5 打磨。

---

## 下一步（M3 → M6）

- M3：拟人 AI 升级（评估/记牌/风格/农民配合/蒙特卡洛）。
- M4：玩法多样化深化（癞子规则完善、残局多关、倍数计分细化）。
- M5：Android 16 体验打磨（动效、音效、暗黑模式、大屏）。
- M6：全量测试 + 真机/模拟器验收 + 打包 AAB/APK。

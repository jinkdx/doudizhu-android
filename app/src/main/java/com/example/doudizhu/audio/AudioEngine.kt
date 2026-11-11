package com.example.doudizhu.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.doudizhu.R
import com.example.doudizhu.domain.CardPattern
import com.example.doudizhu.domain.PatternType

/**
 * 离线音频引擎：
 *  - 短音效 / 语音：SoundPool 预加载，低延迟、防卡顿（资源全部打包在 res/raw，离线可用）。
 *  - 背景音乐：MediaPlayer 循环播放，音量独立且低于音效。
 *
 * 所有音频在构建期由脚本生成为 WAV 落入 res/raw，运行时只读文件、不联网。
 * 注意：资源压缩会做"路径缩短"把 res/raw/xxx.wav 重命名，因此这里用编译期 R.raw.* 常量
 * 建立名称映射，而非运行期 getIdentifier（重命名后后者会失效导致无声）。
 */
object AudioEngine {

    /**
     * 短音效 / 语音的资源映射（不含背景音乐）。
     * 背景音乐单独用 R.raw.bgm_game 走 MediaPlayer —— 时长长、解压后体积超过
     * SoundPool 单样本上限（约 1MB），若一并交给 SoundPool 预加载会加载失败。
     */
    private val SFX_RES = mapOf(
        "sfx_shuffle" to R.raw.sfx_shuffle,
        "sfx_deal" to R.raw.sfx_deal,
        "sfx_play" to R.raw.sfx_play,
        "sfx_pass" to R.raw.sfx_pass,
        "sfx_bomb" to R.raw.sfx_bomb,
        "sfx_rocket" to R.raw.sfx_rocket,
        "sfx_plane" to R.raw.sfx_plane,
        "sfx_straight" to R.raw.sfx_straight,
        "sfx_pair" to R.raw.sfx_pair,
        "sfx_triple1" to R.raw.sfx_triple1,
        "sfx_triple2" to R.raw.sfx_triple2,
        "sfx_bid" to R.raw.sfx_bid,
        "sfx_double" to R.raw.sfx_double,
        "sfx_superdouble" to R.raw.sfx_superdouble,
        "sfx_win" to R.raw.sfx_win,
        "sfx_lose" to R.raw.sfx_lose,
        "v_buyao" to R.raw.v_buyao,
        "v_zhadan" to R.raw.v_zhadan,
        "v_wangzha" to R.raw.v_wangzha,
        "v_feiji" to R.raw.v_feiji,
        "v_shunzi" to R.raw.v_shunzi,
        "v_liandui" to R.raw.v_liandui,
        "v_sandai1" to R.raw.v_sandai1,
        "v_sandai2" to R.raw.v_sandai2,
        "v_qiang" to R.raw.v_qiang,
        "v_jiao" to R.raw.v_jiao,
        "v_buqiang" to R.raw.v_buqiang,
        "v_jiabei" to R.raw.v_jiabei,
        "v_chaoji" to R.raw.v_chaoji,
        "v_hezuo" to R.raw.v_hezuo,
        "v_kuaidian" to R.raw.v_kuaidian,
        // —— 语音随机变体（每条独立 wav，触发时由 pick() 随机抽取）——
        "v_buyao2" to R.raw.v_buyao2,
        "v_buyao3" to R.raw.v_buyao3,
        "v_buyao4" to R.raw.v_buyao4,
        "v_buyao5" to R.raw.v_buyao5,
        "v_zhadan2" to R.raw.v_zhadan2,
        "v_zhadan3" to R.raw.v_zhadan3,
        "v_zhadan4" to R.raw.v_zhadan4,
        "v_wangzha2" to R.raw.v_wangzha2,
        "v_wangzha3" to R.raw.v_wangzha3,
        "v_feiji2" to R.raw.v_feiji2,
        "v_feiji3" to R.raw.v_feiji3,
        "v_shunzi2" to R.raw.v_shunzi2,
        "v_shunzi3" to R.raw.v_shunzi3,
        "v_liandui2" to R.raw.v_liandui2,
        "v_liandui3" to R.raw.v_liandui3,
        "v_sandai1b" to R.raw.v_sandai1b,
        "v_sandai2b" to R.raw.v_sandai2b,
        "v_jiao2" to R.raw.v_jiao2,
        "v_buqiang2" to R.raw.v_buqiang2,
        "v_buqiang3" to R.raw.v_buqiang3,
        "v_jiabei2" to R.raw.v_jiabei2,
        "v_jiabei3" to R.raw.v_jiabei3,
        "v_chaoji2" to R.raw.v_chaoji2,
        "v_hezuo2" to R.raw.v_hezuo2,
        "v_hezuo3" to R.raw.v_hezuo3,
        "v_hezuo4" to R.raw.v_hezuo4,
        "v_kuaidian2" to R.raw.v_kuaidian2,
        "v_kuaidian3" to R.raw.v_kuaidian3,
        "v_da" to R.raw.v_da,
        "v_da2" to R.raw.v_da2,
        "v_da3" to R.raw.v_da3,
        "v_da4" to R.raw.v_da4,
        "v_da5" to R.raw.v_da5,
        "v_da6" to R.raw.v_da6,
        "v_win" to R.raw.v_win,
        "v_win2" to R.raw.v_win2,
        "v_win3" to R.raw.v_win3,
        "v_lose" to R.raw.v_lose,
        "v_lose2" to R.raw.v_lose2,
        "v_lose3" to R.raw.v_lose3
    )

    private var soundPool: SoundPool? = null
    private val sfxIds = mutableMapOf<String, Int>()
    private var bgmPlayer: MediaPlayer? = null
    /** BGM 是否已完成 prepare（未完成前调用 start() 会抛异常，需据此做幂等保护）。 */
    private var bgmPrepared = false
    private var appContext: Context? = null

    private var soundEnabled = true
    private var musicEnabled = true
    private const val BGM_VOLUME = 0.45f

    /**
     * 语音变体池：每个场景一组候选资源名，触发时随机取一条（连续两条不重复），
     * 让同一场景的播报每次略有不同，对标欢乐斗地主的丰富听感。
     * 注：压牌狠话(beat)在"出牌且压过上家"时单独播（与牌型语音二选一）。
     */
    private val rng = java.util.Random()
    private val passPool = listOf("v_buyao", "v_buyao2", "v_buyao3", "v_buyao4", "v_buyao5")
    private val beatPool = listOf("v_da", "v_da2", "v_da3", "v_da4", "v_da5", "v_da6")
    private val bombPool = listOf("v_zhadan", "v_zhadan2", "v_zhadan3", "v_zhadan4")
    private val rocketPool = listOf("v_wangzha", "v_wangzha2", "v_wangzha3")
    private val planePool = listOf("v_feiji", "v_feiji2", "v_feiji3")
    private val straightPool = listOf("v_shunzi", "v_shunzi2", "v_shunzi3")
    private val dStraightPool = listOf("v_liandui", "v_liandui2", "v_liandui3")
    private val triple1Pool = listOf("v_sandai1", "v_sandai1b")
    private val triple2Pool = listOf("v_sandai2", "v_sandai2b")
    private val bidPool = listOf("v_jiao", "v_jiao2", "v_qiang")      // 叫地主 / 我叫 / 抢地主
    private val noBidPool = listOf("v_buqiang", "v_buqiang2", "v_buqiang3")
    private val doublePool = listOf("v_jiabei", "v_jiabei2", "v_jiabei3")
    private val superDoublePool = listOf("v_chaoji", "v_chaoji2")
    private val winPool = listOf("v_win", "v_win2", "v_win3")
    private val losePool = listOf("v_lose", "v_lose2", "v_lose3")
    private val coopPool = listOf("v_hezuo", "v_hezuo2", "v_hezuo3", "v_hezuo4")
    private val hurryPool = listOf("v_kuaidian", "v_kuaidian2", "v_kuaidian3")

    /** 从池中随机取一条；记录上次选择，避免相邻两次播同一句。 */
    private val lastVariant = mutableMapOf<String, String>()
    private fun pick(key: String, pool: List<String>): String {
        val last = lastVariant[key]
        val cand = if (pool.size > 1 && last != null) pool.filter { it != last } else pool
        val choice = cand[rng.nextInt(cand.size)]
        lastVariant[key] = choice
        return choice
    }

    /** MediaPlayer 必须在带 Looper 的线程上操作，统一投递到主线程执行。 */
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /** 在应用入口调用一次（传入 applicationContext）。重复调用安全。 */
    fun init(context: Context) {
        if (soundPool != null) return
        appContext = context.applicationContext
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        soundPool = SoundPool.Builder()
            .setMaxStreams(10)
            .setAudioAttributes(attrs)
            .build()

        // 预加载全部短音效与语音，避免首次播放卡顿（背景音乐不在此列，见 SFX_RES 注释）
        SFX_RES.forEach { (name, id) -> preload(name, id) }
    }

    private fun preload(name: String, id: Int) {
        val ctx = appContext ?: return
        try {
            sfxIds[name] = soundPool!!.load(ctx, id, 1)
        } catch (_: Throwable) {
        }
    }

    fun setSoundEnabled(on: Boolean) { soundEnabled = on }
    fun setMusicEnabled(on: Boolean) {
        musicEnabled = on
        if (on) startBgm() else stopBgm()
    }

    /** 播放一个已预加载的短音效 / 语音资源（按 res/raw 文件名，不含扩展名）。 */
    fun play(name: String, volume: Float = 1.0f) {
        if (!soundEnabled) return
        val sp = soundPool ?: return
        val id = sfxIds[name] ?: return
        try {
            sp.play(id, volume, volume, 1, 0, 1.0f)
        } catch (_: Throwable) {
        }
    }

    // ---------------- 高层语义接口 ----------------

    /** 发牌：洗牌哗啦声 + 卡牌轻响。 */
    fun onDeal() {
        play("sfx_shuffle", 0.9f)
        play("sfx_deal", 0.8f)
    }

    /**
     * 出牌：先播牌型音效（与语音解耦，始终保留），再按场景播语音。
     *  - isCover=true（压过上家）：只播压牌狠话（二选一，不播牌型语音），对抗感更强；
     *  - isCover=false（领出）：按牌型播对应语音（带随机变体）。
     */
    fun onPlay(pattern: CardPattern?, isCover: Boolean = false) {
        if (pattern == null) { play("sfx_play"); return }
        val sfx = when (pattern.type) {
            PatternType.ROCKET -> "sfx_rocket"
            PatternType.BOMB -> "sfx_bomb"
            PatternType.PLANE, PatternType.PLANE_WITH_SINGLES, PatternType.PLANE_WITH_PAIRS -> "sfx_plane"
            PatternType.STRAIGHT -> "sfx_straight"
            PatternType.DOUBLE_STRAIGHT -> "sfx_pair"
            PatternType.TRIPLE_WITH_SINGLE -> "sfx_triple1"
            PatternType.TRIPLE_WITH_PAIR -> "sfx_triple2"
            else -> "sfx_play"
        }
        play(sfx)
        if (isCover) {
            play(pick("beat", beatPool))
        } else {
            val voice = when (pattern.type) {
                PatternType.ROCKET -> pick("rocket", rocketPool)
                PatternType.BOMB -> pick("bomb", bombPool)
                PatternType.PLANE, PatternType.PLANE_WITH_SINGLES, PatternType.PLANE_WITH_PAIRS -> pick("plane", planePool)
                PatternType.STRAIGHT -> pick("straight", straightPool)
                PatternType.DOUBLE_STRAIGHT -> pick("dstraight", dStraightPool)
                PatternType.TRIPLE_WITH_SINGLE -> pick("triple1", triple1Pool)
                PatternType.TRIPLE_WITH_PAIR -> pick("triple2", triple2Pool)
                else -> null
            }
            voice?.let { play(it) }
        }
    }

    /** 不出 / 过：轻提示音 + 随机“不要/要不起/过/不出/算你狠”。 */
    fun onPass() {
        play("sfx_pass", 0.8f)
        play(pick("pass", passPool))
    }

    /** 叫分：短促提示音 + 随机语音（不叫/不抢/放弃；叫地主/我叫/抢地主）。 */
    fun onBid(score: Int) {
        play("sfx_bid", 0.8f)
        if (score <= 0) play(pick("nobid", noBidPool)) else play(pick("bid", bidPool))
    }

    /** 倍数提升（炸弹/王炸）：音效 + 随机语音（加倍/我跟/翻倍；超级加倍/超级翻倍）。 */
    fun onMultiplierUp(level: Int) {
        if (level >= 2) {
            play("sfx_superdouble")
            play(pick("superdbl", superDoublePool))
        } else {
            play("sfx_double")
            play(pick("dbl", doublePool))
        }
    }

    fun onWin() { play("sfx_win"); play(pick("win", winPool)) }
    fun onLose() { play("sfx_lose"); play(pick("lose", losePool)) }
    fun onCooperate() = play(pick("coop", coopPool))
    fun onHurry() = play(pick("hurry", hurryPool))

    // ---------------- 背景音乐 ----------------

    fun startBgm() {
        if (!musicEnabled) return
        mainHandler.post { startBgmInternal() }
    }

    /**
     * 真正启动 BGM。要点：
     *  - 每次都是「新建 → 异步 prepare → onPrepared 后 start」，避免阻塞调用线程；
     *  - 出错时释放并置空，下次调用（或用户在设置里重新开关音乐）即可自愈重建。
     */
    private fun startBgmInternal() {
        if (!musicEnabled) return
        val ctx = appContext ?: return
        try {
            val existing = bgmPlayer
            if (existing != null) {
                // 已在准备中/播放中就不要重复 start（Preparing 状态调 start 会抛异常）
                if (!existing.isPlaying && bgmPrepared) {
                    try { existing.start() } catch (t: Throwable) { Log.w("AudioEngine", "bgm resume failed", t) }
                }
                return
            }
            bgmPrepared = false
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            // 用 AssetFileDescriptor 精确指定偏移与长度（资源被压缩重命名也不受影响，
            // 且未压缩存储时可直接 seek，循环无爆音）
            val afd = ctx.resources.openRawResourceFd(R.raw.bgm_game)
            mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()
            mp.isLooping = true
            mp.setVolume(BGM_VOLUME, BGM_VOLUME)
            mp.setOnErrorListener { player, what, extra ->
                Log.w("AudioEngine", "bgm error what=$what extra=$extra，释放后等待重建")
                bgmPrepared = false
                try { player.release() } catch (_: Throwable) {}
                if (bgmPlayer === player) bgmPlayer = null
                true
            }
            mp.setOnPreparedListener { player ->
                bgmPrepared = true
                try {
                    if (musicEnabled) player.start()
                } catch (t: Throwable) {
                    Log.w("AudioEngine", "bgm start failed", t)
                }
            }
            bgmPlayer = mp
            mp.prepareAsync()
        } catch (t: Throwable) {
            Log.w("AudioEngine", "startBgm failed", t)
            try { bgmPlayer?.release() } catch (_: Throwable) {}
            bgmPlayer = null
            bgmPrepared = false
        }
    }

    fun pauseBgm() {
        mainHandler.post {
            try {
                if (bgmPlayer?.isPlaying == true) bgmPlayer?.pause()
            } catch (_: Throwable) {
            }
        }
    }

    fun resumeBgm() {
        if (musicEnabled) startBgm()
    }

    /**
     * 停止背景音乐。
     * 关键：MediaPlayer 一旦 stop() 就进入 Stopped 状态，必须重新 prepare 才能再 start，
     * 否则后续 start() 抛 IllegalStateException 会被静默吞掉，表现为“音乐永久失效”。
     * 这里直接 release 并置空，下次 startBgm 会重新创建，开关音乐始终可用。
     */
    fun stopBgm() {
        mainHandler.post {
            try {
                bgmPlayer?.stop()
                bgmPlayer?.release()
            } catch (_: Throwable) {
            }
            bgmPlayer = null
            bgmPrepared = false
        }
    }

    fun release() {
        mainHandler.post {
            try {
                soundPool?.release()
                soundPool = null
                bgmPlayer?.release()
                bgmPlayer = null
                bgmPrepared = false
            } catch (_: Throwable) {
            }
        }
    }
}

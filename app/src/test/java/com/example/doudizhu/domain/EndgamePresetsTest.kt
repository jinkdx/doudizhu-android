package com.example.doudizhu.domain

import org.junit.Assert.*
import org.junit.Test
import java.util.Random

/** 残局主题随机生成 + 可解性校验测试。 */
class EndgamePresetsTest {

    @Test
    fun every_theme_generates_varied_and_solvable_deals() {
        val rng = Random(12345L)
        repeat(6) { theme ->
            val builds = List(20) { EndgamePresets.buildPreset(theme, rng) }

            // 生成器保证玩家（地主）为 0；极少数回退模板第1关为农民，允许但不计入
            val generated = builds.filter { it.landlord == 0 }
            assertTrue("主题 $theme 生成数过少: ${generated.size}", generated.size >= 15)

            // 每副牌无重复
            for (p in generated) {
                val all = p.hands.flatten() + p.bottom
                assertEquals(all.size, all.toSet().size)
            }

            // 可解：玩家（地主）存在必胜线
            for (p in generated) {
                val eng = GameEngine(GameMode.ENDGAME, Difficulty.NORMAL, Random(1L))
                eng.applyPreset(p)
                assertTrue("主题 $theme 残局不可解", EndgameSolver.canLandlordWin(eng, Random(1L)))
            }

            // 多样性：同一主题多次生成应得到不同牌局
            val sig = generated.map { deal ->
                deal.hands.flatten().sortedBy { it.rank * 10 + it.suit }.joinToString()
            }.toSet()
            assertTrue("主题 $theme 缺乏多样性: ${sig.size}", sig.size >= 10)
        }
    }

    @Test
    fun generated_deals_keep_theme_signature() {
        val rng = Random(777L)
        // 王炸压轴：地主手牌应含双王
        val rocket = EndgamePresets.buildPreset(5, rng)
        val landlordCards = rocket.hands[0]
        assertTrue(landlordCards.any { it.rank == RANK_SMALL_JOKER } && landlordCards.any { it.rank == RANK_BIG_JOKER })

        // 炸弹开局：地主手牌应含一个四张同点（炸弹）
        val bomb = EndgamePresets.buildPreset(2, rng)
        val counts = bomb.hands[0].groupingBy { it.rank }.eachCount()
        assertTrue("地主应有炸弹", counts.any { it.value == 4 })
    }
}

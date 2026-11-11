package com.example.doudizhu.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.doudizhu.domain.Difficulty
import com.example.doudizhu.domain.EndgamePresets
import com.example.doudizhu.domain.GameMode

/**
 * 主菜单：只保留玩法、难度与开始。
 *
 * 背景 / 记牌器 / 提示 / 音效 / 震动等设置统一移到牌桌内（右上角齿轮按钮），
 * 避免两处设置入口造成困惑。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainMenuScreen(
    onStart: (GameMode, Difficulty, Int) -> Unit,
    onExportDiagnostics: () -> Unit
) {
    var mode by remember { mutableStateOf(GameMode.CLASSIC) }
    var difficulty by remember { mutableStateOf(Difficulty.NORMAL) }
    var preset by remember { mutableIntStateOf(0) }

    Scaffold(topBar = { TopAppBar(title = { Text("单机斗地主") }) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("选择玩法", style = MaterialTheme.typography.titleMedium)
            Segmented(
                options = listOf("经典", "癞子", "不洗牌", "残局"),
                selected = mode.ordinal
            ) { idx ->
                mode = GameMode.values()[idx]
                if (mode == GameMode.ENDGAME) preset = 0
            }

            Text("难度", style = MaterialTheme.typography.titleMedium)
            Segmented(
                options = listOf("简单", "普通", "困难"),
                selected = difficulty.ordinal
            ) { idx -> difficulty = Difficulty.values()[idx] }

            // 残局模式：选择关卡
            if (mode == GameMode.ENDGAME) {
                Text("选择关卡", style = MaterialTheme.typography.titleMedium)
                val levels = EndgamePresets.themeNames
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (i in levels.indices step 2) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            LevelChip(levels[i], preset == i, Modifier.weight(1f)) { preset = i }
                            if (i + 1 < levels.size) {
                                LevelChip(levels[i + 1], preset == i + 1, Modifier.weight(1f)) { preset = i + 1 }
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                Text(
                    levels.getOrNull(preset)?.let { "当前：$it（牌局随机生成）" } ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                "进入牌局后，点右上角齿轮可随时调整：背景风格、记牌器、提示出牌、音效、震动。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { onStart(mode, difficulty, preset) },
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                Text("开始游戏", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                "纯本地运行 · 无广告 · 不联网 · 不登录",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text("诊断与调试", style = MaterialTheme.typography.titleMedium)
            OutlinedButton(
                onClick = onExportDiagnostics,
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Text("导出诊断信息（设备/日志/崩溃）")
            }
            Text(
                "如遇异常，可导出诊断信息并通过系统分享发送，便于排查。仅本地生成，不上传任何服务器。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 关卡选择芯片。 */
@Composable
private fun LevelChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                label,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
            )
        },
        leadingIcon = if (selected) {
            {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize)
                )
            }
        } else null,
        modifier = modifier
    )
}

@Composable
private fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEachIndexed { i, label ->
            val sel = i == selected
            FilterChip(
                selected = sel,
                onClick = { onSelect(i) },
                label = {
                    Text(
                        label,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal
                    )
                },
                leadingIcon = if (sel) {
                    {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(FilterChipDefaults.IconSize)
                        )
                    }
                } else null,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

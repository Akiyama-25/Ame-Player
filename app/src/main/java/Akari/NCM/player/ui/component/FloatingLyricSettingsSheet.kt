package Akari.NCM.player.ui.component

import Akari.NCM.player.data.FloatingLyricAlignment
import Akari.NCM.player.data.ThemePrefs
import Akari.NCM.player.ui.theme.EdgeToEdgeDialogWindowEffect
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * 桌面歌词悬浮窗外观与行为定制面板（Material 3 Expressive 风格）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FloatingLyricSettingsSheet(
    hasOverlayPermission: Boolean,
    onRequestOverlayPermission: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleLocked: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val enabled by ThemePrefs.floatingLyricEnabledFlow.collectAsState()
    val locked by ThemePrefs.floatingLyricLockedFlow.collectAsState()
    val fontSizeSp by ThemePrefs.floatingLyricFontSizeSpFlow.collectAsState()
    val strokeEnabled by ThemePrefs.floatingLyricStrokeEnabledFlow.collectAsState()
    val strokeWidthDp by ThemePrefs.floatingLyricStrokeWidthDpFlow.collectAsState()
    val bgAlpha by ThemePrefs.floatingLyricBgAlphaFlow.collectAsState()
    val alignment by ThemePrefs.floatingLyricTextAlignmentFlow.collectAsState()
    val showTranslation by ThemePrefs.floatingLyricShowTranslationFlow.collectAsState()
    val showRomaji by ThemePrefs.floatingLyricShowRomajiFlow.collectAsState()
    val autoHideOnPause by ThemePrefs.floatingLyricAutoHideOnPauseFlow.collectAsState()
    val autoHideInPlayer by ThemePrefs.floatingLyricAutoHideInPlayerScreenFlow.collectAsState()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { BottomSheetDefaults.DragHandle() },
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        EdgeToEdgeDialogWindowEffect()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .padding(bottom = 28.dp)
                .testTag("floating_lyric_settings_sheet")
        ) {
            Text(
                text = "桌面歌词悬浮窗",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(14.dp))

            if (!hasOverlayPermission) {
                Button(
                    onClick = onRequestOverlayPermission,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("btn_request_overlay_permission")
                ) {
                    Text("授予悬浮窗权限")
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            SheetSwitchRow(
                title = "启用桌面歌词",
                checked = enabled,
                onCheckedChange = onToggleEnabled,
                testTag = "switch_floating_lyric_enabled"
            )

            if (enabled) {
                SheetSwitchRow(
                    title = "锁定悬浮窗（触摸穿透）",
                    checked = locked,
                    onCheckedChange = onToggleLocked,
                    testTag = "switch_floating_lyric_locked"
                )
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            )

            // 字号
            SheetSliderRow(
                title = "主歌词字号",
                valueLabel = "${fontSizeSp.roundToInt()} sp",
                value = fontSizeSp,
                valueRange = 12f..32f,
                onValueChange = { ThemePrefs.floatingLyricFontSizeSp = it }
            )

            // 描边与底板
            SheetSwitchRow(
                title = "文字描边",
                checked = strokeEnabled,
                onCheckedChange = { ThemePrefs.floatingLyricStrokeEnabled = it },
                testTag = "switch_floating_lyric_stroke"
            )

            if (strokeEnabled) {
                SheetSliderRow(
                    title = "描边宽度",
                    valueLabel = String.format("%.1f dp", strokeWidthDp),
                    value = strokeWidthDp,
                    valueRange = 0.5f..5f,
                    onValueChange = { ThemePrefs.floatingLyricStrokeWidthDp = it }
                )
            }

            SheetSliderRow(
                title = "胶囊底板不透明度",
                valueLabel = "${(bgAlpha * 100f).roundToInt()}%",
                value = bgAlpha,
                valueRange = 0f..0.9f,
                onValueChange = { ThemePrefs.floatingLyricBgAlpha = it }
            )

            // 对齐方式
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "对齐方式",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FloatingLyricAlignment.entries.forEach { item ->
                    FilterChip(
                        selected = alignment == item,
                        onClick = { ThemePrefs.floatingLyricTextAlignment = item },
                        label = { Text(item.label) }
                    )
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            )

            SheetSwitchRow(
                title = "显示发音（罗马音）",
                checked = showRomaji,
                onCheckedChange = { ThemePrefs.floatingLyricShowRomaji = it },
                testTag = "switch_floating_lyric_romaji"
            )

            SheetSwitchRow(
                title = "显示翻译",
                checked = showTranslation,
                onCheckedChange = { ThemePrefs.floatingLyricShowTranslation = it },
                testTag = "switch_floating_lyric_translation"
            )

            SheetSwitchRow(
                title = "暂停 10 秒后自动隐藏",
                checked = autoHideOnPause,
                onCheckedChange = { ThemePrefs.floatingLyricAutoHideOnPause = it },
                testTag = "switch_floating_lyric_auto_hide_pause"
            )

            SheetSwitchRow(
                title = "播放页内自动隐藏",
                checked = autoHideInPlayer,
                onCheckedChange = { ThemePrefs.floatingLyricAutoHideInPlayerScreen = it },
                testTag = "switch_floating_lyric_auto_hide_player"
            )
        }
    }
}

@Composable
private fun SheetSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(12.dp))
        AmeSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun SheetSliderRow(
    title: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        AmeSlider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange
        )
    }
}

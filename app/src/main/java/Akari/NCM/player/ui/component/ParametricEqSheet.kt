package Akari.NCM.player.ui.component

import Akari.NCM.player.core.eq.AudioOutputDeviceType
import Akari.NCM.player.core.eq.EqBand
import Akari.NCM.player.core.eq.EqCatalogSource
import Akari.NCM.player.core.eq.EqMode
import Akari.NCM.player.core.eq.EqOutputRouteStatus
import Akari.NCM.player.core.eq.EqResponseCalculator
import Akari.NCM.player.core.eq.EqState
import Akari.NCM.player.core.eq.FilterType
import Akari.NCM.player.core.eq.GraphicEqDefaults
import Akari.NCM.player.core.eq.GraphicEqPreset
import Akari.NCM.player.core.eq.GraphicEqPresets
import Akari.NCM.player.core.eq.HeadphoneFormFactor
import Akari.NCM.player.core.eq.ManualEqStyle
import Akari.NCM.player.core.eq.MatchCompatibility
import Akari.NCM.player.core.eq.OpraHeadphonePreset
import Akari.NCM.player.core.eq.SquigTargetCurve
import Akari.NCM.player.core.eq.SquiglinkParser
import Akari.NCM.player.core.eq.UserEqPreset
import Akari.NCM.player.ui.theme.EdgeToEdgeDialogWindowEffect
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Cable
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

private const val MAX_MANUAL_BANDS = 16
private const val MIN_FREQ_HZ = 20.0
private const val MAX_FREQ_HZ = 20000.0
private const val MIN_GAIN_DB = -12.0
private const val MAX_GAIN_DB = 12.0
private const val MIN_Q = 0.2
private const val MAX_Q = 10.0
private const val ASYNC_FILTER_THRESHOLD = 500
private const val SEARCH_DEBOUNCE_MS = 100L

data class ParametricEqCallbacks(
    val onSetEnabled: (Boolean) -> Unit = {},
    val onSetMode: (EqMode) -> Unit = {},
    val onSetManualEqStyle: (ManualEqStyle) -> Unit = {},
    val onUpdateManualBands: (List<EqBand>) -> Unit = {},
    val onUpdateGraphicEqGains: (List<Double>) -> Unit = {},
    val onConvertGraphicToParametric: () -> Unit = {},
    val onSetAutoPreamp: (Boolean) -> Unit = {},
    val onSetPreampOffsetDb: (Double) -> Unit = {},
    val onSetManualPreampDb: (Double) -> Unit = {},
    val onSelectHeadphoneA: (OpraHeadphonePreset?) -> Unit = {},
    val onSelectHeadphoneB: (OpraHeadphonePreset?) -> Unit = {},
    val onSaveUserPreset: (String) -> Unit = {},
    val onApplyUserPreset: (UserEqPreset) -> Unit = {},
    val onDeleteUserPreset: (String) -> Unit = {},
    val onSetRememberPerOutputDevice: (Boolean) -> Unit = {},
    val onSetPreferUsbHardwareVolume: (Boolean) -> Unit = {},
    val onSetCatalogSource: (EqCatalogSource) -> Unit = {},
    val onSetSquigTargetCurve: (SquigTargetCurve) -> Unit = {},
    val onRefreshOpraCatalog: () -> Unit = {},
    val onEnsureOpraCatalog: () -> Unit = onRefreshOpraCatalog
)

/**
 * 参数均衡器（PEQ）与 OPRA 耳机校正 / A→B 耳机模拟底部面板（Material 3 Expressive 风格）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParametricEqSheet(
    eqState: EqState,
    callbacks: ParametricEqCallbacks,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val layoutDirection = LocalLayoutDirection.current
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    // 同时读取宿主窗口与弹窗窗口的 statusBars + displayCutout，避免部分 ROM（如 HyperOS）
    // 在 ModalBottomSheet 首帧或弹窗窗口中未及时派发前置摄像头挖孔 inset 导致闪烁或重叠。
    val hostTopSafeInset = WindowInsets.statusBars
        .union(WindowInsets.displayCutout)
        .asPaddingValues()
        .calculateTopPadding()
    val hostCutoutPadding = WindowInsets.displayCutout.asPaddingValues()
    val hostCutoutStart = hostCutoutPadding.calculateStartPadding(layoutDirection)
    val hostCutoutEnd = hostCutoutPadding.calculateEndPadding(layoutDirection)

    LaunchedEffect(eqState.mode) {
        if (eqState.mode != EqMode.MANUAL &&
            eqState.opraCatalog.isEmpty() &&
            !eqState.isOpraLoading &&
            eqState.opraError == null
        ) {
            callbacks.onEnsureOpraCatalog()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            val dialogTopSafeInset = WindowInsets.statusBars
                .union(WindowInsets.displayCutout)
                .asPaddingValues()
                .calculateTopPadding()
            ParametricEqDragHandle(
                topSafeInset = maxOf(hostTopSafeInset, dialogTopSafeInset)
            )
        },
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
    ) {
        EdgeToEdgeDialogWindowEffect()
        val dialogCutoutPadding = WindowInsets.displayCutout.asPaddingValues()
        val sheetSideMargin = ((screenWidth - BottomSheetDefaults.SheetMaxWidth) / 2f)
            .coerceAtLeast(0.dp)
        val horizontalStartCutout = resolveSheetHorizontalCutoutInset(
            cutoutInset = maxOf(hostCutoutStart, dialogCutoutPadding.calculateStartPadding(layoutDirection)),
            sheetSideMargin = sheetSideMargin
        )
        val horizontalEndCutout = resolveSheetHorizontalCutoutInset(
            cutoutInset = maxOf(hostCutoutEnd, dialogCutoutPadding.calculateEndPadding(layoutDirection)),
            sheetSideMargin = sheetSideMargin
        )
        val bottomInset = WindowInsets.navigationBars.union(WindowInsets.ime)
            .asPaddingValues()
            .calculateBottomPadding()
        AmeGlasmioDialogBackdrop(
            backgroundColor = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
        ) {
            ParametricEqContent(
                eqState = eqState,
                callbacks = callbacks,
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(),
                contentPadding = PaddingValues(
                    start = 20.dp + horizontalStartCutout,
                    end = 20.dp + horizontalEndCutout,
                    bottom = bottomInset + 28.dp
                )
            )
        }
    }
}

/**
 * 计算全屏沉浸式 PEQ 底部面板的拖拽指示条顶部间距：
 * - 当顶部存在状态栏或前置摄像头挖孔（[topSafeInset] > 0）时，拖拽条下移至安全区下方并保留 12.dp 呼吸间距，
 *   保持面板背景延伸至状态栏的沉浸体验，同时完整避让前置摄像头与状态栏图标；
 * - 当无顶部安全区偏移（如分屏下半屏或无系统栏环境）时，保持 Material 3 标准 22.dp 顶部间距。
 */
internal fun resolveParametricEqDragHandleTopPadding(topSafeInset: Dp): Dp =
    maxOf(topSafeInset + 12.dp, 22.dp)

internal fun resolveParametricEqDragHandleBottomPadding(topSafeInset: Dp): Dp =
    if (topSafeInset > 0.dp) 12.dp else 22.dp

/**
 * 计算横屏下居中受限宽度的底部面板与左右摄像头挖孔实际重叠的额外避让边距。
 */
internal fun resolveSheetHorizontalCutoutInset(
    cutoutInset: Dp,
    sheetSideMargin: Dp
): Dp = (cutoutInset - sheetSideMargin).coerceAtLeast(0.dp)

@Composable
internal fun ParametricEqDragHandle(
    topSafeInset: Dp,
    modifier: Modifier = Modifier
) {
    val topPadding = resolveParametricEqDragHandleTopPadding(topSafeInset)
    val bottomPadding = resolveParametricEqDragHandleBottomPadding(topSafeInset)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .testTag("eq_drag_handle")
            .padding(top = topPadding, bottom = bottomPadding),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.testTag("eq_drag_handle_pill"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            shape = CircleShape
        ) {
            Box(modifier = Modifier.size(width = 32.dp, height = 4.dp))
        }
    }
}

/**
 * 可独立渲染与测试的参数均衡器主体内容。
 * 使用单一 [LazyColumn] 懒加载渲染所有分区与 OPRA 耳机预设目录，避免万级条目在主线程全量组合导致 ANR。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ParametricEqContent(
    eqState: EqState,
    callbacks: ParametricEqCallbacks,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp)
) {
    var showSavePresetDialog by remember { mutableStateOf(false) }

    var correctionSearchQuery by remember { mutableStateOf("") }
    var correctionFormFactor by remember { mutableStateOf<HeadphoneFormFactor?>(null) }

    var matchSearchQuery by remember { mutableStateOf("") }
    var matchFormFactor by remember { mutableStateOf<HeadphoneFormFactor?>(null) }
    var onlySameAuthorAndTarget by remember { mutableStateOf(true) }
    var activeSlot by remember { mutableIntStateOf(if (eqState.selectedHeadphoneA == null) 0 else 1) }

    val filteredCorrectionCatalog = if (eqState.mode == EqMode.HEADPHONE_CORRECTION) {
        rememberFilteredOpraCatalog(
            catalog = eqState.opraCatalog,
            searchQuery = correctionSearchQuery,
            formFactorFilter = correctionFormFactor,
            strictReference = null
        )
    } else {
        emptyList()
    }

    val matchStrictReference = if (onlySameAuthorAndTarget && activeSlot == 1) {
        eqState.selectedHeadphoneA
    } else {
        null
    }
    val filteredMatchCatalog = if (eqState.mode == EqMode.HEADPHONE_MATCH) {
        rememberFilteredOpraCatalog(
            catalog = eqState.opraCatalog,
            searchQuery = matchSearchQuery,
            formFactorFilter = matchFormFactor,
            strictReference = matchStrictReference
        )
    } else {
        emptyList()
    }

    LazyColumn(
        modifier = modifier.testTag("parametric_eq_content"),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Header & Signal Path Status Badge
        item(key = "eq_header", contentType = "header") {
            HeaderSection(
                eqState = eqState,
                onSetEnabled = callbacks.onSetEnabled
            )
        }

        // 2. Real-time Frequency Response Curve
        item(key = "eq_curve", contentType = "curve") {
            FrequencyResponseSection(eqState = eqState)
        }

        // 2.5 Global Preamp & Manual Offset Control (shared across all 3 modes)
        item(key = "eq_preamp_control", contentType = "preamp_control") {
            PreampControlCard(
                eqState = eqState,
                onSetAutoPreamp = callbacks.onSetAutoPreamp,
                onSetPreampOffsetDb = callbacks.onSetPreampOffsetDb,
                onSetManualPreampDb = callbacks.onSetManualPreampDb
            )
        }

        // 3. 3 Mode Tabs
        item(key = "eq_mode_tabs", contentType = "mode_tabs") {
            EqModeTabsSection(
                currentMode = eqState.mode,
                onSetMode = callbacks.onSetMode
            )
        }

        // 4. Mode Body (lazy items)
        when (eqState.mode) {
            EqMode.MANUAL -> manualPeqItems(
                eqState = eqState,
                callbacks = callbacks,
                onRequestSavePreset = { showSavePresetDialog = true }
            )

            EqMode.HEADPHONE_CORRECTION -> headphoneCorrectionItems(
                eqState = eqState,
                filteredCatalog = filteredCorrectionCatalog,
                searchQuery = correctionSearchQuery,
                onSearchQueryChange = { correctionSearchQuery = it },
                formFactorFilter = correctionFormFactor,
                onFormFactorChange = { correctionFormFactor = it },
                callbacks = callbacks
            )

            EqMode.HEADPHONE_MATCH -> headphoneMatchItems(
                eqState = eqState,
                filteredCatalog = filteredMatchCatalog,
                searchQuery = matchSearchQuery,
                onSearchQueryChange = { matchSearchQuery = it },
                formFactorFilter = matchFormFactor,
                onFormFactorChange = { matchFormFactor = it },
                onlySameAuthorAndTarget = onlySameAuthorAndTarget,
                onOnlySameAuthorAndTargetChange = { onlySameAuthorAndTarget = it },
                activeSlot = activeSlot,
                onActiveSlotChange = { activeSlot = it },
                callbacks = callbacks
            )
        }

        // 5. Device & Safety Footer
        item(key = "eq_footer", contentType = "footer") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 4.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                )
                DeviceAndSafetyFooter(
                    eqState = eqState,
                    onSetRememberPerOutputDevice = callbacks.onSetRememberPerOutputDevice,
                    onSetPreferUsbHardwareVolume = callbacks.onSetPreferUsbHardwareVolume
                )
            }
        }
    }

    if (showSavePresetDialog) {
        SaveUserPresetDialog(
            onDismiss = { showSavePresetDialog = false },
            onConfirm = { name ->
                callbacks.onSaveUserPreset(name)
                showSavePresetDialog = false
            }
        )
    }
}

@Composable
private fun rememberFilteredOpraCatalog(
    catalog: List<OpraHeadphonePreset>,
    searchQuery: String,
    formFactorFilter: HeadphoneFormFactor?,
    strictReference: OpraHeadphonePreset?
): List<OpraHeadphonePreset> {
    val hasNoFilter = searchQuery.isBlank() && formFactorFilter == null && strictReference == null
    if (hasNoFilter) {
        return catalog
    }
    if (catalog.size <= ASYNC_FILTER_THRESHOLD) {
        return remember(catalog, searchQuery, formFactorFilter, strictReference) {
            filterOpraCatalog(
                catalog = catalog,
                searchQuery = searchQuery,
                formFactorFilter = formFactorFilter,
                strictReference = strictReference
            )
        }
    }

    var filtered by remember(catalog) { mutableStateOf(catalog) }
    LaunchedEffect(catalog, searchQuery, formFactorFilter, strictReference) {
        if (searchQuery.isNotBlank()) {
            delay(SEARCH_DEBOUNCE_MS)
        }
        filtered = withContext(Dispatchers.Default) {
            filterOpraCatalog(
                catalog = catalog,
                searchQuery = searchQuery,
                formFactorFilter = formFactorFilter,
                strictReference = strictReference
            )
        }
    }
    return filtered
}

internal fun filterOpraCatalog(
    catalog: List<OpraHeadphonePreset>,
    searchQuery: String,
    formFactorFilter: HeadphoneFormFactor?,
    strictReference: OpraHeadphonePreset? = null
): List<OpraHeadphonePreset> {
    val normalizedQuery = searchQuery.trim().lowercase(Locale.ROOT)
    if (normalizedQuery.isEmpty() && formFactorFilter == null && strictReference == null) {
        return catalog
    }
    val tokens = if (normalizedQuery.isEmpty()) {
        emptyList()
    } else {
        normalizedQuery.split(' ').filter { it.isNotEmpty() }
    }
    val refAuthor = strictReference?.author
    val refTarget = strictReference?.targetCurve
    return catalog.filter { preset ->
        if (formFactorFilter != null && preset.formFactor != formFactorFilter) {
            return@filter false
        }
        if (strictReference != null &&
            (preset.author != refAuthor || preset.targetCurve != refTarget)
        ) {
            return@filter false
        }
        if (tokens.isEmpty()) {
            true
        } else {
            tokens.all { token -> preset.searchIndex.contains(token) }
        }
    }
}

@Composable
private fun EqModeTabsSection(
    currentMode: EqMode,
    onSetMode: (EqMode) -> Unit
) {
    val modeEntries = remember {
        listOf(
            EqMode.MANUAL to "手动 PEQ",
            EqMode.HEADPHONE_CORRECTION to "耳机校正",
            EqMode.HEADPHONE_MATCH to "耳机模拟 A→B"
        )
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(100.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            modeEntries.forEach { (mode, label) ->
                val tag = when (mode) {
                    EqMode.MANUAL -> "eq_mode_manual"
                    EqMode.HEADPHONE_CORRECTION -> "eq_mode_correction"
                    EqMode.HEADPHONE_MATCH -> "eq_mode_match"
                }
                val selected = currentMode == mode
                Surface(
                    selected = selected,
                    onClick = { onSetMode(mode) },
                    shape = RoundedCornerShape(100.dp),
                    color = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        Color.Transparent
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag(tag)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderSection(
    eqState: EqState,
    onSetEnabled: (Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.GraphicEq,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "参数均衡器 (PEQ)",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            AmeSwitch(
                checked = eqState.isEnabled,
                onCheckedChange = onSetEnabled,
                modifier = Modifier.testTag("eq_master_switch")
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SignalPathStatusPill(
                status = eqState.outputRouteStatus,
                modifier = Modifier.weight(1f, fill = false)
            )

            val outputName = eqState.activeOutputDeviceName?.takeIf { it.isNotBlank() }
            if (outputName != null) {
                ActiveOutputDevicePill(
                    deviceName = outputName,
                    deviceType = eqState.activeOutputDeviceType
                )
            }
        }

        val preampLabel = if (eqState.effectivePreampDb > 0.05) "前级增益" else "前级衰减"
        Text(
            text = "$preampLabel: ${formatDb(eqState.effectivePreampDb)}",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun ActiveOutputDevicePill(
    deviceName: String,
    deviceType: AudioOutputDeviceType,
    modifier: Modifier = Modifier
) {
    val icon = when (deviceType) {
        AudioOutputDeviceType.BLUETOOTH -> Icons.Rounded.BluetoothAudio
        AudioOutputDeviceType.USB_AUDIO -> Icons.Rounded.Usb
        AudioOutputDeviceType.WIRED_HEADSET -> Icons.Rounded.Headphones
        AudioOutputDeviceType.LINE_OUT, AudioOutputDeviceType.HDMI -> Icons.Rounded.Cable
        AudioOutputDeviceType.BUILTIN_SPEAKER, AudioOutputDeviceType.OTHER -> Icons.Rounded.Speaker
    }
    Surface(
        modifier = modifier.testTag("eq_active_output_device_pill"),
        shape = RoundedCornerShape(100.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = deviceName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SignalPathStatusPill(
    status: EqOutputRouteStatus,
    modifier: Modifier = Modifier
) {
    val label = when (status) {
        EqOutputRouteStatus.BIT_PERFECT_DIRECT -> "USB 独占 · Bit-Perfect 直通"
        EqOutputRouteStatus.USB_EXCLUSIVE_DSP_EQ -> "USB 独占 · DSP EQ (不重采样)"
        EqOutputRouteStatus.USB_EXCLUSIVE_SW_VOLUME -> "USB 独占 · 软件音量"
        EqOutputRouteStatus.SYSTEM_DSP_EQ -> "系统通道 · DSP EQ"
        EqOutputRouteStatus.SYSTEM_BYPASS -> "系统通道 · 直通"
    }
    val isActiveDsp = status == EqOutputRouteStatus.USB_EXCLUSIVE_DSP_EQ ||
        status == EqOutputRouteStatus.SYSTEM_DSP_EQ
    val isBitPerfect = status == EqOutputRouteStatus.BIT_PERFECT_DIRECT

    val containerColor = when {
        isBitPerfect -> MaterialTheme.colorScheme.tertiaryContainer
        isActiveDsp -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = when {
        isBitPerfect -> MaterialTheme.colorScheme.onTertiaryContainer
        isActiveDsp -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier.testTag("eq_status_badge"),
        shape = RoundedCornerShape(100.dp),
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(contentColor)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun FrequencyResponseSection(eqState: EqState) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val zeroLineColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)
    val curveColor = if (eqState.isActive) primaryColor else onSurfaceVariant.copy(alpha = 0.55f)
    val rawRefColor = onSurfaceVariant.copy(alpha = 0.35f)

    val curvePoints = remember(eqState.activeBands, eqState.effectivePreampDb) {
        EqResponseCalculator.sampleCurveForChart(
            bands = eqState.activeBands,
            preampDb = eqState.effectivePreampDb
        )
    }
    val showRawReference = eqState.activeBands.isNotEmpty() && abs(eqState.effectivePreampDb) >= 0.1
    val rawCurvePoints = remember(eqState.activeBands, showRawReference) {
        if (showRawReference) {
            EqResponseCalculator.sampleCurveForChart(
                bands = eqState.activeBands,
                preampDb = 0.0
            )
        } else {
            emptyList()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "频响曲线 (-12 ~ +12 dB)",
                        style = MaterialTheme.typography.labelSmall,
                        color = onSurfaceVariant
                    )
                    Text(
                        text = "峰值增益: ${formatDb(eqState.peakGainDb)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (eqState.hasHighBoostWarning) {
                            MaterialTheme.colorScheme.error
                        } else {
                            onSurfaceVariant
                        },
                        fontWeight = if (eqState.hasHighBoostWarning) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .width(26.dp)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.SpaceBetween,
                        horizontalAlignment = Alignment.End
                    ) {
                        listOf("+12", "+6", "0", "-6", "-12").forEach { label ->
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (label == "0") {
                                    onSurfaceVariant
                                } else {
                                    onSurfaceVariant.copy(alpha = 0.65f)
                                },
                                fontWeight = if (label == "0") FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Canvas(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .testTag("eq_response_chart")
                    ) {
                        val width = size.width
                        val height = size.height
                        if (width <= 0f || height <= 0f) return@Canvas

                        val minDb = -12.0
                        val maxDb = 12.0
                        fun dbToY(db: Double): Float {
                            val clamped = db.coerceIn(minDb, maxDb)
                            return (((maxDb - clamped) / (maxDb - minDb)) * height).toFloat()
                        }

                        fun freqToX(freqHz: Double): Float {
                            val clamped = freqHz.coerceIn(MIN_FREQ_HZ, MAX_FREQ_HZ)
                            val norm = (log10(clamped) - log10(MIN_FREQ_HZ)) / (log10(MAX_FREQ_HZ) - log10(MIN_FREQ_HZ))
                            return (norm * width).toFloat()
                        }

                        // dB grid (-12, -6, 0, +6, +12)
                        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                        listOf(-12.0, -6.0, 0.0, 6.0, 12.0).forEach { db ->
                            val y = dbToY(db)
                            drawLine(
                                color = if (db == 0.0) zeroLineColor else gridColor,
                                start = Offset(0f, y),
                                end = Offset(width, y),
                                strokeWidth = if (db == 0.0) 2f else 1f,
                                pathEffect = if (db == 0.0) null else dashEffect
                            )
                        }

                        // Log frequency grid (20Hz, 100Hz, 1kHz, 10kHz, 20kHz)
                        listOf(20.0, 100.0, 1000.0, 10000.0, 20000.0).forEach { freq ->
                            val x = freqToX(freq)
                            drawLine(
                                color = gridColor,
                                start = Offset(x, 0f),
                                end = Offset(x, height),
                                strokeWidth = 1f
                            )
                        }

                        // Pre-preamp raw filter curve (dashed reference)
                        if (rawCurvePoints.isNotEmpty()) {
                            val rawPath = Path()
                            rawCurvePoints.forEachIndexed { idx, pt ->
                                val x = freqToX(pt.freqHz)
                                val y = dbToY(pt.gainDb)
                                if (idx == 0) {
                                    rawPath.moveTo(x, y)
                                } else {
                                    rawPath.lineTo(x, y)
                                }
                            }
                            drawPath(
                                path = rawPath,
                                color = rawRefColor,
                                style = Stroke(
                                    width = 2f,
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round,
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                                )
                            )
                        }

                        // Effective frequency response curve (after preamp + manual offset)
                        if (curvePoints.isNotEmpty()) {
                            val linePath = Path()
                            val fillPath = Path()
                            val zeroY = dbToY(0.0)

                            curvePoints.forEachIndexed { idx, pt ->
                                val x = freqToX(pt.freqHz)
                                val y = dbToY(pt.gainDb)
                                if (idx == 0) {
                                    linePath.moveTo(x, y)
                                    fillPath.moveTo(x, zeroY)
                                    fillPath.lineTo(x, y)
                                } else {
                                    linePath.lineTo(x, y)
                                    fillPath.lineTo(x, y)
                                }
                            }

                            val lastX = freqToX(curvePoints.last().freqHz)
                            fillPath.lineTo(lastX, zeroY)
                            fillPath.close()

                            drawPath(
                                path = fillPath,
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        curveColor.copy(alpha = 0.25f),
                                        curveColor.copy(alpha = 0.02f)
                                    )
                                )
                            )
                            drawPath(
                                path = linePath,
                                color = curveColor,
                                style = Stroke(
                                    width = 3.5f,
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round
                                )
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 32.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    listOf("20Hz", "100Hz", "1kHz", "10kHz", "20kHz").forEach { label ->
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = onSurfaceVariant.copy(alpha = 0.8f)
                        )
                    }
                }
            }
        }

        if (eqState.hasHighBoostWarning) {
            WarningBanner(
                text = "当前提升超过 +6 dB，已自动降低前级增益以防削波",
                modifier = Modifier.testTag("eq_high_boost_warning")
            )
        }
    }
}

@Composable
private fun PreampControlCard(
    eqState: EqState,
    onSetAutoPreamp: (Boolean) -> Unit,
    onSetPreampOffsetDb: (Double) -> Unit,
    onSetManualPreampDb: (Double) -> Unit
) {
    val effectivePeakDb = eqState.peakGainDb + eqState.effectivePreampDb
    val isExceedingZero = eqState.activeBands.isNotEmpty() && effectivePeakDb > 0.05

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("eq_preamp_control_card"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "自动前级衰减",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                    val subtitle = if (eqState.autoPreampEnabled) {
                        if (abs(eqState.preampOffsetDb) >= 0.05) {
                            "自动 ${formatDb(eqState.autoPreampDb)} + 偏移 ${formatDb(eqState.preampOffsetDb)} = ${formatDb(eqState.effectivePreampDb)}"
                        } else {
                            "自动防削波 ${formatDb(eqState.autoPreampDb)}，可叠加手动偏移调节响度"
                        }
                    } else {
                        "已关闭自动防削波，当前手动前级 ${formatDb(eqState.effectivePreampDb)}"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                AmeSwitch(
                    checked = eqState.autoPreampEnabled,
                    onCheckedChange = onSetAutoPreamp,
                    modifier = Modifier.testTag("eq_auto_preamp_switch")
                )
            }

            if (eqState.autoPreampEnabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "手动偏移",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (abs(eqState.preampOffsetDb) >= 0.05) {
                            Surface(
                                onClick = { onSetPreampOffsetDb(0.0) },
                                shape = RoundedCornerShape(100.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier.testTag("eq_preamp_offset_reset")
                            ) {
                                Text(
                                    text = "归零",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = formatDb(eqState.preampOffsetDb),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("eq_preamp_offset_value")
                        )
                    }
                }
                AmeSlider(
                    value = eqState.preampOffsetDb.toFloat().coerceIn(-12f, 12f),
                    onValueChange = { raw ->
                        val snapped = (raw * 10f).roundToInt() / 10.0
                        onSetPreampOffsetDb(if (abs(snapped) < 0.05) 0.0 else snapped)
                    },
                    valueRange = -12f..12f,
                    modifier = Modifier.testTag("eq_preamp_offset_slider")
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "手动前级增益",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (abs(eqState.manualPreampDb) >= 0.05) {
                            Surface(
                                onClick = { onSetManualPreampDb(0.0) },
                                shape = RoundedCornerShape(100.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier.testTag("eq_manual_preamp_reset")
                            ) {
                                Text(
                                    text = "归零",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = formatDb(eqState.manualPreampDb),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                AmeSlider(
                    value = eqState.manualPreampDb.toFloat().coerceIn(-18f, 12f),
                    onValueChange = { raw ->
                        val snapped = (raw * 10f).roundToInt() / 10.0
                        onSetManualPreampDb(if (abs(snapped) < 0.05) 0.0 else snapped)
                    },
                    valueRange = -18f..12f,
                    modifier = Modifier.testTag("eq_manual_preamp_slider")
                )
            }

            if (isExceedingZero) {
                Text(
                    text = "当前实际峰值约 ${formatDb(effectivePeakDb)}，超过 0 dB 部分将由软限幅器平滑保护",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("eq_clipping_headroom_hint")
                )
            }
        }
    }
}

private fun LazyListScope.manualPeqItems(
    eqState: EqState,
    callbacks: ParametricEqCallbacks,
    onRequestSavePreset: () -> Unit
) {
    val normalizedGains = GraphicEqDefaults.normalizeGains(eqState.graphicEqGainsDb)
    val canSaveCurrentManual = when (eqState.manualEqStyle) {
        ManualEqStyle.GRAPHIC -> GraphicEqDefaults.hasAnyBoostOrCut(normalizedGains)
        ManualEqStyle.PARAMETRIC -> eqState.manualBands.isNotEmpty()
    }

    // Manual sub-mode switcher: 10-band Graphic EQ vs Parametric PEQ
    item(key = "manual_style_switcher", contentType = "manual_style_switcher") {
        ManualEqStyleSwitcher(
            currentStyle = eqState.manualEqStyle,
            onSelectStyle = callbacks.onSetManualEqStyle
        )
    }

    // User presets row (shared for both 10-band GEQ and Parametric PEQ)
    item(key = "manual_user_presets", contentType = "manual_user_presets") {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "我的预设",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(
                    onClick = onRequestSavePreset,
                    enabled = canSaveCurrentManual,
                    modifier = Modifier.testTag("eq_save_preset_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BookmarkAdd,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("保存当前方案")
                }
            }

            if (eqState.userPresets.isEmpty()) {
                Text(
                    text = "暂无保存的预设，可将当前均衡方案保存复用",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    eqState.userPresets.forEach { preset ->
                        Surface(
                            shape = RoundedCornerShape(100.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clickable { callbacks.onApplyUserPreset(preset) }
                                        .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)
                                        .testTag("eq_user_preset_${preset.id}"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = preset.name,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .padding(end = 6.dp)
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .clickable { callbacks.onDeleteUserPreset(preset.id) }
                                        .testTag("eq_delete_preset_${preset.id}"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "删除预设 ${preset.name}",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    when (eqState.manualEqStyle) {
        ManualEqStyle.GRAPHIC -> {
            val matchedPreset = GraphicEqPresets.matchPreset(normalizedGains)

            item(key = "graphic_builtin_presets", contentType = "graphic_builtin_presets") {
                GraphicEqPresetsSection(
                    matchedPreset = matchedPreset,
                    onSelectPreset = { preset ->
                        callbacks.onUpdateGraphicEqGains(preset.gainsDb)
                    }
                )
            }

            item(key = "graphic_eq_faders", contentType = "graphic_eq_faders") {
                GraphicEqFaderDeckCard(
                    gainsDb = normalizedGains,
                    onUpdateBandGain = { bandIndex, newGainDb ->
                        val next = normalizedGains.toMutableList()
                        next[bandIndex] = GraphicEqDefaults.snapGainDb(newGainDb)
                        callbacks.onUpdateGraphicEqGains(next)
                    },
                    onResetFlat = {
                        callbacks.onUpdateGraphicEqGains(GraphicEqDefaults.FLAT_GAINS)
                    },
                    onConvertToParametric = callbacks.onConvertGraphicToParametric
                )
            }
        }

        ManualEqStyle.PARAMETRIC -> {
            // Bands header + Add Band button
            item(key = "manual_bands_header", contentType = "manual_bands_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "频段列表 (${eqState.manualBands.size}/$MAX_MANUAL_BANDS)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    FilledTonalButton(
                        onClick = {
                            if (eqState.manualBands.size < MAX_MANUAL_BANDS) {
                                val defaultFreqs = listOf(60.0, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)
                                val nextFreq = defaultFreqs.getOrElse(eqState.manualBands.size) { 1000.0 }
                                callbacks.onUpdateManualBands(
                                    eqState.manualBands + EqBand(
                                        type = FilterType.PEAK,
                                        fc = nextFreq,
                                        gainDb = 0.0,
                                        q = 1.41,
                                        enabled = true
                                    )
                                )
                            }
                        },
                        enabled = eqState.manualBands.size < MAX_MANUAL_BANDS,
                        modifier = Modifier.testTag("eq_add_band")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("添加频段")
                    }
                }
            }

            if (eqState.manualBands.isEmpty()) {
                item(key = "manual_bands_empty", contentType = "manual_bands_empty") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "当前没有手动频段，点击“添加频段”开始微调",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                itemsIndexed(
                    items = eqState.manualBands,
                    key = { index, _ -> "manual_band_$index" },
                    contentType = { _, _ -> "manual_band_card" }
                ) { index, band ->
                    EqBandEditorCard(
                        index = index,
                        band = band,
                        onUpdate = { updated ->
                            val next = eqState.manualBands.toMutableList()
                            next[index] = updated
                            callbacks.onUpdateManualBands(next)
                        },
                        onDelete = {
                            val next = eqState.manualBands.toMutableList()
                            next.removeAt(index)
                            callbacks.onUpdateManualBands(next)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ManualEqStyleSwitcher(
    currentStyle: ManualEqStyle,
    onSelectStyle: (ManualEqStyle) -> Unit
) {
    val entries = remember {
        listOf(
            ManualEqStyle.GRAPHIC to "图示均衡 (10段)",
            ManualEqStyle.PARAMETRIC to "参数均衡 (PEQ)"
        )
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("eq_manual_style_switcher"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            entries.forEach { (style, label) ->
                val selected = currentStyle == style
                val tag = when (style) {
                    ManualEqStyle.GRAPHIC -> "eq_manual_style_graphic"
                    ManualEqStyle.PARAMETRIC -> "eq_manual_style_parametric"
                }
                Surface(
                    selected = selected,
                    onClick = { onSelectStyle(style) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        Color.Transparent
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag(tag)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GraphicEqPresetsSection(
    matchedPreset: GraphicEqPreset?,
    onSelectPreset: (GraphicEqPreset) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "风格预设",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Surface(
                shape = RoundedCornerShape(100.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.testTag("eq_graphic_active_preset_badge")
            ) {
                Text(
                    text = matchedPreset?.name ?: "自定义",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (matchedPreset != null) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GraphicEqPresets.BUILT_IN.forEach { preset ->
                FilterChip(
                    selected = matchedPreset?.id == preset.id,
                    onClick = { onSelectPreset(preset) },
                    label = { Text(preset.name, style = MaterialTheme.typography.labelMedium) },
                    modifier = Modifier.testTag("eq_graphic_preset_${preset.id}")
                )
            }
        }
    }
}

@Composable
private fun GraphicEqFaderDeckCard(
    gainsDb: List<Double>,
    onUpdateBandGain: (Int, Double) -> Unit,
    onResetFlat: () -> Unit,
    onConvertToParametric: () -> Unit
) {
    val hasAdjustment = remember(gainsDb) { GraphicEqDefaults.hasAnyBoostOrCut(gainsDb) }
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("eq_graphic_faders_card"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "10 段均衡器",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "拖动推子实时微调，双击单段或点数值归零",
                        style = MaterialTheme.typography.labelSmall,
                        color = onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = onConvertToParametric,
                        enabled = hasAdjustment,
                        shape = RoundedCornerShape(100.dp),
                        color = if (hasAdjustment) {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f)
                        },
                        modifier = Modifier.testTag("eq_graphic_to_parametric")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = null,
                                tint = if (hasAdjustment) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    onSurfaceVariant.copy(alpha = 0.45f)
                                },
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "转参数",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (hasAdjustment) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    onSurfaceVariant.copy(alpha = 0.45f)
                                },
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    Surface(
                        onClick = onResetFlat,
                        enabled = hasAdjustment,
                        shape = RoundedCornerShape(100.dp),
                        color = if (hasAdjustment) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f)
                        },
                        modifier = Modifier.testTag("eq_graphic_reset")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                tint = if (hasAdjustment) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    onSurfaceVariant.copy(alpha = 0.45f)
                                },
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "归零",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (hasAdjustment) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    onSurfaceVariant.copy(alpha = 0.45f)
                                },
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            // 10 vertical faders + left dB scale
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .width(24.dp)
                        .padding(top = 24.dp, bottom = 22.dp)
                        .height(168.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End
                ) {
                    Text(
                        text = "+12",
                        fontSize = 9.sp,
                        color = onSurfaceVariant.copy(alpha = 0.7f),
                        softWrap = false
                    )
                    Text(
                        text = "0",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = onSurfaceVariant,
                        softWrap = false
                    )
                    Text(
                        text = "-12",
                        fontSize = 9.sp,
                        color = onSurfaceVariant.copy(alpha = 0.7f),
                        softWrap = false
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                for (index in 0 until GraphicEqDefaults.BAND_COUNT) {
                    val gainDb = gainsDb.getOrElse(index) { 0.0 }
                    val freqLabel = GraphicEqDefaults.FREQUENCY_LABELS[index]
                    VerticalEqBandFader(
                        index = index,
                        freqLabel = freqLabel,
                        gainDb = gainDb,
                        onGainChange = { updated -> onUpdateBandGain(index, updated) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun VerticalEqBandFader(
    index: Int,
    freqLabel: String,
    gainDb: Double,
    onGainChange: (Double) -> Unit,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val surfaceColor = MaterialTheme.colorScheme.surface
    val trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f)
    val zeroLineColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    val latestOnGainChange by rememberUpdatedState(onGainChange)
    val latestGainDb by rememberUpdatedState(gainDb)
    var isDragging by remember { mutableStateOf(false) }
    var lastTapTimeMs by remember { mutableLongStateOf(0L) }
    val isNonZero = abs(gainDb) >= GraphicEqDefaults.ZERO_EPSILON_DB

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .height(20.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .clickable(enabled = isNonZero) { onGainChange(0.0) }
                .testTag("eq_graphic_band_value_$index"),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = formatCompactDb(gainDb),
                fontSize = 9.sp,
                lineHeight = 11.sp,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center,
                fontWeight = if (isNonZero || isDragging) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isNonZero || isDragging) primaryColor else onSurfaceVariant.copy(alpha = 0.72f)
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(168.dp)
                .testTag("eq_graphic_band_$index")
                .semantics(mergeDescendants = true) {
                    contentDescription = "${freqLabel}Hz 均衡频段"
                    stateDescription = formatDb(gainDb)
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        current = gainDb.toFloat(),
                        range = GraphicEqDefaults.MIN_GAIN_DB.toFloat()..GraphicEqDefaults.MAX_GAIN_DB.toFloat()
                    )
                    setProgress { targetValue ->
                        val snapped = GraphicEqDefaults.snapGainDb(targetValue.toDouble())
                        latestOnGainChange(snapped)
                        true
                    }
                }
                .pointerInput(index) {
                    val trackPadPx = 10.dp.toPx()
                    fun yToSnappedGain(y: Float): Double {
                        val usableHeight = (size.height - 2f * trackPadPx).coerceAtLeast(1f)
                        val norm = ((y - trackPadPx) / usableHeight).coerceIn(0f, 1f)
                        val raw = GraphicEqDefaults.MAX_GAIN_DB -
                            norm * (GraphicEqDefaults.MAX_GAIN_DB - GraphicEqDefaults.MIN_GAIN_DB)
                        return GraphicEqDefaults.snapGainDb(raw)
                    }

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        val downTime = System.currentTimeMillis()
                        val downY = down.position.y
                        val isDoubleTapCandidate = (downTime - lastTapTimeMs) in 1L..320L
                        var hasMoved = false
                        var lastEmitted = latestGainDb
                        isDragging = true

                        if (!isDoubleTapCandidate) {
                            val snapped = yToSnappedGain(downY)
                            if (abs(snapped - lastEmitted) >= 1e-4) {
                                lastEmitted = snapped
                                latestOnGainChange(snapped)
                            }
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                                ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            change.consume()
                            if (abs(change.position.y - downY) > 10f) {
                                hasMoved = true
                            }
                            if (hasMoved || !isDoubleTapCandidate) {
                                val snapped = yToSnappedGain(change.position.y)
                                if (abs(snapped - lastEmitted) >= 1e-4) {
                                    lastEmitted = snapped
                                    latestOnGainChange(snapped)
                                }
                            }
                        }

                        isDragging = false
                        if (isDoubleTapCandidate && !hasMoved) {
                            latestOnGainChange(0.0)
                            lastTapTimeMs = 0L
                        } else if (!hasMoved) {
                            lastTapTimeMs = downTime
                        } else {
                            lastTapTimeMs = 0L
                        }
                    }
                }
        ) {
            val width = size.width
            val height = size.height
            if (width <= 0f || height <= 0f) return@Canvas

            val centerX = width / 2f
            val trackPad = 10.dp.toPx()
            val usableHeight = (height - 2f * trackPad).coerceAtLeast(1f)
            val centerY = trackPad + usableHeight / 2f

            fun gainToY(db: Double): Float {
                val clamped = db.coerceIn(GraphicEqDefaults.MIN_GAIN_DB, GraphicEqDefaults.MAX_GAIN_DB)
                val norm = ((GraphicEqDefaults.MAX_GAIN_DB - clamped) /
                    (GraphicEqDefaults.MAX_GAIN_DB - GraphicEqDefaults.MIN_GAIN_DB)).toFloat()
                return trackPad + norm * usableHeight
            }

            // Continuous horizontal 0 dB guide line across adjacent faders
            drawLine(
                color = zeroLineColor,
                start = Offset(0f, centerY),
                end = Offset(width, centerY),
                strokeWidth = 1.dp.toPx()
            )

            // Subtle +6 / -6 dB guide ticks
            val tickHalfWidth = 4.dp.toPx()
            listOf(6.0, -6.0).forEach { tickDb ->
                val ty = gainToY(tickDb)
                drawLine(
                    color = trackColor.copy(alpha = 0.7f),
                    start = Offset(centerX - tickHalfWidth, ty),
                    end = Offset(centerX + tickHalfWidth, ty),
                    strokeWidth = 1.dp.toPx()
                )
            }

            // Background vertical track
            val trackWidth = 4.dp.toPx()
            val trackCorner = CornerRadius(trackWidth / 2f, trackWidth / 2f)
            drawRoundRect(
                color = trackColor,
                topLeft = Offset(centerX - trackWidth / 2f, trackPad),
                size = Size(trackWidth, usableHeight),
                cornerRadius = trackCorner
            )

            // Active fill bar from 0 dB center to current thumb position
            val thumbY = gainToY(gainDb)
            if (abs(thumbY - centerY) > 0.5f) {
                val fillTop = minOf(centerY, thumbY)
                val fillHeight = abs(thumbY - centerY)
                drawRoundRect(
                    color = primaryColor,
                    topLeft = Offset(centerX - trackWidth / 2f, fillTop),
                    size = Size(trackWidth, fillHeight),
                    cornerRadius = trackCorner
                )
            }

            // Thumb halo when dragging
            val thumbRadius = if (isDragging) 8.5.dp.toPx() else 7.dp.toPx()
            if (isDragging) {
                drawCircle(
                    color = primaryColor.copy(alpha = 0.22f),
                    radius = 13.dp.toPx(),
                    center = Offset(centerX, thumbY)
                )
            }

            // Tactile thumb
            drawCircle(
                color = if (isNonZero || isDragging) primaryColor else onSurfaceVariant.copy(alpha = 0.8f),
                radius = thumbRadius,
                center = Offset(centerX, thumbY)
            )
            drawCircle(
                color = if (isNonZero || isDragging) onPrimaryColor else surfaceColor,
                radius = 2.5.dp.toPx(),
                center = Offset(centerX, thumbY)
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = freqLabel,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
            color = if (isDragging) primaryColor else onSurfaceVariant,
            fontWeight = if (isDragging) FontWeight.SemiBold else FontWeight.Medium,
            modifier = Modifier.height(18.dp)
        )
    }
}

private fun formatCompactDb(db: Double): String {
    if (abs(db) < GraphicEqDefaults.ZERO_EPSILON_DB) return "0"
    val roundedHalf = (db * 2.0).roundToInt() / 2.0
    return if (abs(roundedHalf - roundedHalf.roundToInt()) < 1e-3) {
        String.format(Locale.US, "%+d", roundedHalf.roundToInt())
    } else {
        String.format(Locale.US, "%+.1f", roundedHalf)
    }
}

@Composable
private fun EqBandEditorCard(
    index: Int,
    band: EqBand,
    onUpdate: (EqBand) -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("eq_band_card_$index"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = if (band.enabled) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
        } else {
            null
        }
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "#${index + 1} · ${formatFreq(band.fc)} · ${formatDb(band.gainDb)} · Q ${formatQ(band.q)}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (band.enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                AmeSwitch(
                    checked = band.enabled,
                    onCheckedChange = { onUpdate(band.copy(enabled = it)) }
                )
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "删除频段 ${index + 1}",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }

            // FilterType selector
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    FilterType.PEAK to "Peak",
                    FilterType.LOW_SHELF to "LowShelf",
                    FilterType.HIGH_SHELF to "HighShelf"
                ).forEach { (type, label) ->
                    FilterChip(
                        selected = band.type == type,
                        onClick = { onUpdate(band.copy(type = type)) },
                        label = { Text(label, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            // Log Fc slider
            LabeledSlider(
                label = "频率 (Fc)",
                valueText = formatFreq(band.fc),
                value = freqToSliderPos(band.fc),
                valueRange = 0f..1f,
                onValueChange = { pos ->
                    onUpdate(band.copy(fc = sliderPosToFreq(pos)))
                }
            )

            // Gain slider
            LabeledSlider(
                label = "增益 (Gain)",
                valueText = formatDb(band.gainDb),
                value = band.gainDb.toFloat().coerceIn(MIN_GAIN_DB.toFloat(), MAX_GAIN_DB.toFloat()),
                valueRange = MIN_GAIN_DB.toFloat()..MAX_GAIN_DB.toFloat(),
                onValueChange = { gain ->
                    onUpdate(band.copy(gainDb = gain.toDouble()))
                }
            )

            // Q slider
            LabeledSlider(
                label = "品质因数 (Q)",
                valueText = formatQ(band.q),
                value = band.q.toFloat().coerceIn(MIN_Q.toFloat(), MAX_Q.toFloat()),
                valueRange = MIN_Q.toFloat()..MAX_Q.toFloat(),
                onValueChange = { q ->
                    onUpdate(band.copy(q = q.toDouble()))
                }
            )
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        AmeSlider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange
        )
    }
}

private fun LazyListScope.headphoneCorrectionItems(
    eqState: EqState,
    filteredCatalog: List<OpraHeadphonePreset>,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    formFactorFilter: HeadphoneFormFactor?,
    onFormFactorChange: (HeadphoneFormFactor?) -> Unit,
    callbacks: ParametricEqCallbacks
) {
    item(key = "opra_correction_header", contentType = "opra_header") {
        OpraCatalogHeaderCard(
            eqState = eqState,
            onRefresh = callbacks.onRefreshOpraCatalog,
            onSetCatalogSource = callbacks.onSetCatalogSource,
            onSetSquigTargetCurve = callbacks.onSetSquigTargetCurve
        )
    }

    if (eqState.selectedHeadphoneA != null) {
        item(key = "opra_correction_selected", contentType = "opra_selected") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SelectedHeadphoneCard(
                    label = "当前耳机校正方案",
                    preset = eqState.selectedHeadphoneA,
                    onClear = { callbacks.onSelectHeadphoneA(null) }
                )
                OpraAttributionCard(
                    presetA = eqState.selectedHeadphoneA,
                    presetB = null
                )
            }
        }
    }

    item(key = "opra_correction_search", contentType = "opra_search") {
        OpraSearchAndFilterBar(
            searchQuery = searchQuery,
            onSearchQueryChange = onSearchQueryChange,
            formFactorFilter = formFactorFilter,
            onFormFactorChange = onFormFactorChange,
            matchedCount = filteredCatalog.size,
            totalCount = eqState.opraCatalog.size
        )
    }

    if (filteredCatalog.isEmpty()) {
        item(key = "opra_correction_empty", contentType = "opra_empty") {
            EmptyCatalogPlaceholder(
                hasAnyCatalog = eqState.opraCatalog.isNotEmpty(),
                isLoading = eqState.isOpraLoading
            )
        }
    } else {
        itemsIndexed(
            items = filteredCatalog,
            key = { index, preset -> "opra_corr_${preset.id}_$index" },
            contentType = { _, _ -> "opra_preset_row" }
        ) { _, preset ->
            val isSelected = eqState.selectedHeadphoneA?.id == preset.id
            OpraPresetRow(
                preset = preset,
                isSelected = isSelected,
                selectionTag = if (isSelected) "已选中" else null,
                onClick = { callbacks.onSelectHeadphoneA(preset) }
            )
        }
    }
}

private fun LazyListScope.headphoneMatchItems(
    eqState: EqState,
    filteredCatalog: List<OpraHeadphonePreset>,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    formFactorFilter: HeadphoneFormFactor?,
    onFormFactorChange: (HeadphoneFormFactor?) -> Unit,
    onlySameAuthorAndTarget: Boolean,
    onOnlySameAuthorAndTargetChange: (Boolean) -> Unit,
    activeSlot: Int,
    onActiveSlotChange: (Int) -> Unit,
    callbacks: ParametricEqCallbacks
) {
    item(key = "opra_match_header", contentType = "opra_header") {
        OpraCatalogHeaderCard(
            eqState = eqState,
            onRefresh = callbacks.onRefreshOpraCatalog,
            onSetCatalogSource = callbacks.onSetCatalogSource,
            onSetSquigTargetCurve = callbacks.onSetSquigTargetCurve
        )
    }

    // Two clear selectors: A and B
    item(key = "opra_match_slots", contentType = "opra_match_slots") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MatchSlotCard(
                title = "当前耳机 (A)",
                preset = eqState.selectedHeadphoneA,
                isActive = activeSlot == 0,
                onClick = { onActiveSlotChange(0) },
                onClear = { callbacks.onSelectHeadphoneA(null) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("eq_match_slot_a")
            )
            MatchSlotCard(
                title = "目标模拟耳机 (B)",
                preset = eqState.selectedHeadphoneB,
                isActive = activeSlot == 1,
                onClick = { onActiveSlotChange(1) },
                onClear = { callbacks.onSelectHeadphoneB(null) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("eq_match_slot_b")
            )
        }
    }

    // Only same author & target toggle (default ON)
    item(key = "opra_match_strict", contentType = "opra_match_strict") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .clickable { onOnlySameAuthorAndTargetChange(!onlySameAuthorAndTarget) }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "仅显示同作者与同目标曲线",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "优先保证 A→B 模拟准确度，关闭后可跨作者或跨形态选择",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            AmeSwitch(
                checked = onlySameAuthorAndTarget,
                onCheckedChange = onOnlySameAuthorAndTargetChange,
                modifier = Modifier.testTag("eq_match_strict_toggle")
            )
        }
    }

    // Match compatibility badge & warnings
    val showWarningCard = eqState.matchWarnings.isNotEmpty() ||
        (eqState.matchCompatibility != null && eqState.matchCompatibility != MatchCompatibility.EXACT)
    if (showWarningCard) {
        item(key = "opra_match_warnings", contentType = "opra_match_warnings") {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("eq_match_warnings"),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = when (eqState.matchCompatibility) {
                                MatchCompatibility.CROSS_AUTHOR -> "跨作者匹配提示"
                                MatchCompatibility.CROSS_TARGET -> "跨目标曲线提示"
                                MatchCompatibility.CROSS_FORM_FACTOR -> "跨形态匹配提示（头戴 ↔ 入耳）"
                                else -> "模拟匹配提示"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                    eqState.matchWarnings.forEach { warning ->
                        Text(
                            text = "• $warning",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }
        }
    }

    // Always show OPRA attribution whenever an OPRA preset is selected
    if (eqState.selectedHeadphoneA != null || eqState.selectedHeadphoneB != null) {
        item(key = "opra_match_attribution", contentType = "opra_attribution") {
            OpraAttributionCard(
                presetA = eqState.selectedHeadphoneA,
                presetB = eqState.selectedHeadphoneB
            )
        }
    }

    item(key = "opra_match_search", contentType = "opra_search") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = if (activeSlot == 0) "正在选择：当前耳机 (A)" else "正在选择：目标模拟耳机 (B)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )

            OpraSearchAndFilterBar(
                searchQuery = searchQuery,
                onSearchQueryChange = onSearchQueryChange,
                formFactorFilter = formFactorFilter,
                onFormFactorChange = onFormFactorChange,
                matchedCount = filteredCatalog.size,
                totalCount = eqState.opraCatalog.size
            )
        }
    }

    if (filteredCatalog.isEmpty()) {
        item(key = "opra_match_empty", contentType = "opra_empty") {
            EmptyCatalogPlaceholder(
                hasAnyCatalog = eqState.opraCatalog.isNotEmpty(),
                isLoading = eqState.isOpraLoading
            )
        }
    } else {
        itemsIndexed(
            items = filteredCatalog,
            key = { index, preset -> "opra_match_${preset.id}_$index" },
            contentType = { _, _ -> "opra_preset_row" }
        ) { _, preset ->
            val isA = eqState.selectedHeadphoneA?.id == preset.id
            val isB = eqState.selectedHeadphoneB?.id == preset.id
            val tag = when {
                isA && isB -> "A / B"
                isA -> "A"
                isB -> "B"
                else -> null
            }
            OpraPresetRow(
                preset = preset,
                isSelected = isA || isB,
                selectionTag = tag,
                onClick = {
                    if (activeSlot == 0) {
                        callbacks.onSelectHeadphoneA(preset)
                    } else {
                        callbacks.onSelectHeadphoneB(preset)
                    }
                }
            )
        }
    }
}

@Composable
private fun OpraCatalogHeaderCard(
    eqState: EqState,
    onRefresh: () -> Unit,
    onSetCatalogSource: (EqCatalogSource) -> Unit = {},
    onSetSquigTargetCurve: (SquigTargetCurve) -> Unit = {}
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (eqState.catalogSource == EqCatalogSource.SQUIGLINK) {
                            "Squig.link 在线频响库"
                        } else {
                            "OPRA 在线耳机预设库"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "预设目录在线获取，仅本地缓存当前使用方案",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (eqState.opraCatalog.isNotEmpty() && !eqState.isOpraLoading) {
                        Text(
                            text = "已加载 ${eqState.opraCatalog.size} 个耳机预设",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                if (eqState.isOpraLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(22.dp)
                            .testTag("eq_opra_loading"),
                        strokeWidth = 2.5.dp
                    )
                } else {
                    FilledTonalButton(
                        onClick = onRefresh,
                        modifier = Modifier.testTag("eq_opra_refresh")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (eqState.opraCatalog.isEmpty()) "获取" else "刷新")
                    }
                }
            }

            // Catalog source switcher: Squig.link (live multi-site FR + local PEQ fit) vs OPRA
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = eqState.catalogSource == EqCatalogSource.SQUIGLINK,
                    onClick = { onSetCatalogSource(EqCatalogSource.SQUIGLINK) },
                    label = { Text("Squig.link 多站源") },
                    modifier = Modifier.testTag("eq_source_squiglink")
                )
                FilterChip(
                    selected = eqState.catalogSource == EqCatalogSource.OPRA,
                    onClick = { onSetCatalogSource(EqCatalogSource.OPRA) },
                    label = { Text("OPRA 预设库") },
                    modifier = Modifier.testTag("eq_source_opra")
                )
            }

            // Target curve selector when using Squig.link on-device AutoEQ fitting
            if (eqState.catalogSource == EqCatalogSource.SQUIGLINK) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "目标曲线（端侧 Biquad 拟合）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SquigTargetCurve.entries.forEach { target ->
                            FilterChip(
                                selected = eqState.squigTargetCurve == target,
                                onClick = { onSetSquigTargetCurve(target) },
                                label = { Text(target.shortLabel) },
                                modifier = Modifier.testTag("eq_squig_target_${target.name}")
                            )
                        }
                    }
                }
            }

            if (eqState.isFittingSquigEq) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag("eq_squig_fitting"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Text(
                        text = "正在下载频响曲线并在端侧拟合 AutoEQ 参数…",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            if (eqState.opraError != null) {
                WarningBanner(
                    text = "预设加载失败：${eqState.opraError}",
                    actionLabel = "重试",
                    onAction = onRefresh
                )
            }
        }
    }
}

@Composable
private fun OpraSearchAndFilterBar(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    formFactorFilter: HeadphoneFormFactor?,
    onFormFactorChange: (HeadphoneFormFactor?) -> Unit,
    matchedCount: Int = 0,
    totalCount: Int = 0
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("eq_opra_search"),
            placeholder = { Text("搜索品牌、型号、作者或目标曲线") },
            leadingIcon = {
                Icon(imageVector = Icons.Rounded.Search, contentDescription = null)
            },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchQueryChange("") }) {
                        Icon(imageVector = Icons.Rounded.Close, contentDescription = "清除搜索")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(16.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = formFactorFilter == null,
                onClick = { onFormFactorChange(null) },
                label = { Text("全部") }
            )
            FilterChip(
                selected = formFactorFilter == HeadphoneFormFactor.OVER_EAR,
                onClick = { onFormFactorChange(HeadphoneFormFactor.OVER_EAR) },
                label = { Text("头戴") }
            )
            FilterChip(
                selected = formFactorFilter == HeadphoneFormFactor.IN_EAR,
                onClick = { onFormFactorChange(HeadphoneFormFactor.IN_EAR) },
                label = { Text("入耳") }
            )
            if (totalCount > 0) {
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = if (matchedCount == totalCount) {
                        "共 $totalCount 项"
                    } else {
                        "$matchedCount / $totalCount"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.testTag("eq_opra_result_count")
                )
            }
        }
    }
}

@Composable
private fun SelectedHeadphoneCard(
    label: String,
    preset: OpraHeadphonePreset,
    onClear: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Headphones,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                )
                Text(
                    text = preset.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${preset.author} · ${preset.targetCurve} · ${preset.bands.size} 频段",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                )
            }
            TextButton(onClick = onClear) {
                Text("清除")
            }
        }
    }
}

@Composable
private fun MatchSlotCard(
    title: String,
    preset: OpraHeadphonePreset?,
    isActive: Boolean,
    onClick: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = if (isActive) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = if (isActive) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        }
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isActive) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                if (preset != null) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "清除 $title",
                        modifier = Modifier
                            .size(16.dp)
                            .clickable(onClick = onClear),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(
                text = preset?.displayName ?: "点击选择",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (preset != null) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (preset != null) {
                Text(
                    text = "${preset.author} · ${preset.targetCurve}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun OpraAttributionCard(
    presetA: OpraHeadphonePreset?,
    presetB: OpraHeadphonePreset?
) {
    val activePresets = listOfNotNull(presetA, presetB)
    val hasSquig = activePresets.any {
        it.source.equals(SquiglinkParser.SQUIGLINK_SOURCE, ignoreCase = true) || it.squigMeasurement != null
    }
    val hasOpra = activePresets.any {
        !it.source.equals(SquiglinkParser.SQUIGLINK_SOURCE, ignoreCase = true) && it.squigMeasurement == null
    }
    val attributionTitle = when {
        hasSquig && hasOpra -> "数据来源：Squig.link + OPRA (CC BY-SA 4.0)"
        hasSquig -> "数据来源：Squig.link 社区频响 · 端侧 Biquad AutoEQ 拟合"
        else -> "数据来源：OPRA (CC BY-SA 4.0)"
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("eq_opra_attribution"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = attributionTitle,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (presetA != null) {
                Text(
                    text = "A: ${presetA.displayName} — ${presetA.author} · ${presetA.targetCurve}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (presetB != null) {
                Text(
                    text = "B: ${presetB.displayName} — ${presetB.author} · ${presetB.targetCurve}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun OpraPresetRow(
    preset: OpraHeadphonePreset,
    isSelected: Boolean,
    selectionTag: String?,
    onClick: () -> Unit
) {
    val subtitle = if (preset.bands.isNotEmpty()) {
        "${preset.author} · ${preset.targetCurve} · ${preset.bands.size} 频段"
    } else if (preset.squigMeasurement != null) {
        "${preset.author} · ${preset.targetCurve} · 点击实时拟合"
    } else {
        "${preset.author} · ${preset.targetCurve}"
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = if (isSelected) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
        } else {
            null
        }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = preset.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (selectionTag != null) {
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(100.dp),
                    color = MaterialTheme.colorScheme.primary
                ) {
                    Text(
                        text = selectionTag,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyCatalogPlaceholder(
    hasAnyCatalog: Boolean,
    isLoading: Boolean
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = when {
                isLoading -> "正在加载 OPRA 预设目录..."
                hasAnyCatalog -> "没有符合当前筛选条件的预设"
                else -> "暂无在线预设目录，请点击右上角“获取”"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(14.dp)
        )
    }
}

@Composable
private fun WarningBanner(
    text: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f)
            )
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction) {
                    Text(actionLabel)
                }
            }
        }
    }
}

@Composable
private fun DeviceAndSafetyFooter(
    eqState: EqState,
    onSetRememberPerOutputDevice: (Boolean) -> Unit,
    onSetPreferUsbHardwareVolume: (Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "设备与安全",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onSetRememberPerOutputDevice(!eqState.rememberPerOutputDevice) }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val deviceLabel = eqState.activeOutputDeviceName?.takeIf { it.isNotBlank() }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "按输出设备自动切换 EQ 预设",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = buildString {
                    if (deviceLabel != null) {
                        append("当前设备：$deviceLabel")
                        if (eqState.savedDeviceProfileCount > 0) {
                            append(" · 已记忆 ${eqState.savedDeviceProfileCount} 个设备")
                        }
                    } else {
                        append("切换蓝牙、有线、USB 或扬声器时自动切换方案")
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            AmeSwitch(
                checked = eqState.rememberPerOutputDevice,
                onCheckedChange = onSetRememberPerOutputDevice,
                modifier = Modifier.testTag("eq_remember_device_switch")
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onSetPreferUsbHardwareVolume(!eqState.preferUsbHardwareVolume) }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (eqState.preferUsbHardwareVolume && eqState.isUsbHardwareVolumeActive) {
                    "USB 独占优先 DAC 硬件音量（已启用）"
                } else {
                    "USB 独占优先 DAC 硬件音量"
                },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(12.dp))
            AmeSwitch(
                checked = eqState.preferUsbHardwareVolume,
                onCheckedChange = onSetPreferUsbHardwareVolume,
                modifier = Modifier.testTag("eq_hw_vol_switch")
            )
        }

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.VolumeUp,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "独占模式可能绕过系统音量，调整前请先调低音量",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    }
}

@Composable
private fun SaveUserPresetDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("保存 EQ 预设") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("预设名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name.trim()) },
                enabled = name.isNotBlank()
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

private fun freqToSliderPos(freqHz: Double): Float {
    val clamped = freqHz.coerceIn(MIN_FREQ_HZ, MAX_FREQ_HZ)
    val norm = ln(clamped / MIN_FREQ_HZ) / ln(MAX_FREQ_HZ / MIN_FREQ_HZ)
    return norm.toFloat().coerceIn(0f, 1f)
}

private fun sliderPosToFreq(pos: Float): Double {
    val clamped = pos.coerceIn(0f, 1f).toDouble()
    return MIN_FREQ_HZ * (MAX_FREQ_HZ / MIN_FREQ_HZ).pow(clamped)
}

private fun formatFreq(freqHz: Double): String {
    return if (freqHz >= 1000.0) {
        String.format(Locale.US, "%.1f kHz", freqHz / 1000.0)
    } else {
        String.format(Locale.US, "%.0f Hz", freqHz)
    }
}

private fun formatDb(db: Double): String {
    return String.format(Locale.US, "%+.1f dB", db)
}

private fun formatQ(q: Double): String {
    return String.format(Locale.US, "%.2f", q)
}

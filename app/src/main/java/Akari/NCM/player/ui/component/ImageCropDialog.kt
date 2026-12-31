package Akari.NCM.player.ui.component

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/**
 * 自由图片裁切弹窗：支持双指缩放、单指拖拽定位、90°旋转与重置，
 * 支持圆形（头像）与方形（歌单封面）取景框预览，并按精确视口坐标输出正方形 JPEG。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImageCropDialog(
    imageUri: Uri,
    title: String = "裁切图片",
    isCircularCrop: Boolean = true,
    targetSizePx: Int = 512,
    jpegQuality: Int = 92,
    onDismiss: () -> Unit,
    onCropped: (ByteArray) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var sourceBitmap by remember(imageUri) { mutableStateOf<Bitmap?>(null) }
    var isLoading by remember(imageUri) { mutableStateOf(true) }
    var loadError by remember(imageUri) { mutableStateOf<String?>(null) }
    var isExporting by remember { mutableStateOf(false) }

    var rotationDegrees by remember(imageUri) { mutableIntStateOf(0) }
    var scale by remember(imageUri) { mutableFloatStateOf(1f) }
    var offset by remember(imageUri) { mutableStateOf(Offset.Zero) }

    LaunchedEffect(imageUri) {
        isLoading = true
        loadError = null
        val decoded = withContext(Dispatchers.IO) {
            decodeSourceBitmapForCrop(context, imageUri)
        }
        sourceBitmap = decoded
        isLoading = false
        if (decoded == null) {
            loadError = "无法读取所选图片，请更换其他图片重试"
        }
    }

    val displayBitmap = remember(sourceBitmap, rotationDegrees) {
        val src = sourceBitmap ?: return@remember null
        val norm = ((rotationDegrees % 360) + 360) % 360
        if (norm == 0) {
            src
        } else {
            val matrix = Matrix().apply { postRotate(norm.toFloat()) }
            runCatching {
                Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
            }.getOrDefault(src)
        }
    }

    var latestCropSizePx by remember { mutableFloatStateOf(0f) }
    var latestBaseScale by remember { mutableFloatStateOf(1f) }

    Dialog(
        onDismissRequest = { if (!isExporting) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Akari.NCM.player.ui.theme.EdgeToEdgeDialogWindowEffect(
            isLightStatusBars = false,
            isLightNavigationBars = false
        )
        Scaffold(
            containerColor = Color(0xFF0E0E10),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color(0xFF0E0E10),
                        titleContentColor = Color.White,
                        navigationIconContentColor = Color.White,
                        actionIconContentColor = Color.White
                    ),
                    title = {
                        Text(
                            text = title,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss, enabled = !isExporting) {
                            Icon(Icons.Rounded.Close, contentDescription = "取消")
                        }
                    },
                    actions = {
                        if (isExporting) {
                            LoadingIndicator(
                                modifier = Modifier
                                    .padding(end = 16.dp)
                                    .size(28.dp)
                            )
                        } else {
                            FilledTonalButton(
                                onClick = {
                                    val bmp = displayBitmap ?: return@FilledTonalButton
                                    val cropPx = latestCropSizePx
                                    val baseSc = latestBaseScale
                                    if (cropPx <= 0f || baseSc <= 0f) return@FilledTonalButton
                                    isExporting = true
                                    scope.launch {
                                        val bytes = withContext(Dispatchers.IO) {
                                            cropBitmapToSquareJpeg(
                                                bitmap = bmp,
                                                cropSizePx = cropPx,
                                                baseScale = baseSc,
                                                userScale = scale,
                                                userOffset = offset,
                                                targetSizePx = targetSizePx,
                                                jpegQuality = jpegQuality
                                            )
                                        }
                                        isExporting = false
                                        if (bytes != null && bytes.isNotEmpty()) {
                                            onCropped(bytes)
                                        } else {
                                            loadError = "裁切图片失败，请重试"
                                        }
                                    }
                                },
                                enabled = displayBitmap != null && !isLoading,
                                shapes = ButtonDefaults.shapes(),
                                modifier = Modifier
                                    .padding(end = 8.dp)
                                    .testTag("btn_confirm_image_crop")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("完成", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                )
            },
            bottomBar = {
                Surface(
                    color = Color(0xFF17171B),
                    contentColor = Color.White
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "双指缩放 · 拖动调整区域",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.72f)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalIconButton(
                                onClick = {
                                    rotationDegrees = (rotationDegrees + 90) % 360
                                    scale = 1f
                                    offset = Offset.Zero
                                },
                                enabled = displayBitmap != null && !isExporting,
                                modifier = Modifier.testTag("btn_crop_rotate")
                            ) {
                                Icon(Icons.Rounded.RotateRight, contentDescription = "旋转 90°")
                            }
                            FilledTonalIconButton(
                                onClick = {
                                    scale = 1f
                                    offset = Offset.Zero
                                },
                                enabled = displayBitmap != null && !isExporting,
                                modifier = Modifier.testTag("btn_crop_reset")
                            ) {
                                Icon(Icons.Rounded.RestartAlt, contentDescription = "重置位置与缩放")
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(Color(0xFF0E0E10))
                    .clipToBounds()
                    .testTag("image_crop_viewport"),
                contentAlignment = Alignment.Center
            ) {
                val density = LocalDensity.current
                val viewportW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                val viewportH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                val cropSizePx = (minOf(viewportW, viewportH) * 0.82f).coerceAtLeast(64f)

                when {
                    isLoading -> {
                        LoadingIndicator()
                    }
                    loadError != null || displayBitmap == null -> {
                        Text(
                            text = loadError ?: "无法加载图片",
                            color = Color.White.copy(alpha = 0.85f),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    else -> {
                        val bmpW = displayBitmap.width.toFloat().coerceAtLeast(1f)
                        val bmpH = displayBitmap.height.toFloat().coerceAtLeast(1f)
                        val baseScale = maxOf(cropSizePx / bmpW, cropSizePx / bmpH)

                        SideEffect {
                            latestCropSizePx = cropSizePx
                            latestBaseScale = baseScale
                        }

                        val imgWidthDp = with(density) { (bmpW * baseScale).toDp() }
                        val imgHeightDp = with(density) { (bmpH * baseScale).toDp() }
                        val imageBitmap = remember(displayBitmap) { displayBitmap.asImageBitmap() }

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(displayBitmap, cropSizePx, baseScale) {
                                    detectTransformGestures { _, pan, zoom, _ ->
                                        val nextScale = (scale * zoom).coerceIn(1f, 5f)
                                        val maxOffsetX = ((bmpW * baseScale * nextScale - cropSizePx) / 2f).coerceAtLeast(0f)
                                        val maxOffsetY = ((bmpH * baseScale * nextScale - cropSizePx) / 2f).coerceAtLeast(0f)
                                        val nextOffset = Offset(
                                            x = (offset.x + pan.x).coerceIn(-maxOffsetX, maxOffsetX),
                                            y = (offset.y + pan.y).coerceIn(-maxOffsetY, maxOffsetY)
                                        )
                                        scale = nextScale
                                        offset = nextOffset
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = imageBitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .requiredSize(width = imgWidthDp, height = imgHeightDp)
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        translationX = offset.x
                                        translationY = offset.y
                                    }
                            )

                            // 裁切遮罩与三分线参考网格
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val left = (size.width - cropSizePx) / 2f
                                val top = (size.height - cropSizePx) / 2f
                                val cropRect = Rect(left, top, left + cropSizePx, top + cropSizePx)

                                val scrimPath = Path().apply {
                                    fillType = PathFillType.EvenOdd
                                    addRect(Rect(Offset.Zero, size))
                                    if (isCircularCrop) {
                                        addOval(cropRect)
                                    } else {
                                        val r = 16.dp.toPx()
                                        addRoundRect(
                                            RoundRect(
                                                rect = cropRect,
                                                cornerRadius = CornerRadius(r, r)
                                            )
                                        )
                                    }
                                }
                                drawPath(path = scrimPath, color = Color.Black.copy(alpha = 0.62f))

                                // 三分线
                                val gridColor = Color.White.copy(alpha = 0.3f)
                                val third = cropSizePx / 3f
                                for (i in 1..2) {
                                    val x = left + third * i
                                    val y = top + third * i
                                    drawLine(
                                        color = gridColor,
                                        start = Offset(x, top),
                                        end = Offset(x, top + cropSizePx),
                                        strokeWidth = 1.dp.toPx()
                                    )
                                    drawLine(
                                        color = gridColor,
                                        start = Offset(left, y),
                                        end = Offset(left + cropSizePx, y),
                                        strokeWidth = 1.dp.toPx()
                                    )
                                }

                                // 外框描边
                                val borderStroke = Stroke(width = 1.75.dp.toPx())
                                if (isCircularCrop) {
                                    drawOval(
                                        color = Color.White.copy(alpha = 0.92f),
                                        topLeft = Offset(left, top),
                                        size = Size(cropSizePx, cropSizePx),
                                        style = borderStroke
                                    )
                                } else {
                                    val r = 16.dp.toPx()
                                    drawRoundRect(
                                        color = Color.White.copy(alpha = 0.92f),
                                        topLeft = Offset(left, top),
                                        size = Size(cropSizePx, cropSizePx),
                                        cornerRadius = CornerRadius(r, r),
                                        style = borderStroke
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun decodeSourceBitmapForCrop(
    context: Context,
    uri: Uri,
    maxDimensionPx: Int = 2048
): Bitmap? {
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val maxSide = maxOf(info.size.width, info.size.height)
                if (maxSide > maxDimensionPx) {
                    val sample = (maxSide / maxDimensionPx).coerceAtLeast(1)
                    decoder.setTargetSampleSize(sample)
                }
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
            var inSampleSize = 1
            while (maxSide > 0 && (maxSide / (inSampleSize * 2)) >= maxDimensionPx) {
                inSampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
        }
    } catch (_: Exception) {
        null
    }
}

private fun cropBitmapToSquareJpeg(
    bitmap: Bitmap,
    cropSizePx: Float,
    baseScale: Float,
    userScale: Float,
    userOffset: Offset,
    targetSizePx: Int,
    jpegQuality: Int
): ByteArray? {
    var cropped: Bitmap? = null
    var scaled: Bitmap? = null
    return try {
        val bmpW = bitmap.width
        val bmpH = bitmap.height
        if (bmpW <= 0 || bmpH <= 0) return null

        val effectiveScale = (baseScale * userScale).coerceAtLeast(0.0001f)
        val centerX = bmpW / 2f - userOffset.x / effectiveScale
        val centerY = bmpH / 2f - userOffset.y / effectiveScale
        val cropSide = cropSizePx / effectiveScale

        val left = (centerX - cropSide / 2f).roundToInt().coerceIn(0, (bmpW - 1).coerceAtLeast(0))
        val top = (centerY - cropSide / 2f).roundToInt().coerceIn(0, (bmpH - 1).coerceAtLeast(0))
        val maxAvailable = minOf(bmpW - left, bmpH - top).coerceAtLeast(1)
        val side = cropSide.roundToInt().coerceIn(1, maxAvailable)

        cropped = Bitmap.createBitmap(bitmap, left, top, side, side)
        val finalBmp = if (side > targetSizePx) {
            scaled = Bitmap.createScaledBitmap(cropped, targetSizePx, targetSizePx, true)
            scaled
        } else {
            cropped
        }

        val out = ByteArrayOutputStream()
        if (!finalBmp.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(50, 100), out)) {
            return null
        }
        out.toByteArray()
    } catch (_: Exception) {
        null
    } finally {
        if (scaled != null && scaled !== cropped) scaled.recycle()
        if (cropped != null && cropped !== bitmap) cropped.recycle()
    }
}

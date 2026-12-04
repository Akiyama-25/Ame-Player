package Akari.NCM.player.ui.component

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import android.os.Build
import android.view.RoundedCorner
import android.view.View
import android.view.WindowInsets as AndroidWindowInsets
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 解析当前设备物理屏幕顶部的圆角半径（像素）：
 * 1. API 31+ 优先通过 [android.view.RoundedCorner]（`rootWindowInsets` / `Display`）读取真实硬件圆角；
 * 2. 反射读取 `com.android.internal.R$dimen` 中的 `rounded_corner_radius_top` / `rounded_corner_radius`；
 * 3. 通过 `Resources.getIdentifier` 读取 AOSP 及各厂商（小米 HyperOS/MIUI、OPPO/OnePlus、SystemUI 等）预置系统 dimen 资源；
 * 4. 反射读取系统属性（如小米 `ro.miui.rounded_corner_radius`）作为兜底。
 */
internal fun resolveScreenTopCornerRadiusPx(
    context: Context,
    view: View? = null
): Int {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val api31Radius = resolveRoundedCornerApi31(context, view)
        if (api31Radius > 0) return api31Radius
    }

    val internalDimenRadius = resolveFromInternalRDimen(context.resources)
    if (internalDimenRadius > 0) return internalDimenRadius

    val identifierRadius = resolveFromSystemDimenIdentifiers(context)
    if (identifierRadius > 0) return identifierRadius

    val sysPropRadius = resolveFromSystemProperties()
    if (sysPropRadius > 0) return sysPropRadius

    return 0
}

@RequiresApi(Build.VERSION_CODES.S)
private fun resolveRoundedCornerApi31(context: Context, view: View?): Int {
    fun extractFromInsets(insets: AndroidWindowInsets?): Int {
        if (insets == null) return 0
        val topLeft = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
        val topRight = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius ?: 0
        return when {
            topLeft > 0 && topRight > 0 -> (topLeft + topRight) / 2
            topLeft > 0 -> topLeft
            topRight > 0 -> topRight
            else -> 0
        }
    }

    val fromViewInsets = runCatching { extractFromInsets(view?.rootWindowInsets) }.getOrDefault(0)
    if (fromViewInsets > 0) return fromViewInsets

    val fromDecorInsets = runCatching {
        val activity = context.findActivityOrNull()
        extractFromInsets(activity?.window?.decorView?.rootWindowInsets)
    }.getOrDefault(0)
    if (fromDecorInsets > 0) return fromDecorInsets

    val fromDisplay = runCatching {
        val display = view?.display ?: context.display
        val topLeft = display?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
        val topRight = display?.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius ?: 0
        when {
            topLeft > 0 && topRight > 0 -> (topLeft + topRight) / 2
            topLeft > 0 -> topLeft
            topRight > 0 -> topRight
            else -> 0
        }
    }.getOrDefault(0)
    if (fromDisplay > 0) return fromDisplay

    return 0
}

@SuppressLint("PrivateApi")
private fun resolveFromInternalRDimen(resources: Resources): Int {
    val fieldNames = listOf(
        "rounded_corner_radius_top",
        "rounded_corner_radius"
    )
    return runCatching {
        val dimenClass = Class.forName("com.android.internal.R\$dimen")
        for (fieldName in fieldNames) {
            val resId = runCatching { dimenClass.getField(fieldName).getInt(null) }.getOrDefault(0)
            if (resId != 0) {
                val px = runCatching { resources.getDimensionPixelSize(resId) }.getOrDefault(0)
                if (px > 0) return@runCatching px
            }
        }
        0
    }.getOrDefault(0)
}

@SuppressLint("DiscouragedApi")
internal fun resolveFromSystemDimenIdentifiers(context: Context): Int {
    val candidates = listOf(
        "android" to "rounded_corner_radius_top",
        "android" to "rounded_corner_radius",
        "android" to "config_rounded_corner_radius",
        "android" to "oplus_rounded_corner_radius",
        "miui" to "rounded_corner_radius_top",
        "miui" to "rounded_corner_radius",
        "miui" to "miui_rounded_corner_radius",
        "miui" to "status_bar_rounded_corner_radius",
        "android.miui" to "rounded_corner_radius_top",
        "android.miui" to "rounded_corner_radius",
        "com.miui.core" to "rounded_corner_radius_top",
        "com.miui.core" to "rounded_corner_radius",
        "miui.system" to "rounded_corner_radius_top",
        "miui.system" to "rounded_corner_radius"
    )

    val appResources = context.resources
    val systemResources = runCatching { Resources.getSystem() }.getOrNull()

    for ((pkg, name) in candidates) {
        val appId = runCatching { appResources.getIdentifier(name, "dimen", pkg) }.getOrDefault(0)
        if (appId != 0) {
            val px = runCatching { appResources.getDimensionPixelSize(appId) }.getOrDefault(0)
            if (px > 0) return px
        }
        if (systemResources != null) {
            val sysId = runCatching { systemResources.getIdentifier(name, "dimen", pkg) }.getOrDefault(0)
            if (sysId != 0) {
                val px = runCatching { systemResources.getDimensionPixelSize(sysId) }.getOrDefault(0)
                if (px > 0) return px
            }
        }
    }

    // 尝试读取 SystemUI 预置的圆角 dimen（部分厂商如 HyperOS/MIUI/AOSP 衍生系统将顶角曲率置于 SystemUI）
    val systemUiPackages = listOf("com.android.systemui", "com.miui.systemui")
    val systemUiNames = listOf("rounded_corner_radius_top", "rounded_corner_radius")
    for (pkg in systemUiPackages) {
        val pkgRes = runCatching { context.packageManager.getResourcesForApplication(pkg) }.getOrNull()
            ?: continue
        for (name in systemUiNames) {
            val id = runCatching { pkgRes.getIdentifier(name, "dimen", pkg) }.getOrDefault(0)
            if (id != 0) {
                val px = runCatching { pkgRes.getDimensionPixelSize(id) }.getOrDefault(0)
                if (px > 0) return px
            }
        }
    }

    return 0
}

@SuppressLint("PrivateApi")
private fun resolveFromSystemProperties(): Int {
    val propKeys = listOf(
        "ro.miui.rounded_corner_radius",
        "persist.sys.miui_rounded_corner_radius",
        "ro.vendor.display.rounded_corner_radius"
    )
    return runCatching {
        val sysProps = Class.forName("android.os.SystemProperties")
        val getIntMethod = sysProps.getMethod("getInt", String::class.java, Int::class.javaPrimitiveType)
        for (key in propKeys) {
            val value = runCatching { getIntMethod.invoke(null, key, 0) as? Int ?: 0 }.getOrDefault(0)
            if (value > 0) return@runCatching value
        }
        0
    }.getOrDefault(0)
}

private tailrec fun Context.findActivityOrNull(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext?.findActivityOrNull()
    else -> null
}

/**
 * 记住并响应窗口 Insets 更新的设备顶部物理屏幕圆角半径（Dp）。
 * 若设备未报告有效屏幕圆角（如直角屏或模拟器），则回退至 [fallback]。
 */
@Composable
fun rememberScreenTopCornerRadius(fallback: Dp = 28.dp): Dp {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    // 订阅 statusBars inset 变化，确保首次 attach 后 WindowInsets 到达时自动重新解析硬件圆角
    val statusBarTopPx = WindowInsets.statusBars.getTop(density)

    return remember(context, view, density, configuration, statusBarTopPx, fallback) {
        val px = resolveScreenTopCornerRadiusPx(context, view)
        if (px > 0) {
            with(density) { px.toDp() }.coerceIn(12.dp, 64.dp)
        } else {
            fallback
        }
    }
}

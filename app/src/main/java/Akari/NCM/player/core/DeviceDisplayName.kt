package Akari.NCM.player.core

import android.content.Context
import android.os.Build
import android.provider.Settings
import java.util.Locale

/**
 * Human-readable local device name used when registering the scrobble device with NetEase.
 * Prefers system Settings.Global.DEVICE_NAME (e.g. "Xiaomi 14") and falls back to manufacturer + model.
 *
 * Adapted from cwuom/NeriPlayer (#865).
 */
fun deviceDisplayName(context: Context): String {
    val settingsName = runCatching {
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
    }.getOrNull()
    return deviceDisplayName(settingsName, Build.MANUFACTURER, Build.MODEL)
}

fun deviceDisplayName(settingsName: String?, manufacturer: String?, model: String?): String {
    settingsName?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    val maker = manufacturer.orEmpty().trim().replaceFirstChar { char ->
        if (char.isLowerCase()) char.titlecase(Locale.ROOT) else char.toString()
    }
    val code = model.orEmpty().trim()
    return when {
        code.startsWith(maker, ignoreCase = true) -> code
        maker.isEmpty() || code.isEmpty() -> maker + code
        else -> "$maker $code"
    }
}

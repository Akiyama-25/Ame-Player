package Akari.NCM.player.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

/*
 * Desktop NCBL encrypted listening log payloads (_plv play view + _pld play duration) and
 * device naming request, adapted from cwuom/NeriPlayer (#865) and
 * NeteaseCloudMusicApiEnhanced/api-enhanced (module/scrobble_v1.js, util/ncbl.js).
 */
internal const val NETEASE_CLIENT_LOG_UPLOAD_URL =
    "https://clientlog3.music.163.com/api/clientlog/encrypt/upload?multiupload=true"
internal const val NETEASE_CLIENT_LOG_FALLBACK_UPLOAD_URL =
    "https://music.163.com/api/clientlog/encrypt/upload?multiupload=true"
internal const val NETEASE_DEVICE_NAME_URL =
    "https://interfacepc.music.163.com/eapi/deviceinfo/center/upload"
internal const val NETEASE_DEVICE_NAME_API_PATH = "/api/deviceinfo/center/upload"
internal const val NETEASE_SCROBBLE_FALLBACK_DEVICE_NAME = "AmePlayer"
private const val DEVICE_NAME_MAX_LENGTH = 32

private const val DESKTOP_APP_VERSION = "3.1.35"
private const val DESKTOP_VERSION_CODE = "205293"
private const val DESKTOP_OS_VERSION = "Microsoft-Windows-10-Professional-build-19045-64bit"
internal const val NETEASE_CLIENT_LOG_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) Safari/537.36 " +
        "Chrome/91.0.4472.164 NeteaseMusicDesktop/$DESKTOP_APP_VERSION"
internal const val NETEASE_CLIENT_LOG_REFERER = "https://music.163.com/di"

private const val DEVICE_ID_SALT = "ameplayer-scrobble-device:"
private const val RECORD_SEPARATOR = '\u0001'
private const val UPPER_HEX_DIGITS = "0123456789ABCDEF"
private const val COOKIE_HEX_DIGITS = "0123456789ABCDEF"
private const val COOKIE_UNRESERVED = "-_.!~*'()"

/** Single listening session report in whole seconds (durationSec = 0 when unknown). */
@Serializable
internal data class NeteaseScrobble(
    val songId: Long,
    val listenedSec: Long,
    val durationSec: Long,
    val completed: Boolean,
    val recordedAtSec: Long = 0L
) {
    init {
        require(songId > 0L) { "songId must be positive" }
    }
}

/**
 * Account and device identity for NetEase NCBL scrobbling.
 * Extracts only session identifiers from raw cookies; desktop device fields are constructed cleanly.
 */
internal class NeteaseScrobbleIdentity(
    val musicU: String,
    val sessionCookies: Map<String, String>,
    deviceName: String
) {
    val deviceName: String = neteaseScrobbleDeviceName(deviceName)
    val deviceId: String = neteaseScrobbleDeviceId(musicU, this.deviceName)
    val csrf: String get() = sessionCookies["__csrf"].orEmpty()

    override fun toString(): String = "NeteaseScrobbleIdentity(redacted)"

    companion object {
        fun parseCookieString(rawCookie: String): Map<String, String> {
            if (rawCookie.isBlank()) return emptyMap()
            val result = LinkedHashMap<String, String>()
            rawCookie.split(Regex("[;\\r\\n]+")).forEach { segment ->
                val trimmed = segment.trim()
                val sep = trimmed.indexOf('=')
                if (sep > 0) {
                    val key = trimmed.substring(0, sep).trim()
                    val value = trimmed.substring(sep + 1).trim()
                    if (key.isNotEmpty()) {
                        result[key] = value
                    }
                }
            }
            return result
        }

        fun fromCookieString(rawCookie: String, deviceName: String): NeteaseScrobbleIdentity? {
            val cookies = parseCookieString(rawCookie)
            val musicU = cookies["MUSIC_U"]?.trim().orEmpty()
            if (musicU.isEmpty()) return null
            return NeteaseScrobbleIdentity(
                musicU = musicU,
                sessionCookies = cookies,
                deviceName = deviceName
            )
        }
    }
}

internal fun neteaseScrobbleDeviceName(raw: String): String {
    val printable = raw.filterNot { it.isISOControl() }.trim()
    if (printable.isEmpty()) return NETEASE_SCROBBLE_FALLBACK_DEVICE_NAME
    if (printable.length <= DEVICE_NAME_MAX_LENGTH) return printable
    val end = if (printable[DEVICE_NAME_MAX_LENGTH - 1].isHighSurrogate()) {
        DEVICE_NAME_MAX_LENGTH - 1
    } else {
        DEVICE_NAME_MAX_LENGTH
    }
    return printable.substring(0, end).trimEnd()
}

internal fun neteaseScrobbleDeviceId(musicU: String, deviceName: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest((DEVICE_ID_SALT + deviceName + '\u0000' + musicU).toByteArray(StandardCharsets.UTF_8))
    return buildString(32) {
        for (index in 0 until 16) {
            val value = digest[index].toInt() and 0xff
            append(UPPER_HEX_DIGITS[value ushr 4]).append(UPPER_HEX_DIGITS[value and 0x0f])
        }
    }
}

/** Builds _plv (play view) followed by _pld (play duration); timestamp is epoch seconds. */
internal fun buildNeteaseScrobbleRecords(scrobble: NeteaseScrobble, nowSec: Long): List<String> {
    val atLeastOne = maxOf(1L, scrobble.listenedSec)
    val listened = if (scrobble.durationSec > 0L) minOf(atLeastOne, scrobble.durationSec) else atLeastOne
    val resourceTime = scrobble.durationSec.takeIf { it > 0L } ?: listened
    val playView = commonRecordFields(scrobble.songId, resourceTime).apply {
        put("app_mode", JsonPrimitive(2))
    }
    val playDuration = commonRecordFields(scrobble.songId, resourceTime).apply {
        put("app_mode", JsonPrimitive(1))
        put("time", JsonPrimitive(listened))
        put("realtime", JsonPrimitive(listened))
        put("end", JsonPrimitive(if (scrobble.completed) "playend" else "interrupt"))
    }
    return listOf("_plv" to playView, "_pld" to playDuration).map { (action, fields) ->
        "$nowSec$RECORD_SEPARATOR$action$RECORD_SEPARATOR${JsonObject(fields)}"
    }
}

private fun commonRecordFields(songId: Long, resourceTime: Long): LinkedHashMap<String, JsonElement> = linkedMapOf(
    "mode" to JsonPrimitive("circulation"),
    "download" to JsonPrimitive(0),
    "alg" to JsonPrimitive(""),
    "status" to JsonPrimitive("front"),
    "id" to JsonPrimitive(songId.toString()),
    "type" to JsonPrimitive("song"),
    "is_listentogether" to JsonPrimitive(0),
    "source" to JsonPrimitive("list"),
    "is_heart" to JsonPrimitive(0),
    "resource_ratio" to JsonPrimitive(""),
    "resource_time" to JsonPrimitive(resourceTime),
    "musiceffect_id" to JsonPrimitive(""),
    "file" to JsonPrimitive(4),
    "rightSource" to JsonPrimitive(0),
    "sourceId" to JsonPrimitive(songId.toString()),
    "sourcetype" to JsonPrimitive("track"),
    "libra_abt" to JsonPrimitive(""),
    "channel" to JsonPrimitive("netease"),
    "curStartChannel" to JsonPrimitive("")
)

internal fun buildNeteaseClientLogProfile(
    identity: NeteaseScrobbleIdentity,
    nowMs: Long
): LinkedHashMap<String, String> {
    val cookies = identity.sessionCookies
    return linkedMapOf(
        "JSESSIONID-WYYY" to cookies["JSESSIONID-WYYY"].orEmpty(),
        "MUSIC_U" to identity.musicU,
        "NMTID" to cookies["NMTID"].orEmpty(),
        "WEVNSM" to "1.0.0",
        "WNMCID" to (cookies["WNMCID"] ?: "${identity.deviceId.take(6).lowercase(Locale.ROOT)}.$nowMs.01.0"),
        "__csrf" to identity.csrf,
        "_iuqxldmzr_" to "33",
        "_ntes_nnid" to (cookies["_ntes_nnid"] ?: ","),
        "_ntes_nuid" to cookies["_ntes_nuid"].orEmpty(),
        "appver" to "$DESKTOP_APP_VERSION.$DESKTOP_VERSION_CODE",
        "channel" to "netease",
        "clientSign" to "",
        "deviceId" to identity.deviceId,
        "mode" to identity.deviceName,
        "ntes_kaola_ad" to "1",
        "os" to "pc",
        "osver" to DESKTOP_OS_VERSION
    )
}

internal fun neteaseClientLogMeta(profile: Map<String, String>): ByteArray {
    val jsonObj = JsonObject(profile.mapValues { (_, v) -> JsonPrimitive(v) })
    return jsonObj.toString().toByteArray(StandardCharsets.UTF_8)
}

internal fun neteaseClientLogCookieHeader(profile: Map<String, String>): String {
    val cookies = LinkedHashMap(profile)
    cookies["__remember_me"] = "true"
    return cookies.entries.joinToString("; ") { (name, value) ->
        "$name=${if (value.all(::isRawCookieChar)) value else encodeCookiePart(value)}"
    }
}

private fun isRawCookieChar(char: Char): Boolean = char in '!'..'~' && char != ';'

internal fun neteaseClientLogFileName(prefixSeed: Int, suffixSeed: Long): String {
    val prefix = 10_000 + Math.floorMod(prefixSeed, 90_000)
    val suffix = 1L + Math.floorMod(suffixSeed, 0xffffffffL)
    return "op_${prefix}_0_$suffix"
}

/** Upload is only considered accepted when code == 200 and data.successfiles contains fileName. */
internal fun neteaseClientLogAccepted(raw: String, fileName: String): Boolean {
    val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return false
    if (root["code"]?.jsonPrimitive?.intOrNull != 200) return false
    val accepted: JsonArray = root["data"]?.jsonObject?.get("successfiles")?.jsonArray ?: return false
    return accepted.any { it.jsonPrimitive.content == fileName }
}

internal fun parseNeteaseResponseCode(raw: String): Int {
    return runCatching {
        Json.parseToJsonElement(raw).jsonObject["code"]?.jsonPrimitive?.intOrNull ?: -1
    }.getOrDefault(-1)
}

internal fun buildNeteaseDeviceNameHeader(
    identity: NeteaseScrobbleIdentity,
    nowMs: Long,
    requestSuffix: Int
): Map<String, String> = linkedMapOf(
    "osver" to DESKTOP_OS_VERSION,
    "deviceId" to identity.deviceId,
    "os" to "pc",
    "appver" to "$DESKTOP_APP_VERSION.$DESKTOP_VERSION_CODE",
    "versioncode" to "140",
    "mobilename" to identity.deviceName,
    "buildver" to (nowMs / 1000L).toString(),
    "resolution" to "1920x1080",
    "__csrf" to identity.csrf,
    "channel" to "netease",
    "requestId" to "${nowMs}_${Math.floorMod(requestSuffix, 10_000).toString().padStart(4, '0')}",
    "MUSIC_U" to identity.musicU
)

internal fun buildNeteaseDeviceNamePayloadJson(
    identity: NeteaseScrobbleIdentity,
    header: Map<String, String>
): String {
    val headerObj = JsonObject(header.mapValues { (_, v) -> JsonPrimitive(v) })
    val payload = JsonObject(
        linkedMapOf(
            "deviceName" to JsonPrimitive(identity.deviceName),
            "header" to headerObj,
            "e_r" to JsonPrimitive(false)
        )
    )
    return payload.toString()
}

internal fun neteaseEapiCookieHeader(header: Map<String, String>): String =
    header.entries.joinToString("; ") { (name, value) -> "${encodeCookiePart(name)}=${encodeCookiePart(value)}" }

private fun encodeCookiePart(value: String): String = buildString {
    value.toByteArray(StandardCharsets.UTF_8).forEach { byte ->
        val code = byte.toInt() and 0xff
        val char = code.toChar()
        if (code < 0x80 && (char.isLetterOrDigit() || char in COOKIE_UNRESERVED)) {
            append(char)
        } else {
            append('%').append(COOKIE_HEX_DIGITS[code shr 4]).append(COOKIE_HEX_DIGITS[code and 0x0f])
        }
    }
}

internal class NeteaseScrobbleDeviceNaming(private val retryAfterMs: Long = 60 * 60 * 1000L) {
    private var namedDeviceId: String? = null
    private var failedDeviceId: String? = null
    private var failedAtMs = 0L

    @Synchronized
    fun shouldName(deviceId: String, nowMs: Long): Boolean {
        if (namedDeviceId == deviceId) return false
        val sinceFailure = nowMs - failedAtMs
        return failedDeviceId != deviceId || sinceFailure < 0L || sinceFailure >= retryAfterMs
    }

    @Synchronized
    fun record(deviceId: String, named: Boolean, nowMs: Long) {
        if (named) {
            namedDeviceId = deviceId
            failedDeviceId = null
        } else {
            failedDeviceId = deviceId
            failedAtMs = nowMs
        }
    }
}

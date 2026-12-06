package com.github.avbox.desktop.data

import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Base64
import java.util.Locale

/**
 * 桌面端歌词：移植手机端 `MusicLrc` 的 LRC / SRT / ASS 解析，支持
 * 本地路径、file://、http(s)、data: 四种来源，并按字节自动识别 UTF-8 / GBK。
 */
object DesktopMusicLrc {

    data class Line(val timeMs: Long, val text: String)

    private val LRC_TAG = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val LRC_OFFSET = Regex("""\[offset:\s*([+-]?\d+)]""", RegexOption.IGNORE_CASE)
    private val SRT_TIME = Regex(
        """(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})""",
    )

    suspend fun load(source: String): List<Line> = withContext(Dispatchers.IO) {
        val text = runCatching { readText(source) }.getOrElse { return@withContext emptyList() }
        parse(text)
    }

    private suspend fun readText(source: String): String {
        val trimmed = source.trim()
        val bytes = when {
            trimmed.startsWith("data:", ignoreCase = true) -> decodeDataUri(trimmed)
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> Http.getRaw(trimmed).body
            trimmed.startsWith("file:", ignoreCase = true) -> File(URI(trimmed)).readBytes()
            else -> File(trimmed).readBytes()
        }
        return decodeText(bytes)
    }

    private fun decodeDataUri(uri: String): ByteArray {
        val comma = uri.indexOf(',')
        if (comma < 0) return ByteArray(0)
        val meta = uri.substring(5, comma)
        val payload = uri.substring(comma + 1)
        return if (meta.contains(";base64", ignoreCase = true)) {
            runCatching { Base64.getDecoder().decode(payload) }.getOrDefault(ByteArray(0))
        } else {
            runCatching { URLDecoder.decode(payload, "UTF-8").toByteArray(Charsets.UTF_8) }
                .getOrDefault(ByteArray(0))
        }
    }

    private fun decodeText(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        if (bytes.size >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xFE) {
                return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            }
            if (b0 == 0xFE && b1 == 0xFF) {
                return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            }
        }
        val start = if (bytes.size >= 3 &&
            (bytes[0].toInt() and 0xFF) == 0xEF &&
            (bytes[1].toInt() and 0xFF) == 0xBB &&
            (bytes[2].toInt() and 0xFF) == 0xBF
        ) {
            3
        } else {
            0
        }
        val slice = if (start == 0) bytes else bytes.copyOfRange(start, bytes.size)
        val utf8 = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(slice))
                .toString()
        }.getOrNull()
        if (utf8 != null) return utf8
        return runCatching { String(slice, charset("GBK")) }.getOrDefault(String(slice, Charsets.UTF_8))
    }

    fun parse(raw: String): List<Line> {
        val text = raw.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (text.isEmpty()) return emptyList()
        return when {
            text.contains("[Script Info]", ignoreCase = true) || text.contains("Dialogue:", ignoreCase = true) ->
                parseAss(text)
            text.contains("-->") -> parseSrt(text)
            else -> parseLrc(text)
        }.sortedBy { it.timeMs }.distinctBy { it.timeMs to it.text }
    }

    private fun parseLrc(text: String): List<Line> {
        val offsetMs = LRC_OFFSET.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val out = ArrayList<Line>()
        text.lineSequence().forEach { rawLine ->
            val tags = LRC_TAG.findAll(rawLine).toList()
            if (tags.isEmpty()) return@forEach
            val content = rawLine.substring(tags.last().range.last + 1).trim()
            if (content.isEmpty()) return@forEach
            tags.forEach { tag ->
                val minute = tag.groupValues[1].toLongOrNull() ?: return@forEach
                val second = tag.groupValues[2].toLongOrNull() ?: return@forEach
                val fractionRaw = tag.groupValues[3]
                val fraction = when (fractionRaw.length) {
                    0 -> 0L
                    1 -> fractionRaw.toLongOrNull()?.times(100) ?: 0L
                    2 -> fractionRaw.toLongOrNull()?.times(10) ?: 0L
                    else -> fractionRaw.take(3).toLongOrNull() ?: 0L
                }
                out.add(Line((minute * 60 + second) * 1000 + fraction + offsetMs, content))
            }
        }
        return out
    }

    private fun parseSrt(text: String): List<Line> {
        val out = ArrayList<Line>()
        text.split(Regex("""\n{2,}""")).forEach { block ->
            val lines = block.lines().filter { it.isNotBlank() }
            val timeLine = lines.firstOrNull { SRT_TIME.containsMatchIn(it) } ?: return@forEach
            val match = SRT_TIME.find(timeLine) ?: return@forEach
            val start = match.groupValues.let {
                ((it[1].toLong() * 3600 + it[2].toLong() * 60 + it[3].toLong()) * 1000) +
                    it[4].padEnd(3, '0').take(3).toLong()
            }
            val content = lines.dropWhile { !SRT_TIME.containsMatchIn(it) }
                .drop(1)
                .joinToString(" ")
                .trim()
            if (content.isNotEmpty()) out.add(Line(start, content))
        }
        return out
    }

    private fun parseAss(text: String): List<Line> {
        val out = ArrayList<Line>()
        text.lineSequence().forEach { line ->
            if (!line.startsWith("Dialogue:", ignoreCase = true)) return@forEach
            val body = line.substringAfter(':').trim()
            val parts = body.split(',', limit = 10)
            if (parts.size < 10) return@forEach
            val start = parseAssTime(parts[1]) ?: return@forEach
            val content = parts[9]
                .replace(Regex("""\{[^}]*}"""), "")
                .replace("\\N", " ")
                .replace("\\n", " ")
                .trim()
            if (content.isNotEmpty()) out.add(Line(start, content))
        }
        return out
    }

    private fun parseAssTime(raw: String): Long? {
        val match = Regex("""(\d+):(\d{2}):(\d{2})[.](\d{1,2})""").find(raw.trim()) ?: return null
        val values = match.groupValues
        return ((values[1].toLong() * 3600 + values[2].toLong() * 60 + values[3].toLong()) * 1000) +
            values[4].padEnd(2, '0').take(2).toLong() * 10
    }
}

/** 音乐播放顺序：单曲循环 / 列表循环 / 顺序播放。 */
enum class DesktopMusicPlayMode(val label: String) {
    SINGLE("单曲循环"),
    LIST("列表循环"),
    ORDER("顺序播放");

    fun next(): DesktopMusicPlayMode = when (this) {
        SINGLE -> LIST
        LIST -> ORDER
        ORDER -> SINGLE
    }
}

object DesktopMusicSettings {

    private const val KEY_MODE = "desktop_music_play_mode"

    var playMode: DesktopMusicPlayMode
        get() = runCatching {
            DesktopMusicPlayMode.valueOf(KV.get(KEY_MODE, DesktopMusicPlayMode.LIST.name))
        }.getOrDefault(DesktopMusicPlayMode.LIST)
        set(value) { KV.put(KEY_MODE, value.name) }

    fun formatTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0)
        val totalSeconds = safe / 1000
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

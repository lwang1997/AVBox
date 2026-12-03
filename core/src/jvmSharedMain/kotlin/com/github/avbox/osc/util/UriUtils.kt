package com.github.avbox.osc.util

/**
 * RFC 3986 相对引用解析（纯 JVM 实现）。
 *
 * 行为与 `androidx.media3.common.util.UriUtil.resolve` 逐字节一致——包括空串、只有 query、
 * 只有 fragment、authority 后无路径等边界分支——这样 `ConfigParser.fixContentPath()` 从
 * Android 搬到桌面端后，拼出来的地址不会出现细微差异。
 *
 * 移植自 AndroidX Media3（Apache License 2.0），仅去掉对 `android.net.Uri` 与 `TextUtils`
 * 的依赖；算法本身没有改动。
 */
object UriUtils {

    private const val SCHEME_COLON = 0
    private const val PATH = 1
    private const val QUERY = 2
    private const val FRAGMENT = 3
    private const val INDEX_COUNT = 4

    /**
     * 把 [referenceUri] 按 RFC 3986 解析到 [baseUri] 上。
     * 两者都为 null 时返回空串（与 media3 一致）。
     */
    @JvmStatic
    fun resolve(baseUri: String?, referenceUri: String?): String {
        val base = baseUri ?: ""
        val reference = referenceUri ?: ""
        val uri = StringBuilder()

        val refIndices = getUriIndices(reference)
        if (refIndices[SCHEME_COLON] != -1) {
            // 引用本身是绝对地址，目标就是它自己（只做去点段）
            uri.append(reference)
            removeDotSegments(uri, refIndices[PATH], refIndices[QUERY])
            return uri.toString()
        }

        val baseIndices = getUriIndices(base)
        if (refIndices[FRAGMENT] == 0) {
            // 引用为空或只有 fragment：base 去掉 fragment 再拼引用
            return uri.append(base, 0, baseIndices[FRAGMENT]).append(reference).toString()
        }
        if (refIndices[QUERY] == 0) {
            // 引用以 query 开头：base 截到 query 之前再拼
            return uri.append(base, 0, baseIndices[QUERY]).append(reference).toString()
        }
        if (refIndices[PATH] != 0) {
            // 引用自带 authority：base 只留 scheme + ":"
            val baseLimit = baseIndices[SCHEME_COLON] + 1
            uri.append(base, 0, baseLimit).append(reference)
            return removeDotSegments(uri, baseLimit + refIndices[PATH], baseLimit + refIndices[QUERY])
        }
        if (reference[refIndices[PATH]] == '/') {
            // 引用路径以 / 开头：base 只留 scheme + authority
            uri.append(base, 0, baseIndices[PATH]).append(reference)
            return removeDotSegments(uri, baseIndices[PATH], baseIndices[PATH] + refIndices[QUERY])
        }

        if (baseIndices[SCHEME_COLON] + 2 < baseIndices[PATH] &&
            baseIndices[PATH] == baseIndices[QUERY]
        ) {
            // base 的 hier-part 只有 authority、路径为空：补一个 '/' 再拼
            uri.append(base, 0, baseIndices[PATH]).append('/').append(reference)
            return removeDotSegments(uri, baseIndices[PATH], baseIndices[PATH] + refIndices[QUERY] + 1)
        }
        // 常规情况：截到 base 的最后一个 '/' 之后
        val lastSlashIndex = base.lastIndexOf('/', baseIndices[QUERY] - 1)
        val baseLimit = if (lastSlashIndex == -1) baseIndices[PATH] else lastSlashIndex + 1
        uri.append(base, 0, baseLimit).append(reference)
        return removeDotSegments(uri, baseIndices[PATH], baseLimit + refIndices[QUERY])
    }

    private fun getUriIndices(uriString: String): IntArray {
        // 默认 0 与 media3 的 `new int[4]` 一致；空串时只把 SCHEME_COLON 置 -1，
        // 其余保持 0，这样空的 base/reference 会走进同一组分支。
        val indices = IntArray(INDEX_COUNT)
        if (uriString.isEmpty()) {
            indices[SCHEME_COLON] = -1
            return indices
        }

        // 从右往左确定外层结构：scheme ":" hier-part [ "?" query ] [ "#" fragment ]
        val length = uriString.length
        var fragmentIndex = uriString.indexOf('#')
        if (fragmentIndex == -1) fragmentIndex = length
        var queryIndex = uriString.indexOf('?')
        if (queryIndex == -1 || queryIndex > fragmentIndex) {
            // '#' 在 '?' 之前，说明 '?' 处于 fragment 内
            queryIndex = fragmentIndex
        }
        // 冒号只有出现在第一个 '/' 之前才可能是 scheme 分隔符
        var schemeIndexLimit = uriString.indexOf('/')
        if (schemeIndexLimit == -1 || schemeIndexLimit > queryIndex) schemeIndexLimit = queryIndex
        var schemeIndex = uriString.indexOf(':')
        if (schemeIndex > schemeIndexLimit) schemeIndex = -1

        // hier-part = "//" authority path / path
        val hasAuthority = schemeIndex + 2 < queryIndex &&
            uriString[schemeIndex + 1] == '/' &&
            uriString[schemeIndex + 2] == '/'
        val pathIndex = if (hasAuthority) {
            val first = uriString.indexOf('/', schemeIndex + 3)
            if (first == -1 || first > queryIndex) queryIndex else first
        } else {
            schemeIndex + 1
        }

        indices[SCHEME_COLON] = schemeIndex
        indices[PATH] = pathIndex
        indices[QUERY] = queryIndex
        indices[FRAGMENT] = fragmentIndex
        return indices
    }

    private fun removeDotSegments(uri: StringBuilder, offset: Int, limit: Int): String {
        var limitValue = limit
        if (offset >= limitValue) return uri.toString()
        var offsetValue = offset
        // 路径以 / 开头时保留它
        if (uri[offsetValue] == '/') offsetValue++

        var segmentStart = offsetValue
        var i = offsetValue
        while (i <= limitValue) {
            val nextSegmentStart: Int
            if (i == limitValue) {
                nextSegmentStart = i
            } else if (uri[i] == '/') {
                nextSegmentStart = i + 1
            } else {
                i++
                continue
            }

            if (i == segmentStart + 1 && uri[segmentStart] == '.') {
                // "abc/def/./ghi" → "abc/def/ghi"
                uri.delete(segmentStart, nextSegmentStart)
                limitValue -= nextSegmentStart - segmentStart
                i = segmentStart
            } else if (i == segmentStart + 2 && uri[segmentStart] == '.' && uri[segmentStart + 1] == '.') {
                // "abc/def/../ghi" → "abc/ghi"
                val prevSegmentStart = uri.lastIndexOf("/", segmentStart - 2) + 1
                val removeFrom = if (prevSegmentStart > offsetValue) prevSegmentStart else offsetValue
                uri.delete(removeFrom, nextSegmentStart)
                limitValue -= nextSegmentStart - removeFrom
                segmentStart = prevSegmentStart
                i = prevSegmentStart
            } else {
                i++
                segmentStart = i
            }
        }
        return uri.toString()
    }
}

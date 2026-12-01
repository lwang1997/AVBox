package com.github.avbox.osc.proxy

internal data class ImportedProfile(
    val yaml: String,
    val kind: ProfileKind,
    val nodeCount: Int,
)

internal object ProfileImporter {

    fun normalize(text: String): ImportedProfile {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) throw IllegalArgumentException("内容为空")

        ClashProfileParser.parse(trimmed)?.let { clash ->
            return ImportedProfile(trimmed, ProfileKind.CLASH, clash.proxies.size)
        }

        val decoded = LinkParser.decodeBase64(trimmed)
        if (decoded != null) {
            ClashProfileParser.parse(decoded)?.let { clash ->
                return ImportedProfile(decoded, ProfileKind.CLASH, clash.proxies.size)
            }
        }

        val linkText = when {
            decoded != null && LinkParser.looksLikeLink(decoded) -> decoded
            LinkParser.looksLikeLink(trimmed) -> trimmed
            else -> trimmed
        }
        val result = LinkParser.parse(linkText)
        if (result.nodes.isEmpty()) {
            throw IllegalArgumentException(result.errors.firstOrNull() ?: "没有解析到可用节点")
        }
        return ImportedProfile(
            yaml = LinkParser.toClashYaml(result.nodes),
            kind = ProfileKind.LINKS,
            nodeCount = result.nodes.size,
        )
    }
}

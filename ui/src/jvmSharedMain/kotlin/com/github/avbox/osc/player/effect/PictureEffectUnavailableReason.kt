package com.github.avbox.osc.player.effect

/**
 * 画面增强不可用的原因。纯枚举判定，与 media3 的 Effect 渲染链无关，
 * 因此下沉 :ui 供 PlayerUiState / 设置面板共享。
 */
enum class PictureEffectUnavailableReason {
    None, Tunneling, Hdr, DecoderUnsupported;

    companion object {
        fun of(
            tunneling: Boolean,
            hdr: Boolean,
            pipeOpen: Boolean,
            effectsActive: Boolean,
            hasLook: Boolean,
        ): PictureEffectUnavailableReason = when {
            tunneling -> Tunneling
            hdr && hasLook -> Hdr
            pipeOpen && !effectsActive && hasLook -> DecoderUnsupported
            else -> None
        }
    }
}

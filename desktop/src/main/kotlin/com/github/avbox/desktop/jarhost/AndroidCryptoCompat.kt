package com.github.avbox.desktop.jarhost

import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.Security

/**
 * 动态 jar 的 JCE 兼容层。
 *
 * Android 的 `javax.crypto` 背后是 Conscrypt + 内置 BouncyCastle，所以 jar 里的源代码敢直接写
 * `AES/CBC/PKCS7Padding`、`AES/ECB/PKCS7Padding` 这类**只有 BC 支持**的转换名；桌面 JDK 只有
 * SunJCE（只有 PKCS5Padding），于是 `Cipher.getInstance(...)` 直接抛
 * `Cannot find any provider supporting AES/ECB/PKCS7Padding`，整站加载失败。
 *
 * 处理方式：把 BC 追加到 provider 链**末尾**（`addProvider`），SunJCE 继续负责所有标准算法名，
 * 只有 SunJCE 不认识的（PKCS7 系列、部分 PBE/RC 算法）才落到 BC —— 与 Android 上的行为对齐。
 */
object AndroidCryptoCompat {

    @Volatile
    private var installed = false

    fun install() {
        if (installed) return
        synchronized(this) {
            if (installed) return
            if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
                Security.addProvider(BouncyCastleProvider())
            }
            installed = true
        }
    }
}

import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    // 共享业务层（纯 JVM）：bean / net / data / proxy 及 AppLog、KV 门面
    implementation(project(":core"))
    // S4：桌面端复用共享 Compose UI（与手机同一套页面，只替换平台实现）
    implementation(project(":ui"))
    implementation(compose.desktop.currentOs)
    // T8：libmpv 播放内核走 JNA 直连 client API
    implementation("net.java.dev.jna:jna:5.14.0")
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
}

compose.desktop {
    application {
        mainClass = "com.github.avbox.desktop.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.AppImage)
            packageName = "AVBox"
            packageVersion = project.findProperty("desktopVersion") as String? ?: "1.4.5"
            description = "AVBox Desktop"
            vendor = "AVBox"
            windows {
                menu = false
                shortcut = false
                dirChooser = true
                perUserInstall = true
            }
        }
    }
}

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
    // T8：JavaFX WebView（JFXPanel 嵌入 SwingPanel），与上游 DesktopWebHost 同实现路线
    val javafxVersion = "21.0.4"
    val javafxClassifier = when {
        org.gradle.internal.os.OperatingSystem.current().isWindows -> "win"
        org.gradle.internal.os.OperatingSystem.current().isMacOsX -> "mac"
        else -> "linux"
    }
    implementation("org.openjfx:javafx-base:$javafxVersion:$javafxClassifier")
    implementation("org.openjfx:javafx-graphics:$javafxVersion:$javafxClassifier")
    implementation("org.openjfx:javafx-controls:$javafxVersion:$javafxClassifier")
    implementation("org.openjfx:javafx-web:$javafxVersion:$javafxClassifier")
    implementation("org.openjfx:javafx-swing:$javafxVersion:$javafxClassifier")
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

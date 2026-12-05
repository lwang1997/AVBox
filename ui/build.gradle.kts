import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

// T3：UI 模块（与上游 ui-jvm 同构）。
//
// 目标形态：
//   - jvmSharedMain：纯 Kotlin + Compose 的页面/组件（commonMain 的超集，允许 java.* API）
//   - androidMain  ：平台的 Android 实现（Toast / insets / 图片 / 剪贴板 …）
//   - jvmMain      ：平台的桌面实现（Skiko / Swing / JavaFX）
//
// 平台接缝一律 expect/actual，命名与上游一致（PlatformToast / PlatformInsets …），
// actual 文件名按上游约定用 `<Name>.android.kt` / `<Name>.jvm.kt`。
//
// 注意：源码不要放 src/main/kotlin（AGP 9 会与自定义源集冲突）。
kotlin {
    jvmToolchain(21)

    jvm()
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
    }

    compilerOptions {
        freeCompilerArgs.add("-Xjvm-default=all")
    }

    sourceSets {
        val commonMain by getting
        val jvmMain by getting
        val androidMain by getting
        val jvmTest by getting

        val jvmSharedMain by creating {
            dependsOn(commonMain)
            kotlin.srcDir("src/jvmSharedMain/kotlin")

            dependencies {
                api(project(":core"))
                api(project(":source"))

                // 图片加载：Coil3 是 KMP 库，两端同一份 API
                api(libs.coil.compose)
                api(libs.coil.network.okhttp)

                api(libs.kotlinx.coroutines.core)
                api(libs.gson)
                api(libs.okhttp)

                // T4：Compose Resources（string / drawable 的跨平台资源系统）
                api(compose.components.resources)

                // 主题：material-kolor 由种子色生成 Material3 配色（KMP 库，两端同一份 API）
                api(libs.materialkolor)
            }
        }

        jvmMain.dependsOn(jvmSharedMain)
        jvmMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.ui)
            implementation(compose.material3)
            implementation(compose.materialIconsExtended)

            // 桌面玻璃：官方 KMP backdrop 的 desktop 变体（与 Android 端同一套模糊/折射/高光）
            implementation(libs.kyant.backdrop)
            implementation(libs.kyant.shapes)

            // 与原作者 1.4.0 桌面版同版本：该版本的 Expressive API（ContainedLoadingIndicator /
            // MaterialShapes）是公开的，1.12.0-alpha03 里被标成 internal，Kotlin 无法调用。
            implementation("org.jetbrains.compose.material3:material3-desktop:1.13.0-beta02")
        }
        androidMain.dependsOn(jvmSharedMain)

        // Android 目标的 Compose 版本与 :app 的 BOM 对齐，避免两套 compose 在同一 APK 里打架
        // Compose 依赖按目标分别声明，而不是共用 compose.* 访问器。
        //
        // 原因：CMP 1.13.0 的 compose.* 在 Android 目标上落到 androidx.compose 1.13.0 稳定版，
        // 它要求 compileSdk ≥ 37.1（本机只有 37.0），且会把 :app 的 material3 顶到不兼容版本。
        // 按目标声明后：Android 用 androidx 原版（与 :app 的 BOM 完全同版本），
        // JVM 用 CMP 的 -desktop 构件；包名都是 androidx.compose.*，共享源码无需任何条件编译。
        androidMain.dependencies {
            implementation(libs.androidx.compose.ui)
            implementation(libs.androidx.compose.foundation)
            implementation(libs.androidx.compose.material3)
            implementation(libs.androidx.compose.material.icons.extended)
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.lifecycle.runtime.compose)
            implementation(libs.androidx.lifecycle.viewmodel.compose)

            // 玻璃：RenderEffect 采样 + 连续圆角只在 Android 侧存在（桌面端由 jvmMain 近似实现）
            implementation(project(":libs:backdrop"))
            implementation(libs.capsule)
        }

        jvmTest.kotlin.srcDir("src/jvmTest/kotlin")
        jvmTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

// androidx compose 的版本由 :app 的 BOM 统一管理（与 androidMain 里那批无版本号依赖配套）。
// KMP 的源集 dependencies{} 不暴露 platform()，所以在这里用配置名加。
dependencies {
    add("androidMainImplementation", platform(libs.androidx.compose.bom))
}

// 资源类包名固定，避免依赖 Gradle 的默认推导（默认会带模块名，重构时容易漂移）
compose.resources {
    publicResClass = true
    packageOfResClass = "com.github.avbox.ui.resources"
    generateResClass = always
}

android {
    namespace = "com.github.avbox.ui"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    testLogging {
        events("passed", "failed", "skipped")
    }
}

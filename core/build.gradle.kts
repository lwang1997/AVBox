import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
}

// T0：:core 从 kotlin("jvm") 改为 KMP。
//
// 88 个文件已按 KMP 约定移到 src/jvmSharedMain/kotlin（纯移动，代码零改动），
// 它们被挂进自定义源集 jvmSharedMain —— 同时被 androidMain 与 jvmMain 依赖。
// Android 与 JVM 目标的编译类路径都含 java.*，所以 java.io.File / java.util.Properties
// 这类 JVM 专有 API 在这里照常编译，不需要换成 okio 或 expect/actual。
//
// 注意：不要把源码放回 src/main/kotlin —— AGP 9 会把它同时算进 android 变体，
// 与自定义源集冲突（"can be a part of only one module ... androidDebug and jvmSharedMain"）。
//
// 后续（T5/T6）真正平台相关的代码放 androidMain / jvmMain，commonMain 保持纯 Kotlin。
kotlin {
    jvmToolchain(21)

    jvm()
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
    }

    compilerOptions {
        // 与 :app 保持一致的 JVM 目标语义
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
                // 对外暴露成 api：:desktop / :ui / :app 会直接用到模型与网络类型
                api(libs.gson)
                api(libs.okhttp)
                // DnsOverHttps：HttpClients 的 DoH 解析依赖（上游同样内置在 core）
                implementation(libs.okhttp.dnsoverhttps)
                api(libs.okio)
                api(libs.kotlinx.coroutines.core)
                // Room 数据层（实体/DAO/仓储）：room3 是 KMP 构件，双目标各自解析实现
                implementation(libs.androidx.room.runtime)
                // org.json：Android 由 android.jar 提供（同名同 API），桌面端才需要真实 jar。
                // 若这里用 api，APK 的 dex 会同时看到平台实现与 jar 里的实现，出现 duplicate class。
                compileOnly(libs.json)

                implementation(libs.snakeyaml)
                implementation(libs.xstream)
            }
        }

        jvmMain.dependsOn(jvmSharedMain)
        androidMain.dependsOn(jvmSharedMain)

        // 桌面的 jvm 目标运行时需要真实的 org.json（共享代码里只有 compileOnly）
        jvmMain.dependencies {
            implementation(libs.json)
        }

        // 测试沿用原 src/test 的内容，已移到 src/jvmTest/kotlin，跑在 jvm 目标上
        // （任务名从 :core:test 变为 :core:jvmTest）
        jvmTest.kotlin.srcDir("src/jvmTest/kotlin")
        jvmTest.dependencies {
            implementation(kotlin("test"))
            // 从 :app 迁来的测试用 org.junit.Assert / org.junit.Test（4.x 风格）
            implementation(libs.junit)
        }
    }
}

// xstream 自带的 xmlpull/xpp3 与 Android 打包冲突，按源集配置排除
configurations.named("jvmSharedMainImplementation") {
    exclude(group = "xmlpull", module = "xmlpull")
    exclude(group = "xpp3", module = "xpp3_min")
}

// Room 编译器：实体/DAO 在 jvmSharedMain，按目标各自处理生成代码
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}
dependencies {
    add("kspAndroid", libs.androidx.room.compiler)
    add("kspJvm", libs.androidx.room.compiler)
}

android {
    namespace = "com.github.avbox.core"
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

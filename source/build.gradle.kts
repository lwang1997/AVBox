import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.library)
}

// T2：源链路模块（api / sourcedata / subtitle），与上游 source-jvm 同构。
//
// 源码统一放 src/jvmSharedMain/kotlin，被 androidMain 与 jvmMain 同时依赖 ——
// 与 :core 相同的自定义源集约定。真正平台相关的代码（Android View、SDK 适配）
// 放 androidMain，桌面实现放 jvmMain。
//
// 注意：不要把源码放回 src/main/kotlin，AGP 9 会把它同时算进 android 变体并报冲突。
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

                api(libs.gson)
                api(libs.okhttp)
                api(libs.okio)
                api(libs.kotlinx.coroutines.core)

                // 同 :core：Android 由 android.jar 提供 org.json，桌面端才需要真实 jar
                compileOnly(libs.json)

                implementation(libs.jsoup)
                implementation(libs.commons.io)
                implementation(libs.juniversalchardet)
                api(libs.nanohttpd)
            }
        }

        jvmMain.dependsOn(jvmSharedMain)
        androidMain.dependsOn(jvmSharedMain)

        jvmMain.dependencies {
            implementation(libs.json)
        }

        jvmTest.kotlin.srcDir("src/jvmTest/kotlin")
        jvmTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

android {
    namespace = "com.github.avbox.source"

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

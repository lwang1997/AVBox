import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.github.avbox.osc"
    compileSdk = libs.versions.compileSdk.get().toInt()
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        applicationId = "com.github.avbox.osc"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = providers.gradleProperty("avboxVersionCode").getOrElse("51").toInt()
        versionName = providers.gradleProperty("avboxVersion").getOrElse("1.4.7")
        multiDexEnabled = true
        ndk {
            abiFilters += setOf("arm64-v8a")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf("META-INF/DEPENDENCIES", "META-INF/beans.xml")
        }
    }

    androidResources {
        localeFilters += listOf("en", "zh", "zh-rCN", "b+zh+Hant", "zh-rTW", "zh-rHK")
    }

    sourceSets {
        getByName("main") {
            java.directories += "src/python/java"
        }
    }

    signingConfigs {
        val storeFilePath = project.findProperty("RELEASE_STORE_FILE") as String? ?: ".key/app-release.jks"
        val storeFileResolved = rootProject.file(storeFilePath)
        if (storeFileResolved.exists()) {
            create("release") {
                storeFile = storeFileResolved
                storePassword = project.findProperty("RELEASE_STORE_PASSWORD") as String
                keyAlias = project.findProperty("RELEASE_KEY_ALIAS") as String
                keyPassword = project.findProperty("RELEASE_KEY_PASSWORD") as String
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfigs.findByName("release")?.let { signingConfig = it }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro", "proguard-python.pro")
        }
    }
    splits {
        abi {
            isEnable = false
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }
}
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}
// :ui 通过 org.jetbrains.compose.components:components-resources 带进 androidx.compose 1.13.0 稳定版，
// 而它要求 compileSdk ≥ 37.1（本机只装了 37.0，CI 也只用 37）。这里把 compose 运行时族钉回 BOM 的版本，
// 与 :app 其余部分保持同一套 API。等 compileSdk 升到 37.1 后可以整段删掉。
configurations.configureEach {
    resolutionStrategy.eachDependency {
        // 只钉被 components-resources 顶到 1.13.0 稳定版的那几个模块；
        // 其余 compose 构件（如 material-icons-extended 早已停更）保持 BOM 解析，避免误伤。
        if (requested.version == "1.13.0" &&
            requested.group in setOf(
                "androidx.compose.ui",
                "androidx.compose.foundation",
                "androidx.compose.animation",
                "androidx.compose.runtime",
            )
        ) {
            useVersion(libs.versions.composeAndroidPin.get())
        }
    }
}

// 内置代理内核：构建期下载 mihomo 官方 Android arm64 二进制并作为 libmihomo.so 打进 APK。
// 二进制不进 git，缓存到 ~/.gradle/caches/avbox-mihomo；离线构建复用缓存。
abstract class PrepareMihomoCoreTask : DefaultTask() {

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Input
    abstract val version: Property<String>

    @get:Input
    abstract val checksum: Property<String>

    @get:Input
    abstract val downloadUrl: Property<String>

    @TaskAction
    fun prepare() {
        val target = outputDir.get().asFile.resolve("arm64-v8a/libmihomo.so")
        if (target.isFile && target.length() > 0L) return
        target.parentFile.mkdirs()

        val cacheDir = File(System.getProperty("user.home"), ".gradle/caches/avbox-mihomo")
        val cache = File(cacheDir, "libmihomo-${version.get()}-arm64")
        if (!cache.isFile || cache.length() == 0L) {
            cacheDir.mkdirs()
            val tmp = File(cacheDir, "mihomo-${version.get()}.gz")
            val conn = URI(downloadUrl.get()).toURL().openConnection() as HttpURLConnection
            conn.connectTimeout = 30_000
            conn.readTimeout = 180_000
            conn.setRequestProperty("User-Agent", "avbox-build")
            conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            val digest = MessageDigest.getInstance("SHA-256")
            tmp.inputStream().use { stream ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            check(actual == checksum.get()) {
                "mihomo core checksum mismatch: $actual"
            }
            GZIPInputStream(tmp.inputStream()).use { gz ->
                cache.outputStream().use { gz.copyTo(it) }
            }
            tmp.delete()
        }
        cache.copyTo(target, overwrite = true)
        target.setExecutable(true, false)
    }
}

val prepareMihomoCore = tasks.register<PrepareMihomoCoreTask>("prepareMihomoCore") {
    version.set("1.19.34")
    checksum.set("48a71fc6a68e2909587176e0ab7185d8f2fac298fa96ccdacf30ea86ab2359b5")
    downloadUrl.set(
        "https://github.com/MetaCubeX/mihomo/releases/download/v1.19.34/" +
            "mihomo-android-arm64-v8-v1.19.34.gz",
    )
    outputDir.set(layout.buildDirectory.dir("generated/mihomoJniLibs"))
}

androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            output.outputFileName.set("AVBox_${variant.buildType}.apk")
        }
        variant.sources.jniLibs?.addGeneratedSourceDirectory(prepareMihomoCore) { it.outputDir }
    }
}

dependencies {
    api(fileTree("libs") { include("*.jar", "*.aar") })

    implementation(libs.nanohttpd)
    implementation(libs.cling.core)
    implementation(libs.cling.support)
    compileOnly(libs.cdi.api)
    compileOnly(libs.javax.inject)
    compileOnly(libs.javax.annotation.api)
    compileOnly(libs.javax.servlet.api)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.media)
    implementation(libs.androidx.work.runtime)
    implementation(libs.okhttp)
    implementation(libs.okhttp.dnsoverhttps)
    implementation(libs.snakeyaml)
    implementation(libs.androidx.webkit)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.sqlite.bundled)
    implementation(libs.okio)
    implementation(libs.gson)
    implementation(libs.autosize)
    implementation(libs.xstream) {
        exclude(group = "xmlpull", module = "xmlpull")
        exclude(group = "xpp3", module = "xpp3_min")
    }
    implementation(libs.mmkv)
    implementation(libs.danmaku.flame.master)

    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.exoplayer.rtsp)
    implementation(libs.media3.datasource)
    implementation(libs.media3.datasource.rtmp)
    implementation(libs.media3.database)
    implementation(libs.media3.ui)
    implementation(libs.media3.ffmpeg.decoder)
    implementation(libs.media3.effect)
    implementation(project(":quickjs"))
    implementation(project(":pyramid"))
    // T1：共享层。bean / data / api / util / proxy / player-core 已由 :core 单点维护，
    // app 侧不再保留同名副本（否则 D8 报 duplicate class）。
    implementation(project(":core"))
    implementation(project(":source"))
    implementation(project(":ui"))

    implementation(libs.xx.permissions)
    implementation(libs.jsoup)
    implementation(libs.commons.io)
    implementation(libs.juniversalchardet)
    implementation(libs.zxing.core)
    implementation(libs.sardine) {
        exclude(group = "xpp3", module = "xpp3")
    }

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.materialkolor)
    implementation(project(":libs:backdrop"))
    implementation(libs.capsule)

    coreLibraryDesugaring(libs.desugar.jdk.libs)

    testImplementation(libs.junit)

    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.ext.junit)
}

configurations.configureEach {
    exclude(group = "io.antmedia", module = "rtmp-client")
}

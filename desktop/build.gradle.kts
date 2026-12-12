import java.io.File
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

kotlin {
    jvmToolchain(21)
}

/**
 * 单一版本来源：`gradle.properties` 的 `avboxVersion`（APP 与桌面端共用）。
 * `-PdesktopVersion=x.y.z` 仍可覆盖，但**必须整体加引号**：PowerShell 会把
 * `-PdesktopVersion=1.4.7` 拆成 `-PdesktopVersion=1` + `.4.7`，导致版本变成 1。
 */
val desktopVersion: String = providers.gradleProperty("desktopVersion")
    .orElse(providers.gradleProperty("avboxVersion"))
    .getOrElse("1.4.7")

dependencies {
    // 共享业务层（纯 JVM）：bean / net / data / proxy 及 AppLog、KV 门面
    implementation(project(":core"))
    implementation(project(":source"))
    // S4：桌面端复用共享 Compose UI（与手机同一套页面，只替换平台实现）
    implementation(project(":ui"))
    implementation(compose.desktop.currentOs)
    // T8：libmpv 播放内核走 JNA 直连 client API
    implementation("net.java.dev.jna:jna:5.14.0")
    // GPU 渲染：隐藏 GLFW 窗口 + OpenGL 3.3 core 上下文，mpv render API 走 opengl
    //（Anime4K 等 mpv 用户着色器只有 GPU 后端可用）。原生库按当前平台选。
    val lwjglVersion = "3.3.4"
    val lwjglNatives = when {
        org.gradle.internal.os.OperatingSystem.current().isWindows -> "natives-windows"
        org.gradle.internal.os.OperatingSystem.current().isMacOsX ->
            if (System.getProperty("os.arch") == "aarch64") "natives-macos-arm64" else "natives-macos"
        else -> "natives-linux"
    }
    implementation("org.lwjgl:lwjgl:$lwjglVersion")
    implementation("org.lwjgl:lwjgl-glfw:$lwjglVersion")
    implementation("org.lwjgl:lwjgl-opengl:$lwjglVersion")
    runtimeOnly("org.lwjgl:lwjgl:$lwjglVersion:$lwjglNatives")
    runtimeOnly("org.lwjgl:lwjgl-glfw:$lwjglVersion:$lwjglNatives")
    runtimeOnly("org.lwjgl:lwjgl-opengl:$lwjglVersion:$lwjglNatives")
    // type=3 动态 jar：classes.dex -> JVM class（宿主的 Spider 面在 src/main/java）
    implementation(libs.dex2jar.translator)
    // 动态 jar 的公共序列化依赖（:source 里是 implementation，桌面端要显式声明）
    implementation(libs.json)
    // 动态 jar 的二维码：网盘登录（夸克/UC/百度…）在 jar 里直接调 com.google.zxing 生成二维码，
    // 宿主不提供就是 NoClassDefFoundError → 点「设置 Cookie / 个人中心」毫无反应。
    implementation(libs.zxing.core)
    // 在线字幕搜索：assrt 页面解析（与手机端 SubtitleViewModel 同一套选择器）
    implementation(libs.jsoup)
    // 代理订阅：解析 Clash / Mihomo YAML 的 proxies 列表
    implementation(libs.snakeyaml)
    // 动态 jar 的加密兼容：Android 的 JCE 内置 BouncyCastle，jar 源会直接写
    // `AES/CBC/PKCS7Padding` 这类只有 BC 认得的转换名；桌面 JDK 只有 SunJCE（PKCS5），
    // 缺少就会抛 "Cannot find any provider supporting AES/ECB/PKCS7Padding"。
    // 见 AndroidCryptoCompat（只在桌面端挂，Android 侧本来就有系统 BC）。
    implementation("org.bouncycastle:bcprov-jdk18on:1.80.2")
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
    // javafx-web 的 WebEngine 静态初始化会直接引用 javafx.media 的
    // com.sun.media.jfxmedia.events.PlayerStateListener；不显式依赖 media 时 gradle 只拉到
    // 空壳 jar（MANIFEST-only），发行版里 new WebView() 必抛 NoClassDefFoundError。
    implementation("org.openjfx:javafx-media:$javafxVersion:$javafxClassifier")
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    // lifecycle-compose 的 collectAsStateWithLifecycle/repeatOnLifecycle 内部用 Dispatchers.Main，
    // JVM 上由 coroutines-swing 提供（缺失会在 UI 组合期抛 "Main dispatcher is missing"）
    implementation(libs.kotlinx.coroutines.swing)
    // Room 数据层（与手机端同一套实体/DAO/仓储，来自 :core）
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.sqlite.bundled)
    ksp(libs.androidx.room.compiler)

    // 纯函数单测（嗅探正则 / HLS 判定）：不启动窗口、不联网
    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
}

// Anime4K 用户着色器与手机端共用同一份源文件：构建期拷进 desktop resources，
// 运行时解压到数据目录后交给 mpv 的 glsl-shaders（见 Anime4kRuntime）。
val copyAnime4kShaders = tasks.register<Copy>("copyAnime4kShaders") {
    from(rootProject.file("app/src/main/assets/Anime4K")) {
        include("*.glsl")
    }
    into(layout.buildDirectory.dir("generated/anime4k/Anime4K"))
}

sourceSets {
    main {
        resources.srcDir(layout.buildDirectory.dir("generated/anime4k"))
    }
}

tasks.named<ProcessResources>("processResources") {
    dependsOn(copyAnime4kShaders)
    // 版本号参与资源生成，必须声明成 input，否则改 desktopVersion 会命中 UP-TO-DATE
    // 而留下旧版本号的 avbox-version.properties。
    inputs.property("desktopVersion", desktopVersion)
    // 把版本号写进 resources，`DesktopVersion` 从 classpath 读，代码里不再硬编码一份。
    filesMatching("avbox-version.properties") {
        expand("version" to desktopVersion)
    }
}

compose.desktop {
    application {
        mainClass = "com.github.avbox.desktop.MainKt"
        // dex2jar 翻出来的 class 在 ART 上只是「软校验失败」（降级解释执行），HotSpot 却会硬校验
        // StackMapTable 并抛 VerifyError，type=3 动态 jar 全部不可用。关校验等价于 ART 的软失败。
        jvmArgs += listOf("-Xverify:none")

        nativeDistributions {
            // AppImage 给 Linux（CI 上不出），Msi 给 Windows —— 更新器只认 exe/msi 附件。
            // 注意：Msi 只是本地产物，正式发布走 packageExe（Inno Setup），原因见
            // installer/avbox.iss 顶部注释：jpackage 的 MSI 没有向导页，选不了安装目录。
            targetFormats(TargetFormat.AppImage, TargetFormat.Msi)
            // LWJGL 的 MemoryUtil 走 sun.misc.Unsafe；jpackage 默认精简运行时不含该模块，
            // 缺了会在 glfwInit/createCapabilities 处抛 NoClassDefFoundError。
            // jdk.unsupported.desktop：JFXPanel（JavaFX WebView 嵌 Swing）依赖
            // jdk.swing.interop.SwingInterOpUtils，缺了会 ClassNotFoundException → 登录页白屏。
            // java.net.http：JavaFX WebEngine.load() 内部要 new HttpClient，缺了 FX 线程直接
            // NoClassDefFoundError（页面加载不触发 → 空白）。
            modules(
                "jdk.unsupported", "jdk.unsupported.desktop", "jdk.httpserver", "jdk.zipfs",
                "java.net.http", "java.sql", "java.naming", "java.scripting",
            )
            packageName = "AVBox"
            packageVersion = desktopVersion
            description = "AVBox Desktop"
            vendor = "AVBox"
            windows {
                // 与手机端同一枚启动图标；Windows 用多尺寸 ico
                iconFile.set(project.file("icons/app.ico"))
                menu = false
                shortcut = false
                // 仅对 exe 目标有效，MSI 会忽略（jpackage 的 msi 模板不带 WixUI，无向导页）
                dirChooser = true
                perUserInstall = true
                // MSI 的 UpgradeCode 必须跨版本固定，否则新版本是「并存安装」而不是升级覆盖。
                upgradeUuid = "B7A1C3D5-2E4F-4A6B-9C8D-0E1F2A3B4C5D"
                // MSI 的 ProductVersion 只允许 major.minor.build（均需为数字），与 app 版本分开给。
                msiPackageVersion = desktopVersion
            }
        }
    }
}

// libmpv 随包分发：把 desktop/mpv/libmpv-2.dll 拷进 appImage（AVBox.exe 同目录）。
// LoadLibrary 会搜索 exe 所在目录，JNA 的 "libmpv-2" 回退名即可命中；没有 dll 时
// player 安全空转（行为等同未启用 mpv 内核）。
// dll 来源：shinchiro/mpv-winbuild-cmake releases 的 mpv-dev-x86_64-*.7z（约 123MB，
// 静态自包含）；该文件不入库（.gitignore），缺失时仅告警，构建不失败。
fun copyMpvDllIfPresent() {
    val dll = file("mpv/libmpv-2.dll")
    if (!dll.isFile) {
        println("[AVBox] 警告: desktop/mpv/libmpv-2.dll 不存在，产物将不含 mpv 播放内核")
        println("[AVBox]       获取方式: shinchiro/mpv-winbuild-cmake releases -> mpv-dev-x86_64-*.7z")
        println("[AVBox]       (py7zr 不支持 BCJ2，需用 7zr.exe 解压) 解出后放到 desktop/mpv/")
        return
    }
    val appImageDir = layout.buildDirectory.dir("compose/binaries/main/app/AVBox").get().asFile
    val dest = appImageDir.resolve("libmpv-2.dll")
    if (dest.isFile && dest.length() == dll.length()) {
        println("[AVBox] libmpv-2.dll 已在产物中（" + dest.length() / 1024 / 1024 + " MB），跳过拷贝")
    } else {
        dll.copyTo(dest, overwrite = true)
        println("[AVBox] 已拷贝 libmpv-2.dll -> " + dest.parentFile.name + "/" + dest.name)
    }
    // 播放页反射拿 AWT HWND 需要 add-opens；jpackage 产物写进 AVBox.cfg 的 [JavaOptions]
    val cfg = appImageDir.resolve("app/AVBox.cfg")
    if (cfg.isFile) {
        val text = cfg.readText()
        val need = listOf(
            "--add-opens=java.desktop/java.awt=ALL-UNNAMED",
            "--add-opens=java.desktop/sun.awt.windows=ALL-UNNAMED",
        )
        val missing = need.filter { !text.contains(it) }
        if (missing.isNotEmpty() && text.contains("[JavaOptions]")) {
            cfg.writeText(
                text + missing.joinToString("") { "java-options=$it" + System.lineSeparator() },
            )
            println("[AVBox] AVBox.cfg 已追加 JVM 参数: " + missing.joinToString(" "))
        }
    }
}

// 内置 CPython bundle：桌面端 98 个 .py 源靠 Python 子进程桥解析，打包版必须自带
// 精简 CPython + requests/lxml/Crypto 依赖 + runner 脚本，否则 py 源全部
// "python bridge not ready"（开发期靠 AVBOX_PYTHON 环境变量，打包后双击 exe 没有）。
// 用「要内置的源 python」运行裁剪脚本（须已装 requests/lxml/pycryptodome）：
//   AVBOX_PYTHON 可覆盖，默认从 PATH 找 python；缺失时仅告警，构建不失败。
/**
 * 裸 `python` 换成绝对路径：build_pybundle.py 用 dirname(python) 找 python.exe / python3xx.dll，
 * 拿到相对命令会去工作目录里找，然后报「缺少核心文件」并 exit=1（CI 上就是这样挂的）。
 */
fun resolvePythonExe(cmd: String): String = if (File(cmd).isAbsolute) cmd else runCatching {
    val p = ProcessBuilder(cmd, "-c", "import sys;print(sys.executable)")
        .redirectErrorStream(true).start()
    val out = p.inputStream.bufferedReader().readText().trim()
    if (p.waitFor() == 0 && out.isNotEmpty()) out.lines().last() else cmd
}.getOrDefault(cmd)

fun copyPyBundleIfPresent() {
    val appImageDir = layout.buildDirectory.dir("compose/binaries/main/app/AVBox").get().asFile
    val script = file("tools/build_pybundle.py")
    val python = (System.getenv("AVBOX_PYTHON")
        ?: listOf("C:/Python310/python.exe", "python").firstOrNull { candidate ->
            candidate == "python" || file(candidate).isFile
        })?.let { resolvePythonExe(it) }
    if (python == null || (!file(python).isFile && python != "python")) {
        throw GradleException(
            "未找到源 Python，打包会产出「py 源全不可用」的安装包。\n" +
                "  设置环境变量 AVBOX_PYTHON=C:/Python310/python.exe 后重新打包\n" +
                "  （该 Python 需已装 requests / lxml / pycryptodome / pyquery / cryptography / bs4）",
        )
    }
    try {
        val proc = ProcessBuilder(
            python, script.absolutePath,
            "--python", python,
            "--app-image", appImageDir.absolutePath,
            "--repo-root", rootProject.projectDir.absolutePath,
        ).apply {
            // 脚本会打印中文进度（"[pybundle] 下载 …"）：Windows 控制台默认 cp1252，
            // 不强制 UTF-8 会直接 UnicodeEncodeError → 裁剪失败。CI 的 pwsh 同样受影响。
            environment()["PYTHONIOENCODING"] = "utf-8"
            environment()["PYTHONUTF8"] = "1"
        }.redirectErrorStream(true).start()
        val output = proc.inputStream.bufferedReader(Charsets.UTF_8).readText()
        val code = proc.waitFor()
        print(output)
        // 裁剪失败或依赖自检不过 → 硬失败。否则会打出「安装成功但 py 源全废」的包，
        // 排查成本远高于构建时直接报错。
        if (code != 0) throw GradleException("CPython bundle 裁剪失败（exit=$code），见上方输出")
    } catch (t: GradleException) {
        throw t
    } catch (t: Throwable) {
        throw GradleException("CPython bundle 裁剪异常: ${t.message}", t)
    }
}

// createDistributable 是本地迭代最常用的打包任务，同样需要带上 mpv、Python 桥与 JVM 参数，
// 否则产物「能编译、双击打不开/无播放内核/无 py 源」。
tasks.matching {
    it.name in setOf("createDistributable", "packageAppImage", "packageReleaseAppImage")
}.configureEach {
    doLast {
        copyMpvDllIfPresent()
        copyPyBundleIfPresent()
    }
}

// ---------- Windows EXE 安装包（Inno Setup） ----------
// jpackage 的 MSI 模板不引 WixUI，没有向导页面，--win-dir-chooser 对 MSI 无效，
// 安装位置被写死成 per-user 的 %LOCALAPPDATA%\AVBox（C 盘），用户改不了。
// 正式发布改用 Inno Setup 把 createDistributable 的产物打成 EXE：
// 安装向导里能选目录（默认给 D:\AVBox）、能选「仅为我/为所有用户」安装。
val winAppImageDir = layout.buildDirectory.dir("compose/binaries/main/app/AVBox")
val winExeDir = layout.buildDirectory.dir("compose/binaries/main/exe")

/** ISCC.exe 查找顺序：INNO_SETUP_HOME → 本机工具目录 → 官方安装器的默认路径。 */
fun isccExecutable(): File? = buildList {
    System.getenv("INNO_SETUP_HOME")?.takeIf { it.isNotBlank() }?.let { add(File(it, "ISCC.exe")) }
    add(File("C:/Users/${System.getProperty("user.name")}/tools/inno6/ISCC.exe"))
    add(File("C:/Program Files (x86)/Inno Setup 6/ISCC.exe"))
    add(File("C:/Program Files/Inno Setup 6/ISCC.exe"))
}.firstOrNull { it.isFile }

tasks.register<Exec>("packageExe") {
    group = "compose desktop"
    description = "打包 Windows EXE 安装器（Inno Setup，安装时可自选目录）"
    dependsOn("createDistributable")

    val iscc = isccExecutable()
    val iss = file("installer/avbox.iss")
    val srcDir = winAppImageDir.get().asFile
    val outDir = winExeDir.get().asFile
    val target = outDir.resolve("AVBox_${desktopVersion}_windows-x64_setup.exe")

    inputs.property("desktopVersion", desktopVersion)
    inputs.file(iss)
    inputs.files(fileTree("installer"))
    inputs.files(fileTree(srcDir))
    outputs.file(target)

    doFirst {
        if (iscc == null || !iscc.isFile) {
            throw GradleException(
                "找不到 Inno Setup 的 ISCC.exe（也可用环境变量 INNO_SETUP_HOME 指定安装目录）。\n" +
                    "  安装: winget install JRSoftware.InnoSetup 或 choco install innosetup\n" +
                    "  便携: 官方安装器 /VERYSILENT /CURRENTUSER /DIR=<目录> 后可指向该目录",
            )
        }
        require(srcDir.resolve("AVBox.exe").isFile) { "app-image 不完整：$srcDir 缺少 AVBox.exe" }
        // Compose 同步 app-image 时会清掉非清单文件（如根级的 pyramid/），且 createDistributable
        // 若 UP-TO-DATE 不会重跑 doLast。打包前再补一次 mpv 与 Python 桥，确保安装包完整。
        copyMpvDllIfPresent()
        copyPyBundleIfPresent()
        require(srcDir.resolve("desktop/runtime/cpython/python.exe").isFile) {
            "app-image 缺少内置 Python（py 源不可用）；请检查 AVBOX_PYTHON 与裁剪脚本"
        }
        outDir.mkdirs()
    }
    commandLine(
        iscc?.absolutePath ?: "ISCC.exe",
        iss.absolutePath,
        "/DAppVersion=$desktopVersion",
        "/DSourceDir=${srcDir.absolutePath}",
        "/DOutDir=${outDir.absolutePath}",
    )
}

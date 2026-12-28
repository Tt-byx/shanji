import java.net.URI
import java.util.Properties
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

// 服务器地址：优先读本地 server-url.properties（已 gitignore，不上传 GitHub），
// 缺省回落到占位地址——仓库里永远不出现真实服务器 IP
val backend = Properties().apply {
    rootProject.file("server-url.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
val offlineUrl = "https://example.invalid/"
val serverUrl: String = backend.getProperty("serverUrl", offlineUrl).trim()
val privateTrustSetting = backend.getProperty("privateCa", "false")
val certificate = rootProject.file("server-ca.pem")
// 本地联调只走 adb reverse，外部测试必须显式提供独立的 HTTPS 地址。
val publicEndpoint = providers.gradleProperty("publicAiOrigin").orNull ?: "http://127.0.0.1:18469/"
if (publicEndpoint != "http://127.0.0.1:18469/") {
    val address = URI(publicEndpoint)
    require(address.scheme == "https" && address.host != null && address.host != URI(serverUrl).host &&
        address.userInfo == null && address.path == "/" && address.query == null && address.fragment == null)
}
val generatedNetwork = layout.buildDirectory.dir("generated/shanjiNetwork")
val networkPolicy by tasks.registering {
    val origin = URI(serverUrl)
    require(origin.scheme == "https" && origin.host != null && origin.rawUserInfo == null &&
        origin.rawQuery == null && origin.rawFragment == null && origin.rawPath == "/" &&
        (origin.port == -1 || origin.port in 1..65535)) {
        "serverUrl 必须为 HTTPS 源地址，以 / 结尾，不能包含账号、路径或参数"
    }
    val privateTrust = privateTrustSetting.toBooleanStrict()
    inputs.property("host", origin.host)
    inputs.property("privateCa", privateTrust)
    if (privateTrust) inputs.file(certificate)
    outputs.dir(generatedNetwork)
    doLast {
        val trust = if (privateTrust) {
            require(!certificate.readText().contains("PRIVATE KEY"))
            val ca = certificate.inputStream().use {
                CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
            }
            require(ca.basicConstraints >= 0)
            ca.checkValidity()
            ca.encoded
        } else null
        for (variant in listOf("debug", "release")) {
            val res = generatedNetwork.get().dir(variant).asFile
            val anchor = res.resolve("raw/shanji_ca.der")
            if (trust != null) {
                anchor.parentFile.mkdirs()
                anchor.writeBytes(trust)
            } else anchor.delete()
            val policy = res.resolve("xml/shanji_network.xml")
            policy.parentFile.mkdirs()
            policy.writeText(buildString {
                appendLine("""<network-security-config><base-config cleartextTrafficPermitted="false"/>""")
                if (trust != null) {
                    appendLine("""<domain-config cleartextTrafficPermitted="false"><domain includeSubdomains="false">${origin.host}</domain>""")
                    appendLine("""<trust-anchors><certificates src="@raw/shanji_ca"/></trust-anchors></domain-config>""")
                }
                if (variant == "debug") appendLine("""<domain-config cleartextTrafficPermitted="true"><domain includeSubdomains="false">127.0.0.1</domain></domain-config>""")
                appendLine("</network-security-config>")
            })
        }
    }
}

// 可公开的资料与签名秘密分开。避免把个人版服务器或签名口令写入商店版 BuildConfig。
val storeInfo = Properties().apply {
    rootProject.file("store.properties").takeIf { it.isFile }?.reader(Charsets.UTF_8)?.use { load(it) }
}
val operatorName = storeInfo.getProperty("operatorName", "").trim()
val contactEmail = storeInfo.getProperty("contactEmail", "").trim()
val filingNumber = storeInfo.getProperty("filingNumber", "").trim()
fun literal(text: String): String {
    require(text.none { it.isISOControl() }) { "构建字段中不能包含换行或控制字符" }
    return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
val signStore = providers.gradleProperty("signStore").orNull?.toBooleanStrict() ?: false
fun signingInput(name: String): String =
    providers.environmentVariable(name).orNull?.takeIf { it.isNotBlank() }
        ?: error("签名缺少环境变量 $name，请查看 STORE-BUILD.md")

android {
    for (variant in listOf("debug", "release")) {
        sourceSets.getByName(variant).res.srcDir(generatedNetwork.map { it.dir(variant) })
    }
    namespace = "com.shanji.app"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.shanji.app"
        minSdk = 26
        targetSdk = 36
        testInstrumentationRunner = "com.shanji.app.data.BookChecks"
        versionCode = 73
        versionName = "1.51.0"
        buildConfigField("boolean", "PUBLIC_PREVIEW", "false")
        buildConfigField("boolean", "LOCAL_EDITION", "false")
        buildConfigField("String", "SERVER_URL", literal(serverUrl))
        buildConfigField("String", "OPERATOR_NAME", literal(operatorName))
        buildConfigField("String", "CONTACT_EMAIL", literal(contactEmail))
        buildConfigField("String", "FILING_NUMBER", literal(filingNumber))
    }

    signingConfigs {
        // 复用构建镜像里的固定签名（/root/.android/debug.keystore）：
        // release 与历史 debug 包同签名，可直接覆盖安装
        create("release") {
            storeFile = file("/root/.android/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (signStore) create("store") {
            require(operatorName.isNotBlank() && !operatorName.contains("待填写") &&
                contactEmail.matches(Regex("""[^@\s]+@[^@\s]+\.[^@\s]+""")) &&
                !contactEmail.substringAfter('@').lowercase().matches(Regex("""example\.(com|org|net|invalid)"""))) {
                "请在 store.properties 填写运营者全称及有效的联系邮箱"
            }
            val exempt = providers.gradleProperty("storeFilingExempt").orNull?.toBooleanStrict() ?: false
            require((exempt && filingNumber.isEmpty()) ||
                filingNumber.matches(Regex(""".+ICP.+\d+号-\d+A""", RegexOption.IGNORE_CASE))) {
                "请填写经核对的应用备案号，详见 STORE-BUILD.md"
            }
            val path = rootProject.file(signingInput("SHANJI_STORE_FILE"))
            val alias = signingInput("SHANJI_STORE_ALIAS")
            val password = signingInput("SHANJI_STORE_PASSWORD")
            val privatePassword = signingInput("SHANJI_KEY_PASSWORD")
            require(path.isFile && !path.name.equals("debug.keystore", true) &&
                !alias.equals("androiddebugkey", true)) { "商店版需要独立的正式签名密钥" }
            val valid = runCatching {
                val keys = KeyStore.getInstance(path, password.toCharArray())
                val cert = keys.getCertificate(alias) as X509Certificate
                cert.checkValidity()
                !cert.subjectX500Principal.name.contains("Android Debug", ignoreCase = true) &&
                    keys.getKey(alias, privatePassword.toCharArray()) is PrivateKey
            }.getOrDefault(false)
            require(valid) { "请检查商店签名证书、有效期、别名和口令，禁止使用调试证书" }
            storeFile = path
            storePassword = password
            keyAlias = alias
            keyPassword = privatePassword
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".preview"
            resValue("string", "launcher_name", "闪记预览")
        }
        release {
            resValue("string", "launcher_name", "闪记")
            // 性能：R8 代码优化 + 资源收缩（真机掉帧优化的最大杠杆）
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        // 不从个人 release 继承签名。没有显式请求正式签名时，仅产出 unsigned 供静态检查。
        create("store") {
            applicationIdSuffix = ".local"
            matchingFallbacks += "release"
            buildConfigField("boolean", "LOCAL_EDITION", "true")
            buildConfigField("String", "SERVER_URL", literal(offlineUrl))
            resValue("string", "launcher_name", "闪记")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (signStore) signingConfigs.getByName("store") else null
        }
        create("publicPreview") {
            applicationIdSuffix = ".public.preview"
            matchingFallbacks += "debug"
            buildConfigField("boolean", "LOCAL_EDITION", "true")
            buildConfigField("boolean", "PUBLIC_PREVIEW", "true")
            buildConfigField("String", "SERVER_URL", literal(publicEndpoint))
            resValue("string", "launcher_name", "闪记 AI 测试")
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
        }
        create("storePreview") {
            applicationIdSuffix = ".local.preview"
            matchingFallbacks += "debug"
            buildConfigField("boolean", "LOCAL_EDITION", "true")
            buildConfigField("String", "SERVER_URL", literal(offlineUrl))
            resValue("string", "launcher_name", "闪记本地预览")
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    sourceSets.getByName("storePreview").manifest.srcFile("src/store/AndroidManifest.xml")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

tasks.matching { it.name == "preReleaseBuild" || it.name == "preDebugBuild" }.configureEach {
    dependsOn(networkPolicy)
}
tasks.matching { it.name == "preStoreBuild" }.configureEach {
    // Android Studio 的“生成签名 APK”会注入签名并覆盖 signingConfig，不能绕过这里的校验。
    val injectedSigning = providers.gradleProperty("android.injected.signing.store.file").isPresent
    doFirst { check(!injectedSigning) { "请使用 STORE-BUILD.md 中的商店签名任务" } }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    // 导航（v1.21）：类型化路由 NavHost。
    // 版本 2.8.5 的选型理由：
    // ① 本项目 compose-bom 是 2024.12.01（compose ui 1.7.6 / material3 1.3.1），
    //    navigation 2.8.x 依赖的就是 compose 1.7.*；2.8.5 发布于 2024-12-11，与 BOM 同期，
    //    不会把 compose 拉高/拉低（2.9.x 起才转向更新的 compose 版本，用不着冒这个险）。
    // ② 类型化路由（@Serializable 路由对象）自 2.8.0 起才是稳定 API：2.7.x 的叫
    //    "type safety API" 实验版，类名/函数后来改过，没必要踩迁移。
    // ③ 它需要 kotlinx-serialization 1.6.3+ 且工程开启 serialization 插件——本项目是 1.7.3
    //    且 org.jetbrains.kotlin.plugin.serialization 已启用，零额外改动。
    // 若后续 compose 升级导致冲突，2.8.4/2.8.3 同属 2.8 线（API 一致）可平移降级。
    implementation("androidx.navigation:navigation-compose:2.8.5")

    // Room 数据库
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // MainActivity 基类 FragmentActivity 需要
    implementation("androidx.fragment:fragment-ktx:1.8.5")

    // 网络：Retrofit + OkHttp + kotlinx-serialization（与项目 JSON 栈一致）
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.jakewharton.retrofit:retrofit2-kotlinx-serialization-converter:1.0.0")

    debugImplementation("androidx.compose.ui:ui-tooling")

    // v1.37 L1 推演引擎是纯 Kotlin，单测不碰 Android
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.collection:collection:1.4.4")
}

// 与 APK 使用同一份原文与本地公开资料。缺少资料时仅输出带醒目标记的预览文件。
tasks.register("storeDocuments") {
    val raw = layout.projectDirectory.dir("src/main/res/raw")
    val pages = mapOf("privacy" to raw.file("store_privacy.txt"), "terms" to raw.file("store_terms.txt"))
    val output = layout.buildDirectory.dir("store-documents")
    inputs.files(pages.values)
    inputs.property("operatorName", operatorName)
    inputs.property("contactEmail", contactEmail)
    outputs.dir(output)
    doLast {
        val preview = operatorName.isBlank() || contactEmail.isBlank()
        fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val directory = output.get().asFile
        directory.mkdirs()
        for ((slug, source) in pages) {
            val lines = source.asFile.readLines().filter { it.isNotBlank() }
            val content = buildString {
                appendLine("""<!doctype html><html lang="zh-CN"><meta charset="utf-8">""")
                appendLine("""<meta name="viewport" content="width=device-width, initial-scale=1">""")
                appendLine("<title>${escape(lines.first())}</title>")
                appendLine("""<style>body{font:16px/1.8 system-ui,sans-serif;background:#fafafa;color:#19191b;margin:0}main{max-width:42rem;margin:auto;padding:3rem 1.3rem 5rem}h1{font-size:1.8rem}h2{margin-top:2rem;font-size:1.2rem}p{overflow-wrap:anywhere}aside{border:1px solid;padding:.8rem;border-radius:12px} @media(prefers-color-scheme:dark){body{background:#121212;color:#eee}}</style><main>""")
                if (preview) appendLine("<aside>内部预览 · 运营资料未填写，请勿发布</aside>")
                lines.forEachIndexed { index, line ->
                    val tag = if (index == 0) "h1" else if (line.startsWith("## ")) "h2" else "p"
                    val value = line.removePrefix("## ")
                        .replace("{{operatorName}}", operatorName.ifBlank { "待确认（预览）" })
                        .replace("{{contactEmail}}", contactEmail.ifBlank { "公开邮箱待确认（预览）" })
                    appendLine("<$tag>${escape(value)}</$tag>")
                }
                appendLine("</main></html>")
            }
            directory.resolve("$slug.html").writeText(content)
        }
    }
}

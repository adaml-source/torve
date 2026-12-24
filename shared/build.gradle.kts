import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    id("com.android.kotlin.multiplatform.library")
    alias(libs.plugins.sqldelight)
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        FileInputStream(file).use(::load)
    }
}

fun readTmdbApiKey(): String = sequenceOf(
    providers.gradleProperty("TMDB_API_KEY").orNull,
    providers.environmentVariable("TMDB_API_KEY").orNull,
    localProperties.getProperty("TMDB_API_KEY"),
).mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.firstOrNull().orEmpty()

val androidTmdbApiKey = providers.provider { readTmdbApiKey() }
tasks.register("verifyAndroidReleaseTmdbMetadata") {
    group = "verification"
    doLast {
        check(androidTmdbApiKey.get().isNotBlank()) {
            "Android releases require the existing TMDB_API_KEY. Configure it through " +
                "the release environment or this worktree's untracked local.properties."
        }
    }
}

fun escapeForBuildConfig(value: String): String {
    return value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
}

val generatedAndroidTmdbApiKeyDir = layout.buildDirectory.dir("generated/torve/tmdb/androidMain/kotlin")
val generateAndroidTmdbApiKey by tasks.registering {
    val apiKey = androidTmdbApiKey
    inputs.property("tmdbApiKey", apiKey)
    outputs.dir(generatedAndroidTmdbApiKeyDir)
    doLast {
        val file = generatedAndroidTmdbApiKeyDir.get()
            .file("com/torve/data/metadata/TmdbGeneratedApiKey.android.kt")
            .asFile
        file.parentFile.mkdirs()
        file.writeText(
            """
            package com.torve.data.metadata

            internal const val ANDROID_TMDB_API_KEY: String = "${escapeForBuildConfig(apiKey.get())}"
            """.trimIndent() + "\n",
        )
    }
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
        freeCompilerArgs.add("-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi")
        freeCompilerArgs.add("-opt-in=kotlinx.coroutines.FlowPreview")
    }

    android {
        namespace = "com.torve.shared"
        compileSdk = 36
        minSdk = 24
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    jvm("desktop") {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    listOf(
        iosArm64(),
        iosSimulatorArm64(),
        tvosArm64(),
        tvosSimulatorArm64(),
    ).forEach {
        it.binaries.framework {
            baseName = "shared"
            isStatic = true
            export(libs.koin.core)
        }
    }

    applyDefaultHierarchyTemplate()

    sourceSets {
        commonMain.dependencies {
            // Ktor
            implementation(libs.ktor.core)
            implementation(libs.ktor.content.negotiation)
            implementation(libs.ktor.serialization.json)
            implementation(libs.ktor.logging)

            // SQLDelight
            implementation(libs.sqldelight.runtime)
            implementation(libs.sqldelight.coroutines)

            // KotlinX
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)

            // Koin
            api(libs.koin.core)
        }

        // Native provider clients are shared by Android and desktop only.
        androidMain {
            kotlin.srcDir("src/fullProvidersMain/kotlin")
            kotlin.srcDir(generateAndroidTmdbApiKey)
            dependencies {
                implementation(libs.ktor.okhttp)
                implementation(libs.sqldelight.android)
                implementation(libs.androidx.sqlite.framework)
                implementation(libs.kotlinx.coroutines.android)
                implementation(libs.qrcode.kotlin)
            }
        }

        val desktopMain by getting {
            kotlin.srcDir("src/fullProvidersMain/kotlin")
            dependencies {
                implementation(libs.ktor.cio)
                implementation(libs.sqldelight.sqlite)
                implementation(libs.kotlinx.coroutines.swing)
                implementation(libs.qrcode.kotlin)
            }
        }

        val appleMain by getting {
            kotlin.srcDir("src/iosMain/kotlin")
            dependencies {
                implementation(libs.ktor.darwin)
                implementation(libs.sqldelight.native)
            }
        }
        iosMain { kotlin.setSrcDirs(emptyList<String>()) }

        val desktopTest by getting {
            kotlin.srcDir("src/fullProvidersTest/kotlin")
            dependencies {
                implementation(libs.kotlin.test)
                implementation(libs.kotlinx.coroutines.test)
            }
        }

        matching { it.name == "androidUnitTest" || it.name == "androidHostTest" }.configureEach {
            kotlin.srcDir("src/fullProvidersTest/kotlin")
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.mock)
        }
    }
}

sqldelight {
    databases {
        create("TorveDatabase") {
            packageName.set("com.torve.db")
        }
    }
}

object EpgStreamingGuard {
    private const val common = "src/commonMain/kotlin/com/torve/data/channels"
    private const val android = "src/androidMain/kotlin/com/torve/data/channels"
    private const val repository = "$common/ChannelRepositoryImpl.kt"
    private val targets = listOf(
        repository,
        "$android/GzipSupport.android.kt",
        "$android/EpgParserDb.android.kt",
        "$common/EpgParser.kt",
        "$common/EpgParserDbStreaming.kt",
    )
    private val forbidden = Regex(
        """\b(?:(?:toInputStream|bodyAsText|bodyAsBytes|readBytes|readAllBytes|readText)\s*\(|body\s*<\s*(?:ByteArray|String)\s*>|ByteArrayOutputStream\b)""",
    )

    fun inspect(read: (String) -> String?): Int {
        check(targets.isNotEmpty()) { "No EPG streaming targets configured" }
        var inspected = 0
        val problems = mutableListOf<String>()
        for (path in targets) {
            val source = read(path)
            if (source.isNullOrBlank()) {
                problems += "$path missing or empty"
                continue
            }
            // The repository also reads M3U playlists. Only the guide refresh,
            // fetch and staging section belongs to the XMLTV buffering policy.
            val guide = if (path == repository) {
                val start = source.indexOf("fun refreshEpgForPlaylist(")
                val end = source.indexOf("fun redactEpgEndpoint(", start)
                val fetch = source.indexOf("fun fetchAndStageEpg(", start)
                if (start < 0 || fetch <= start || end <= fetch) {
                    problems += "$path missing EPG section"
                    continue
                }
                source.substring(start, end)
            } else source
            inspected++
            forbidden.find(guide)?.let { problems += "$path forbidden buffering API: ${it.value}" }
        }
        check(problems.isEmpty()) {
            "EPG streaming safety inspected $inspected/${targets.size} files\n" + problems.joinToString("\n")
        }
        return inspected
    }

    fun verifyFixtures() {
        val guide = "fun refreshEpgForPlaylist() {}\nfun fetchAndStageEpg() { %s }\nfun redactEpgEndpoint() {}"
        val valid = targets.associateWith { "fun parse() = input.read(chunk)" }.toMutableMap()
        valid[repository] = "fun readM3uResponseAsText() = body<String>()\n" + guide.format("stream()")
        check(inspect(valid::get) == 5)
        fun expectFailure(reason: String, read: (String) -> String?) {
            val failure = runCatching { inspect(read) }.exceptionOrNull()
            check(failure is IllegalStateException && failure.message.orEmpty().contains(reason)) {
                "Expected EPG streaming guard to reject $reason"
            }
        }
        expectFailure("missing or empty") { null }
        expectFailure("missing EPG section") { "fun parse() {}" }
        for (path in targets) {
            expectFailure("$path missing or empty") { if (it == path) null else valid[it] }
            expectFailure("$path forbidden") {
                when (it) {
                    repository -> if (path == repository) guide.format("response.body < String >()") else valid[it]
                    path -> "fun parse() = input.readBytes ()"
                    else -> valid[it]
                }
            }
        }
    }
}

tasks.register("checkEpgStreamingSafety") {
    group = "verification"
    description = "Check EPG streaming paths and verify the guard rejects missing or buffered inputs."
    val sharedRoot = layout.projectDirectory.asFile
    doLast {
        EpgStreamingGuard.verifyFixtures()
        val inspected = EpgStreamingGuard.inspect { path ->
            sharedRoot.resolve(path).takeIf { it.isFile }?.readText()
        }
        logger.lifecycle("EPG streaming safety inspected $inspected production files")
    }
}

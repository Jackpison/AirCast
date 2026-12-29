// AirCast for Windows, macOS, Linux, the Steam Deck and the Raspberry Pi. It shares its protocols with the TV app.
plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

val os = System.getProperty("os.name").lowercase()
val arm = System.getProperty("os.arch") in setOf("aarch64", "arm64")
// Libraries with native code come in one package per system: only this computer's is needed.
val lwjglNatives = "natives-" + when { "win" in os && "darwin" !in os -> "windows"; "mac" in os -> "macos"; else -> "linux" } + if (arm) "-arm64" else ""
val ffmpegNatives = when { "win" in os && "darwin" !in os -> "windows"; "mac" in os -> "macosx"; else -> "linux" } + if (arm) "-arm64" else "-x86_64"

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":core"))
    implementation("org.json:json:20240303")
    implementation(platform("org.lwjgl:lwjgl-bom:3.3.6"))
    for (part in listOf("lwjgl", "lwjgl-glfw", "lwjgl-opengl", "lwjgl-openal")) {
        implementation("org.lwjgl:$part")
        runtimeOnly("org.lwjgl:$part::$lwjglNatives")
    }
    for ((name, version) in mapOf("javacpp" to "1.5.12", "ffmpeg" to "7.1.1-1.5.12")) {
        implementation("org.bytedeco:$name:$version")
        runtimeOnly("org.bytedeco:$name:$version:$ffmpegNatives")
    }
    testImplementation("junit:junit:4.13.2")
}

// The AirPlay library, built by scripts/build-native.sh.
val native = rootProject.layout.buildDirectory.dir("native")

application {
    mainClass = "com.aircast.desktop.MainKt"
    applicationDefaultJvmArgs = listOf("-Djava.awt.headless=true") + if ("mac" in os) listOf("-XstartOnFirstThread") else emptyList()
}
tasks.processResources {
    from(native) { include("*aircast.*"); into("native") }
    from(rootProject.file("app/src/main/assets/fonts"))
    val version = Regex("versionName = \"(.*)\"").find(rootProject.file("app/build.gradle.kts").readText())!!.groupValues[1]
    inputs.property("version", version)
    filesMatching("version.txt") { expand("version" to version) }
}
tasks.test {
    environment("ALSOFT_DRIVERS", "null") // build servers have no speakers
    systemProperty("java.awt.headless", "true")
    systemProperty("screenshots", providers.gradleProperty("screenshots").getOrElse(""))
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}

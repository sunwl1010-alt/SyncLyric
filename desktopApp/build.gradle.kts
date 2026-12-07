import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.kotlinCompose)
    alias(libs.plugins.kotlinSerialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

val isWindowsHost = System.getProperty("os.name").lowercase().contains("win")
val winBleBridgeSourceDir = rootProject.layout.projectDirectory.dir("win-ble-bridge")
val winBleBridgeOutExe = winBleBridgeSourceDir.file("bin/win-ble-bridge.exe")
val generatedAppResourcesDir = layout.buildDirectory.dir("generated-app-resources")

val compileWinBleBridge by tasks.registering(Exec::class) {
    onlyIf { isWindowsHost }
    inputs.dir(winBleBridgeSourceDir.dir("src"))
    inputs.file(winBleBridgeSourceDir.file("build.ps1"))
    outputs.file(winBleBridgeOutExe)
    commandLine(
        "powershell.exe",
        "-NoProfile",
        "-ExecutionPolicy",
        "Bypass",
        "-File",
        winBleBridgeSourceDir.file("build.ps1").asFile.absolutePath
    )
}

val prepareWinBleBridgeResource by tasks.registering(Copy::class) {
    dependsOn(compileWinBleBridge)
    onlyIf { isWindowsHost }
    from(winBleBridgeOutExe)
    into(generatedAppResourcesDir.map { it.dir("windows") })
}

tasks.matching { it.name == "prepareAppResources" || it.name == "test" }.configureEach {
    dependsOn(prepareWinBleBridgeResource)
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.compose.material3:material3:1.9.0-beta03")

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.websockets)

    implementation(libs.jna)
    implementation(libs.jna.platform)
    implementation(libs.zxing.core)
    implementation(libs.jmdns)

    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.core)
    testImplementation(libs.ktor.client.okhttp)
    testImplementation(libs.ktor.client.websockets)
}

val desktopPackageVersion = "1.3.0"

compose.desktop {
    application {
        mainClass = "com.synclyric.desktop.MainKt"
        jvmArgs("-Dfile.encoding=UTF-8")

        buildTypes.release.proguard {
            isEnabled.set(true)
            obfuscate.set(false)
            configurationFiles.from(project.file("compose-desktop.pro"))
        }

        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "SyncLyric"
            packageVersion = desktopPackageVersion
            appResourcesRootDir.set(generatedAppResourcesDir)

            modules(
                "java.sql",
                "java.naming",
                "java.management",
                "java.logging",
                "java.instrument",
                "jdk.unsupported",
                "jdk.crypto.ec"
            )

            windows {
                menu = true
                menuGroup = "SyncLyric"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "8f4b3e2a-9c5d-4a1e-b7d2-3e6f1a0c5d8b"
                iconFile.set(project.file("src/main/resources/app-icon.ico"))
            }
        }
    }
}

val installerDir = rootProject.layout.projectDirectory.dir("installer")
val releaseDistDir = layout.buildDirectory.dir("compose/binaries/main-release/app/SyncLyric")
val releaseSetupExe = layout.buildDirectory.file("compose/binaries/main-release/exe/SyncLyric-$desktopPackageVersion-Setup.exe")

val packageReleaseSetupExe by tasks.registering(Exec::class) {
    onlyIf { isWindowsHost }
    dependsOn("createReleaseDistributable")
    inputs.dir(installerDir.dir("src"))
    inputs.file(installerDir.file("build.ps1"))
    inputs.dir(releaseDistDir)
    outputs.file(releaseSetupExe)

    doFirst {
        val customIco = project.file("src/main/resources/app-icon.ico")
        val iconFile = if (customIco.isFile) {
            customIco
        } else {
            layout.buildDirectory.dir("compose/default-resources").get().asFile
                .walkTopDown()
                .firstOrNull { it.isFile && it.name.equals("default-icon-windows.ico", ignoreCase = true) }
        }
        val args = mutableListOf(
            "powershell.exe",
            "-NoProfile",
            "-ExecutionPolicy",
            "Bypass",
            "-File",
            installerDir.file("build.ps1").asFile.absolutePath,
            "-DistDir",
            releaseDistDir.get().asFile.absolutePath,
            "-OutExe",
            releaseSetupExe.get().asFile.absolutePath,
            "-Version",
            desktopPackageVersion
        )
        if (iconFile != null) {
            args.add("-IconPath")
            args.add(iconFile.absolutePath)
        }
        commandLine(args)
    }
}

val packageReleaseExe by tasks.registering {
    dependsOn(packageReleaseSetupExe)
}

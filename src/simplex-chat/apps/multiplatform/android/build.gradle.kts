@file:Suppress("UnstableApiUsage")

import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.compose")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Keyline release version name; also used for the release APK file names (keyline-<version>-<abi>.apk).
val keylineVersionName = "2.2.43"

android {
    compileSdk = 36

    defaultConfig {
        applicationId = "chat.simplex.app"
        namespace = "chat.simplex.app"
        minSdk = 26
        targetSdk = 36
        // !!!
        // skip version code after release to F-Droid, as it uses two version codes
        versionCode = (extra["android.version_code"] as String).toInt()
        versionName = extra["android.version_name"] as String

        testInstrumentationRunner = "android.support.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
        externalNativeBuild {
            cmake {
                cppFlags("")
            }
        }
        manifestPlaceholders["app_name"] = "@string/app_name"
        manifestPlaceholders["provider_authorities"] = "chat.simplex.app.provider"
        manifestPlaceholders["extract_native_libs"] = rootProject.extra["compression.level"] as Int != 0
    }

    // `google` is distributed via Google Play as an app bundle and includes Play Billing.
    // `foss` is distributed via F-Droid and as APKs on GitHub, without Play dependencies.
    flavorDimensions += "store"
    productFlavors {
        create("google") {
            dimension = "store"
            buildConfigField("boolean", "PLAY_STORE", "true")
        }
        create("foss") {
            dimension = "store"
            isDefault = true
            buildConfigField("boolean", "PLAY_STORE", "false")
        }
    }

    // Keyline production release signing. The JKS lives only in keys-local/ at the repository root
    // (gitignored, not published). Without the properties file the pcTest variant is simply unsigned.
    val pcKeyProps = Properties().apply {
        val release = rootProject.file("../../../../keys-local/release-keystore.properties")
        val legacy = rootProject.file("../../../../keys-local/pc-test.properties")
        val f = if (release.exists()) release else legacy
        if (f.exists()) f.inputStream().use { load(it) }
    }
    signingConfigs {
        if (pcKeyProps.getProperty("storeFile") != null) create("pcTest") {
            storeFile = file(pcKeyProps.getProperty("storeFile")); storePassword = pcKeyProps.getProperty("storePassword")
            keyAlias = pcKeyProps.getProperty("keyAlias"); keyPassword = pcKeyProps.getProperty("keyPassword")
        }
    }
    buildTypes {
        create("pcTest") {
            initWith(getByName("release"))
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro", "pc-test-rules.pro")
            manifestPlaceholders["app_name"] = "KeyLine"
            manifestPlaceholders["provider_authorities"] = "tech.keyline.app.provider"
            manifestPlaceholders["extract_native_libs"] = true
            ndk { debugSymbolLevel = "NONE" }
            matchingFallbacks += listOf("release")
            signingConfig = signingConfigs.findByName("pcTest")
        }
        debug {
            applicationIdSuffix = rootProject.extra["application_id.suffix"] as String
            isDebuggable = rootProject.extra["enable_debuggable"] as Boolean
            manifestPlaceholders["app_name"] = rootProject.extra["app.name"] as String
            // Provider can"t be the same for different apps on the same device
            manifestPlaceholders["provider_authorities"] = "chat.simplex.app${rootProject.extra["application_id.suffix"]}.provider"
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    kotlinOptions {
        freeCompilerArgs += "-opt-in=kotlinx.coroutines.DelicateCoroutinesApi"
        freeCompilerArgs += "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi"
        freeCompilerArgs += "-opt-in=androidx.compose.ui.text.ExperimentalTextApi"
        freeCompilerArgs += "-opt-in=androidx.compose.material.ExperimentalMaterialApi"
        freeCompilerArgs += "-opt-in=com.google.accompanist.insets.ExperimentalAnimatedInsets"
        freeCompilerArgs += "-opt-in=com.google.accompanist.permissions.ExperimentalPermissionsApi"
        freeCompilerArgs += "-opt-in=kotlinx.serialization.InternalSerializationApi"
        freeCompilerArgs += "-opt-in=kotlinx.serialization.ExperimentalSerializationApi"
    }
    externalNativeBuild {
        cmake {
            path(File("../common/src/commonMain/cpp/android/CMakeLists.txt"))
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
        }
    }
    buildFeatures {
        buildConfig = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // 2.2.12: the unit-test JVM ran out of memory (default 512m) with the new render tests
        unitTests.all { it.maxHeapSize = "2g" }
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF" // Private Calling: bcprov + jspecify duplicate
        }
        jniLibs.useLegacyPackaging = rootProject.extra["compression.level"] as Int != 0
    }
    android.sourceSets["main"].assets.setSrcDirs(listOf("../common/src/commonMain/resources/assets"))
    val isRelease = gradle.startParameter.taskNames.find { it.lowercase().contains("release") } != null
    val isBundle = gradle.startParameter.taskNames.find { it.lowercase().contains("bundle") } != null
    // Comma separated list of languages that will be included in the apk
    android.defaultConfig.resourceConfigurations += listOf(
        "en",
        "ar",
        "bg",
        "ca",
        "cs",
        "de",
        "es",
        "fa",
        "fi",
        "fr",
        "hu",
        "in",
        "it",
        "iw",
        "ja",
        "lt",
        "nl",
        "pl",
        "pt-rBR",
        "ro",
        "ru",
        "th",
        "tr",
        "uk",
        "vi",
        "zh-rCN"
    )
    ndkVersion = "23.1.7779620"
    // TESTONLY: -PkeylineAbi=x86_64 builds an emulator APK. Default remains arm64/armeabi-v7a phone ABIs.
    val testAbi = (project.findProperty("keylineAbi") as String?)
    if (isBundle) {
        if (testAbi != null) defaultConfig.ndk.abiFilters(testAbi)
        else defaultConfig.ndk.abiFilters("arm64-v8a", "armeabi-v7a")
    } else {
        splits {
            abi {
                isEnable = true
                reset()
                if (testAbi != null) {
                    include(testAbi)
                    isUniversalApk = false
                } else if (isRelease) {
                    include("arm64-v8a", "armeabi-v7a")
                } else {
                    include("arm64-v8a", "armeabi-v7a")
                    // KeyLine: -PkeylineUniversal=true also writes a universal APK (both ABIs) for sideload users.
                    isUniversalApk = (project.findProperty("keylineUniversal") as String?) == "true"
                }
            }
        }
        // The universal APK carries only the phone ABIs KeyLine ships a chat core for (no partial x86 / x86_64 libs).
        if ((project.findProperty("keylineUniversal") as String?) == "true") {
            packaging { jniLibs { excludes += listOf("lib/x86/**", "lib/x86_64/**") } }
        }
    }
}

// pcTest is the Keyline production customer variant: package tech.keyline.app, compressed native libs.
androidComponents {
    onVariants(selector().withBuildType("pcTest")) { v ->
        v.applicationId.set("tech.keyline.app")
        v.packaging.jniLibs.useLegacyPackaging.set(true)
    }
    // Keyline 2.0 was developed as 1.1.0 (usernames removed, one-time invites, no upstream preset chat); versionName "2.0", versionCode 421 (420 may already be installed from a test build, so 2.0 must be above it; 419 was the vc419 2.0 candidates; 418 was the last "1.1.0" build: Get connected paid links ON + Legal 14.1 per-link labels; 417 added the Faster-call/Tor fix for video + swipe2; 416 was the first 1.1.0 build with PC-58/75/78/80/62/82 + Legal 14.1 was 416; the first 1.1.0 merge build was 415; 1.0.5-test was 414, 1.0.4-test was 413, 1.0.3-test was 412, 1.0.2 was 411, 1.0.1-test was 410, 1.0 was 409, 1.3.8 was 408, 1.3.7 was 407, 1.3.6 was 406, 1.3.5 was 405, 1.3.4 was 404, 1.3.3 was 403, 1.3.2 was 402, 1.3.1 was 401, 1.3 was 400) (the earlier 1.0-1.2 public APKs shipped as 399);
    // the SimpleX core version is shown in-app as "core x.y.z"
    // Keyline 2.0 (27 Nov 2026: the next public release is versionName "2.0"): versionCode 421, so it updates over any
    // 420 test build already installed (and stays distinguishable from the 418 "1.1.0" test APKs).
    // KeyLine 2.0.1: versionCode 422, installs over the 2.0 test build (421); fix-only (engine start after the 1.x consent sheet).
    // KeyLine 2.2: versionCode 425. (2.1 = 424; 423 was reserved for 2.0.2.)
    // KeyLine 2.2.1 (test): versionCode 426. One gate for one-time invites + phantom-invite cleanup, Time format setting.
    // KeyLine 2.2.2 (test): versionCode 427. Hide "Connected" under an established contact (chat header and contact info).
    // KeyLine 2.2.3 (test): versionCode 428. Full-screen image zoom and pan fixed (stays inside the picture, centered, no jump to the previous picture).
    // KeyLine 2.2.4 (test): versionCode 429. Call-screen declutter with VPN badge (Mic/Speaker/Video kept), Social tab, pending-invite badge fix, plus-as-attach, contact info.
    // KeyLine 2.2.4 release shipped as versionCode 430.
    // KeyLine 2.2.5 (test): versionCode 431. View-once send/hide fixes, Block copy, call mirror, IP-visible amber, More tab Mesh + invites.
    // KeyLine 2.2.6 (test): versionCode 432. Contacts A-Z, scan fixes, Settings regroup + Check for updates, relay toggle, Mesh/Gear, contact media + starred from the database.
    // KeyLine 2.2.6 release: versionCode 433 (432 was the 2.2.6 test build). Adds the app version under the username.
    // KeyLine 2.2.8: versionCode 437 (435 and 436 were used by test builds, so 2.2.7 could not install over them). Same code as 2.2.7 (chat core 7.1.6, simplexmq 7.1.1.1); only versionCode and versionName changed.
    // KeyLine 2.2.10: versionCode 439. Call speaker button fix only. Same chat core (7.1.6).
    // Test build 2.2.10-speed1 (speed-test-2210): also versionCode 439, so it installs over 2.2.9 (438) and the 2.2.10 speaker build (439). Next release must be 440 or higher.
    // KeyLine 2.2.10 release candidate: versionCode 440, above every vc439 test build (speaker, speed1, combined).
    // KeyLine 2.2.12: versionCode 442 was the first test build; 443 was the second test build; 446 was the build on test phones; 447 updates over it (background delivery back to upstream timing); 2.2.13 (448): TCP keepalive back to upstream 30 s; 2.2.14 (449): every message alerts, count in the notification.
    onVariants(selector().all()) { v -> v.outputs.forEach { it.versionName.set(keylineVersionName); it.versionCode.set(478) } }
}

// The graph is checked rather than the requested task, because every aggregate task
// (assemble, assembleRelease, build, bundle, ...) packages these variants too.
val projectPath = project.path
val apkTasks = setOf("packageFossDebug", "packageGoogleDebug", "packageFossRelease", "packageGoogleRelease")
val apkTaskPaths = apkTasks.map { "$projectPath:$it" }.toSet()
val bundleTaskPaths = apkTaskPaths.map { it + "Bundle" }.toSet()
gradle.taskGraph.whenReady {
    if (hasTask("$projectPath:packageGoogleRelease")) {
        throw GradleException("A release apk must not include Play Billing, use assembleFossRelease or bundleGoogleRelease")
    }
    if (hasTask("$projectPath:packageFossReleaseBundle")) {
        throw GradleException("An app bundle must include Play Billing, use bundleGoogleRelease or assembleFossRelease")
    }
    // `isBundle` above is derived from the whole invocation, so a bundle in it disables abi splits
    if (apkTaskPaths.any { hasTask(it) } && bundleTaskPaths.any { hasTask(it) }) {
        throw GradleException("Build the apks and the bundle in separate invocations, the bundle disables abi splits")
    }
}

dependencies {
    implementation(project(":common"))
    implementation(project(":pc-android")) // Private Calling M3
    "googleImplementation"("com.android.billingclient:billing:9.1.0")
    implementation("androidx.core:core-ktx:1.13.1")
    //implementation("androidx.compose.ui:ui:${rootProject.extra["compose.version"] as String}")
    //implementation("androidx.compose.material:material:$compose_version")
    //implementation("androidx.compose.ui:ui-tooling-preview:$compose_version")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-process:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")
    val workVersion = "2.9.1"
    implementation("androidx.work:work-runtime-ktx:$workVersion")
    implementation("androidx.work:work-multiprocess:$workVersion")

    implementation("com.jakewharton:process-phoenix:3.0.0")

    //Camera Permission
    implementation("com.google.accompanist:accompanist-permissions:0.34.0")

    //implementation("androidx.compose.material:material-icons-extended:$compose_version")
    //implementation("androidx.compose.ui:ui-util:$compose_version")

    testImplementation("junit:junit:4.13.2")
    // Keyline brand guard: real chat-core fixtures decoded with the app model under Robolectric (KeylineCoreFreshProfileTest)
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("com.google.android.exoplayer:exoplayer:2.19.1") // 2.2.10 video viewer test: same version as :common
    testImplementation("fr.acinq.secp256k1:secp256k1-kmp-jni-jvm:0.19.0") // 1.0.2 connect-path test: host JNI for the username directory
    testImplementation("androidx.test:core:1.6.1")
    // 2.2.41 sound picker tests: click Play / Stop in the pickers (test only, not in the app)
    testImplementation("androidx.compose.ui:ui-test-junit4:1.8.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.8.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    //androidTestImplementation("androidx.compose.ui:ui-test-junit4:$compose_version")
    debugImplementation("androidx.compose.ui:ui-tooling:1.6.4")
}

tasks {
    val compressApk by creating {
        doLast {
            val javaHome = System.getProperties()["java.home"] ?: org.gradle.internal.jvm.Jvm.current().javaHome
            val sdkDir = android.sdkDirectory.absolutePath
            // A single invocation can package more than one variant, for example assembleDebug
            gradle.taskGraph.allTasks.filter { it.path in apkTaskPaths }.forEach { packageTask ->
                val variant = packageTask.name.removePrefix("package")
                val buildType: String = if (variant.endsWith("Release")) "release" else "debug"
                val keyAlias: String
                val keyPassword: String
                val storeFile: String
                val storePassword: String
                if (project.properties["android.injected.signing.key.alias"] != null) {
                    keyAlias = project.properties["android.injected.signing.key.alias"] as String
                    keyPassword = project.properties["android.injected.signing.key.password"] as String
                    storeFile = project.properties["android.injected.signing.store.file"] as String
                    storePassword = project.properties["android.injected.signing.store.password"] as String
                } else {
                    try {
                        val gradleConfig = android.signingConfigs.getByName(buildType)
                        keyAlias = gradleConfig.keyAlias!!
                        keyPassword = gradleConfig.keyPassword!!
                        storeFile = gradleConfig.storeFile!!.absolutePath
                        storePassword = gradleConfig.storePassword!!
                    } catch (e: UnknownDomainObjectException) {
                        // There is no signing config for current build type, can"t sign the apk
                        println("No signing configs for this build type: $buildType")
                        return@forEach
                    }
                }
                val outputDir = packageTask.outputs.files.files.last()
                exec {
                    workingDir("../../scripts/android")
                    environment = mapOf(
                      "JAVA_HOME" to "$javaHome",
                      "PATH" to "${System.getenv("PATH")}:$javaHome/bin"
                    )
                    commandLine = listOf(
                        "./compress-and-sign-apk.sh",
                        "${rootProject.extra["compression.level"]}",
                        "$outputDir",
                        sdkDir,
                        storeFile,
                        storePassword,
                        keyAlias,
                        keyPassword
                    )
                }

                if (project.properties["android.injected.signing.key.alias"] != null && buildType == "release") {
                    val flavor = variant.removeSuffix("Release").lowercase()
                    mapOf("arm64-v8a" to "simplex.apk", "armeabi-v7a" to "simplex-armv7a.apk").forEach { (abi, name) ->
                        if (!File(outputDir, "android-$flavor-$abi-release.apk").renameTo(File(outputDir, name))) {
                            logger.warn("No $abi apk to rename to $name")
                        }
                    }
                }
            }
            // View all gradle properties set
            // project.properties.each { k, v -> println "$k -> $v" }
        }
    }

    // Don"t do anything if no compression is needed
    if (rootProject.extra["compression.level"] as Int != 0) {
        whenTaskAdded {
            if (name in apkTasks) {
                finalizedBy(compressApk)
            }
        }
    }
}

// Keyline brand guard (1.3.6): the customer build fails if the upstream brand is user-visible anywhere outside
// Settings → Legal. Sources are checked before every build; the fossPcTest APK is checked right after it is packaged,
// together with the fresh-profile / shared-link tests that run the real chat-core output through the app model.
val keylineBrandScript = rootProject.file("../../../../scripts/check-keyline-no-upstream-brand.py")
val keylineBrandSourceGuard by tasks.registering(Exec::class) {
    group = "verification"
    description = "Fails if customer sources show the upstream brand (scripts/check-keyline-no-upstream-brand.py --sources)"
    onlyIf { keylineBrandScript.exists() }
    commandLine("python3", keylineBrandScript.absolutePath, "--sources")
}
val keylineBrandApkGuard by tasks.registering(Exec::class) {
    group = "verification"
    description = "Fails if the built fossPcTest APK shows the upstream brand"
    onlyIf { keylineBrandScript.exists() }
    val apkDir = layout.buildDirectory.dir("outputs/apk/foss/pcTest")
    doFirst {
        val apks = apkDir.get().asFile.walkTopDown().filter { it.extension == "apk" }.toList()
        if (apks.isEmpty()) throw GradleException("keylineBrandApkGuard: no fossPcTest APK found in ${apkDir.get().asFile}")
        commandLine(listOf("python3", keylineBrandScript.absolutePath) + apks.flatMap { listOf("--apk", it.absolutePath) })
    }
}
// Keyline 1.3.8: the same rule for images (logos, wordmarks, app and notification icons), compared by content against
// the upstream brand images (scripts/check-keyline-brand-images.py, perceptual hash + SHA-256).
val keylineBrandImageScript = rootProject.file("../../../../scripts/check-keyline-brand-images.py")
val keylineBrandImageSourceGuard by tasks.registering(Exec::class) {
    group = "verification"
    description = "Fails if customer resources still contain an upstream brand image"
    onlyIf { keylineBrandImageScript.exists() }
    commandLine("python3", keylineBrandImageScript.absolutePath, "--sources")
}
val keylineBrandImageApkGuard by tasks.registering(Exec::class) {
    group = "verification"
    description = "Fails if the built fossPcTest APK contains an upstream brand image"
    onlyIf { keylineBrandImageScript.exists() }
    val apkDir = layout.buildDirectory.dir("outputs/apk/foss/pcTest")
    doFirst {
        val apks = apkDir.get().asFile.walkTopDown().filter { it.extension == "apk" }.toList()
        if (apks.isEmpty()) throw GradleException("keylineBrandImageApkGuard: no fossPcTest APK found in ${apkDir.get().asFile}")
        commandLine(listOf("python3", keylineBrandImageScript.absolutePath) + apks.flatMap { listOf("--apk", it.absolutePath) })
    }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(keylineBrandSourceGuard, keylineBrandImageSourceGuard) }
// Keyline 2.0: release file names keyline-2.0-arm64-v8a.apk / keyline-2.0-armeabi-v7a.apk, copied into outputs/apk/keyline
// only after both brand guards pass (the guards keep scanning outputs/apk/foss/pcTest, so nothing is scanned twice).
val keylineReleaseApks by tasks.registering(Copy::class) {
    dependsOn(keylineBrandApkGuard, keylineBrandImageApkGuard)
    from(layout.buildDirectory.dir("outputs/apk/foss/pcTest")) { include("android-foss-*-pcTest.apk") }
    into(layout.buildDirectory.dir("outputs/apk/keyline"))
    rename("android-foss-(.+)-pcTest\\.apk", "keyline-$keylineVersionName-\$1.apk")
}
tasks.matching { it.name == "assembleFossPcTest" }.configureEach {
    dependsOn("testFossPcTestUnitTest")
    finalizedBy(keylineBrandApkGuard, keylineBrandImageApkGuard, keylineReleaseApks)
}

// F-Droid reproducible-builds workaround: assets/dexopt/baseline.prof and
// baseline.profm are often non-deterministic across otherwise identical builds.
// https://f-droid.org/en/docs/Reproducible_Builds/#bug-baselineprof-not-deterministic
tasks.whenTaskAdded {
    if (name.contains("ArtProfile")) {
        enabled = false
    }
}

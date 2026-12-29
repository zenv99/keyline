// pc-android: Private Calling identity + UI module for the SimpleX Android app (M3).
// Built inside the SimpleX Gradle build (settings: project(":pc-android").projectDir = <repo>/pc-android).
// Compiles the pc-identity sources directly (one Kotlin module), so `internal` helpers stay internal.
plugins {
    id("com.android.library")
    kotlin("android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "pc.android"
    compileSdk = 36
    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Paid/affiliate URLs on Get connected. ON (27 Nov 2026: "Yes, turn on Get connected in the
        // next public build"), debug and release. Off only for a build made with -PkeylinePaidLinks=false.
        val paidLinks = project.findProperty("keylinePaidLinks")?.toString() != "false"
        buildConfigField("boolean", "KEYLINE_PAID_LINKS", if (paidLinks) "true" else "false")
        val tgApiId = project.findProperty("keyline.telegramApiId")?.toString()?.toIntOrNull() ?: 0
        val tgApiHash = project.findProperty("keyline.telegramApiHash")?.toString()?.replace("\\", "\\\\")?.replace("\"", "\\\"") ?: ""
        buildConfigField("int", "KEYLINE_TELEGRAM_API_ID", tgApiId.toString())
        buildConfigField("String", "KEYLINE_TELEGRAM_API_HASH", "\"$tgApiHash\"")
    }
    sourceSets["main"].java.srcDirs("src/main/kotlin", "../pc-identity/src/main/kotlin", "src/swipeShared/kotlin")
    // Withdrawn Keyline-sold number plans: test-only, never compiled into the customer APK. See docs/internal/legacy-plans.md.
    // Plus voucher UI (src/plus): kept in the tree, compiled into tests only. Re-enable in the
    // customer APK with -Pkeyline.plus=true and KeylineFeatures.PLUS_ENABLED = true.
    sourceSets["test"].java.srcDirs("src/test/kotlin", "src/plus/kotlin", "src/legacyTelecom/kotlin", "../pc-identity/src/legacy-telecom/kotlin")
    // Phone Link + JMP (src/phonelink), ported from v2.2.6-phonelink-test1 (f5021e3). Compiled into tests only until a
    // release is approved. Add it to the APK with -Pkeyline.phonelink=true.
    val plDemo = project.findProperty("keyline.phonelinkDemo") == "true"
    if (plDemo && (project.findProperty("keyline.phonelink") != "true" || project.findProperty("keyline.versionCode") == null))
        throw GradleException("keyline.phonelinkDemo is for test builds only: also pass -Pkeyline.phonelink=true and -Pkeyline.versionCode")
    if (project.findProperty("keyline.phonelink") == "true") {
        sourceSets["main"].java.srcDirs("src/phonelink/kotlin")
        sourceSets["main"].assets.srcDirs("src/phonelink/assets")   // JMP call page (kl-jmp/), WebView WebRTC
        if (plDemo) sourceSets["main"].java.srcDirs("src/phonelink/demo/kotlin", "src/phonelink/entry-demo/kotlin")
        else sourceSets["main"].java.srcDirs("src/phonelink/entry-on/kotlin")
        if (!plDemo) sourceSets["test"].java.srcDirs("src/phonelink/demo/kotlin")   // demo tests still compile with Phone Link on
    } else { sourceSets["main"].java.srcDirs("src/phonelink/entry-off/kotlin"); sourceSets["test"].java.srcDirs("src/phonelink/kotlin", "src/phonelink/demo/kotlin") }
    // KeyLine Max Compatibility bridges (src/bridges): on by default; disable with -Pkeyline.bridges=false.
    val bridgesEnabled = project.findProperty("keyline.bridges")?.toString() != "false"
    val waAarFile = file("libs/klwhatsapp.aar")
    val waBridgeFlag = project.findProperty("keyline.whatsappBridge")?.toString()
    val whatsappBridgeEnabled = bridgesEnabled && (waBridgeFlag == "true" || (waBridgeFlag != "false" && waAarFile.exists()))
    val sigSoFile = file("src/bridges/signal-on/jniLibs/arm64-v8a/libklsignal.so")
    val sigBridgeFlag = project.findProperty("keyline.signalBridge")?.toString()
    val signalBridgeEnabled = bridgesEnabled && (sigBridgeFlag == "true" || (sigBridgeFlag != "false" && sigSoFile.exists()))
    val tgBridgeFlag = project.findProperty("keyline.telegramBridge")?.toString()
    // Telegram stays off while the TDLib startup leak is unresolved.
    // -Pkeyline.telegramBridge=true alone must not enable it.
    // Local tests may opt in with -Pkeyline.telegramBridgeLocalTest=true.
    val telegramLocalTest = project.findProperty("keyline.telegramBridgeLocalTest")?.toString() == "true"
    val telegramBridgeEnabled = bridgesEnabled && (tgBridgeFlag == "true") && telegramLocalTest
    val metaBridgeEnabled = bridgesEnabled && (project.findProperty("keyline.metaBridge")?.toString() == "true")
    val gmessagesBridgeEnabled = bridgesEnabled && (project.findProperty("keyline.gmessagesBridge")?.toString() == "true")
    val slackBridgeEnabled = bridgesEnabled && (project.findProperty("keyline.slackBridge")?.toString() == "true")
    val meshcoreBridgeEnabled = bridgesEnabled && (project.findProperty("keyline.meshcoreBridge")?.toString() == "true")
    val xBridgeEnabled = bridgesEnabled && (project.findProperty("keyline.xBridge")?.toString() == "true")
    val discordBridgeEnabled = bridgesEnabled && (project.findProperty("keyline.discordBridge")?.toString() == "true")
    val linkedinBridgeEnabled = bridgesEnabled && (project.findProperty("keyline.linkedinBridge")?.toString() == "true")
    if (bridgesEnabled) {
        sourceSets["main"].java.srcDirs(
            "src/bridges/kotlin",
            "src/bridges/entry-on/kotlin",
            if (whatsappBridgeEnabled) "src/bridges/whatsapp-on/kotlin" else "src/bridges/whatsapp-off/kotlin",
            if (signalBridgeEnabled) "src/bridges/signal-on/kotlin" else "src/bridges/signal-off/kotlin",
            if (telegramBridgeEnabled) "src/bridges/telegram-on/kotlin" else "src/bridges/telegram-off/kotlin",
            if (metaBridgeEnabled) "src/bridges/meta-on/kotlin" else "src/bridges/meta-off/kotlin",
            if (gmessagesBridgeEnabled) "src/bridges/gmessages-on/kotlin" else "src/bridges/gmessages-off/kotlin",
            if (slackBridgeEnabled) "src/bridges/slack-on/kotlin" else "src/bridges/slack-off/kotlin",
            if (meshcoreBridgeEnabled) "src/bridges/meshcore-on/kotlin" else "src/bridges/meshcore-off/kotlin",
            if (xBridgeEnabled) "src/bridges/x-on/kotlin" else "src/bridges/x-off/kotlin",
            if (discordBridgeEnabled) "src/bridges/discord-on/kotlin" else "src/bridges/discord-off/kotlin",
            if (linkedinBridgeEnabled) "src/bridges/linkedin-on/kotlin" else "src/bridges/linkedin-off/kotlin",
        )
        if (signalBridgeEnabled) {
            sourceSets["main"].jniLibs.srcDirs("src/bridges/signal-on/jniLibs")
        }
    } else {
        sourceSets["main"].java.srcDirs("src/bridges/entry-off/kotlin")
        sourceSets["test"].java.srcDirs("src/bridges/kotlin", "src/bridges/whatsapp-off/kotlin", "src/bridges/signal-off/kotlin", "src/bridges/telegram-off/kotlin", "src/bridges/meta-off/kotlin", "src/bridges/gmessages-off/kotlin", "src/bridges/slack-off/kotlin", "src/bridges/meshcore-off/kotlin", "src/bridges/x-off/kotlin", "src/bridges/discord-off/kotlin", "src/bridges/linkedin-off/kotlin")
    }
    if (project.findProperty("keyline.plus") == "true") {
        sourceSets["main"].java.srcDirs("src/plus/kotlin")
    }
    sourceSets["androidTest"].java.srcDirs("src/androidTest/kotlin")

    compileOptions { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
    kotlinOptions { jvmTarget = "11" }
    buildFeatures { compose = true; buildConfig = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
    packaging { resources { excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/OSGI-INF/MANIFEST.MF") } }
}

dependencies {
    implementation(project(":pc-bridge-api"))
    val bridgesOn = project.findProperty("keyline.bridges")?.toString() != "false"
    val waAar = file("libs/klwhatsapp.aar")
    val waFlag = project.findProperty("keyline.whatsappBridge")?.toString()
    val whatsappBridgeWanted = bridgesOn && (waFlag == "true" || (waFlag != "false" && waAar.exists()))
    // Each gomobile AAR ships its own jni/arm64-v8a/libgojni.so and the same go.* runtime classes.
    // Packaging more than one of them collides, so any extra Go bridge uses one combined library.
    val extraGoBridge = bridgesOn && (
        project.findProperty("keyline.metaBridge")?.toString() == "true" ||
        project.findProperty("keyline.gmessagesBridge")?.toString() == "true" ||
        project.findProperty("keyline.slackBridge")?.toString() == "true" ||
        project.findProperty("keyline.xBridge")?.toString() == "true" ||
        project.findProperty("keyline.discordBridge")?.toString() == "true" ||
        project.findProperty("keyline.linkedinBridge")?.toString() == "true"
    )
    val combinedAar = file("libs/klbridges.aar")
    if (extraGoBridge) {
        if (!combinedAar.exists()) {
            throw GradleException("libs/klbridges.aar is missing. Build it with scripts/build-all-bridges-aar.sh so WhatsApp and the extra Go bridges share one libgojni.so.")
        }
        implementation(files(combinedAar))
    } else if (whatsappBridgeWanted) {
        implementation(files(waAar))
    }
    val tgAar = file("libs/tdlib.aar")
    val tgFlag = project.findProperty("keyline.telegramBridge")?.toString()
    val tgLocalTest = project.findProperty("keyline.telegramBridgeLocalTest")?.toString() == "true"
    if (bridgesOn && tgFlag == "true" && tgLocalTest) {
        if (tgAar.exists()) implementation(files(tgAar))
        else implementation("io.github.tdlib-android:core:0.1.7")
    }
    // Meta, Google Messages and Slack are inside libs/klbridges.aar when their flags are on.
    // same audited crypto as pc-identity (no new crypto)
    implementation("org.bouncycastle:bcprov-jdk18on:1.87")
    // embedded Tor for private calls: Guardian Project tor-android (C tor 0.4.8 LTS; 0.4.9.x AARs need compileSdk 37, on Maven Central, F-Droid friendly; pulls jtorctl)
    implementation("info.guardianproject:tor-android:0.4.8.19")
    implementation("fr.acinq.secp256k1:secp256k1-kmp-jni-android:0.19.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.zxing:core:3.5.3")                 // QR encode + decode (no Google Play services: F-Droid OK)
    val camerax = "1.4.2"                                           // AOSP CameraX, no ML Kit / GMS
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("androidx.activity:activity-compose:1.9.1")
    // Custom Tabs: open A+ Social in the user's default browser (Vanadium on GrapheneOS).
    implementation("androidx.browser:browser:1.8.0")
    implementation("androidx.compose.ui:ui:1.8.2")
    implementation("androidx.compose.foundation:foundation:1.8.2")
    implementation("androidx.compose.material3:material3:1.3.2")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // Built-in JMP (Phone Link): Smack 4.5.0 (Ignite Realtime, Apache-2.0), TCP + XEP-0198 only. Platform TLS, no crypto of ours.
    // In the APK only with -Pkeyline.phonelink=true; always on the test classpath because src/phonelink compiles into tests.
    // Android: drop xpp3 (the platform has XmlPullParser). Tests on the JVM keep it.
    val smack = "4.5.0"
    if (project.findProperty("keyline.phonelink") == "true") {
        listOf("smack-android", "smack-tcp").forEach { a ->
            implementation("org.igniterealtime.smack:$a:$smack") { exclude(group = "xpp3"); exclude(group = "org.codelibs", module = "xpp3") }
        }
    }
    testImplementation("org.igniterealtime.smack:smack-android:$smack")
    testImplementation("org.igniterealtime.smack:smack-tcp:$smack")
    debugImplementation("androidx.compose.ui:ui-tooling:1.8.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4:1.8.2")
    testImplementation("fr.acinq.secp256k1:secp256k1-kmp-jni-jvm:0.19.0") // host JNI for Robolectric
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.8.2")

    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.8.2")
}

listOf("debugUnitTestRuntimeClasspath", "releaseUnitTestRuntimeClasspath").forEach { c ->
    configurations.matching { it.name == c }.configureEach { attributes { attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 21) } }
}


// Fails the unit-test run if customer-visible strings contain banned Plus / price / SimpleX-menu phrases.
tasks.register<Exec>("checkKeylineCustomerStrings") {
    workingDir = rootProject.projectDir // apps/multiplatform
    commandLine("python3", file("../scripts/check-keyline-customer-strings.py").absolutePath, "--skip-apk")
}
tasks.matching { it.name.startsWith("test") }.configureEach { dependsOn("checkKeylineCustomerStrings") }

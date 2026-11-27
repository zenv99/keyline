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
    }
    sourceSets["main"].java.srcDirs("src/main/kotlin", "../pc-identity/src/main/kotlin")
    // Withdrawn Keyline-sold number plans: test-only, never compiled into the customer APK. See docs/internal/legacy-plans.md.
    // Plus voucher UI (src/plus): kept in the tree, compiled into tests only. Re-enable in the
    // customer APK with -Pkeyline.plus=true and KeylineFeatures.PLUS_ENABLED = true.
    sourceSets["test"].java.srcDirs("src/test/kotlin", "src/plus/kotlin", "src/legacyTelecom/kotlin", "../pc-identity/src/legacy-telecom/kotlin")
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
    implementation("androidx.work:work-runtime-ktx:2.9.1")          // used only to cancel leftover heartbeat work from older builds

    implementation("androidx.activity:activity-compose:1.9.1")
    implementation("androidx.compose.ui:ui:1.8.2")
    implementation("androidx.compose.foundation:foundation:1.8.2")
    implementation("androidx.compose.material3:material3:1.3.2")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    debugImplementation("androidx.compose.ui:ui-tooling:1.8.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4:1.8.2")
    testImplementation("fr.acinq.secp256k1:secp256k1-kmp-jni-jvm:0.19.0") // host JNI for Robolectric
    testImplementation("androidx.work:work-testing:2.9.1")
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

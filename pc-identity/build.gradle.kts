plugins { kotlin("jvm") version "2.1.20" }

group = "pc.identity"
version = "0.1.0-m2"

// Pure-JVM library so it drops into the SimpleX Android app (jvmTarget 11, like SimpleX).
kotlin { jvmToolchain(21); compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) } }
java { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }

// Named carrier adapters: built and tested here, never compiled into the customer app (pc-android uses src/main only).
sourceSets.main { kotlin.srcDir("src/carrier-adapters/kotlin") }
// Withdrawn first-party number plans: tests only, never part of pc-android's main (customer APK).
sourceSets.test { kotlin.srcDir("src/legacy-telecom/kotlin") }

dependencies {
    // Audited/established crypto only. No new crypto in this module.
    implementation("org.bouncycastle:bcprov-jdk18on:1.87")          // Ed25519 (RFC 8032), SHA-256, Argon2id
    // libsecp256k1 (bitcoin-core) BIP-340 Schnorr via ACINQ secp256k1-kmp. API jar targets JVM 8.
    // Native lib: on Android add fr.acinq.secp256k1:secp256k1-kmp-jni-android; on the box tests use the Linux JNI jar.
    implementation("fr.acinq.secp256k1:secp256k1-kmp-jni-common:0.19.0")
    testRuntimeOnly("fr.acinq.secp256k1:secp256k1-kmp-jni-jvm:0.19.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3") // same version as SimpleX common; parsing only, no plugin
    implementation("com.squareup.okhttp3:okhttp:4.12.0")                 // WebSocket client for Nostr relays (same version SimpleX desktop uses); works on JVM + Android
    testImplementation(kotlin("test"))
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.4")
}
tasks.test { useJUnitPlatform(); System.getenv("PC_RELAY_URL")?.let { environment("PC_RELAY_URL", it) }; System.getenv("PC_ONION_RELAY_URL")?.let { environment("PC_ONION_RELAY_URL", it) }; System.getenv("PC_SOCKS_PORT")?.let { environment("PC_SOCKS_PORT", it) }; System.getenv("PC_RELAY_URL_B")?.let { environment("PC_RELAY_URL_B", it) }; listOf("PC_TOR_CONTROL", "PC_TOR_COOKIE", "PC_PROFILE_FILE", "PC_RESULTS_DIR", "PC_VOICE_SECONDS", "PC_VOICE_PROFILES", "PC_PUBLIC_TOR", "PC_TOR_CONTROL_B", "PC_TOR_COOKIE_B", "PC_COLD_N", "PC_WARM_N", "PC_CALLS_N").forEach { k -> System.getenv(k)?.let { environment(k, it) } }; testLogging { events("failed"); showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }

// Tests run on JDK 21; the JNI jar for the box is published for JVM 21. Library bytecode stays at 11.
listOf("testRuntimeClasspath", "testCompileClasspath").forEach { c ->
    configurations.named(c) { attributes { attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 21) } }
}
tasks.named<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>("compileTestKotlin") { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21) } }
tasks.named<JavaCompile>("compileTestJava") { sourceCompatibility = "21"; targetCompatibility = "21" }

// Local licensing CLI (scripts/mint-key.sh). Separate source set so the mint tool never ships in the app.
val cli by sourceSets.creating { compileClasspath += sourceSets.main.get().output + configurations.runtimeClasspath.get(); runtimeClasspath += output + compileClasspath }
val cliJar = tasks.register<Jar>("cliJar") { archiveBaseName.set("pc-license-cli"); from(cli.output) }
tasks.register<Sync>("licenseCli") {
    from(tasks.jar); from(configurations.runtimeClasspath); from(cliJar)
    into(layout.buildDirectory.dir("license-cli/lib"))
}

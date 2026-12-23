plugins {
    kotlin("jvm") version "2.0.21"
    kotlin("plugin.serialization") version "2.0.21"
    application
}

val buildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0
version = "0.1.$buildNumber"

/** Code shared with the Android app is compiled from where it lives, so both apps always match. */
val shared = "../app/src/main/java"

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    sourceSets["main"].kotlin.apply {
        srcDir(shared)
        include(
            "androidx/**",
            "com/redonecollective/sitr/linux/**",
            "com/redonecollective/sitr/domain/**",
            "com/redonecollective/sitr/data/DeviceStore.kt",
            "com/redonecollective/sitr/data/ProjectStore.kt",
            "com/redonecollective/sitr/data/SdrSource.kt",
            "com/redonecollective/sitr/data/RtlTcpClient.kt",
            "com/redonecollective/sitr/data/SdrLocator.kt",
        )
    }
    // The file that moves between the two apps is tested in both builds.
    sourceSets["test"].kotlin.apply {
        srcDir("../app/src/test/java")
        include("com/redonecollective/sitr/linux/**", "com/redonecollective/sitr/domain/project/**")
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}

application {
    applicationName = "sitr"
    mainClass.set("com.redonecollective.sitr.linux.MainKt")
}

tasks.processResources {
    from("../app/src/main/assets/lookups/radiodb.bin") { into("lookups") }
    from("../app/src/main/res/font") { into("web/fonts") }
    from("../app/src/main/res/mipmap-xxxhdpi/ic_launcher.png") { into("web") }
    val v = version.toString()
    inputs.property("version", v)
    filesMatching("version.txt") { expand("version" to v) }
}

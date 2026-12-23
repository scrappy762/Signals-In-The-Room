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
            "com/redonecollective/sitr/data/SdrSource.kt",
            "com/redonecollective/sitr/data/RtlTcpClient.kt",
            "com/redonecollective/sitr/data/SdrLocator.kt",
        )
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

/**
 * The language model's own process. The library is built with a newer Kotlin than this project, so only this Java
 * part is compiled against it, and the app starts it as a separate program.
 */
val model: SourceSet by sourceSets.creating

tasks.named<JavaCompile>("compileModelJava") {
    options.release.set(21)
}

dependencies {
    "modelImplementation"("com.google.ai.edge.litertlm:litertlm-jvm:0.16.1")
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

// Kept apart from the app's own libraries, which are different versions.
val modelJar by tasks.registering(Jar::class) {
    archiveBaseName.set("sitr-model")
    from(model.output)
}

/** The library without its copies for other systems, which are two thirds of it. */
val modelEngine by tasks.registering(Jar::class) {
    archiveBaseName.set("litertlm")
    val arch = if (System.getProperty("os.arch") == "aarch64") "linux-aarch64" else "linux-x86_64"
    from({ model.runtimeClasspath.filter { it.name.startsWith("litertlm-jvm") }.map { zipTree(it) } })
    exclude { "/jni/" in it.path && "/jni/$arch" !in it.path }
    exclude("META-INF/MANIFEST.MF")
}

val modelLib by tasks.registering(Sync::class) {
    from(modelJar, modelEngine, model.runtimeClasspath.filter { it.extension == "jar" && !it.name.startsWith("litertlm-jvm") })
    into(layout.buildDirectory.dir("model"))
}

distributions.main { contents { from(modelLib) { into("model") } } }

tasks.test { systemProperty("sitr.model.lib", layout.buildDirectory.dir("model").get().asFile.path) }

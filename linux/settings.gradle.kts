// A separate build on purpose: it needs no Android SDK. Run it with `./gradlew -p linux …` from the repo root.
pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google { content { includeGroup("com.google.ai.edge.litertlm") } }
    }
}

rootProject.name = "sitr-linux"

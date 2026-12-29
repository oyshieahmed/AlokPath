pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Tesseract4Android (the Bangla OCR engine) is published on JitPack.
        maven { url = uri("https://jitpack.io") }
    }
}
rootProject.name = "BanglaReader"
include(":app")

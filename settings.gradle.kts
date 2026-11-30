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
        // Optional: Qualcomm QNN SDK ships a local maven repo with the QNN TFLite delegate.
        // Enable this if you installed the Qualcomm AI Engine (QNN) SDK, e.g.:
        // maven { url = uri("C:/Qualcomm/AIStack/QNN/2.30/lib/android/maven") }
    }
}
rootProject.name = "Upscale10x"
include(":app")

pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "TreeDAW"

// Android-модуль :app подключается только если найден Android SDK (ANDROID_HOME / ANDROID_SDK_ROOT / sdk.dir в local.properties)
// и не задан -Ptreedaw.noAndroid. Без SDK (например WSL2 только для Desktop) собирается один :desktop-app, NDK и AGP не нужны.
fun hasAndroidSdk(): Boolean {
    val envs = listOf("ANDROID_HOME", "ANDROID_SDK_ROOT").mapNotNull { System.getenv(it) }
    val lp = File(settingsDir, "local.properties")
    val fromFile = if (lp.exists()) java.util.Properties().also { p -> lp.inputStream().use { p.load(it) } }.getProperty("sdk.dir") else null
    return (envs + listOfNotNull(fromFile)).any { it.isNotBlank() && File(it).isDirectory }
}
val androidEnabled = !providers.gradleProperty("treedaw.noAndroid").isPresent && hasAndroidSdk()
if (androidEnabled) include(":app") else {
    rootProject.buildFileName = "build.desktop.gradle.kts"   // корневой скрипт без плагинов Android
    println("TreeDAW: Android SDK не найден или задан -Ptreedaw.noAndroid -> :app пропущен, собирается только :desktop-app")
}
// Desktop-сборка (Compose Multiplatform). Отключить: -Ptreedaw.noDesktop
if (!providers.gradleProperty("treedaw.noDesktop").isPresent) include(":desktop-app")

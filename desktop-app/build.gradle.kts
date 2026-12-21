import org.jetbrains.compose.desktop.application.dsl.TargetFormat

// TreeDAW Desktop: Compose Multiplatform (JVM) + нативное ядро libminidaw (JNI, miniaudio).
// Запуск:  ./gradlew :desktop-app:buildJni :desktop-app:run      (нужны cmake, компилятор C++20, JDK 17+; для MP3/OGG/FLAC/M4A - ffmpeg в PATH)
// Общий Compose-код берётся из app/src/main/java; Android-зависимые файлы заменены десктопными (см. exclude ниже и src/main/kotlin).
plugins {
    kotlin("jvm")
    id("org.jetbrains.compose")
}

kotlin {
    jvmToolchain(17)
    sourceSets.named("main") {
        kotlin.srcDir("../app/src/main/java")
        // Android-only: Activity, декодер MediaCodec, android.media.midi, WebView-диалоги. Десктопные замены: Desktop*.kt, Main.kt
        kotlin.exclude("com/minidaw/app/MainActivity.kt", "com/minidaw/app/AudioDecoder.kt", "com/minidaw/app/MidiInput.kt",
            "com/minidaw/app/CourseUi.kt", "com/minidaw/app/StrudelGuideUi.kt", "com/minidaw/app/PlatformDialog.kt")   // PlatformDialog.kt - Android-версия; десктопная называется DesktopDialog.kt
        resources.srcDir("../app/src/main/assets")   // learn_treedaw_*.html, strudel_guide_*.html
    }
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.foundation)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.8.1")
    implementation("org.json:json:20240303")
}

val jniBuildDir = layout.buildDirectory.dir("jni").get().asFile

val configureJni by tasks.registering(Exec::class) {
    workingDir = projectDir
    // Windows: по умолчанию MinGW-w64 из MSYS2 (g++ и mingw32-make в PATH); другой генератор - -PcmakeGen="Ninja" и т.п.
    val gen = findProperty("cmakeGen")?.toString() ?: if (System.getProperty("os.name").lowercase().contains("win")) "MinGW Makefiles" else null
    commandLine(listOf("cmake", "-S", file("../desktop").absolutePath, "-B", jniBuildDir.absolutePath, "-DTREEDAW_JNI=ON", "-DCMAKE_BUILD_TYPE=Release") + (if (gen != null) listOf("-G", gen) else emptyList()))
}
val buildJni by tasks.registering(Exec::class) {
    dependsOn(configureJni)
    workingDir = projectDir
    commandLine("cmake", "--build", jniBuildDir.absolutePath, "--target", "minidaw", "-j")
}

// Каталог с libminidaw.so / minidaw.dll / libminidaw.dylib для запуска из Gradle (-PjniDir=/путь переопределяет). В упакованное приложение путь НЕ записывается.
val jniDirForRun: String = findProperty("jniDir")?.toString() ?: jniBuildDir.absolutePath
tasks.withType<JavaExec>().configureEach { jvmArgs("-Djava.library.path=$jniDirForRun") }

// Нативная библиотека кладётся в ресурсы приложения: <jniResources>/<linux|macos|windows>/ -> $APPDIR/resources (Native.kt находит её через compose.application.resources.dir)
val osDir = System.getProperty("os.name").lowercase().let { if (it.contains("win")) "windows" else if (it.contains("mac")) "macos" else "linux" }
val jniResRoot = layout.buildDirectory.dir("jniResources")
val stageJni by tasks.registering(Copy::class) {
    dependsOn(buildJni)
    from(jniBuildDir) { include("libminidaw.so", "libminidaw.dylib", "minidaw.dll") }
    into(jniResRoot.map { it.dir(osDir) })
}

compose.desktop {
    application {
        mainClass = "com.minidaw.app.MainKt"
        jvmArgs("-Xss4m", "-Dkotlinx.coroutines.fast.service.loader=false")   // ServiceLoader без FastServiceLoader: находит DesktopMainDispatcherFactory и в упакованном JRE
        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Dmg, TargetFormat.Msi)
            packageName = "TreeDAW"
            packageVersion = "1.0.0"
            modules("java.desktop", "java.logging", "java.management", "java.naming", "java.sql", "java.net.http", "jdk.httpserver", "jdk.unsupported")   // LocalWeb (курс/гайд) использует com.sun.net.httpserver
            appResourcesRootDir.set(jniResRoot)
        }
    }
}

// Перед упаковкой (createDistributable / package*) собираем и подкладываем JNI-библиотеку.
afterEvaluate {
    tasks.matching { it.name.startsWith("prepareAppResources") }.configureEach { dependsOn(stageJni) }
    if (tasks.findByName("run") == null) {
        tasks.register<JavaExec>("run") {
            group = "application"
            dependsOn("classes")
            classpath = extensions.getByType<SourceSetContainer>().getByName("main").runtimeClasspath
            mainClass.set("com.minidaw.app.MainKt")
            jvmArgs("-Xss4m", "-Dkotlinx.coroutines.fast.service.loader=false")
        }
    }
}

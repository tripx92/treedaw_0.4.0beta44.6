# TreeDAW Desktop (`:desktop-app`)

Compose Multiplatform (JVM) + нативное ядро `minidaw` через JNI. Общий UI берётся из `app/src/main/java`, Android-только файлы заменены на `Desktop*.kt`.

## Запуск
```
./gradlew :desktop-app:buildJni :desktop-app:run
```
Нужны: JDK 17+, CMake 3.16+, компилятор C++20, для MP3/OGG/FLAC/M4A - `ffmpeg` в PATH.

| ОС | Компилятор | Примечание |
|---|---|---|
| Linux | g++ 11+ / clang 14+ | `libasound2-dev` для miniaudio не нужен (динамическая загрузка) |
| macOS | Apple clang 14+ | Xcode Command Line Tools |
| Windows | MinGW-w64 (MSYS2 UCRT64: `pacman -S mingw-w64-ucrt-x86_64-gcc cmake make`) | по умолчанию генератор `MinGW Makefiles`; другой - `-PcmakeGen="Ninja"`. DLL собирается статически (без libstdc++-6.dll / libwinpthread-1.dll) |

Готовую библиотеку из другого каталога можно подключить так: `-PjniDir=/путь/к/каталогу`. Пропустить модуль: `-Ptreedaw.noDesktop`.

## Что где
- `src/main/kotlin/compat/` - слой `android.*` / `androidx.activity.*` поверх файловой системы, AWT и javax.sound.
- `src/main/kotlin/com/minidaw/app/` - `Main.kt`, `DesktopAudioDecoder.kt`, `DesktopMidiInput.kt`, `LocalWeb.kt` (курс и гайд в браузере), `DesktopDialog.kt` (wideDialogProperties), `compat/DesktopMainDispatcher.kt` (Main-диспетчер Swing через META-INF/services).
- Клавиши: Space - Play/Stop, Ctrl+Z / Ctrl+Shift+Z / Ctrl+Y - Undo/Redo, Ctrl+F - браузер, F1 - справка, Esc - выход из полноэкранного TEL.
- Настройки и сессии: `~/.treedaw`; экспорт WAV: `~/Music/MiniDAW`.

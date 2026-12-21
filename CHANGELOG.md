# Changelog

## 0.4.0-beta44 (Desktop: стабилизация, единый снимок)
- **Drum Synth** (инструмент типа 10, `DrumSynth.h`, `DrumSynthUi.kt`): 16 пэдов на нотах C1..D#2, у каждого движок Kick / Snare / Clap / Hat / Tom / Perc (собственный синтез) и параметры Tune, Decay, Tone, Punch, Drive, Level, Pan; полифония по пэдам, choke-группа хэтов, Reset pad, прослушивание. Хранится в сессии (`dsExt`). Тест `test_drum_synth`.
- **Step Sequencer**: бегущий индикатор текущего шага на каждой линии (учитывает скорость, направление и случайный порядок; перерисовывается без рекомпозиции).
- **Looplet** (эффект типа 24, `Looplet.h`, `LoopletUi.kt`): живой многослойный лупер. Состояния Empty → Record → Play → Overdub → Stop, длина Free / 1 / 2 / 4 / 8 тактов с квантованием по границе такта, Overdub с Feedback, Undo / Redo последнего слоя (ленивый обмен буферов без копирования в аудио-потоке), Reverse, ½× / 2×, Monitor (Always / While Playing / Never), Input, Dry/Wet, круговой индикатор позиции, форма волны, `→ Clip` (петля в первый свободный слот выбранной аудио-дорожки). Живой буфер в сессию не сохраняется (настройки сохраняются). Тесты `test_looplet`, `test_looplet_engine`.
- `FX_COUNT = 25`.
- **Step Sequencer клип (в духе Live 13)**: MIDI-клип, в котором ноты порождает сетка шагов прямо в движке (`StepSeq.h`, без лимита 512 нот). До 16 линий-высот, у каждой свои число шагов (1..128), скорость (1/4, 1/8, 1/8T, 1/16, 1/16T, 1/32), направление (→ ← ↔ случайно), свинг и Mute, поэтому возможна полиритмия. У шага: Velocity, смещение по времени, длина, повтор (ratchet до 8), Chance. Редактор `StepSeqUi.kt` с режимами Step / Velocity / Offset / Length / Repeat / Chance, конвертация MIDI ↔ Step (`→ Step`, `→ MIDI`), пункт «New Step Sequencer clip» в меню слота. Правки идут командой `OP_SEQ_SET` без выделений в аудио-потоке. `.mid`-экспорт, миникарта и сохранение получают развёрнутые ноты (`getNotes`), в сессии клип хранится как `seq` (старые сессии совместимы). Тест `test_step_seq`.
- Исправлено: `setClipNotes` клонирует Clip Envelopes (раньше старый набор уходил в retire при том, что новый клип ссылался на него же).
- **Arrangement: Loop Selection** - полоса петли внизу линейки (протяжка создаёт петлю, клик / ПКМ включает и выключает), кнопки `Loop` и `Sel→Loop`, Ctrl+L = петля из выделения. Движок: `OP_ARR_LOOP` (границы кратны 1/4 доли, при достижении конца playhead возвращается на начало и блоки перезапускаются; офлайн-экспорт петлю игнорирует). Сохраняется в сессии (`loop`). Тест `test_arr_loop`.
- **Линейка Arrangement**: подписи `такт.доля.16-я` (1.1.1) и время (`0.00 sec`) с адаптивным шагом по масштабу, сетка 1/16, доли и такты.
- **Маркеры**: кнопки `◀M` / `+M` / `M▶` (предыдущий / добавить на позиции playhead / следующий), имена маркеров в верхнем ряду линейки.
- Тесты `test_fx_stage3` и `test_vocal_strip` приведены к `FX_COUNT = 24` (EQ Eight).
- Базой стал репозиторий `tripx92/treedaw_0.4.0beta44` (Eq8, drag-and-drop слотов Session, новые блоки Arrangement, правки Windows-сборки); файл `build-apk.yml` в репозитории отсутствует и в скрипт не входит.
- Фикс SIGSEGV в `mdaw::Engine::process` (hs_err_pid937.log): `AudioIO` (desktop) закрывает устройство miniaudio в деструкторе - раньше глобальный `gEngine` удалялся при выходе, пока колбэк ещё мог вызвать `process()`; колбэк берёт указатель на движок один раз и молчит при `!running`; `Engine::process` выходит при `!out || frames <= 0`.
- Desktop: `Dispatchers.Main` = Swing EDT через `compat/DesktopMainDispatcher.kt` + `META-INF/services/kotlinx.coroutines.internal.MainDispatcherFactory` (без `setMain` и `kotlinx-coroutines-test`). В `desktop-app/build.gradle.kts` добавлена запасная задача `run` (JavaExec), если плагин Compose её не создал.
- Десктопный `PlatformDialog.kt` переименован в `DesktopDialog.kt`: `kotlin.exclude(".../PlatformDialog.kt")` (Android-версия) больше не прячет `wideDialogProperties()`.
- Из параллельной ветки перенесена видео-дорожка Arrangement: `VideoTrack.kt`, `VideoWindow.kt` (окно/fullscreen, кадры через MediaMetadataRetriever на Android и ffmpeg + Skia на Desktop), строка VID в Arrangement, .mp4/.mov/.mkv/.webm в браузере, чекбокс Export Video (.mp4, нужен ffmpeg).
- **Vocal Strip** (эффект 22, дорожка/слот FX): AutoGain (Auto-Set под -16 dBFS RMS, пики до -4.5 dBFS, гейт -48 dBFS, 1.5 с голоса, переход 200 мс, зоны Silent/TooQuiet/Good/TooHot) -> HPF 20-250 Гц 24 дБ/окт -> Pitch (YIN 1024 + TD-PSOLA, Root/Scale, Artificial/Transparent, Retune Speed, Amount; задержка 32 мс) -> компрессор (Male/Female, Natural/Trap, Amount, Attack, Release, Make-up) + split-band De-Esser 4.5-10 кГц -> Tone (Body/Focus/Air, Modern/Vintage, Dynamic Rap) -> Smooth (De-Boom/De-Harsh, 5 динамических режекторов, нулевая задержка) + Exciter 1.2-8 кГц -> Tube + Doubler/Unison -> Space (Stereo Delay Free/Sync 1/4-1/32, Ping-Pong, HPF 150/LPF 4.5k в feedback; Delay -> Reverb; Dense Plate / British Spring). Без аллокаций в process(), ext 0..43, индикаторы 126..133; Compose-экран с пресетами T-Pain Trap / Clear Rap / Intimate Pop; тест `test_vocal_strip` (FX_COUNT = 23).
- Упаковка Desktop: `createDistributable` кладёт libminidaw/minidaw.dll/libminidaw.dylib в ресурсы приложения (`Native.kt` загружает её через `compose.application.resources.dir`); путь к JNI-сборке больше не зашит в упакованное приложение; CMake: `minidaw.dll` без префикса `lib`.
- `.github/workflows/build-all.yml`: Android APK, Desktop Linux / Windows (MinGW UCRT64) / macOS; `.gitignore` (local.properties и др.).
- Фиксы по итогам CI (все 4 сборки зелёные): `Widgets.kt` (`detectTapGestures` без префикса пакета); `MasterLimiter.h` (`#undef TRANSPARENT` для windows.h); `native-lib.cpp` (macOS: `_POSIX_C_SOURCE` + `<cstdio>` перед miniaudio.h; `mdaw::theory::Chord` вместо GDI `Chord`); `compat/AndroidContent.kt` (`ContentValues.put(k, Any?)` + `putNull`, `ContentResolver.persistedUriPermissions`, `UriPermission`).
- Desktop: JNI-библиотека без `-ffast-math` и без AVX/AVX2/FMA (`-march=x86-64`, SIGILL в `meters::fftPlan` на Ivy Bridge); `minidaw.dll` статически с winpthread; jvmArgs `-Dkotlinx.coroutines.fast.service.loader=false`; модули JRE: java.desktop/logging/management/naming/sql/net.http, jdk.httpserver/unsupported; в `build-all.yml` проверка зависимостей DLL (`objdump`) и smoke-тест запуска runtime Windows.
- Desktop Browser: Places показывает Home/Desktop/Music/Downloads/Documents и все диски (`File.listRoots()`, в WSL2 - `/mnt/c`, `/mnt/d`...); кнопка `..` поднимается выше стартовой папки вплоть до корня диска; при первом запуске открывается ~/Music (иначе ~/Downloads).
- Desktop Audio: выбор устройства вывода/ввода (`ma_context_get_devices`), размера буфера 128-2048 и частоты 44.1/48 кГц (диалог по тапу на CPU); выбор хранится в SharedPreferences("treedaw_audio") по именам устройств. JNI: `Native.getAudioDevices()`, `Native.setAudioConfig(pb, cap, rate, frames)`. Движок остаётся 48 кГц, при 44.1 кГц вывод и вход ресемплируются (`DeviceRate.h`, кубическая интерполяция; тест `test_device_rate`).
- Desktop: на широких окнах интерфейс масштабируется (до 1.5x при ширине > 1500 dp) и колонки дорожек в Session шире (до 200 dp), серая зона справа исчезает.
- Desktop: горячие клавиши в духе Live (`Shortcuts.kt`): Ctrl+D дубликат, Ctrl+E разрез по маркеру, Ctrl+C/V блоки Arrangement, Ctrl+T / Ctrl+Shift+T новая audio / MIDI дорожка, Ctrl+G группа, Ctrl+S сохранить, Ctrl+Alt+B браузер, Ctrl+/-: зум таймлайна, Tab: Session/Arrangement, Shift+Tab: Detail, Delete, Enter: запуск слота, стрелки: выбор слота, B: карандаш. Drag & drop файлов и папок из проводника ОС в окно (Smart Load / видео-дорожка / открыть папку в Browser).
- Макро: имена макро-ручек M1..M4 (правятся прямо в карточке модулятора типа Macro) и Macro Variations: 8 снимков значений макро на дорожку (Store / тап / Clear), всё сохраняется в сессии (`macroNames`, `macroSnaps`), старые сессии открываются как раньше.
- Desktop, производительность анализаторов: HUD (спектр, спектрограмма, осциллограф, стереометр, VU, Loudness) больше не пересобирается на каждый тик (33 мс): `ui.tick` читается только в draw-фазе Canvas и в маленьких `TickScope` с подписями, поэтому микшер и сетка клипов не рекомпозируются от перерисовки спектра; Path (`HudState.pth`) и Paint кэшируются, спектрограмма рисуется вертикальными отрезками по 32 уровням яркости; в Clipper/Limiter волны рисуются двумя заливками вместо ~480 `drawRect` за кадр; TUNNEL шагает через `snapshotFlow`. Рендер Skiko не форсируется (Windows: Direct3D, Linux: OpenGL, macOS: Metal).
- Desktop, мышь (`MouseInput.kt`): ручки - колесо (2 %, Shift 0.2 %), Shift+drag (÷7), двойной клик - сброс, ПКМ / Ctrl+клик - ввод числа; фейдеры и HSlider - колесо, Shift+drag, двойной клик / ПКМ - сброс; ПКМ вместо долгого нажатия: дорожка и слот в Session, клип и метка Cue и точка автоматизации в Arrangement, кнопки CLIPPER / LIMITER; Arrangement: Shift+колесо - горизонтальная прокрутка, Ctrl+колесо - зум вокруг курсора; пиано-ролл: колесо - на октаву, Shift+колесо - по времени, Ctrl+колесо - зум, ПКМ по ноте - удалить; курсоры: рука на кнопках, ручках и клипах, стрелки изменения размера на правом краю ноты.
- Имена файлов: `TunnelUi.kt` -> `TunnelVisualizer.kt` (`HudFullscreenOverlay`), `Resample.h` -> `Resampler.h`.
- В BAR одиночный тап по модулю открывает его (ONE); TUNNEL - двойной тап / Esc / Back / ✕.

## 0.4.0-beta43 (Stage 6, часть 3: переносимость Desktop)
- `Platform.h`: единый слой для отображения файлов в память (mmap / CreateFileMapping), дескрипторов экспорта WAV, паузы потока. `Stream.h`, `Instruments.h`, `EngineRender.cpp`, `native-lib.cpp` больше не включают `sys/mman.h` и `unistd.h` напрямую - библиотека `minidaw.dll` собирается MinGW-w64. Поведение Android / Linux / macOS не изменилось (POSIX-ветка).
- `desktop/CMakeLists.txt`: для Windows статическая линковка рантайма (`-static`), `_USE_MATH_DEFINES`, `NOMINMAX`. `desktop-app/build.gradle.kts`: на Windows `cmake -G "MinGW Makefiles"` по умолчанию, `-PcmakeGen=...` для другого генератора.
- Kotlin: `wideDialogProperties()` вместо `DialogProperties(usePlatformDefaultWidth = false)` в `ClipBounds`, `DeviceRack`, `HarmonyUi`, `MasterFxUi` (на Android - прежние свойства, на Desktop - версия без этого параметра из `:desktop-app`), закрывает риск ошибки компиляции на Desktop.
- `desktop-app/README.md`: сборка и запуск для Linux / macOS / Windows.
- Windows-ветка `Platform.h` не компилировалась локально (нет MinGW), POSIX-ветка проверена: ctest 53/53.

## 0.4.0-beta42 (TUNNEL и экспорт 44.1 / 48 кГц)
- TEL: четвёртая раскладка **TUNNEL** («The Rabbit Hole TEST V 1.1»): эллиптический перспективный туннель на Compose Canvas (одинаково на Android и Desktop). Питается спектром источника TEL (MST / дорожка / Follow Sel, FFT 1K..8K): bass / mid / treb и сглаженные `_att`; бас пульсирует масштабом, mid вращает и двигает центр по Лиссажу, treb и глубина переливают #FF00FF / #D500F9 в #00FF66 / #39FF14. Шлейф - кольцевой буфер из 14 состояний кадра (прозрачность, сдвиг масштаба и угла), в onDraw нет выделений памяти. Раскладка сохраняется как остальные режимы TEL.
- **Полный экран** TEL: двойной тап / двойной клик по визуализатору, закрытие - двойной тап, ✕, Esc (Desktop) или Back (Android). Это обычный overlay в `RootUi`, без `Dialog` и `DialogProperties`.
- Экспорт WAV: выбор **44.1 kHz | 48 kHz** (по умолчанию 48). Движок остаётся на 48 кГц; для 44.1 - полифазный ресемплер 147/160 (`Resampler.h`, окно Кайзера, срез 20 кГц, 128 коэффициентов, подавление выше Найквиста > 70 дБ), точная длина (1 с = 44100 кадров), в заголовке sampleRate 44100 и верный byteRate. JNI `exportToFd2` (старый `exportToFd` не менялся).
- Справка и курс: TUNNEL, полный экран, частота экспорта. Тест `test_export_resample`.
- Остаются исправления компиляции Kotlin: `Similarity.kt`, `Widgets.kt`.

## 0.4.0-beta41 (варпинг в духе Live: Beats / Complex / Complex Pro, Clip View)
- `Warp.h`: **Beats** - нарезка по транзиентам: каждый слайс играет 1.0x от своей атаки (удар не размывается), Envelope 0..100 (100 = слайс целиком), хвост `→|` (один проход с затуханием) или `⇄` (пинг-понг). При равном темпе слайсы склеиваются без шва (Beats == Off); без транзиентов Beats работает как Complex.
- **Complex**: фиксация фазы на транзиентах - атака запускается ровно на метке, голос, дошедший до ещё не наступившего транзиента, быстро гасится (нет пред-эха); тональные хвосты тянутся длинными окнами WSOLA.
- **Complex Pro** (`warpMode 6`, `Formant.h`): Complex + сохранение формант. STFT 2048/512, огибающая - скользящее среднее мощности, коррекция `G(k) = (E(k r) / E(k))^Formants`; Formants 0..100 % (100), Envelope 0..100 (50). Задержка 1536 кадров (32 мс). Память - пул из 8 обработчиков, выделяется в конструкторе, аудиопоток ничего не выделяет.
- Параметры клипа `OP_CLIP_SET` 24..27 (beatsEnv, beatsMode, formants, proEnv), `getClipInfo` 26..29; в JSON: `warpEnv`, `warpBeatsMode`, `warpFormants`, `warpProEnv` (старые сессии открываются с умолчаниями).
- Clip View: Loop Brace цвета дорожки (серая при Loop Off), треугольные флажки ▶ Start и End ◀, кнопки **Set** (граница в позицию курсора/плейхеда), серые треугольники ▼ транзиентов -> жёлтые закреплённые маркеры (повторный тап возвращает серый), контролы Envelope / →| ⇄ для Beats и Formants / Envelope для Complex Pro.
- Исправления компиляции Kotlin: `Similarity.kt` (`mag[k] = mag[k] / nf`), `Widgets.kt` (импорт `detectHorizontalDragGestures`).
- Справка (`Help.kt`) и курс (урок «Клип») обновлены; тесты: `test_warp_beats`, `test_warp_complex_pro`, `test_clip_start_loop_brace`.

## 0.4.0-beta40 (Stage 6, часть 2: модуль `:desktop-app`)
- Новый Gradle-модуль `:desktop-app` (JetBrains Compose Desktop, окно 1440x900): общий UI из `app/src/main/java` подключён как srcDir, Android-only файлы (`MainActivity`, `AudioDecoder`, `MidiInput`, `CourseUi`, `StrudelGuideUi`) исключены и заменены `Desktop*.kt`. Пропуск модуля: `-Ptreedaw.noDesktop`.
- Слой совместимости `compat/` (Context, SharedPreferences в `~/.treedaw`, Uri, ContentResolver, MediaStore -> `~/Music/MiniDAW`, Paint/Color, AudioTrack через javax.sound, диалоги файлов через AWT).
- Десктопные: декодер (WAV встроенный, MP3/OGG/FLAC/M4A через ffmpeg), MIDI-вход (javax.sound.midi, MIDI Learn), локальный сервер курса/гайда Strudel (127.0.0.1:47831, открывается в браузере), `Main.kt` (Space = Play, Ctrl+Z/Shift+Z/Y, Ctrl+F, F1).
- Android: `Root`/`TreeTheme` вынесены в `RootUi.kt`, WebView-диалог Strudel - в `StrudelGuideUi.kt`; `Native.openFd`; колесо мыши на Knob; исправления `Similarity.kt` (`mag[k] = mag[k] / nf`) и импорт `detectHorizontalDragGestures` в `Widgets.kt`.
- Известные риски (не компилировалось локально): `DialogProperties(usePlatformDefaultWidth)` на Desktop, Windows-DLL пока не поддерживается.

## 0.4.0-beta39 (Stage 6, часть 1: нативный слой для Desktop)
- `native-lib.cpp`: аудиовывод вынесен в класс `AudioIO` с двумя реализациями - Oboe под `__ANDROID__` (поведение Android не менялось, статистика xrun/perf теперь через `pollXruns()/perf()/setBufferMode()`) и miniaudio для Desktop (48 кГц, stereo f32, дуплекс при Arm/Monitor In, буфер 256/1024/4096 кадров). Без `TREEDAW_AUDIO` собирается «тихая» версия для тестов.
- `desktop/CMakeLists.txt`: опция `-DTREEDAW_JNI=ON` собирает разделяемую библиотеку `minidaw` (`libminidaw.so` / `minidaw.dll` / `libminidaw.dylib`) со всеми 116 `Java_com_minidaw_app_Native_*`.
- `test_jni_smoke`: загрузка библиотеки из JVM (javac + java) и вызовы nativeStart / nativePerf / setBufferMode / paramFormat.

## 0.4.0-beta38
- Справка (`Help.dict`, RU/EN): Capture MIDI ⊡, Harmony Engine (Export to Clip, Voice Leading, Borrowed, EDIT/CLR/DEL), MIDI Tools (RUN/ROLL/COMMIT), Stems, PRE/POST, Dly, ≈ / ≈ ✕, Follow Sel, MST.
- Курс Learn TreeDAW (RU/EN): 15 уроков. Новые: Harmony Engine и Capture MIDI, MIDI Tools и Swing/Groove, Track Delay и PRE/POST посылы, Браузер ≈ и анализаторы TEL. Дополнены уроки Clip (Warp 1.1.1, якоря, тишина до первого маркера), Пианоролл (Root/Scale), Экспорт (Stems). `test_course` ожидает 15 уроков, разметка проверена парсером.

## 0.4.0-beta37
- **Track Delay** −100.0..+100.0 мс на дорожку: предвыделенное кольцо (до 9600 сэмплов/канал), линейная интерполяция, сглаживание без щелчков, обход при 0. Отрицательные значения - через PDC: остальные дорожки получают компенсирующую задержку `max_negative_delay`, целевая читается с опережением. Группы: собственная положительная задержка, дочерние дорожки несут PDC.
- **Pre/Post посылов**: `sendPre[A/B]` (по умолчанию POST). PRE снимается после insert-цепочки и фильтра, до фейдера/панорамы; сигнал при Mute дорожки по-прежнему гасится.
- Параметры `track.delay`, `track.preA`, `track.preB` в реестре (MIDI Learn, автоматизация Arrangement: Delay / Send A Pre / Send B Pre); сохранение `delayMs` и `sendPre` в сессии (старые сессии: 0 / POST).
- UI: `Dly ±мс` внизу линейки MIXER (перетаскивание, двойной тап = 0), `PRE/POST` у посылов в MIXER, Session и TRACK-карточке.
- **Sound Similarity ≈** в браузере: 16-мерные признаки (длительность, crest, ZCR, центроид, rolloff 85 %, 11 полос 40 Гц..16 кГц), кэш `sim_index.json`, только текущая папка, сортировка по %, бейдж и сброс `≈ ✕`.
- **TEL**: источник осциллографа (MST / дорожка / Follow Sel, после FX и фейдера); размер FFT 1K/2K/4K/8K с предрассчитанными окнами и таблицами поворотов; настройки сохраняются.
- Тесты: `test_track_delay`, `test_send_pre_post`, `test_analyzer_sources_fft`.

## 0.4.0-beta36 — Harmony Engine, Capture MIDI, Warp без хвостов
- **Harmony Engine** (`Harmony.h`, `HarmonyEngineUi.kt`): MIDI-процессор на дорожке перед инструментом. Перехватывает ноты с экрана, клавиатуры и клипов; детектор аккордов (`Cmaj7`, `Am9`, `G7sus4`, слэш-аккорды) и тональности; 8 диатонических пэдов (Triad / 7th / 9th / 11th, переключатель Borrowed); Voice Leading; расположения Close / Drop 2 / Open / Bass+Chord; исполнение Chord / Strum (мс) / Arp (Up, Down, Up-Down, Random; 1/8, 1/16, 1/8T) / Pulse; прогрессия на 8 слотов с Play и **Export to Clip**. Работает в аудиопотоке без аллокаций (джиттер Strum/Arp ≤ длины блока), параметры и прогрессия сохраняются в сессии.
- **Scale Awareness**: Root + Scale проекта (сохраняются в `.treedaw`) управляют пэдами Harmony Engine, подсветкой и Scale Lock пианоролла и генераторами MIDI Tools. Кнопка «Тональность из клипа» определяет тональность по нотам.
- **Capture MIDI** `⊡` (верхняя панель и портретный док): кольцо последних 256 событий пишется всегда, даже вне REC; клип квантуется к 1/16, длина округляется до 2 долей / 1 / 2 / 4 / 8 тактов.
- **Warp**: перед первым маркером, сдвинутым вправо от начала, звучит тишина, а сэмпл стартует ровно на маркере (C++ и волна); при добавлении маркеров ставится конечный якорь `len → srcEnd`, так что сдвиг маркеров не создаёт хвост за End.
- Тесты `test_harmony`, `test_warp_intro`.

## 0.4.0-beta35 — хотфиксы Master/Warp и Strudel ⌁ в Session/Tree/Arrangement
- **Master (MIX)**: убраны все вложенные `horizontalScroll` в `MasterFxUi.kt` (чипы и ручки Clipper/Limiter теперь `FlowRow`) — краш `infinity maximum width constraints` на SDK 31.
- **Warp / Clip View**: позиции в формате `Бар.Доля.Шестнадцатая` (`1.1.1`), пятиугольные флажки Warp-маркеров, красный флажок End растягивает клип (до 512 долей) с пропорциональным масштабом маркеров, плашка `1.1.1 ×1.50`.
- **Strudel ⌁**: бейдж на слотах Session, строках и узлах дерева и клипах Arrangement; меню слота: `New Strudel ⌁`, `Code ⌁`, `Bake to MIDI`; в Tree — кнопки ⌁ / MIDI у клипа секции; в Arrangement — `Edit Code ⌁` и `Make Unique / Bake MIDI`.
- Тест `test_wavetable`: исправлен выход за границу буфера (`19000`).

## 0.4.0-beta34 — MIDI Tools и Swing/Groove (этап 5, часть 1)
- Пианоролл: кнопка **TOOLS** открывает панель. Генераторы: **Rhythm**, **Seed** (мелодия по гамме проекта), **Euclid** (steps/pulses/rotate); режим REPLACE/ADD, кнопка ROLL перебрасывает seed.
- Трансформации выделенных (или всех) нот: **Arp** (Up/Down/Up-Down/Random, шаг, gate, октавы), **Strum**, **Humanize** (время/velocity/длина/высота в гамме), **Connect** (legato), **Ornament** (форшлаг/мордент/группетто), **Split** (нарезка на N частей). Каждое применение — одна запись Undo.
- Глобальный **Swing** (50–75 %) и **Groove** (Straight, Swing 8th, Swing 16th, Shuffle, Laid Back, Push, Tight Hats, Drunk) с силой 0..1: сдвиг времени и velocity применяются в аудиопотоке при проигрывании MIDI-клипов. **COMMIT** запекает groove в ноты.
- Сохраняются в сессии (`master.swing/groove/gamt`). Новое ядро `MidiTools.h`, тест `test_midi_tools`.

## 0.4.0-beta33
* **Хотфикс (лог SM-A245F, SDK 36):** тап по `Master` в MIX падал с `Horizontally scrollable component was measured with an infinity maximum width constraints`. Панель шин (Return A, Return B, Master) теперь имеет конечную ширину 540 dp, и вложенные горизонтальные прокрутки (Chips, Clipper, Limiter, цепочка Master) больше не получают бесконечную ширину.
* **Genome (инструмент 9, `Genome.h`).** Генетический синтезатор: 24 гена 0..1 задают гибрид FM (2 оператора, обратная связь, затухающий индекс), субтрактивного голоса (saw/pulse PolyBLEP, sub, шум, резонансный ФНЧ с огибающей) и настроенного резонатора-гребёнки. 8 голосов, макро-ручки `Atonality / Release / Tone / Tuning / Volume`. Вокруг семени строятся 12 ветвей-вариаций (детерминированно по `seedId`). Кнопки `New Seed`, `Mutate ±15%`, `Plant Selected` (ветвь становится новым семенем и вырастают новые ветви), тап по ветви прослушивает вариацию, 24 гена правятся столбиками.
* **Sample Evolve.** Эволюционный подбор генов под аудио-клип выбранной сцены: 50 поколений по 16 кандидатов, элитизм, кроссовер и мутация с убывающей силой; сравнение по 32-полосному спектру и огибающей, высота определяется автокорреляцией. Работает в фоновом потоке (JNI `genomeEvolve`, прогресс и отмена), аудио-поток не затрагивается; график ошибки по поколениям.
* Гены и `seedId` сохраняются в сессии (`genome`).
* Тест `test_genome`: 12 ветвей слышны и различаются, New Seed / Mutate / Plant, прослушивание ветви, круг сохранения ext, полифония без аллокаций, определение высоты, ошибка эволюции убывает (не возрастает по поколениям), отмена.

## 0.4.0-beta32
* **Три новых эффекта дорожки** (`StageFx.h`, индексы 19-21 в `Names.fx`; буферы выделяются в конструкторе, в `process()` нет аллокаций - проверено тестом со счётчиком `operator new`).
* **Phase Disperser (19).** От 1 до 32 all-pass биквадов 2-го порядка на канал. `Amount`, `Frequency` (20 Гц - 20 кГц, лог), `Pinch` (Q 0.1-10), `Spread` (разнос частот L/R до ±1 октавы), `Mix`. Параметры сглаживаются (~4 мс). Карточка рисует кривую групповой задержки на логарифмической оси; перетаскивание пика по X меняет `Frequency`, по Y - `Pinch`.
* **Morph Rack (20).** 4 слота, маршрутизация `Serial / Parallel / Split (1>2 || 3>4)`, 8 алгоритмов на слот: Bypass, Freq Shifter (КИХ-Гильберт 63 отсчёта, обратная связь), Comb Resonator, Ring / FM, Grain Delay, Glitch Stutter (по темпу), Vowel Formant (A-E-I-O-U), Wavefolder. У каждого слота P1, P2, Mix. Модуляция: LFO 1/2 (Sync или Гц, 5 форм), 16-шаговый секвенсор (пальцем по столбикам, Glide), Envelope Follower и матрица на 8 назначений (Morph или P1/P2/Mix любого слота). `Morph A ⇄ B`: `Set A` / `Set B` запоминают текущие ручки слотов, ползунок Morph плавно интерполирует снимки (алгоритм переключается на середине). Правка ручки слота возвращает режим `LIVE`, движение Morph - режим `A⇄B`.
* **Beat Repeat (21).** Кольцевой буфер 4 такта (при 80 BPM), `Interval`, `Offset`, `Grid` (1/2 ... 1/64, включая триольные), `Variation`, `Chance`, `Gate`, `Pitch` и `Pitch Decay`, `Decay`, режимы `Mix / Insert / Gate`, фильтр LP/HP на ветке повторов, `Volume`, `Mix`. Захват берётся из последнего куска входа перед триггером, на границах повторов 5-мс антиклик. Кнопка `HOLD REPEAT` (нажал - захват и цикл, отпустил - серия заканчивается), шкала из 16 ячеек с зоной Offset..Gate и бегущим курсором, тап по ячейке задаёт Offset.
* Параметры сохраняются в сессии и `.treedaw` (`p`, `x` и расширенный массив `xm` для типов 18+); `Hold Repeat` после загрузки всегда отпущен.
* Тест `test_fx_stage3`: сохранение энергии Disperser, инверсия на центральной частоте, Spread, отличие маршрутов Serial / Parallel / Split, монотонный и плавный Morph, все 8 алгоритмов без NaN, повтор слайса бит-в-бит, Insert и Gate без повторов, Pitch Decay, Decay, Hold Repeat, отсутствие щелчков и аллокаций.

## 0.4.0-beta31
* **Arranger в стиле Bitwig.** Палитра инструментов `Pointer / Time Sel / Knife / Pencil / Eraser`: Knife режет блок тапом (вторая половина продолжает клип с нужного смещения `off`, при включённом `⟋⟍ Fade` на стыке 5-мс кроссфейд), Eraser удаляет тапом, Pencil вставляет выбранный клип тапом, Time Sel тянет диапазон и показывает длину в тактах / мс / сэмплах. Перетаскивание блоков работает только в Pointer.
* **Alias.** Блоки на одной и той же (дорожка, сцена) - алиасы, помечены `∞`. Меню блока: `Create Alias`, `Make Unique` (копия клипа уходит в свободную сцену), `Split at playhead`.
* **Punch In/Out.** Кнопки `[▶`, `◀]`, `Punch`, скобка на линейке; запись в Arrangement пишет события только внутри области (`OP_ARR_PUNCH`).
* **Cue-маркеры.** Двойной тап по линейке ставит маркер, тап - прыжок, долгое нажатие - переименование (Intro / Build / Drop / Break / Outro / Verse / Chorus) или удаление. Миникарта внизу показывает миниатюры блоков, Cue и окно просмотра; тап по ней прокручивает таймлайн.
* **Автоматизация.** Двойной тап по точке включает `Hold` (ступенька), магнит значений 0 / 25 / 50 / 75 / 100 %, режимы рисования `Pencil` и `Spray Can` (Hold-точки), глобальные линии `Master Vol` и `Tempo` (60..200 BPM). Линии автоматизации и Cue теперь сохраняются в сессии.
* Тест `test_arr_bitwig` (Punch, Knife-offset, Hold, Master/Tempo, alias).

## 0.4.0-beta30
* **BRW: Places.** Вкладки `Picked` / `Project` / `Places`. `Project` показывает аудио из `filesDir/samples/` (записи и запечённые сэмплы). `Places` - закреплённые папки: `📌 Закрепить` сохраняет открытую папку, `+ Папка…` выбирает новую через системный выбор, `✕` удаляет закладку; список хранится в `SharedPreferences("treedaw_places")`.
* **BRW: 🎧 Auto** (включена по умолчанию): одиночный тап по аудиофайлу играет его, повторный останавливает; громкость предпрослушивания следует за ручкой `Cue` мастера (`project[12]`).
* **BRW: Smart Load** (кнопка `Load` и двойной тап по файлу): пустой слот аудио-дорожки получает клип; выбранный инструмент `Sampler` / `Pure Sub` (слой атаки) / `Wavetable` получает сэмпл; для группы, для отсутствия выбора или для занятого слота создаётся новая аудио-дорожка; `.mid` / `.midi` грузится в MIDI-клип (при выборе аудио-дорожки создаётся MIDI-дорожка). Подсказка под строкой поиска показывает, куда пойдёт файл.
* **TEL: расширенные настройки** (сохраняются в `SharedPreferences("treedaw_hud")`): Spectrum - сглаживание `Fast / Medium / Slow`, диапазон `60 / 90 / 120 dB`, `Fill on/off`, `❄ Freeze`, тап по графику показывает частоту, ноту и уровень в точке и подсвечивает гармоники ×2…×5 (кнопка `⚙`). Spectrogram - палитры `Thermal / Cyan·HUD / Greyscale` и порог `Floor -90 / -70 / -50`. Stereometer - `Decay Short / Med / Long`. Loudness - цель `-14 Streaming / -9 Club / -23 Broadcast`: Integrated и Momentary краснеют при превышении цели больше чем на 1 LU, True Peak выше -1 dBTP - красный, показано Δ до цели.
* Пока не сделано в TEL (нужны изменения аудио-анализатора): выбор размера FFT 2048 / 4096 / 8192 (сейчас фиксированные 4096, в панели подписано) и выбор дорожки для Oscilloscope.

## 0.4.0-beta29
* **Global Record (● REC) в Arrangement исправлен.** Нажатие `● REC` при играющих клипах теперь открывает блоки для всех уже играющих дорожек на текущей доле (движок сам ставит события `ArrEv`, UI подстраховывается списком `t.playing`). Запуск сцены при остановленном транспорте и активной записи сначала включает `OP_PLAY` и `OP_ARR_REC(1)`, затем `OP_LAUNCH_SCENE`. Смена сцены пишет закрытие старых клипов и открытие новых точно на границе квантования (проверено: старт на 0.0, смена на 16.0 для всех дорожек), остановка дорожки пишется как `slot = -1`. Выключение записи закрывает открытые блоки по текущей доле и сразу вызывает `arrPush()`.
* **Back to Arrangement (`◀| Arr`).** Если при воспроизведении Arrangement запустить или остановить клип в Session, дорожка перехватывается Session (`arrTaken`), Arrangement её больше не трогает. Кнопка `◀| Arr` в тулбаре ARR и в колонке Master одним нажатием возвращает все перехваченные дорожки под управление таймлайна (`OP_ARR_BACK`, движок пересинхронизирует позиции). Кнопка горит оранжевым, пока есть перехваченные дорожки.
* Тест `desktop/test_arr_record.cpp`.

## 0.4.0-beta28
* **Tree Arrangement: граф-вид** (`TreeGraph.kt`), переключатель `Graph / List` в верхней панели TRE. Холст с панорамой (один палец) и зумом (щипок 0.3x..3x), автоматическая раскладка: колонки по глубине, корни, ветки, `Variant` (пунктирная связь), плашки `Fill` (жёлтые, ниже). Безье-связи с процентом `nextChance` родителя, активный путь подсвечен оранжевым, следующий - зелёным. Карточка: имя, длина в тактах, повторы, полоса прогресса `phase / len`, индикаторы (оранжевый - играет, жёлтый - Fill поверх, зелёный - следующий) и кнопки `▶`, `Q`, `⇄`, `FILL` (держать). Тап по карточке выбирает узел в `NodeEditor` справа.
* **Проект-бандл `.treedaw`** (ZIP: `session.json` + все сэмплы в `samples/`): меню SES → `Save Project Bundle (.treedaw)…` / `Open Project Bundle (.treedaw)…`. При открытии сэмплы распаковываются в `filesDir/samples/` (только имена файлов, защита от `../`), ссылки переписываются на распакованные файлы.
* JSON-сессии теперь пишут `"fileName"` для каждого аудиоклипа. Если `content://` недоступен, файл ищется в `filesDir/samples/` и в текущей папке BRW; если не найден - сообщение об имени файла вместо молчаливого пропуска.

## 0.4.0-beta27
* **Clip Envelopes** (автоматизация внутри клипа): до 8 кривых на клип, до 64 точек `(доля, значение, натяжение)` на кривую. Цели: **Transposition** (непрерывно, -48..+48 полутонов, работает во всех режимах Warp без щелчков; для MIDI-клипов - транспонирование нот), Clip Gain (±24 дБ), Track Vol / Pan / Send A / Send B, параметр инструмента, параметр FX 1..4 (добавки к параметру, как маршруты модуляции). Кривая может быть `Linked` (на длину клипа) или `Unlinked` со своей длиной петли (÷2 / ×2).
* Движок: `ClipEnv.h`, огибающие передаются в аудио-поток только атомарно (`OP_CLIP_ENV_PUT` + `retire`), в `renderAudio` / `processChunk` нет аллокаций и мьютексов; Transposition и Gain обновляются каждые 16 отсчётов. При переносе и копировании клипа огибающие копируются глубоко.
* UI: кнопка `∿ Env` в панели Clip View открывает редактор: выбор цели `[Transposition / Clip Gain / Track Vol / Pan / Send A / Send B / Instrument / FX 1..4]` и параметра, тап добавляет точку, тап по точке удаляет, перетаскивание точки (привязка к сетке и к полутонам при включённом Snap), перетаскивание сегмента изгибает кривую, режим `✎ Draw`.
* Сохраняются в JSON-сессии (`envelopes` в параметрах клипа).
* Тест `desktop/test_clip_env.cpp`: форма кривых и натяжение, Unlinked-петля, +12 полутонов даёт ровно 2x частоты, рампа 0→+12 поднимает высоту плавно без щелчков, Gain -24 дБ, MIDI +5, глубокая копия, удаление.

## 0.4.0-beta26
* **Return A / Return B / Master в Detail View**: тап (или двойной тап) по заголовкам `A Reverb`, `B Delay`, `Master` в SES и по шапкам полос в MIX открывает DEVICE (и COD) с карточкой шины (`BusDevice.kt`). Return A: график хвоста (тяните по нему: X = Size, Y = Damp, RT60) и ручки Size / Damp / Width / Volume. Return B: график повторов ping-pong и ручки Time (1/16…1 Bar) / Feedback / Tone / Volume с вводом числа. Master: горизонтальная цепь `[Master Clipper] → [Master Limiter] → [Master Out]`, переключатель Вся цепь / Clipper / Limiter. На кнопках `Clp` / `Lim` тап по-прежнему включает и выключает плагин, долгое нажатие открывает его карточку в Detail View. Выбор дорожки возвращает стойку устройств.
* Return A **Width** теперь управляет шириной ревербератора (раньше был зафиксирован на 100 %; по умолчанию 100 %).
* **Clip View: границы Start / Loop / End** в формате `Такт.Доля.16-я` (1.1.1 = 0.0): плашки в панели, вертикальный свайп сдвигает на шаг сетки, тап открывает общее широкое окно ввода (`2.3.1`, `2 3 1`, `2,3,1`; кнопки −1 Bar / +1 Bar / −Grid / +Grid, для длины петли ÷2 и ×2). Валидация `0 <= Start <= Loop < End <= длина`.
* **Тулбар сетки**: Off, 1/4, 1/8, 1/16, 1/32, 1/8T, 1/16T и Snap (привязка границ и маркеров); линии сетки на волне следуют выбранному шагу.
* **Кнопка ▼ WARP** (серая / жёлтая): серая - маркеры не редактируются, жёлтая - тап по транзиенту или двойной тап ставит маркер, перетаскивание двигает, двойной тап или долгое нажатие удаляет.
* Тест `desktop/test_clip_warp.cpp` (`ClipBounds.h`): 1.1.1 <-> доли, разбор строк, валидация границ, кусочно-линейная карта маркеров (сжатие ×2 и растяжение ×2, обратная карта), переход через границу Loop.

## 0.4.0-beta25
* **Master Clipper** (`MasterClipper.h`), стоит перед лимитером: Input -12..+24 dB, Ceiling -12..0 dB, Output -12..+12 dB, Softness 0..100 %, Mix 0..100 % (сухой сигнал выровнен по латентности), Link (выход подстраивается под Ceiling). Режимы: Hard, Soft Classic (tanh-колено), Soft Pro (квинтика Эрмита, C2), Tube/Tape (асимметрия плюс DC-фильтр). Оверсэмплинг 1x / 2x / 4x на полуполосных FIR (47 отсчётов), все буферы статические; **HQ Render** принудительно включает 4x при экспорте и баунсе.
* **Master Limiter** (`MasterLimiter.h`): lookahead brickwall (минимум в окне + усреднение: усиление не превышает требуемое ни в одном отсчёте), True Peak (детектор 4x) с запасом 0.15 дБ, 8 стилей (Transparent, Punchy, Dynamic, Allround, Aggressive, Modern, Bus, Safe: время релиза, доля быстрого релиза, окно атаки, подсатурация), Gain 0..+30 dB, Ceiling -12..0 dBTP, Lookahead 0.1..10 мс (до 480 отсчётов), Attack 1..500 мс (ограничен Lookahead, иначе нарушается гарантия brickwall), Release 10..1000 мс, Channel Link Transient и Release 0..100 %, 1:1 Unity Gain, DC-фильтр.
* **Окно плагина**: на кнопках CLIPPER / LIMITER (MIX и SES) одиночный тап включает и выключает (bypass), долгое нажатие открывает окно. В окне ручки `Knob` с плашкой и вводом числа. Клиппер: передаточная кривая и бегущая волна (до: серо-синяя, после: оранжевая, линия Ceiling, `Clipped: -X.X dB`). Лимитер: бегущая волна с красной кривой GR, GR-бар, Out dBTP, Momentary / Short-Term / Integrated LUFS и LRA из Analyzer.
* Все параметры сохраняются в сессии (`master.mfx`). Новая команда `OP_MASTER_FX`, JNI `masterFx` / `masterFxMeters`.
* Тест `desktop/test_master_fx.cpp`: True Peak потолок -1.0 dBTP (независимая 8x-проверка) не превышен; 4x даёт заметно меньше алиасинга, чем 1x; все 8 стилей лимитера и 4 режима клиппера дают конечный выход без щелчков.

## 0.4.0-beta24
* **Copy / Paste клипов**: общий буфер `UiState.clipClipboard`. В меню непустого слота Session — `Copy`; в меню любого слота совместимой дорожки (аудио→аудио, MIDI→MIDI) — `Paste` (через `transferClip(copy = true)`, с параметрами, маркерами и MIDI-нотами).
* **Arrangement**: `Copy`, `Paste` (сразу после выбранного блока, иначе по курсору/сетке), `×4` и `×16` (тиражирование выбранного блока подряд) — в верхней панели и в меню блока. Буфер общий с Session.
* **Bounce → Session**: кнопка `Bounce→Ses` в Arrangement. Диалог: источник (Master или выбранная дорожка/группа), сцена назначения (1..N или новая), куда класть (новая аудио-дорожка или перезапись слота на выбранной аудио-дорожке). Рендерится выделенный диапазон `selStart..selEnd` прямо в клип без записи WAV.

## 0.4.0-beta23c
* **Warp-маркеры**: можно ставить и двигать от самого начала (0.0) до конца клипа. Кнопка `+ Marker` ставит маркер в позицию белого курсора, без курсора (`+ Anchor 0`) в начало клипа. Первый маркер автоматически получает якорь `0 → Start` (как в Ableton), поэтому начало сэмпла остаётся на первой доле, а снейр можно тянуть на вторую. Двойной тап, привязка к транзиенту и перетаскивание работают на всём диапазоне 0..len.
* **Новая иконка**: неоновое дерево со светящимися корнями и 16 листьями на тёмном фоне с бирюзовым свечением.
* **Тач-эргономика**
  * В редакторе клипа (CLP) глобальный TopBar скрыт (+34 dp), в шапке CLP появились ▶/■ и ⏹ (Undo/Redo уже были).
  * Зоны захвата ручек Loop Brace и границ Start/End увеличены до 44 dp в ширину (волна и пианоролл). Loop живёт на верхнем ярусе линейки, Start/End на нижнем, поэтому совпадающие границы не перекрываются.
  * Волна: касание Start / End / Loop Start / Loop End делает границу активной, кнопки `◀ −1/16` и `+1/16 ▶` двигают именно её (если маркер не выбран).
  * Пианоролл: при выборе нот в шапке появляются кнопки с повтором при удержании `◀ ▶` (шаг Grid), `Len− Len+`, `▼ ▲` (полутон или ступень гаммы при Scale Lock).
  * Fine Drag: медленное движение пальца (< 0.1–0.12 dp/мс) идёт с коэффициентом 0.25 для Knob и для границ, петли и маркеров в редакторе волны.

## 0.4.0-beta23b
* **Честный Bounce in Place** (меню слота Session и кнопка Bounce в CLP; новый компактный диалог с выбором хвоста: None / 1 / 2 / 4 / 8 s / Auto). Всегда запекается инструмент + FX 1..4 + channel strip (после FX, до фейдера дорожки), хвост зацикленного клипа заворачивается в начало петли.
  * Аудио-дорожка без других клипов: клип заменяется в том же слоте, FX и strip уходят в обход (не звучат дважды), фейдер и панорама не меняются.
  * MIDI-дорожка без других клипов: дорожка становится аудио (`T_TYPE = 0`), клип в том же слоте, FX в обходе.
  * Если на дорожке есть другие клипы: аудио ложится на новую аудио-дорожку рядом (фейдер, панорама и посылы скопированы), исходный клип в слоте удаляется.
  * Freeze / Flatten остаются в меню дорожки.

## 0.4.0-beta23
* **Loop Brace (Audio и MIDI) + Loop End в движке.** `ClipCfg::loopEnd` (0 = конец клипа): клип зацикливается внутри Loop Start .. Loop End, первый проход идёт с начала клипа, далее возврат в Loop Start (аудио с кроссфейдом 5 мс, MIDI — по нотам). Loop Off игнорирует Loop End. `OP_CLIP_SET` 23, `getClipInfo[25]`, сохраняется в сессии (`loopEnd`).
  * `ClipWarpUi` (волна): двухъярусная линейка 44 dp. Верх — сплошная скобка Loop Start..Loop End с ручками ≥ 26 dp (левый край, правый край, середина двигает всю петлю с сохранением длины, шаг по сетке, двойной тап — Loop On/Off, серая при Off). Низ — флажки Start и End. Warp-маркеры теперь на верхнем крае волны и не пересекаются с линейкой.
  * `NoteEditor` (пианоролл): та же скобка (L/R ручки, перенос петли, двойной тап), флажки S/E внизу.
* **TEL**: `layout`, `sel`, `specChannel`, `slopeIdx`, `vecMode`, `scopeTrack`, `scopePeriods`, `waveSpeed`, `waveMode` сохраняются в `SharedPreferences("treedaw_hud")` сразу при изменении и восстанавливаются в `HudState.init(ctx)`.
* **Браузер BRW: исправлен проводник.** Пикеры Files/Folder/Load audio открываются с `*/*` (Android 11+ скрывал WAV/FLAC/MIDI при нескольких MIME), запуск обёрнут в `runCatching` с сообщением «File picker error», `dialog` сбрасывается до запуска. Если право на папку отозвано (переустановка APK) и список пуст, `Folder…` выбирает папку заново; рядом добавлена кнопка `📂` для смены папки.
* **MIDI .mid**: расширения `mid`/`midi` в браузере; кнопка `Load` загружает `.mid` в выбранный MIDI-слот. JNI `midiParse` (парсер `smf::parse`, до 512 нот, длина округляется вверх до такта, BPM). В меню MIDI-слота Session: `Load .mid…` / `Save .mid…` (`CreateDocument("audio/midi")`).
* **Иконка приложения**: адаптивная векторная (дерево из полос эквалайзера и узлов графа, цифровые корни-дорожки платы), в манифесте `icon` / `roundIcon`.
* Тест `desktop/test_loop_end.cpp` (аудио и MIDI loopEnd, отсутствие щелчков, Loop Off, loopEnd = 0).

## 0.4.0-beta22b (хотфикс)
* **Исправлен вылет** в альбомной ориентации при открытии TEL/PAD: `IllegalArgumentException: Cannot coerce value to an empty range` в `VFader` (`Widgets.kt`). Теперь `VFader` ничего не рисует при размере ≤ 2 px и не падает при любой высоте (`coerceIn(0, max(0, h-10))`, ползунок `min(10, h)`).
* **`computeMix`** пересчитан по реальной высоте колонки микшера с новыми Knob и плашками (Pan 52, плашка 20, кнопки 20, зазоры, Sends 52+2, XF 16+2, фейдер не меньше 44 dp) и с учётом строки статуса над ■. При нехватке места микшер сначала прячет XF, затем Sends, затем переходит в компактный `MiniMixer` без фейдера.
* **Master**: кнопки `Lim` / `Clp` больше не обрезаются; при малой высоте Cue/A·B скрываются, остаются кнопки, фейдер и плашка.
* В движок добавлен задел Loop End (`ClipCfg::loopEnd`, `OP_CLIP_SET` 23, `getClipInfo[25]`); по умолчанию 0 и поведение не меняется (UI будет в beta23).

## 0.4.0-beta22
* **Единая ручка Knob** во всём UI: чёрный корпус с ободком и тенью, серая подложка 270°, яркая шкала и указатель цветом секции (оранжевая / акцент), значение в реальных единицах в плашке под ручкой, под ней название. **Одиночный тап по плашке** открывает `NumEditDialog` (−/+ и быстрые кнопки); двойной тап - значение по умолчанию; у ручки без своего ввода есть запасной ввод в процентах шкалы. Дубль `Knob` из `LiveLayout.kt` удалён (одна сигнатура).
* `ParamRow` теперь рисует ту же ручку; контейнеры Wavetable (`Card`) и инспектор клипа (`ClipParamsRow`) переведены на `FlowColumn`: ячейки с ручками укладываются сеткой, остальные элементы идут колонкой. Слайдер-строки в Wavetable / ClipWarp заменены ручками.
* **Session и Mixer**: Volume с плашкой в dB (−60…+6, шаг 1 / точный 0.1, кнопки `0 dB`, `−6`, `−12`, `−inf`, точная обратная формула `dbToFader`: 0.85 = 0 dB, 1.0 = +6 dB), Pan - ручка (`C`, `L25%`, `R50%`, кнопка Center), Send A/B, Return A/B (Size / Damp / Fdbk / Tone), Master (Cue, X-fade A·B, Drive), фильтр дорожки Freq (Hz) и Res (Q) и Drive - ручки с вводом по тапу на число.
* **Статус дорожки в Session** (над кнопкой ■): pie-сектор прогресса по часовой стрелке, счётчик `такт / всего ×проход`, для клипов короче такта - доли; мигает в очереди; незацикленный клип за 2 такта до конца оранжевеет, за 1 такт краснеет. `Engine::snapshot` отдаёт `rt[t].loops`, `SNAP_TRK = 9` (Engine.h и Native.kt; desktop/main.cpp использует константу). Тест test_snapshot_loops.
* **Аккордовые пэды**: тап играет аккорд не короче ~350 мс; долгое нажатие (вспышка + вибро) записывает аккорд в выбранный MIDI-клип: пустой слот - новый клип на 4 такта, иначе в первый свободный такт после последних нот, длина клипа растёт на такт. Сообщение `Добавлен аккорд … (ступень …) в клип`, пианоролл обновляется.
* CI: `GRADLE_OPTS` с `-Dorg.gradle.workers.max=2` и таймаутами 60 с (защита от 429 Maven Central).

## 0.4.0-beta21b
* **Параметры аудиоклипов при загрузке сессии** (разбор пользователя): `loadAudio(..., onLoaded)` вызывает коллбэк только после попадания клипа в движок; Gain / Transpose / Warp / Len / Start / Loop / Fade / Env и srcBpm применяются в нём, а не до декодирования (раньше загрузка сбрасывала их). Счётчик параллельных загрузок вместо одного флага `busy`.
* **BPM**: проверка после загрузки сверяет реальное значение ядра (`projectCfg`), а не Kotlin-переменную, с повтором `OP_BPM`; раз в секунду UI подтягивает реальный BPM ядра (кроме времени загрузки сессии).
* **Сессия**: после загрузки выполняется проверочный проход - BPM сверяется с движком и при расхождении переотправляется (до 3 попыток), эффекты FX1-4 сверяются по типу и параметрам и досылаются заново, если команды потерялись при загрузке. Код восстановления эффекта вынесен в `applyFxJson`.
* **Найдена причина потери BPM/FX при открытии**: стартовый «чистый проект» (120 BPM, 2 дорожки) запускался в фоне и мог выполниться параллельно с загрузкой сессии (например, если Android пересоздал Activity при возврате из выбора файла) и затирал её. Теперь у проекта есть счётчик поколений и флаг загрузки: запоздавший новый/демо-проект отменяется, автосохранение не пишет во время загрузки. Запись файла сессии идёт в режиме усечения (`wt`), после сохранения показывается BPM.

## 0.4.0-beta21
* **Длинные треки (исправление)**: длина клипа теперь считается по BPM проекта (`round(сек·BPM/60/4)` тактов) для файлов >30 с, без потолка в 16 тактов; потолок длины клипа 32768 долей (8192 тактов); декодер читает до 600 с в ОЗУ-режиме. **Export**: длина по умолчанию = самый длинный клип выбранной сцены, показ `≈ MM:SS`, кнопки Scene / 4 / 8 / 16 bars.
* **Disk Streaming**: файлы дольше 45 с декодируются порциями прямо на диск (`cacheDir/streams/`, планарный float32, 48 кГц, потоковый ресемплер, пики волны 2048 бинов, повторное открытие берёт готовый кэш). Движок отображает файлы через `mmap`, фоновый поток `StreamPrefetcher` подгружает страницы впереди воспроизведения (madvise + touch), аудиопоток ничего не читает с диска. 60-120-минутные треки занимают единицы мегабайт ОЗУ. Тест test_stream: потоковое воспроизведение бит-в-бит равно воспроизведению из ОЗУ, перемотка и петля без щелчков, 10-минутный файл (230 МБ) даёт прирост RSS ≈12 МБ.
* **OTT**: новый эффект (тип 17) - 3-полосный (LR4, кроссоверы 88 Гц / 2.5 кГц) компрессор вверх и вниз с Depth, Time, In/Out, Upward/Downward, усилением полос Low/Mid/High, Dry и сдвигом кроссоверов; панель с живыми столбиками усиления полос.
* **Multi-FX / OTT**: эффект дорожки (тип 18, доступен в FX1-4): 6 модулей (Dist, OTT, Mod = Chorus/Flanger/Phaser, Delay, Reverb, EQ) с произвольным порядком (◀ ▶), 2 LFO (свободные/синхронные), Env Follower и матрица на 8 строк с цветными дугами на ручках. Сохраняется в сессии.
* **Wavetable**: новая вкладка **FX** (та же стойка внутри синтезатора), матрица модуляции расширена до **24 слотов** (цветная точка источника), **MSEG-редактор** для LFO (до 8 точек, ромбики натяжения, тап - добавить, двойной тап - удалить).
* Редактор аудиоклипа: форма волны чёрная на светлой подложке области клипа.
* Тесты: test_ott, test_wt_rack, test_stream; расширенный cfg дорожки (208), переименован namespace `mmap` -> `midimap` (конфликт с `::mmap`).

## 0.4.0-beta20
* **Compressor: внешний Sidechain** (в духе Ableton Live Compressor + Kilohearts Compactor). Выбор источника - любая дорожка проекта (Off / Internal), переключатель **Pre / Post Fader** источника; сигнал источника берётся из буфера текущего чанка (если дорожка обработана раньше) или прошлого 64-сэмплового чанка - циклов нет. **SC-фильтр** (Off / LP / BP / HP, 20 Гц - 10 кГц, Q), кнопка **Listen 🎧** (на выход идёт отфильтрованный сайдчейн), детектор **Peak / RMS / Lookahead (2 мс упреждения)**, сглаживание усиления ~50 мкс - «яма» без щелчков. В карточке рядом с передаточной кривой рисуется **бегущая кривая Gain Reduction** и столбик GR. Тест test_sidechain (кик на дорожке 0 просаживает бас на дорожке 1 ≈ 7 дБ, нет щелчков, фильтр, Listen, детекторы).
* **Wavetable Pro (итерация B)**: третий осциллятор **OSC C** (таблица, Position, Warp, Octave/Semi/Fine, Level; по умолчанию выключен), у каждого осциллятора **режим Wavetable / Granular / Sampler**. **Granular**: Position, Grain size 10-250 мс, Density, Spray, Pitch jitter, Reverse; зёрна с окном Ханна, пул 16 зёрен на осциллятор и голос без аллокаций. **Sampler / Loop**: питч-трекинг от корневой ноты, One-shot / Forward / Ping-Pong, Loop start/end, кроссфейд шва. WAV/MP3 копируется в samples/ проекта, форма волны с перетаскиваемой позицией. **Слой Attack** (сэмпл на старте ноты мимо фильтров, Level/Tune/Length/Follow) и шум с затуханием и срезом. В матрице модуляции новые приёмники: Pos C, Pitch C, Level C, Grain Size, Grain Density, Attack. Тест test_wt_granular (CPU ≈5 % ядра для 8 голосов × 3 гранулятора).
* **Сессия**: теперь сохраняются эффекты FX1-4 (тип, bypass, параметры, сайдчейн), канальная полоса, модуляторы и маршруты (раньше они терялись при загрузке). Фоновое автосохранение «последнего состояния» каждые ~25 с (атомарная запись), предыдущий автосейв копируется в историю при запуске; в меню проекта первым пунктом «Restore auto …».
* Исправлено: `60.dp * 4` в PureSubUi (правка пользователя). cfg дорожки расширен до 208 значений (ext-параметры FX).

## 0.4.0-beta19
* **Pure Sub** - новый инструмент (9-й тип) для клубного низа и 808 (PureSub.h): фазово-стабильный sub (Sine / Triangle / Soft Square / Saturated Sine с морфингом) со строгим **Phase Reset** на каждой ноте и настраиваемой стартовой фазой; **Harm 2** (+октава) и **Harm 3** (октава и квинта) с **H.Tone** для читаемости на динамике телефона; **Punch / 808 Pitch Env** (+0..36 st, спад 5..300 мс); **Sub Drive**, **LPF**, огибающая A/D/S/R; темпо-синхронный **Duck / Pump** (1/4 или 1/8); Mono с легато и Glide; **слой атаки** - загрузка WAV/MP3 (кик, щелчок) с уровнем, высотой, длиной и режимом Follow, копия автоматически сохраняется в samples/ проекта.
* Device Rack: карточка Pure Sub с ручками в единицах (st, ms, Hz) и вторая карточка «SUB · PHASE / DUCK / ATTACK». Параметры сохраняются в сессии (psExt) и доступны для привязки модуляции.
* Движок: `Instrument::beat` (позиция транспорта для синхронных эффектов инструмента), сэмпл-слой для инструментов 5 и 8. Тест test_puresub (фазовый сброс, высота, обертоны, питч-огибающая, слой, Duck, legato, CPU ~1.4 % блока на 4 голоса).


## 0.4.0-beta18
* **Learn TreeDAW**: интерактивный курс (RU/EN) из 11 уроков с SVG-схемами (сетка Session, микшер, модуляция, квинтовый круг, Freeze и др.), кнопками перехода во вкладки DAW и сохранением прогресса. Меню проекта → «Learn TreeDAW…».
* **Квинтовый круг** в окне Harmony: мажорное и минорное кольца, подсветка тоники, субдоминанты (S) и доминанты (D); тап - прослушать аккорд и добавить в прогрессию (при 7th и выше - септаккорд), долгое нажатие - выбрать тональность.
* **Сборка для Ubuntu**: desktop/CMakeLists.txt собирает ядро по маске (Sections.cpp и все новые модули подхватываются автоматически), цель `-DTREEDAW_TESTS=ON` регистрирует все 27 тестов в CTest (`ctest --test-dir build-desktop`); в консольном режиме команда `freeze T on|off`. Исправлен устаревший test_sections (смещение размещений в строке узла).


## 0.4.0-beta17
* **Freeze / Flatten / Bounce in Place** (меню дорожки «Freeze / Flatten…», меню клипа «Bounce in Place…», кнопка Bounce в CLP): рендер MIDI и Audio (и групп) в аудио с выбором области (клип / вся дорожка), хвоста эффектов (нет, 1, 2, 4, 8 с, авто по Reverb/Delay), запекания FX или «сухого» рендера.
  * **Freeze** (обратимо): создаётся дорожка «❄» с аудио, исходная дорожка помечается ❄ и **не обрабатывается движком** (инструмент, FX и клипы пропускаются - экономия CPU). Unfreeze возвращает всё и удаляет аудио-копию; Flatten оставляет только аудио.
  * **Flatten**: клипы заменяются аудио на месте; MIDI-дорожка становится аудио-дорожкой, инструмент отключается; запечённые FX обходятся; группа заменяется аудио-дорожкой.
  * Хвост петли: для зацикленных клипов хвост накладывается на начало петли (шов без щелчка), для одноразовых входит в длину клипа.
  * Заморозка сохраняется в сессии. Движок: параметр дорожки Frozen, JNI bounce2, тесты t34 (freeze) и t35 (хвост).


## 0.4.0-beta16
* **Detail View** (нижняя панель, кнопка DEV или двойной тап по клипу / заголовку дорожки): переключатель **CLIP / DEVICE** в правом нижнем углу. CLIP - редактор выбранного клипа (волна с Warp или пианоролл) под сеткой Session, обновляется при выборе другого слота; DEVICE - стойка устройств выбранной дорожки (в том числе аудио). Высота панели меняется протяжкой за ручку, **⤢** разворачивает вид на весь экран (CLP или COD), **⤡** возвращает его в шторку. COD для аудиодорожек теперь показывает стойку устройств.
* **Пианоролл**: тоника - яркая полоса на всю ширину, строки гаммы светлее, остальные тёмные; клавиатура обычная (белые светлые, чёрные тёмные), принадлежность к гамме - цветная полоска у правого края клавиши (тоника - оранжевая, остальные - голубая); кнопка **SCALE** оставляет на сетке только ноты гаммы (и уже занятые высоты); названия нот на самих нотах при высоте строки от 13 dp.
* **Пресеты Strudel**: 30 жанровых пресетов (Phonk, Trap, DnB, Tech House, Techno, Dubstep, UK Garage, Lo-Fi, Synthwave, Funk, Prog House, Psytrance) с рекомендуемым BPM в названии; раздел «Жанры / Genres» с кнопками Try в обоих справочниках. Источник - desktop/presets.py. WavetableUi: правка из CI (import detectVerticalDragGestures).


## 0.4.0-beta15
* **Device Rack** (вкладка COD): горизонтальная стойка [Инструмент] → [FX 1..4] → [Track] с крупными ручками (тяни вверх/вниз, двойной тап - по умолчанию, долгое нажатие - ввод цифрами), значения в реальных единицах (Гц, дБ, мс, :1).
* **Модуляция в один тап**: у модулятора M1..M4 кнопка «→», затем тяните любую ручку (инструмент, FX, Volume/Pan/Send) - глубина и цветная дуга вокруг ручки; тап по ручке ставит ±50 % или убирает привязку. Живые индикаторы выхода модуляторов.
* **Интерактивные графики**: Filter (X Cutoff, Y Resonance, кривая по режиму), EQ (три точки), Compressor/Gate (передаточная кривая и живой индикатор Gain Reduction), Delay и Reverb.
* **Wavetable**: кнопка Expand ⤢ (полноэкранный режим), вертикальный свайп по графику таблицы меняет Position, страница ручек с привязкой LFO 1-4 / Env 2-3 в матрицу с цветными дугами.
* Движок: измерители Gain Reduction и выходов модуляторов (getFxMeters), тест t33.


## 0.4.0-beta14
* **Единый экран CLP для Audio и MIDI** (по эргономике Live под сенсор): шапка с Undo/Redo, Loop, Crop, ×2 Loop и кнопкой сворачивания инспектора (волна или ноты получают всю ширину); слева сворачиваемый инспектор одинаковых блоков Clip (Length, Start, Loop Start, Transpose, Gain/Velocity) и Launch / Next Actions. На вкладке COD остались Strudel-терминал и стойка устройств, ноты открываются кнопкой «Открыть ноты в CLP».
* **MIDI-клип получил Start и Loop Start** (движок): клип стартует с ноты Start, после конца петли возвращается в Loop Start; Crop для MIDI обрезает ноты вне Start..End, сдвигает к нулю и укорачивает выступающие; ×2 Loop учитывает Start; Gain клипа масштабирует velocity; запись нот с Start. Исправлена ошибка округления в конце петли MIDI-клипа, из-за которой клип мог «залипнуть» на последней доле после первого прохода.
* **Новый пианоролл**: единый холст с собственной прокруткой; **щипок двумя пальцами** меняет ширину долей и высоту клавиш (10-36 dp) независимо, центр щипка двигает вид; **FOLD** оставляет только высоты с нотами и ноты гаммы; режимы **DRAW** (тап ставит ноту, протягивание задаёт длину, ручка справа, долгое нажатие удаляет) и **SELECT** (рамка, группа двигается и растягивается целиком, панель −12 / +12 / Legato / Quantize / Dup / Del); шторка **VEL** - velocity рисуется пальцем по выделенным нотам или по всем; **линейка** с барами, скобкой петли и крупными флажками **S / E / L**, затемнение вне региона и до Loop Start; **мини-карта**.

## 0.4.0-beta13
* **Wavetable - новый синтезатор** (шестой тип инструмента, собственный код по публичному описанию принципа работы wavetable-синтеза): 2 осциллятора с морфингом позиции по таблице (кадры 2048 точек, 8 mip-уровней без алиасинга), Sub (sine/tri/square/saw), шум с цветом, Unison до 16 голосов (detune, blend, stereo spread, random phase), 8 режимов Warp (Bend ±, Sync, Mirror, Squeeze, FM, RM), 2 фильтра (LP/HP/BP/Notch/Peak/Comb, serial/parallel, drive, key tracking), 3 огибающих, 4 LFO (свободные или по темпу, 8 форм, рисуемая 32-точечная, fade, retrigger), матрица модуляции на 16 слотов (11 источников, 19 целей), mono/legato + glide, транспонирование, 6 стартовых пресетов.
* **Таблицы**: 8 встроенных (Basic Shapes, PWM Sweep, Digital Sweep, Vowels, Metal FM, Growl, Glass Bell, Organ Draw) + 8 пользовательских слотов. Импорт любого WAV/MP3: режим Frames (нарезка на кадры 2048/1024/512/256 или авто) и Spectral (спектральная морфинг-таблица на 64 кадра). График формы и спектра (тап переключает вид).
* Все параметры - с ручным вводом чисел; состояние синтезатора и таблицы сохраняются в сессии (кадры целиком, 16 бит).
* **Редактор таблиц**: рисование формы волны пальцем, правка гармоник 1-64 столбцами, фигуры Sine/Tri/Saw/Square, Smooth/Invert/Mirror/No DC, Undo; кадры: ◀ ▶, + / − кадр, Morph между первым и последним. Встроенные таблицы копируются в пользовательский слот; «Новая таблица» в пустом слоте. Правка идёт в звук сразу (copy-on-write в движке).

## 0.4.0-beta11
* **Демо переписано по референсу** (Dec175): 175 BPM, F, интро - только бочка (1 и 11-я 16-я) с рулад-филлом; дроп - длинный саб F1 с паузами под бочку/снейр и ходом C-D-C# в конце 4 тактов, снейр на 5 и 13 + клэп, открытый хэт на 9, ghost-ноты по тактам (как в 8-тактовом цикле референса), настроенные стабы F4/D5/A5 на снейрах; дроп 2 добавляет тихие 16-е и шейкер. Спектр близок к референсу (саб ~60 %, середина ~4 %).
* **Master Clipper** (мягкий клиппер перед лимитером; Drive 0…18 дБ): кнопка CLIPPER в мастер-полосе микшера (с ползунком Drive) и «Clip» в сессии. В демо включён (+6 дБ). Master Volume, Limiter и Clipper теперь сохраняются в сессии.
* **Bounce**: диагностика (отдельные сообщения: отменён / нулевая длина / нет целевого трека / внутренняя ошибка), перехват исключений, гарантированный сброс индикатора, обновление клипов и выбор нового клипа после успеха.

## 0.4.0-beta10
* **Новое демо (175 BPM, F minor)**: взрослая гармония Fm9 – Dbmaj9 – Bbm9 – C7b9 вместо детской прогрессии; разреженный синкопированный лид без «песенки» (паузы, длинные ноты, тёмный фильтр); арпеджио 3-3-2 в средней октаве вместо звенящих 16-х; ударные с ghost-снейрами, акцентами хэта, открытым хэтом, клэпом и шейкером, вариации бочки по тактам; бас с октавными прыжками и паузами.
* **Баланс**: в старом демо 52–60 % энергии было ниже 100 Гц, а середина 4–8 %. Теперь саб ~40 %, середина заметно слышна, пик 0,67 (запас по лимитеру). Скрипты анализа: `desktop/demo_render.cpp`, `desktop/demo_seq.cpp`.

## 0.4.0-beta9
* **Пиано-ролл переделан под прямые жесты, без предварительного тапа**: потянул ноту — она двигается (с сохранением точки захвата, а не прыжком к пальцу); потянул правый край ноты (подсвечен светлой полосой) — меняется длина; тап по пустому — новая нота; перетаскивание по пустому месту прокручивает; долгое нажатие по ноте — удалить. Раньше жест двигал ноту только после неудачного старта и длину изменить было нельзя.
* Выбранная нота обведена белым; кнопки `Del`, `Dup` (копия следом), `V−`/`V+` (velocity ±10). Сетка `Grid` 1/4, 1/8, 1/16, 1/32 (по умолчанию 1/16). Новая нота берёт длину последней изменённой.
* Правки нот входят в Undo/Redo (↶ ↷, Ctrl+Z).

## 0.4.0-beta8
* **Undo / Redo** (↶ ↷ в верхней панели и в редакторе клипа, Ctrl+Z / Ctrl+Y / Ctrl+Shift+Z): параметры клипов, Warp-маркеры, Trim/Length, громкость/пан/посылы/Mute/Solo/XF, BPM. Протаскивание ползунка = один шаг. 100 шагов.
  Не отменяются (история клипа очищается): Crop, Duplicate Loop, удаление клипа, загрузка/запись нового звука, Strudel/Harmony-запись.
* **Loop Start** (отдельно от Clip Start): голубой флажок в нижней половине линейки, перетаскивание с шагом 1/16, кнопка «Петля тут», числовой ввод. Первый проход идёт с начала клипа, затем петля возвращается в Loop Start.
* **Fade / Xfade** (0…50 мс) на стыке петли и конце не зацикленного клипа, **Fade In** (0…200 мс) при запуске. Сохраняются в сессии.
* Тесты: `desktop/test_loop_fade.cpp`.

## 0.4.0-beta7
* **Аудио-поток без xrun**: причина найдена профайлингом на хосте (`desktop/test_perf.cpp`): поиск стыка WSOLA (`findBest`, `estimatePeriod`) делал сотни тысяч интерполированных чтений за один блок, и в блоке со стартом нового окна нагрузка вырастала в 7-12 раз против средней (CPU 25% в среднем, но пики выше бюджета блока, отсюда xrun). Теперь отсчёты читаются один раз в плоские массивы, дальше чистая арифметика по float: пик блока упал с ~2.0 до ~0.3 мс при тех же результатах (тест `test_warp` без изменений). Вызов `getXRunCount` убран из аудио-колбэка (читает UI). Размер буфера по умолчанию ≈21 мс (Normal), выбор Low / Normal / Safe, буфер сам растёт после xrun.
* **Диалог «Аудио-поток»**: тап по `CPU` в верхней панели: среднее и пик нагрузки блока, число блоков >70% бюджета, xrun, размер колбэка / burst / буфера, выбор размера буфера (сохраняется).
* **Ручной ввод чисел** в параметрах клипа (Source BPM, Start, Length, Transpose, Detune, Gain): тап по значению открывает окно с полем, шагами и кнопками ÷2 / ×2 / «=Project».
* **Source BPM 20…420** (движок и UI), проверено для всех режимов Warp (`desktop/test_range.cpp`: конечный звук, слышимый уровень, нет пиков CPU).
* **÷2 / ×2 для длины аудиоклипа** (×2 ограничен концом файла) и для Source BPM.
* **Редактор волны**: масштаб щипком двумя пальцами (до ×128, вокруг центра пальцев), прокрутка перетаскиванием, мини-карта, адаптивная сетка и подписи (бит / такт), детализация волны по видимому диапазону (`waveformRange`), привязка маркеров к видимой сетке. Жесты в одном обработчике, значения читаются через `rememberUpdatedState`, поэтому перетаскивание флажков Start/End больше не прерывается.
* **Обрезка клипа**: тап по волне ставит курсор; `◀ Начало тут` / `Конец тут ▶` обрезают клип по курсору (маркеры пересчитываются).
* **Session**: колонки дорожек растягиваются при малом числе дорожек (длинные имена клипов), микшер подстраивается под высоту (сетка сохраняет минимум 4 строки; при нехватке места пропадают XF и Sends, затем микшер становится мини-версией), кнопка `FOC` скрывает нижние панели и возвращает их, прогресс петли в слоте толще, шкала дБ крупнее.


## 0.4.0-beta6
* **Справочник Strudel (RU/EN)**: кнопка «Guide / Справка» в редакторе кода открывает локальный HTML (`assets/strudel_guide_ru.html` / `_en.html`, язык по настройке приложения) в WebView с тёмным фоном: логика циклов, таблица мини-нотации (`~ *2 /2 !3 @3 ? (3,8)`), генераторы, методы, барабаны и тембры. Кнопка «Try / Попробовать» у каждого из 42 примеров через `@JavascriptInterface` вставляет код в редактор, закрывает справку и запускает клип. Хост-тест `desktop/test_guide.cpp` компилирует все примеры обоих файлов движком Strudel и проверяет совпадение RU/EN. Генератор страниц: `desktop/gen_guide.py`.
* **Warp: настоящий WSOLA** (`Warp.h`, без выделений памяти в аудио-потоке). Стык окон выбирается по максимуму нормированной кросс-корреляции в окрестности ±256..384 сэмпла (грубый поиск с прореживанием + уточнение на полной частоте). Окна устроены так, что сумма подъёма и спада строго равна 1: громкость не проседает и нет «гребёнки». **Beats**: транзиенты клипа (`Slicer.h` + точная привязка до сэмпла, `slicer::refine`) лежат в `ClipCfg`; при прохождении атаки голос стартует прямо на ней (если под атакой тишина, без подъёма вообще; иначе подъём 1 мс с доводкой фазы), старые голоса гаснут комплементарно. **Tones**: окно кратно периоду основного тона (автокорреляция). **Complex**: окно 3072 с длинным кроссфейдом. **Texture**: гранулярный режим со случайным сдвигом. **Re-Pitch**: шаг строго bpm / srcBpm, при равных темпах побитово совпадает с Off. Тест `desktop/test_warp.cpp`: синус и удары при 0.75x и 1.35x (RMS, высота тона, щелчки, число и положение атак, Re-Pitch/Beats = Off).
* **Редактор клипа:** серые метки транзиентов (тап превращает в жёлтый Warp-маркер), флажки с зоной захвата 28 dp над волной, флажки **Start** и **End** на линейке (перетаскивание), переключатель **Loop**, **Crop** (данные обрезаются по Start..End) и **Duplicate Loop** (длина x2, для MIDI копируются ноты), панель маркера: −1/16, +1/16, Snap to Transient, Delete Marker, Reset Warping. Тест `desktop/test_clip_edit.cpp`.
* **Темп:** тап по числу BPM всегда открывает ввод (свайп убран), рядом кнопки − и + (тап 1.0 BPM, удержание плавно по 0.1). В диалоге пресеты 90/110/120/128/140/175 и шаги −1 / −0.1 / +0.1 / +1.
* **Перемещение клипов:** в меню слота Session: Move Up ↑ / Move Down ↓ (обмен с соседним слотом), Move to… / Copy to… (выбор дорожки и сцены; аудио только на аудио-дорожки, MIDI на MIDI), выбранный слот с рамкой 2 dp. Ссылки Arrangement и дерева секций переписываются вслед за клипом. В Arrangement блоки тянутся и по времени (с привязкой к сетке), и по вертикали на совместимую дорожку (подсветка цели), кнопки ◀ Snap / Snap ▶ сдвигают выбранный блок на линию сетки.
* **Анализаторы:** в Spectrum режим **M+S** (Mid основной кривой и полупрозрачная кривая Side фиолетовым, раздельное сглаживание и пик-холд), в Waveform переключатель **3-Band Color / Mid / Side** (Mid и Side-колонки (L−R)/2 считает аудио-поток), в режимах ONE и QUAD подписи частот (50, 100, 200, 500, 1k, 2k, 5k, 10k, 20k) и дБ (0, −12, −24, −36, −48, −60; у Waveform 0, −6, −12, −24). Тест `desktop/test_midside.cpp`.

## 0.4.0-beta5
* **Экспорт MIDI** (☰ → Export MIDI): стандартный MIDI-файл Type 1 из C++ (`MidiFile.h`): служебная дорожка с темпом, размером и названием, по дорожке на каждый MIDI-трек с именами; ударные (имя содержит drum/kick) идут на канал 10. Источник: Arrangement (весь или выбранный диапазон) или сцены Session подряд, клипы зацикливаются на длину секции. Тест `desktop/test_midi_file.cpp` пишет файл, читает его обратно и сверяет каждую ноту.
* **Quick Stems Bundle** (☰ → Quick Stems Bundle): одним нажатием все активные дорожки (+ `00_Mix`) выбранного диапазона Arrangement или сцены в папку `Music/MiniDAW/TreeDAW_<дата-время>/NN_<дорожка>.wav`.
* **Внешние MIDI-контроллеры и MIDI Learn** (☰ → MIDI input / Learn): `android.media.midi` принимает USB и Bluetooth клавиатуры. Ноты играют на выбранной MIDI-дорожке, CC123 - All Notes Off. Learn: выберите область (Track / Return A / Return B / Master), нажмите Learn у параметра и покрутите ручку, следующий CC привяжется к параметру из реестра `Params.h`. Один параметр - один контроллер. Привязки сохраняются в сессии. Таблица `MidiMap.h` без блокировок, тест `desktop/test_midi_map.cpp`.
* **Audio → MIDI** (`AudioToMidi.h`, кнопка в настройках аудиоклипа): Melody (нарезка + автокорреляция высоты, опционально привязка к тональности проекта) и Drums (Kick 36 / Snare 38 / Hat 42 по транзиентам и спектральному центроиду). Тест `desktop/test_audio_midi.cpp`.
* **Генеративное дерево:** у секции есть *Repeats* (сколько проходов играть) и *Chance* (шанс перейти в случайную дочернюю ветку; у листа - вернуться к родителю), детерминированный ГСЧ с seed на каждый запуск. **Макро при входе:** до 4 на секцию, плавный glide (в долях) Filter / Send A / Send B / Volume выбранной дорожки. Тест `desktop/test_generative.cpp`.

## 0.4.0-beta4
* **Чистый старт:** приложение открывается пустым проектом (1 аудио-дорожка, 1 MIDI-дорожка, 8 сцен, 120 BPM). Демо «Rest of» (175 BPM, F minor) осталось: ☰ → Load Demo Project. Есть и ☰ → New blank project.
* **Подсказки RU / EN:** переключатель ☰ → Lang (по умолчанию язык системы, выбор запоминается). Режим «?», Info-панель, подсказки ручек и реестр `Params.h` (`hintText`, JNI `paramHint`) работают на обоих языках; тест `desktop/test_params_hints.cpp`.
* **Tree Arrangement (вкладка TRE):** нелинейное дерево секций до 64 узлов (`Sections.cpp`, без аллокаций в аудио-потоке). Launch, Queue (смена в конце фразы; дочерний Fill играет перед сменой), Branch (параллельная ветка на ближайшем такте с сохранением позиции), Fill по удержанию, One-Shot с возвратом в родителя, масштаб темпа узла. UI: дерево с отступами, + Branch / + Variant / + Fill, Capture → Node, сохранение в сессию. Тест `desktop/test_sections.cpp`.
* **Аккордовые пэды I-VII** (кнопка PAD): диатонические трезвучия / септ- / нонаккорды тональности проекта на выбранной MIDI-дорожке, сдвиг по октавам.
* **Портретный режим** (< 640 dp): Session по 4 дорожки с банками, компактная колонка сцен, нижняя панель транспорта и запуска сцен одной рукой.
* **Сохранение сэмплов в проект:** аудиоклипы без исходного файла (запись, bounce, стемы) пишутся в WAV (`samples/` в данных приложения), Sampler-дорожки пересобираются из клипов при загрузке, параметры инструментов сохраняются в сессии.

## 0.4.0-beta3
* **Анализаторы переработаны** (идеи по мотивам обзора MiniMeters; код собственный, измерения теперь считает C++ `Meters.h`). Модули: **Spectrum** (L+R, L, R, M, S; наклон 0/3/4.5/6 дБ/окт; пик-холд; самая громкая частота с нотой и центами; целевая кривая из снимка спектра или из файла-референса), **Spectrogram**, **Waveform** (история 5/10/20 с, цвет по трём полосам), **Loudness** (Momentary, Short-term, Integrated, LRA, PLR, True Peak, пики и RMS L/R, Crest), **Stereometer** (Scaled, Linear, Lissajous, цвет точек по полосам, корреляция, баланс, ширина), **Oscilloscope** (подстройка под тон: окно кратно периоду) и **VU**.
* Раскладки панели TEL: BAR (полоса, касание модуля открывает его), ONE (модуль с настройками), QUAD (4 модуля). **REC 10 s / 60 s + SAVE WAV**: запись последних секунд мастера в 32-bit float WAV. Тест `desktop/test_meters.cpp`.
* Сборка: `@set:JvmName("setBpmState")` для `UiState.bpm` (конфликт `setBpm`), workflow без `android-actions/setup-android` (sdkmanager берётся из `$ANDROID_HOME`).

## 0.4.0-beta2
* **Режим сэмплера аудиоклипа** (механика Simpler): в панели клипа блок SAMPLER MODE. Режимы: Classic (клавиши транспонируют от корня, цикл), One-Shot (нота проигрывает весь сэмпл), Slice (клавиши C1 и выше запускают слайсы). Нарезка по транзиентам (с чувствительностью), по сетке 1/4, 1/8, 1/16 доли или на N равных регионов (до 64). Кнопка **→ Sampler track** создаёт MIDI-дорожку с Sampler, который делит буфер с клипом без копирования; в режиме Slice пишется MIDI-клип по одной ноте на слайс, и петля играет как оригинал.
* Sampler: новые параметры Mode, End, Gate (Trigger - играть до конца, Gate - обрывать по note off), короткий фейд конца слайса без щелчка. Тест `desktop/test_sampler.cpp`.

## 0.4.0-beta1
* **Демо-сет "Rest of"** (приветствие) переписан под референс-трек: 175 BPM, F minor, Fm - Db - Ab - Eb. Шесть сцен: Intro, Build, Drop, Break, Drop 2, Outro; треки Drums (2-step drum&bass), Bass, Lead, Pad, Arp и аудио-райзер. Уровни выровнены (инструменты раньше были на 15-25 дБ тише барабанов): громкость SubSynth/FM/Pluck поднята на 5-6 дБ, фейдеры демо подобраны замером. Тест `desktop/test_demo.cpp`.
* **Тональность проекта**: по умолчанию F minor (меняется в пианоролле и в Harmony, сохраняется в сессии). Пианоролл подсвечивает гамму, тонику, приглушает ноты вне лада; **Scale Lock** притягивает новые и перетаскиваемые ноты к гамме, кнопка **FIT** подгоняет весь клип.
* **Harmony** (меню ☰): диатонические аккорды тональности (трезвучия, септ-, нон-, ундецим-, терцдецим-аккорды) с функциями T/S/D и прослушиванием; прогрессии римскими цифрами или символами (ii7 V7 Imaj7, V7/V, bVII, subV7, Am7:2); пресеты; голосоведение без параллельных квинт и октав; арпеджио, ритмы, бас; запись в MIDI-клип; анализ клипа (тональность, аккорды, функции, каденция, параллельные квинты/октавы).
* Движок теории `Theory.h` (UI-поток, чистый C++, JNI `theory*`); тест `desktop/test_theory.cpp`.
* Ориентир по темам теории: M. Hewitt, "Harmony for Computer Musicians" (текст книги не используется, реализация собственная).

## 0.3.0-beta
* Интерфейс: серая тема в стиле Ableton Live 11 по умолчанию (меню ☰ → Theme переключает на Sci-Fi HUD); яркие заголовки дорожек, Return A/B и Master; поиск в браузере; панель анализаторов остаётся тёмной.
* Свободный поворот экрана (fullSensor). В узком портретном режиме браузер занимает основную область, нижняя панель скрыта.
* Звук: вывод Oboe Shared + буфер 4 burst + LatencyTuner; микрофон открывается только при Arm / Monitor = In; анализаторы считаются только пока открыта панель TEL; опрос движка ~30 Гц.
* Файлы: Files… (системный проводник, несколько файлов) и Folder…; Strudel-клипы стартуют в режиме Synced.
* Диагностика: сообщения об ошибках теперь видны; лог падения Kotlin копируется в буфер обмена при следующем запуске; в CI при падении загружается артефакт build-reports.
* Режим подсказок «?» и значения ручек при вращении.
* История версий: автосохранение сессии при сворачивании (10 последних), восстановление из меню ☰.
* Исправлено: `@Composable`-лямбды в меню (ломали сборку Kotlin).

## Огибающие клипов (идея из Nota, собственная реализация)
* Для аудио-клипа: Env = Off / Fade In / Fade Out / Duck / Tremolo / Gate и глубина Env Depth; считается в движке по позиции в такте без щелчков, значение всегда в [1-depth, 1].
* Сессия (JSON) теперь сохраняет также legato, launchQ, release, loop, reverse, detune, start, env, envDepth.
* Тест `desktop/test_envelope.cpp`.

## Движок, этап 1 (в 0.3.0-beta)
* `treedaw_api.h/.cpp`: чистый C ABI ядра (create/process/cmd/snapshot/param). JNI стал тонкой обёрткой; десктоп и тесты используют тот же интерфейс.
* `Params.h`: единый реестр параметров (25 штук) со стабильными ID, диапазонами, значениями по умолчанию, единицами и подсказками; форматирование значений для UI (`Native.paramFormat`), нормализованная установка для MIDI Learn и жестов.
* Тест `desktop/test_capi.cpp`: уникальность ключей, ID, форматирование, команды через ABI меняют звук.

## Движок, стабильность звука на Android
Аудит по рекомендациям Oboe/Android (callback без блокировок, отключение устройств, xrun, фокус, фоновая работа):
* Отключили наушники / Bluetooth / сменили маршрут: поток переоткрывается с повторами (12 попыток по 250 мс), вход восстанавливается, если был включён. Раньше при неудаче звук пропадал до перезапуска.
* Запуск при недоступном устройстве больше не заканчивается тишиной: открытие повторяется в фоне.
* Потерянный вход (гарнитуру выдернули): определяется по серии ошибок чтения и открывается заново.
* Защита выхода: NaN/Inf (из-за обратной связи фильтров, реверба, дилея или битого сэмпла) раньше оставались в состоянии эффектов навсегда. Теперь блок обнуляется, эффекты сбрасываются, выход жёстко ограничен [-1, 1]. Тест `desktop/test_robust.cpp` падает без этой защиты и проходит с ней.
* Счётчик xrun в верхней панели (`xrun N`) - видно, когда звук глитчит из-за нагрузки; сообщение о срабатывании защиты.
* Аудиофокус: звонок, будильник или другое приложение останавливают транспорт.
* Приложение свернуто: микрофон закрывается (Android всё равно отдаёт фоновому приложению тишину), при возврате открывается снова.
* Тест `desktop/test_capi.cpp`: реестр параметров и команды через C ABI.

## Дальше (движок)
Этап 2: граф модуляции (LFO, Steps, ADSR, Env Follower, Macro). Этап 3: огибающие внутри клипа, MIDI Learn.

## Live-11 layout pass
- Top bar: Follow, Draw, loop cluster (Loop start / Loop switch / Punch / Loop length as bar.beat.16th drag fields).
- Arrangement: Follow scrolls the view with the playhead.
- Clip View: Live-style property strip (Clip / Sample / Gain-Pitch) above the waveform.
- Tunnel visualizer redrawn after the reference recording: perspective rings of glowing dots on radial spokes (spectrum drives dot size), radial streaks, periodic wire "web" phase, bright core with ring, slow multi-colour palette cycle (modes: mixed / cool / warm).
- Clip View: the Live-style property strip is also shown for MIDI clips (Start / Length / Loop, Velocity / Transpose).
- Synced with repo beta44.3 (Multiband/Mid-Side Rack, Capture Automation, macro curves, Return envelope clips, Live-style browser, arrangement headers); tests updated for FX_COUNT 26; new test_mb_rack.
- Widgets: hover highlight on buttons, dropdown arrow on choosers.
- Detail View: third mode MIX (mixer in the bottom panel) and a thin bottom bar with Clip / Device / Mix buttons that open the panel without leaving Session/Arrangement.
- Arrangement: Live-style ruler labels (1, 1.2, 1.2.3 depending on zoom) and track-lane grid with bar/beat/16th lines plus alternating shading.
- Device cards: Live-style header with round activator (power) and title bar; FX bypass moved to the circle.

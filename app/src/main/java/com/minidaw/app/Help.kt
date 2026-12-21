package com.minidaw.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Режим подсказок ("?"): нажатие на кнопку или ручку ничего не меняет, а показывает карточку с описанием. */
object Help {
    var on by mutableStateOf(false)
    var card by mutableStateOf<String?>(null)
    var infoOpen by mutableStateOf(true)
    var hoverTitle by mutableStateOf<String?>(null)
    var hoverDesc by mutableStateOf<String?>(null)
    private var stamp by mutableIntStateOf(0)
    val version get() = stamp

    fun hover(title: String, desc: String? = null) {
        hoverTitle = title
        hoverDesc = desc ?: describe(title)
    }
    fun clearHover(title: String) {
        if (hoverTitle == title) { hoverTitle = null; hoverDesc = null }
    }

    /** key -> (RU, EN) */
    private val dict: Map<String, Pair<String, String>> = mapOf(
        "☰" to ("Меню проекта: новая сессия, демо, открыть/сохранить JSON, экспорт WAV, язык подсказок." to "Project menu: new project, demo, open/save JSON, export WAV, hint language."),
        "Tap" to ("TAP: темп считается по среднему интервалу последних нажатий. Диапазон 20-300 BPM." to "TAP: tempo is set from the average interval of the last taps. Range 20-300 BPM."),
        "♩" to ("Метроном (Click): акцентированный клик на каждую долю. Включается только для прослушивания, в экспорт не попадает." to "Metronome (Click): accented click on every beat. For monitoring only, it is not rendered into exports."),
        "■" to ("Stop: остановка транспорта. Двойное нажатие возвращает на 1.1.1." to "Stop: halts the transport. Press twice to return to 1.1.1."),
        "●" to ("Запись: в верхней панели - Global Record (запись действий в Arrangement); на дорожке - Arm (готовность записи с микрофона / входа)." to "Record: in the top bar - Global Record (captures your actions into the Arrangement); on a track - Arm (ready to record from the mic / input)."),
        "ALT" to ("ALT-запуск: клип стартует в режиме Synced (с текущей фазы такта) и не сбивает сетку других дорожек." to "ALT launch: the clip starts Synced (from the current bar phase) without disturbing the grid of other tracks."),
        "Capture" to ("Capture: сохранить играющие клипы в новую сцену." to "Capture: store the clips that are playing into a new scene."),
        "Stop All" to ("Остановить все клипы (по текущему квантованию)." to "Stop all clips (at the current quantization)."),
        "Limiter" to ("Master Limiter: защита от цифрового клиппинга на выходе. Включён - громкость не превысит 0 dBFS." to "Master Limiter: protects the output from digital clipping. When on, the level never exceeds 0 dBFS."),
        "Lim" to ("Master Limiter: защита от цифрового клиппинга на выходе. Включён - громкость не превысит 0 dBFS." to "Master Limiter: protects the output from digital clipping. When on, the level never exceeds 0 dBFS."),
        "A" to ("Crossfader Assign A: дорожка слышна, когда кроссфейдер смещён к A. Для Send - это Return A (Reverb)." to "Crossfader Assign A: the track is heard when the crossfader leans to A. For Sends this is Return A (Reverb)."),
        "–" to ("Crossfader Assign: дорожка вне кроссфейдера (звучит всегда)." to "Crossfader Assign: the track is not affected by the crossfader (always audible)."),
        "B" to ("Crossfader Assign B: дорожка слышна, когда кроссфейдер смещён к B. Для Send - это Return B (Delay)." to "Crossfader Assign B: the track is heard when the crossfader leans to B. For Sends this is Return B (Delay)."),
        "S" to ("Solo: слушать только эту дорожку. Диапазон: вкл / выкл." to "Solo: listen to this track only. Range: on / off."),
        "In" to ("Monitor In: вход (микрофон) всегда слышен на этой дорожке. Осторожно: возможна обратная связь с динамиком." to "Monitor In: the input (mic) is always audible on this track. Careful: speaker feedback is possible."),
        "Auto" to ("Monitor Auto: вход слышен только когда дорожка вооружена (Arm)." to "Monitor Auto: the input is audible only while the track is armed."),
        "Off" to ("Monitor Off: вход не слышен. Запись при этом работает." to "Monitor Off: the input is silent. Recording still works."),
        "Files…" to ("Выбрать аудиофайлы через системный проводник (Downloads, SD). Затем ▶ - прослушать, Load - в выбранный слот." to "Pick audio files with the system file picker (Downloads, SD). Then ▶ to audition and Load to put one into the selected slot."),
        "Folder…" to ("Открыть папку целиком и ходить по подпапкам." to "Open a whole folder and browse its subfolders."),
        "+Audio" to ("Добавить аудио-дорожку (до 128)." to "Add an audio track (up to 128)."),
        "+MIDI" to ("Добавить MIDI/инструментальную дорожку." to "Add a MIDI / instrument track."),
        "+Group" to ("Добавить групповую дорожку." to "Add a group track."),
        "+ scene" to ("Добавить сцену (сцен может быть до 128)." to "Add a scene (up to 128 scenes)."),
        "SES" to ("Вид SESSION: сетка клипов." to "SESSION view: the clip grid."),
        "ARR" to ("Вид ARRANGE: линейная аранжировка и автоматизация." to "ARRANGE view: linear arrangement and automation."),
        "Beats (slices)" to ("Beats: сэмпл режется по транзиентам, каждый слайс играет со скоростью 1.0x от своей атаки, поэтому удары остаются чёткими при любом темпе. Envelope: длина звучащей части слайса (100 = целиком), →| один проход с затуханием, ⇄ хвост идёт туда-обратно." to "Beats: the sample is cut at its transients and every slice plays at 1.0x from its attack, so hits stay sharp at any tempo. Envelope: audible length of a slice (100 = whole), →| one pass then fade, ⇄ the tail ping-pongs."),
        "Complex" to ("Complex: растяжение с фиксацией на транзиентах - атака ударных запускается точно по метке и не смазывается, тональные хвосты тянутся гладко, пред-эха нет." to "Complex: time-stretch with transient locking - drum attacks start exactly on their mark and are not smeared, tonal tails stretch smoothly, no pre-echo."),
        "Complex Pro" to ("Complex Pro: как Complex плюс сохранение формант. Formants 0..100 % держит тембр голоса, баса и живых инструментов при сдвиге Transpose; Envelope - ширина сглаживания спектральной огибающей. Даёт задержку около 32 мс." to "Complex Pro: Complex plus formant preservation. Formants 0..100 % keeps the timbre of voice, bass and live instruments when Transpose shifts the pitch; Envelope sets how wide the spectral envelope is smoothed. Adds about 32 ms of latency."),
        "Formants" to ("Formants: доля коррекции спектральной огибающей в Complex Pro (0 = форманты едут вместе с высотой, 100 % = остаются на месте)." to "Formants: how much of the spectral-envelope correction Complex Pro applies (0 = formants move with the pitch, 100 % = they stay put)."),
        "Set" to ("Set: ставит границу (Start, Loop или End) в позицию курсора на волне, а если курсора нет - в позицию воспроизведения." to "Set: puts the boundary (Start, Loop or End) at the wave cursor, or at the playhead when there is no cursor."),
        "▶ Start" to ("Start ▶: точка старта клипа; может стоять левее петли - вступление играется один раз, затем звучит Loop Brace." to "Start ▶: where the clip starts; may sit left of the loop - the intro plays once, then the Loop Brace repeats."),
        "End ◀" to ("End ◀: конец клипа; при выключенном Loop клип здесь останавливается." to "End ◀: end of the clip; with Loop off the clip stops here."),
        "TUNNEL" to ("TUNNEL: визуализатор «The Rabbit Hole TEST V 1.1» - эллиптический туннель, питается спектром выбранного источника TEL (MST, дорожка или Follow Sel). Бас пульсирует масштабом, середина вращает и смещает центр, верха меняют цвет с пурпурного на зелёный. Двойной тап / двойной клик - во весь экран; Esc, Back, ✕ или ещё один двойной тап - назад." to "TUNNEL: the \"The Rabbit Hole TEST V 1.1\" visualiser - an elliptical tunnel driven by the spectrum of the TEL source (MST, a track or Follow Sel). Bass pulses the scale, mids rotate it and swing the centre, highs shift the colour from purple to green. Double-tap / double-click for full screen; Esc, Back, ✕ or another double-tap returns."),
        "44.1 kHz" to ("Частота файла экспорта: 44.1 или 48 кГц. Движок всегда считает на 48 кГц, для 44.1 включается ресемплинг с антиалиасинг-фильтром (~20 кГц)." to "Export file rate: 44.1 or 48 kHz. The engine always runs at 48 kHz; 44.1 kHz uses resampling with an anti-aliasing filter (~20 kHz)."),
        "CLP" to ("Вид CLIP/WARP: волна клипа, маркеры, Warp." to "CLIP/WARP view: clip waveform, markers, Warp."),
        "MIX" to ("Вид MIXER: микшер, эффекты." to "MIXER view: mixer and effects."),
        "COD" to ("Вид SYNTH/CODE: инструменты и Strudel-код." to "SYNTH/CODE view: instruments and Strudel code."),
        "TRE" to ("Вид TREE: дерево секций. Секция = набор клипов с длиной; ▶ запуск сразу, Q - смена в конце фразы (перед ней играет дочерний Fill), ⇄ - прыжок на параллельную ветку на ближайшем такте с сохранением позиции, FILL - сбивка, пока держите палец." to "TREE view: the section tree. A section is a set of clips with a length; ▶ launches now, Q switches at the end of the phrase (a child Fill plays before it), ⇄ jumps to a parallel branch on the next bar keeping the position, FILL plays a fill while you hold it."),
        "PAD" to ("Аккордовые пэды I-VII тональности проекта: держите пэд - звучит аккорд на выбранной MIDI-дорожке. Triad / 7th / 9th и сдвиг по октавам." to "Chord pads I-VII of the project key: hold a pad to play the chord on the selected MIDI track. Triad / 7th / 9th and octave shift."),
        "TREE ▶" to ("Включить режим дерева секций вместо линейной аранжировки." to "Switch the playback mode to the section tree instead of the linear arrangement."),
        "Capture → Node" to ("Захватить играющие сейчас клипы Session в новый узел дерева." to "Capture the clips playing in Session into a new tree node."),
        "+ Root" to ("Новая корневая секция." to "New root section."),
        "+ Branch" to ("Дочерняя ветка выбранной секции." to "Child branch of the selected section."),
        "+ Variant" to ("Вариант выбранной секции (копия с ссылкой на оригинал), для переключения Branch." to "A variant of the selected section (a copy linked to the original), for Branch switching."),
        "+ Fill" to ("Сбивка: дочерний узел короткой длины. Играет перед сменой секции (Q) или по удержанию FILL." to "Fill: a short child node. Plays before a section change (Q) or while FILL is held."),
        "BAR" to ("Панель анализаторов в виде полосы." to "Analyzer panel as a strip."),
        "ONE" to ("Один анализатор крупно, с настройками." to "One analyzer shown large, with its settings."),
        "QUAD" to ("Четыре анализатора одновременно." to "Four analyzers at once."),
        "BRW" to ("Браузер файлов слева." to "File browser on the left."),
        "DEV" to ("Нижняя панель Info / Device." to "Bottom Info / Device panel."),
        "I/O" to ("Секция входа/выхода под сеткой." to "Input/output section under the grid."),
        "SND" to ("Показать посылы Send A / B." to "Show the Send A / B controls."),
        "XF" to ("Показать кроссфейдер." to "Show the crossfader."),
        "VOL" to ("Показать фейдеры громкости." to "Show the volume faders."),
        "TEL" to ("Телеметрия: спектр, LUFS, векторскоп. Анализаторы считаются только пока панель открыта (экономит CPU)." to "Telemetry: spectrum, LUFS, vectorscope. Analyzers run only while the panel is open (saves CPU)."),
        "\u2192 Sampler track" to ("Создаёт MIDI-дорожку с Sampler, в который передан этот аудиоклип. Slice режет клип на слайсы (клавиши от C1) и пишет MIDI-клип, который играет петлю как оригинал." to "Creates a MIDI track with a Sampler holding this audio clip. Slice cuts the clip into slices (keys from C1) and writes a MIDI clip that plays the loop like the original."),
        "LOCK" to ("Scale Lock: новые и перетаскиваемые ноты притягиваются к ближайшей ноте выбранной гаммы (по умолчанию F minor). Выключите для хроматики." to "Scale Lock: new and dragged notes snap to the nearest note of the chosen scale (F minor by default). Turn it off for chromatic work."),
        "FIT" to ("Подогнать все ноты клипа под гамму: нота вне лада сдвигается к ближайшей ноте гаммы." to "Fit all notes of the clip to the scale: an out-of-key note moves to the nearest scale note."),
        "⊡" to ("Capture MIDI: ретроспективная запись. Движок помнит последние 256 нот-событий, даже если запись не была включена; тап превращает сыгранное в MIDI-клип." to "Capture MIDI: retrospective recording. The engine remembers the last 256 note events even when you were not recording; tap to turn what you played into a MIDI clip."),
        "Export to Clip" to ("Harmony Engine: записать прогрессию из 8 слотов в выбранный MIDI-клип (с расположением и Voice Leading)." to "Harmony Engine: write the 8-slot progression into the selected MIDI clip (with voicing and Voice Leading)."),
        "Voice Leading" to ("Voice Leading: каждый следующий аккорд расставляется так, чтобы голоса двигались минимально." to "Voice Leading: each next chord is voiced so the voices move as little as possible."),
        "Borrowed" to ("Borrowed: пэды берут аккорды из параллельного лада (заимствованные аккорды)." to "Borrowed: the pads take chords from the parallel mode (borrowed chords)."),
        "EDIT" to ("Редактор прогрессии Harmony Engine: выберите слот и тапните пэд, чтобы записать аккорд в слот (8 слотов)." to "Harmony Engine progression editor: pick a slot and tap a pad to store its chord (8 slots)."),
        "CLR" to ("Очистить все 8 слотов прогрессии." to "Clear all 8 progression slots."),
        "DEL" to ("Удалить аккорд из выбранного слота прогрессии." to "Delete the chord in the selected progression slot."),
        "RUN" to ("MIDI Tools: применить выбранный инструмент (генератор или трансформацию) к клипу во временном предпросмотре." to "MIDI Tools: run the selected tool (generator or transform) on the clip as a preview."),
        "ROLL" to ("MIDI Tools: показать результат в пианоролле до подтверждения." to "MIDI Tools: show the result in the piano roll before committing."),
        "COMMIT" to ("MIDI Tools: записать результат в клип (отменяется Undo)." to "MIDI Tools: write the result into the clip (undoable)."),
        "Stems" to ("Поканальный рендер стемов из Arrangement: каждая дорожка в отдельный WAV, с общим хвостом." to "Per-track stem render from the Arrangement: one WAV per track, with a shared tail."),
        "PRE" to ("Send PRE: посыл снимается до фейдера и панорамы (после insert-эффектов). Громкость дорожки на посыл не влияет. Автоматизация: track.preA / track.preB." to "Send PRE: the send is tapped before the fader and pan (after the inserts). Track level does not affect it. Automation: track.preA / track.preB."),
        "POST" to ("Send POST: посыл снимается после фейдера и панорамы (по умолчанию). Автоматизация: track.preA / track.preB." to "Send POST: the send is tapped after the fader and pan (default). Automation: track.preA / track.preB."),
        "Dly" to ("Track Delay: -100..+100 мс. Перетаскивание по горизонтали - значение, двойной тап - 0. Минус работает через PDC: остальные дорожки задерживаются на компенсирующее время. Автоматизация: track.delay." to "Track Delay: -100..+100 ms. Drag horizontally to set, double-tap resets to 0. Negative values use PDC: the other tracks are delayed by the compensating time. Automation: track.delay."),
        "≈" to ("Sound Similarity: сравнить этот файл с остальными в текущей папке (длительность, crest, ZCR, спектр). Список сортируется по % сходства." to "Sound Similarity: compare this file with the others in the current folder (duration, crest, ZCR, spectrum). The list is sorted by % match."),
        "≈ ✕" to ("Сбросить сортировку по сходству и вернуть обычный порядок файлов." to "Reset the similarity sort and restore the normal file order."),
        "Follow Sel" to ("Осциллограф следует за выбранной дорожкой (сигнал после её FX и фейдера). Без выбора показывается Master." to "The scope follows the selected track (signal after its FX and fader). With no selection it shows Master."),
        "MST" to ("Источник осциллографа: Master." to "Scope source: Master."),
        "Clear" to ("Очистить список выбранных файлов." to "Clear the list of picked files."),
        "CLIP" to ("Clip View: редактор аудиоклипа (волна, Warp-маркеры, транспозиция) или MIDI-клипа (Piano Roll, велосити)." to "Clip View: audio clip editor (waveform, Warp markers, transpose) or MIDI clip editor (Piano Roll, velocity)."),
        "DEVICE" to ("Device View: цепочка инструментов и эффектов выбранной дорожки, макросы и модуляция." to "Device View: instrument and audio effect chain for the selected track, macros and modulation."),
        "MIX" to ("Mixer View: уровни, панорама, посылы Send A/B и роутинг всех дорожек." to "Mixer View: levels, panning, Send A/B and routing across all tracks."),
        "FOC" to ("Focus Mode: сворачивает боковые панели, оставляя максимум места для рабочей области." to "Focus Mode: collapses side panels to maximize workspace area."),
        "⤢" to ("Развернуть текущую вкладку на весь экран." to "Expand the current view to full screen."),
        "✕" to ("Скрыть нижнюю панель Detail View." to "Hide the bottom Detail View panel."),
        "+FX" to ("Добавить аудиоэффект в конец цепочки выбранной дорожки." to "Add an audio effect to the end of the selected track chain."),
        "Macro" to ("Macro Controls (1–8): назначьте несколько параметров устройств на одну ручку с кривыми отклика." to "Macro Controls (1–8): map multiple device parameters to a single knob with response curves.")
    )

    fun describe(key: String): String = dict[key]?.let { if (Lang.ru) it.first else it.second } ?: when {
        key.toIntOrNull() != null -> L("Номер дорожки = Track Activator: нажатие включает/выключает (Mute) дорожку.", "Track number = Track Activator: tap to switch the track on/off (Mute).")
        else -> L("Кнопка «$key».", "Button \"$key\".")
    }

    fun show(text: String) { card = text; stamp++ }
}

/** Плашка внизу: подсказка, живое значение ручки или сообщение об ошибке. */
@Composable
fun HelpOverlay(ui: UiState) {
    val ui_msg = ui.message
    LaunchedEffect(Help.version) { if (Help.card != null) { delay(if (Help.on) 7000 else 1500); Help.card = null } }
    LaunchedEffect(ui_msg) { if (ui_msg != null) { delay(4500); if (ui.message == ui_msg) ui.message = null } }
    val text = Help.card ?: ui_msg
    Box(Modifier.fillMaxSize()) {
        if (text != null) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp).widthIn(max = 520.dp).background(Pal.panel).border(1.dp, if (Help.card != null) Pal.orange else Pal.red).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(text, color = Pal.text, fontSize = 12.sp)
        }
    }
}

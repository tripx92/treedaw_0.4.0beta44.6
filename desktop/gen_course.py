# -*- coding: utf-8 -*-
# Генератор интерактивного курса «Learn TreeDAW» (RU/EN): уроки с SVG-схемами, кнопками перехода во вкладки DAW и сохранением прогресса (localStorage).
import html, sys, os
OUT = sys.argv[1]
CSS = """
:root{--bg:#1E1E1E;--p:#262626;--p2:#333;--ln:#454545;--tx:#E6E6E6;--dim:#9A9A9A;--or:#FF764D;--gr:#7CD992;--cy:#5CC8E8;--ye:#F2D04B}
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
html,body{margin:0;background:var(--bg);color:var(--tx);font-family:Roboto,Arial,sans-serif;font-size:15px;line-height:1.5}
body{padding:12px 14px 70px;max-width:860px;margin:0 auto}
h1{font-size:21px;color:var(--or);margin:6px 0 2px} h2{font-size:17px;margin:0 0 6px;color:var(--or)}
.dim{color:var(--dim)} .bar{height:8px;background:var(--p2);border-radius:4px;margin:8px 0 12px;overflow:hidden}.bar div{height:100%;background:var(--gr);width:0}
.lesson{background:var(--p);border:1px solid var(--ln);border-radius:8px;padding:10px 12px;margin:10px 0}
.lesson.done{border-color:var(--gr)} .lesson summary{cursor:pointer;font-size:16px;color:var(--tx);list-style:none} .lesson summary::before{content:"▸ ";color:var(--or)} .lesson[open] summary::before{content:"▾ "}
ol{padding-left:20px;margin:6px 0} li{margin:3px 0}
svg{width:100%;max-width:560px;height:auto;display:block;margin:8px auto;background:#161616;border:1px solid var(--ln);border-radius:6px}
.btns{display:flex;flex-wrap:wrap;gap:6px;margin:8px 0}
button{min-height:38px;border:0;border-radius:5px;padding:0 12px;font-size:13px;font-weight:bold;color:#111;background:var(--or)}
button.sec{background:var(--p2);color:var(--tx)} button.ok{background:var(--gr)} button:active{filter:brightness(1.25)}
code{background:var(--p2);padding:1px 5px;border-radius:3px;color:var(--ye);font-size:13px;font-family:monospace}
.tip{border-left:3px solid var(--cy);padding:2px 8px;margin:6px 0;color:#cfe}
"""
def svg_grid():
    o=['<svg viewBox="0 0 560 200">']
    cols=['#FF764D','#7CD992','#5CC8E8','#F2D04B']
    for c in range(4):
        for r in range(4):
            x=20+c*100; y=20+r*40; on = (c,r) in [(0,0),(1,1),(2,0)]
            o.append('<rect x="%d" y="%d" width="92" height="32" rx="3" fill="%s" opacity="%s"/>'%(x,y,cols[c],'1' if on else '.35'))
            if on: o.append('<path d="M%d %dl12 7-12 7z" fill="#000"/>'%(x+8,y+9))
    o.append('<text x="430" y="40" fill="#9A9A9A" font-size="13">tracks →</text><text x="430" y="62" fill="#9A9A9A" font-size="13">scenes ↓</text><rect x="500" y="20" width="40" height="150" rx="3" fill="#333"/><text x="506" y="100" fill="#E6E6E6" font-size="12">Scene</text></svg>')
    return ''.join(o)
def svg_flow(labels, accent='#FF764D'):
    n=len(labels); w=560/n; o=['<svg viewBox="0 0 560 110">']
    for i,l in enumerate(labels):
        x=i*w+6; o.append('<rect x="%.0f" y="30" width="%.0f" height="50" rx="5" fill="#262626" stroke="%s"/>'%(x,w-24,accent))
        o.append('<text x="%.0f" y="60" fill="#E6E6E6" font-size="12" text-anchor="middle">%s</text>'%(x+(w-24)/2,html.escape(l)))
        if i<n-1: o.append('<path d="M%.0f 55h14" stroke="#9A9A9A" stroke-width="2"/><path d="M%.0f 50l8 5-8 5" fill="none" stroke="#9A9A9A" stroke-width="2"/>'%(x+w-22,x+w-16))
    o.append('</svg>'); return ''.join(o)
def svg_circle():
    import math
    maj=["C","G","D","A","E","B","F#","Db","Ab","Eb","Bb","F"]; mi=["Am","Em","Bm","F#m","C#m","G#m","D#m","Bbm","Fm","Cm","Gm","Dm"]
    o=['<svg viewBox="0 0 300 300">']
    for i in range(12):
        a=math.radians(-90+30*i)
        col='#FF764D' if i==0 else ('#5CC8E8' if i==11 else ('#F2D04B' if i==1 else '#333'))
        o.append('<circle cx="%.1f" cy="%.1f" r="21" fill="%s"/><text x="%.1f" y="%.1f" font-size="14" text-anchor="middle" fill="%s">%s</text>'%(150+112*math.cos(a),150+112*math.sin(a),col,150+112*math.cos(a),155+112*math.sin(a),'#000' if col!='#333' else '#E6E6E6',maj[i]))
        o.append('<circle cx="%.1f" cy="%.1f" r="16" fill="%s" opacity=".6"/><text x="%.1f" y="%.1f" font-size="11" text-anchor="middle" fill="%s">%s</text>'%(150+68*math.cos(a),150+68*math.sin(a),col,150+68*math.cos(a),154+68*math.sin(a),'#000' if col!='#333' else '#E6E6E6',mi[i]))
    o.append('<text x="150" y="154" text-anchor="middle" fill="#E6E6E6" font-size="12">C major</text></svg>'); return ''.join(o)
def svg_knob():
    return ('<svg viewBox="0 0 560 130"><rect x="20" y="20" width="160" height="90" rx="5" fill="#262626" stroke="#FF764D"/><text x="100" y="40" fill="#FF764D" font-size="12" text-anchor="middle">LFO  M1  →</text>'
            '<path d="M30 80q15-30 30 0t30 0t30 0t30 0" fill="none" stroke="#FFB000" stroke-width="2"/><circle cx="360" cy="65" r="30" fill="none" stroke="#333" stroke-width="6"/>'
            '<path d="M335 82a30 30 0 0 1-3-30" fill="none" stroke="#FF764D" stroke-width="6"/><path d="M342 38a32 32 0 0 1 50 6" fill="none" stroke="#FFB000" stroke-width="3"/>'
            '<text x="360" y="118" fill="#E6E6E6" font-size="12" text-anchor="middle">Cutoff</text><path d="M185 65h140" stroke="#FFB000" stroke-width="2" stroke-dasharray="5 4"/></svg>')
def svg_mixer():
    o=['<svg viewBox="0 0 560 150">']
    for i in range(4):
        x=30+i*95; o.append('<rect x="%d" y="14" width="30" height="110" rx="3" fill="#333"/><rect x="%d" y="%d" width="30" height="%d" rx="3" fill="#7CD992"/><text x="%d" y="142" fill="#9A9A9A" font-size="11">T%d</text>'%(x,x,124-(50+i*12),50+i*12,x+8,i+1))
        o.append('<circle cx="%d" cy="30" r="6" fill="#5CC8E8"/>'%(x+50))
    o.append('<text x="420" y="30" fill="#5CC8E8" font-size="12">Send A / B → Return</text><text x="420" y="60" fill="#E6E6E6" font-size="12">Crossfader A ⇄ B</text><rect x="420" y="70" width="120" height="8" rx="4" fill="#333"/><circle cx="480" cy="74" r="8" fill="#FF764D"/></svg>')
    return ''.join(o)
def svg_freeze():
    return ('<svg viewBox="0 0 560 150"><rect x="20" y="20" width="150" height="40" rx="5" fill="#262626" stroke="#FF764D"/><text x="95" y="45" fill="#E6E6E6" font-size="12" text-anchor="middle">MIDI + Synth + FX</text>'
            '<path d="M170 40h60" stroke="#9A9A9A" stroke-width="2"/><text x="200" y="32" fill="#9A9A9A" font-size="11" text-anchor="middle">render</text>'
            '<rect x="235" y="20" width="150" height="40" rx="5" fill="#262626" stroke="#5CC8E8"/><text x="310" y="45" fill="#E6E6E6" font-size="12" text-anchor="middle">Audio ❄ (+tail)</text>'
            '<text x="95" y="90" fill="#9A9A9A" font-size="11" text-anchor="middle">Freeze: CPU off, Unfreeze restores</text><text x="310" y="90" fill="#9A9A9A" font-size="11" text-anchor="middle">Flatten: only audio remains</text></svg>')
def svg_delay():
    return ('<svg viewBox="0 0 560 150"><text x="20" y="22" fill="#9A9A9A" font-size="11">Track A  Dly -10 ms</text><rect x="20" y="30" width="200" height="22" rx="3" fill="#FF764D"/>'
            '<text x="20" y="72" fill="#9A9A9A" font-size="11">Track B  PDC +10 ms</text><rect x="40" y="80" width="200" height="22" rx="3" fill="#5CC8E8"/>'
            '<path d="M20 28v100M40 28v100" stroke="#9A9A9A" stroke-dasharray="3 3"/><text x="300" y="45" fill="#E6E6E6" font-size="12">PRE: до фейдера / before fader</text>'
            '<text x="300" y="68" fill="#E6E6E6" font-size="12">POST: после фейдера / after fader</text><rect x="300" y="85" width="100" height="14" rx="7" fill="#333"/><circle cx="318" cy="92" r="8" fill="#F2D04B"/><text x="412" y="96" fill="#F2D04B" font-size="12">PRE</text></svg>')
def svg_tel():
    return ('<svg viewBox="0 0 560 130"><rect x="20" y="15" width="250" height="95" rx="4" fill="#0b0b0b" stroke="#454545"/><path d="M30 62q20-40 40 0t40 0t40 0t40 0t40 0" fill="none" stroke="#5CC8E8" stroke-width="2"/>'
            '<text x="30" y="30" fill="#9A9A9A" font-size="11">SCOPE: MST | T1.. | Follow Sel</text><rect x="300" y="15" width="240" height="95" rx="4" fill="#0b0b0b" stroke="#454545"/>'
            '<path d="M310 105v-20l12-30 10 40 12-60 12 70 14-40 16 30 20-10v20z" fill="#FF764D" opacity=".7"/><text x="310" y="30" fill="#9A9A9A" font-size="11">FFT 1K | 2K | 4K | 8K</text></svg>')
# (id, ru title, en title, svg, [(ru step, en step)...], [(tab, ru label, en label)...], tip ru, tip en)
LESSONS = [
 ('session','Сессия: сетка клипов','Session: the clip grid',svg_grid(),
  [('Каждый столбец - дорожка, каждая строка - сцена. В слот помещается один клип.','Each column is a track, each row a scene. A slot holds one clip.'),
   ('Тап по слоту выбирает клип, кнопка ► запускает его. Дорожка играет один клип за раз.','Tap a slot to select it, ► launches it. A track plays one clip at a time.'),
   ('Кнопка сцены справа запускает целую строку.','The scene button on the right launches the whole row.'),
   ('Долгое нажатие по слоту открывает меню: загрузка, дублирование, перемещение.','Long-press a slot for the menu: load, duplicate, move.')],
  [('session','Открыть SES','Open SES')],'Глобальное квантование (Quant) выравнивает запуск по такту или доле.','Global quantisation (Quant) aligns launches to the bar or beat.'),
 ('record','Запись аудио и MIDI','Recording audio and MIDI',svg_flow(['Arm ●','пустой слот','Запись','Петля']),
  [('Нажмите ● Arm на дорожке, затем на пустой слот - запись начнётся по квантованию.','Press ● Arm on a track, then an empty slot - recording starts on the quantise grid.'),
   ('Повторное нажатие завершает запись, клип сразу зацикливается.','Press again to stop; the clip loops immediately.'),
   ('На MIDI-дорожке ноты можно играть с экранной клавиатуры или внешнего контроллера.','On a MIDI track play from the on-screen keys or an external controller.')],
  [('session','К сессии','To Session')],'Metronome включается кнопкой Click.','Turn the metronome on with Click.'),
 ('clip','Клип: волна, Warp и петля','Clip: waveform, warp and loop',svg_flow(['Start','Loop Start','Loop End','Warp']),
  [('Откройте клип во вкладке CLP или в нижней панели Detail View.','Open a clip in CLP or the Detail View panel below the grid.'),
   ('Флажки S / E / L задают Start, End и Loop Start. Двойной тап по волне ставит Warp-маркер.','Flags S / E / L set Start, End and Loop Start. Double-tap the wave to add a warp marker.'),
   ('Transpose, Gain и режим Warp находятся в инспекторе слева.','Transpose, Gain and Warp mode are in the inspector on the left.'),
   ('Loop Brace - полоса над волной цвета дорожки (серая, если Loop выключен): тяните края или всю скобу. Треугольники ▶ Start и End ◀ задают вход и конец клипа; кнопки Set ставят границу в позицию курсора или плейхеда.','The Loop Brace above the wave takes the track colour (grey when Loop is off): drag either edge or the whole brace. The triangles ▶ Start and End ◀ set where the clip begins and ends; Set puts a boundary at the cursor or playhead.'),
   ('Серые треугольники ▼ - найденные транзиенты; тап делает маркер жёлтым (закреплённым), повторный тап возвращает серый.','Grey triangles ▼ are detected transients; tap one to pin it as a yellow warp marker, tap it again to release it.'),
   ('Beats режет сэмпл по транзиентам и играет слайсы со скоростью 1.0x (Envelope, →| или ⇄). Complex фиксирует атаки без пред-эха. Complex Pro добавляет Formants и Envelope для сохранения тембра при Transpose.','Beats slices at transients and plays each slice at 1.0x (Envelope, →| or ⇄). Complex locks attacks without pre-echo. Complex Pro adds Formants and Envelope to keep the timbre while you Transpose.'),
   ('Сетка показывает такты вида 1.1.1. Первый и последний маркеры - якоря начала и конца; если первый маркер сдвинут вправо, до него тишина, а звук начинается ровно с маркера.','The grid shows bars as 1.1.1. The first and last markers are start and end anchors; if the first marker is moved right there is silence before it and the sound starts exactly at the marker.')],
  [('clip','Открыть CLP','Open CLP')],'Двойной тап по клипу открывает Detail View внизу экрана.','Double-tap a clip to open Detail View at the bottom.'),
 ('midi','Пианоролл','Piano roll',svg_flow(['DRAW','SELECT','VEL','FOLD / SCALE']),
  [('DRAW: тап ставит ноту, протяжка задаёт длину, долгое нажатие удаляет.','DRAW: tap adds a note, drag sets its length, long-press deletes.'),
   ('SELECT: рамка выделяет группу, её можно двигать, растягивать и квантовать.','SELECT: a lasso selects a group to move, stretch and quantise.'),
   ('Щипок двумя пальцами меняет масштаб по осям. FOLD и SCALE оставляют только нужные строки.','Pinch to zoom each axis. FOLD and SCALE keep only the rows you need.'),
   ('Подсветка показывает тональность: тоника яркая, ноты гаммы светлее. Root и Scale задаются в проекте и общие для всех клипов.','Highlighting shows the key: bright tonic, lighter scale rows. Root and Scale are project-wide and shared by all clips.')],
  [('clip','Ноты в CLP','Notes in CLP')],'Кнопка LOCK прижимает ноты к гамме.','LOCK snaps notes to the scale.'),
 ('mixer','Микшер, посылы и кроссфейдер','Mixer, sends and crossfader',svg_mixer(),
  [('Фейдер - громкость, Pan - панорама, S - соло, кружок номера - выключение дорожки.','Fader is volume, Pan is panning, S is solo, the number toggles the track.'),
   ('Send A уходит на Reverb, Send B - на Ping-Pong Delay в такт темпу.','Send A feeds the Reverb, Send B the tempo-synced Ping-Pong Delay.'),
   ('Crossfader смешивает дорожки A и B по кривой равной мощности.','The crossfader blends A and B tracks with a constant-power curve.')],
  [('mixer','Открыть MIX','Open MIX')],'Мастер-лимитер защищает от клиппинга.','The master limiter protects from clipping.'),
 ('rack','Device Rack и модуляция','Device Rack and modulation',svg_knob(),
  [('Во вкладке COD (или DEVICE в Detail View) инструмент и четыре эффекта стоят в ряд.','In COD (or DEVICE in Detail View) the instrument and four effects sit in a row.'),
   ('Нажмите → у модулятора M1..M4 и протяните любую ручку: появится цветная дуга глубины.','Press → on a modulator M1..M4 and drag any knob: a coloured depth arc appears.'),
   ('Графики Filter, EQ и компрессора управляются пальцем.','Filter, EQ and compressor graphs respond to touch.')],
  [('code','Открыть COD','Open COD')],'Wavetable: Expand открывает полноэкранный режим.','Wavetable: Expand opens full screen.'),
 ('strudel','Strudel-код','Strudel code',svg_flow(['s("bd sn")','мини-нотация','ноты MIDI','клип']),
  [('На MIDI-дорожке пишите паттерны кодом: s() для барабанов, note() и n() для мелодий.','On a MIDI track write patterns as code: s() for drums, note() and n() for melodies.'),
   ('Меню Presets содержит жанровые заготовки с рекомендуемым BPM.','The Presets menu has genre starters with a recommended BPM.'),
   ('Freeze → MIDI превращает код в обычные ноты.','Freeze → MIDI turns the code into regular notes.')],
  [('code','Открыть COD','Open COD'),('strudel','Справочник Strudel','Strudel guide')],'Ctrl+Enter или EVAL перезапускает код без остановки.','Ctrl+Enter or EVAL re-evaluates without stopping.'),
 ('harmony','Гармония и квинтовый круг','Harmony and the circle of fifths',svg_circle(),
  [('Внешнее кольцо - мажорные тональности, внутреннее - параллельные миноры.','The outer ring holds major keys, the inner ring their relative minors.'),
   ('Соседи тоники: слева субдоминанта (S), справа доминанта (D) - так выглядят самые близкие аккорды.','Neighbours of the tonic: subdominant (S) on the left, dominant (D) on the right - the closest chords.'),
   ('Тап по сегменту играет аккорд и добавляет его в прогрессию, долгое нажатие выбирает тональность.','Tap a segment to hear the chord and add it to the progression; long-press sets the key.'),
   ('Кнопка → Clip записывает прогрессию в выбранный MIDI-клип.','The → Clip button writes the progression into the selected MIDI clip.')],
  [('harmony','Открыть Harmony','Open Harmony')],'Выбирайте аккорды соседних сегментов - они звучат связно.','Chords from neighbouring segments sound connected.'),
 ('harmeng','Harmony Engine и Capture MIDI','Harmony Engine and Capture MIDI',svg_flow(['Пэд I-VII','Voicing','Chord/Strum/Arp','Export']),
  [('Задайте Root и Scale проекта. На MIDI-дорожке откройте карточку Harmony Engine: 8 пэдов диатоники играют аккорды выбранной тональности.','Set the project Root and Scale. On a MIDI track open the Harmony Engine card: 8 diatonic pads play chords of the key.'),
   ('Extension: Triad, 7th, 9th, 11th; Borrowed берёт аккорды из параллельного лада. Расположение: Close, Drop 2, Open, Bass+Chord; Voice Leading сводит движение голосов к минимуму.','Extension: Triad, 7th, 9th, 11th; Borrowed takes chords from the parallel mode. Voicing: Close, Drop 2, Open, Bass+Chord; Voice Leading keeps voice motion minimal.'),
   ('Режимы: Chord, Strum, Arp, Pulse. Детектор показывает имя звучащего аккорда, «Тональность из клипа» определяет Root и Scale по нотам клипа.','Modes: Chord, Strum, Arp, Pulse. The detector names the sounding chord; Key from Clip finds Root and Scale from the clip notes.'),
   ('EDIT: выберите слот и пэд - так собирается прогрессия из 8 слотов. Export to Clip записывает её в MIDI-клип.','EDIT: pick a slot and a pad to build an 8-slot progression. Export to Clip writes it into the MIDI clip.'),
   ('Сыграли удачную идею без записи? Нажмите ⊡ Capture MIDI: буфер на 256 событий превратится в клип.','Played a good idea without recording? Press ⊡ Capture MIDI: the 256-event buffer becomes a clip.')],
  [('harmony','Открыть Harmony','Open Harmony'),('code','Открыть COD','Open COD')],'Scale Lock и подсветка гаммы в пианоролле используют тот же Root / Scale.','Scale Lock and the piano-roll scale highlight use the same Root / Scale.'),
 ('miditools','MIDI Tools и Swing / Groove','MIDI Tools and Swing / Groove',svg_flow(['Generate','Transform','RUN / ROLL','COMMIT']),
  [('В редакторе нот нажмите TOOLS. Генераторы: Rhythm, Seed, Euclid. Трансформации: Arp, Strum, Humanize, Connect, Ornament, Split.','In the note editor press TOOLS. Generators: Rhythm, Seed, Euclid. Transforms: Arp, Strum, Humanize, Connect, Ornament, Split.'),
   ('RUN применяет инструмент во временной копии, ROLL показывает результат, COMMIT записывает его в клип (можно отменить).','RUN applies the tool to a temporary copy, ROLL shows the result, COMMIT writes it to the clip (undoable).'),
   ('Swing и Groove (8 пресетов, Amount) задаются в проекте и действуют на все MIDI-клипы при воспроизведении.','Swing and Groove (8 presets, Amount) are project-wide and apply to every MIDI clip on playback.')],
  [('clip','Открыть CLP','Open CLP')],'Bake groove записывает грув в сами ноты.','Bake groove writes the groove into the notes.'),
 ('arr','Arrangement и дерево секций','Arrangement and section tree',svg_flow(['Intro','Verse','Drop','Outro']),
  [('Arrangement записывает ваши запуски клипов на линейную шкалу.','Arrangement records your clip launches on a linear timeline.'),
   ('Дерево секций (TRE) - нелинейная аранжировка: секции, варианты, сбивки и переходы.','The section tree (TRE) is a non-linear arrangement: sections, variants, fills and transitions.')],
  [('arrange','Открыть ARR','Open ARR'),('tree','Открыть TRE','Open TRE')],'Запись в Arrangement включается кнопкой REC.','Arrangement recording is switched on with REC.'),
 ('delay','Track Delay и PRE / POST посылы','Track Delay and PRE / POST sends',svg_delay(),
  [('Внизу линейки MIXER найдите Dly: перетаскивайте по горизонтали (-100..+100 мс), двойной тап сбрасывает в 0.','At the bottom of a MIXER strip find Dly: drag horizontally (-100..+100 ms), double-tap resets to 0.'),
   ('Отрицательная задержка работает через PDC: остальные дорожки задерживаются на компенсирующее время, а выбранная звучит раньше.','Negative delay uses PDC: all other tracks are delayed by the compensating time, so the chosen track sounds earlier.'),
   ('Рядом с Send A / B переключатель POST / PRE. PRE снимает сигнал до фейдера: посыл остаётся, даже если громкость дорожки на нуле.','Next to Send A / B toggle POST / PRE. PRE taps before the fader: the send stays even when the track level is zero.'),
   ('Delay, Send A Pre и Send B Pre доступны как лейны автоматизации в Arrangement и как цели MIDI Learn.','Delay, Send A Pre and Send B Pre are automation lanes in Arrangement and MIDI Learn targets.')],
  [('mixer','Открыть MIX','Open MIX'),('arrange','Открыть ARR','Open ARR')],'Нужно «подтянуть» дорожку вперёд - ставьте отрицательный Dly.','To pull a track earlier, use a negative Dly.'),
 ('tel','Браузер ≈ и анализаторы TEL','Browser ≈ and TEL analyzers',svg_tel(),
  [('В браузере (BRW), в режиме обзора папки, нажмите ≈ у образца: файлы только этой папки сортируются по сходству, рядом - процент. ≈ ✕ сбрасывает.','In the browser (BRW), in folder mode, press ≈ on a sample: only the files of this folder are sorted by similarity with a % badge. ≈ ✕ resets.'),
   ('Панель TEL: у осциллографа выберите источник - MST, любую дорожку или Follow Sel (следует за выбранной дорожкой).','TEL panel: on the scope pick the source - MST, any track or Follow Sel (follows the selected track).'),
   ('Режим TUNNEL («The Rabbit Hole TEST V 1.1»): перспективный туннель на спектре выбранного источника - бас пульсирует масштабом, середина вращает и смещает центр, верха переливают пурпур в зелень. Двойной тап (двойной клик) по визуализатору разворачивает TEL на весь экран; повторный двойной тап, ✕, Esc или Back возвращают.','TUNNEL mode ("The Rabbit Hole TEST V 1.1"): a perspective tunnel driven by the spectrum of the selected source - bass pulses the scale, mids rotate it and swing the centre, highs fade purple into green. Double-tap (double-click) the visualiser to take TEL full screen; double-tap again, the ✕ button, Esc or Back brings it back.'),
   ('У спектра переключатель окна FFT: 1K - быстрый отклик, 8K - тонкое разрешение низов. Выбор запоминается.','On the spectrum switch the FFT window: 1K is fast, 8K resolves the lows finely. The choice is remembered.')],
  [('session','К сессии','To Session')],'Для баса используйте 8K, для ударных - 1K.','Use 8K for bass, 1K for drums.'),
 ('freeze','Freeze, Flatten и Bounce','Freeze, Flatten and Bounce',svg_freeze(),
  [('Меню дорожки → Freeze / Flatten…: выберите область, хвост эффектов и запечь FX или рендерить сухим.','Track menu → Freeze / Flatten…: choose the scope, effect tail and bake FX or render dry.'),
   ('Freeze обратим: инструмент и эффекты не нагружают CPU. Flatten оставляет только аудио.','Freeze is reversible: the instrument and effects use no CPU. Flatten keeps only audio.')],
  [('session','К сессии','To Session')],'Для долгого реверба выберите хвост 4 или 8 с.','Pick a 4 or 8 s tail for long reverbs.'),
 ('export','Экспорт и проект','Export and project',svg_flow(['Session','Export WAV','16/24/32 bit','Music/MiniDAW']),
  [('Меню проекта сохраняет сессию в JSON вместе с аудио и таблицами Wavetable.','The project menu saves the session as JSON with audio and Wavetable tables.'),
   ('Export рендерит мастер, дорожку или группу в WAV с хвостом, дизерингом и нормализацией.','Export renders master, track or group to WAV with tail, dither and normalisation.'),
   ('Переключатель 44.1 kHz | 48 kHz рядом с разрядностью задаёт частоту файла. Движок всегда считает на 48 кГц; для 44.1 кГц выполняется полифазный ресемплинг 160/147 с фильтром среза около 20 кГц, в заголовок пишется sampleRate 44100.','The 44.1 kHz | 48 kHz switch next to the bit depth sets the file rate. The engine always runs at 48 kHz; for 44.1 kHz a 160/147 polyphase resampler with a ~20 kHz low-pass is applied and the header says sampleRate 44100.'),
   ('Кнопка Stems в Arrangement рендерит каждую дорожку отдельным WAV с общим хвостом.','The Stems button in Arrangement renders every track to its own WAV with a shared tail.')],
  [('session','К сессии','To Session')],'Сохраните проект перед большим экспериментом.','Save the project before a big experiment.'),
]
T = {'ru': dict(lang='ru',title='Learn TreeDAW',h1='Learn TreeDAW · интерактивный курс',intro='Откройте урок, выполните шаги прямо в приложении (кнопки перенесут вас во вкладку) и отметьте «Готово». Прогресс сохраняется.',done='Готово ✓',undo='Отменить отметку',prog='Пройдено'),
     'en': dict(lang='en',title='Learn TreeDAW',h1='Learn TreeDAW · interactive course',intro='Open a lesson, follow the steps in the app (the buttons jump to the right tab) and mark it done. Progress is saved.',done='Done ✓',undo='Undo mark',prog='Completed')}
for L in ('ru','en'):
    ru = L=='ru'; d=T[L]; i=0 if ru else 1
    b=[]
    for n,(lid,rt,et,svg,steps,btns,tr,te) in enumerate(LESSONS):
        steps_h=''.join('<li>%s</li>'%html.escape(s[i]) for s in steps)
        bh=''.join('<button onclick="go(\'%s\')">%s</button>'%(t, html.escape(rl if ru else el)) for t,rl,el in btns)
        b.append('<details class="lesson" id="L-%s"><summary>%d. %s</summary>%s<ol>%s</ol><div class="tip">💡 %s</div><div class="btns">%s<button class="ok" onclick="mark(\'%s\')">%s</button></div></details>'%(lid,n+1,html.escape(rt if ru else et),svg,steps_h,html.escape(tr if ru else te),bh,lid,d['done']))
    ids=','.join("'%s'"%l[0] for l in LESSONS)
    js='''var IDS=[%s];function st(){try{return JSON.parse(localStorage.getItem("treedaw_course")||"{}")}catch(e){return {}}}
function save(s){try{localStorage.setItem("treedaw_course",JSON.stringify(s))}catch(e){}}
function paint(){var s=st(),n=0;IDS.forEach(function(i){var e=document.getElementById("L-"+i);if(s[i]){n++;e.classList.add("done")}else e.classList.remove("done")});
document.getElementById("pb").style.width=(100*n/IDS.length)+"%%";document.getElementById("pt").textContent="%s: "+n+" / "+IDS.length}
function mark(i){var s=st();s[i]=!s[i];save(s);paint()}
function go(t){if(window.Android&&window.Android.goTab)window.Android.goTab(t);}
paint();'''%(ids,d['prog'])
    doc='<!DOCTYPE html>\n<html lang="%s"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>%s</title><style>%s</style></head><body>\n<h1>%s</h1><p class="dim">%s</p><div class="bar"><div id="pb"></div></div><p class="dim" id="pt"></p>\n%s\n<script>%s</script></body></html>\n'%(d['lang'],d['title'],CSS,d['h1'],d['intro'],'\n'.join(b),js)
    open(os.path.join(OUT,'learn_treedaw_%s.html'%L),'w',encoding='utf-8').write(doc)
print('ok')

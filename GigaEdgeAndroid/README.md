# GigaEdgeAndroid — локальный Giga Edge через JNI (этап 8)

Android-приложение для POCO M4 Pro 4G: локальный голосовой движок Giga Edge с локальной LLM и постоянным прослушиванием в foreground-сервисе.

Работает без сети: приложение загружает модель из app-private storage, слушает wake word **«Гига Ёж»**, распознаёт фразу через GigaAM v4, получает ответ локальной LLM `GigaEdge-LLM` (llama.cpp, GGUF) без сцены и без инструментов, синтезирует ответ и проигрывает его через `AudioTrack`. Начиная с этапа 8 прослушивание идёт в `AssistantService` (foreground service, тип `microphone`), поэтому продолжает работать после сворачивания приложения и при выключенном экране. Home Assistant, MCP, HTTP API на этом этапе **не подключены** и не входят в runtime; разрешение `INTERNET` намеренно не запрашивается.

## Что уже есть

- `MainActivity` на Kotlin без AndroidX/Compose и сторонних зависимостей; Activity связывается с сервисом (`bindService`) и только отображает его состояние;
- `AssistantService` — foreground-сервис с `android:foregroundServiceType="microphone"`:
  - запускается только из видимой Activity после разрешений `RECORD_AUDIO` и `POST_NOTIFICATIONS`;
  - немедленно создаёт канал и постоянное уведомление с действием **«Остановить»**;
  - вызывает `startForeground(..., FOREGROUND_SERVICE_TYPE_MICROPHONE)`;
  - держит частичный `WakeLock` и аудио-фокус (`USAGE_ASSISTANT`) только пока слушает;
  - `START_NOT_STICKY`: после перезапуска процесса сервис не поднимается без действия пользователя;
  - обрабатывает отказ разрешения, ошибку `AudioRecord`/движка, потерю аудио-фокуса (пауза с освобождением микрофона и возобновление при `AUDIOFOCUS_GAIN`, полная потеря — остановка);
  - Stop из уведомления или приложения освобождает `AudioRecord`, `AudioTrack`, native runtime, `WakeLock` и аудио-фокус;
- JNI-мост к локальному SDK: `NativeEngine.kt` + `app/src/main/cpp/native_engine.cpp`;
- `NativeRuntimeController.kt`: микрофон `AudioRecord` (16 кГц, моно, PCM16, чанки 50 мс = 800 сэмплов) → native tick; TTS → `AudioTrack` (24 кГц VITS); во время проигрывания TTS в native runtime подаётся тишина вместо микрофона, чтобы ответ ассистента не вызвал повторное срабатывание wake word;
- загрузка частей `core`, `spotter`, `offline_assistant`, `asr`, `eou`, `tts`, `function_calling` и фич `offline_assistant` + `tts`;
- для части `function_calling` JNI принудительно использует локальный override `function_calling/model/config.local_dialogue.yaml` (upstream `config.yaml` — граф Home Assistant/MCP — не загружается);
- UI: состояние движка (включая паузу по аудио-фокусу), модель, wake word, уровень микрофона, распознанный текст, ответ, статус TTS;
- сохранена диагностика этапа 5 (запись/тон) — она доступна только при остановленном движке.

Чего на этом этапе намеренно **нет**:

- сети, Home Assistant, MCP, HTTP, tool calls и исполнения команд умного дома;
- mock-каталога инструментов (не реализован, см. «Ограничения»);
- автозапуска из boot receiver;
- foreground service других типов (камера, location и т. п.).

## Как устроено

```text
MainActivity (bindService, разрешения, UI)
        │  startForegroundService(ACTION_START) / stopFromUi()
        ▼
AssistantService (foreground, type=microphone, уведомление + Stop, WakeLock, аудио-фокус)
        │  владеет NativeRuntimeController
        ▼
Kotlin AudioRecord 16 kHz PCM16, 800 samples
        │  nativePushAudio(short[])   (во время TTS — тишина)
        ▼
native_engine.cpp  ──►  Runtime::Push
        core: audio, debug_text, manual_activation, cancel_session, dialogue_reset
        │
        ▼
giga_edge runtime: spotter → offline_assistant (eou + asr) → function_calling (local LLM) → tts
        │
        ├─ user_query_text  ──► UI «Распознанная речь»
        ├─ assistant_session ─► UI «Ответ ассистента»
        └─ tts_audio (SynthesizedAudio) ──► nativePollTtsAudio() ──► Kotlin AudioTrack
```

- Native-часть владеет `RuntimeManager`/`Runtime` и подписками; Kotlin владеет только Android-аудио. Все колбэки в UI приходят в главный поток.
- Никакие JNI-вызовы не делаются из native worker thread: события складываются в очередь и забираются Kotlin-потоком (`nativePollEvent`), TTS — тоже через очередь (`nativePollTtsAudio`).
- `ReadPart` из `giga_edge::model_layout` не входит в shared runtime, поэтому загрузка одной части (`meta.json` + `model/` или `model.tar`) реализована в `native_engine.cpp` локально; там же версия `function_calling` подменяется на `config.local_dialogue.yaml`.
- `core/config.stage6.yaml` — демо-конфиг ядра без блока `model_environments.mcp`. Если файла нет, используется `config.yaml`.
- Граф `function_calling` (локальный, без MCP/HA) — `model-overrides/function_calling/model/config.local_dialogue.yaml`:
  `user_query_from_text` → `dialogue_request_builder` (`include_scene: false`, без `scene_snapshot`/`tool_specs`/`tool_result`) → `llm_generate` (`function_calling.gguf`, шаблон чата GigaEdge-LLM, `compact_tool_call_v1`) → `stream_to_assistant_result` → `tool_loop_guard` (`max_tool_rounds: 0`, любой tool call превращается в `ERROR` и не исполняется) → `dialogue_state_update` (история, до 4 ходов) → `assistant_result_relay` (`assistant_result`).
- Входы субмодели: `text`, `dialogue_reset`, `cancel`, `follow_up`, `speech_synthesized`, `gender`, `pronoun`; выход: `assistant_result`. `offline_assistant` запрашивает версию `function_calling` для фичи `offline_assistant`, поэтому новых фич клиента не нужно.

## Версии и окружение

| Компонент | Версия |
|---|---|
| Язык | Kotlin 2.0.21 |
| Android Gradle Plugin | 8.7.3 |
| Gradle wrapper | 8.10.2 |
| compileSdk / targetSdk | 34 |
| minSdk | 31 |
| ABI | только `arm64-v8a` |
| JDK | 17 (Temurin 17.0.21.1+2) |
| Android SDK | platform `android-34`, build-tools `34.0.0`, platform-tools |
| NDK | 29.0.14206865 (r29) |
| CMake | 3.22.1 (Android SDK) |
| STL | `c++_shared` |

## Структура

```text
GigaEdgeAndroid/
├─ settings.gradle.kts
├─ build.gradle.kts
├─ gradle.properties
├─ gradlew, gradlew.bat, gradle/wrapper/
├─ model-overrides/
│  ├─ core/config.stage6.yaml                              # ядро без MCP-окружения
│  └─ function_calling/model/config.local_dialogue.yaml    # локальный LLM-граф без MCP/инструментов
└─ app/
   ├─ build.gradle.kts                       # CMake + копирование libgiga_edge_runtime.so
   └─ src/main/
      ├─ AndroidManifest.xml                 # RECORD_AUDIO, FOREGROUND_SERVICE(_MICROPHONE), POST_NOTIFICATIONS, WAKE_LOCK; service type microphone
      ├─ cpp/
      │  ├─ CMakeLists.txt                   # find_package(giga_edge_runtime)
      │  └─ native_engine.cpp                # JNI + графы SDK
      ├─ java/com/gigaedge/android/
      │  ├─ MainActivity.kt                  # UI, разрешения, bind к сервису
      │  ├─ AssistantService.kt              # foreground-сервис microphone, уведомление, WakeLock, аудио-фокус
      │  ├─ NativeEngine.kt
      │  ├─ NativeRuntimeController.kt       # AudioRecord/AudioTrack, mute микрофона во время TTS
      │  └─ AudioProbeController.kt          # диагностика этапа 5
      └─ res/
         ├─ layout/activity_main.xml
         ├─ drawable/ (иконка, иконка уведомления, фон карточки, индикатор)
         └─ values/ (строки, цвета, тема)
```

## Подготовка SDK runtime

Нужен установленный prebuilt runtime SDK (собран с `COMPILE_SHARED_RUNTIME=ON`, с включённым `llama.cpp`). В рабочем дереве он уже лежит здесь:

```text
C:\dev\giga-edge-workspace\giga-edge-sdk\build_android_arm64\install
├─ include/                     # публичные заголовки SDK + jsoncpp
└─ lib/
   ├─ libgiga_edge_runtime.so   # stripped, ~38.6 МБ (llama.cpp внутри)
   └─ cmake/giga_edge_runtime/
```

Сборка runtime (кратко, из корня `giga-edge-sdk` в Git Bash из `vcvars64`):

```bash
./tools/scripts/build_giga_edge.sh --target-os android_arm64 \
  --ndk-root "$ANDROID_NDK_HOME" --android-api 31 \
  --preset stage7 --skip-tests \
  --giga-edge-args "-DCOMPILE_SHARED_RUNTIME=ON -DGIGA_EDGE_STRIP_NODE_DOCS=ON"
cmake --install build_android_arm64/giga_edge --prefix build_android_arm64/install
```

`--preset stage7` — локальный пресет `cmake/presets/stage7.cmake`: модули `assistant_core common events features function_calling llm model personalization spotter synthesis_text tts`; `TFLITE_ENABLED=ON`, `ONNXRUNTIME_ENABLED=ON`, `USE_VITS_BACKEND=ON`, `LLAMA_CPP_ENABLED=ON`. Модули `mcp`, `mcp_http`, `smart_home_ha`, `web`, `web_transport_curl` не собираются (stub). Этап 8 не меняет SDK runtime — используется тот же `libgiga_edge_runtime.so` (38 572 720 байт, SHA-256 `97D981AD57780415417802451490806CC70832B04949F1030CA6BB6FEC04BFC5`). Если дерево SDK лежит в другом месте, передайте Gradle-параметр `-PgigaEdgeInstallDir=<путь>\install`.

## Модель на телефоне

Модель **не входит в APK**. Нужны две модели:

1. `ai-sage/GigaEdge-Models` — части `core`, `spotter`, `offline_assistant`, `asr`, `eou`, `tts` (этап 6);
2. `ai-sage/GigaEdge-LLM` — часть `function_calling` (этап 7): `function_calling/meta.json`, `function_calling/model/config.yaml`, `function_calling/model/function_calling.gguf` (90 568 288 байт, LFS SHA-256 `e2b6ee35d856ef5f2f53a1497895e09e95c6b0c3b7ae3e98b05b9c61eaf0bc28`). Файл GGUF требует пропатченного llama.cpp (уже в собранном runtime SDK).

Override-конфиг `config.local_dialogue.yaml` кладётся рядом с GGUF:

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$m = "C:\dev\giga-edge-workspace\giga-edge-sdk\example\offline_assistant\model"
$fc = "$m\function_calling"
$dst = "/sdcard/Android/data/com.gigaedge.android/files/model"

# в $fc\model должны лежать function_calling.gguf, config.yaml и config.local_dialogue.yaml
Copy-Item "C:\dev\giga-edge-workspace\GigaEdgeAndroid\model-overrides\function_calling\model\config.local_dialogue.yaml" "$fc\model\config.local_dialogue.yaml" -Force

& $adb shell mkdir -p $dst
foreach ($d in 'core','spotter','offline_assistant','asr','eou','tts','function_calling') {
  & $adb push "$m\$d" "$dst/"
}
& $adb push "$m\meta.json" "$dst/meta.json"
& $adb push "C:\dev\giga-edge-workspace\GigaEdgeAndroid\model-overrides\core\config.stage6.yaml" "$dst/core/config.stage6.yaml"
```

Итог на устройстве: около 604 МиБ, 80 файлов (`function_calling/` — 86 МиБ). Каталог `.cache` скачивания копировать не нужно. Переустановка APK с `-r` данные и модели сохраняет.

## Сборка Debug APK

```powershell
cd C:\dev\giga-edge-workspace\GigaEdgeAndroid
.\gradlew.bat assembleDebug --console=plain
```

Задача `syncGigaEdgeRuntime` копирует `libgiga_edge_runtime.so` из установленного SDK в `app/build/gigaedge-jniLibs/arm64-v8a`; `libc++_shared.so` и `libgigaedge_jni.so` упаковываются штатно.

APK:

```text
C:\dev\giga-edge-workspace\GigaEdgeAndroid\app\build\outputs\apk\debug\app-debug.apk
```

В APK должны быть три библиотеки:

```text
lib/arm64-v8a/libc++_shared.so
lib/arm64-v8a/libgiga_edge_runtime.so
lib/arm64-v8a/libgigaedge_jni.so
```

## Установка и запуск на POCO

На телефоне включены «Отладка по USB» и «Установка через USB», телефон разблокирован. Для проверки этапа 8 включите **режим полёта** вручную (или `adb shell cmd connectivity airplane-mode enable`, если разрешено HyperOS).

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
cd C:\dev\giga-edge-workspace\GigaEdgeAndroid
& $adb install -r .\app\build\outputs\apk\debug\app-debug.apk
& $adb shell am start -W -n com.gigaedge.android/.MainActivity
```

Первый запуск после установки запросит `RECORD_AUDIO`; при первом нажатии «Запустить» потребуется `POST_NOTIFICATIONS` (постоянное уведомление обязательно). Без любого из этих разрешений сервис не запускается и показывает ошибку.

Для стабильной фоновой работы на MIUI/HyperOS разрешите в настройках приложения **Автозапуск** (если пункт доступен) и **Экономия батареи → Без ограничений**.

## Ручная проверка (режим полёта обязателен)

1. Нажать **«Запустить»**. Появляется постоянное уведомление Giga Edge («Загрузка модели…» → «Слушает: ожидание «Гига Ёж»»). Загрузка модели занимает около 5–7 с; в приложении состояние **«Слушает»**, `Модель: загружена`.
2. При открытом приложении сказать **«Гига Ёж»**, затем фразу (например, «который час?»). Ожидаемо: `Услышано слово активации`, распознанный текст, ответ в блоке «Ответ ассистента» и звук из динамика (`Воспроизведение: 24000 Гц, моно, PCM16`).
3. Нажать **Home** (свернуть приложение), повторить wake word + фразу. Сервис продолжает слушать; ответ озвучивается; в логах есть `mic input muted during TTS playback` → `mic input restored after TTS playback`, повторного срабатывания от собственного голоса нет.
4. Выключить экран кнопкой питания, подождать 2–3 секунды, сказать **«Гига Ёж»** + фразу. Ожидаемо: ответ озвучивается при выключенном экране.
5. Разблокировать телефон, в шторке уведомлений нажать **«Остановить»** в уведомлении Giga Edge. Уведомление исчезает, сервис останавливается, в приложении — `Ожидает запуска`, `Модель: не загружена`, уровень `0/100`; микрофон и `WakeLock` освобождены.
6. Запустить снова и остановить кнопкой **«Остановить»** в приложении — результат тот же (тот же путь остановки `requestStop`).
7. Длительный тест: оставить сервис работать 30–60 минут с выключенным экраном, замерить расход батареи и нагрев, в конце сказать фразу и проверить ответ.

Проверка по логам:

```powershell
& $adb logcat -d -s GigaEdgeNative:I GigaEdgeRuntime:I GigaEdgeService:I AndroidRuntime:E
```

Ожидаемые строки:

```text
I/GigaEdgeService: start requested
I/GigaEdgeService: startForeground: id=1001 type=microphone
I/GigaEdgeService: wake lock acquired: partial
I/GigaEdgeService: audio focus request result=1
I/GigaEdgeNative: part spotter registered
I/GigaEdgeNative: part offline_assistant registered
I/GigaEdgeNative: part asr registered
I/GigaEdgeNative: part eou registered
I/GigaEdgeNative: part tts registered
I/GigaEdgeNative: part function_calling registered (Stage 7 local dialogue, config.local_dialogue.yaml)
I/GigaEdgeNative: model is ready: parts registered, tts=1, function_calling=1 (local dialogue, no MCP, no tools)
I/GigaEdgeNative: engine started
I/GigaEdgeService: engine ready: continuous listening active
I/GigaEdgeRuntime: AudioRecord started: 16000 Hz, mono, PCM16
I/GigaEdgeNative: session started: activation=word
I/GigaEdgeNative: session reply: source=ASSISTANT reason='' text_bytes=...
I/GigaEdgeRuntime: AudioTrack started: 24000 Hz, mono, PCM16
I/GigaEdgeRuntime: mic input muted during TTS playback
I/GigaEdgeRuntime: AudioTrack released
I/GigaEdgeRuntime: mic input restored after TTS playback
I/GigaEdgeService: stop requested: reason=notification_action   # или ui_stop_button
I/GigaEdgeNative: engine stopped
I/GigaEdgeRuntime: AudioRecord released
I/GigaEdgeService: wake lock released
I/GigaEdgeService: audio focus abandoned
I/GigaEdgeService: foreground stopped: notification removed
I/GigaEdgeService: service stopped
I/GigaEdgeService: service destroyed
```

`source=ASSISTANT` с ненулевым `text_bytes` означает, что ответ получен от локальной LLM (не fallback). Если модель вернёт tool call, `tool_loop_guard` превратит его в ошибку без исполнения, и `assistant_session` озвучит fallback-текст (`source=FALLBACK_TEXT`).

## Проверено на POCO (этап 8)

POCO M4 Pro 4G (`2201117PG`, `fleur`), Android 13 / API 33, `arm64-v8a`, HyperOS `OS1.0.8.0.TKERUXM`, **режим полёта включён**, активной сети нет:

- APK 0.4.0 (versionCode 4), 43 105 193 байт, SHA-256 `A203D5014BEEA2FE7659459262FB8CF432746EB46E791C6A0A18C206A75C6B2D`; разрешения: `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS`, `WAKE_LOCK` (без `INTERNET`); `AssistantService` объявлен с `foregroundServiceType="microphone"` (`0x80`), `exported="false"`;
- foreground-сервис: `dumpsys activity services` показывает `isForeground=true foregroundId=1001`, уведомление в канале `gigaedge_assistant` (importance=2, без звука) с действием **«Остановить»**; `dumpsys power` — `PARTIAL_WAKE_LOCK 'GigaEdge:Assistant'`; `dumpsys audio` — активный `AudioRecord` и фокус `USAGE_ASSISTANT`;
- модель с LLM загружается ~5,2–5,6 с; wake word, ASR, локальная LLM (`source=ASSISTANT`) и TTS 24 кГц работают;
- проверено: фраза при открытом приложении, после **Home** (в фоне) и на **заблокированном экране** — все дали ответ; во время TTS микрофон глушился и восстанавливался, повторного срабатывания не было;
- **Stop из уведомления**: `AudioRecord released`, `wake lock released`, `audio focus abandoned`, уведомление удалено, сервис уничтожен, UI синхронизирован (`Ожидает запуска`, `Модель: не загружена`, `0/100`);
- в первом прогоне был найден и исправлен дефект: синхронный колбэк `onEngineLoading` из фонового потока сервиса приводил к `CalledFromWrongThreadException`; после исправления (все колбэки через главный поток) падений нет;
- в логах приложения нет сетевых/MCP обращений (кроме текста сообщения `no MCP, no tools`), в runtime и APK нет сетевых библиотек и разрешения `INTERNET`.

Подробности и логи: `..\logs\stage-08\verify-summary.md`, `..\PROGRESS.md`.

## Ограничения этапа

- **Длительный тест 30–60 минут (расход батареи и нагрев) и Stop кнопкой в приложении не выполнялись на устройстве** — пропущены по решению пользователя. Код Stop из приложения использует тот же `requestStop`, что и проверенный Stop из уведомления.
- Обработка потери аудио-фокуса, отказа разрешений и ошибок `AudioRecord` реализована в коде, но на устройстве отдельно не воспроизводилась.
- `GigaEdge-LLM` — компактная (129M) модель для команд умного дома, а не универсальный чат-ассистент: фразы вне домена (музыка, таймеры, дата/время) она может отклонить или ответить коротко и ограниченно. Это поведение модели, а не подмена вывода.
- MCP/Home Assistant/HTTP и исполнение tool calls отсутствуют; любой tool call блокируется `tool_loop_guard` (`max_tool_rounds: 0`).
- Mock-каталог инструментов не реализован (технически возможен локально через `scene_snapshot`/`tool_specs`/`tool_result` и локальный узел-исполнитель, но требует кастомного графа).
- Сервис не запускается из boot receiver и не перезапускается системой после смерти процесса (`START_NOT_STICKY`); для возобновления нужно открыть приложение и нажать Start.
- Модель занимает около 604 МиБ в app-private storage и не входит в APK; `function_calling/` (86 МиБ) нужно положить вручную.
- На MIUI/HyperOS для фоновой работы может требоваться разрешение Autostart и режим батареи «Без ограничений».

## Диагностика аудио (этап 5)

В блоке «Диагностика звука» остались кнопки **«Начать запись»** и **«Проверить динамик»**. Они доступны только при остановленном движке, чтобы не удерживать два `AudioRecord` одновременно. Запись показывает уровень/RMS/пик/длительность и ничего не сохраняет на диск; тон — 440 Гц, 24 кГц.

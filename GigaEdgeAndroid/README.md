# GigaEdgeAndroid — локальный Giga Edge через JNI (этап 7)

Android-приложение для POCO M4 Pro 4G: локальный голосовой движок Giga Edge с локальной LLM.

Работает без сети: приложение загружает модель из app-private storage, слушает wake word **«Гига Ёж»**, распознаёт фразу через GigaAM v4, получает ответ локальной LLM `GigaEdge-LLM` (llama.cpp, GGUF) без сцены и без инструментов, синтезирует ответ и проигрывает его через `AudioTrack`. Home Assistant, MCP, HTTP API на этом этапе **не подключены** и не входят в runtime.

## Что уже есть

- `MainActivity` на Kotlin без AndroidX/Compose и сторонних зависимостей;
- JNI-мост к локальному SDK: `NativeEngine.kt` + `app/src/main/cpp/native_engine.cpp`;
- `NativeRuntimeController.kt`: микрофон `AudioRecord` (16 кГц, моно, PCM16, чанки 50 мс = 800 сэмплов) → native tick; TTS → `AudioTrack` на частоте из `SynthesizedAudio` (24 кГц VITS);
- загрузка частей `core`, `spotter`, `offline_assistant`, `asr`, `eou`, `tts`, `function_calling` и фич `offline_assistant` + `tts`;
- для части `function_calling` JNI принудительно использует локальный override `function_calling/model/config.local_dialogue.yaml` (upstream `config.yaml` — граф Home Assistant/MCP — не загружается);
- UI: состояние движка, модель, wake word, уровень микрофона, распознанный текст, ответ, статус TTS;
- корректный `stop`/`destroy`: при остановке освобождаются `AudioRecord` и `AudioTrack`, затем уничтожается native runtime; при уходе с экрана движок останавливается;
- сохранена диагностика этапа 5 (запись/тон) — она доступна только при остановленном движке.

Чего на этом этапе намеренно **нет**:

- сети, Home Assistant, MCP, HTTP, tool calls и исполнения команд умного дома;
- mock-каталога инструментов (не реализован, см. «Ограничения»);
- фоновой работы с микрофоном и foreground service.

## Как устроено

```text
Kotlin (AudioRecord 16 kHz PCM16, 800 samples)
        │  nativePushAudio(short[])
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

- Native-часть владеет `RuntimeManager`/`Runtime` и подписками; Kotlin владеет только Android-аудио.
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
      ├─ AndroidManifest.xml                 # только RECORD_AUDIO
      ├─ cpp/
      │  ├─ CMakeLists.txt                   # find_package(giga_edge_runtime)
      │  └─ native_engine.cpp                # JNI + графы SDK
      ├─ java/com/gigaedge/android/
      │  ├─ MainActivity.kt
      │  ├─ NativeEngine.kt
      │  ├─ NativeRuntimeController.kt
      │  └─ AudioProbeController.kt          # диагностика этапа 5
      └─ res/
         ├─ layout/activity_main.xml
         ├─ drawable/ (иконка, фон карточки, индикатор)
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

`--preset stage7` — локальный пресет `cmake/presets/stage7.cmake`: модули `assistant_core common events features function_calling llm model personalization spotter synthesis_text tts`; `TFLITE_ENABLED=ON`, `ONNXRUNTIME_ENABLED=ON`, `USE_VITS_BACKEND=ON`, `LLAMA_CPP_ENABLED=ON`. Модули `mcp`, `mcp_http`, `smart_home_ha`, `web`, `web_transport_curl` не собираются (stub). Если дерево SDK лежит в другом месте, передайте Gradle-параметр `-PgigaEdgeInstallDir=<путь>\install`.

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

Итог на устройстве: около 604 МиБ, 80 файлов (`function_calling/` — 86 МиБ). Каталог `.cache` скачивания копировать не нужно.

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

На телефоне включены «Отладка по USB» и «Установка через USB», телефон разблокирован. Для проверки этапа 7 включите **режим полёта** вручную (или `adb shell cmd connectivity airplane-mode enable`, если разрешено HyperOS).

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
cd C:\dev\giga-edge-workspace\GigaEdgeAndroid
& $adb install -r .\app\build\outputs\apk\debug\app-debug.apk
& $adb shell am start -W -n com.gigaedge.android/.MainActivity
```

Первый запуск после установки запросит `RECORD_AUDIO`: разрешите микрофон.

## Ручная проверка (режим полёта обязателен)

1. Нажать **«Запустить»**. Загрузка модели занимает около 6–7 с; дождитесь **«Слушает»** и `Модель: загружена`.
2. Сказать **«Гига Ёж»**, затем фразу, например «что ты умеешь?» или «расскажи сказку».
3. Ожидаемо: `Услышано слово активации`, распознанный текст в блоке «Распознанная речь», ответ в блоке «Ответ ассистента» и звук из динамика (`Воспроизведение: 24000 Гц, моно, PCM16`). Ответ генерирует локальная модель `GigaEdge-LLM`; для фраз вне её домена возможен короткий отказ/уточнение.
4. Сказать команду умного дома, например «включи свет в спальне»: команда **не выполняется** (MCP/HA/инструментов нет); модель отвечает текстом, например «У вас нет света в спальне среди подключённых устройств.».
5. Нажать **«Остановить»**: состояние `Ожидает запуска`, `Модель: не загружена`, уровень `0/100`; микрофон и динамик освобождены.

Проверка по логам:

```powershell
& $adb logcat -d -s GigaEdgeNative:I GigaEdgeRuntime:I AndroidRuntime:E
```

Ожидаемые строки:

```text
I/GigaEdgeNative: part spotter registered
I/GigaEdgeNative: part offline_assistant registered
I/GigaEdgeNative: part asr registered
I/GigaEdgeNative: part eou registered
I/GigaEdgeNative: part tts registered
I/GigaEdgeNative: part function_calling registered (Stage 7 local dialogue, config.local_dialogue.yaml)
I/GigaEdgeNative: model is ready: parts registered, tts=1, function_calling=1 (local dialogue, no MCP, no tools)
I/GigaEdgeNative: engine started
I/GigaEdgeRuntime: AudioRecord started: 16000 Hz, mono, PCM16
I/GigaEdgeNative: session started: activation=word
I/GigaEdgeNative: session reply: source=ASSISTANT reason='' text_bytes=...
I/GigaEdgeRuntime: AudioTrack started: 24000 Hz, mono, PCM16
I/GigaEdgeRuntime: AudioTrack released
I/GigaEdgeNative: engine stopped
I/GigaEdgeRuntime: AudioRecord released
```

`source=ASSISTANT` с ненулевым `text_bytes` означает, что ответ получен от локальной LLM (не fallback). Если модель вернёт tool call, `tool_loop_guard` превратит его в ошибку без исполнения, и `assistant_session` озвучит fallback-текст (`source=FALLBACK_TEXT`).

## Проверено на POCO (этап 7)

POCO M4 Pro 4G (`2201117PG`, `fleur`), Android 13 / API 33, `arm64-v8a`, HyperOS `OS1.0.8.0.TKERUXM`, **режим полёта включён**, активной сети нет:

- модель с частью `function_calling` загружается примерно за 6.5 с;
- wake word «Гига Ёж» срабатывает, речь распознаётся (UI);
- локальная LLM сгенерировала 7 непустых текстовых ответов на 7 фраз (`session reply: source=ASSISTANT`), без сети; пример: «включи свет в спальне.» → «У вас нет света в спальне среди подключённых устройств.»;
- каждый ответ озвучен через `AudioTrack` 24 кГц; команды умного дома не выполнялись;
- Stop освобождает `AudioRecord`/`AudioTrack` и уничтожает runtime; `FATAL EXCEPTION`/native crash нет;
- разрешения APK: только `RECORD_AUDIO`; в runtime нет HTTP/MCP/HA-модулей и сетевых библиотек.

Подробности и логи: `..\logs\stage-07\verify-summary.md`, `..\PROGRESS.md`.

## Ограничения этапа

- `GigaEdge-LLM` — компактная (129M) модель для команд умного дома, а не универсальный чат-ассистент: фразы вне домена (музыка, таймеры, дата/время) она может отклонить или ответить коротко и ограниченно. Это поведение модели, а не подмена вывода.
- MCP/Home Assistant/HTTP и исполнение tool calls отсутствуют; любой tool call блокируется `tool_loop_guard` (`max_tool_rounds: 0`).
- Mock-каталог инструментов не реализован (технически возможен локально через `scene_snapshot`/`tool_specs`/`tool_result` и локальный узел-исполнитель, но требует кастомного графа и вне рамок этапа 7).
- При уходе приложения в фон движок останавливается; фоновый режим не поддерживается.
- Модель занимает около 604 МиБ в app-private storage и не входит в APK; `function_calling/` (86 МиБ) нужно положить вручную.

## Диагностика аудио (этап 5)

Ниже, в блоке «Диагностика звука», остались кнопки **«Начать запись»** и **«Проверить динамик»**. Они доступны только при остановленном движке, чтобы не удерживать два `AudioRecord` одновременно. Запись показывает уровень/RMS/пик/длительность и ничего не сохраняет на диск; тон — 440 Гц, 24 кГц.

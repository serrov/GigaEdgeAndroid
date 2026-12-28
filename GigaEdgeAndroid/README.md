# GigaEdgeAndroid — локальный Giga Edge через JNI (этап 6)

Android-приложение для POCO M4 Pro 4G: локальный голосовой движок Giga Edge.

Работает без сети: приложение загружает модель `GigaEdge-Models` из app-private storage, слушает wake word **«Гига Ёж»**, распознаёт фразу через GigaAM v4, синтезирует ответ и проигрывает его через `AudioTrack`. Home Assistant, MCP, HTTP API и LLM на этом этапе **не подключены**.

## Что уже есть

- `MainActivity` на Kotlin без AndroidX/Compose и сторонних зависимостей;
- JNI-мост к локальному SDK: `NativeEngine.kt` + `app/src/main/cpp/native_engine.cpp`;
- `NativeRuntimeController.kt`: микрофон `AudioRecord` (16 кГц, моно, PCM16, чанки 50 мс = 800 сэмплов) → native tick; TTS → `AudioTrack` на частоте из `SynthesizedAudio` (24 кГц VITS);
- загрузка частей `core`, `spotter`, `offline_assistant`, `asr`, `eou`, `tts` и фич `offline_assistant` + `tts` (без `function_calling`, без LLM);
- UI: состояние движка, модель, wake word, уровень микрофона, распознанный текст, ответ, статус TTS;
- корректный `stop`/`destroy`: при остановке освобождаются `AudioRecord` и `AudioTrack`, затем уничтожается native runtime; при уходе с экрана движок останавливается;
- сохранена диагностика этапа 5 (запись/тон) — она доступна только при остановленном движке.

Чего на этом этапе намеренно **нет**:

- LLM и `function_calling` (ответ — локальный fallback-текст графа);
- сети, Home Assistant, MCP, HTTP;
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
giga_edge runtime: spotter → offline_assistant (asr + eou) → tts
        │
        ├─ user_query_text  ──► UI «Распознанная речь»
        ├─ assistant_session ─► UI «Ответ ассистента»
        └─ tts_audio (SynthesizedAudio) ──► nativePollTtsAudio() ──► Kotlin AudioTrack
```

- Native-часть владеет `RuntimeManager`/`Runtime` и подписками; Kotlin владеет только Android-аудио.
- Никакие JNI-вызовы не делаются из native worker thread: события складываются в очередь и забираются Kotlin-потоком (`nativePollEvent`), TTS — тоже через очередь (`nativePollTtsAudio`).
- `ReadPart` из `giga_edge::model_layout` не входит в shared runtime, поэтому загрузка одной части (`meta.json` + `model/` или `model.tar`) реализована в `native_engine.cpp` локально. Это позволяет пропустить отсутствующую часть `function_calling`, которую `ReadModelLayout` считает обязательной.
- `core/config.stage6.yaml` — демо-конфиг ядра без блока `model_environments.mcp`. Если файла нет, используется `config.yaml`.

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
├─ model-overrides/core/config.stage6.yaml   # ядро без MCP-окружения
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

Нужен установленный prebuilt runtime SDK (собран с `COMPILE_SHARED_RUNTIME=ON`). В рабочем дереве он уже лежит здесь:

```text
C:\dev\giga-edge-workspace\giga-edge-sdk\build_android_arm64\install
├─ include/                     # публичные заголовки SDK + jsoncpp
└─ lib/
   ├─ libgiga_edge_runtime.so   # stripped
   └─ cmake/giga_edge_runtime/
```

Сборка runtime (кратко, из корня `giga-edge-sdk` в Git Bash из `vcvars64`):

```bash
./tools/scripts/build_giga_edge.sh --target-os android_arm64 \
  --ndk-root "$ANDROID_NDK_HOME" --android-api 31 \
  --preset stage6 --skip-tests \
  --giga-edge-args -DCOMPILE_SHARED_RUNTIME=ON
cmake --install build_android_arm64/giga_edge --prefix build_android_arm64/install
```

`--preset stage6` — локальный пресет `cmake/presets/stage6.cmake` (модули `assistant_core common events features model personalization spotter synthesis_text tts`; без LLM/MCP/web). Если дерево SDK лежит в другом месте, передайте Gradle-параметр `-PgigaEdgeInstallDir=<путь>\install`.

## Модель на телефоне

Модель **не входит в APK**. Скачайте `ai-sage/GigaEdge-Models` в `giga-edge-sdk/example/offline_assistant/model` и скопируйте нужные части в app-private storage:

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$m = "C:\dev\giga-edge-workspace\giga-edge-sdk\example\offline_assistant\model"
$dst = "/sdcard/Android/data/com.gigaedge.android/files/model"

& $adb shell mkdir -p $dst
foreach ($d in 'core','spotter','offline_assistant','asr','eou','tts') {
  & $adb push "$m\$d" "$dst/"
}
& $adb push "$m\meta.json" "$dst/meta.json"

# ядро без MCP: иначе граф попытается создать окружение type=mcp
& $adb push "C:\dev\giga-edge-workspace\GigaEdgeAndroid\model-overrides\core\config.stage6.yaml" "$dst/core/config.stage6.yaml"
```

Итог: около 517 МиБ, 76 файлов (`.cache` каталога скачивания можно не копировать).

## Сборка Debug APK

```powershell
cd C:\dev\giga-edge-workspace\GigaEdgeAndroid
$env:JAVA_HOME = "$env:USERPROFILE\AppData\Local\Programs\Eclipse Adoptium\jdk-17.0.21.1+2"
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

На телефоне включены «Отладка по USB» и «Установка через USB», телефон разблокирован.

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
cd C:\dev\giga-edge-workspace\GigaEdgeAndroid
& $adb install -r .\app\build\outputs\apk\debug\app-debug.apk
& $adb shell am start -W -n com.gigaedge.android/.MainActivity
```

Первый запуск после установки запросит `RECORD_AUDIO`: разрешите микрофон.

## Ручная проверка

1. Нажать **«Запустить»**. Загрузка модели занимает несколько секунд; дождитесь **«Слушает»** и `Модель: загружена`.
2. Сказать **«Гига Ёж»**, затем короткую фразу, например «что ты умеешь?».
3. Ожидаемо: `Услышано слово активации`, распознанный текст в блоке «Распознанная речь», ответ в блоке «Ответ ассистента» и звук из динамика (`Воспроизведение: 24000 Гц, моно, PCM16`).
4. Нажать **«Остановить»**: состояние `Ожидает запуска`, `Модель: не загружена`, уровень `0/100`; микрофон и динамик освобождены.
5. Повторить «Запустить» → «Остановить» — повторный старт не должен падать.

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
I/GigaEdgeNative: version is inactive: function_calling
I/GigaEdgeNative: model is ready: parts registered, tts=1
I/GigaEdgeRuntime: AudioRecord started: 16000 Hz, mono, PCM16
I/GigaEdgeRuntime: AudioTrack started: 24000 Hz, mono, PCM16
I/GigaEdgeRuntime: AudioTrack released
I/GigaEdgeNative: engine stopped
I/GigaEdgeRuntime: AudioRecord released
```

## Диагностика аудио (этап 5)

Ниже, в блоке «Диагностика звука», остались кнопки **«Начать запись»** и **«Проверить динамик»**. Они доступны только при остановленном движке, чтобы не удерживать два `AudioRecord` одновременно. Запись показывает уровень/RMS/пик/длительность и ничего не сохраняет на диск; тон — 440 Гц, 24 кГц.

## Проверено на POCO

POCO M4 Pro 4G (`2201117PG`, `fleur`), Android 13 / API 33, `arm64-v8a`, HyperOS `OS1.0.8.0.TKERUXM`:

- модель загружается из `files/model` примерно за 6 с;
- wake word «Гига Ёж» срабатывает, фраза «что ты умеешь?» распознана (UI);
- ответ синтезирован и воспроизведён через `AudioTrack` 24 кГц;
- Stop освобождает `AudioRecord`/`AudioTrack` и уничтожает runtime; повторный старт работает;
- `FATAL EXCEPTION`/native crash в logcat нет; сетевых разрешений в APK нет.

Подробности и логи: `..\logs\stage-06\` и `..\PROGRESS.md`.

## Ограничения этапа

- Ответ — fallback-текст графа (`function_calling` отсутствует, LLM не подключён).
- Нет Home Assistant, MCP, HTTP и внешних вызовов функций.
- При уходе приложения в фон движок останавливается; фоновый режим не поддерживается.
- Модель занимает около 517 МиБ в app-private storage и не входит в APK.

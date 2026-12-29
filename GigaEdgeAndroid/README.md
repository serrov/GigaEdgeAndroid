# GigaEdgeAndroid — локальный Giga Edge через JNI (этап 9)

Android-приложение для POCO M4 Pro 4G: локальный голосовой движок Giga Edge с локальной LLM, постоянным прослушиванием в foreground-сервисе и отдельной настройкой **Test MCP** для виртуального дома по LAN.

По умолчанию (Test MCP **выключен**) приложение работает без сети: загружает модель из app-private storage, слушает wake word **«Гига Ёж»**, распознаёт фразу через GigaAM v4, получает ответ локальной LLM `GigaEdge-LLM` (llama.cpp, GGUF) без сцены и без инструментов, синтезирует ответ и проигрывает его через `AudioTrack`. Начиная с этапа 8 прослушивание идёт в `AssistantService` (foreground service, тип `microphone`), поэтому продолжает работать после сворачивания приложения и при выключенном экране.

На этапе 9 добавлен **тестовый MCP-режим** (необязательный): если пользователь явно включил настройку «Test MCP (виртуальный дом)» и указал URL, движок подключается по Streamable HTTP к тестовому серверу `virtual_house` (Python на ноутбуке в той же Wi‑Fi сети) и исполняет его инструменты: чтение датчика и управление виртуальными лампами. Токен не используется, **Home Assistant и реальные устройства не подключены**. Пока Test MCP выключен, сеть не используется и работает локальный диалог этапа 7.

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
- два режима движка, выбор — по настройке Test MCP (по умолчанию выключена):
  - **выключено** — локальный диалог этапа 7: `core/config.stage6.yaml` + override `function_calling/model/config.local_dialogue.yaml`, без сцены, инструментов, MCP и сети; любой tool call блокируется `tool_loop_guard` (`max_tool_rounds: 0`);
  - **включено** — тестовый MCP этапа 9: `core/config.yaml` + upstream-граф `function_calling/model/config.yaml` (Home Assistant adapter), MCP-подключение к `Test MCP URL` через `mcp` + `mcp_http` + `web_transport_curl` (Streamable HTTP, пустые заголовки, без `Authorization`), ожидание ответа сервера до 8 с, понятная ошибка при недоступном сервере;
- настройка **Test MCP (виртуальный дом)** в UI: CheckBox «Включить Test MCP (virtual_house)», поле URL и строка статуса; значения сохраняются в `SharedPreferences` (`test_mcp_prefs`) при изменении, поля блокируются пока движок активен, настройка применяется при следующем нажатии «Запустить»; при включённом Test MCP с некорректным URL Start блокируется с ошибкой; логика в `TestMcpSettings.kt`;
- логи MCP в `GigaEdgeNative`: `MCP initialize ok: server=...`, `MCP tools/list ok: count=... names=...`, `MCP resources/list ok`, `MCP resource read: uri=... bytes=...`, `MCP tool call: name=... args=...` (аргументы ≤200 символов), `MCP tool result: name=... isError=... text=...` (≤300 символов), `Test MCP connected: server=test_mcp endpoint=http://IP:порт`; заголовки, токены и аудио не логируются;
- UI: состояние движка (включая паузу по аудио-фокусу), модель, wake word, уровень микрофона, распознанный текст, ответ, статус TTS;
- сохранена диагностика этапа 5 (запись/тон) — она доступна только при остановленном движке.

Чего на этом этапе намеренно **нет**:

- Home Assistant, реальных устройств, токенов и авторизации;
- постоянного включённого сетевого соединения: при выключенном Test MCP сеть не используется;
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
giga_edge runtime: spotter → offline_assistant (eou + asr) → function_calling → tts
        │                                                        │
        │  Test MCP off: config.local_dialogue.yaml (локальная LLM, без инструментов)
        │  Test MCP on : config.yaml (HA-граф) → mcp → mcp_http → web_transport_curl → virtual_house
        │
        ├─ user_query_text  ──► UI «Распознанная речь»
        ├─ assistant_session ─► UI «Ответ ассистента»
        └─ tts_audio (SynthesizedAudio) ──► nativePollTtsAudio() ──► Kotlin AudioTrack
```

- Native-часть владеет `RuntimeManager`/`Runtime` и подписками; Kotlin владеет только Android-аудио. Все колбэки в UI приходят в главный поток.
- Никакие JNI-вызовы не делаются из native worker thread: события складываются в очередь и забираются Kotlin-потоком (`nativePollEvent`), TTS — тоже через очередь (`nativePollTtsAudio`).
- `ReadPart` из `giga_edge::model_layout` не входит в shared runtime, поэтому загрузка одной части (`meta.json` + `model/` или `model.tar`) реализована в `native_engine.cpp` локально; там же выбирается версия `function_calling`: `config.local_dialogue.yaml` (Test MCP off) или `config.yaml` (Test MCP on).
- `nativeCreate(modelDir, testMcpUrl)`: пустой URL — локальный режим (`core/config.stage6.yaml` или `config.yaml`, если stage6-файла нет); непустой — тестовый MCP (`core/config.yaml` обязателен). В режиме Test MCP создаётся `mcp::CreateMcpCapability`, регистрируется `mcp::IMCPCapability`, транспорт `CurlWebTransport` (таймауты 12 с / 4 с на connect, `bypass_proxy=true`), `mcp_http::CreateHttpConnection` с пустыми заголовками, обёртка `LoggingConnection` (только технические логи, заголовки не логируются), `OnConnectionAdded("test_mcp", conn)` и ожидание id сервера до 8 с. Порядок остановки: `close()` → `OnConnectionRemoved` → `transport->Shutdown()` → сброс connection/capability/transport → runtime → manager.
- `SafeEndpoint()` печатает в лог только `scheme://host[:port]` (без пути, query и userinfo).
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
      ├─ AndroidManifest.xml                 # RECORD_AUDIO, FOREGROUND_SERVICE(_MICROPHONE), POST_NOTIFICATIONS, WAKE_LOCK, INTERNET, ACCESS_NETWORK_STATE; service type microphone; usesCleartextTraffic=true (локальный тестовый http)
      ├─ cpp/
      │  ├─ CMakeLists.txt                   # find_package(giga_edge_runtime)
      │  └─ native_engine.cpp                # JNI + графы SDK + Test MCP (mcp/mcp_http/web_transport_curl)
      ├─ java/com/gigaedge/android/
      │  ├─ MainActivity.kt                  # UI, разрешения, bind к сервису, настройка Test MCP
      │  ├─ AssistantService.kt              # foreground-сервис microphone, уведомление, WakeLock, аудио-фокус
      │  ├─ TestMcpSettings.kt               # SharedPreferences test_mcp_prefs, URL по умолчанию, валидация
      │  ├─ NativeEngine.kt
      │  ├─ NativeRuntimeController.kt       # AudioRecord/AudioTrack, mute микрофона во время TTS
      │  └─ AudioProbeController.kt          # диагностика этапа 5
      └─ res/
         ├─ layout/activity_main.xml
         ├─ drawable/ (иконка, иконка уведомления, фон карточки, индикатор)
         └─ values/ (строки, цвета, тема)
```

## Подготовка SDK runtime

Нужен установленный runtime SDK этапа 9 (собран с `COMPILE_SHARED_RUNTIME=ON`, `llama.cpp` и MCP/HTTP-модулями). В рабочем дереве он уже лежит здесь:

```text
C:\dev\giga-edge-workspace\giga-edge-sdk\build_android_arm64\install
├─ include/                     # публичные заголовки SDK + jsoncpp
└─ lib/
   ├─ libgiga_edge_runtime.so   # stripped, 46 488 160 байт (llama.cpp + MCP/HTTP/curl внутри)
   └─ cmake/giga_edge_runtime/
```

Сборка runtime этапа 9 (кратко, из корня `giga-edge-sdk` в Git Bash из `vcvars64`):

```bash
./tools/scripts/build_giga_edge.sh --target-os android_arm64 \
  --ndk-root "$ANDROID_NDK_HOME" --android-api 31 \
  --preset stage9 --skip-tests --jobs 4 --build-giga-edge-only \
  --giga-edge-args "-DCOMPILE_SHARED_RUNTIME=ON -DGIGA_EDGE_STRIP_NODE_DOCS=ON"
# штатный install кладёт неужатый .so; для APK нужен stripped-вариант:
"$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-strip.exe" \
  --strip-unneeded build_android_arm64/giga_edge/giga_edge/libgiga_edge_runtime.so
cp build_android_arm64/giga_edge/giga_edge/libgiga_edge_runtime.so \
   build_android_arm64/install/lib/libgiga_edge_runtime.so
```

- `--preset stage9` — локальный пресет `cmake/presets/stage9.cmake` (в `giga-edge-sdk/cmake/presets/`, не входит в upstream-коммит `9456bd9`): модули `assistant_core common events features function_calling llm mcp mcp_http model personalization smart_home_ha spotter synthesis_text tts web web_transport_curl`; `TFLITE_ENABLED=ON`, `ONNXRUNTIME_ENABLED=ON`, `USE_VITS_BACKEND=ON`, `LLAMA_CPP_ENABLED=ON`.
- Runtime stripped: **46 488 160 байт**, SHA-256 `4B51F684106CE2B3DCDEB430A120D15513EFD2DFEB874D1F3530E78045CC69F0`; `DT_NEEDED`: `libm`, `liblog`, `libdl`, `libz`, `libc++_shared`, `libc` (curl/openssl слинкованы статически). Копия: `..\logs\stage-09\libgiga_edge_runtime.stripped.so`, рецепт: `..\logs\stage-09\build-shared-runtime.sh/.log`, проверка: `..\logs\stage-09\runtime-info.txt`.
- Если дерево SDK лежит в другом месте, передайте Gradle-параметр `-PgigaEdgeInstallDir=<путь>\install`.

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

Для Test MCP (этап 9) на устройстве уже лежат нужные upstream-конфиги: `core/config.yaml` (демо-конфиг ядра с блоком `model_environments.mcp`) и `function_calling/model/config.yaml` (граф Home Assistant adapter). Если их нет, скопируйте из `giga-edge-sdk/example/offline_assistant/model/` в соответствующие каталоги модели на телефоне; без них Test MCP завершится понятной ошибкой (`Test MCP requires core/config.yaml ...` / `... function_calling/model/config.yaml ...`), а локальный режим продолжит работать как раньше.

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

На телефоне включены «Отладка по USB» и «Установка через USB», телефон разблокирован. Для локального режима (Test MCP выключен) можно включить **режим полёта** вручную (или `adb shell cmd connectivity airplane-mode enable`, если разрешено HyperOS) — сеть не нужна. Для Test MCP, наоборот, включите Wi‑Fi и убедитесь, что телефон и ноутбук в одной сети (см. раздел «Test MCP: виртуальный дом на Windows»).

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
cd C:\dev\giga-edge-workspace\GigaEdgeAndroid
& $adb install -r .\app\build\outputs\apk\debug\app-debug.apk
& $adb shell am start -W -n com.gigaedge.android/.MainActivity
```

Первый запуск после установки запросит `RECORD_AUDIO`; при первом нажатии «Запустить» потребуется `POST_NOTIFICATIONS` (постоянное уведомление обязательно). Без любого из этих разрешений сервис не запускается и показывает ошибку.

Для стабильной фоновой работы на MIUI/HyperOS разрешите в настройках приложения **Автозапуск** (если пункт доступен) и **Экономия батареи → Без ограничений**.

## Ручная проверка локального режима (Test MCP выключен, режим полёта обязателен)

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

## Test MCP: виртуальный дом на Windows (этап 9)

`giga-edge-sdk/example/offline_assistant/virtual_house` — тестовый «дом у озера» на чистом Python 3 (stdlib `http.server`), без Home Assistant и без реальных устройств. Штатный `run.sh` рассчитан на macOS/Linux; на Windows сервер запускается напрямую Python-ом 3.12 (WSL/VM/Docker не нужны):

```powershell
cd C:\dev\giga-edge-workspace\giga-edge-sdk\example\offline_assistant\virtual_house
python house.py --host 0.0.0.0 --port 8124
```

- **MCP endpoint:** `http://<LAN-IP-ноутбука>:8124/api/mcp/assist` — Streamable HTTP (JSON-ответы), диалект Home Assistant MCP Server: `initialize` → `virtual-house` / protocol `2025-11-25`, 13 tools (`homeassistant__GetLiveContext`, `intent__HassTurnOn/Off/SetPosition/StopMoving`, `light__HassLightSet`, `vacuum__*`, `climate__HassClimateSetTemperature`, `media_player__HassSetVolume/Mute/Unmute`, `script__good_morning`), ресурс `homeassistant://assist/context-snapshot`; токен не требуется.
- **REST для страницы:** `/api/scene`, `/api/events`, `/api/devices/<id>`, `/api/chat`, `/api/report`, `/api/reset`, `/api/house`. 3D-страница (`web/`) требует сборки Node.js 20.19+/22.12+; Node на ноутбуке не установлен, поэтому `/` отдаёт 404 — на MCP это не влияет. `/api/devices` (коллекция) тоже 404, список устройств берётся из `/api/scene`.
- **LAN IP и firewall:** `127.0.0.1` на телефоне — это сам телефон, поэтому в приложении указывается LAN-IP ноутбука (например, `192.168.1.50` в сети `HomeWiFi` или `192.168.1.50` в `OtherWiFi`). Один раз откройте входящий TCP 8124 в брандмауэре Windows (от имени администратора):

```powershell
New-NetFirewallRule -DisplayName "GigaEdge virtual house MCP 8124" -Direction Inbound `
  -Protocol TCP -LocalPort 8124 -Action Allow -Profile Any -RemoteAddress LocalSubnet
```

Проверка из Windows: `http://127.0.0.1:8124/api/scene`; с телефона — `nc -w 5 <LAN-IP> 8124` или просто запуск движка с включённым Test MCP. После теста `house.py` останавливается по `Ctrl+C`, правило можно удалить: `Remove-NetFirewallRule -DisplayName "GigaEdge virtual house MCP 8124"`.

### Настройка в приложении

В блоке **«Test MCP (виртуальный дом)»** (внизу экрана):

- CheckBox **«Включить Test MCP (virtual_house)»** — по умолчанию снят; пока снят, работает локальный диалог этапа 7 без инструментов и без сети;
- поле **Test MCP URL** — по умолчанию `http://192.168.1.50:8124/api/mcp/assist` (LAN-IP тестового ноутбука в сети `HomeWiFi`); при другой сети замените IP ноутбука. Допускается только `http://` или `https://` с хостом и путём, без логина/пароля в URL (`@` запрещён);
- строка статуса: «Выключено: локальный диалог без инструментов и без сети (этап 7).» / «Включено: <url> — подключение при запуске движка (без токена, только тестовый endpoint).» / предупреждение о некорректном URL;
- значения сохраняются в `SharedPreferences` (`test_mcp_prefs`) сразу при изменении; пока движок запущен/загружается, поля заблокированы — новая настройка применяется при следующем нажатии **«Запустить»**. Если Test MCP включён, а URL некорректен, «Запустить» показывает ошибку и не стартует движок.

### Ручная проверка Test MCP

1. Запустите `house.py` на ноутбуке и проверьте, что телефон и ноутбук в одной Wi‑Fi сети; при необходимости откройте порт 8124 в firewall.
2. В приложении в блоке Test MCP включите CheckBox и убедитесь, что URL соответствует LAN-IP ноутбука и статус — «Включено: …».
3. Нажмите **«Запустить»**, дождитесь «Слушает» (~6–8 с: загрузка модели + подключение MCP).
4. Скажите **«Гига Ёж, какая температура в гостиной?»** — безопасное чтение: модель вызывает `homeassistant__GetLiveContext`, в ответе значение датчика `24.5`.
5. Скажите **«Гига Ёж, включи свет в спальне»** — тестовое действие: `intent__HassTurnOn` для виртуальных ламп спальни; состояние в `/api/scene` меняется (`Свет в спальне`: `on_off=false → true`). Модель трактует «свет в спальне» как все лампы комнаты (включая «Ночник в спальне»).
6. Скажите **«Гига Ёж, выключи свет в спальне»**, чтобы вернуть состояние, затем нажмите **«Остановить»**.
7. Выключите CheckBox Test MCP (или оставьте как есть — настройка сохраняется) и убедитесь, что после повторного запуска с выключенной настройкой работает локальный диалог без MCP.

Ожидаемые строки в logcat для включённого Test MCP:

```text
I/GigaEdgeService: engine start: test_mcp=on
I/GigaEdgeRuntime: engine start: Stage 9 Test MCP enabled, no token
I/GigaEdgeNative: part function_calling registered (Stage 9 Test MCP, config.yaml)
I/GigaEdgeNative: MCP initialize ok: server=virtual-house version=1 protocol=2025-11-25
I/GigaEdgeNative: MCP tools/list ok: count=13 names=homeassistant__GetLiveContext,intent__HassTurnOn,...
I/GigaEdgeNative: MCP resources/list ok: count=1
I/GigaEdgeNative: MCP resources/templates/list ok
I/GigaEdgeNative: Test MCP connected: server=test_mcp endpoint=http://192.168.1.50:8124 (no token, test endpoint only)
I/GigaEdgeNative: model is ready: parts registered, tts=1, function_calling=1 (Stage 9 test MCP connected, tools enabled, no Home Assistant)
I/GigaEdgeNative: MCP resource read: uri=homeassistant://assist/context-snapshot bytes=...
I/GigaEdgeNative: session started: activation=word
I/GigaEdgeNative: MCP tool call: name=homeassistant__GetLiveContext args={"area":"Гостиная","domain":"sensor","name":"Датчик температуры в гостиной"}
I/GigaEdgeNative: MCP tool result: name=homeassistant__GetLiveContext isError=0 text={"result": "Live Context: ... state: '24.5' ..."}
I/GigaEdgeNative: session reply: source=ASSISTANT reason='' text_bytes=...
I/GigaEdgeNative: MCP tool call: name=intent__HassTurnOn args={"area":"Спальня","domain":["light"],"name":"Свет в спальне"}
I/GigaEdgeNative: MCP tool result: name=intent__HassTurnOn isError=0 text={"speech": {}, "response_type": "action_done", ... "failed": []}}
```

Для выключенного Test MCP — строки этапа 7 (`engine start: test_mcp=off`, `engine start: local dialogue, no MCP, no network`, `part function_calling registered (Stage 7 local dialogue, config.local_dialogue.yaml)`, `model is ready: ... (local dialogue, no MCP, no tools)`), строк `MCP ...` нет.

## Проверено на POCO (этап 9)

POCO M4 Pro 4G (`2201117PG`, `fleur`), Android 13 / API 33, `arm64-v8a`, HyperOS `OS1.0.8.0.TKERUXM`; телефон в Wi‑Fi `HomeWiFi` (`192.168.1.37/24`), ноутбук с `house.py` — в той же сети (`192.168.1.50/24`), после теста ноутбук возвращён в `OtherWiFi`:

- APK 0.5.0 (versionCode 5), 51 104 745 байт, SHA-256 `AAF1845239F753D58193D241D30141E085DBFF7B76997EF479165F9D111B70CA`; разрешения: `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS`, `WAKE_LOCK`, `INTERNET`, `ACCESS_NETWORK_STATE`; `usesCleartextTraffic=true`;
- runtime этапа 9 (stripped): 46 488 160 байт, SHA-256 `4B51F684106CE2B3DCDEB430A120D15513EFD2DFEB874D1F3530E78045CC69F0`; `DT_NEEDED` без новых системных библиотек;
- **Test MCP выключен (по умолчанию):** `engine start: test_mcp=off` → `local dialogue, no MCP, no network`, модель готова за ~5,7 с; на «какая температура в гостиной?» ответила локальная LLM (`source=ASSISTANT`, 65 байт, TTS) без инструментов — «в гостиной нет датчиков температуры»; строк MCP-активности в логе нет;
- **Test MCP включён:** `MCP initialize ok: server=virtual-house version=1 protocol=2025-11-25`, `MCP tools/list ok: count=13 names=...`, `MCP resources/list ok: count=1`, `Test MCP connected: server=test_mcp endpoint=http://192.168.1.50:8124`, чтение `homeassistant://assist/context-snapshot` (~6 КБ), модель готова за ~6 с;
- **чтение:** «какая температура в гостиной?» → `homeassistant__GetLiveContext` (sensor, `Датчик температуры в гостиной`) → `isError=0`, `state: '24.5'` → `source=ASSISTANT` (53 байта) → TTS 24 кГц;
- **действие:** «включи свет в спальне» → `GetLiveContext` (`Свет в спальне`: `off`) → `intent__HassTurnOn` (`light.light_3`, `action_done`, `failed: []`) → ответ 42 байта → TTS; в `/api/scene` `Свет в спальне` `on_off: false → true`. Модель также включила «Ночник в спальне» (уже был включён) — граф трактует «свет в спальне» как все лампы комнаты;
- **повтор и возврат состояния:** «выключи свет в спальне» → `intent__HassTurnOff` для `light.light_3` и `light.light_4` (`action_done`) → `Свет в спальне` снова `off` (исходное состояние восстановлено; «Ночник в спальне» тоже выключен — он был включён до теста, состояние виртуального дома хранится только в памяти и после теста процесс остановлен);
- **Stop** кнопкой в приложении (`reason=ui_stop_button`) в каждом раунде: `engine stopped` → `AudioRecord released` → `wake lock released` → `audio focus abandoned` → `foreground stopped: notification removed` → `service stopped`; `dumpsys power` — `Wake Locks: size=0`, `dumpsys activity services` — `startRequested=false`;
- **падений** (`FATAL`, `Fatal signal`, tombstone) нет;
- **секреты:** в логах нет `Authorization`/`Bearer`/`password`/`api_key`/`secret`/`token=`; заголовки и аудио не логируются; в логе endpoint только `http://192.168.1.50:8124`;
- после теста настройка Test MCP снова выключена (`enabled=false`, default), приложение перезапущено; `house.py` остановлен, правило firewall удалено, ноутбук возвращён в Wi‑Fi `OtherWiFi`.

Подробности и логи: `..\logs\stage-09\verify-summary.md`, `..\PROGRESS.md`.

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

- **Test MCP — только тестовый режим виртуального дома:** без токена и авторизации, по cleartext `http://` (поэтому `usesCleartextTraffic=true` и разрешение `INTERNET` в манифесте). Это не интеграция с Home Assistant и не реальные устройства; этап 10 (реальный HA, Long-Lived Access Token, Android Keystore, экран Connect/Disconnect) не реализован.
- **Длительный тест 30–60 минут (расход батареи и нагрев)** по-прежнему не выполнялся — пропущен по решению пользователя на этапе 8. Stop кнопкой в приложении («Остановить») проверен на этапе 9 во всех раундах (`reason=ui_stop_button`).
- Обработка потери аудио-фокуса, отказа разрешений и ошибок `AudioRecord` реализована в коде, но на устройстве отдельно не воспроизводилась.
- Ошибочные сценарии Test MCP (недоступный сервер/таймаут 8 с, некорректный URL в UI, отсутствие `core/config.yaml` или `function_calling/model/config.yaml`) реализованы в коде, но на устройстве отдельно не воспроизводились.
- URL по умолчанию `http://192.168.1.50:8124/api/mcp/assist` привязан к сети `HomeWiFi` (LAN-IP ноутбука `192.168.1.50`); в сети `OtherWiFi` IP ноутбука `192.168.1.50`, поэтому URL нужно изменить в приложении. Телефон и ноутбук должны быть в одной Wi‑Fi сети (телефон не удалось переключить на `OtherWiFi` командами adb — MIUI блокирует `cmd wifi connect-network`; ноутбук на время теста был переключён на `HomeWiFi` вручную).
- Виртуальный дом `house.py` хранит состояние только в памяти, не автозапускается и после теста остановлен; 3D-страница не собрана (нет Node.js), `/` возвращает 404 — MCP и REST-состояние (`/api/scene`) работают.
- `uiautomator dump` на HyperOS не снимает текст ответа во время активной сессии (ошибка/устаревший дамп), поэтому текст ответов в UI не сохранён; ответы подтверждены `session reply: source=ASSISTANT`, строками TTS и словами пользователя. Текст ответа намеренно не пишется в logcat.
- `GigaEdge-LLM` — компактная (129M) модель для команд умного дома, а не универсальный чат-ассистент: фразы вне домена (музыка, таймеры, дата/время) она может отклонить или ответить коротко и ограниченно. Это поведение модели, а не подмена вывода. В режиме Test MCP она трактует «свет в спальне» как все лампы комнаты и делает `GetLiveContext` перед каждым действием.
- Mock-каталог инструментов не реализован (технически возможен локально через `scene_snapshot`/`tool_specs`/`tool_result` и локальный узел-исполнитель, но требует кастомного графа).
- Сервис не запускается из boot receiver и не перезапускается системой после смерти процесса (`START_NOT_STICKY`); для возобновления нужно открыть приложение и нажать Start.
- Модель занимает около 604 МиБ в app-private storage и не входит в APK; `function_calling/` (86 МиБ) нужно положить вручную.
- На MIUI/HyperOS для фоновой работы может требоваться разрешение Autostart и режим батареи «Без ограничений».

## Диагностика аудио (этап 5)

В блоке «Диагностика звука» остались кнопки **«Начать запись»** и **«Проверить динамик»**. Они доступны только при остановленном движке, чтобы не удерживать два `AudioRecord` одновременно. Запись показывает уровень/RMS/пик/длительность и ничего не сохраняет на диск; тон — 440 Гц, 24 кГц.

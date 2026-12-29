# Giga Edge для Android — голосовой ассистент на POCO M4 Pro 4G

Кастомное Android-приложение (Kotlin, только Android framework, без AndroidX/Compose) — локальный голосовой
ассистент с wake word **«Гига Ёж»**, распознаванием речи, локальной LLM, синтезом речи и управлением умным домом
через MCP: тестовый виртуальный дом по LAN и настоящий Home Assistant по HTTPS.

> ## Исходный Giga Edge
>
> Приложение построено на **[Giga Edge SDK](https://github.com/salute-developers/giga-edge-sdk)** (© Giga,
> лицензия MIT) — C++17-фреймворке для локальных голосовых ассистентов (hotword, ASR, LLM с tool calls по MCP,
> TTS; бэкенды llama.cpp, ONNX Runtime, TensorFlow Lite).
>
> - Исходный репозиторий: **<https://github.com/salute-developers/giga-edge-sdk>**
> - Пример голосового ассистента для Home Assistant:
>   <https://github.com/salute-developers/giga-edge-sdk/tree/main/example/offline_assistant>
> - Модели (MIT): [ai-sage/GigaEdge-Models](https://huggingface.co/ai-sage/GigaEdge-Models) (wake word, GigaAM v4,
>   EOU, TTS) и [ai-sage/GigaEdge-LLM](https://huggingface.co/ai-sage/GigaEdge-LLM) (LLM для function calling)
>
> **В этот репозиторий входит только Android-клиент и документация.** Исходники SDK, его runtime-библиотека и
> модели здесь не лежат: SDK собирается отдельно из upstream-репозитория (см. «Сборка runtime SDK»). Все права на
> Giga Edge SDK и модели принадлежат их авторам; SDK и модели распространяются под лицензией MIT.

## Что умеет приложение

- **Полностью локальный контур без сети (режим по умолчанию):** wake word «Гига Ёж», распознавание речи GigaAM v4,
  локальная LLM `GigaEdge-LLM` (llama.cpp, GGUF) и озвучивание ответа (VITS, 24 кГц). Модель загружается из
  app-private storage, аудио не сохраняется и никуда не отправляется.
- **Фоновое прослушивание:** foreground-сервис `AssistantService` с типом `microphone`, постоянное уведомление с
  кнопкой «Остановить», частичный `WakeLock` и аудио-фокус. Работает после сворачивания приложения и при
  выключенном экране; во время озвучивания ответа микрофон глушится, чтобы ассистент не сработал на свой голос.
- **Test MCP на виртуальном доме (этап 9, необязательно):** подключение по Streamable HTTP к
  `virtual_house` из Giga Edge SDK (`python house.py --host 0.0.0.0 --port 8124`, endpoint
  `http://<LAN-IP>:8124/api/mcp/assist`) без токена и без Home Assistant — чтение датчика и управление
  виртуальными лампами по LAN. Включается только явно (CheckBox «Включить Test MCP (virtual_house)»).
- **Настоящий Home Assistant MCP (этап 10):** подключение к HA MCP Server (`https://<host>/api/mcp/assist`) с
  Long-Lived Access Token. Отдельный экран настроек: MCP URL, токен, переключатель **Connect to Home Assistant**,
  кнопки **«Сохранить»** и **«Отключить и удалить токен»**, живое состояние подключения, списки доступных
  **tools** и **сущностей** из `homeassistant://assist/context-snapshot`.
- **Безопасность токена:** Long-Lived Access Token шифруется AES-256-GCM ключом, созданным в `AndroidKeyStore`
  (alias `gigaedge_ha_token_key_v1`); в `SharedPreferences` хранятся только IV и шифртекст. Токен не пишется в
  logcat, не показывается после сохранения, передаётся только в заголовке `Authorization: Bearer` к указанному
  MCP URL. Экран настроек защищён `FLAG_SECURE` (скриншоты и превью в недавних приложениях заблокированы).
- **HTTPS с проверкой сертификата:** в APK упакован Mozilla CA bundle (`assets/cacert.pem`), который передаётся
  curl/OpenSSL как `CURLOPT_CAINFO`; проверка сертификата не отключается.
- **Взаимоисключающие режимы:** Test MCP и Home Assistant нельзя включить одновременно (UI автоматически выключает
  другой режим, сервис и native дополнительно проверяют это). Пока оба выключены — сеть не используется.
- **Прозрачные логи:** в logcat пишутся только технические события: имена MCP-инструментов, сжатые аргументы
  (≤200 символов), усечённые результаты (≤300 символов), размеры и коды ошибок; заголовки, токены, аудио и текст
  ответов ассистента в логи не попадают.

## Проверено на устройстве

POCO M4 Pro 4G (`2201117PG`, `fleur`), Android 13 / API 33, `arm64-v8a`, HyperOS `OS1.0.8.0.TKERUXM`:

- APK 0.6.1 (versionCode 7), 51 187 504 байта, SHA-256
  `640E9994D8566DF81FDF35483B2A278433481F03BCD901866EF69F9CFC4B3F70`. Версия 0.6.1 отличается от 0.6.0 только
  placeholder-адресами по умолчанию и подсказками (реальные адрес/сущности из публичной сборки и документации убраны);
  функциональные проверки ниже выполнены на 0.6.0 (тот же код, кроме значений по умолчанию).
- Локальный режим: wake word, ASR, локальная LLM (`source=ASSISTANT`), TTS; работа в фоне и при выключенном экране;
  Stop освобождает микрофон, `WakeLock` и аудио-фокус.
- Test MCP (`virtual_house`): подключение, `tools/list` (13 инструментов), чтение датчика (24.5 °C) и включение /
  выключение виртуальной лампы через `intent__HassTurnOn` / `intent__HassTurnOff`, возврат состояния.
- Home Assistant 2026.12.3 (HTTPS-endpoint пользователя; в примерах — placeholder
  `https://ha.example.com/api/mcp/assist`): чтение реального датчика температуры (`homeassistant__GetLiveContext` →
  значение от HA, в том числе после переименования сущности) и управление одной разрешённой лампой (в примерах —
  `Тестовая лампа`, `light.test_lamp`): включение и выключение с `action_done`, подтверждено визуально. После
  ограничения экспозиции Assist HA отдаёт 7 инструментов вместо 12.
- Реальные имена сущностей и комнат, значения датчиков, адрес Home Assistant, LAN-IP и SSID в документации и коде
  заменены на placeholder-примеры; токен в логах и репозитории отсутствует, в `ha_prefs.xml` — только шифртекст и IV.

## Важное ограничение Home Assistant

Компактная локальная LLM (`GigaEdge-LLM`) имеет контекст **3072 токена**. Если в Home Assistant экспонировано много
сущностей, `context-snapshot` становится слишком большим (в тесте 17,8 КБ) и модель отвечает fallback-текстом
(`LLM context overflow`). По инструкции этапа 10 откройте в HA доступ только к одной тестовой лампе и одному
датчику температуры: Настройки → Голосовые помощники (Voice assistants) → **Expose / Показать**. При snapshot
2,5–2,7 КБ сцена помещается в контекст и ответы идут от LLM. Приложение не меняет права и экспозицию HA
самостоятельно.

## Как это устроено

```text
MainActivity ──bind──► AssistantService (foreground, type=microphone, WakeLock, аудио-фокус)
                              │
                              ▼
                    NativeRuntimeController (AudioRecord 16 кГц → native; TTS → AudioTrack 24 кГц)
                              │ JNI
                              ▼
                    native_engine.cpp (RuntimeManager/Runtime Giga Edge SDK)
                              │
        spotter → offline_assistant (EOU + ASR) → function_calling (LLM) → TTS (VITS)
                              │
        local: config.local_dialogue.yaml (без сети и инструментов)
        Test MCP: config.yaml → mcp → mcp_http → web_transport_curl → virtual_house (HTTP, LAN)
        Home Assistant: config.yaml → mcp → mcp_http → web_transport_curl (HTTPS + CA) → HA MCP Server
                        Authorization: Bearer <токен из Android Keystore>, токен не логируется
```

## Структура репозитория

```text
.
├─ README.md                  # этот файл — описание проекта
├─ PROGRESS.md                # подробный журнал этапов 0–10: что сделано, как проверено, ограничения
├─ .gitignore
└─ GigaEdgeAndroid/           # Android-проект (Gradle 8.10.2, AGP 8.7.3, Kotlin 2.0.21)
   ├─ README.md               # подробная техническая инструкция: сборка SDK/APK, модель, HA, Test MCP, логи
   ├─ sdk-preset/stage9.cmake # локальный CMake-пресет Giga Edge SDK для Android (mcp, mcp_http, web_transport_curl, …)
   ├─ model-overrides/        # core/config.stage6.yaml и function_calling/model/config.local_dialogue.yaml
   ├─ app/src/main/cpp/native_engine.cpp     # JNI-мост, выбор графа, MCP-транспорт, логи
   ├─ app/src/main/java/com/gigaedge/android/
   │  ├─ MainActivity.kt, AssistantService.kt, NativeRuntimeController.kt, AudioProbeController.kt
   │  ├─ TestMcpSettings.kt, HomeAssistantSettings.kt, CaBundle.kt, HomeAssistantSettingsActivity.kt
   ├─ app/src/main/res/ …                    # layout/activity_main.xml, activity_ha_settings.xml, строки, темы
   └─ app/src/main/assets/cacert.pem         # Mozilla CA bundle для HTTPS (снимок curl.se от 2026-12-03)
```

Подробности, скриншоты логов, команды сборки и ограничения — в **[GigaEdgeAndroid/README.md](GigaEdgeAndroid/README.md)**.
История разработки по этапам — в **[PROGRESS.md](PROGRESS.md)**.

## Требования

| Компонент | Версия |
|---|---|
| ОС для сборки | Windows 10/11 (PowerShell, Git Bash; WSL/VM/Docker не требуются) |
| JDK | 17 (Temurin 17, `JAVA_HOME`) |
| Android SDK | platform `android-34`, build-tools `34.0.0`, platform-tools |
| Android NDK | 29.0.14206865 (r29) |
| CMake | 3.22.1 (из Android SDK) + Ninja |
| Gradle / AGP / Kotlin | 8.10.2 (wrapper) / 8.7.3 / 2.0.21 |
| Устройство | Android 13+ (API 31+), `arm64-v8a` (проверено на POCO M4 Pro 4G) |

## Сборка runtime SDK

Понадобятся исходники [Giga Edge SDK](https://github.com/salute-developers/giga-edge-sdk) (ветка `main`) и
локальный пресет из этого репозитория `GigaEdgeAndroid/sdk-preset/stage9.cmake`.

```bash
# из корня giga-edge-sdk (Git Bash в окружении vcvars64)
cp <путь>/GigaEdgeAndroid/sdk-preset/stage9.cmake cmake/presets/stage9.cmake

./tools/scripts/build_giga_edge.sh --target-os android_arm64 \
  --ndk-root "$ANDROID_NDK_HOME" --android-api 31 \
  --preset stage9 --skip-tests --jobs 4 --build-giga-edge-only \
  --giga-edge-args "-DCOMPILE_SHARED_RUNTIME=ON -DGIGA_EDGE_STRIP_NODE_DOCS=ON"

# stripped-вариант в install/lib (нужен для APK)
"$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-strip.exe" \
  --strip-unneeded build_android_arm64/giga_edge/giga_edge/libgiga_edge_runtime.so
cp build_android_arm64/giga_edge/giga_edge/libgiga_edge_runtime.so \
   build_android_arm64/install/lib/libgiga_edge_runtime.so
```

Пресет `stage9` включает модули `assistant_core common events features function_calling llm mcp mcp_http model
personalization smart_home_ha spotter synthesis_text tts web web_transport_curl` и бэкенды TFLite, ONNX Runtime,
VITS, llama.cpp. Проверенный stripped runtime: 46 488 160 байт, SHA-256
`4B51F684106CE2B3DCDEB430A120D15513EFD2DFEB874D1F3530E78045CC69F0`.

## Сборка и установка приложения

```powershell
cd GigaEdgeAndroid
.\gradlew.bat assembleDebug --console=plain
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb install -r .\app\build\outputs\apk\debug\app-debug.apk
& $adb shell am start -W -n com.gigaedge.android/.MainActivity
```

Gradle по умолчанию ищет runtime SDK в `../giga-edge-sdk/build_android_arm64/install` (рядом с папкой
репозитория); другой путь задаётся так: `.\gradlew.bat assembleDebug -PgigaEdgeInstallDir=<путь>\install`.

Модели (~604 МиБ) в APK не входят и кладутся на телефон вручную: `ai-sage/GigaEdge-Models` (части `core`,
`spotter`, `offline_assistant`, `asr`, `eou`, `tts`) и `ai-sage/GigaEdge-LLM` (`function_calling`). Полная
инструкция с командами `adb push` — в [GigaEdgeAndroid/README.md](GigaEdgeAndroid/README.md#модель-на-телефоне).

## Настройка Home Assistant (кратко)

1. В Home Assistant (2026.9+; проверено на 2026.12.3) включите интеграцию **Model Context Protocol Server**, создайте
   отдельного пользователя с минимальными правами и его **Long-Lived Access Token**.
2. В Настройки → Голосовые помощники → Expose оставьте доступными только одну тестовую лампу и один датчик
   температуры (см. ограничение про размер контекста выше).
3. В приложении: главный экран → **«Настройки Home Assistant…»** → укажите MCP URL вашего HA вместо
   placeholder-примера `https://ha.example.com/api/mcp/assist`, вставьте токен, включите **Connect to Home
   Assistant**, нажмите **«Сохранить»**.
4. На главном экране нажмите **«Запустить»**, дождитесь «Слушает». На экране настроек HA отображаются состояние
   подключения, доступные tools и сущности.
5. Проверьте чтение датчика и управление одной лампой. Для отключения интеграции и удаления токена используйте
   **«Отключить и удалить токен»**.

Токен не коммитьте и не пересылайте в чатах; вводите его только в приложении.

## Ограничения

- Компактная LLM рассчитана на команды умного дома; фразы вне домена она может отклонить. При большой экспозиции
  HA сцена не помещается в контекст 3072 токена — нужна минимальная экспозиция Assist.
- Длительный тест 30–60 минут (расход батареи и нагрев) не выполнялся. Негативные сценарии (неверный/отозванный
  токен, таймаут, недоступный сервер, ошибки разрешений и аудио-фокуса) реализованы с понятными ошибками, но на
  устройстве отдельно не воспроизводились.
- `resources/templates/list` в HA MCP Server 2026.12.3 не поддерживается (`-32601`, не критично для работы).
- `usesCleartextTraffic="true"` оставлен в манифесте ради локального Test MCP и локального http-HA; боевой HA
  работает по HTTPS. CA bundle — статический снимок Mozilla (2026-12-03) в APK.
- Исходники SDK, runtime и модели не входят в репозиторий; для сборки нужен отдельно собранный Giga Edge SDK.

## Ссылки

- **Исходный Giga Edge SDK:** <https://github.com/salute-developers/giga-edge-sdk>
- Пример `offline_assistant` (Home Assistant + virtual_house): <https://github.com/salute-developers/giga-edge-sdk/tree/main/example/offline_assistant>
- Модели: [ai-sage/GigaEdge-Models](https://huggingface.co/ai-sage/GigaEdge-Models), [ai-sage/GigaEdge-LLM](https://huggingface.co/ai-sage/GigaEdge-LLM)
- Подробная документация приложения: [GigaEdgeAndroid/README.md](GigaEdgeAndroid/README.md)
- Журнал этапов 0–10: [PROGRESS.md](PROGRESS.md)

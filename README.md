# Giga Edge для Android — локальный голосовой ассистент с MCP

Кастомное Android-приложение (Kotlin, только Android framework, без AndroidX/Compose) — локальный голосовой
ассистент с wake word **«Гига Ёж»**, распознаванием речи, локальной LLM, синтезом речи и управлением умным домом
через MCP: тестовый виртуальный дом по LAN и настоящий Home Assistant по HTTPS. Подходит для любого устройства на
Android 13+ с 64-битным ARM-процессором (`arm64-v8a`).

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

## Готовая сборка (APK)

Для тех, кто не хочет собирать приложение сам, готовый APK прикреплён к релизу
**[v0.6.1](https://github.com/serrov/GigaEdgeAndroid/releases/tag/v0.6.1)** и лежит в репозитории:

- **Скачать:** [GigaEdgeAndroid-0.6.1.apk (GitHub Releases)](https://github.com/serrov/GigaEdgeAndroid/releases/download/v0.6.1/GigaEdgeAndroid-0.6.1.apk)
  (зеркало: [dist/GigaEdgeAndroid-0.6.1.apk](dist/GigaEdgeAndroid-0.6.1.apk)) — 51 187 504 байта (~48,8 МиБ)
- SHA-256: `640e9994d8566df81fdf35483b2a278433481f03bcd901866ef69f9cfc4b3f70` (также в
  [`dist/SHA256SUMS.txt`](dist/SHA256SUMS.txt) и в ассетах релиза)
- versionCode 7 / versionName 0.6.1, `arm64-v8a`, Android 13+ (API 31+), targetSdk 34
- подписан стандартным debug-ключом (`CN=Android Debug`) — обычная debug-сборка, достаточная для установки
  вручную; для публикации в Google Play понадобится отдельная release-подпись
- **модели в APK не входят** (~604 МиБ, скачиваются отдельно с Hugging Face), персональных адресов и токенов в
  APK нет: адреса по умолчанию — placeholder-примеры `https://ha.example.com/api/mcp/assist` и
  `http://192.168.1.50:8124/api/mcp/assist`

## Установка готового APK (без сборки)

Тестировалось на POCO M4 Pro 4G (Android 13 / HyperOS), но приложение не привязано к этой модели: подойдёт любой
телефон или планшет с Android 13+ и 64-битным ARM (`arm64-v8a`).

### 1. Проверьте устройство и освободите место

- Android 13+ (API 31+), процессор `arm64-v8a` (APK не содержит библиотек для x86/x86_64 и 32-битного ARM).
- Свободное место: ~50 МиБ под APK и ~700 МиБ под модели (итого на устройстве ~604 МиБ в `Android/data`).

### 2. Скачайте APK и сверьте SHA-256

```powershell
Get-FileHash .\GigaEdgeAndroid-0.6.1.apk -Algorithm SHA256
# сверить с dist/SHA256SUMS.txt (хеш должен совпасть)
```

На Linux/macOS: `sha256sum -c SHA256SUMS.txt`.

### 3. Установите APK

**С компьютера (рекомендуется, этот же `adb` понадобится для моделей):**

1. На телефоне: Настройки → О телефоне → 7 раз нажать «Номер сборки» → Параметры разработчика → включить
   **Отладка по USB**.
2. Подключить телефон кабелем, подтвердить отпечаток RSA на экране.
3. Выполнить:

```powershell
adb install -r GigaEdgeAndroid-0.6.1.apk
```

(`adb` входит в Android SDK platform-tools; можно установить отдельно или использовать полный путь к `adb.exe`.)

**Без компьютера:** скопируйте APK на телефон, откройте файловым менеджером и разрешите установку неизвестных
приложений для файлового менеджера/браузера; при предупреждении Play Protect выберите «Всё равно установить».

Нюансы установки:

- **Подпись:** если ранее уже была установлена `com.gigaedge.android`, подписанная другим ключом (другой компьютер
  или release-сборка), обновление поверх не встанет (`INSTALL_FAILED_UPDATE_INCOMPATIBLE` / «Приложение не
  установлено»). Удалите старую версию (`adb uninstall com.gigaedge.android`) и установите заново — **вместе со
  старым приложением удалятся настройки и зашифрованный токен HA**, их нужно будет ввести заново. Обновления,
  подписанные тем же debug-ключом, ставятся поверх с сохранением данных.
- **Только ARM64:** на x86-эмуляторе или 32-битном ARM установка завершится ошибкой
  `INSTALL_FAILED_NO_MATCHING_ABIS`.

### 4. Положите модели на телефон

**Модели не входят в APK.** Без них приложение открывается, но при нажатии «Запустить» появится ошибка загрузки
модели. Нужны две модели с Hugging Face (лицензия MIT, ~604 МиБ):

- [ai-sage/GigaEdge-Models](https://huggingface.co/ai-sage/GigaEdge-Models) — части `core`, `spotter`,
  `offline_assistant`, `asr`, `eou`, `tts`;
- [ai-sage/GigaEdge-LLM](https://huggingface.co/ai-sage/GigaEdge-LLM) — часть `function_calling`.

Команды выполняются на компьютере из папки с репозиторием (нужны `git clone`/архив репозитория и Python 3.12+):

```powershell
# 1) скачать модели (~604 МиБ)
py -m pip install -U huggingface_hub
$m = "$PWD\model"
hf download ai-sage/GigaEdge-Models --include "*/*" --local-dir $m
hf download ai-sage/GigaEdge-LLM --include "*/*" --local-dir $m
# если команда hf не найдена (Scripts Python не в PATH), замените две строки выше на:
# py -c "from huggingface_hub import snapshot_download as d; d('ai-sage/GigaEdge-Models', local_dir='model'); d('ai-sage/GigaEdge-LLM', local_dir='model')"

# 2) добавить override-конфиги из репозитория
Copy-Item .\GigaEdgeAndroid\model-overrides\function_calling\model\config.local_dialogue.yaml .\model\function_calling\model\ -Force
Copy-Item .\GigaEdgeAndroid\model-overrides\core\config.stage6.yaml .\model\core\ -Force

# 3) загрузить модели в приложение (телефон подключён по USB, отладка включена)
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"   # или adb из PATH
$dst = "/sdcard/Android/data/com.gigaedge.android/files/model"
& $adb shell mkdir -p $dst
foreach ($d in 'core','spotter','offline_assistant','asr','eou','tts','function_calling') {
  & $adb push ".\model\$d" "$dst/"
}
```

Нюансы работы с моделями:

- **`adb push` — рекомендуемый способ:** на Android 13 папка `Android/data` недоступна обычным файловым менеджерам.
  Можно использовать беспроводную отладку (Android 11+) или `adb` по USB.
- Копирование ~604 МиБ (80 файлов) занимает несколько минут; папку `model\.cache` копировать не нужно.
- Проверка на телефоне: `adb shell ls /sdcard/Android/data/com.gigaedge.android/files/model` — должны быть
  каталоги `core`, `spotter`, `offline_assistant`, `asr`, `eou`, `tts`, `function_calling`.
- Файл `function_calling/model/config.local_dialogue.yaml` обязателен для локального режима; `core/config.yaml` и
  `function_calling/model/config.yaml` приходят с моделями и нужны для Test MCP / Home Assistant.
- Переустановка APK с `adb install -r` (или обновление поверх с тем же ключом) модели и настройки сохраняет.

### 5. Первый запуск и разрешения

1. Откройте **Giga Edge**.
2. При первом нажатии **«Запустить»** разрешите **микрофон** (`RECORD_AUDIO`), а затем **уведомления**
   (`POST_NOTIFICATIONS`): без постоянного уведомления foreground-сервис не запустится.
3. На MIUI/HyperOS (как на тестовом POCO) дополнительно включите в настройках приложения **Автозапуск** и
   **Экономия батареи → Без ограничений** — иначе система может останавливать фоновое прослушивание.
4. Дождитесь статуса **«Слушает»** (~6–8 с загрузки модели), скажите **«Гига Ёж»** и фразу (например, «который
   час?»). Для локального режима сеть не нужна — можно включить режим полёта. Кнопка **«Остановить»** в приложении
   или в уведомлении освобождает микрофон, `WakeLock` и аудио-фокус.

### 6. Дополнительные режимы (по желанию)

- **Test MCP (виртуальный дом):** на компьютере запустите `python house.py --host 0.0.0.0 --port 8124` из
  `example/offline_assistant/virtual_house` (Giga Edge SDK), откройте входящий TCP 8124 в брандмауэре, в приложении
  в блоке «Test MCP (виртуальный дом)» замените placeholder `192.168.1.50` на LAN-IP компьютера (телефон и
  компьютер в одной Wi‑Fi сети), включите CheckBox и нажмите «Запустить». Подробнее — в
  [GigaEdgeAndroid/README.md](GigaEdgeAndroid/README.md#test-mcp-виртуальный-дом-на-windows-этап-9).
- **Home Assistant:** в HA включите интеграцию Model Context Protocol Server, создайте отдельного пользователя и
  Long-Lived Access Token, в приложении откройте «Настройки Home Assistant…», замените placeholder
  `https://ha.example.com/api/mcp/assist` на адрес вашего HA, вставьте токен, включите **Connect to Home
  Assistant** и нажмите «Сохранить», затем «Запустить». Экспозицию Assist держите минимальной (одна тестовая лампа
  и один датчик температуры) — см. ограничение про контекст LLM ниже. Подробнее — в разделе
  [Home Assistant MCP](GigaEdgeAndroid/README.md#home-assistant-mcp-этап-10).

### 7. Частые проблемы

| Симптом | Причина и решение |
|---|---|
| `INSTALL_FAILED_NO_MATCHING_ABIS`, «Приложение не установлено» | APK только для `arm64-v8a` и Android 13+; нужен 64-битный ARM-телефон |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | установлена сборка с другим ключом подписи: `adb uninstall com.gigaedge.android` (настройки и токен удалятся) и установить заново |
| «Модель: ошибка загрузки», движок не стартует | модели не скачаны или лежат не там; проверьте `/sdcard/Android/data/com.gigaedge.android/files/model/{core,spotter,offline_assistant,asr,eou,tts,function_calling}` и наличие `function_calling/model/config.local_dialogue.yaml`, `core/config.stage6.yaml` |
| Сервис останавливается в фоне / после блокировки экрана | разрешите автозапуск и «Без ограничений» для Giga Edge (MIUI/HyperOS), отключите оптимизацию батареи |
| Home Assistant: ошибка подключения, 401 или таймаут | проверьте URL (`.../api/mcp/assist`), что токен не отозван, есть интернет и HA доступен с телефона |
| Home Assistant отвечает заглушкой, в логе `LLM context overflow` | слишком много сущностей в Assist Expose — оставьте одну лампу и один датчик температуры |
| Test MCP не подключается | телефон и компьютер в одной Wi‑Fi сети, в URL LAN-IP компьютера (не `127.0.0.1`), порт 8124 открыт в брандмауэре, `house.py` запущен с `--host 0.0.0.0` |
| После переустановки пропали настройки и токен | `adb uninstall` или смена ключа подписи удаляют данные и ключ Android Keystore; введите URL и токен заново |
| Нужны технические логи | `adb logcat -s GigaEdgeNative:I GigaEdgeRuntime:I GigaEdgeService:I GigaEdgeHA:I AndroidRuntime:E` |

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

## Тестирование на POCO M4 Pro 4G

Приложение разрабатывалось как универсальное для Android 13+ / `arm64-v8a`; проверка выполнялась на POCO M4 Pro 4G
(`2201117PG`, Android 13 / API 33, HyperOS `OS1.0.8.0.TKERUXM`):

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
├─ dist/                      # готовый APK (GigaEdgeAndroid-0.6.1.apk) и SHA256SUMS.txt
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
| Android SDK | platform `android-35` (compileSdk 35, targetSdk 34), build-tools `36.0.0`, platform-tools |
| Android NDK | 29.0.14206865 (r29) |
| CMake | 3.22.1 (из Android SDK) + Ninja |
| Gradle / AGP / Kotlin | 8.10.2 (wrapper) / 8.7.3 / 2.0.21 |
| Устройство | любой Android 13+ (API 31+), `arm64-v8a` (тестировалось на POCO M4 Pro 4G) |

GigaEdge Enhance Android SDK v1.0.0 и модель `quality48` подключены локальными AAR в
`GigaEdgeAndroid/app/libs/` (официальный release, SHA-256 зафиксированы в `PROGRESS.md`).
Лицензия и third-party notices — в `licenses/giga-edge-enhance/`.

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

## Сборка APK из исходников

Если вы не хотите собирать сами — используйте готовый APK из раздела «Готовая сборка (APK)» выше.

```powershell
cd GigaEdgeAndroid
.\gradlew.bat assembleDebug --console=plain
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb install -r .\app\build\outputs\apk\debug\app-debug.apk
& $adb shell am start -W -n com.gigaedge.android/.MainActivity
```

Gradle по умолчанию ищет runtime SDK в `../giga-edge-sdk/build_android_arm64/install` (рядом с папкой
репозитория); другой путь задаётся так: `.\gradlew.bat assembleDebug -PgigaEdgeInstallDir=<путь>\install`.
Собранный APK кладётся в `GigaEdgeAndroid/app/build/outputs/apk/debug/app-debug.apk`; чтобы обновить готовую сборку
в репозитории, скопируйте его в `dist/` и обновите `dist/SHA256SUMS.txt`.

Модели (~604 МиБ) в APK не входят и кладутся на телефон вручную (см. раздел «Установка готового APK», шаг 4, и
[GigaEdgeAndroid/README.md](GigaEdgeAndroid/README.md#модель-на-телефоне)).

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

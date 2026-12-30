# Giga Edge для Android 0.7.0 — локальный голосовой ассистент с MCP

Кастомное Android-приложение (Kotlin, только Android framework, без AndroidX/Compose) — локальный голосовой
ассистент с wake word **«Гига Ёж»**, распознаванием речи GigaAM v4, локальной LLM `GigaEdge-LLM`, синтезом речи
VITS и управлением умным домом через MCP: тестовый виртуальный дом по LAN и настоящий Home Assistant по HTTPS.
Подходит для устройств на Android 13+ (API 31+) с 64-битным ARM-процессором (`arm64-v8a`).

> ## Исходный Giga Edge
>
> Приложение построено на **[Giga Edge SDK](https://github.com/salute-developers/giga-edge-sdk)** (© Giga,
> лицензия MIT) — C++17-фреймворке для локальных голосовых ассистентов (hotword, ASR, LLM с tool calls по MCP,
> TTS; бэкенды llama.cpp, ONNX Runtime, TensorFlow Lite) и **GigaEdge Enhance** Android SDK v1.0.0
> (© Giga, MIT) для шумоподавления.
>
> - Исходный репозиторий SDK: **<https://github.com/salute-developers/giga-edge-sdk>**
> - Пример голосового ассистента для Home Assistant:
>   <https://github.com/salute-developers/giga-edge-sdk/tree/main/example/offline_assistant>
> - Модели (MIT): [ai-sage/GigaEdge-Models](https://huggingface.co/ai-sage/GigaEdge-Models) (wake word, GigaAM v4,
>   EOU, TTS) и [ai-sage/GigaEdge-LLM](https://huggingface.co/ai-sage/GigaEdge-LLM) (LLM для function calling)
> - GigaEdge Enhance: <https://github.com/salute-developers/giga-edge-enhance> (в APK встроены официальные AAR
>   v1.0.0: SDK и модель `quality48`; лицензии — в `GigaEdgeAndroid/licenses/giga-edge-enhance/`)
>
> **В этот репозиторий входит Android-клиент, документация и встроенные AAR Enhance.** Исходники Giga Edge SDK,
> его runtime-библиотека и основные модели здесь не лежат: SDK собирается отдельно из upstream-репозитория
> (см. «Сборка runtime SDK»), модели скачиваются в приложении.

## Готовая сборка 0.7.0 (APK)

Готовый APK прикреплён к релизу
**[v0.7.0](https://github.com/serrov/GigaEdgeAndroid/releases/tag/v0.7.0)** и лежит в репозитории:

- **Скачать:** [GigaEdgeAndroid-0.7.0.apk (GitHub Releases)](https://github.com/serrov/GigaEdgeAndroid/releases/download/v0.7.0/GigaEdgeAndroid-0.7.0.apk)
  (зеркало: [dist/GigaEdgeAndroid-0.7.0.apk](dist/GigaEdgeAndroid-0.7.0.apk)) — **72 137 007 байт** (~68,8 МиБ)
- **SHA-256:** `d7b0968bb3bab8380f281282d815be4b0f5b7d9a92b145b6746261ff021855d6`
  (также в [`dist/SHA256SUMS.txt`](dist/SHA256SUMS.txt))
- `versionCode 8` / `versionName 0.7.0`, `arm64-v8a`, Android 13+ (API 31+), `targetSdk 34`, `compileSdk 35`
- подписан стандартным debug-ключом (`CN=Android Debug`) — достаточно для ручной установки; для Google Play
  понадобится отдельная release-подпись
- **основные модели в APK не входят** (~604 МиБ, скачиваются в приложении из Hugging Face по HTTPS); в APK
  встроена только модель шумоподавления GigaEdge Enhance `quality48` (8,7 МиБ) как отдельный model AAR
- персональных адресов и токенов в APK нет: адреса по умолчанию — placeholder-примеры
  `https://ha.example.com/api/mcp/assist` и `http://192.168.1.50:8124/api/mcp/assist`
- изменения релиза: [RELEASE_NOTES.md](RELEASE_NOTES.md)

## Что нового в 0.7.0

| Этап | Возможность |
|---|---|
| 1 | Единые настройки ассистента (`AssistantSettings`, `assistant_prefs`, схема 1) и ручной выбор комнаты телефона из каталога MCP; runtime override `current_room` |
| 2 | Режимы ответа **VOICE / BEEP / SILENT**, `ReplyOutcome`; в BEEP/SILENT TTS не запускается, сигналы различают успех/ошибку/уточнение |
| 3 | Стиль ответов **SHORT / NORMAL / DETAILED**; окно продолжения диалога **5/10/20 с** (по умолчанию выключено) |
| 4 | Чувствительность Wake Word **LOW / NORMAL / HIGH** (порог spotter 0.600 / 0.518 / 0.480) и диагностика score |
| 5 | Экран **Диагностика**: PSS, Java/native heap, CPU с нормировкой на ядра, thermal, батарея, latency p50/p95, очистка и безопасный JSON-экспорт |
| 6 | Локальный opt-in **журнал команд** (SQLite): retention 1/7/30 дней, лимит 5000, фильтры, экспорт JSON/CSV, без секретов и raw MCP payload |
| 7 | **Менеджер моделей**: pinned-каталог, загрузка с Hugging Face, Cancel/Resume, SHA-256, staging/atomic install, backup/rollback, preflight перед запуском |
| 8 | **GigaEdge Enhance**: шумоподавление `quality48` (по умолчанию выключено) и отдельная нормализация громкости, live-toggle, статус модели, latency/low-performance, автоматический bypass при ошибке |
| 9 | Сброс настроек ассистента к значениям по умолчанию, релиз 0.7.0 и документация |

## Установка готового APK

Тестировалось на POCO M4 Pro 4G (Android 13 / HyperOS), но приложение не привязано к модели: подойдёт любой
телефон/планшет с Android 13+ и `arm64-v8a`.

### 1. Требования и место на диске

- Android 13+ (API 31+), `arm64-v8a`.
- Свободное место: ~70 МиБ под APK и ~700 МиБ под модели (итого на устройстве ~604 МиБ в `Android/data`).

### 2. Скачайте APK и сверьте SHA-256

```powershell
Get-FileHash .\GigaEdgeAndroid-0.7.0.apk -Algorithm SHA256
# Должно совпасть с d7b0968bb3bab8380f281282d815be4b0f5b7d9a92b145b6746261ff021855d6
Get-Content .\dist\SHA256SUMS.txt
```

На Linux/macOS: `sha256sum -c SHA256SUMS.txt`.

### 3. Установите APK

```powershell
adb install -r GigaEdgeAndroid-0.7.0.apk
```

Нюансы:

- **Обновление поверх 0.6.1/предыдущих сборок:** настройки, токен HA и модели сохраняются только при установке
  поверх APK с **тем же ключом подписи**. Публичный `dist/GigaEdgeAndroid-0.6.1.apk` подписан другим debug-ключом,
  чем публикуемая сборка 0.7.0, поэтому при обновлении поверх именно этого файла Android вернёт
  `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. Удалите старую версию (`adb uninstall com.gigaedge.android`) и установите
  0.7.0 заново; модели после переустановки нужно снова положить на телефон или скачать через «Модели…»
  (настройки и токен HA при удалении также стираются).
- **Только ARM64:** на x86/эмуляторе или 32-битном ARM будет `INSTALL_FAILED_NO_MATCHING_ABIS`.
- На MIUI/HyperOS при установке через USB может появиться системный запрос «Установка через USB» — подтвердите
  установку (удобно отметить «Запомнить выбор»).

### 4. Установите модели прямо из приложения (рекомендуется)

1. Откройте **Giga Edge** → прокрутите вниз → **«Модели…»**.
2. Нажмите **«Скачать модели»** (кнопка показывает размер, ~603 МБ). Приложение загружает pinned-комплект с
   Hugging Face по HTTPS в foreground-сервисе `ModelDownloadService` с прогрессом, текущим файлом, скоростью и
   кнопками **«Отменить загрузку» / «Возобновить»**.
3. Дождитесь проверки SHA-256 и атомарной установки: 7 компонентов (`core`, `spotter`, `offline_assistant`, `asr`,
   `eou`, `tts`, `function_calling`), 77 файлов + локальные overrides, ~603 МБ. При обновлении/переустановке
   локальные overrides и настройки сохраняются, предыдущий комплект — для отката.
4. Кнопки экрана: **«Проверить модели»** (полная проверка SHA-256), **«Обновить/Переустановить»**,
   **«Откатиться на предыдущий комплект»**, **«Удалить модели»**.

Если модель отсутствует или повреждена, кнопка «Запустить» не стартует движок и показывает понятную ошибку
preflight («Модели не готовы к запуску: … Откройте «Модели…» …»).

> Для legacy-установки с компьютера (`adb push` в `Android/data/com.gigaedge.android/files/model`) используйте
> полный комплект из 7 частей и overrides из `GigaEdgeAndroid/model-overrides/`; этот способ оставлен в
> [`GigaEdgeAndroid/README.md`](GigaEdgeAndroid/README.md).

### 5. Первый запуск и разрешения

1. На первом **«Запустить»** разрешите микрофон (`RECORD_AUDIO`) и уведомления (`POST_NOTIFICATIONS`).
2. На MIUI/HyperOS включите для Giga Edge **Автозапуск** и **Экономия батареи → Без ограничений**.
3. Дождитесь статуса **«Слушает»** (~6–8 с загрузки модели), скажите «Гига Ёж» и команду. Кнопка **«Остановить»** в
   приложении или уведомлении освобождает микрофон, `WakeLock` и аудио-фокус.

## Возможности и экраны

### Навигация и главный экран

После UI-редизайна верхний уровень — 3 вкладки нижней навигации: **Ассистент · Диагностика · Настройки**
(стандартные Android View, без AndroidX/Material/Compose).

Главный экран «Ассистент» компактный: заголовок с иконкой настроек, одна карточка состояния с индикатором и одной
основной кнопкой (`Запустить` / `Остановить` / `Загрузка…` / `Повторить`), строка модели и режима
(`Локально` / `Test MCP · подключён/выключен` / `Home Assistant · подключён/выключен/ошибка`), компактный уровень
микрофона, три быстрые строки-перехода (`Комната`, `Голос и сигналы`, `Ключевая фраза`) и карточка последней
активности (команда, ответ, ссылка «Журнал»). В строке «Голос и сигналы» показывается сводка
`режим · стиль · Диалог: N с`. При срабатывании Wake Word в карточке состояния появляется индикатор
«Сработала ключевая фраза «Гига Ёж»». Длинные пояснения, URL/переключатель Test MCP, карточка HA и аудиопроба с
главного убраны. При fallback Enhance показывается короткое предупреждение о переходе на bypass.

### Настройки ассистента

Экран «Настройки» — хаб из трёх групп с короткими строками (`иконка + заголовок + значение + стрелка`), каждая строка
открывает отдельный подэкран:

- **Поведение ассистента**:
  - **Голос и сигналы** — режим ответа `VOICE` (TTS, как в 0.6.1), `BEEP` (TTS не запускается: успех — один тон
    880 Гц, ошибка — два низких нисходящих тона, уточнение — два восходящих), `SILENT` (без звука, только текст);
    стиль ответов `SHORT` / `NORMAL` / `DETAILED` (контрастные системные инструкции для локальной LLM/HA MCP;
    команды и tool calls не меняются) и продолжение диалога вкл/выкл с окном 5/10/20 с (по умолчанию выключено;
    после успешного ответа следующая команда без Wake Word, clarification follow-up сохраняется). Стиль и
    продолжение применяются после перезапуска ассистента;
  - **Аудио и Enhance** — тумблеры «Шумоподавление (GigaEdge Enhance, quality48)» и «Нормализация громкости (Enhance)»
    (по умолчанию выкл.), статус модели (установлена/отсутствует/ошибка, 8,7 МиБ), средняя задержка обработки,
    счётчик low-performance и предупреждение bypass; применяются на лету;
  - **Ключевая фраза** — чувствительность `LOW` 0.600 / `NORMAL` 0.518 / `HIGH` 0.480 (реальные `threshold`/`sub_threshold`
    в `config.gigaedge.spotter.yaml`, после перезапуска) и диагностика score spotter (2 раза/с, без записи аудио);
  - **Комната** — выбор комнаты из каталога подключённого Test MCP/HA; сохраняется как `current_room`; явно названная
    в фразе комната имеет приоритет; без MCP показывается последняя сохранённая.
- **Подключения**: **Home Assistant** (отдельный экран с коротким статусом, Switch, URL, токеном, проверкой подключения,
  сохранением/отключением и свёрнутым блоком «Инструменты и устройства») и **Тестовый MCP** (отдельный экран: Switch,
  URL, inline-ошибка, справка «Как подключить»; взаимоисключение с HA сохранено).
- **Система**: **Модели**, **Диагностика**, **Журнал команд** (opt-in и срок хранения — в сворачиваемой строке
  «Настройки журнала» внутри журнала), **О приложении** (версия APK, Runtime, устройство, Android/API, ABI, лицензии/ссылки).
- Внизу — **«Сбросить настройки ассистента»** с подтверждением (токены, настройки MCP, модели и журнал не удаляет).

### Модели (Model Manager)

Экран показывает статус комплекта, установленную/доступную версию, совместимость SDK, число файлов, размер, свободное
место, список 7 компонентов с версиями и ошибками, строку о встроенной модели Enhance `quality48`. Поддерживает
загрузку/обновление/переустановку, отмену с сохранением частичных файлов для resume, полную SHA-256 проверку,
откат на предыдущий комплект и удаление. Формат pinned-каталога и установки описан в
[`GigaEdgeAndroid/README.md`](GigaEdgeAndroid/README.md).

### Диагностика

Сверху — аудиокарточки **Микрофон** (запись 16 кГц mono PCM16, уровень, сворачиваемые «Подробности» RMS/peak/длительность)
и **Динамик** (тестовый тон 440 Гц, 24 кГц). Аудиопроба блокируется при работающем ассистенте и освобождает ресурсы при
уходе с экрана. Ниже — системные показатели (sampling каждые 2,5 с только при открытом экране): PSS процесса, Java heap, native heap, CPU процесса
(нормировано на число ядер), thermal status, заряд/ток/изменение батареи, uptime, состояние Runtime/AudioRecord/
AudioTrack, режим ответа, шумоподавление (активно/bypass/выключено), задержки этапов (p50/p95/mean/min/max/count),
последние события и коды ошибок. `noise_processing_ms` заполняется реальными замерами Enhance; `llm_first_token_ms`
честно показывается как N/A (SDK не отдаёт timestamp первого токена). Кнопки: «Обновить сейчас», «Очистить
диагностику», «Экспорт JSON» через системное меню «Поделиться» после предпросмотра категорий данных.

### Журнал команд и приватность

Журнал **по умолчанию выключен**; переключатель и срок хранения находятся в строке «Настройки журнала» на экране
журнала. После явного включения с подтверждением локально (SQLite
`command_history.db`, только на устройстве) сохраняются: время, текст распознанной команды, краткий ответ, статус,
режим (`Local` / `Test MCP` / `HA MCP`), комната, источник активации, задержки, имена инструментов и код ошибки.
**Не сохраняются:** аудио/PCM, токены и заголовки, URL, аргументы и результаты MCP, названия устройств/сущностей.
Retention 1/7/30 дней, лимит 5000 записей, фильтры, удаление одной записи/очистка, экспорт JSON/CSV по отдельному
действию. При выключенном журнале новые записи не пишутся; ошибки БД не останавливают голосовой pipeline. Удаление
приложения или очистка данных удаляет журнал.

### GigaEdge Enhance (шумоподавление)

- Официальный pinned Android SDK **v1.0.0** (`gigaedge-enhance-sdk-1.0.0-release.aar`) и отдельный model AAR
  `quality48` (`gigaedge-enhance-model-quality48-1.0.0-release.aar`), SHA-256 зафиксированы в `PROGRESS.md`.
- По умолчанию **выключено**: путь `AudioRecord PCM16 → nativePushAudio` без изменений (byte-for-byte bypass).
- При включении: `AudioRecord PCM16 → FloatArray → Processor.process (quality48) → FloatArray → PCM16 →
  nativePushAudio` в том же единственном mic-потоке; второй `AudioRecord` не открывается.
- Один `Processor` на audio session; переиспользуется при переключении, закрывается при Stop/ошибке.
- Ошибка модели/инициализации/обработки/телеметрии или low-performance event → автоматический bypass на исходный
  PCM с предупреждением, без остановки Wake Word/ASR.
- Ограничения: модель `quality48` встроена в APK (официальный SDK v1.0.0 читает модели только из assets), поэтому
  APK вырос до ~68,5 МиБ; после включения/смены features SDK даёт ~100 мс прогрева (2 чанка 50 мс), затем поток
  идёт 1:1; акустические тесты 20 фраз/сценарий и 30–60-минутный soak ещё не завершены (см. «Ограничения»).

## Тестирование на POCO M4 Pro 4G

Разработка и проверки выполнялись на POCO M4 Pro 4G (`2201117PG`, Android 13 / API 33, HyperOS):

- Установка/обновление с тем же ключом (versionCode 8 поверх локальной 0.6.1-сборки): настройки
  (`BEEP`, `SHORT`, continuation 20 с, wake `HIGH`, noise on), `test_mcp_prefs`, модель (82 файла, 604 МиБ,
  MD5 overrides) и разрешения сохранились; новый ключ `volume_normalization_enabled` отсутствовал в старых prefs и
  безопасно прочитан как `false`.
- Чистая установка 0.7.0: приложение запускается, при отсутствии модели показывает понятную preflight-ошибку;
  после восстановления модели (82 файла, 604 МиБ) движок стартует в локальном режиме и останавливается без утечек.
- Три цикла Start/Stop в режиме `BEEP` + включённое шумоподавление: каждый цикл — `part tts skipped`, Enhance
  `active=true`, Stop → `Enhance processor closed`, `AudioRecord released`, `service stopped`; `FATAL`/`AndroidRuntime`
  crash нет.
- Кнопка сброса настроек: подтверждение → настройки возвращаются к дефолтам (`assistant_prefs` пуст), переключатели
  Audio выключаются, `test_mcp_prefs` не затронут.
- Ранее в этапах 1–8 проверены: выбор комнаты, режимы ответа (старт/состав частей), продолжение диалога и стили
  (конфиги), чувствительность spotter и диагностика score, диагностика/экспорт, журнал/retention, Model Manager
  (загрузка/rollback/cancel/resume/preflight), реальная обработка Enhance (`quality48`, телеметрия ~3–8 мс на
  50-мс чанк, `noise_processing_ms` в диагностике).
- **Не проверено полностью (ручные сценарии):** акустические 20 фраз на сценарий on/off в 5 условиях; 60-минутный
  тест 20 мин VOICE + 20 мин BEEP + 20 мин BEEP+Enhance; 30-минутный CPU/thermal/battery soak Enhance; 30 попыток
  калибровки Wake Word на пресет; реальные голосовые циклы VOICE/BEEP/SILENT (10 циклов), clarification follow-up,
  продолжение диалога голосом; HA MCP после обновления (токен вводится пользователем).

## Как это устроено

```text
MainActivity ──bind──► AssistantService (foreground, type=microphone, WakeLock, аудио-фокус)
  │                              │
  │                              ├─ NativeRuntimeController (AudioRecord 16 кГц → [Enhance] → native; TTS → AudioTrack)
  │                              │        └─ NoiseSuppressionController / AudioPreprocessor (GigaEdge Enhance AAR)
  │                              ├─ DiagnosticsRecorder ← native diag events + системные метрики
  │                              ├─ CommandHistoryRepository (SQLite, opt-in)
  │                              └─ ReplyOutputController (VOICE / BEEP / SILENT)
  ├─ SettingsActivity (комната, ответ, стиль, продолжение, Wake, аудио/Enhance, журнал, сброс)
  ├─ DiagnosticsActivity (PSS/CPU/thermal/battery/latency, экспорт JSON)
  ├─ CommandHistoryActivity (фильтры, детали, экспорт JSON/CSV)
  ├─ ModelsActivity + ModelDownloadService (pinned-каталог, HF HTTPS, SHA-256, staging/backup/rollback)
  └─ HomeAssistantSettingsActivity (URL, токен в Android Keystore, Connect/Disconnect, tools/entities)
                               │ JNI
                               ▼
                     native_engine.cpp (RuntimeManager/Runtime Giga Edge SDK)
                               │
       spotter → offline_assistant (EOU + ASR) → function_calling (LLM) → TTS (VITS)
                               │
       local: config.gigaedge.local.yaml (без сети) / MCP room+style override
       Test MCP / Home Assistant: config.gigaedge.mcp.yaml → mcp → mcp_http → curl (HTTPS + CA)
```

- Настройки и overrides: `AssistantSettingsRepository` (`assistant_prefs`, schema 1) и генерация app-managed
  `config.gigaedge.*.yaml` в каталоге модели (`local`, `mcp`, `continuation`, `spotter`) без изменения upstream
  файлов; исходные `config.yaml`/`config.local_dialogue.yaml` не затрагиваются.
- Runtime SDK: `stage9`-пресет (см. `sdk-preset/stage9.cmake`), stripped `libgiga_edge_runtime.so` 46 500 432 байта.
- Публичные URL только HTTPS, кроме явно включаемого локального Test MCP; `usesCleartextTraffic="true"` оставлен
  для локального `http` Test MCP/HA.

## Структура репозитория

```text
.
├─ README.md                  # этот файл
├─ RELEASE_NOTES.md           # изменения релиза 0.7.0
├─ PROGRESS.md                # журнал этапов 0–9: изменения, проверки, ограничения
├─ dist/                      # GigaEdgeAndroid-0.7.0.apk, 0.6.1.apk и SHA256SUMS.txt
└─ GigaEdgeAndroid/           # Android-проект (Gradle 8.10.2, AGP 8.7.3, Kotlin 2.0.21)
   ├─ README.md               # подробная техническая документация
   ├─ sdk-preset/stage9.cmake # пресет Giga Edge SDK для Android
   ├─ model-overrides/        # локальные overrides (core, local dialogue)
   ├─ licenses/giga-edge-enhance/  # MIT + third-party notices Enhance
   └─ app/
      ├─ libs/                # pinned AAR Enhance SDK + model quality48
      └─ src/main/            # Kotlin, JNI, ресурсы, assets
```

Подробная техническая документация — в **[GigaEdgeAndroid/README.md](GigaEdgeAndroid/README.md)**.
История разработки — в **[PROGRESS.md](PROGRESS.md)**.

## Требования

| Компонент | Версия |
|---|---|
| ОС для сборки | Windows 10/11 (PowerShell, Git Bash; WSL/VM/Docker не требуются) |
| JDK | 17 (Temurin 17, `JAVA_HOME`) |
| Android SDK | platform `android-35` (compileSdk 35, targetSdk 34), build-tools `36.0.0`, platform-tools |
| Android NDK | 29.0.14206865 (r29) |
| CMake | 3.22.1 (из Android SDK) + Ninja |
| Gradle / AGP / Kotlin | 8.10.2 (wrapper) / 8.7.3 / 2.0.21 |
| Устройство | любой Android 13+ (API 31+), `arm64-v8a` |

GigaEdge Enhance Android SDK v1.0.0 и модель `quality48` подключены локальными AAR в
`GigaEdgeAndroid/app/libs/` (SHA-256 — в `PROGRESS.md`); лицензии и third-party notices —
в `GigaEdgeAndroid/licenses/giga-edge-enhance/`.

## Сборка runtime SDK

Понадобятся исходники [Giga Edge SDK](https://github.com/salute-developers/giga-edge-sdk) (ветка `main`) и
локальный пресет `GigaEdgeAndroid/sdk-preset/stage9.cmake`:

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

## Сборка APK из исходников

```powershell
cd GigaEdgeAndroid
.\gradlew.bat testDebugUnitTest assembleDebug --console=plain
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb install -r .\app\build\outputs\apk\debug\app-debug.apk
& $adb shell am start -W -n com.gigaedge.android/.MainActivity
```

Gradle по умолчанию ищет runtime SDK в `../giga-edge-sdk/build_android_arm64/install`; другой путь задаётся
`-PgigaEdgeInstallDir=<путь>\install`. Готовый APK для `dist/` копируется из
`GigaEdgeAndroid/app/build/outputs/apk/debug/app-debug.apk` с обновлением `dist/SHA256SUMS.txt`.

## Настройка Home Assistant (кратко)

1. В Home Assistant включите интеграцию **Model Context Protocol Server**, создайте отдельного пользователя с
   минимальными правами и его **Long-Lived Access Token**.
2. В Настройки → Голосовые помощники → Expose оставьте минимальную экспозицию (одна тестовая лампа и один датчик
   температуры) — компактная LLM имеет контекст 3072 токена.
3. В приложении: прокрутите главный экран → **«Настройки Home Assistant…»** → укажите MCP URL вместо placeholder
   `https://ha.example.com/api/mcp/assist`, вставьте токен, включите **Connect to Home Assistant**, сохраните.
   При сохранении URL и токен проверяются: URL должен быть `http(s)://` с хостом и путём (без пробелов,
   логина/пароля и фрагмента), токен — Long-Lived Access Token в формате JWT из трёх частей (без префикса
   `Bearer` и пробелов). Некорректные значения не сохраняются, показывается понятная ошибка.
   Кнопка **«Проверить подключение»** выполняет реальный MCP-запрос `initialize → notifications/initialized →
   tools/list` (Streamable HTTP, с тем же CA bundle для HTTPS) и показывает результат: имя/версию сервера,
   protocol и число tools либо конкретную причину ошибки (401/403/404, редирект, TLS, таймаут, сеть, ошибка MCP,
   неверный формат ответа). Токен из поля или сохранённый в Android Keystore при проверке не логируется.
4. На главном экране **«Запустить»**; на экране HA отображаются состояние, tools и сущности. Для отключения —
   **«Отключить и удалить токен»**.

Токен хранится зашифрованным в Android Keystore (AES-256-GCM), не пишется в логи и не коммитится.

## Ограничения

- **Не завершены длительные и акустические проверки ТЗ:** 60-минутный тест (20 мин VOICE + 20 мин BEEP + 20 мин
  BEEP+Enhance, экран погашен), 30-минутный CPU/thermal/battery soak Enhance, акустические 20 фраз на сценарий on/off
  в 5 условиях (тишина/вентилятор/1–2 м/музыка-ТВ/тишина), 30 попыток калибровки Wake Word на пресет и реальные
  голосовые циклы VOICE/BEEP/SILENT. Результаты этих проверок нужно внести в `PROGRESS.md` до финального релиза
  по Definition of Done.
- Значения Wake Word `LOW=0.60`, `NORMAL=0.518`, `HIGH=0.48` предварительны до ручной калибровки; порог применяется
  только после перезапуска ассистента.
- GigaEdge Enhance: модель `quality48` встроена в APK; при включении/смене features ~100 мс прогрев SDK; fallback
  при ошибке/перегрузке переводит поток на raw PCM, повторная попытка — после переключения настройки или перезапуска.
- `llm_first_token_ms` в диагностике — N/A (SDK не отдаёт timestamp первого токена).
- Публичный APK 0.6.1 и 0.7.0 подписаны разными debug-ключами; обновление поверх 0.6.1 требует удаления старой
  версии (данные и модели при этом удаляются).
- `resources/templates/list` в HA MCP Server 2026.12.3 не поддерживается (`-32601`, не критично).
- `usesCleartextTraffic="true"` оставлен для локального Test MCP/`http` HA; CA bundle — статический снимок Mozilla
  (2026-12-03).
- Исходники Giga Edge SDK, runtime и основные модели не входят в репозиторий.

## Ссылки

- [RELEASE_NOTES.md](RELEASE_NOTES.md)
- [GigaEdgeAndroid/README.md](GigaEdgeAndroid/README.md)
- [PROGRESS.md](PROGRESS.md)
- Giga Edge SDK: <https://github.com/salute-developers/giga-edge-sdk>
- GigaEdge Enhance: <https://github.com/salute-developers/giga-edge-enhance>
- Модели: [ai-sage/GigaEdge-Models](https://huggingface.co/ai-sage/GigaEdge-Models), [ai-sage/GigaEdge-LLM](https://huggingface.co/ai-sage/GigaEdge-LLM)

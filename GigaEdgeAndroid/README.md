# GigaEdgeAndroid — локальный Giga Edge через JNI (версия 0.7.0)

Android-приложение (arm64-v8a, Android 13+; тестировалось на POCO M4 Pro 4G): локальный голосовой движок Giga Edge с локальной LLM, постоянным прослушиванием в foreground-сервисе, тестовым MCP на виртуальном доме по LAN, подключением к настоящему Home Assistant MCP по HTTPS с защищённым хранением токена, а с версии 0.7.0 — менеджер моделей, диагностика, журнал команд, режимы ответа, чувствительность Wake Word, продолжение диалога, выбор комнаты и шумоподавление GigaEdge Enhance. Готовый APK для установки без сборки — в `..\dist\GigaEdgeAndroid-0.7.0.apk` (инструкция — в корневом [README.md](../README.md#установка-готового-apk)).

> Приложение использует исходный **[Giga Edge SDK](https://github.com/salute-developers/giga-edge-sdk)** (© Giga, MIT) и модели [ai-sage/GigaEdge-Models](https://huggingface.co/ai-sage/GigaEdge-Models) / [ai-sage/GigaEdge-LLM](https://huggingface.co/ai-sage/GigaEdge-LLM). Исходники SDK, runtime и модели в этот репозиторий не входят и собираются/скачиваются отдельно. Краткое описание проекта — в корневом [README.md](../README.md).

По умолчанию (**Home Assistant и Test MCP выключены**) приложение работает без сети: загружает модель из app-private storage, слушает wake word **«Гига Ёж»**, распознаёт фразу через GigaAM v4, получает ответ локальной LLM `GigaEdge-LLM` (llama.cpp, GGUF) без сцены и без инструментов, синтезирует ответ и проигрывает его через `AudioTrack`. Начиная с этапа 8 прослушивание идёт в `AssistantService` (foreground service, тип `microphone`), поэтому продолжает работать после сворачивания приложения и при выключенном экране.

Два взаимоисключающих MCP-режима включаются только явно пользователем:

- **Test MCP (этап 9, необязательный)** — подключение по Streamable HTTP к тестовому серверу `virtual_house` (Python на ноутбуке в той же Wi‑Fi сети, без токена): чтение датчика и управление виртуальными лампами;
- **Home Assistant (этап 10)** — подключение к настоящему Home Assistant MCP Server (`https://<host>/api/mcp/assist`, в примерах — placeholder `https://ha.example.com/api/mcp/assist`) с Long-Lived Access Token; отдельный экран настроек с Connect/Disconnect, состояние подключения, списки tools и сущностей. Токен хранится зашифрованным ключом Android Keystore (AES-256-GCM), не пишется в логи и передаётся только в заголовке `Authorization: Bearer`; права в HA приложение не расширяет.

## Версия 0.7.0 — архитектура и новые функции

### Настройки и миграции (`settings/`)

- `AssistantSettings` — единая модель настроек: `replyOutputMode` (`VOICE`), `roomId/roomName` (`null`), `wakeSensitivity` (`NORMAL`),
  `wakeThresholdOverride`, `conversationContinuationEnabled` (`false`), `conversationWindowSeconds` (`10`), `replyStyle` (`NORMAL`),
  `commandHistoryEnabled` (`false`), `commandHistoryRetentionDays` (`7`), `noiseSuppressionEnabled` (`false`),
  `volumeNormalizationEnabled` (`false`).
- `SettingsMigration` — схема `settings_schema_version=1` в `assistant_prefs`; строковые значения, безопасный fallback для
  неизвестных/битых значений с логированием только имени ключа; `AssistantSettingsRepository` читает/пишет только allowlist ключей
  и не затрагивает `ha_prefs`, `test_mcp_prefs` и Keystore. Отсутствующий ключ `volume_normalization_enabled` в старых prefs даёт `false`.
- `SettingsActivity` — прокручиваемый экран с карточками: комната, режим ответа, стиль ответов, продолжение диалога, чувствительность
  Wake Word и диагностика score, аудио/Enhance, журнал команд; внизу кнопка **«Сбросить настройки ассистента»** (подтверждение,
  `AssistantSettingsRepository.reset`, возврат дефолтов; токены/MCP/модели/журнал не удаляются).

### Режимы ответа (`audio/`, `dialogue/`)

- `ReplyOutputMode` (`VOICE`/`BEEP`/`SILENT`), `ReplyOutcome` (`SUCCESS`/`ERROR`/`CLARIFICATION`/`UNKNOWN`) из события `outcome` native runtime.
- `ReplyOutputController` + `BeepPlayer` + `BeepPatterns`: VOICE — штатный TTS; BEEP — TTS часть/фича не загружается
  (`part tts skipped`), сигналы ≤200 мс (успех 880 Гц/100 мс; ошибка 440→330 Гц; уточнение 660→880 Гц) и заглушение микрофона на
  время сигнала; SILENT — без звука. `NativeRuntimeController` запускает TTS-поток только в VOICE.

### Продолжение диалога и стиль (`dialogue/`, `homeassistant/RuntimeConfigOverrides.kt`)

- `ConversationWindowController` — монотонный deadline окна (5/10/20 с); после `ReplyOutcome.SUCCESS` и завершения вывода
  открывается окно: `manual_activation` на следующем тике, затем по истечении — `cancel_session`. Clarification (`listen_again`)
  обрабатывается штатным follow-up графа и не конфликтует с окном.
- `ReplyStylePrompts` (`SHORT`/`NORMAL`/`DETAILED`) подставляется в `config.gigaedge.local.yaml` (`system_prompt`) и
  `config.gigaedge.mcp.yaml` (`persona_system_prompt.default` и `prompts`), не меняя tool calls и аргументы.
- `RuntimeConfigOverrides` атомарно пишет app-managed `config.gigaedge.*.yaml` (исходные файлы не изменяются):
  `config.gigaedge.local.yaml`, `config.gigaedge.mcp.yaml` (`current_room` и стиль), `config.gigaedge.continuation.yaml`
  (`session_timer` = `max(140, windowSeconds*20+140)` тиков), `config.gigaedge.spotter.yaml` (`threshold`/`sub_threshold`).

### Комната и Wake Word

- `RoomCatalog` разбирает `areas` из `nativeIntegrationInfo` (context-snapshot); при отсутствии `area_id` используется
  нормализованный id (`stable_id=false`). Выбранная комната сохраняется в `assistant_prefs` и применяется как `current_room`
  в `ha_catalog`; явно названная в фразе комната приоритетна. Без MCP показывается последняя сохранённая комната.
- `WakeSensitivityThresholds`: `LOW=0.60`, `NORMAL=0.518` (поведение 0.6.1), `HIGH=0.48`; меняются только `threshold`/`sub_threshold`
  класса `wake` в `event_generator` spotter. Применяется после перезапуска ассистента. `WakeDiagnostics` + JNI
  `nativeGetWakeDiagnostics` (`events_spotter`) отдают `{available, has_value, score, event, age_ms}` без записи аудио;
  экран настроек опрашивает score 2 раза/с только при включённом чекбоксе.

### Модели (`models/`)

- Pinned-каталог `app/src/main/assets/model-catalog.json` (schema 1, SDK 1.35): 7 частей (`core`, `spotter`, `offline_assistant`,
  `asr`, `eou`, `tts`, `function_calling`), все `required: true`, 77 файлов, 632 334 018 байт; `ModelCatalog`/`ModelCatalogParser`
  проверяют схему, pinned revisions, SHA-256 (включая LFS SHA-256 GGUF) и совместимость `lib_version`.
- `ModelDownloadService` (foreground `dataSync`) + `ModelRepositoryClient`: HTTPS-only, redirect chain, Range/resume (206),
  отказ от Range (200 → restart), retry 429/5xx, cancel с сохранением `.part`.
- `ModelInstaller` + `ModelStorage` + `ModelIntegrityChecker` + `ModelInstallManifest`: staging, проверка размера/SHA-256/структуры,
  атомарная установка, `meta.json`, backup/rollback, сохранение локальных overrides (`core/config.stage6.yaml`,
  `function_calling/model/config.local_dialogue.yaml`) и настроек; preflight в `AssistantService` не даёт запустить Runtime на
  неполном/повреждённом/несовместимом комплекте; `ModelsActivity` показывает статус, версии, файлы, размер, свободное место,
  компоненты, ошибки, кнопки проверки/загрузки/отмены/отката/удаления и строку о встроенной модели Enhance.
- Приложение само генерирует `meta.json` и `config.gigaedge.*.yaml`; `ModelStorage.recoverIfNeeded()` восстанавливает backup
  при прерванном переключении каталогов.

### Диагностика и журнал (`diagnostics/`, `history/`)

- `DiagnosticsRecorder` — потокобезопасные typed события (latency/error) за 15 минут (до 2000), rolling p50/p95/mean/min/max/count,
  минутные агрегаты до 720 минут, очистка; `NativeDiagnosticParser` разбирает JSON из native event queue (`kind=diag`).
- `SystemMetricsCollector` + `SystemMetrics`: PSS (`Debug.MemoryInfo`), Java heap, native heap, CPU процесса с нормировкой на ядра
  (`100 * ΔCPU_ms / Δwall_ms / cores`), thermal status только как severity-текст, заряд/ток/дельта батареи (недоступные датчики — N/A).
- `DiagnosticsActivity`: sampling 2,5 с только при открытом экране, live-график CPU/PSS, latency-таблица (включая реальные
  `noise_processing_ms` от Enhance; `llm_first_token_ms` — N/A), последние события/ошибки, очистка, JSON-экспорт через
  `DiagnosticsExportProvider`/Sharesheet. `DiagnosticsExporter` формирует allowlist JSON schema 1 (без токенов, URL, аудио,
  transcript/ответов, MCP args/results); для `noise_processing_ms` пишутся события `source=enhance` с meta `model/noise/normalization`,
  добавлен `volume_normalization_enabled`.
- `CommandHistoryDatabase` (SQLiteOpenHelper) + `CommandHistoryRepository` (фоновый executor) + `CommandHistoryActivity`:
  opt-in `command_history_enabled` (default false) с отдельным подтверждением, retention 1/7/30 дней, лимит 5000 записей,
  индексы по timestamp/result_type, фильтры, детали, удаление/очистка, экспорт JSON/CSV через провайдер. Сохраняются только
  разрешённые поля; аудио/токены/URL/raw MCP payload/имена сущностей не пишутся; ошибки DB не ломают голосовой pipeline.

### GigaEdge Enhance (`enhance/`)

- **Зависимость/revision:** официальный `salute-developers/giga-edge-enhance` release `v1.0.0`
  (commit `d55d693be6c73df4804f296687e4e4bbb5783938`, release zip SHA-256
  `4a47d62193731b300549772b701145abe1978cc73a5d0ae6a3138b73fe7ecf35`). В `app/libs/` закреплены
  `gigaedge-enhance-sdk-1.0.0-release.aar` (SHA-256 `4a16b94e…`) и `gigaedge-enhance-model-quality48-1.0.0-release.aar`
  (SHA-256 `33819819…`; asset `enhance/models/quality48.enhance` 9 161 208 байт, SHA-256 `59369cd2…`, совпадает с LFS v1.0.1).
  `v1.0.1` не имеет опубликованных Android-бинарников, а сборка исходников на Windows упала на CPM-клоне TFLite
  (`Filename too long`). Лицензия MIT и third-party notices — `licenses/giga-edge-enhance/`.
- **Сборка:** `compileSdk 35`, `buildToolsVersion "36.0.0"` (установлены platform 35/build-tools 36.0.0), `targetSdk 34`,
  `minSdk 31`; AAR не требует AndroidX в рантайме (только compile-time `@Keep`). В APK упаковывается только `arm64-v8a`
  (`packaging.jniLibs.excludes`), библиотеки `libgigaedge-enhance-sdk.so` и `libtensorflow-lite.so`; модель Enhance встроена
  отдельным model AAR (официальный SDK v1.0.0 читает модели только из assets).
- **API:** `EnhanceProcessor.kt` — тонкий адаптер к `com.gigaedge.enhance.Processor`/`Features`/`Telemetry`/`LowPerformanceEvent`;
  `AudioPreprocessor.kt` — `PCM16 → FloatArray` (`/32768f`) → `Processor.process()` → `FloatArray → PCM16`
  (`*32767f`, `roundToInt`, clamp), 800 сэмплов/50 мс, учёт warm-up (2 чанка при `minLatency=64 мс`), строгий 1:1 порядок.
- `NoiseSuppressionController.kt` — один `Processor` на audio session, ленивое создание, reuse при toggle, `close()` при
  Stop/ошибке/перегрузке; off → byte-for-byte raw PCM; `normalization` — отдельная опция; `onLowPerformance`/ошибки
  `create`/`setFeatures`/`process`/`telemetry`/отсутствие модели → bypass текущего и последующих чанков + `EnhanceState`
  (`fallbackReason`: `model_missing`/`init_error`/`process_error`/`low_performance`), счётчик и latency; телеметрия — дельта
  гистограмм раз в 1 с. `NativeRuntimeController.micLoop` остаётся единственным владельцем `AudioRecord`; при TTS mute в
  процессор подаётся silence, чтобы не было устаревшего аудио после unmute.
- UI: карточка «Аудио» (тумблеры шумоподавления и нормализации, статус модели 8,7 МиБ, средняя обработка, low-performance,
  предупреждение bypass), компактный индикатор на главном экране; живое применение при активном движке.
- Ограничения: 2 warm-up чанка (~100 мс) после включения/смены features; при перегрузке — bypass без автоповтора до изменения
  настроек/перезапуска; акустические тесты 20 фраз/сценарий и 30–60-минутный soak не завершены.

### UI/UX-редизайн (3 вкладки, настройки-хаб)

- Верхний уровень: `MainActivity` («Ассистент»), `DiagnosticsActivity` («Диагностика»), `settings.SettingsActivity`
  («Настройки») с общей нижней панелью `view_bottom_nav.xml` / `BottomNavHelper` (стандартные View, без AndroidX).
- `MainActivity` компактный: header с `settingsIconButton`, карточка статуса с одной `primaryActionButton`
  (`Запустить`/`Остановить`/`Загрузка…`/`Повторить`), `wakeIndicatorText` («Сработала ключевая фраза «Гига Ёж»»
  при `snapshot.wakeDetected && phase RUNNING`), `modelModeText`, `integrationText`, `engineLevelBar`,
  быстрые строки `quickRoomRow`/`quickReplyRow`/`quickWakeRow` → `RoomSettingsActivity`/`VoiceSettingsActivity`/
  `WakeWordSettingsActivity` (в `quickReplyValue` сводка `режим · стиль · Диалог: N с`), карточка последней
  активности (`transcriptText`/`replyText`/`historyLink`). Permission flow `RECORD_AUDIO`/`POST_NOTIFICATIONS`
  для запуска сервиса сохранён.
- `settings.SettingsActivity` — хаб из трёх групп (`settingsBehaviorGroup`, `settingsConnectionsGroup`,
  `settingsSystemGroup`), строки добавляются `SettingsRowHelper` через `item_settings_row.xml`; подэкраны:
  `VoiceSettingsActivity` (режим ответа + стиль ответов + продолжение диалога), `AudioSettingsActivity`,
  `WakeWordSettingsActivity`, `RoomSettingsActivity`, `TestMcpSettingsActivity`, `AboutActivity` (все
  `exported=false` в manifest; общий `view_screen_header.xml` + `ScreenHeaderHelper`). Отдельный экран «Диалог»
  и `DialogSettingsActivity` удалены. `AssistantBoundActivity` инкапсулирует bind/unbind `AssistantService` и
  listener строго в `onStart`/`onStop`.
- Home Assistant (`activity_ha_settings.xml`): короткий статус с `haStatusIcon`, `Switch` «Подключить Home Assistant»,
  URL/токен, короткий статус токена и заметка о Keystore, кнопки «Проверить подключение»/«Сохранить»/«Отключить и
  удалить токен», сворачиваемый блок `haToolsToggle`/`haToolsContainer` (по умолчанию свёрнут). Сохранены
  `FLAG_SECURE`, password input без restore, Keystore, CA bundle, валидация URL/токена и MCP handshake-проверка.
- Test MCP (`TestMcpSettingsActivity`): Switch, URL, inline-ошибка, сворачиваемая справка; ключи `test_mcp_prefs`,
  default OFF, блокировка при активном сервисе и взаимоисключение с HA сохранены.
- Diagnostics: `AudioProbeController` перенесён из MainActivity в `DiagnosticsActivity`; карточки `Микрофон`
  (`micDetailsToggle`/`audioMetricsText`) и `Динамик`, блокировка при активном ассистенте, `stopAll()` в onStop и
  `shutdown()` в onDestroy; системные метрики/график/латентность/экспорт сохранены.
- History: opt-in/retention перенесены в `CommandHistoryActivity` (сворачиваемая строка `historySettingsToggle`);
  ключи prefs и логика не изменены.
- Ресурсы: `dimens.xml`, `status_warning`/`chip_background`/`wake_badge_background`, стиль `SettingsSectionHeader`,
  20+ VectorDrawable 24×24; удалены неиспользуемые строки (76 + 19 после слияния «Диалога» с «Голосом и сигналами»)
  и `ic_warning.xml`/`ic_chat.xml`. Ключи SharedPreferences, `applicationId`, подпись и `versionCode/versionName`
  не менялись.
- `ReplyStylePrompts` использует контрастные формулировки для `SHORT`/`NORMAL`/`DETAILED`; выбор сохраняется
  в `assistant_prefs` (`reply_style`) и при следующем запуске попадает в `config.gigaedge.mcp.yaml` (ко всем
  `persona_system_prompt.prompts` и `default`) или `config.gigaedge.local.yaml` (`request.params.system_prompt`).
- Проверки на POCO: см. `../PROGRESS.md` (раздел «UI/UX-редизайн») и `../logs/ui-redesign/summary.md`; не проверены
  TalkBack, масштаб шрифта 1.3x, landscape всех подэкранов, реальное срабатывание Wake Word в финальной сборке и
  полный голосовой сценарий. Индикатор Wake Word проверен через временную эмуляцию `RUNNING` (в финале используется
  `snapshot.wakeDetected`). Фактическое влияние стиля на ответы компактной 160M модели ограничено (склонна к кратким
  ответам), но смена промпта и конфига подтверждена.

### AndroidManifest и permissions

Добавлены только необходимые компоненты: `ModelsActivity` (exported=false), `ModelDownloadService`
(`exported=false`, `foregroundServiceType="dataSync"`), `DiagnosticsActivity`/`DiagnosticsExportProvider`,
`CommandHistoryActivity`/`CommandHistoryExportProvider`, `SettingsActivity` (все exported=false). Permissions:
`RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_DATA_SYNC`,
`POST_NOTIFICATIONS`, `WAKE_LOCK`, `INTERNET`, `ACCESS_NETWORK_STATE`; `usesCleartextTraffic="true"` только для
локального Test MCP/`http` HA. AAR Enhance не добавляет новых permissions/компонентов.

### Ручная проверка 0.7.0 на POCO (сводка; подробно — в `../PROGRESS.md`)

- Обновление с тем же ключом подписи поверх локальной 0.6.1-сборки сохранило `assistant_prefs` (BEEP, SHORT, continuation 20 с,
  wake HIGH, noise on), `test_mcp_prefs` (SHA-256 не изменился), модель (82 файла, 618 383 КБ, MD5 overrides `a6e73c0c…`,
  `bfe5e6c1…`, `cb404a…`) и разрешения; отсутствующий `volume_normalization_enabled` прочитан как `false`.
- Чистая установка 0.7.0: первый запуск без модели — preflight-ошибка «Модели не готовы к запуску…»; после восстановления
  модели из backup (82 файла, 604 МиБ) движок стартует в локальном режиме; `BEEP + Enhance` — 3 цикла Start/Stop без
  `FATAL`, каждый Stop закрывает Processor и освобождает AudioRecord; кнопка сброса настроек возвращает дефолты.
- Статические проверки: `aapt2 dump badging/permissions`, `llvm-readelf` (5 `.so` — ELF64 AArch64), только `arm64-v8a`,
  APK 72 137 007 байт, SHA-256 `d7b0968bb3bab8380f281282d815be4b0f5b7d9a92b145b6746261ff021855d6`.
- **Не завершено:** 60-минутный фоновый тест (20 VOICE + 20 BEEP + 20 BEEP+Enhance), 30-минутный soak Enhance, акустические
  20 фраз/сценарий on/off, калибровка Wake Word 30 попыток/пресет, голосовые циклы VOICE/BEEP/SILENT.
- Публичный APK 0.6.1 подписан другим debug-ключом, чем 0.7.0; обновление поверх него требует удаления и переустановки.
- Home Assistant: при сохранении MCP URL и Long-Lived Access Token выполняются проверки
  (`HomeAssistantInputValidator`): URL — `http(s)://` с хостом и путём, без пробелов, логина/пароля и фрагмента;
  токен — JWT из трёх частей без префикса `Bearer` и пробелов. Некорректные значения не сохраняются и не пишутся в
  лог; в `HomeAssistantSettings.saveToken` проверка продублирована как защита от прямого вызова.
- Кнопка **«Проверить подключение»** (`HomeAssistantConnectionTester` + `AndroidMcpHttpTransport`) выполняет
  MCP handshake `initialize → notifications/initialized → tools/list` по Streamable HTTP (JSON или SSE-ответ,
  заголовок `Mcp-Session-Id`, `Authorization: Bearer` только при наличии токена; для HTTPS — CA bundle
  `assets/cacert.pem`). Результат: имя/версия сервера, protocol, число tools или ошибка (`HTTP 401/403/404`,
  редирект, TLS, таймаут, сеть, ошибка MCP, невалидный ответ). Проверка идёт в фоновом потоке, не запускает
  голосовой движок, не сохраняет настройки и не логирует токен/тело ответа (в лог — только success/error/http/tools
  и безопасный endpoint).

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
- три режима движка (Home Assistant и Test MCP взаимоисключающие; по умолчанию оба выключены):
  - **локальный** — диалог этапа 7: `core/config.stage6.yaml` + override `function_calling/model/config.local_dialogue.yaml`, без сцены, инструментов, MCP и сети; любой tool call блокируется `tool_loop_guard` (`max_tool_rounds: 0`);
  - **Test MCP** — этап 9: `core/config.yaml` + upstream-граф `function_calling/model/config.yaml`, MCP-подключение к `Test MCP URL` через `mcp` + `mcp_http` + `web_transport_curl` (Streamable HTTP, пустые заголовки, без `Authorization`), ожидание ответа сервера до 8 с;
  - **Home Assistant** — этап 10: тот же upstream-граф, подключение к HA MCP Server по `https://…/api/mcp/assist` с `Authorization: Bearer <Long-Lived Access Token>`, `CurlWebTransportOptions::ca_info` = распакованный из `assets/cacert.pem` CA bundle (`CURLOPT_CAINFO`), таймауты 15 с / 6 с, ожидание до 15 с; ошибка `initialize`/`tools/list` (например, 401) прерывает ожидание с понятным текстом; `resources/templates/list` и `resources/read` не считаются критичными для подключения;
- настройка **Test MCP (виртуальный дом)** в UI: CheckBox «Включить Test MCP (virtual_house)», поле URL и строка статуса; значения сохраняются в `SharedPreferences` (`test_mcp_prefs`) при изменении, поля блокируются пока движок активен, настройка применяется при следующем нажатии «Запустить»; при включённом Test MCP с некорректным URL Start блокируется с ошибкой; включение Test MCP автоматически выключает Home Assistant; логика в `TestMcpSettings.kt`;
- **Home Assistant (этап 10):**
  - карточка «Home Assistant (MCP)» на главном экране со строкой состояния (выключен / включён — URL / нет токена / плохой URL) и кнопкой **«Настройки Home Assistant…»**;
  - отдельный экран `HomeAssistantSettingsActivity` (`exported=false`, `FLAG_SECURE`): CheckBox **«Connect to Home Assistant»**, поле **MCP URL** (по умолчанию placeholder `https://ha.example.com/api/mcp/assist` — замените на адрес вашего HA), поле **Long-Lived Access Token** (`textPassword`, не показывается после сохранения, не восстанавливается системой), состояние токена, кнопки **«Сохранить»**, **«Отключить и удалить токен»**, «Назад»; живое состояние подключения, «Доступные tools (N): …» и «Сущности из context-snapshot (M): …» (обновляются раз в секунду);
  - `HomeAssistantSettings.kt`: `SharedPreferences` `ha_prefs` (`enabled=false` по умолчанию, `url`, `token_ct`, `token_iv`); токен шифруется AES-256-GCM неэкспортируемым ключом `AndroidKeyStore` (alias `gigaedge_ha_token_key_v1`), в prefs только Base64 IV и шифртекст;
  - `CaBundle.kt`: копирует `assets/cacert.pem` (Mozilla CA bundle curl.se от 2026-12-03, 189 475 байт) в `filesDir/cacert.pem`; путь передаётся в `curl` как `CURLOPT_CAINFO`, проверка сертификата включена;
  - переключение режимов: сохранение HA с включённым Connect автоматически выключает Test MCP; включение Test MCP выключает HA; сервис и native дополнительно отклоняют одновременное включение (`mcp_modes_conflict`); смена настроек останавливает работающий движок (`reason=integration_changed`), новые настройки применяются при следующем **«Запустить»**;
- логи MCP в `GigaEdgeNative`: `MCP initialize ok: server=...`, `MCP tools/list ok: count=... names=...`, `MCP resources/list ok`, `MCP resource read: uri=... bytes=...`, `MCP tool call: name=... args=...` (аргументы ≤200 символов), `MCP tool result: name=... isError=... text=...` (≤300 символов), `Test MCP connected: server=test_mcp endpoint=http://IP:порт (no token, test endpoint only)` или `Home Assistant MCP connected: server=ha endpoint=https://host (token used, not logged)`; заголовки, токены и аудио не логируются; endpoint в логах — только `scheme://host[:port]`;
- UI: состояние движка (включая паузу по аудио-фокусу), модель, wake word, уровень микрофона, распознанный текст, ответ, статус TTS;
- сохранена диагностика этапа 5 (запись/тон) — она доступна только при остановленном движке.

Чего на этом этапе намеренно **нет**:

- автоматического расширения прав/экспозиции Home Assistant (приложение не меняет настройки HA; доступные tools и сущности определяются экспозицией Assist в HA);
- управления замками, сигнализацией и другими критичными сущностями (приложение их не выделяет и не запрашивает);
- постоянного включённого сетевого соединения: при выключенных Test MCP и Home Assistant сеть не используется;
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
        │  local    : config.local_dialogue.yaml (локальная LLM, без инструментов, без сети)
        │  Test MCP : config.yaml (HA-граф) → mcp → mcp_http → web_transport_curl → virtual_house (LAN, без токена)
        │  Home Asst: config.yaml (HA-граф) → mcp → mcp_http → web_transport_curl + ca_info → https://ha.example.com
        │             (Authorization: Bearer <token> из Android Keystore; токен не логируется)
        │
        ├─ user_query_text  ──► UI «Распознанная речь»
        ├─ assistant_session ─► UI «Ответ ассистента»
        └─ tts_audio (SynthesizedAudio) ──► nativePollTtsAudio() ──► Kotlin AudioTrack
```

- Native-часть владеет `RuntimeManager`/`Runtime` и подписками; Kotlin владеет только Android-аудио. Все колбэки в UI приходят в главный поток.
- Никакие JNI-вызовы не делаются из native worker thread: события складываются в очередь и забираются Kotlin-потоком (`nativePollEvent`), TTS — тоже через очередь (`nativePollTtsAudio`).
- `ReadPart` из `giga_edge::model_layout` не входит в shared runtime, поэтому загрузка одной части (`meta.json` + `model/` или `model.tar`) реализована в `native_engine.cpp` локально; там же выбирается версия `function_calling`: `config.local_dialogue.yaml` (Test MCP off) или `config.yaml` (Test MCP on).
- `nativeCreate(modelDir, testMcpUrl, haUrl, haToken, caInfoPath)`: все URL пустые — локальный режим (`core/config.stage6.yaml` или `config.yaml`, если stage6-файла нет); `testMcpUrl` — Test MCP; `haUrl` + `haToken` — Home Assistant (`core/config.yaml` обязателен в обоих MCP-режимах); оба URL непустые — ошибка. В MCP-режиме создаётся `mcp::CreateMcpCapability`, регистрируется `mcp::IMCPCapability`, транспорт `CurlWebTransport` (Test MCP: таймауты 12 с / 4 с; HA: 15 с / 6 с, `ca_info=caInfoPath`, `bypass_proxy=true`), `mcp_http::CreateHttpConnection` (Test MCP — пустые заголовки; HA — `Authorization: Bearer <token>`), обёртка `LoggingConnection` (только технические логи, заголовки не логируются; для HA хранит сервер/протокол/tools/resources/сущности из context-snapshot и ошибку handshake), `OnConnectionAdded("test_mcp"|"ha", conn)` и ожидание id сервера до 8 с (Test MCP) / 15 с (HA; ошибка `initialize`/`tools/list` прерывает ожидание). Порядок остановки: `close()` → `OnConnectionRemoved` → `transport->Shutdown()` → сброс connection/capability/transport → runtime → manager.
- `nativeIntegrationInfo(handle)` возвращает JSON `{mode, endpoint, connected, server, version, protocol, tools[], entities[], resources, context_bytes, error}` для экрана Home Assistant (без токена; endpoint — только `scheme://host[:port]`).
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
| compileSdk / targetSdk | 35 / 34 (0.7.0; Enhance AAR требует API 35) |
| minSdk | 31 |
| ABI | только `arm64-v8a` |
| JDK | 17 (Temurin 17.0.21.1+2) |
| Android SDK | platform `android-35`, build-tools `36.0.0`, platform-tools |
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
      ├─ AndroidManifest.xml                 # RECORD_AUDIO, FOREGROUND_SERVICE(_MICROPHONE), POST_NOTIFICATIONS, WAKE_LOCK, INTERNET, ACCESS_NETWORK_STATE; service type microphone; HomeAssistantSettingsActivity (exported=false); usesCleartextTraffic=true (Test MCP/локальный http)
      ├─ assets/cacert.pem                   # Mozilla CA bundle для HTTPS к Home Assistant (curl_web_transport ca_info)
      ├─ cpp/
      │  ├─ CMakeLists.txt                   # find_package(giga_edge_runtime)
      │  └─ native_engine.cpp                # JNI + графы SDK + Test MCP + Home Assistant MCP (mcp/mcp_http/web_transport_curl)
      ├─ java/com/gigaedge/android/
      │  ├─ MainActivity.kt                  # UI, разрешения, bind к сервису, карточки Test MCP и Home Assistant
      │  ├─ AssistantService.kt              # foreground-сервис microphone, уведомление, WakeLock, аудио-фокус, выбор режима
      │  ├─ TestMcpSettings.kt               # SharedPreferences test_mcp_prefs, URL по умолчанию, валидация
      │  ├─ HomeAssistantSettings.kt         # ha_prefs; токен шифруется AES-256-GCM ключом Android Keystore
      │  ├─ HomeAssistantSettingsActivity.kt # экран Connect/Disconnect, состояние, tools/entities (FLAG_SECURE)
      │  ├─ CaBundle.kt                      # распаковка assets/cacert.pem в filesDir
      │  ├─ NativeEngine.kt
      │  ├─ NativeRuntimeController.kt       # AudioRecord/AudioTrack, mute микрофона во время TTS, integrationInfo
      │  └─ AudioProbeController.kt          # диагностика этапа 5
      └─ res/
         ├─ layout/activity_main.xml, activity_ha_settings.xml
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

- `--preset stage9` — локальный пресет `cmake/presets/stage9.cmake` (в `giga-edge-sdk/cmake/presets/`, не входит в upstream-коммит `9456bd9`; копия для сборки лежит в репозитории приложения — `GigaEdgeAndroid/sdk-preset/stage9.cmake`): модули `assistant_core common events features function_calling llm mcp mcp_http model personalization smart_home_ha spotter synthesis_text tts web web_transport_curl`; `TFLITE_ENABLED=ON`, `ONNXRUNTIME_ENABLED=ON`, `USE_VITS_BACKEND=ON`, `LLAMA_CPP_ENABLED=ON`.
- Runtime stripped: **46 488 160 байт**, SHA-256 `4B51F684106CE2B3DCDEB430A120D15513EFD2DFEB874D1F3530E78045CC69F0`; `DT_NEEDED`: `libm`, `liblog`, `libdl`, `libz`, `libc++_shared`, `libc` (curl/openssl слинкованы статически). Копия: `..\logs\stage-09\libgiga_edge_runtime.stripped.so`, рецепт: `..\logs\stage-09\build-shared-runtime.sh/.log`, проверка: `..\logs\stage-09\runtime-info.txt`.
- Этап 10 не пересобирает SDK runtime: используется тот же `libgiga_edge_runtime.so` этапа 9 (в нём уже есть `mcp`, `mcp_http`, `web_transport_curl` с OpenSSL и заголовками `HttpConnectionOptions::headers`/`CurlWebTransportOptions::ca_info`); пересобран только JNI-мост `libgigaedge_jni.so` и добавлен `assets/cacert.pem`.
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

Для Test MCP (этап 9) и Home Assistant (этап 10) на устройстве нужны upstream-конфиги: `core/config.yaml` (демо-конфиг ядра с блоком `model_environments.mcp`) и `function_calling/model/config.yaml` (граф Home Assistant adapter). Если их нет, скопируйте из `giga-edge-sdk/example/offline_assistant/model/` в соответствующие каталоги модели на телефоне; без них MCP-режим завершится понятной ошибкой (`Test MCP requires core/config.yaml ...` / `Home Assistant MCP requires ...`), а локальный режим продолжит работать как раньше.

## Сборка Debug APK

Готовая debug-сборка (arm64-v8a, Android 13+, debug-подпись) уже лежит в репозитории:
`..\dist\GigaEdgeAndroid-0.6.1.apk`, 51 187 504 байта, SHA-256
`640e9994d8566df81fdf35483b2a278433481f03bcd901866ef69f9cfc4b3f70`; установка без сборки описана в корневом
[README.md](../README.md#установка-готового-apk-без-сборки).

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

## Установка и запуск

Готовый APK для установки без сборки, скачивание моделей, права и частые проблемы описаны в корневом
[README.md → «Установка готового APK (без сборки)»](../README.md#установка-готового-apk-без-сборки). Ниже — установка
APK, собранного из исходников, по USB (проверялось на POCO M4 Pro 4G; подойдёт любой Android 13+ `arm64-v8a`).

На телефоне включены «Отладка по USB» и «Установка через USB», телефон разблокирован. Для локального режима (Test MCP и Home Assistant выключены) можно включить **режим полёта** вручную (или `adb shell cmd connectivity airplane-mode enable`, если разрешено HyperOS) — сеть не нужна. Для Test MCP, наоборот, включите Wi‑Fi и убедитесь, что телефон и ноутбук в одной сети (см. раздел «Test MCP: виртуальный дом на Windows»).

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
- **LAN IP и firewall:** `127.0.0.1` на телефоне — это сам телефон, поэтому в приложении указывается LAN-IP ноутбука (в примерах — placeholder `192.168.1.50`; замените на LAN-IP вашего ноутбука). Один раз откройте входящий TCP 8124 в брандмауэре Windows (от имени администратора):

```powershell
New-NetFirewallRule -DisplayName "GigaEdge virtual house MCP 8124" -Direction Inbound `
  -Protocol TCP -LocalPort 8124 -Action Allow -Profile Any -RemoteAddress LocalSubnet
```

Проверка из Windows: `http://127.0.0.1:8124/api/scene`; с телефона — `nc -w 5 <LAN-IP> 8124` или просто запуск движка с включённым Test MCP. После теста `house.py` останавливается по `Ctrl+C`, правило можно удалить: `Remove-NetFirewallRule -DisplayName "GigaEdge virtual house MCP 8124"`.

### Настройка в приложении

В блоке **«Test MCP (виртуальный дом)»** (внизу экрана):

- CheckBox **«Включить Test MCP (virtual_house)»** — по умолчанию снят; пока снят, работает локальный диалог этапа 7 без инструментов и без сети;
- поле **Test MCP URL** — по умолчанию placeholder `http://192.168.1.50:8124/api/mcp/assist`; замените IP на LAN-IP ноутбука, на котором запущен `house.py`. Допускается только `http://` или `https://` с хостом и путём, без логина/пароля в URL (`@` запрещён);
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

## Home Assistant MCP (этап 10)

### Что нужно в Home Assistant

- Home Assistant 2026.9+ (в тесте — **2026.12.3**) с включённой встроенной интеграцией **Model Context Protocol Server** (MCP Server).
- Отдельный пользователь для ассистента с минимальными правами и его **Long-Lived Access Token** (Профиль → Безопасность → Долгосрочные токены доступа). Токен вводится только на телефоне в приложении; не пересылайте его в чат, не коммитьте и не храните в файлах.
- **Экспозиция Assist ограничена:** Настройки → Голосовые помощники (Voice assistants) → Expose/Показать — оставьте доступными только одну тестовую лампу и один датчик температуры. HA сам определяет набор tools и содержимое `homeassistant://assist/context-snapshot` по экспонированным сущностям; компактная LLM (контекст 3072 токена) не вмещает сцену при большом числе сущностей (при 17,8 КБ snapshot модель отвечает `FALLBACK_TEXT` из-за `LLM context overflow`; при 2,5–2,7 КБ всё работает).
- MCP endpoint: `https://<host>/api/mcp/assist` (по умолчанию в приложении — placeholder `https://ha.example.com/api/mcp/assist`, замените на адрес вашего HA); для локального HA допустим `http://<LAN-IP>:8123/api/mcp/assist`. Сервер должен быть доступен с телефона по сети; в тесте телефон был в обычной Wi‑Fi сети с интернетом.

Фактически увиденные возможности HA MCP Server 2026.12.3 (`protocolVersion 2025-11-25`, `serverInfo.name = home-assistant`):
- `resources/list` → 1 ресурс `homeassistant://assist/context-snapshot`; `resources/templates/list` сервер не поддерживает (`-32601 Method not found`, для подключения не критично);
- `tools/list`: 12 инструментов при полной экспозиции (`assist_satellite__broadcast`, `climate__HassClimateSetTemperature`, `fan__HassFanSetSpeed`, `homeassistant__GetLiveContext`, `intent__HassTurnOn`, `intent__HassTurnOff`, `intent__HassCancelAllTimers`, `light__HassLightSet`, `llm__GetDateTime`, `vacuum__HassVacuumStart`, `vacuum__HassVacuumReturnToBase`, `vacuum__HassVacuumCleanArea`); после ограничения экспозиции — 7: `assist_satellite__broadcast`, `homeassistant__GetLiveContext`, `intent__HassTurnOn`, `intent__HassTurnOff`, `intent__HassCancelAllTimers`, `light__HassLightSet`, `llm__GetDateTime`.

### Настройка в приложении

1. На главном экране в карточке **«Home Assistant (MCP)»** нажмите **«Настройки Home Assistant…»**.
2. На отдельном экране проверьте **MCP URL** (по умолчанию placeholder `https://ha.example.com/api/mcp/assist` — замените на адрес вашего HA), вставьте **Long-Lived Access Token**, поставьте галочку **«Connect to Home Assistant»** и нажмите **«Сохранить»**. Токен шифруется ключом Android Keystore (AES-256-GCM) и больше не показывается; строка состояния токена меняется на «Токен сохранён в зашифрованном виде…». При сохранении Test MCP автоматически выключается (одновременно режимы включать нельзя), а работающий движок останавливается.
3. Нажмите **«Назад»**, затем **«Запустить»** на главном экране и дождитесь «Слушает» (~6–10 с: загрузка модели + HTTPS/MCP). В карточке HA на главном экране отображается «Home Assistant: включён — https://ha.example.com…».
4. Пока движок слушает, откройте **«Настройки Home Assistant…»** — экран показывает живое состояние подключения («Подключено: https://ha.example.com — home-assistant, protocol 2025-11-25»), список **«Доступные tools (N)»** и список **«Сущности из context-snapshot (M)»** (имена, domain и зона).
5. Скажите, например, «Гига Ёж, какая температура в тестовой комнате?» (реальный датчик) и «Гига Ёж, включи свет в тестовой комнате» / «выключи свет в тестовой комнате» (одна разрешённая лампа). Модель вызывает `homeassistant__GetLiveContext` и `intent__HassTurnOn`/`intent__HassTurnOff`; в логах видны имя инструмента, аргументы и результат.
6. **«Отключить и удалить токен»** на экране HA выключает интеграцию, удаляет шифртекст/IV из prefs и останавливает движок; после этого запросы к HA не отправляются, а на главном экране снова доступен локальный/Test MCP режим.

Безопасность токена и транспорта:
- в `ha_prefs` хранятся только `enabled`, `url`, `token_ct`, `token_iv` (Base64 шифртекста и IV AES-GCM); ключ `gigaedge_ha_token_key_v1` создан в `AndroidKeyStore` и не экспортируется;
- поле токена — `textPassword`, не сохраняется/не восстанавливается системой, очищается при уничтожении экрана; окно настроек имеет `FLAG_SECURE` (скриншоты и превью в недавних приложениях заблокированы);
- токен не пишется в logcat, не попадает в Intent/сохранённое состояние и передаётся только в заголовке `Authorization: Bearer` к MCP URL; `LoggingConnection` видит только JSON-RPC методы/параметры/результаты;
- в логах endpoint — только `https://ha.example.com` (без пути/query/userinfo; в реальном использовании — ваш хост); аудио не логируется;
- HTTPS: сертификат проверяется curl/OpenSSL (`CURLOPT_SSL_VERIFYPEER`/`VERIFYHOST` включены), CA bundle — `assets/cacert.pem` (Mozilla, снимок curl.se от 2026-12-03, 189 475 байт, SHA-256 `E356A5219F234DA64B8589947E3A6F1ED9FC0906358C8D354D804BF3C0FF2F12`), распаковывается в `filesDir/cacert.pem` и передаётся как `CURLOPT_CAINFO`.

Ожидаемые строки в logcat для Home Assistant (фрагмент `logcat-ha-final.log`):

```text
I/GigaEdgeHA: HA token encrypted and stored (Android Keystore AES-GCM)
I/GigaEdgeHA: HA settings saved: enabled=true endpoint=https://ha.example.com token_present=true test_mcp_disabled=false
I/GigaEdgeService: engine start: test_mcp=off, home_assistant=on
I/GigaEdgeRuntime: engine start: Stage 10 Home Assistant MCP enabled (token used, not logged)
I/GigaEdgeNative: part function_calling registered (Stage 10 Home Assistant MCP, config.yaml)
I/GigaEdgeNative: MCP initialize ok: server=home-assistant version= protocol=2025-11-25
I/GigaEdgeNative: MCP tools/list ok: count=7 names=assist_satellite__broadcast,homeassistant__GetLiveContext,intent__HassTurnOn,intent__HassTurnOff,intent__HassCancelAllTimers,light__HassLightSet,llm__GetDateTime
I/GigaEdgeNative: MCP resources/list ok: count=1
E/GigaEdgeNative: MCP resources/templates/list failed: code=-32601 message=Method not found
I/GigaEdgeNative: Home Assistant MCP connected: server=ha endpoint=https://ha.example.com (token used, not logged)
I/GigaEdgeNative: model is ready: parts registered, tts=1, function_calling=1 (Stage 10 Home Assistant MCP connected, token used, tools enabled)
I/GigaEdgeNative: MCP resource read: uri=homeassistant://assist/context-snapshot bytes=2741
I/GigaEdgeNative: MCP tool call: name=homeassistant__GetLiveContext args={"area":"Тестовая комната","domain":"sensor","name":"Тестовый датчик температуры"}
I/GigaEdgeNative: MCP tool result: name=homeassistant__GetLiveContext isError=0 text={"result": "Live Context: ... state: '<значение>' ... unit_of_measurement: °C ..."}
I/GigaEdgeNative: MCP tool call: name=intent__HassTurnOn args={"area":"Тестовая комната","domain":["light"],"name":"Тестовая лампа"}
I/GigaEdgeNative: MCP tool result: name=intent__HassTurnOn isError=0 text={"speech": {}, "response_type": "action_done", "data": {"success": [..., {"name": "Тестовая лампа", "type": "entity", "id": "light.test_lamp"}], "failed": []}}
I/GigaEdgeNative: session reply: source=ASSISTANT reason='' text_bytes=54
```

## Тестирование на POCO M4 Pro 4G (этап 10)

POCO M4 Pro 4G (`2201117PG`, `fleur`), Android 13 / API 33, `arm64-v8a`, HyperOS `OS1.0.8.0.TKERUXM`; телефон в частной Wi‑Fi сети с интернетом (SSID/IP не публикуются); Home Assistant `2026.12.3` по HTTPS (реальный endpoint пользователя; в примерах — placeholder `https://ha.example.com/api/mcp/assist`):

- APK 0.6.1 (versionCode 7), 51 187 504 байта, SHA-256 `640E9994D8566DF81FDF35483B2A278433481F03BCD901866EF69F9CFC4B3F70`; версия 0.6.1 отличается от проверенной 0.6.0 только placeholder-адресами по умолчанию и подсказками; разрешения: `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS`, `WAKE_LOCK`, `INTERNET`, `ACCESS_NETWORK_STATE`; в APK: `assets/cacert.pem` 189 475, `libgiga_edge_runtime.so` 46 488 160 (SDK runtime этапа 9 без изменений), `libc++_shared.so` 1 374 336, `libgigaedge_jni.so` 663 016;
- **подключение:** `MCP initialize ok: server=home-assistant version= protocol=2025-11-25` (HTTPS + `Authorization: Bearer`, ~6 с вместе с загрузкой модели), `MCP tools/list ok: count=12` (до ограничения экспозиции) / `count=7` (после), `MCP resources/list ok: count=1`, `resources/templates/list` → `-32601` (HA не поддерживает, не критично), `MCP resource read: uri=homeassistant://assist/context-snapshot bytes=17816` → после ограничения экспозиции 2 486–2 742 байт;
- **чтение датчика:** `homeassistant__GetLiveContext` для реального датчика температуры (имя заменено на placeholder `Тестовый датчик температуры`) → `state: '<значение>'`, `°C` → `source=ASSISTANT` 48 байт → TTS; после переименования сущности в HA (перечитано через 60 с) — снова чтение реального значения → ответ 53 байта → TTS;
- **управление одной лампой:** «Тестовая лампа» (placeholder; реальное имя скрыто) (`light.test_lamp`): `GetLiveContext` (`off`) → `intent__HassTurnOn` → `action_done`, success `light.test_lamp`, `failed: []` → ответ 54 байта → TTS; затем `GetLiveContext` (`on`) → `intent__HassTurnOff` → `action_done`, success `light.test_lamp`, `failed: []` → ответ 46 байт → TTS; пользователь подтвердил, что лампа включилась и выключилась;
- **полная экспозиция (честный сбой):** при 17 816 байт snapshot две фразы дали `session reply: source=FALLBACK_TEXT reason='LLM context overflow: reused=512 tail=2494 reserved=256 capacity=3072' text_bytes=53`; после ограничения экспозиции в HA (одна лампа + датчик) сцена помещается и ответы идут от LLM (`source=ASSISTANT`);
- **экран настроек HA:** пользователь открыл его при работающем движке и подтвердил, что отображаются состояние подключения, tools и добавленные в HA сущности; машинный дамп/скриншот недоступны (`uiautomator` на HyperOS падает, `FLAG_SECURE` блокирует скриншоты);
- **Stop:** `reason=ui_stop_button` — `engine stopped` → `AudioRecord released` → `wake lock released` → `audio focus abandoned` → `foreground stopped: notification removed` → `service stopped`; `Wake Locks: size=0`; падений (`FATAL`, tombstone) нет;
- **секреты:** в `ha_prefs` только Base64 шифртекста (`token_ct`) и IV (`token_iv`) + `url` + `enabled=true`; скан логов по `Authorization|Bearer|password|api_key|secret|token[=:]` — 0 совпадений; `test_mcp_prefs` — `enabled=false` (одновременно HA не включён);
- **состояние после теста:** движок остановлен, Home Assistant остаётся включённым (`enabled=true`, токен сохранён зашифрованным), Test MCP выключен; после переустановки APK `install -r` токен и настройки сохраняются, Keystore расшифровывает токен;
- финальный APK 0.6.0 перепроверен после переустановки: подключение за 5,9 с, `tools/list count=7`, `context-snapshot bytes=2741`, Stop чистый (APK 0.6.1 — только placeholder-адреса по умолчанию; на устройстве сохранённые реальные настройки и токен остаются в prefs/Keystore).
- реальные адрес HA, имена сущностей/комнат и значения датчика в логах и документации заменены на placeholder-примеры.

Подробности и логи: `..\logs\stage-10\verify-summary.md`, `..\PROGRESS.md`.

## Тестирование на POCO M4 Pro 4G (этап 9)

POCO M4 Pro 4G (`2201117PG`, `fleur`), Android 13 / API 33, `arm64-v8a`, HyperOS `OS1.0.8.0.TKERUXM`; телефон и ноутбук с `house.py` были в одной частной Wi‑Fi сети (SSID и IP не публикуются; в примерах — placeholder `192.168.1.50`):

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
- после теста настройка Test MCP снова выключена (`enabled=false`, default), приложение перезапущено; `house.py` остановлен, правило firewall удалено.

Подробности и логи: `..\logs\stage-09\verify-summary.md`, `..\PROGRESS.md`.

## Тестирование на POCO M4 Pro 4G (этап 8)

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

- **Test MCP — только тестовый режим виртуального дома:** без токена и авторизации, по cleartext `http://`; `usesCleartextTraffic=true` и разрешение `INTERNET` остаются в манифесте ради него и локального http-HA (боевой HA в тесте — по HTTPS).
- **Home Assistant требует ограниченной экспозиции Assist:** компактная LLM (контекст 3072 токена) не вмещает сцену при большом числе экспонированных сущностей — при `context-snapshot` 17 816 байт фразы дали `FALLBACK_TEXT` (`LLM context overflow`). Рабочее состояние по инструкции — одна тестовая лампа и один датчик температуры (`context-snapshot` 2,5–2,7 КБ, `tools/list` 7 вместо 12). Приложение права/экспозицию HA не меняет.
- **Home Assistant: негативные сценарии на устройстве не воспроизводились:** неверный/отозванный токен (401), недоступный хост/таймаут 15 с, некорректный URL, пустой токен, отсутствие CA bundle, одновременное включение Test MCP и HA — реализованы с понятными ошибками, но проверены только по коду.
- **HA MCP Server 2026.12.3:** `resources/templates/list` не поддерживается (`-32601`, в логе строка уровня E, на подключение не влияет); `serverInfo.version` пустой; один плановый `resources/read` во время правки экспозиции в HA вернул `-32000`, следующий прошёл. CA bundle — статический снимок Mozilla от 2026-12-03 в APK; при смене корневых сертификатов нужно обновить приложение. Содержимое экрана настроек HA подтверждено пользователем визуально и кодом (скриншоты блокирует `FLAG_SECURE`, `uiautomator` на HyperOS не работает).
- **Длительный тест 30–60 минут (расход батареи и нагрев)** по-прежнему не выполнялся — пропущен по решению пользователя на этапе 8. Stop кнопкой в приложении («Остановить») проверен на этапах 9 и 10 (`reason=ui_stop_button`).
- Обработка потери аудио-фокуса, отказа разрешений и ошибок `AudioRecord` реализована в коде, но на устройстве отдельно не воспроизводилась.
- Ошибочные сценарии Test MCP (недоступный сервер/таймаут 8 с, некорректный URL в UI, отсутствие `core/config.yaml` или `function_calling/model/config.yaml`) реализованы в коде, но на устройстве отдельно не воспроизводились.
- Home Assistant и Test MCP нельзя включить одновременно; сейчас на телефоне включён Home Assistant (токен сохранён в Android Keystore), Test MCP выключен, движок остановлен.
- В приложении по умолчанию подставлен placeholder `http://192.168.1.50:8124/api/mcp/assist`; замените IP на LAN-IP вашего ноутбука (телефон и ноутбук должны быть в одной Wi‑Fi сети).
- Виртуальный дом `house.py` хранит состояние только в памяти, не автозапускается и после теста остановлен; 3D-страница не собрана (нет Node.js), `/` возвращает 404 — MCP и REST-состояние (`/api/scene`) работают.
- `uiautomator dump` на HyperOS не снимает текст ответа во время активной сессии (ошибка/устаревший дамп), поэтому текст ответов в UI не сохранён; ответы подтверждены `session reply: source=ASSISTANT`, строками TTS и словами пользователя. Текст ответа намеренно не пишется в logcat.
- `GigaEdge-LLM` — компактная (129M) модель для команд умного дома, а не универсальный чат-ассистент: фразы вне домена (музыка, таймеры, дата/время) она может отклонить или ответить коротко и ограниченно. Это поведение модели, а не подмена вывода. В режиме Test MCP она трактует «свет в спальне» как все лампы комнаты и делает `GetLiveContext` перед каждым действием.
- Mock-каталог инструментов не реализован (технически возможен локально через `scene_snapshot`/`tool_specs`/`tool_result` и локальный узел-исполнитель, но требует кастомного графа).
- Сервис не запускается из boot receiver и не перезапускается системой после смерти процесса (`START_NOT_STICKY`); для возобновления нужно открыть приложение и нажать Start.
- Модель занимает около 604 МиБ в app-private storage и не входит в APK; `function_calling/` (86 МиБ) нужно положить вручную.
- На MIUI/HyperOS для фоновой работы может требоваться разрешение Autostart и режим батареи «Без ограничений».

## Диагностика аудио (этап 5)

В блоке «Диагностика звука» остались кнопки **«Начать запись»** и **«Проверить динамик»**. Они доступны только при остановленном движке, чтобы не удерживать два `AudioRecord` одновременно. Запись показывает уровень/RMS/пик/длительность и ничего не сохраняет на диск; тон — 440 Гц, 24 кГц.

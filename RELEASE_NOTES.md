# Giga Edge для Android — release notes

## v0.7.0 (versionCode 8)

Дата: 2026-12-30. Ветка: `feature/0.7.0-models-monitoring-personalization`.

### APK

- Файл: `GigaEdgeAndroid-0.7.0.apk` (в `dist/` и ассетах релиза `v0.7.0`).
- Размер: **72 137 007 байт** (~68,8 МиБ).
- SHA-256: `d7b0968bb3bab8380f281282d815be4b0f5b7d9a92b145b6746261ff021855d6`.
- `versionCode 8` / `versionName 0.7.0`, `arm64-v8a`, Android 13+ (API 31+), `minSdk 31`, `targetSdk 34`,
  `compileSdk 35`.
- Подпись: debug-ключ (`CN=Android Debug`, SHA-256 сертификата
  `090a875dab6fd09598f98f1ed34daa42bee1a54840b8092c7b6d8a3006c6df6f`).
- В APK входят GigaEdge Enhance AAR v1.0.0 и модель `quality48` (8,7 МиБ); основные модели (~604 МиБ) скачиваются
  в приложении из Hugging Face.

### Новые возможности

- Единые настройки ассистента с миграцией схемы и кнопкой сброса к значениям по умолчанию.
- Выбор комнаты телефона из каталога Test MCP/HA и runtime override `current_room` (явно названная комната имеет
  приоритет).
- Режимы ответа **VOICE / BEEP / SILENT** с различными сигналами успеха/ошибки/уточнения и без TTS в BEEP/SILENT.
- Стиль ответов **SHORT / NORMAL / DETAILED** и окно продолжения диалога **5/10/20 с** (по умолчанию выключено).
- Чувствительность Wake Word **LOW / NORMAL / HIGH** (порог spotter 0.600 / 0.518 / 0.480) и диагностика score.
- Экран **Диагностика**: PSS, heap, CPU с нормировкой на ядра, thermal, батарея, задержки p50/p95, безопасный
  экспорт JSON.
- Локальный opt-in **журнал команд** (SQLite): retention 1/7/30 дней, лимит 5000, фильтры, экспорт JSON/CSV,
  без аудио/токенов/URL/raw MCP payload.
- **Менеджер моделей**: pinned-каталог, загрузка с Hugging Face по HTTPS, Cancel/Resume, проверка SHA-256,
  атомарная установка, backup/rollback, preflight перед запуском.
- **GigaEdge Enhance**: шумоподавление `quality48` (по умолчанию выключено) и отдельная нормализация громкости,
  live-toggle, статус модели, latency/low-performance, автоматический bypass при ошибке/перегрузке.
- Компактный индикатор режима ответа/комнаты/шумоподавления на главном экране.
- Проверка MCP URL и Long-Lived Access Token Home Assistant при сохранении: URL `http(s)://` с хостом и путём
  (без пробелов/логина/фрагмента), токен — JWT из трёх частей без префикса `Bearer` и пробелов; некорректные
  значения не сохраняются.
- Кнопка «Проверить подключение» в настройках Home Assistant: реальный MCP-запрос
  `initialize → notifications/initialized → tools/list` по Streamable HTTP с диагностикой (сервер/версия/tools
  или HTTP 401/403/404, редирект, TLS, таймаут, сеть, ошибка MCP/формата ответа).

### Совместимость и обновление

- Обновление с тем же ключом подписи сохраняет настройки, `test_mcp_prefs`, модель и разрешения; отсутствующий
  новый ключ `volume_normalization_enabled` читается как `false`.
- Публичный APK 0.6.1 подписан другим debug-ключом, поэтому обновление поверх него завершится
  `INSTALL_FAILED_UPDATE_INCOMPATIBLE`; требуется удаление старой версии и повторная установка моделей/настроек.
- Требуется Android 13+ и `arm64-v8a`; для приложения нужно ~70 МиБ под APK и ~604 МиБ под модели.

### Проверено

- Unit-тесты: 135 тестов, 0 failures/errors (включая валидатор URL/токена и MCP-проверку подключения Home Assistant).
- Сборка `gradlew.bat testDebugUnitTest assembleDebug --console=plain` на Windows с NDK r29.
- `aapt2 dump badging/permissions`, `llvm-readelf` (все 5 native .so — ELF64 AArch64), SHA-256.
- POCO M4 Pro 4G: чистая установка, обновление поверх локальной 0.6.1-сборки с сохранением данных, 3 цикла
  Start/Stop с BEEP + Enhance, сброс настроек, восстановление модели.

### Что ещё не проверено

- 60-минутный тест (20 мин VOICE + 20 мин BEEP + 20 мин BEEP+Enhance при погашенном экране), 30-минутный
  CPU/thermal/battery soak Enhance.
- Акустические 20 фраз на сценарий on/off в 5 условиях; ручная калибровка Wake Word (30 попыток на пресет);
  реальные голосовые циклы VOICE/BEEP/SILENT и clarification follow-up.
- Реальный low-performance/fallback Enhance на устройстве (покрыто unit-тестами с fake Processor).

### Известные ограничения

- Модель Enhance встроена в APK (официальный SDK v1.0.0 читает только assets), APK вырос до ~68,5 МиБ.
- После включения/смены features Enhance SDK даёт ~100 мс прогрева; при перегрузке поток переходит на raw PCM.
- `llm_first_token_ms` в диагностике — N/A (SDK не отдаёт timestamp первого токена).
- `resources/templates/list` HA MCP Server 2026.12.3 не поддерживается (`-32601`, не критично).

## v0.6.1 (versionCode 7) — историческая

Первый публичный APK с локальным движком, Test MCP и Home Assistant MCP; SHA-256
`640e9994d8566df81fdf35483b2a278433481f03bcd901866ef69f9cfc4b3f70`, размер 51 187 504 байта.

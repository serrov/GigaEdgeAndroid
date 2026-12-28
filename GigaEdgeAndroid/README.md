# GigaEdgeAndroid — каркас и проверка аудио (этап 5)

Android-приложение для POCO M4 Pro 4G. Сейчас это каркас и **локальная проверка аудио**: `AudioRecord` для микрофона и `AudioTrack` для динамика. Giga Edge, JNI, сеть, Home Assistant и MCP ещё не подключены.

## Что уже есть

- `MainActivity` на Kotlin без AndroidX/Compose;
- экран с кнопками **Start** / **Stop** и индикатором состояния **Idle / Running / Error**;
- сохранение состояния каркаса в `onSaveInstanceState`: при повороте и пересоздании Activity состояние `Running`/`Idle` не теряется;
- запрос `RECORD_AUDIO` во время работы с объяснением, зачем нужен микрофон;
- `AudioRecord`: mono PCM16, предпочтительно 16 kHz, с проверкой `STATE_INITIALIZED` и кодов `read()`;
- отображение уровня сигнала (0–100 по dBFS), RMS, пика и длительности записи;
- `AudioTrack`: короткий тестовый тон 440 Гц, предпочтительно 24 kHz;
- остановка записи и воспроизведения по кнопке, при уходе с экрана и при повороте/пересоздании Activity;
- аудио **не сохраняется на диск** и не передаётся в сеть: сэмплы обрабатываются только в памяти для индикатора.

Чего на этом этапе намеренно **нет**:

- Giga Edge SDK, JNI и нативного кода;
- ASR, wake word, TTS и LLM;
- сети, Home Assistant, MCP;
- фоновой записи и foreground service;
- сторонних зависимостей, кроме Kotlin stdlib.

## Версии и окружение

| Компонент | Версия |
|---|---|
| Язык | Kotlin 2.0.21 |
| Android Gradle Plugin | 8.7.3 |
| Gradle wrapper | 8.10.2 (`gradle-8.10.2-bin.zip`) |
| compileSdk / targetSdk | 34 |
| minSdk | 31 |
| ABI | только `arm64-v8a` |
| JDK | 17 (Temurin 17.0.21.1+2) |
| Android SDK | platform `android-34`, build-tools `34.0.0`, platform-tools |
| NDK | пока не подключён (r29 понадобится на этапе 6) |

## Структура

```text
GigaEdgeAndroid/
├─ settings.gradle.kts
├─ build.gradle.kts
├─ gradle.properties
├─ gradlew, gradlew.bat, gradle/wrapper/
└─ app/
   ├─ build.gradle.kts
   └─ src/main/
      ├─ AndroidManifest.xml
      ├─ java/com/gigaedge/android/
      │  ├─ MainActivity.kt
      │  └─ AudioProbeController.kt
      └─ res/
         ├─ layout/activity_main.xml
         ├─ drawable/ (иконка, фон карточки, индикатор)
         └─ values/ (строки, цвета, тема)
```

`local.properties` создаётся локально и не коммитится в Git:

```properties
sdk.dir=C\:\\Users\\user\\AppData\\Local\\Android\\Sdk
```

## Сборка Debug APK

Из PowerShell:

```powershell
cd C:\dev\giga-edge-workspace\GigaEdgeAndroid
$env:JAVA_HOME = "$env:USERPROFILE\AppData\Local\Programs\Eclipse Adoptium\jdk-17.0.21.1+2"
.\gradlew.bat assembleDebug --console=plain
```

Если Gradle wrapper и зависимости уже в локальном кэше, можно собирать без сети:

```powershell
.\gradlew.bat --offline assembleDebug --console=plain
```

Фактический путь APK:

```text
C:\dev\giga-edge-workspace\GigaEdgeAndroid\app\build\outputs\apk\debug\app-debug.apk
```

## Установка и запуск на POCO

На телефоне должны быть включены «Для разработчиков → Отладка по USB» и «Установка через USB» (Install via USB), а RSA-отпечаток компьютера — подтверждён. Для MIUI/HyperOS без «Установки через USB» `adb install` возвращает `INSTALL_FAILED_USER_RESTRICTED: Install canceled by user`. Телефон должен быть разблокирован.

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
cd C:\dev\giga-edge-workspace\GigaEdgeAndroid

& $adb devices
& $adb install -r .\app\build\outputs\apk\debug\app-debug.apk
& $adb shell am start -W -n com.gigaedge.android/.MainActivity
```

Проверка, что приложение на переднем плане и не упало:

```powershell
& $adb shell dumpsys activity activities | Select-String topResumedActivity
& $adb logcat -d -s AndroidRuntime:E
```

## Ручная проверка на POCO

1. Запустить приложение — открывается экран **Giga Edge** с индикатором **Idle**.
2. Проверить Start/Stop каркаса: **Start** → **Running**, **Stop** → **Idle**; поворот экрана сохраняет состояние каркаса.
3. Пролистать вниз до блока **«Проверка аудио (без Giga Edge)»**.
4. Нажать **Start Recording**.
   - В окне «Доступ к микрофону» нажать **Продолжить**.
   - В системном запросе разрешить микрофон (например, «При использовании приложения»).
   - Ожидаемый результат: `Запись: 16000 Гц, mono, PCM16`; при разговоре меняются уровень, RMS/пик и секунды.
5. Нажать **Stop Recording** — запись останавливается, `AudioRecord` освобождается; в logcat должно быть `AudioRecord released (wasRecording=true)`.
6. Нажать **Play Test Tone** — из динамика должен прозвучать короткий сигнал 440 Гц; на экране появляется `Тестовый тон воспроизведён (24000 Гц)`.
7. Проверить жизненный цикл: начать запись, уйти на рабочий стол или повернуть экран — запись должна остановиться и освободить микрофон. После возврата запись сама не возобновляется.

Проверка по логам:

```powershell
& $adb logcat -d -s GigaEdgeAudio:I
& $adb logcat -d -s AndroidRuntime:E
```

В логах должны быть строки вида:

```text
AudioRecord started: actualRate=16000 Hz, channels=mono, encoding=PCM16, ... fallback=false
AudioRecord released (wasRecording=true)
AudioTrack started: rate=24000 Hz, channels=mono, encoding=PCM16, durationMs=600, frequencyHz=440.0
AudioTrack released (rate=24000)
```

Чтобы повторно проверить запрос разрешения, можно сбросить его (телефон должен быть разблокирован):

```powershell
& $adb shell pm revoke com.gigaedge.android android.permission.RECORD_AUDIO
```

Проверено на POCO M4 Pro 4G (`2201117PG`, Android 13 / API 33, `arm64-v8a`): запись с микрофона определяется на 16 kHz, уровень и длительность отображаются, тестовый тон 440 Гц слышен, ресурсы освобождаются при остановке, уходе в фон и повороте, `FATAL EXCEPTION` в logcat нет. Подробности и логи — в `..\logs\stage-05\` и `..\PROGRESS.md`.

## Ограничения этапа

- Это не голосовой ассистент: Start/Stop управляют только локальным состоянием каркаса, микрофон и динамик проверяются отдельными кнопками.
- Аудио не пишется в файл и не отправляется в сеть.
- Фоновая работа с микрофоном не поддерживается и не проверялась; это отдельный этап.
- Следующий шаг — этап 6: подключение Giga Edge через NDK/CMake и JNI.

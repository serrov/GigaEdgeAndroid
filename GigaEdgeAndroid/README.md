# GigaEdgeAndroid — каркас приложения (этап 4)

Минимальный Android-shell для POCO M4 Pro 4G. На этом этапе приложение ещё **не использует Giga Edge** и не подключается к сети: проверяются только сборка, установка, запуск и пересоздание Activity.

## Что уже есть

- `MainActivity` на Kotlin;
- экран с кнопками **Start** / **Stop** и индикатором состояния **Idle / Running / Error**;
- сохранение состояния в `onSaveInstanceState` — при повороте и пересоздании Activity состояние `Running`/`Idle` не теряется;
- `Error` — аварийное состояние каркаса (например, при неожиданном сбое отрисовки или повреждённом сохранённом состоянии); отдельных кнопок, имитирующих голосового ассистента, нет;
- подсказка на экране: Start/Stop переключают только локальное состояние каркаса.

Чего на этапе 4 намеренно **нет**:

- микрофона, динамика и разрешений на аудио;
- JNI, нативного кода и Giga Edge SDK;
- сети, Home Assistant, MCP;
- AndroidX/Compose и сторонних зависимостей (только Android framework и Kotlin stdlib).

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
      ├─ java/com/gigaedge/android/MainActivity.kt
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

1. Запустить приложение — должен открыться экран **Giga Edge** с индикатором **Idle**: Start активна, Stop неактивна.
2. Нажать **Start** — индикатор становится **Running** (зелёная точка), Start неактивна, Stop активна.
3. Повернуть телефон в ландшафт и обратно — состояние **Running** сохраняется, приложение не падает.
4. Нажать **Stop** — индикатор возвращается в **Idle**, Start снова активна.
5. Закрыть приложение (например, `adb shell am force-stop com.gigaedge.android`) и запустить снова — холодный старт открывает **Idle** без падений.

Проверено на POCO M4 Pro 4G (`2201117PG`, Android 13 / API 33, `arm64-v8a`): Debug APK установлен, запускается, Start/Stop и поворот экрана работают, `FATAL EXCEPTION` в logcat нет. Подробности и логи — в `..\logs\stage-04\` и `..\PROGRESS.md`.

## Ограничения этапа

- Это только каркас: Start/Stop не запускают ассистента, не пишут и не воспроизводят звук.
- Следующий шаг — этап 5: проверка `AudioRecord`/`AudioTrack` на устройстве без Giga Edge.

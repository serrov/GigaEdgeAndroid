# Giga Edge — журнал этапов

Цель: Android-приложение для POCO M4 Pro 4G (Helio G96, 8 ГБ RAM, Android 13 / API 33), ABI arm64-v8a.
Среда: Windows без Ubuntu/WSL2/VM/Docker. Home Assistant/MCP не трогаем до этапов 9–10.

## Этап 0 — Подготовка Windows и инструментов

- **Дата:** 2026-12-28
- **Статус:** выполнен ✅
- **Commit SDK:** — (SDK ещё не скачан, этап 1)
- **ОС:** Windows 11 (10.0.22621), PowerShell 5.1, без WSL/Ubuntu/VM/Docker

### Установленные версии

| Компонент | Версия / путь |
|---|---|
| Git for Windows | 2.56.1.windows.2, `C:\Program Files\Git\cmd\git.exe`, bash `C:\Program Files\Git\bin\bash.exe` |
| MSVC (VS 2022 Build Tools) | 17.14.47, MSVC 19.44.35230, `C:\Program Files (x86)\Microsoft Visual Studio\2022\BuildTools` |
| CMake | 4.5.2 (`C:\Program Files\CMake\bin\cmake.exe`); в Developer Prompt VS ставит впереди свой 3.31.6-msvc6 |
| Ninja | 1.13.2 (`%LOCALAPPDATA%\Microsoft\WinGet\Links\ninja.exe`); в Developer Prompt VS ставит впереди свой 1.12.1 |
| Python | 3.12.10 + `py` launcher, `%LOCALAPPDATA%\Programs\Python\Python312` |
| Android SDK | `C:\Users\user\AppData\Local\Android\Sdk` |
| — platforms | android-29, android-33 (доустановлена), android-34 |
| — build-tools | 34.0.0 |
| — platform-tools | 37.0.3 (adb 1.0.41) |
| — cmdline-tools | latest |
| Android NDK | **29.0.14206865 (r29)**, `Sdk\ndk\29.0.14206865` |
| JDK | Temurin 17.0.21.1+2 (`JAVA_HOME` задан) |
| Gradle | 8.10.2 (`%LOCALAPPDATA%\Programs\Gradle\gradle-8.10.2`) |
| OpenCode | Desktop 2.6.7, CLI `opencode v2.6.7` через shim `C:\dev\bin\opencode.cmd` |
| Android Studio | AI-262.10968.63.2622.17032966 |

### Изменения среды

- Исправлен битый элемент пользовательского PATH: склеенные через пробел пути JDK/Android/Gradle разбиты на отдельные элементы.
- В пользовательский PATH добавлены `C:\Program Files\Git\bin` (чтобы `bash` находился по имени) и `C:\dev\bin` (shim `opencode.cmd`).
- Задана переменная `ANDROID_NDK_HOME = C:\Users\user\AppData\Local\Android\Sdk\ndk\29.0.14206865` (пользовательская).
- Создана рабочая папка `C:\dev\giga-edge-workspace`.
- Резервная копия старого PATH: `logs/stage-00/user-path-backup.txt`.

### Проверки

- `logs/stage-00/verify-stage-00.log` — where/версии git, cmake, ninja, py/python, opencode, adb, cl (через vcvars64), NDK.
- `logs/stage-00/verify-dev-prompt.log` — проверка в окружении Developer Command Prompt (vcvars64).
- `logs/stage-00/bash-check.sh` — Git Bash из окружения vcvars64: `git`, `cmake`, `ninja`, `cl` найден, `android.toolchain.cmake` найден.
- Результат: все обязательные команды этапа 0 работают; CMake >= 3.26, Ninja в PATH, `cl.exe` найден, NDK r29 на месте (`Pkg.Revision = 29.0.14206865`), `llvm-readelf.exe` присутствует.

### Устройство

- POCO M4 Pro 4G виден в `adb devices` (serial `<serial>`), статус `unauthorized` — на этапе 4 подтвердить RSA-отпечаток на телефоне.

### Известные особенности / риски

- Источник winget `msstore` даёт ошибку сертификата `0x8a15005e`; установка выполнена с `--source winget`.
- `cl.exe` доступен только в окружении Developer Command Prompt / после `vcvars64.bat`; Git Bash нужно запускать из него (как в этапе 1 инструкции).
- `where python` дополнительно показывает заглушку WindowsApps, но первым в PATH стоит реальный Python 3.12.10.
- При запуске из harness текущего процесса окружение не обновляется — новые терминалы подхватят PATH из реестра.

### Проверенные функции

- Только подготовка среды; кода и сборок ещё не было.

### Следующий шаг

- Этап 1: клонировать `giga-edge-sdk` в `C:\dev\giga-edge-workspace`, зафиксировать commit hash, изучить реальные API/модули и составить карту.

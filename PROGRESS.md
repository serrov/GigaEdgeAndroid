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

## Этап 1 — Скачивание репозитория и изучение SDK

- **Дата:** 2026-12-28
- **Статус:** выполнен ✅
- **Репозиторий:** `https://github.com/salute-developers/giga-edge-sdk.git`, ветка `main`
- **Commit SDK:** `2b6ffad3c4f07be7a1447f267c1e12009698c6eb` (кратко `2b6ffad`, сообщение `Giga Edge SDK 1.0.0`)
- **Расположение:** `C:\dev\giga-edge-workspace\giga-edge-sdk`
- **Состояние SDK:** `git status --short` пуст, исходники не изменялись, сборка не запускалась

### Что изучено

- `README.md`, `docs/configuration.md`, `docs/versioning.md`, `example/offline_assistant/` (`README.md`, `CMakeLists.txt`, `main.cpp`, `model/meta.json`).
- Публичные заголовки: `lib/runtime`, `lib/runtime_manager`, `lib/model_layout`, `modules/assistant_core/contracts/{session,types}.h`, `modules/audio_io/{microphone,speaker}.h`, `modules/personalization`, `modules/tts/synthesized_audio.h`, `modules/mcp`, `modules/mcp_http`, `modules/web`, `modules/web_transport_curl`.
- Сборочная система: корневой `CMakeLists.txt`, `cmake/{Module,Lib,SharedRuntime,Dependencies,presets/offline_assistant}.cmake`, `giga_edge/modules/*/module.cmake` и `CMakeLists.txt`, `tools/scripts/build_giga_edge.sh`, `tools/dependencies/CMakeLists.txt`, `tools/dependencies/sdk_deps.cmake`, `tools/scripts/download_dependencies.sh`.
- Конфигурации демо-модели в `giga_edge/modules/assistant_core/tests/data/demo/` (`core/config.yaml`, `spotter/model/config.yaml`, `offline_assistant/model/config.yaml` и stub-версии, `tts/config.yaml`).
- Состав моделей на Hugging Face (`ai-sage/GigaEdge-Models`, `ai-sage/GigaEdge-LLM`) через API списка файлов, без скачивания моделей.

### Ключевые выводы

- **Порядок работы с API:** `giga_edge::EnsureNodesRegistered()` → `ReadModelLayout()` → `RuntimeManager(layout.core, layout.parts, environments, features)` → capability (personalization, при необходимости MCP) → `InitialUpdateState()` → `Model()` → `Runtime::Subscribe<T>({}, edge, cb)` → `Runtime::Push<T>({}, input, value, external_data)`. Ядро графа принимает 5 входов: `audio` (`std::vector<float>`), `debug_text` (`std::string`), `manual_activation`, `cancel_session`, `dialogue_reset` (`bool`) — все five пушатся на каждом тике с одним `external_data` (номер тика).
- **Аудио:** вход 16 кГц моно, 50 мс = 800 сэмплов (`float`). Выход TTS — `SynthesizedAudio{std::vector<float> samples, int sample_rate, bool is_last}`, поток кусками; проигрывание считается самим графом по длине аудио (`tts_playback_timer` в `core/config.yaml`), отдельного подтверждения от плеера нет.
- **Платформенные ограничения audio_io:** в SDK нет Android-реализаций микрофона/динамика. `CreateMacosMicrophone` / `CreateMacosSpeaker` — macOS; `CreateArecordMicrophone` / `CreateAplaySpeaker` — только `#if defined(__linux__) && !defined(__ANDROID__)`; на Android остаётся stub `audio_io/stub/factory.cpp`, бросающий `NotSupported`. Захват/вывод звука приложение должно делать через Android `AudioRecord`/`AudioTrack` и передавать чанки в C++.
- **Preset `offline_assistant`:** модули `assistant_core audio_io common events features function_calling llm mcp mcp_http model personalization smart_home_ha spotter synthesis_text tts web web_transport_curl`; бэкенды `TFLITE_ENABLED=ON`, `ONNXRUNTIME_ENABLED=ON`, `USE_VITS_BACKEND=ON`, `LLAMA_CPP_ENABLED=ON`. Скрипт добавляет `web_transport_curl` → сборку curl + OpenSSL (для Android, `ANDROID_STL=c++_shared`).
- **Артефакты Android:** библиотеки SDK по умолчанию статические (`*_lib`, `*_module`), итоговый агрегат — INTERFACE-цель `giga_edge_runtime`. Для упаковки в APK предусмотрен `-DCOMPILE_SHARED_RUNTIME=ON` (`--giga-edge-args`): создаётся `libgiga_edge_runtime.so` (`giga_edge_runtime_shared`, `OUTPUT_NAME giga_edge_runtime`) со всеми статическими библиотеками через WHOLE_ARCHIVE, плюс установка заголовков/jsoncpp и CMake-пакета `giga_edge::giga_edge_runtime`. Также нужна `libc++_shared.so` из NDK.
- **Модели:** `GigaEdge-Models`: `core/`, `spotter/model/{config.yaml,hotword.tflite}`, `asr/model/{config.yaml,model.onnx,model.weights,vocab.txt}`, `eou/model/{config.yaml,eou.onnx}`, `offline_assistant/model/{config.yaml,config_*_stub.yaml}`, `tts/model/{config.yaml,models/*.onnx,text/ru/*}`; `GigaEdge-LLM`: `function_calling/model/{config.yaml,function_calling.gguf}`. Wake word — TFLite на признаках `features`/`feature_iterator`; ASR/EOU/TTS — ONNX Runtime; LLM — llama.cpp GGUF. В `core/config.yaml` слоты `spotter`, `offline_assistant`, `tts`; фичи `offline_assistant`, `assistant_debug_text`, `tts` включают реальные версии вместо stub; `tts` — optional part.
- **MCP/Home Assistant:** в `example/offline_assistant/main.cpp` подключение MCP обязательно (`GIGA_EDGE_HA_TOKEN`, `CreateCurlWebTransport`, `CreateHttpConnection`, `CreateMcpCapability`, `OnConnectionAdded("ha", ...)`, ожидание `GetServerIds()`). В нашем приложении до этапов 9–10 MCP не подключаем: этот блок не переносим, используем только локальные возможности графа.
- **JNI-план:** C++ фасад (нативный слой) поверх `giga_edge::RuntimeManager`/`Runtime`, владеющий моделью и подписками, с JNI-методами инициализации/загрузки модели/пуша аудио/активации/отмены/сброса и колбэками в Kotlin для `user_query_text`, `assistant_session`, `tts_audio`; Kotlin/Java владеет `AudioRecord` (16 кГц моно PCM16 → float, 800 сэмплов) и `AudioTrack` (частота из `SynthesizedAudio.sample_rate`). SDK встраивать либо через `add_subdirectory` с `PRESET=offline_assistant` и `CMAKE_PREFIX_PATH=build_android_arm64/install` (как `example/offline_assistant/CMakeLists.txt`), либо через установленный `libgiga_edge_runtime.so` + `find_package(giga_edge_runtime CONFIG REQUIRED)`; `System.loadLibrary("c++_shared")` и `System.loadLibrary("giga_edge_runtime")` (или собственной JNI-библиотеки, линкующейся с runtime). Перед загрузкой модели обязательно `giga_edge::EnsureNodesRegistered()`.

### Риски для этапа 2 (Windows-host → Android-target)

- `tools/dependencies/CMakeLists.txt` (ветка `if(BUILD_CURL AND NOT WIN32)` → `elseif(ANDROID)`): для OpenSSL определяется `NDK_HOST_TAG` только для host `Linux`/`Darwin`, иначе `FATAL_ERROR "Unsupported host OS for Android NDK build: ${CMAKE_HOST_SYSTEM_NAME}"` — на Windows-host сборка curl/OpenSSL по текущему скрипту упадёт без адаптации.
- Там же сборка OpenSSL вызывает `./Configure`, `make -j8`, `make install_sw` — в Git Bash на Windows нет `make` (нужен `make`/mingw32-make или иная адаптация).
- `tools/scripts/build_giga_edge.sh`: `HOST_PROTOC_EXE` получает суффикс `.exe` только при `TARGET_OS == windows_x64`; для `android_arm64` проверяется путь без `.exe`, поэтому `Protobuf_PROTOC_EXECUTABLE`/`protobuf_PROTOC_EXECUTABLE` могут не передаться (хотя `tools/dependencies/CMakeLists.txt` для host-инструментов использует `CMAKE_EXECUTABLE_SUFFIX`).
- Для `android_arm64` скрипт не передаёт `-G Ninja` явно (в отличие от `windows_x64`); нужен `CMAKE_GENERATOR=Ninja` (как в инструкции) и контроль наследования окружения `vcvars64`/Git Bash; NDK toolchain сбрасывает `CMAKE_C_FLAGS`/`CMAKE_CXX_FLAGS`, скрипт передаёт их явно.
- `example/offline_assistant/CMakeLists.txt` рассчитан на `build_macos_arm64` и `protoc` без `.exe`; для Android-проекта потребуются свои `CMAKE_PREFIX_PATH`, `CMAKE_TOOLCHAIN_FILE`, `ANDROID_ABI=arm64-v8a`, `ANDROID_PLATFORM=android-31`, `ANDROID_STL=c++_shared`, путь к NDK и host `protoc.exe`.
- Для TTS/сети на Android: curl/OpenSSL собираются статически; в `tools/dependencies/CMakeLists.txt` есть предупреждение об отсутствии CA bundle в кросс-сборке (`CURL_CA_FALLBACK`/`CURLOPT_CAINFO`/`SSL_CERT_FILE`/`SSL_CERT_DIR`) — учесть при HTTPS (этапы 9–10).

### Проверки

- `git -C giga-edge-sdk rev-parse HEAD` → `2b6ffad3c4f07be7a1447f267c1e12009698c6eb`; `git -C giga-edge-sdk status --short` → пусто.
- Сборка и изменения в `giga-edge-sdk` не выполнялись.

### Следующий шаг

- Этап 2: проверить кросс-сборку Windows → Android ARM64 (dry-run, затем реальная сборка по инструкции), зафиксировать логи в `logs/stage-02/` и при необходимости минимально адаптировать сборочные скрипты/зависимости.

## Этап 2 — Проверка кросс-сборки Windows → Android ARM64

- **Дата:** 2026-12-28
- **Статус:** выполнен ✅
- **Commit SDK:** `2b6ffad3c4f07be7a1447f267c1e12009698c6eb` (`2b6ffad`), SDK не изменялся
- **Окружение:** Git Bash запущен из `vcvars64.bat` (VS 2022 Build Tools 17.14.47), `cl.exe` 19.44.35230 в PATH; CMake 3.31.6-msvc6, Ninja 1.12.1, Android NDK 29.0.14206865 (r29), `CMAKE_GENERATOR=Ninja`
- **NDK:** `C:\Users\user\AppData\Local\Android\Sdk\ndk\29.0.14206865`, `build/cmake/android.toolchain.cmake` и `toolchains/llvm/prebuilt/windows-x86_64/bin/llvm-readelf.exe` на месте

### 2.1. Dry-run

Команда:

```bash
./tools/scripts/build_giga_edge.sh --target-os android_arm64 \
  --ndk-root "$ANDROID_NDK_HOME" --android-api 31 \
  --preset offline_assistant --skip-tests --dry-run
```

- Результат: `EXIT_CODE=0`.
- Вывод: `DRY-RUN target_os=android_arm64 build_type=Release`, preset `offline_assistant` с 18 модулями, `tflite=true tflite_xnnpack=false onnxruntime=true llama_cpp=true ncnn=false enhance=false curl=true common_deps=true`, `build_testing=false`.
- Важно: dry-run не компилирует код и не доказывает работоспособность toolchain; реальная компиляция проверена отдельным probe ниже.
- Лог: `logs/stage-02/dry-run.log`.

### 2.2. Изолированный Android CMake probe

Создан отдельный проект `android_probe` (`CMakeLists.txt` + `probe.cpp`) в `C:\dev\giga-edge-workspace` (корневой `CMakeLists.txt` SDK не использовался).

- Конфигурация: `cmake -S android_probe -B build_android_probe -G Ninja -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-31 -DANDROID_STL=c++_shared -DCMAKE_SYSTEM_NAME=Android` → `CONFIGURE_EXIT_CODE=0`.
- Компилятор: Clang 21.0.0 из NDK (`clang.exe` / `clang++.exe`).
- Сборка: `cmake --build build_android_probe` → `BUILD_EXIT_CODE=0`, создан `build_android_probe/libandroid_probe.so` (6432 байта).
- Проверка ELF: `llvm-readelf.exe -h build_android_probe/libandroid_probe.so` → `Class: ELF64`, `Type: DYN (Shared object file)`, `Machine: AArch64`, `READELF_EXIT_CODE=0`.
- Итог: **`PROBE_RESULT=PASSED`**.
- Лог: `logs/stage-02/probe.log`.

### 2.3. Диагностика окружения и замечания

- Лог проверки окружения: `logs/stage-02/env-check.log` (`env-check.sh`).
- В Git Bash пути NDK имеют POSIX-вид `/c/...`, но CMake/toolchain корректно получил Windows-путь `C:/Users/...`; конвертация MSYS сработала.
- `make` в окружении отсутствует (ожидаемо для Git Bash), `perl` есть в `/usr/bin/perl`.
- Подтверждённые риски для этапа 3 (пока не исправлялись, SDK не менялся):
  - в `tools/dependencies/CMakeLists.txt` ветка OpenSSL для Android поддерживает только host `Linux`/`Darwin` и падает с `FATAL_ERROR "Unsupported host OS for Android NDK build: ${CMAKE_HOST_SYSTEM_NAME}"` на Windows-host;
  - там же используются `./Configure`, `make -j8`, `make install_sw`;
  - `tools/scripts/build_giga_edge.sh` добавляет `.exe` к host `protoc` только для `TARGET_OS == windows_x64`, а для `android_arm64` проверяет путь без `.exe`.
- Вывод этапа 2: базовая цепочка Windows-host → Android-arm64 (Git Bash + MSVC environment + CMake + Ninja + NDK r29) работает; критерий этапа 2 выполнен. Тяжёлые зависимости SDK на этапе 2 не скачивались, SDK не собирался.

### Следующий шаг

- Этап 3: собрать SDK для `android_arm64` (`--target-os android_arm64 --ndk-root "$ANDROID_NDK_HOME" --android-api 31 --preset offline_assistant --skip-tests`), предварительно устранив минимальные Windows-host блокеры в сборочных скриптах/зависимостях и сохранив полные логи в `logs/stage-03/`.

## Этап 3 — Сборка SDK для Android arm64

- **Дата:** 2026-12-28
- **Статус:** выполнен ✅
- **Commit SDK:** базовый `2b6ffad3c4f07be7a1447f267c1e12009698c6eb` + локальный commit `9456bd9f7fb35a2f14b7dc959102c9a312856716` (`build: support Windows host for android_arm64 cross-build`), рабочее дерево SDK чистое; патч сохранён в `logs/stage-03/sdk-windows-host.patch`
- **Цель:** `android_arm64` (`arm64-v8a`), `ANDROID_PLATFORM=android-31`, `ANDROID_STL=c++_shared`, NDK r29 `29.0.14206865`, preset `offline_assistant`, Release, тесты OFF, APK не создавался
- **Хост:** Windows 11, Git Bash из `vcvars64.bat` (MSVC 19.44.35230), CMake 3.31.6-msvc6, Ninja 1.12.1, NDK r29

### 3.1. Подготовка Windows-host инструментов

- Для OpenSSL на Android (POSIX `Configure`/`Makefile`) установлены локальные Windows-инструменты:
  - GNU Make 4.4.1 (`ezwinports.make`, `C:\Users\user\AppData\Local\Microsoft\WinGet\Links\make.exe`), лог `logs/stage-03/install-make.log`;
  - Strawberry Perl 5.42.3.2 (`StrawberryPerl.StrawberryPerl`), лог `logs/stage-03/install-strawberry.log`.
- `perl.exe` Strawberry Perl имеет `$^O=MSWin32` и не подходит для `./Configure` OpenSSL под Unix-подобную цель (`This perl implementation doesn't produce Unix like paths`). Используется `/usr/bin/perl` из Git Bash (MSYS/Cygwin Perl 5.44.0).
- В Git Bash Perl не хватало pure-Perl модулей для OpenSSL `Configure`/Makefile. Локально собраны/скопированы `Locale::Maketext`, `Locale::Maketext::Simple`, `ExtUtils::MakeMaker`, `Pod::*`, `IPC::Cmd`, `Params::Check`, `Module::Load::Conditional`; проверка загрузки — `logs/stage-03/inspect-perl4.sh`. Модули установлены в `C:\Program Files\Git\usr\share\perl5\site_perl` (без `PERL5LIB`, так как MSYS искажает пути в переменных окружения при вызове native `make`).
- Пробная кросс-сборка OpenSSL 3.6.0 для Android в `logs/stage-03/openssl-probe*.{sh,log}` прошла: `libssl.a`/`libcrypto.a` собраны под `linux-aarch64`, установка `make install_sw` успешна.
- WSL2/Ubuntu/VM/Docker не использовались.

### 3.2. Ошибки и минимальные правки SDK

1. **Попытка 01** (`logs/stage-03/build-attempt-01.log`): зависимости скачались, но конфигурация упала на `CMake Error at CMakeLists.txt:239: Unsupported host OS for Android NDK build: Windows` — ветка OpenSSL для Android поддерживала только host `Linux`/`Darwin`.
2. **Локальный патч SDK** (commit `9456bd9`, 4 файла):
   - `tools/dependencies/CMakeLists.txt`:
     - добавлен NDK host tag `windows-x86_64`;
     - для Android на Windows-host OpenSSL конфигурируется/собирается/устанавливается через Git Bash + GNU Make (хелпер `tools/dependencies/openssl_android_windows_host.sh.in`, генерируется в build-дерево), с `CC/CXX/AR/RANLIB` из NDK;
     - host-инструменты `protoc`/`flatc` получают суффикс `.exe` по `CMAKE_HOST_WIN32` (а не по target OS);
     - установка `ONNXConfig.cmake` на Windows-host (включая Android-кросс-сборку) выполняется CMake-скриптом `patch_onnx_config.cmake`, а не `sed`.
   - `tools/dependencies/openssl_android_windows_host.sh.in`: POSIX-хелпер для Git Bash: `Configure linux-aarch64 --prefix=... --libdir=lib --openssldir=... no-shared no-tests no-unit-test no-engine no-module -D__ANDROID_API__=31`, `make -j8`, `make install_sw`; `SHELL=/usr/bin/bash`, PATH с NDK clang и GNU Make.
   - `tools/scripts/build_giga_edge.sh`:
     - определение Windows-host (`MINGW*`/`MSYS*`/`CYGWIN*`), нормализация путей через `cygpath -m` для `GIGA_EDGE_ROOT`, `BUILD_DIRECTORY_OVERRIDE`, `NDK_ROOT` на Android-цели;
     - `HOST_PROTOC_EXE` получает `.exe` на Windows-host независимо от `TARGET_OS`.
   - `.gitattributes`: `*.sh.in text eol=lf`, чтобы генерируемый хелпер не получил CRLF и запускался в Git Bash.
3. **Попытка 02** (`logs/stage-03/build-attempt-02.log`): все зависимости (включая OpenSSL, curl, TFLite, ONNX Runtime, llama.cpp) собраны; конфигурация `giga_edge` упала на `Could NOT find AudioFile`: в `CMAKE_FIND_ROOT_PATH` через `;` передавались POSIX-пути `/c/...`, которые CMake не находил. Исправлено нормализацией путей в `build_giga_edge.sh` (пункт выше).
4. **Попытка 03** (`logs/stage-03/build-attempt-03.log`, `build-attempt-03.sh`): конфигурация и сборка прошли успешно: **`EXIT_CODE=0`**, собраны все 346 целей `giga_edge` (18 модулей preset). `downloads` не удалялись.

### 3.3. Результат сборки

- Команда: `./tools/scripts/build_giga_edge.sh --target-os android_arm64 --ndk-root "$ANDROID_NDK_HOME" --android-api 31 --preset offline_assistant --skip-tests --jobs 4`.
- Каталог сборки: `C:\dev\giga-edge-workspace\giga-edge-sdk\build_android_arm64`.
- `find build_android_arm64 -type f \( -name '*.a' -o -name '*.so' \) | sort` → 365 файлов (`logs/stage-03/artifacts-all.txt`).
- Проверка `llvm-readelf.exe -h` каждого файла (`logs/stage-03/arch-check.txt`):
  - **360 файлов сборки — `AArch64`, `ELF64`**: 358 статических `.a` и 2 копии `libarchive.so` (`Type: DYN (Shared object file)`);
  - 5 файлов — dummy-архивы из исходников `downloads/tensorflow/tensorflow/lite/ios/testdata/.../input.a` (не артефакты сборки, ELF-заголовка нет);
  - Windows x64/иных архитектур среди собранных библиотек нет.
- Канонические артефакты (193 файла, ~1729.5 МБ, `logs/stage-03/manifest.md` и `manifest.csv`):
  - `install/lib` — 152 файла внешних зависимостей: 88 `libabsl_*`, 30 `libruy_*`, 10 `libonnxruntime_*`, 7 TFLite-семейства (`libtensorflow-lite`, `libfarmhash`, `libfft2d_*`, `libeight_bit_int_gemm`, `libcpuinfo`, `libflatbuffers`), 4 `llama.cpp` (`libllama`, `libggml`, `libggml-base`, `libggml-cpu`), 2 OpenSSL (`libssl`, `libcrypto`), 2 ONNX (`libonnx`, `libonnx_proto`), 2 protobuf (`libprotobuf`, `libprotobuf-lite`), по одному `libarchive.a`, `libarchive.so`, `libcurl.a`, `libjsoncpp.a`, `libkissfft.a`, `libre2.a`, `libyaml-cpp.a`;
  - `giga_edge/giga_edge` — 41 статическая библиотека SDK: 22 базовые `*_lib.a`, 18 модулей/contrib (`17 модулей preset + libasr_features.a`), 1 `libnodes_registration.a`.
- `libarchive.so`: `ELF64 DYN`, `SONAME libarchive.so`, `NEEDED` только системные Android-библиотеки (`libz`, `libm`, `libdl`, `libc`).
- `libgiga_edge_runtime.so` в этом прогоне **не собирался**: в команде этапа 3 `COMPILE_SHARED_RUNTIME=OFF` (опция включается отдельно через `--giga-edge-args -DCOMPILE_SHARED_RUNTIME=ON` на этапе сборки runtime/JNI). Все `.a` предназначены для статической линковки в runtime; в APK потребуются `libgiga_edge_runtime.so`, JNI-обёртка, `libc++_shared.so` из NDK и `libarchive.so` (если runtime линкуется с ней). Заголовочные `eigen` и `AudioFile` — header-only, в manifest `.a/.so` не входят.
- Полный manifest по каждому файлу (путь, тип, архитектура, размер, группа, назначение, включать ли в APK): `logs/stage-03/manifest.md`, `logs/stage-03/manifest.csv` (генератор `logs/stage-03/make-manifest.ps1`).
- Доказательства: `logs/stage-03/sdk-commit.txt`, `sdk-windows-host.patch`, `artifacts-all.txt`, `arch-check.txt`, `manifest.{md,csv}`, `build-attempt-01..03.log`.

### Критерий завершения этапа 3

- SDK собран для `android_arm64` (`EXIT_CODE=0`), найденные библиотеки перечислены в manifest, архитектура `AArch64` подтверждена через `llvm-readelf` для всех 360 файлов сборки. APK не создавался. **Критерий выполнен.**

### Следующий шаг

- Этап 4: создать минимальный каркас Android-приложения (без Giga Edge и сети), установить и запустить на POCO M4 Pro 4G; предварительно подтвердить RSA-отпечаток на телефоне (сейчас `adb devices` показывает `unauthorized`).

## Этап 4 — Каркас Android-приложения и установка на POCO

- **Дата:** 2026-12-28
- **Статус:** выполнен ✅
- **Проект:** `C:\dev\giga-edge-workspace\GigaEdgeAndroid`
- **Устройство:** POCO M4 Pro 4G `2201117PG` (codename `fleur`), серийник скрыт, Android 13 / API 33, `arm64-v8a`, HyperOS/MIUI `OS1.0 V816.0.8.0.TKERUXM`, `adb` статус `device`

### 4.1. Проект и ограничения этапа

- Kotlin 2.0.21, Android Gradle Plugin 8.7.3, Gradle wrapper 8.10.2 (`gradle-8.10.2-bin.zip`), JDK 17 (Temurin 17.0.21.1+2).
- `compileSdk = 34`, `targetSdk = 34` (актуальная установленная платформа `android-34`), `minSdk = 31`, `abiFilters = ["arm64-v8a"]`.
- Структура: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradlew`/`gradlew.bat`/`gradle/wrapper/`, `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `MainActivity.kt`, `res/layout/activity_main.xml`, `res/values/{strings,colors,themes}.xml`, `res/drawable/*`, `README.md`.
- `MainActivity` — `android.app.Activity` без AndroidX; состояние `ShellState` (`IDLE`, `RUNNING`, `ERROR`) хранится в `onSaveInstanceState` и восстанавливается в `onCreate`; `render()` обновляет текст/цвет индикатора и доступность кнопок.
- Start переводит в `Running`, Stop — в `Idle`; `Error` — аварийное состояние каркаса при неожиданном сбое/повреждённом сохранённом состоянии. Фиктивных кнопок голосового ассистента нет.
- Намеренно отсутствуют: JNI/нативный код, микрофон/динамик, аудиоразрешения, сеть, Home Assistant, MCP, AndroidX/Compose, сторонние зависимости. В APK нет `lib/` и нет `uses-permission`.
- `README.md` содержит команды сборки, установки, запуска и ручной проверки на POCO.

### 4.2. Сборка APK

- Команда: `cd C:\dev\giga-edge-workspace\GigaEdgeAndroid; .\gradlew.bat --offline assembleDebug --console=plain` (лог `logs/stage-04/build-attempt-01.log`).
- Результат: **`BUILD SUCCESSFUL in 30s`**, 33 задачи, `EXIT_CODE=0`.
- Замечание: AGP 8.7.3 выводит предупреждение о SDK XML version 4 от более новых установленных SDK tools; на сборку не влияет.
- APK: `C:\dev\giga-edge-workspace\GigaEdgeAndroid\app\build\outputs\apk\debug\app-debug.apk`, размер **2 359 051 байт**, SHA-256 `6A7A85B3207E0A382FF21A25696BB222DCDCBC388CC2B1B6FA387B697AB48EB2` (`logs/stage-04/apk-info.txt`).
- `aapt2 dump badging`: `package name='com.gigaedge.android'`, `versionCode=1`, `versionName=0.1.0`, `minSdk=31`, `targetSdk=34`, `compileSdk=34`, label `Giga Edge`, launchable activity `com.gigaedge.android.MainActivity`.

### 4.3. Установка на POCO (MIUI/HyperOS)

- Первые попытки `adb install -r` (`install.log`, `install-attempt-02.log`) и `pm install` (`pm-install-attempt.log`) падали с `INSTALL_FAILED_USER_RESTRICTED: Install canceled by user`: экран POCO был выключен/заблокирован, а на MIUI/HyperOS не была включена «Установка через USB» (Install via USB).
- После разблокировки телефона и включения «Установка через USB» установка прошла: `Performing Streamed Install` → `Success`, `EXIT_CODE=0` (`logs/stage-04/install-attempt-03.log`).
- Дополнительно на телефоне для тестов включены «Не выключать экран» (Stay awake; `stay_on_while_plugged_in=7`, изначально было `0`) и, по словам пользователя, «Отладка по USB (Настройки безопасности)». Ввод касаний через `adb shell input` при этом всё равно запрещён MIUI (`SecurityException: INJECT_EVENTS`), а `settings put system` — `WRITE_SETTINGS`; Start/Stop нажимались пользователем вручную, поворот выполнялся через `wm user-rotation`.
- Настройка «Не выключать экран» оставлена включённой на время тестов этапа 5; при желании её можно выключить в «Для разработчиков».

### 4.4. Проверка на устройстве

- **Запуск:** `adb shell am start -W -n com.gigaedge.android/.MainActivity` → `Status: ok`, `LaunchState: COLD`, `TotalTime: 489` мс, PID 11258 (`launch-attempt-01.log`). После `am force-stop` повторный холодный запуск → `Status: ok`, `LaunchState: COLD`, `TotalTime: 402` мс, PID 12590 (`launch-attempt-03-cold.log`). `topResumedActivity = com.gigaedge.android/.MainActivity`.
- **Отсутствие падений:** в `final-logcat.txt` и остальных логах нет `FATAL EXCEPTION`/`AndroidRuntime` crash; приложение остаётся на переднем плане.
- **Start:** пользователь нажал Start на телефоне → индикатор `Running`, зелёная точка, Start неактивна, Stop активна (`screen-08-running-portrait.png`).
- **Stop:** пользователь нажал Stop → индикатор `Idle`, Start активна, Stop неактивна (`screen-11-idle-after-stop.png`).
- **Поворот/пересоздание Activity:** `wm user-rotation lock 1` (ландшафт) → в логе `finishDrawing of relaunch: Window{... MainActivity}` (Activity пересоздана, PID 11258 сохранён) → состояние `Running` сохранилось (`screen-09-running-landscape.png`); `wm user-rotation lock 0` (портрет) → снова `finishDrawing of relaunch` → `Running` сохранилось (`screen-10-running-portrait-after-rotation.png`). Исходный режим `lock 0` восстановлен.
- **Холодный старт после Stop:** приложение снова открылось в `Idle` (`screen-12-cold-relaunch-idle.png`).
- **Доказательства:** `logs/stage-04/verify-summary.md`, `device-check.txt`, `apk-info.txt`, `build-attempt-01.log`, `install-attempt-03.log`, `launch-attempt-01.log`, `launch-attempt-03-cold.log`, `final-logcat.txt`, `rotate-running-logcat.txt`, `rotate-back-logcat.txt`, скриншоты `screen-05`…`screen-12`.

### Критерий завершения этапа 4

- Debug APK собран, установлен на POCO через adb, приложение запускается, не падает, Start/Stop меняют состояние, поворот/пересоздание Activity сохраняет состояние. **Критерий выполнен.**

### Следующий шаг

- Этап 5: проверить микрофон и динамик Android без Giga Edge — `AudioRecord` (mono PCM16, предпочтительно 16 kHz, проверка `STATE_INITIALIZED` и кодов `read()`), запрос `RECORD_AUDIO` во время работы, отображение уровня/длительности без сохранения на диск, `AudioTrack` с тестовым тоном, ручное тестирование на POCO.

## Этап 5 — Проверка микрофона и динамика Android без Giga Edge

- **Дата:** 2026-12-28
- **Статус:** выполнен ✅
- **Проект:** `C:\dev\giga-edge-workspace\GigaEdgeAndroid`
- **Устройство:** POCO M4 Pro 4G `2201117PG` (codename `fleur`), серийник скрыт, Android 13 / API 33, `arm64-v8a`, HyperOS/MIUI `OS1.0 V816.0.8.0.TKERUXM`, `adb` статус `device`

### 5.1. Реализация

- Добавлен `AudioProbeController.kt`: запись и воспроизведение только по нажатию пользователя, без Giga Edge, JNI и сети.
- `RECORD_AUDIO` запрашивается во время работы: сначала пояснительный диалог, затем системный запрос. Если разрешение отключено навсегда, приложение предлагает открыть настройки приложения. До получения разрешения запись не начинается.
- `AudioRecord`: mono PCM16, предпочтительный sample rate 16 kHz; резервные частоты 48/44.1/22.05/8 kHz. Проверяются `AudioRecord.getMinBufferSize()`, `STATE_INITIALIZED` и отрицательные коды `read()`; буфер около 100 мс. Аудио не сохраняется на диск: в памяти считаются RMS, пик, уровень 0–100 по dBFS и длительность.
- `AudioTrack`: тестовый синус 440 Гц длительностью 600 мс, предпочтительно 24 kHz (резерв 48/44.1 kHz), режим `MODE_STREAM`; проверяются `write()`/`WRITE_BLOCKING`, `getPlayState()` и `getPlaybackHeadPosition()`, по завершении дорожка останавливается и освобождается.
- Запись и тон останавливаются по кнопкам, в `onStop()` (уход в фон/поворот) и при `onDestroy()`; фоновой записи нет.
- В `AndroidManifest.xml` добавлено только `android.permission.RECORD_AUDIO`. В APK по-прежнему нет `lib/`, нативного кода, сетевых разрешений и сторонних зависимостей.
- UI: блок «Проверка аудио (без Giga Edge)» с индикатором уровня, RMS/пиком, длительностью и отдельными кнопками `Start/Stop Recording` и `Play Test Tone`.
- `README.md` обновлён: сборка, установка, ручная проверка микрофона/динамика, проверка освобождения ресурсов и команды logcat.

### 5.2. Сборка APK

- Первая попытка (`logs/stage-05/build-attempt-01.log`) упала на компиляции Kotlin: `Unresolved reference 'playbackState'` — в публичном SDK используется `getPlayState()`, а не скрытый `getPlaybackState()`. Дополнительно воспроизведение переведено на `MODE_STREAM`, чтобы надёжно определять завершение по `getPlaybackHeadPosition()`.
- Итоговая команда: `.\gradlew.bat --offline assembleDebug --console=plain` (лог `logs/stage-05/build-attempt-02.log`).
- Результат: **`BUILD SUCCESSFUL in 4s`**, 33 задачи, `BUILD_EXIT=0`.
- APK: `C:\dev\giga-edge-workspace\GigaEdgeAndroid\app\build\outputs\apk\debug\app-debug.apk`, размер **2 413 688 байт**, SHA-256 `7008EECB1D62C6AC28CFD5E8A7A14F88CD045A9AC7D9AD50364A39AECE1F73E0` (`logs/stage-05/apk-info.txt`).
- `aapt2 dump badging`: `com.gigaedge.android`, versionCode 1 / versionName 0.1.0, minSdk 31, targetSdk 34, compileSdk 34, label `Giga Edge`, launchable activity `com.gigaedge.android.MainActivity`; единственное разрешение — `android.permission.RECORD_AUDIO`; `native-code` отсутствует.

### 5.3. Установка и запуск

- `adb install -r` → `Performing Streamed Install` → `Success`, `INSTALL_EXIT=0` (`logs/stage-05/install-attempt-01.log`).
- Холодный запуск: `am start -W -n com.gigaedge.android/.MainActivity` → `Status: ok`, `LaunchState: COLD`, `TotalTime: 624` мс (`logs/stage-05/launch-attempt-01.log`); приложение на переднем плане, PID 13048.
- Начальный экран: `screen-01-initial.png`; падений в logcat нет.

### 5.4. Проверка на POCO

- **Разрешение и запись:** пользователь нажал `Start Recording` → пояснительный диалог → «Продолжить» → системное разрешение выдано (`RECORD_AUDIO: granted=true, flags=[ USER_SET]`). Запись стартовала: `AudioRecord started: actualRate=16000 Hz, channels=mono, encoding=PCM16, bufferBytes=3200, minBufferBytes=1280, fallback=false` (`screen-02-recording.png`). На экране `Запись: 16000 Гц, mono, PCM16`; при речи уровень менялся (например, 35/100, RMS 375, пик 867), длительность росла (`screen-07-recording-before-rotation.png`).
- **Остановка записи:** пользователь нажал `Stop Recording`; UI показал `Запись остановлена`, кнопка снова `Start Recording`, `Play Test Tone` доступна (`screen-03-recording-stopped.png`). В логе `AudioRecord released (wasRecording=true)`; зелёный индикатор микрофона в статус-баре исчез.
- **Тестовый тон:** пользователь нажал `Play Test Tone` и подтвердил, что звук слышен. В логе `AudioTrack started: rate=24000 Hz, channels=mono, encoding=PCM16, durationMs=600, frequencyHz=440.0, bufferBytes=4800`, затем `AudioTrack released (rate=24000)`; UI показал `Тестовый тон воспроизведён (24000 Гц)` (`screen-04-tone-completed.png`). Несколько повторных нажатий также завершились без ошибок.
- **Фон:** при активной записи приложение переведено на рабочий стол через `am start -a android.intent.action.MAIN -c android.intent.category.HOME`; `AudioRecord released (wasRecording=true)`, запись не продолжилась в фоне. После возврата UI показывает `Запись остановлена` (`screen-05-recording-before-background.png`, `screen-06-after-background.png`).
- **Поворот/пересоздание Activity:** при активной записи выполнены `wm user-rotation lock 1` → `lock 0`. Запись остановлена и освобождена (`AudioRecord released (wasRecording=true)`), Activity пересоздана без падений; после поворота UI снова в исходном состоянии `Микрофон: не записывается`, `0/100`, `0.0 с` (`screen-08-landscape-after-rotation.png`, `screen-09-portrait-after-rotation.png`). Исходный режим `lock 0` восстановлен.
- **Ресурсы:** `dumpsys audio` показывает только события `rec start`/`rec stop`/`rec update` и `rec stop` последним; активной записи нет. `dumpsys media.audio_flinger` не показывает активных дорожек. Сводка: `logs/stage-05/audio-state-after-tests.txt`.
- **Падения:** `FATAL EXCEPTION`/`AndroidRuntime` crash в логах этапа нет.
- **Восстановление телефона:** для тестов была включена настройка «Не выключать экран» (`stay_on_while_plugged_in=7`); после проверок пользователь выключил её, текущее значение `0`. Поворот возвращён в `lock 0`.
- **Доказательства:** `logs/stage-05/verify-summary.md`, `device-check.txt`, `apk-info.txt`, `audio-state-after-tests.txt`, `build-attempt-01.log` (ошибка), `build-attempt-02.log` (успех), `install-attempt-01.log`, `launch-attempt-01.log`, `recording-logcat.txt`, `recording-stopped-logcat.txt`, `tone-logcat.txt`, `background-stop-logcat.txt`, `rotation-landscape-logcat.txt`, `rotation-portrait-logcat.txt`, скриншоты `screen-01`…`screen-09`.

### Критерий завершения этапа 5

- Запись с микрофона определяется (16 kHz, mono, PCM16), уровень и длительность отображаются, тестовый звук 440 Гц слышен, аудиоресурсы освобождаются при остановке, уходе в фон и повороте, зависаний и утечек не обнаружено. **Критерий выполнен.**

### Следующий шаг

- Этап 6: скачать модели Giga Edge и подключить собранный SDK через Android NDK/CMake и JNI — загрузка `GigaEdge-Models`, wake word «Гига Ёж», ASR, TTS и воспроизведение TTS через `AudioTrack`, пока без Home Assistant/MCP и без сети.

## Этап 6 — Локальный Giga Edge через JNI: wake word, ASR, TTS

- **Дата:** 2026-12-28
- **Статус:** выполнен ✅
- **Проект:** `C:\dev\giga-edge-workspace\GigaEdgeAndroid`
- **Устройство:** POCO M4 Pro 4G `2201117PG` (codename `fleur`), серийник скрыт, Android 13 / API 33, `arm64-v8a`, HyperOS `OS1.0.8.0.TKERUXM`, `adb` статус `device`

### 6.1. Модель GigaEdge-Models

- Скачано `ai-sage/GigaEdge-Models` в `giga-edge-sdk/example/offline_assistant/model`: 153 файла, 541 775 610 байт (включая `.cache` скачивания).
- Используемые части (без `.cache`): 76 файлов, 541 752 167 байт — `core`, `spotter`, `offline_assistant`, `asr`, `eou`, `tts`.
- На устройство скопировано в app-private storage `/sdcard/Android/data/com.gigaedge.android/files/model` — 517 МиБ, 76 файлов (`logs/stage-06/model-push.log`).
- Модель в APK не входит. В `core` дополнительно положен `config.stage6.yaml` — демо-конфиг ядра без `model_environments.mcp` (иначе граф создаёт окружение `type=mcp`, которое на этапе 6 запрещено). Исходник: `GigaEdgeAndroid/model-overrides/core/config.stage6.yaml`.
- `meta.json` модели перечисляет отсутствующую часть `function_calling` как обязательную, поэтому `ReadModelLayout` использовать нельзя: части загружаются по одной.

### 6.2. Сборка SDK shared runtime

- Добавлен локальный пресет `giga-edge-sdk/cmake/presets/stage6.cmake`: модули `assistant_core common events features model personalization spotter synthesis_text tts`; `TFLITE_ENABLED=ON`, `ONNXRUNTIME_ENABLED=ON`, `USE_VITS_BACKEND=ON`, `LLAMA_CPP_ENABLED=OFF` (без `llm`, `function_calling`, `mcp`, `mcp_http`, `web`, `web_transport_curl`).
- Собрано `./tools/scripts/build_giga_edge.sh --target-os android_arm64 --ndk-root "$ANDROID_NDK_HOME" --android-api 31 --preset stage6 --skip-tests --giga-edge-args -DCOMPILE_SHARED_RUNTIME=ON` (лог `logs/stage-06/build-shared-runtime.log`).
- `cmake --install build_android_arm64/giga_edge --prefix build_android_arm64/install` → заголовки, jsoncpp, CMake-пакет `giga_edge_runtime`, `libgiga_edge_runtime.so`.
- Установленная библиотека stripped: **33 284 464 байт**; `DT_NEEDED`: `libm`, `libdl`, `liblog`, `libz`, `libc++_shared`, `libc`.
- `libarchive.so`, curl/OpenSSL, llama.cpp и MCP-модули в runtime не входят.

### 6.3. Реализация JNI и Android-аудио

- `app/src/main/cpp/native_engine.cpp`:
  - `EnsureNodesRegistered()`, затем ручная загрузка `RuntimePart` для `core`, `spotter`, `offline_assistant`, `asr`, `eou`, `tts`; фичи `{"offline_assistant", "tts"}`;
  - `RuntimeManager` → `InitialUpdateState()` → `Runtime`; проверка, что входы ядра ровно `audio`, `debug_text`, `manual_activation`, `cancel_session`, `dialogue_reset`;
  - подписки `user_query_text` (строка распознавания), `assistant_session` (старт сессии/ответ), `tts_audio` (`SynthesizedAudio` → PCM16);
  - `nativePushAudio` конвертирует PCM16 → float, добивает/обрезает тик до 800 сэмплов и пушит все 5 входов с одним `external_data`; пуши выполняются только из mic-потока Kotlin;
  - события и TTS-чанки складываются в потокобезопасные очереди; Kotlin забирает их методами `nativePollEvent`/`nativePollTtsAudio` (никаких JNI-callback из native worker thread);
  - `nativeStop`/`nativeDestroy` останавливают очереди, освобождают `Runtime`/`RuntimeManager`; деструктор `Engine` также вызывает `Destroy()`.
  - `ReadPart` из `giga_edge::model_layout` не экспортируется shared runtime, поэтому чтение одной части (`meta.json` + `model/` или `model.tar`) реализовано локально с jsoncpp; используется `Utf8Path`.
- `NativeEngine.kt` — `System.loadLibrary("gigaedge_jni")` и external-методы.
- `NativeRuntimeController.kt`:
  - `AudioRecord` 16 кГц, моно, PCM16, 800 сэмплов (50 мс), `READ_BLOCKING`; отрицательные коды `read()` — ошибка;
  - `AudioTrack` 24 кГц (частота из `nativeGetTtsSampleRate`), моно, PCM16, `MODE_STREAM`, `write(..., WRITE_BLOCKING)`; дорожка освобождается после паузы;
  - Stop: `nativeStop` → join mic/tts/event-потоков → release `AudioRecord`/`AudioTrack` → `nativeDestroy`; при уходе с экрана `MainActivity.onStop()` движок останавливается.
- UI: Start/Stop управляют native runtime; карточки «Модель», «Wake word», «Распознанная речь», «Ответ ассистента», «Синтез речи»; уровень микрофона. Диагностика этапа 5 (запись/тон) заблокирована, пока движок активен.
- `app/build.gradle.kts`: NDK r29, CMake 3.22.1, `ANDROID_STL=c++_shared`, `find_package(giga_edge_runtime CONFIG REQUIRED)`; задача `syncGigaEdgeRuntime` копирует stripped `libgiga_edge_runtime.so` в `jniLibs`; `libc++_shared.so` и `libgigaedge_jni.so` упаковываются AGP.
- Разрешения: только `RECORD_AUDIO`; `INTERNET` и других сетевых разрешений нет. Home Assistant, MCP, HTTP, LLM отсутствуют.

### 6.4. Сборка APK

- Команда: `.\gradlew.bat :app:assembleDebug` (лог `logs/stage-06/gradle-build.log`).
- Первая попытка упала на линковке: `undefined symbol: giga_edge::ReadPart(...)` — `model_layout` не входит в shared runtime. Ошибка устранена локальной реализацией чтения части в JNI.
- Итог: **`BUILD SUCCESSFUL`**, `EXIT_CODE=0`.
- APK: размер **37 712 057 байт**, SHA-256 `29FF9EDA513C63FE2F0C8FAF539BF901D9D4086987BFFA4589059DDEA8796295`, versionCode 2 / versionName 0.2.0, `native-code: arm64-v8a`.
- В APK: `libgiga_edge_runtime.so` (33 284 464), `libc++_shared.so` (1 374 336), `libgigaedge_jni.so` (529 184).
- `aapt2 dump badging`: только `android.permission.RECORD_AUDIO`; сетевых разрешений нет.
- `logs/stage-06/apk-info.txt`, `device-check.txt`.

### 6.5. Установка и проверка на POCO

- `adb install -r` → `Performing Streamed Install` → `Success`.
- Модель выгружена в `files/model` (`adb push`), `config.stage6.yaml` — в `core/`.
- Запуск: `am start -n com.gigaedge.android/.MainActivity`; Start/Stop и фразы произносились пользователем вручную (MIUI блокирует `adb shell input`).
- **Загрузка модели:** при Start — `part spotter/offline_assistant/asr/eou/tts registered`, `version is inactive: function_calling`, `model is ready: parts registered, tts=1`, `engine started`; около 6 с.
- **Wake word и ASR:** пользователь сказал «Гига Ёж» и «что ты умеешь?»; UI показал `Услышано слово активации`, распознанный текст `«что ты умеешь?»` (снято `uiautomator dump`).
- **TTS:** `AudioTrack started: 24000 Hz, mono, PCM16`, затем `AudioTrack released`; ответ слышен из динамика. Ответ — fallback-текст графа (без LLM).
- **Stop/destroy:** `engine stopped` → `AudioRecord released` → `engine stopped`; UI `Ожидает запуска`, `Модель: не загружена`, уровень `0/100`. Повторные Start/Stop выполнены дважды без сбоев.
- **Падения:** `FATAL EXCEPTION`/`Fatal signal`/tombstone в logcat нет.
- **Аудио после тестов:** `dumpsys audio` — запись остановлена, активных дорожек нет (`audio-state-after-tests.txt`).
- **Доказательства:** `logs/stage-06/verify-summary.md`, `apk-info.txt`, `device-check.txt`, `audio-state-after-tests.txt`, `build-shared-runtime.sh/.log`, `model-push.log`, `gradle-build.log`, `logcat-run-01.log`, `logcat-run-02.log`, `ui-after-run.xml`, `ui-after-run-final.xml`, `ui-after-run-final-ids.txt`.

### Критерий завершения этапа 6

- На телефоне локально загружается voice-модель, срабатывает wake word «Гига Ёж», речь распознаётся и TTS воспроизводится через `AudioTrack`; stop/destroy освобождают аудиоресурсы и runtime; сеть, Home Assistant, MCP и LLM не используются. **Критерий выполнен.**

## Этап 7 — Локальная LLM для ответов без MCP и tool calls

- **Дата:** 2026-12-29
- **Статус:** выполнен ✅
- **Проект:** `C:\dev\giga-edge-workspace\GigaEdgeAndroid`
- **Устройство:** POCO M4 Pro 4G `2201117PG` (codename `fleur`), серийник скрыт, Android 13 / API 33, `arm64-v8a`, HyperOS `OS1.0.8.0.TKERUXM`
- **Сеть:** режим полёта включён (`airplane_mode_on=1`, `wifi_on=3`, `bluetooth_on=2`, `Active default network: none`)

### 7.1. Исследование модели и ответы на 4 вопроса

Материалы `ai-sage/GigaEdge-LLM` сохранены в `logs/stage-07/hf/`: `README.md`, `chat_template.jinja`, `config.json`, `generation_config.json`, `special_tokens_map.json`, `tokenizer_config.json`, `function_calling/meta.json`, `function_calling/model/config.yaml`, `function_calling/model/function_calling.gguf` (90 568 288 байт, LFS SHA-256 `e2b6ee35d856ef5f2f53a1497895e09e95c6b0c3b7ae3e98b05b9c61eaf0bc28`, full-Q4_0).

1. **Какой prompt/chat template используется моделью?**
   - Модель: 129.3M AR + 4 MTP-головы, Qwen3-стиль, 18 слоёв (15 SWA с окном 128 + 3 full), vocab 8 448, контекст 4 096; GGUF требует пропатченного llama.cpp (послойный Qwen3 SWA, урезанный `gpt-4o` pre-tokenizer, fused MTP speculative decoding) — он уже собран в Android-зависимостях SDK.
   - `chat_template.jinja`: BOS; если первое сообщение не `system`, добавляется пустой `system<|role_sep|>\n<|message_sep|>\n\n`; каждое сообщение рендерится как `<role><|role_sep|>\n<content><|message_sep|>\n\n`; роли `system`, `user`, `assistant` (и `model`), `function results` для tool-ответов; промпт генерации `assistant<|role_sep|>\n`; сцена (если есть) ставится в начало первого `user`-сообщения перед `<sep>`.
   - Без сцены шаблон даёт `system<|role_sep|>\n<|message_sep|>\n\nuser<|role_sep|>\n<text><|message_sep|>\n\nassistant<|role_sep|>\n`; именно это рендерит `llm_generate` с `render_empty_system: true`, `scene_in_user: true` и `stop_sequence: "<|message_sep|>\n\n"`.

2. **Может ли user text дать plain text response без scene/tools?**
   - Да, на практике. Модель обучена как function-calling для умного дома (README прямо ограничивает область: музыка, таймеры, дата/время исключены и отклоняются), но шаблон принимает обычное `user`-сообщение.
   - На POCO в режиме полёта с графом этапа 7 (без сцены, инструментов и MCP/HA) **7 из 7 произнесённых фраз** дали непустой текстовый ответ модели: `session reply: source=ASSISTANT reason='' text_bytes=...` (11–101 байт), каждый ответ озвучен TTS.
   - Зафиксированный пример (UI `ui-run-01-texts.txt`): распознано «включи свет в спальне.», ответ «У вас нет света в спальне среди подключённых устройств.».
   - Ограничение: это не универсальный ассистент; фразы вне домена могут быть отклонены или получат короткий ограниченный текст. Echo-заглушки нет: `source=ASSISTANT` — ответ локальной GGUF-модели; при ошибке/tool call срабатывает fallback-текст сессии.

3. **Какие SDK nodes/configs нужны для локального dialogue?**
   - Модули: `llm` (llama.cpp, `llm_generate`) и `function_calling` (только `compact_tool_call_parser`/`compact_tool_result`) + модули этапа 6; `LLAMA_CPP_ENABLED=ON`; без `mcp`, `mcp_http`, `smart_home_ha`, `web`, `web_transport_curl`.
   - Граф `GigaEdgeAndroid/model-overrides/function_calling/model/config.local_dialogue.yaml`:
     `user_query_from_text` (`text` → `user_query`) → `dialogue_request_builder` (входы `user_query`, `dialogue_history`, `dialogue_reset`, `follow_up`; `system_prompt: ""`, `include_scene: false`, `include_history: true`; без `scene_snapshot`/`tool_specs`/`tool_result`) → `llm_generate` (`function_calling.gguf`, `n_ctx: 3072`, `n_batch: 128`, `n_threads: 3`, `n_threads_batch: 3`, `flash_attn: true`, `use_mmap: false`, `swa_full: true`, `mtp_draft_max: 3`, `temp: 0.0`, `top_p: 1.0`, `max_new_tokens: 256`, `prefill_chunk_tokens: 128`; `inference_strategy: wait_till_inferring` + `model_environments.llm_pool` `thread_pool` 1 поток; `tool_call_parser: compact_tool_call_v1` с `function_specs` на 4 компактных вызова) → `stream_to_assistant_result` → `tool_loop_guard` (`max_tool_rounds: 0`, `parallel_tool_calls: false`) → `dialogue_state_update` (`max_turns: 4`, `trim_to_turns: 2`, `drop_truncated_reply: true`) → `assistant_result_relay` (`assistant_result`).
   - Контракт субмодели сохранён: входы `text`, `dialogue_reset`, `cancel`, `follow_up`, `speech_synthesized`, `gender`, `pronoun`; выход `assistant_result`. `offline_assistant` запрашивает версию `function_calling` для фичи `offline_assistant` (recursive), поэтому новых фич клиента не нужно.
   - `native_engine.cpp` при загрузке части `function_calling` подменяет версию `function_calling` на `config.local_dialogue.yaml`; upstream `config.yaml` (граф HA/MCP) не загружается. Любой распознанный tool call `tool_loop_guard` превращает в `ERROR` с очищенными `tool_calls`/`text`; исполнителя нет, команда не выполняется, `assistant_session` говорит fallback-текст.

4. **Возможен ли локальный in-memory mock tool catalog без сети?**
   - Технически да, на уровне графа SDK: `dialogue_request_builder` принимает `scene_snapshot` и `tool_specs` как обычные данные, а `tool_result` может подать локальный узел; сеть для этого не нужна. Но готового mock-исполнителя в SDK нет: модуль `function_calling` даёт только парсер/конвертер, а upstream-граф завязан на `mcp_*`/`ha_*` и окружение `mcp`.
   - Решение этапа 7: mock-каталог **не реализован** и не подключался (только парсер + защитный `tool_loop_guard`). Для реального управления устройствами он всё равно непригоден — это был бы только тестовый режим.

### 7.2. Сборка SDK shared runtime и APK

- Добавлен пресет `giga-edge-sdk/cmake/presets/stage7.cmake`: модули `assistant_core common events features function_calling llm model personalization spotter synthesis_text tts`; `TFLITE_ENABLED=ON`, `ONNXRUNTIME_ENABLED=ON`, `USE_VITS_BACKEND=ON`, `LLAMA_CPP_ENABLED=ON`; `mcp`, `mcp_http`, `smart_home_ha`, `web`, `web_transport_curl` не собираются (stub).
- Сборка: `./tools/scripts/build_giga_edge.sh --target-os android_arm64 --ndk-root "$ANDROID_NDK_HOME" --android-api 31 --preset stage7 --skip-tests --jobs 4 --build-giga-edge-only --giga-edge-args "-DCOMPILE_SHARED_RUNTIME=ON -DGIGA_EDGE_STRIP_NODE_DOCS=ON"` (`logs/stage-07/build-shared-runtime.sh/.log`), `llvm-strip --strip-unneeded` → `install/lib/libgiga_edge_runtime.so`.
- Runtime stripped: **38 572 720 байт**, SHA-256 `97D981AD57780415417802451490806CC70832B04949F1030CA6BB6FEC04BFC5`; `DT_NEEDED`: `libm`, `libdl`, `liblog`, `libz`, `libc++_shared`, `libc` (сетевых библиотек нет).
- `native_engine.cpp`: добавлена часть `function_calling` (обязательна; при отсутствии — ошибка с подсказкой), override-конфиг, логи `session started`/`session reply` (только источник, причина и длина текста — без текста ответа), лог `model is ready: ... function_calling=1 (local dialogue, no MCP, no tools)`.
- `strings.xml`: подзаголовок обновлён под локальную LLM без инструментов; `build.gradle.kts`: versionCode 3 / versionName 0.3.0.
- APK: **42 947 057 байт**, SHA-256 `5A596A34BDED06A98D65FD2E5547B5BBC795DD774376383EE7BCEAD466194974`, versionCode 3 / 0.3.0, `native-code: arm64-v8a`; библиотеки: `libgiga_edge_runtime.so` (38 572 720), `libc++_shared.so` (1 374 336), `libgigaedge_jni.so` (538 672); разрешения: только `RECORD_AUDIO` (`logs/stage-07/apk-info.txt`, `runtime-info.txt`).
- Модель `ai-sage/GigaEdge-LLM/function_calling` выгружена в `files/model/function_calling` (86 МиБ, 4 файла: `meta.json`, `model/config.yaml`, `model/config.local_dialogue.yaml`, `model/function_calling.gguf`); всего на устройстве 604 МиБ, 80 файлов (`logs/stage-07/model-push.log`, `device-check.txt`).

### 7.3. Проверка на POCO (режим полёта)

- Режим полёта включён: `airplane_mode_on=1`, `Active default network: none`.
- Загрузка модели с LLM: ~6.5 с; `part function_calling registered (Stage 7 local dialogue, config.local_dialogue.yaml)`, `model is ready: parts registered, tts=1, function_calling=1 (local dialogue, no MCP, no tools)`, `engine started`.
- **Wake word и ASR:** все 7 сессий `session started: activation=word`; UI `Услышано слово активации`; распознанные фразы видны в UI, например «включи свет в спальне.» и «который час?».
- **Локальная LLM:** 7/7 ответов `session reply: source=ASSISTANT reason='' text_bytes=...` (11, 39, 50, 62, 64, 67, 101 байт) за ~1.9–2.8 с (одна сессия 9.7 с — ожидание EOU/тишины); ответы без сети, локально из `function_calling.gguf`.
- **TTS:** после каждого ответа `AudioTrack started: 24000 Hz, mono, PCM16` → `AudioTrack released`; звук слышен.
- **Безопасность умного дома:** на «включи свет в спальне» модель ответила текстом «У вас нет света в спальне среди подключённых устройств.» — tool call не сформирован, ничего не выполнено; MCP/HA/HTTP-модулей в runtime нет.
- **Stop:** `engine stopped` → `AudioRecord released`; UI `Ожидает запуска`, `Модель: не загружена`, уровень `0/100`; активных записей в `dumpsys audio` нет.
- **Отсутствие сети/MCP:** в logcat приложения (pid 22646, 140 строк) 0 совпадений по `mcp|http|https|okhttp|curl|socket|connect|InetAddress|URLConnection|Home Assistant|ha_`; `dumpsys package` — только `RECORD_AUDIO`; `DT_NEEDED` runtime без сетевых библиотек; в пресете и графе нет MCP/HA узлов.
- **Падения:** `FATAL EXCEPTION`/`Fatal signal`/tombstone нет.
- **Доказательства:** `logs/stage-07/verify-summary.md`, `apk-info.txt`, `device-check.txt`, `package-permissions.txt`, `runtime-info.txt`, `no-network-check.txt`, `logcat-app-pid-22646.log`, `gigage-events.txt`, `audio-state-after-tests.txt`, `build-shared-runtime.sh/.log`, `model-push.log`, `gradle-build.log`, `logcat-run-01.log`, `logcat-run-02.log`, `ui-run-01.xml/.txt`, `ui-run-02.xml/.txt`, `libgiga_edge_runtime.stripped.so`, `hf/`.

### Критерий завершения этапа 7

- Модель `GigaEdge-LLM` загружается локально и обрабатывает запрос без сети (режим полёта), wake word работает, речь распознаётся, ответ генерируется локальной LLM и озвучивается через TTS; команды умного дома не выполняются, MCP/Home Assistant/HTTP не используются; fallback на случай tool call/ошибки сохранён; результаты исследования и ограничения задокументированы честно. **Критерий выполнен.**

## Этап 8 — Фоновая работа и непрерывное прослушивание

- **Дата:** 2026-12-29
- **Статус:** выполнен частично ⚠️ (функциональные проверки пройдены; длительный тест 30–60 минут и Stop кнопкой в приложении пропущены по решению пользователя)
- **Проект:** `C:\dev\giga-edge-workspace\GigaEdgeAndroid`
- **Устройство:** POCO M4 Pro 4G `2201117PG` (codename `fleur`), серийник скрыт, Android 13 / API 33, `arm64-v8a`, HyperOS `OS1.0.8.0.TKERUXM`
- **Сеть:** режим полёта включён (`airplane_mode_on=1`, `wifi_on=3`, `bluetooth_on=2`, `Active default network: none`)

### 8.1. Реализация

- `AndroidManifest.xml`: разрешения `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS`, `WAKE_LOCK`; `INTERNET` намеренно **не** запрашивается. Сервис `<service android:name=".AssistantService" android:exported="false" android:foregroundServiceType="microphone" />`; Activity `launchMode="singleTop"`.
- `AssistantService.kt`:
  - foreground-сервис с типом `microphone`, запускается только из видимой Activity через `startForegroundService(ACTION_START)` после разрешений `RECORD_AUDIO` и `POST_NOTIFICATIONS`;
  - в `onStartCommand` сразу создаёт канал `gigaedge_assistant` (importance LOW, без звука/вибрации) и вызывает `startForeground(id=1001, notification, FOREGROUND_SERVICE_TYPE_MICROPHONE)`; уведомление постоянное (`ongoing`, `onlyAlertOnce`, `CATEGORY_SERVICE`) с действием **«Остановить»** (`PendingIntent.getService` → `ACTION_STOP`);
  - владеет `NativeRuntimeController` (AudioRecord/AudioTrack/native runtime), частичным `WakeLock` `GigaEdge:Assistant` и аудио-фокусом (`AudioFocusRequest`, `AUDIOFOCUS_GAIN`, `USAGE_ASSISTANT`/`CONTENT_TYPE_SPEECH`);
  - `START_NOT_STICKY`; запуск без `ACTION_START` (в т.ч. null intent после перезапуска процесса) → `stopSelf`; сервис не стартует из boot receiver;
  - Stop из уведомления или `stopFromUi()`: `teardownEngine()` → `stop()`/`destroy()` runtime, `AudioRecord`/`AudioTrack` освобождаются, `WakeLock` release, `audio focus abandoned`, `stopForeground(STOP_FOREGROUND_REMOVE)`, `stopSelf()`;
  - ошибки: нет `RECORD_AUDIO` → ошибка в UI/уведомлении; ошибка `AudioRecord`/движка (`onEngineError`) → teardown, уведомление «Ошибка: …», сервис ждёт Stop/повторный Start; отказ в аудио-фокусе → ошибка; потеря фокуса `AUDIOFOCUS_LOSS_TRANSIENT` → пауза (`Phase.PAUSED`, микрофон и WakeLock освобождаются, сервис ждёт `AUDIOFOCUS_GAIN` и перезапускает движок); `AUDIOFOCUS_LOSS` → остановка сервиса; `CAN_DUCK` → продолжает слушать;
  - снимок состояния (`phase`, `error`, `wakeDetected`, `transcript`, `reply`, `tts`, `micLevel`) обновляется только в главном потоке; Activity получает его через `LocalBinder`/`UiListener` и при повторном подключении.
- `MainActivity.kt`: `bindService` в `onStart`, `unbindService` в `onStop` (сервис в фоне продолжает работать); Start проверяет `RECORD_AUDIO` → `POST_NOTIFICATIONS` (диалог-обоснование) → `startForegroundService`; Stop вызывает `stopFromUi()`; UI синхронизирован с сервисом, добавлено состояние «Пауза: аудио-фокус занят»; диагностика этапа 5 останавливается в `onStop`, но сервис не трогает.
- `NativeRuntimeController.kt`: все колбэки listener приходят в главный поток (исправлен дефект первого прогона); во время проигрывания TTS и 700 мс после него в native runtime подаётся тишина вместо микрофона (`suppressMicUntilMs`) — защита от повторного срабатывания wake word от собственного ответа; логи `mic input muted during TTS playback` / `mic input restored after TTS playback`.
- `strings.xml`, `ic_stat_assistant.xml`: строки уведомления/сервиса/ошибок/разрешения уведомлений, иконка уведомления. `build.gradle.kts`: versionCode 4 / versionName 0.4.0.
- SDK runtime не менялся (этап 7): `libgiga_edge_runtime.so` 38 572 720 байт, SHA-256 `97D981AD57780415417802451490806CC70832B04949F1030CA6BB6FEC04BFC5`.

### 8.2. Сборка APK

- `gradlew.bat assembleDebug` → `BUILD SUCCESSFUL` (`logs/stage-08/gradle-build.log`).
- APK (после исправления потокового дефекта): **43 105 193 байт**, SHA-256 `A203D5014BEEA2FE7659459262FB8CF432746EB46E791C6A0A18C206A75C6B2D`, versionCode 4 / versionName 0.4.0, `native-code: arm64-v8a`.
- Разрешения APK: `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS`, `WAKE_LOCK` (`INTERNET` отсутствует); `AssistantService` `exported=false`, `foregroundServiceType=0x80` (`microphone`) — `logs/stage-08/apk-info.txt`.
- Библиотеки: `libgiga_edge_runtime.so` 38 572 720, `libc++_shared.so` 1 374 336, `libgigaedge_jni.so` 538 672.

### 8.3. Проверка на POCO (режим полёта)

- **Первый прогон (ошибка найдена и исправлена):** после нажатия Start приложение падало с `CalledFromWrongThreadException: Only the original thread that created a view hierarchy can touch its views` — `NativeRuntimeController.start()` вызывал `listener.onEngineLoading()` синхронно из потока `GigaEdgeAssistantService`, что дёргало UI Activity. Исправлено: `post { listener.onEngineLoading() }`, плюс защита в `updateSnapshot` (перенос в главный поток). Лог падения сохранён: `logs/stage-08/logcat-crash-01.log`.
- **Запуск и foreground:** `startForeground: id=1001 type=microphone`; `dumpsys activity services`: `isForeground=true foregroundId=1001`, `startRequested=true`, `allowWhileInUsePermissionInFgs=true`; `dumpsys notification`: канал `gigaedge_assistant` importance=2, `android.text=Слушает: ожидание «Гига Ёж»`, действие «Остановить»; `dumpsys power`: `PARTIAL_WAKE_LOCK 'GigaEdge:Assistant'`; `dumpsys audio`: активный `AudioRecord` и фокус `USAGE_ASSISTANT` (`state-running.txt`).
- **Модель:** готова через ~5,2–5,6 с (раунд 2: 09:10:23.96 → 09:10:29.204; раунд 3: 09:13:00.07 → 09:13:05.705), `engine ready: continuous listening active`, `AudioRecord started: 16000 Hz, mono, PCM16`.
- **Раунд 2 (`logcat-round-02.log`, `state-after-round-02.txt`, `ui-round-02*.xml/.txt`):** из трёх запланированных фраз сработали 2 (foreground и, по-видимому, фон; одна из фраз не активировала wake word — вероятно, на заблокированном экране; точная причина не установлена). Обе сессии: `session started: activation=word` → `session reply: source=ASSISTANT` (34 и 20 байт) → `AudioTrack started: 24000 Hz` → `mic input muted during TTS playback` → `AudioTrack released` → `mic input restored after TTS playback`, повторных срабатываний нет. Stop из уведомления (`reason=notification_action`): `engine stopped`, `AudioRecord released` (09:11:45.021), `wake lock released` (09:11:45.542), `audio focus abandoned`, `foreground stopped: notification removed`, `service stopped/destroyed`; `dumpsys audio` — `rec stop`; `dumpsys power` — `REL GigaEdge:Assistant`; UI — «Ожидает запуска», «Модель: не загружена», `0/100`.
- **Раунд 3 (`logcat-round-03.log`, `state-after-round-03.txt`):** проверялись 2 фразы — после Home и на заблокированном экране. Обе сработали: сессия 09:13:11.932 → ответ 09:13:16.256 (`source=ASSISTANT`, 62 байта) → TTS 09:13:16.695–09:13:18.875; сессия 09:13:23.686 → ответ 09:13:26.296 (53 байта) → TTS 09:13:26.748–09:13:29.200; в обоих случаях `mic input muted` → `AudioTrack released` → `mic input restored`, без повторного wake word. Stop из уведомления 09:13:36.353 → `AudioRecord released` 09:13:36.501, `wake lock released` 09:13:36.913, `audio focus abandoned`, `service destroyed`; после теста активных записей и WakeLock нет. Пользователь подтвердил: «все работает».
- **Падения:** в раундах 2–3 `FATAL EXCEPTION`/`Fatal signal`/tombstone нет.
- **Сеть/MCP:** APK не содержит разрешения `INTERNET`; в runtime и приложении нет сетевого кода/MCP/HA; скан 76 строк логов приложения по `mcp|http|https|okhttp|curl|socket|connect(|InetAddress|URLConnection|Home Assistant|ha_` дал 2 совпадения — только текст сообщения `no MCP, no tools` (`no-network-check.txt`); режим полёта включён, `Active default network: none`.
- **Не выполнено на устройстве:** длительный тест 30–60 минут (расход батареи/нагрев) и Stop кнопкой «Остановить» в приложении — пропущены по решению пользователя (он попросил перейти к следующему этапу). Обработка потери аудио-фокуса, отказ разрешений и ошибки `AudioRecord` проверены по коду/конфигурации, не на устройстве.

### Критерий завершения этапа 8

- Wake word распознаётся после сворачивания приложения и при выключенном экране (подтверждено логами и TTS), постоянное уведомление и foreground-сервис типа `microphone` работают, Stop из уведомления корректно освобождает микрофон, `WakeLock`, аудио-фокус и уничтожает runtime. **Функциональная часть критерия выполнена.** Длительный тест 30–60 минут (нагрев/батарея) и Stop из приложения **не выполнялись** по решению пользователя — критерий в этой части не закрыт.

### Следующий шаг

- Этап 9 (необязательный): тестовый MCP на виртуальном доме — исследовать `example/offline_assistant/virtual_house`, определить transport/endpoint и возможность запуска на Windows, добавить в приложение отдельную настройку Test MCP URL с явным включением, без Home Assistant и реальных устройств. → выполнен, см. этап 9 ниже.

## Этап 9 — Тестовый MCP на виртуальном доме (без Home Assistant)

- **Дата:** 2026-12-29
- **Статус:** выполнен ✅
- **Commit SDK:** `9456bd9` (`build: support Windows host for android_arm64 cross-build`); локальный пресет `giga-edge-sdk/cmake/presets/stage9.cmake` (untracked)
- **Проект:** `C:\dev\giga-edge-workspace\GigaEdgeAndroid`
- **Устройство:** POCO M4 Pro 4G `2201117PG` (`fleur`), серийник скрыт, Android 13 / API 33, `arm64-v8a`, HyperOS `OS1.0.8.0.TKERUXM`
- **Сеть:** телефон и ноутбук на время теста были в одной частной Wi‑Fi сети (SSID и IP не публикуются; в примерах используется placeholder `192.168.1.50`); режим полёта выключен. Для локального режима (Test MCP off) сеть не использовалась.

### 9.1. Исследование `example/offline_assistant/virtual_house`

1. **Transport и endpoint.**
   - `house.py` — один Python-процесс на stdlib `http.server.ThreadingHTTPServer`, по умолчанию слушает `--host 0.0.0.0 --port 8124`.
   - MCP: `POST /api/mcp/assist` — MCP Streamable HTTP (JSON-ответы), диалект Home Assistant MCP Server: `initialize` → `serverInfo {name: virtual-house, version: 1}`, `protocolVersion: 2025-11-25`; `tools/list` → 13 инструментов (`homeassistant__GetLiveContext`, `intent__HassTurnOn/Off/SetPosition/StopMoving`, `light__HassLightSet`, `vacuum__HassVacuumStart/ReturnToBase`, `climate__HassClimateSetTemperature`, `media_player__HassSetVolume/Mute/Unmute`, `script__good_morning`); `resources/list` → 1 ресурс `homeassistant://assist/context-snapshot` + `resources/templates/list`. Аутентификация не требуется.
   - REST для 3D-страницы: `/api/scene` (JSON сцены: комнаты, 40 устройств, сценарии), `/api/events`, `/api/devices/<id>`, `/api/chat`, `/api/report`, `/api/reset`, `/api/house`; `/api/devices` (коллекция) отдаёт 404.
2. **Запуск на Windows.** Возможен без WSL/Ubuntu/VM/Docker: `python house.py --host 0.0.0.0 --port 8124` из каталога `virtual_house` (Python 3.12.10). Штатный `run.sh` — macOS/Linux shell, не использовался. 3D-страница (`web/`) требует Node.js 20.19+/22.12+ для сборки; Node на ноутбуке отсутствует, поэтому `/` отдаёт 404 («page not built»), на MCP и `/api/scene` это не влияет.
3. **URL/порт для Android.** `http://<LAN-IP-ноутбука>:8124/api/mcp/assist`; `127.0.0.1` на телефоне — сам телефон. В примерах: `http://192.168.1.50:8124/api/mcp/assist` (placeholder). Входящий TCP 8124 открывался правилом Windows Firewall `GigaEdge virtual house MCP 8124` (Inbound, TCP 8124, Allow, profile Any, RemoteAddress LocalSubnet); после теста правило удалено. LAN smoke из Windows (`lan-smoke.py`): `initialize` 200 `virtual-house`/`2025-11-25`, `tools/list` 13, `/api/scene` 18080 байт; с телефона доступность подтверждена (`nc -w 5 192.168.1.50 8124` → `HTTP/1.1 200 OK`).
4. **Поддержка HTTP MCP transport в Android-клиенте.** SDK содержит модули `mcp`, `mcp_http`, `web_transport_curl` (`mcp::CreateMcpCapability`, `mcp_http::CreateHttpConnection`, `web_transport_curl::CreateCurlWebTransport`); в пресет `stage9` они включены вместе с `smart_home_ha`, `web`, `llm`, `function_calling` и др. Транспорт — Streamable HTTP поверх curl (статические curl/openssl внутри runtime), заголовки пустые, без `Authorization`.

### 9.2. Реализация

- `giga-edge-sdk/cmake/presets/stage9.cmake`: модули `assistant_core common events features function_calling llm mcp mcp_http model personalization smart_home_ha spotter synthesis_text tts web web_transport_curl`; `TFLITE_ENABLED=ON`, `ONNXRUNTIME_ENABLED=ON`, `USE_VITS_BACKEND=ON`, `LLAMA_CPP_ENABLED=ON`.
- `native_engine.cpp`:
  - JNI `nativeCreate(modelDir, testMcpUrl)`; пустой URL — локальный режим этапа 7/8 (`core/config.stage6.yaml` + `function_calling/model/config.local_dialogue.yaml`, без сети и MCP); непустой — проверка `http://`/`https://`, `core/config.yaml` + `function_calling/model/config.yaml` (upstream HA-граф), при отсутствии файлов — понятная ошибка;
  - `ConnectTestMcp(url)`: `mcp::CreateMcpCapability`, `RegisterCapability<mcp::IMCPCapability>`, `CurlWebTransport` (timeout 12000 мс, connect_timeout 4000 мс, `bypass_proxy=true`), `mcp_http::CreateHttpConnection` с пустыми `HttpConnectionOptions` (без токена), `LoggingConnection` (декоратор `IConnection`), `OnConnectionAdded("test_mcp", conn)`, ожидание id сервера в `GetServerIds()` до 8000 мс; при таймауте — ошибка `Test MCP server did not answer (check Wi-Fi LAN, LAN IP and Windows firewall TCP 8124): scheme://host:port`;
  - `LoggingConnection`: логирует через `GigaEdgeNative` только технические данные: `MCP initialize ok: server=... version=... protocol=...`, `MCP tools/list ok: count=... names=...`, `MCP resources/list ok: count=...`, `MCP resources/templates/list ok`, `MCP resource read: uri=... bytes=...`, `MCP tool call: name=... args=...` (JSON ≤200 символов), `MCP tool result: name=... isError=... text=...` (≤300 символов), `MCP <method> failed: code=... message=...`; `ping` не логируется; заголовки/токены/аудио не логируются; `MCP resource read: uri=homeassistant://assist/context-snapshot bytes=...`;
  - `SafeEndpoint(url)` — в лог только `scheme://host[:port]`; лог `Test MCP connected: server=test_mcp endpoint=http://192.168.1.50:8124 (no token, test endpoint only)`;
  - teardown: `close()` → `OnConnectionRemoved("test_mcp")` → `transport->Shutdown()` → сброс connection/capability/transport → runtime → manager;
  - `model is ready: parts registered, tts=1, function_calling=1 (Stage 9 test MCP connected, tools enabled, no Home Assistant)`.
- `TestMcpSettings.kt`: `SharedPreferences` `test_mcp_prefs` (`enabled` по умолчанию `false`, `url`), `DEFAULT_URL = "http://192.168.1.50:8124/api/mcp/assist"`, `isHttpUrl()` (только http/https, есть хост и непустой путь, без `@`/userinfo/пробелов в host:port), `enabledUrl()`.
- `MainActivity.kt` / `activity_main.xml` / `strings.xml`: блок «Test MCP (виртуальный дом)» — CheckBox «Включить Test MCP (virtual_house)», поле URL (подставка сохранённого или `DEFAULT_URL`), строка статуса («Выключено: локальный диалог без инструментов и без сети (этап 7).» / «Включено: <url> — подключение при запуске движка (без токена, только тестовый endpoint).» / предупреждение о некорректном URL); сохранение при каждом изменении; при включённом Test MCP и плохом URL Start блокируется ошибкой `test_mcp_error_url`; поля блокируются, пока движок активен.
- `AssistantService.kt`: при старте берёт `TestMcpSettings.enabledUrl()`, валидирует URL, логирует `engine start: test_mcp=on/off`, передаёт URL в `NativeRuntimeController.start(modelDir, testMcpUrl)`; `NativeRuntimeController` логирует `engine start: Stage 9 Test MCP enabled, no token` или `engine start: local dialogue, no MCP, no network`; `NativeEngine.nativeCreate(modelDir, testMcpUrl)`.
- `AndroidManifest.xml`: добавлены `INTERNET`, `ACCESS_NETWORK_STATE`, `usesCleartextTraffic="true"` (только ради локального тестового http); `build.gradle.kts`: versionCode 5 / versionName 0.5.0. Обновлён подзаголовок приложения (`strings.xml`).

### 9.3. Сборка SDK runtime и APK

- Сборка runtime: `./tools/scripts/build_giga_edge.sh --target-os android_arm64 --ndk-root "$ANDROID_NDK_HOME" --android-api 31 --preset stage9 --skip-tests --jobs 4 --build-giga-edge-only --giga-edge-args "-DCOMPILE_SHARED_RUNTIME=ON -DGIGA_EDGE_STRIP_NODE_DOCS=ON"` → успех (`logs/stage-09/build-shared-runtime.sh/.log`); NDK `llvm-strip.exe --strip-unneeded` → `build_android_arm64/install/lib/libgiga_edge_runtime.so`.
- Runtime stripped: **46 488 160 байт**, SHA-256 `4B51F684106CE2B3DCDEB430A120D15513EFD2DFEB874D1F3530E78045CC69F0`; `DT_NEEDED`: `libm`, `liblog`, `libdl`, `libz`, `libc++_shared`, `libc` (без новых системных библиотек; curl/openssl статически); копия — `logs/stage-09/libgiga_edge_runtime.stripped.so` (`runtime-info.txt`).
- `gradlew.bat assembleDebug` → `BUILD SUCCESSFUL` (`logs/stage-09/gradle-build.log`).
- APK (final): **51 104 745 байт**, SHA-256 `AAF1845239F753D58193D241D30141E085DBFF7B76997EF479165F9D111B70CA`, versionCode 5 / versionName 0.5.0, `native-code: arm64-v8a`; разрешения: `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS`, `WAKE_LOCK`, `INTERNET`, `ACCESS_NETWORK_STATE` (`logs/stage-09/apk-info.txt`).
- Библиотеки APK: `libgiga_edge_runtime.so` 46 488 160, `libc++_shared.so` 1 374 336, `libgigaedge_jni.so` 615 336. Установлен `adb -s <serial> install -r`.

### 9.4. Проверка на POCO

- **Сеть и сервер:** телефон не удалось переключить в сеть ноутбука (MIUI блокирует `cmd wifi connect-network`, `am start-service` и `adb shell input`), поэтому ноутбук временно переключён в Wi‑Fi сеть телефона; после теста возвращён обратно (SSID и IP не публикуются), `house.py` остановлен, правило firewall удалено. Start/Stop и фразы пользователь нажимал/произносил вручную; переключатель Test MCP на устройстве менялся через `run-as com.gigaedge.android` (`shared_prefs/test_mcp_prefs.xml`) с `force-stop` + перезапуском Activity, т.к. автоматические тапы недоступны (UI-путь сохраняет те же prefs через `TestMcpSettings.save()`).
- **Предварительный прогон с Test MCP on** (`logcat-mcp-first-01.log`, 09:35:26–09:36:05): первый «Раунд A» случайно прошёл при `enabled=true` (пользователь включил настройку ранее) — полный успешный MCP-прогон: `MCP initialize ok: server=virtual-house version=1 protocol=2025-11-25`, `MCP tools/list ok: count=13`, `MCP resources/list ok: count=1`, `Test MCP connected: server=test_mcp endpoint=http://192.168.1.50:8124 (no token, test endpoint only)`, `model is ready: ... (Stage 9 test MCP connected, tools enabled, no Home Assistant)`, `MCP resource read: uri=homeassistant://assist/context-snapshot bytes=5890`; сессия 1 — `GetLiveContext`/`intent__HassTurnOn` для «Люстра», «Торшер», «Подсветка телевизора» (все `action_done`, лампы уже были включены), ответ `source=ASSISTANT` 44 байта, TTS; сессия 2 — «какая температура в гостиной?» → `GetLiveContext` датчика → `state: '24.5'`, ответ 40 байт, TTS; Stop `reason=ui_stop_button` чистый. После этого prefs сброшены в `enabled=false`, приложение перезапущено, Раунд A повторён.
- **Раунд A — Test MCP выключен** (`logcat-round-a.log`): `engine start: test_mcp=off` → `engine start: local dialogue, no MCP, no network` → `part function_calling registered (Stage 7 local dialogue, config.local_dialogue.yaml)` → `model is ready: ... (local dialogue, no MCP, no tools)` (за ~5,7 с) → wakes word, на «какая температура в гостиной?» — `session reply: source=ASSISTANT reason='' text_bytes=65` (09:38:36.099, TTS 09:38:36.502–09:38:38.845), пользователь: «ответил - в гостинной нет датчиков температуры» (локальная LLM без инструментов, значение 24.5 не читалось); строк MCP/сети нет; Stop `reason=ui_stop_button` чистый.
- **Раунд B — Test MCP включён** (`logcat-round-b.log`, `scene-before-round-b.json`, `scene-after-round-b.json`): `engine start: test_mcp=on` → `Stage 9 Test MCP enabled, no token` → `part function_calling registered (Stage 9 Test MCP, config.yaml)` → 09:40:05.174 `MCP initialize ok: virtual-house version=1 protocol=2025-11-25` → `MCP tools/list ok: count=13 names=...` → `MCP resources/list ok: count=1` → `resources/templates/list ok` → `Test MCP connected: server=test_mcp endpoint=http://192.168.1.50:8124` → `model is ready: ... (Stage 9 test MCP connected, tools enabled, no Home Assistant)` → `engine ready` (09:40:05.375) → `MCP resource read: homeassistant://assist/context-snapshot bytes=5950`.
  - **Чтение:** «какая температура в гостиной?» — 09:40:08.622 `session started: activation=word` → 09:40:13.810 `MCP tool call: name=homeassistant__GetLiveContext args={"area":"Гостиная","domain":"sensor","name":"Датчик температуры в гостиной"}` → 09:40:13.870 `MCP tool result: name=homeassistant__GetLiveContext isError=0 text={"result": "Live Context: ... state: '24.5' ... unit_of_measurement: °C ..."}` → 09:40:14.548 `session reply: source=ASSISTANT reason='' text_bytes=53` → TTS 09:40:15.002–09:40:18.534; пользователь подтвердил ответ и озвучку.
  - **Действие:** «включи свет в спальне» — 09:40:20.473 `session started` → 09:40:23.219 `GetLiveContext` «Свет в спальне» (`state: 'off'`) → 09:40:23.291 `MCP tool call: name=intent__HassTurnOn args={"area":"Спальня","domain":["light"],"name":"Свет в спальне"}` → 09:40:23.351 `MCP tool result: name=intent__HassTurnOn isError=0 text={"speech": {}, "response_type": "action_done", "data": {"success": [... "name": "Свет в спальне", "type": "entity", "id": "light.light_3"], "failed": []}}`; модель также проверила и включила «Ночник в спальне» (`intent__HassTurnOn`, `light.light_4`, `action_done`; он уже был включён — HA-граф трактует «свет в спальне» как все лампы комнаты) → 09:40:24.306 `session reply: source=ASSISTANT reason='' text_bytes=42` → TTS 09:40:24.652–09:40:26.572; пользователь подтвердил. `/api/scene` до: «Свет в спальне» `on_off=false`, «Ночник в спальне» `on_off=true`; после: оба `true`. Stop 09:40:30.408 (`reason=ui_stop_button`) — `engine stopped` → `AudioRecord released` → `wake lock released` → `audio focus abandoned` → `foreground stopped` → `service stopped`.
- **Раунд C — повтор и возврат состояния** (`logcat-round-c.log`, `scene-after-round-c.json`, `state-comparison.txt`): чтение датчика снова `24.5` (`text_bytes=53`, TTS 09:41:46.107–09:41:49.647); «выключи свет в спальне» → `GetLiveContext` (`Свет в спальне`: `on`) → `intent__HassTurnOff` (`light.light_3`) → `GetLiveContext` (`Ночник в спальне`: `on`) → `intent__HassTurnOff` (`light.light_4`), оба `action_done`; ответ `text_bytes=44`, TTS 09:41:56.902–09:41:58.816; Stop 09:42:04.021 чистый. После: «Свет в спальне» `off` (исходное состояние восстановлено), «Ночник в спальне» `off` (до теста был `on`; состояние виртуального дома только в памяти, процесс после теста остановлен).
- **Состояние после тестов** (`state-after-tests.txt`): `startRequested=false`, нет `isForeground`; `Wake Locks: size=0`, история 4 пар ACQ/REL (09:35:35→09:36:05, 09:38:25→09:39:05, 09:39:59→09:40:30, 09:41:30→09:42:04); активного `AudioRecord` нет; `FATAL EXCEPTION`/`Fatal signal`/tombstone нет; prefs сброшены в `enabled=false`, приложение перезапущено (`ui-final.xml`, `ui-final-texts.txt`: «Ожидает запуска», «Модель: не загружена»).
- **Безопасность:** скан всех логов этапа 9 по `Authorization|Bearer|password|passwd|api[_-]?key|secret|token=` — 0 совпадений (`logs/stage-09/secrets-check.txt`); в логах только технические имена/аргументы/результаты инструментов, endpoint без пути; аудио не логируется и не сохраняется; токен не используется; при выключенном Test MCP сетевой активности нет.
- **Доказательства:** `logs/stage-09/verify-summary.md`, `apk-info.txt`, `runtime-info.txt`, `build-shared-runtime.sh/.log`, `gradle-build.log`, `libgiga_edge_runtime.stripped.so`, `lan-smoke.py`, `house-state.py`, `scene-*.json`, `state-comparison.txt`, `logcat-mcp-first-01.log`, `logcat-round-a.log`, `logcat-round-b.log`, `logcat-round-c.log`, `state-after-tests.txt`, `secrets-check.txt`, `ui-*.xml/.txt`, `house-lan-stdout.log`.

### Критерий завершения этапа 9

- Android-клиент подключается к тестовому MCP endpoint `virtual_house` по LAN (без Home Assistant и токена), видит каталог из 13 tools и контекст-ресурс, выполняет безопасное чтение (`GetLiveContext` датчика → 24.5) и одно тестовое действие виртуального дома (`intent__HassTurnOn` → «Свет в спальне» `off → on`, подтверждено `/api/scene`), затем возвращает состояние; Test MCP по умолчанию выключен и не влияет на локальный диалог; в логах есть имена инструментов и результаты, секретов нет. **Критерий выполнен.**

### Ограничения этапа 9

- Test MCP — только тестовый режим без аутентификации по cleartext HTTP (отсюда `INTERNET` и `usesCleartextTraffic=true` в манифесте); это не этап 10: реальный Home Assistant, Long-Lived Access Token, Android Keystore и экран Connect/Disconnect не реализованы.
- Ошибки Test MCP (недоступный сервер/таймаут 8 с, некорректный URL в UI, отсутствие `core/config.yaml`/`function_calling/model/config.yaml`) реализованы в коде, но на устройстве отдельно не воспроизводились.
- `DEFAULT_URL` — placeholder `http://192.168.1.50:8124/api/mcp/assist`; пользователь должен указать LAN-IP ноутбука, на котором запущен `house.py`. Телефон и ноутбук должны быть в одной Wi‑Fi сети.
- 3D-страница virtual_house не собрана (нет Node.js), `/` → 404; MCP и `/api/scene` работают.
- Текст ответов в UI во время сессии не снят (`uiautomator dump` на HyperOS отдаёт ошибку/устаревший дамп при активной сессии); ответы подтверждены `session reply: source=ASSISTANT`, TTS и словами пользователя.
- Длительный тест 30–60 минут (нагрев/батарея) по-прежнему не выполнялся (пропущен на этапе 8); Stop кнопкой в приложении в этапе 9 проверен (`reason=ui_stop_button`).

### Следующий шаг

- Этап 10: подключить настоящий Home Assistant MCP (`/api/mcp/assist`, версия HA 2026.9+ или проверить фактическую), отдельный экран настроек Connect/Disconnect, ввод MCP URL и Long-Lived Access Token с защищённым хранением (Android Keystore), показ состояния подключения и списка tools/entities, сначала чтение датчика и одна разрешённая лампа; токен не логировать и не коммитить; тестовый и реальный endpoint не включать одновременно. → выполнен, см. этап 10 ниже.

## Этап 10 — Подключение настоящего Home Assistant MCP

- **Дата:** 2026-12-29
- **Статус:** выполнен ✅
- **Commit SDK:** `9456bd9`; SDK runtime не менялся с этапа 9 (`libgiga_edge_runtime.so` 46 488 160 байт, SHA-256 `4B51F684106CE2B3DCDEB430A120D15513EFD2DFEB874D1F3530E78045CC69F0`)
- **Проект:** `C:\dev\giga-edge-workspace\GigaEdgeAndroid`
- **Устройство:** POCO M4 Pro 4G `2201117PG` (`fleur`), серийник скрыт, Android 13 / API 33, `arm64-v8a`, HyperOS `OS1.0.8.0.TKERUXM`
- **Сеть:** телефон — частная Wi‑Fi сеть с выходом в интернет (TCP 443 до HA endpoint с телефона доступен; SSID и IP не публикуются); ноутбук не использовался
- **Home Assistant:** реальный HTTPS-endpoint пользователя (в примерах — placeholder `https://ha.example.com/api/mcp/assist`), версия HA `2026.12.3` (со слов пользователя), интеграция MCP Server включена; TLS 1.3, сертификат Let's Encrypt; без токена endpoint отвечает `401 Unauthorized` + `WWW-Authenticate: Bearer resource_metadata=...` (проверено с ноутбука Python-ом)

### 10.1. Что реально доступно через HA MCP Server

- `initialize`: `serverInfo.name = home-assistant`, `serverInfo.version` — пустая строка, `protocolVersion = 2025-11-25`.
- `resources/list`: 1 ресурс `homeassistant://assist/context-snapshot`. `resources/templates/list` HA не реализует (`-32601 Method not found`) — SDK считает это необязательным, в лог идёт строка `E/GigaEdgeNative`, на подключение не влияет.
- `tools/list` до ограничения экспозиции (12): `assist_satellite__broadcast`, `climate__HassClimateSetTemperature`, `fan__HassFanSetSpeed`, `homeassistant__GetLiveContext`, `intent__HassTurnOn`, `intent__HassTurnOff`, `intent__HassCancelAllTimers`, `light__HassLightSet`, `llm__GetDateTime`, `vacuum__HassVacuumStart`, `vacuum__HassVacuumReturnToBase`, `vacuum__HassVacuumCleanArea`.
- После ограничения экспозиции для Assist (одна тестовая лампа и датчик температуры) (7): `assist_satellite__broadcast`, `homeassistant__GetLiveContext`, `intent__HassTurnOn`, `intent__HassTurnOff`, `intent__HassCancelAllTimers`, `light__HassLightSet`, `llm__GetDateTime` — HA сам сокращает набор инструментов по экспонированным сущностям; приложение права в HA не расширяет.
- `context-snapshot`: при полной экспозиции 17 816 байт, после ограничения 2 486–2 742 байт; HA перечитывается `ha_catalog` каждые 60 с, переименование сущности в HA подхватывается без перезапуска движка.

### 10.2. Реализация

- `native_engine.cpp`:
  - JNI `nativeCreate(modelDir, testMcpUrl, haUrl, haToken, caInfoPath)`: режимы local / test_mcp / ha; одновременные `test_mcp` и `ha` → ошибка (проверяется и в Kotlin); для HA обязательны http(s)-URL и непустой токен;
  - `ConnectMcp`: для HA — `CurlWebTransportOptions{timeout_ms=15000, connect_timeout_ms=6000, bypass_proxy=true, ca_info=caInfoPath}`, `mcp_http::CreateHttpConnection` с `Authorization: Bearer <token>` в `HttpConnectionOptions::headers` (заголовок никуда не логируется), `LoggingConnection` с hooks успеха/ошибки, `OnConnectionAdded("ha", conn)`, ожидание id сервера до 15 с; ошибка `initialize`/`tools/list` прерывает ожидание сразу и даёт понятный текст (`Home Assistant MCP connection failed: ... (endpoint https://ha.example.com; check URL, internet/Wi-Fi and access token)`); `resources/templates/list` и `resources/read` считаются необязательными; teardown: `close()` → `OnConnectionRemoved("ha")` → `transport->Shutdown()` → сброс connection/capability/transport → runtime → manager;
  - `LoggingConnection` логирует только технические данные (`MCP initialize ok`, `MCP tools/list ok: count=... names=...`, `MCP resource read: uri=... bytes=...`, `MCP tool call: name=... args=...` ≤200, `MCP tool result: name=... isError=... text=...` ≤300, `MCP ... failed`); заголовки/токен/аудио не логируются; `SafeEndpoint()` — только `https://ha.example.com`;
  - `McpInfo` + `IntegrationInfoJson()`: сервер, версия, протокол, tools, resources, context_bytes, error и сущности из context-snapshot (`ParseContextEntities`: строки `- names:`/`domain:`/`areas:` → `Имя (domain, area)`); JNI `nativeIntegrationInfo(handle)` отдаёт JSON для экрана настроек (без токена);
  - логи: `part function_calling registered (Stage 10 Home Assistant MCP, config.yaml)`, `Home Assistant MCP connected: server=ha endpoint=https://ha.example.com (token used, not logged)`, `model is ready: ... (Stage 10 Home Assistant MCP connected, token used, tools enabled)`.
- `HomeAssistantSettings.kt`: SharedPreferences `ha_prefs` (`enabled` по умолчанию `false`, `url`, `token_ct`, `token_iv`); Long-Lived Access Token шифруется AES-256-GCM ключом из `AndroidKeyStore` (alias `gigaedge_ha_token_key_v1`, неэкспортируемый, `setRandomizedEncryptionRequired(true)`), в prefs только Base64 IV и шифртекст; `saveToken`/`loadToken`/`hasToken`/`clearIntegration`/`disable`/`safeEndpoint`; в логах при ошибках только класс исключения, без токена.
- `CaBundle.kt` + `assets/cacert.pem`: в APK упакован Mozilla CA bundle (curl.se, снимок от 2026-12-03, 189 475 байт, SHA-256 `E356A5219F234DA64B8589947E3A6F1ED9FC0906358C8D354D804BF3C0FF2F12`), т.к. libcurl/OpenSSL в runtime не используют системное хранилище Android; перед запуском движка копируется в `filesDir/cacert.pem`, путь передаётся в `CurlWebTransportOptions::ca_info` (`CURLOPT_CAINFO`); проверка сертификата curl/OpenSSL включена.
- `HomeAssistantSettingsActivity.kt` + `activity_ha_settings.xml`: отдельный экран (`exported=false`) с `FLAG_SECURE` (скриншоты/недавние приложения заблокированы), поле токена `textPassword`, `saveEnabled=false`, очищается при уничтожении; элементы: CheckBox «Connect to Home Assistant», MCP URL, Long-Lived Access Token, состояние токена («Токен сохранён в зашифрованном виде (Android Keystore, AES-GCM)…»), заметка о безопасности, кнопки «Сохранить», «Отключить и удалить токен», «Назад»; живое состояние подключения, «Доступные tools (N)», «Сущности из context-snapshot (M)» (опрос раз в секунду через `AssistantService.integrationInfo()`); сохранение шифрует новый токен (или оставляет сохранённый), пишет `enabled`/`url`, автоматически выключает Test MCP, останавливает работающий движок (`reason=integration_changed`); «Отключить» выключает HA, удаляет шифртекст/IV, останавливает движок; лог `HA settings saved: enabled=true endpoint=https://ha.example.com token_present=true test_mcp_disabled=...` (без токена).
- `AssistantService.kt`: при старте читает Test MCP и HA; оба включены → ошибка `mcp_modes_conflict`; HA включён → расшифровывает токен из Keystore, готовит CA bundle, логирует `engine start: test_mcp=off, home_assistant=on`, передаёт URL/токен/путь CA в `NativeRuntimeController.start(modelDir, testMcpUrl, haUrl, haToken, caInfoPath)`; `stopForIntegrationChange()`, `integrationInfo()`.
- `NativeRuntimeController.kt` / `NativeEngine.kt`: новая сигнатура JNI, лог режима `engine start: Stage 10 Home Assistant MCP enabled (token used, not logged)`, `integrationInfo()` под lock контроллера (безопасно относительно `destroy()`), исключения `nativeCreate` логируются только классом.
- `MainActivity.kt` + `activity_main.xml` + `strings.xml`: карточка «Home Assistant (MCP)» со строкой состояния («выключен» / «включён — https://ha.example.com…» / нет токена / плохой URL) и кнопкой «Настройки Home Assistant…»; включение Test MCP автоматически выключает HA (и наоборот на экране HA); Start проверяет URL/токен HA; настройки перечитываются в `onResume`; по умолчанию оба режима выключены — локальный диалог без сети.
- `AndroidManifest.xml`: зарегистрирован `HomeAssistantSettingsActivity` (`exported=false`); `build.gradle.kts`: versionCode 6 / versionName 0.6.0.

### 10.3. Сборка APK

- `gradlew.bat assembleDebug` → `BUILD SUCCESSFUL` (`logs/stage-10/gradle-build.log`).
- APK (final, после косметического исправления строки состояния подключения и переустановки `install -r`): **51 335 873 байт**, SHA-256 `F69085982D8108E523CF0E25B5425ECFD2EE13D92D1C4D707818FD8357714626`, versionCode 6 / versionName 0.6.0, `native-code: arm64-v8a`; разрешения: `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `POST_NOTIFICATIONS`, `WAKE_LOCK`, `INTERNET`, `ACCESS_NETWORK_STATE`; `usesCleartextTraffic=true` (для Test MCP/LAN HTTP; HA в тесте — HTTPS) (`logs/stage-10/apk-info.txt`).
- Библиотеки APK: `libgiga_edge_runtime.so` 46 488 160 (runtime этапа 9 без изменений), `libc++_shared.so` 1 374 336, `libgigaedge_jni.so` 663 016; `assets/cacert.pem` 189 475.
- Первая сборка 0.6.0 (51 187 500 байт, SHA-256 `0657C6E143875ABE1C0F74FDCE02BC66CE0F5064E2DE3F2965B7B7DF4F1BE4F0`) отличалась только форматированием строки `Подключено: …` и была заменена финальной.
- **Приватность публичной сборки:** APK 0.6.1 (versionCode 7), 51 187 504 байта, SHA-256 `640E9994D8566DF81FDF35483B2A278433481F03BCD901866EF69F9CFC4B3F70` — изменены только значения по умолчанию и подсказки: `HomeAssistantSettings.DEFAULT_URL = "https://ha.example.com/api/mcp/assist"`, `TestMcpSettings.DEFAULT_URL = "http://192.168.1.50:8124/api/mcp/assist"` (placeholder-примеры), реальные адрес HA, имена сущностей/комнат и значения датчика убраны из кода и документации и заменены на placeholder. На телефоне при установке `install -r` сохранённые `ha_prefs` (реальный URL и зашифрованный токен) не изменились; функциональные проверки ниже выполнены на 0.6.0, код 0.6.1 отличается только значениями по умолчанию и версией.

### 10.4. Проверка на POCO

Токен и экран настроек HA пользователь вводил/нажимал вручную на телефоне (MIUI блокирует `adb shell input`); токен не передавался в чат и не попадал в логи/репозиторий. Полный лог первого раунда — `logs/stage-10/logcat-ha-01.log`.

- **Сохранение токена и настроек:** `HA token encrypted and stored (Android Keystore AES-GCM)` (10:40:11.694), `HA settings saved: enabled=true endpoint=https://ha.example.com token_present=true test_mcp_disabled=false` (10:40:11.704); `test_mcp_prefs` остался `enabled=false`.
- **Первое подключение (10:40:19.736 → 10:40:26.133, ~6,4 с с загрузкой модели):** `engine start: test_mcp=off, home_assistant=on` → `Stage 10 Home Assistant MCP enabled (token used, not logged)` → `part function_calling registered (Stage 10 Home Assistant MCP, config.yaml)` → `MCP initialize ok: server=home-assistant version= protocol=2025-11-25` → `MCP tools/list ok: count=12 names=...` → `MCP resources/list ok: count=1` → `MCP resources/templates/list failed: code=-32601 message=Method not found` (не критично) → `Home Assistant MCP connected: server=ha endpoint=https://ha.example.com (token used, not logged)` → `model is ready: ... (Stage 10 Home Assistant MCP connected, token used, tools enabled)` → `MCP resource read: uri=homeassistant://assist/context-snapshot bytes=17816` → `AudioRecord started: 16000 Hz, mono, PCM16`.
- **Честный сбой при полной экспозиции:** две первые фразы (10:40:28, 10:41:32) дали `session reply: source=FALLBACK_TEXT reason='LLM context overflow: reused=512 tail=2494 reserved=256 capacity=3072' text_bytes=53` (и `reused=2996 tail=9`) — context-snapshot 17 816 байт не вмещается в контекст компактной LLM (3072 токена); приложение корректно озвучило fallback, без падения. Во время редактирования экспозиции один плановый `resources/read` вернул `-32000`, следующий (10:46:26.565) прошёл с `bytes=2486`.
- **Ограничение экспозиции в HA (пользователь):** оставлены тестовая лампа и датчик(и) температуры; после этого `context-snapshot` 2 486–2 742 байт, `tools/list` → 7 инструментов (см. 10.1), перечитывание контекста каждые ~60 с работает; переименование сущности в HA подхватилось (10:49:26 `bytes=2605`, далее 2742).
- **Чтение датчика:** «какая температура…» → 10:46:34.789 `MCP tool call: name=homeassistant__GetLiveContext args={"area":"Тестовая комната","domain":"sensor","name":"Тестовый датчик температуры"}` → `isError=0`, `state: '<значение>'`, `unit_of_measurement: °C` → 10:46:35.715 `session reply: source=ASSISTANT reason='' text_bytes=48` → TTS 10:46:36.063–10:46:39.506; после переименования: 10:49:37.700 `GetLiveContext` `Тестовый датчик температуры` → `state: '<значение>'` → `source=ASSISTANT` 53 байта → TTS.
- **Тестовое действие — тестовая лампа (`light.test_lamp`, реальное имя скрыто), зона «Тестовая комната»:** включение — 10:59:44.982 `GetLiveContext` (`state: 'off'`) → 10:59:45.097 `intent__HassTurnOn` → 10:59:45.363 `action_done`, success `Тестовая комната`/`light.test_lamp`, `failed: []` → `source=ASSISTANT` 54 байта → TTS 10:59:46.332–10:59:48.304; выключение — 10:59:57.771 `GetLiveContext` (`state: 'on'`) → 10:59:57.917 `intent__HassTurnOff` → 10:59:58.168 `action_done`, success `light.test_lamp`, `failed: []` → `source=ASSISTANT` 46 байт → TTS 10:59:58.902–11:00:00.701. Пользователь подтвердил: лампа включилась и выключилась (состояние возвращено).
- **Экран настроек HA:** пользователь открыл «Настройки Home Assistant…» при работающем движке и подтвердил, что перечисляются подключение, tools и добавленные в HA сущности («На экране перечислены сущности которые я добавил в ha - все ок»). Скриншот получить нельзя намеренно: `FLAG_SECURE` (screencap вернул 0 байт), `uiautomator dump` на HyperOS падает с `/data/system/theme_config/theme_compatibility.xml: ENOENT`.
- **Round 2 (11:01:31–11:13:52):** после ограничения экспозиции повторный запуск: `tools/list count=7`, `context-snapshot bytes=2742`, Stop `reason=ui_stop_button` чистый (`logcat-ha-02-tail.log`, `logcat-ha-stop.log`; полный буфер device logcat ротировался до сохранения).
- **Финальный APK 0.6.0 после переустановки `install -r` (`logcat-ha-final.log`, 11:15:18.570–11:15:25.898):** токен и настройки сохранились, Keystore расшифровал токен: `MCP initialize ok: server=home-assistant version= protocol=2025-11-25` (через 5,9 с от старта) → `tools/list count=7 names=assist_satellite__broadcast,homeassistant__GetLiveContext,intent__HassTurnOn,intent__HassTurnOff,intent__HassCancelAllTimers,light__HassLightSet,llm__GetDateTime` → `Home Assistant MCP connected: server=ha endpoint=https://ha.example.com (token used, not logged)` → `context-snapshot bytes=2741` → Stop `reason=ui_stop_button` чистый; пользователь: «Готово: Слушает, остановил».
- **Состояние после тестов** (`state-final.txt`): `startRequested=false`, нет `isForeground`; `Wake Locks: size=0`; история ACQ/REL: 10:40:19→11:00:06, 11:01:31→11:13:52, 11:15:18→11:15:26; `AndroidRuntime:E` — `FATAL`/tombstone нет; `ha_prefs`: `enabled=true`, `url=https://ha.example.com/api/mcp/assist`, `token_ct` (шифртекст, в отчёте замаскирован), `token_iv`; `test_mcp_prefs`: `enabled=false`. Движок остановлен, интеграция HA остаётся настроенной для следующего запуска.
- **Безопасность:** в `ha_prefs.xml` нет открытого токена — только Base64 шифртекста и IV; ключ в `AndroidKeyStore` (`gigaedge_ha_token_key_v1`); скан всех логов этапа 10 по `Authorization|Bearer|password|passwd|api[_-]?key|secret|token[=:]` — 0 совпадений (`logs/stage-10/secrets-check.txt`); в логах только имена инструментов, сжатые аргументы и усечённые результаты, endpoint только `https://ha.example.com`; аудио не логируется; проверка TLS-сертификата curl/OpenSSL включена (`CURLOPT_CAINFO` = `filesDir/cacert.pem`); Test MCP и HA одновременно не включаются; права в HA приложение не расширяло (после ограничения экспозиции HA сам сократил tools 12 → 7).
- **Доказательства:** `logs/stage-10/verify-summary.md`, `apk-info.txt`, `gradle-build.log`, `cacert.pem`, `logcat-ha-01.log`, `logcat-ha-01-device.log`, `logcat-ha-02-tail.log`, `logcat-ha-stop.log`, `logcat-ha-final.log`, `logcat-ha-final-device.log`, `ha-prefs-redacted.txt`, `state-after-tests.txt`, `state-final.txt`, `secrets-check.txt`.

### Критерий завершения этапа 10

- Телефон подключается к локальному/удалённому Home Assistant по HTTPS через MCP (в примерах — placeholder `https://ha.example.com/api/mcp/assist`) с Long-Lived Access Token; читает датчик температуры (`homeassistant__GetLiveContext` → значение от HA, в том числе после переименования сущности) и управляет только явно разрешённой лампой (`intent__HassTurnOn`/`intent__HassTurnOff` → `light.test_lamp`, `action_done`, лампа включилась и выключилась); токен хранится зашифрованным в Android Keystore, не пишется в логи и не коммитится; Test MCP и HA не включаются одновременно; экран Connect/Disconnect показывает состояние подключения, tools и сущности; при выключенной интеграции запросы к HA не отправляются. **Критерий выполнен.**

### Ограничения этапа 10

- Компактная LLM (контекст 3072 токена) не вмещает сцену при большом числе экспонированных в HA сущностей: при 17 816 байт context-snapshot первые фразы дали `FALLBACK_TEXT` (`LLM context overflow`); рабочее решение по инструкции — держать экспозицию Assist минимальной (в тесте 2,5–2,7 КБ). Приложение не расширяет права/экспозицию HA само.
- Ошибочные сценарии на устройстве отдельно не воспроизводились: неверный/отозванный токен (401), недоступный хост/таймаут 15 с, некорректный URL, пустой токен, отсутствие CA bundle, одновременное включение Test MCP и HA. Они реализованы с понятными ошибками (текст ошибки и код в логе/на экране).
- `resources/templates/list` HA MCP Server не поддерживает (`-32601`), в лог пишется строка уровня E (не влияет на работу); один плановый `resources/read` во время правки экспозиции вернул `-32000`, следующий прошёл успешно.
- Содержимое экрана настроек HA подтверждено пользователем визуально и кодом; машинного UI-дампа нет (`uiautomator` на HyperOS не работает, скриншоты заблокированы `FLAG_SECURE`). Формат строки: «Подключено: https://ha.example.com — home-assistant, protocol 2025-11-25» (HA отдаёт пустую версию сервера).
- В манифесте остаётся `usesCleartextTraffic=true` (для Test MCP и локального http-HA); CA bundle — статический снимок Mozilla от 2026-12-03 в APK, при смене корневых сертификатов потребуется обновление приложения. `INTERNET` и `ACCESS_NETWORK_STATE` запрашиваются с этапа 9.
- Длительный тест 30–60 минут (нагрев/батарея) по-прежнему не выполнялся (пропущен на этапе 8); ошибки аудио-фокуса/разрешений проверены только по коду.

### Итог маршрута

- Этапы 0–10 инструкции пройдены: Android-приложение Giga Edge на POCO M4 Pro 4G работает с локальным движком (wake word «Гига Ёж», GigaAM v4, локальная LLM, TTS), foreground-сервисом, тестовым MCP на virtual_house и настоящим Home Assistant MCP по HTTPS с защищённым хранением токена. Открытыми остаются только рекомендательные проверки: длительный тест 30–60 минут и отдельные негативные сценарии (неверный токен, таймауты, отказ разрешений/аудио-фокуса).

## Этап 1 (0.7.0) — Settings architecture + ручной выбор комнаты

- **Дата:** 2026-12-30
- **Ветка:** `feature/0.7.0-models-monitoring-personalization`
- **База:** `main` / `cb65018` (0.6.1, versionCode 7)
- **Статус:** код и unit-тесты готовы; сборка APK проходит; установка/ручная проверка на POCO ожидает разрешения установки MIUI.

### Изменения

- `app/build.gradle.kts`: исправлен путь к SDK по умолчанию (SDK — сосед репозитория, `../../giga-edge-sdk/build_android_arm64/install` от корня Android-проекта); добавлены только test-зависимости JUnit 4.13.2 и org.json 20240303.
- `settings/AssistantSettings.kt`: единая модель настроек; defaults: `VOICE`, `NORMAL`, continuation выключено, окно 10 с, история выключена, retention 7 дней, noise suppression выключено, wake sensitivity `NORMAL`, комната не задана.
- `settings/SettingsMigration.kt` + `AssistantSettingsRepository.kt`: `assistant_prefs`, строковые значения, `settings_schema_version=1`, безопасный fallback для неизвестных/битых значений, логирование только имён ключей; `ha_prefs`/`test_mcp_prefs`/Keystore не затрагиваются.
- `settings/SettingsActivity.kt` + `res/layout/activity_settings.xml` + строки: выбор комнаты из каталога MCP, отображение сохранённой комнаты без MCP, предупреждение при исчезнувшей комнате, «Обновить список комнат», уведомление о применении после перезапуска.
- `MainActivity.kt` / `activity_main.xml`: кнопка «Настройки ассистента…».
- `homeassistant/RoomCatalog.kt`: разбор структурированного `areas` из `nativeIntegrationInfo`; при отсутствии area_id используется нормализованное имя, `stable_id=false`.
- `homeassistant/RuntimeConfigOverrides.kt`: генерация `function_calling/model/config.gigaedge.mcp.yaml` из upstream `config.yaml` с заменой только `ha_catalog.params.current_room` (outputs mapping `current_room: speaker_room` не затрагивается); исходный `config.yaml` не изменяется; `null` → `current_room: ""`.
- `AssistantService.kt`: перед запуском Test MCP/HA генерируется runtime-config комнаты из `AssistantSettingsRepository`; ошибка подготовки конфига даёт понятную ошибку запуска.
- `native_engine.cpp`: `McpInfo`/`nativeIntegrationInfo` получили `areas: [{id,name,stable_id}]` из `areas:` строк context-snapshot; для MCP выбирается `config.gigaedge.mcp.yaml`, если он есть, иначе upstream `config.yaml`; при парсинге учитываются только `areas:` соответствующего snapshot.
- `AndroidManifest.xml`: `SettingsActivity` зарегистрирована как неэкспортируемая.

### Проверки

- `gradlew.bat testDebugUnitTest --console=plain` → **BUILD SUCCESSFUL**, 17 тестов, 0 failures/errors:
  - `RoomCatalogTest` — 5;
  - `RuntimeConfigOverridesTest` — 6;
  - `SettingsMigrationTest` — 6.
- `gradlew.bat assembleDebug --console=plain` (без `-PgigaEdgeInstallDir`) → **BUILD SUCCESSFUL**.
- Локальный APK: `app/build/outputs/apk/debug/app-debug.apk`, 51 883 847 байт, SHA-256 `FF96F8D1F464D323E50C90D822B96FDA2B523C95D398DB4D49B9EEBD46BB5FE1`, versionCode 7 / versionName 0.6.1 (версия релиза будет поднята на финальном этапе).
- Логи: `logs/stage-01/test.log`, `gradle-test-build.log`, `gradle-build.log`.

### POCO / ручная проверка

- Пользователь разрешил переустановку (токен HA вводится вручную). Старый APK 0.6.1 был удалён, модели (`/sdcard/Android/data/com.gigaedge.android/files/model`, 80 файлов, 632 347 436 байт) предварительно сохранены на ПК и восстановлены на телефоне.
- Установка нового локального APK через `adb install`/`pm install` не прошла: `INSTALL_FAILED_USER_RESTRICTED: Install canceled by user` — телефон заблокирован/MIUI требует подтверждения установки. Нужно разблокировать телефон и разрешить установку (или включить «Установка через USB» в параметрах разработчика), после чего повторить установку и тесты комнаты на POCO.
- Не проверено на устройстве: отображение `areas` в Test MCP/HA, применение комнаты в фразе без помещения, приоритет явно названной комнаты, local mode. Требуется после установки APK.

### Ограничения / замечания

- В context-snapshot приходят только имена areas, без стабильного `area_id`; используется нормализованный id с `stable_id=false`.
- Для явного управления `current_room` требуется файл `config.gigaedge.mcp.yaml` рядом с `function_calling/model/config.yaml`; при обновлении модели его нужно перегенерировать (будет учтено в Model Manager).
### POCO — результаты проверки Этапа 1

- После включения на телефоне «Установка через USB» и «Отладка по USB (Настройки безопасности)»:
  - `adb install -r app-debug.apk` → `Success`;
  - установлен пакет `com.gigaedge.android` (versionCode 7 / 0.6.1, наш Stage 1 build);
  - `pm grant RECORD_AUDIO` и `POST_NOTIFICATIONS` выполнены успешно;
  - модели на месте: 80 файлов, 604 МиБ, 8 каталогов верхнего уровня.
- **Test MCP (`virtual_house`, `http://192.168.1.237:8124/api/mcp/assist`):**
  - на ПК запущен `house.py --host 0.0.0.0 --port 8124` (default `lake_house`);
  - приложение подключилось: `MCP initialize ok: server=virtual-house version=1 protocol=2025-11-25`, `tools/list count=13`, `resources/read homeassistant://assist/context-snapshot bytes=5890`;
  - `MainActivity` → «Настройки ассистента…» (кнопка через UI) открыла `SettingsActivity`;
  - экран показал: `Каталог комнат получен из MCP: 8.`, Spinner содержит «Не задавать комнату» и 8 комнат (`Гостиная`, `Кухня`, `Ванная`, `Спальня`, `Гараж`, `Прихожая`, `Кабинет`, `Детская`); сохранённых комнат и предупреждений нет.
- **Выбор и сохранение комнаты:**
  - в Spinner выбрана `Кухня`, нажато «Сохранить комнату»;
  - записан `assistant_prefs.xml`: `settings_schema_version=1`, `room_id=кухня`, `room_name=Кухня`, `reply_style=NORMAL`, `conversation_continuation_enabled=false`, `conversation_window_seconds=10`, `reply_output_mode=VOICE`, `wake_sensitivity=NORMAL`, `command_history_enabled=false`, `command_history_retention_days=7`, `noise_suppression_enabled=false`;
  - UI показал предупреждение: «Настройка комнаты сохранена. Изменение вступит в силу после перезапуска ассистента (Остановить → Запустить).»;
  - до перезапуска `config.gigaedge.mcp.yaml` оставался с `current_room: ""` (как и задумано), после Stop/Start сгенерирован заново: `current_room: "Кухня"`; в logcat: `part function_calling registered (Stage 9 Test MCP, config.gigaedge.mcp.yaml)`.
- **Local mode с сохранённой комнатой:**
  - Test MCP выключен, перезапуск движка: `model is ready: ... (local dialogue, no MCP, no tools)`, `config.local_dialogue.yaml`; сеть/MCP не используются; комната не ломает запуск.
- **Экран настроек без MCP:**
  - после остановки движка и выключения Test MCP экран показывает: «MCP не подключён. Показана последняя сохранённая комната; список комнат появится после подключения к Test MCP или Home Assistant.» и «Сохранённая комната: Кухня».
- **Не проверено на POCO:** голосовые фразы (включая приоритет явно названной комнаты над `current_room`), Home Assistant MCP (пользователь вводит токен сам), сценарий исчезновения комнаты из каталога.
- **Очистка тестового состояния:** `assistant_prefs` и `test_mcp_prefs` удалены через `run-as` (тестовые настройки не остаются у пользователя); приложение остановлено, `virtual_house` остановлен; модели и APK сохранены на телефоне. Пользователь вводит HA-токен самостоятельно.
- **Артефакты:** `logs/stage-01/test.log`, `gradle-test-build.log`, `gradle-build.log`, `settings-ui-catalog.xml`, `spinner-options.xml`, `settings-ui-after-save.xml`, `settings-ui-offline.xml`, `main-ui-initial.xml`, `test_mcp_prefs.xml`, `test_mcp_prefs_off.xml`.
## Этап 2 (0.7.0) — Режимы VOICE / BEEP / SILENT и ReplyOutcome

- **Дата:** 2026-12-30
- **Ветка:** `feature/0.7.0-models-monitoring-personalization`
- **База:** `cfc1c81`
- **Статус:** код, unit-тесты и сборка готовы; на POCO проверены выбор режима и состав feature/part при запуске движка. Акустические проверки (реальные голосовые циклы, слышимость сигналов, clarification follow-up в BEEP/SILENT) требуют ручного голосового теста.

### Изменения

- `dialogue/ReplyOutcome.kt`: `SUCCESS`, `ERROR`, `CLARIFICATION`, `UNKNOWN`.
- `audio/BeepPattern.kt`: централизованные паттерны (все ≤200 мс, чтобы совпадать с `tail_ms=200` у `tts_stub`):
  - SUCCESS — один тон 880 Гц / 100 мс;
  - ERROR — два низких нисходящих тона 440→330 Гц (60+30+60 мс);
  - CLARIFICATION — два восходящих тона 660→880 Гц (60+25+60 мс);
  - UNKNOWN — без сигнала.
- `audio/BeepPlayer.kt`: фоновый проигрыватель тонов через `AudioTrack` (16 кГц mono PCM16, `USAGE_ASSISTANCE_SONIFICATION`, fade 5 мс, безопасный `close()`), независимый от TTS-потока.
- `audio/ReplyOutputController.kt`: маршрутизация по `ReplyOutputMode` — VOICE ничего не меняет (TTS-путь), BEEP проигрывает сигнал и просит заглушить микрофон на `длительность + 50 мс`, SILENT не издаёт звук; интерфейс `BeepSink` для unit-тестов.
- `NativeEngine.kt` / `NativeRuntimeController.kt`: в `nativeCreate` передан `replyOutputMode`; добавлено событие `outcome` (JNI `nativePollEvent`); TTS-поток запускается только в VOICE; добавлен `suppressInputFor(ms)`; лог `engine start: reply_mode=...`.
- `AssistantService.kt`: загружает `AssistantSettings.replyOutputMode` перед стартом, передаёт режим в native, применяет `ReplyOutputController` по событию `outcome`, обновляет `Snapshot.replyOutcome`, закрывает `BeepPlayer` при уничтожении сервиса.
- `native_engine.cpp`:
  - `Engine::Create(..., reply_output_mode)`: VOICE оставляет `tts` part/feature; BEEP/SILENT пропускают `tts` part и feature (`part tts skipped (reply output mode ...)`), поэтому core использует штатный `offline_assistant.tts_stub` (`tts=0`), `speech_synthesized`/`reply_played` продолжают формироваться без TTS-инференса;
  - `SessionOutcome`: `AssistantSessionEvent.listen_again` → `CLARIFICATION`; `tool_error_in_turn_` (MCP `tools/call` с `isError=true` или transport error) → `ERROR`; `FALLBACK_TEXT`/`FALLBACK_RULES` или непустой `reason` → `ERROR`; `ASSISTANT`/`RULES` без ошибки → `SUCCESS`; `reset`/`dropped`/`cancelled`/`no query` без текста не дают outcome; иначе `UNKNOWN`;
  - в лог добавлено `listen_again=%d` и `session outcome: ...` (без текста ответа);
  - `ReplyOutcome` не определяется по тексту ответа.
- `SettingsActivity.kt` + `activity_settings.xml` + `strings.xml`: секция «Режим ответа» (Голосовой ответ / Сигналы / Без звука), легенда сигналов, сохранение в `assistant_prefs`; при активном движке показывается уведомление о необходимости перезапуска.

### Проверки

- `gradlew.bat testDebugUnitTest assembleDebug --console=plain` → **BUILD SUCCESSFUL**.
- Unit-тесты: **26**, 0 failures/errors:
  - `BeepPatternsTest` — 5 (структура/длительность/направление тонов, UNKNOWN без сигнала);
  - `ReplyOutputControllerTest` — 4 (VOICE/SILENT без сигнала, BEEP + mute с grace, UNKNOWN, close);
  - ранее 17 тестов Этапа 1 без регрессий.
- APK: `app/build/outputs/apk/debug/app-debug.apk`, 51 885 899 байт, SHA-256 `D29098242AE24CEBE84551DE72143A5FBB289961C6D028231E7B81756AD1031C`.
- Логи: `logs/stage-02/gradle-test-build.log`, `logcat-voice.log`, `logcat-beep.log`, `logcat-silent.log`.

### POCO — результаты проверки Этапа 2

- `adb install -r app-debug.apk` → `Success`, модели сохранены (604 МиБ).
- `SettingsActivity`: выбор BEEP и SILENT через RadioButton сохраняется в `assistant_prefs` (`reply_output_mode` = `BEEP` / `SILENT`).
- **VOICE:** `engine start: ... reply_mode=VOICE`; `part tts registered`; `model is ready: ... tts=1`; TTS-поток запускается — путь 0.6.1 сохранён (сам голосовой цикл не воспроизводился).
- **BEEP:** `reply_mode=BEEP`; `part tts skipped (reply output mode BEEP)`; `model is ready: ... tts=0`; TTS-поток не запускается.
- **SILENT:** `reply_mode=SILENT`; `part tts skipped (reply output mode SILENT)`; `model is ready: ... tts=0`; TTS-поток не запускается.
- На старте движка событие сброса `session reply: source=NONE reason='reset' ... listen_again=0` не породило `session outcome` — ложного сигнала на служебный reset нет.
- **Не проверено на POCO (требуется ручной голосовой тест):** реальные 10 циклов VOICE/BEEP/SILENT, слышимость трёх разных сигналов BEEP, отсутствие ложной активации от beep, clarification follow-up в BEEP/SILENT (граф использует tts_stub), ERROR при ошибке MCP/LLM. Для голосового ввода нужен реальный пользователь или отдельный тестовый ввод фразы.
- Тестовые prefs после проверки удалены; приложение остановлено; модели на месте.

### Ограничения

- В BEEP/SILENT `tts_stub` формирует `reply_played` через `tail_ms=200`; поэтому все сигналы уложены в ≤200 мс, а mute микрофона — на длительность сигнала + 50 мс. При изменении паттернов это ограничение нужно перепроверять.
- Ошибка MCP-инструмента определяется по структурированному `tools/call` `isError=true` или transport error; сырой payload в логи/историю не сохраняется.
## Этап 3 (0.7.0) — Продолжение диалога и ReplyStyle

- **Дата:** 2026-12-30
- **Ветка:** `feature/0.7.0-models-monitoring-personalization`
- **База:** `5b4c5ea`
- **Статус:** код, unit-тесты, сборка и проверка генерации/выбора конфигов на POCO выполнены. Реальный голосовой сценарий продолжения диалога и влияние стиля на ответы требуют ручного голосового теста.

### Изменения

- `dialogue/ReplyStylePrompts.kt`: системные инструкции SHORT / NORMAL / DETAILED; не добавляются в user message.
- `dialogue/ConversationWindowController.kt`: монотонный deadline окна (clockMs инжектируется, в сервисе `SystemClock.elapsedRealtime()`), remainingSeconds с округлением вверх, одноразовое consumeExpired.
- `homeassistant/RuntimeConfigOverrides.kt`:
  - общий params-aware `replaceParamInNode` (не задевает outputs-строки и другие узлы);
  - `config.gigaedge.mcp.yaml` — `current_room` + ReplyStyle в `persona_system_prompt.params.default` и всех `prompts` (исходный текст персонажа/комнаты сохраняется);
  - `config.gigaedge.local.yaml` — `request.params.system_prompt` = инструкция ReplyStyle;
  - `config.gigaedge.continuation.yaml` — `session_timer.params.timer = max(140, windowSeconds*20 + 140)` (5с→240, 10с→340, 20с→540 тиков); при выключенном продолжении файл удаляется;
  - исходные `config.yaml` / `config.local_dialogue.yaml` не изменяются; запись атомарная через `.tmp`.
- `NativeEngine.kt` / `NativeRuntimeController.kt` / `native_engine.cpp`:
  - `offline_assistant` выбирает `config.gigaedge.continuation.yaml`, если он есть, иначе `config.yaml` (лог с именем конфига);
  - local `function_calling` выбирает `config.gigaedge.local.yaml`, если он есть;
  - добавлены одноразовые флаги `manual_activation` / `cancel_session`, передаваемые в audio-тик (`nativeRequestManualActivation` / `nativeRequestCancelSession`);
  - `wake` теперь различает `manual` и `word`, чтобы окно продолжения не закрывалось собственным manual-стартом.
- `AssistantService.kt`:
  - при старте генерирует нужные runtime-конфиги (local/MCP room+style и continuation timer); ошибка подготовки даёт понятную ошибку запуска;
  - после `ReplyOutcome.SUCCESS` и завершения вывода открывает окно продолжения (VOICE — после `onTtsStopped`, BEEP — после сигнала + 50 мс, SILENT — сразу), отправляет `manual_activation`, ведёт countdown в `Snapshot.continuationRemainingSeconds`, по истечении отправляет `cancel_session`;
  - окно закрывается при новом transcript/wake word/ошибке/остановке; `manual` wake не закрывает окно; clarification (`listen_again`) не перехватывается — follow-up остаётся за graph;
  - при выключенном continuation окно не открывается, generated continuation config удаляется.
- `MainActivity.kt` + `activity_main.xml`: строка «Продолжение диалога · осталось N с» видна только при реально открытом окне.
- `SettingsActivity.kt` + `activity_settings.xml` + строки: секции «Стиль ответов» (Кратко/Обычный/Подробно) и «Продолжение диалога» (CheckBox + окно 5/10/20 с, по умолчанию выключено), уведомления о применении после перезапуска.

### Проверки

- `gradlew.bat testDebugUnitTest assembleDebug --console=plain` → **BUILD SUCCESSFUL**.
- Unit-тесты: **36**, 0 failures/errors:
  - `ConversationWindowControllerTest` — 5 (deadline, округление, expiry один раз, close, reopen, неположительное окно);
  - `RuntimeConfigOverridesTest` — 11 (room, MCP/local style, continuation timer, атомарные derived-файлы, удаление continuation override, исходники неизменны);
  - ранее 20 тестов Этапов 1–2 без регрессий.
- APK: `app/build/outputs/apk/debug/app-debug.apk`, 51 888 907 байт, SHA-256 `6EE043FB1FF5F6CBFC0001AB27158ED0D4D3973784A4F512C2575EEA89434B1D`.
- Логи и артефакты: `logs/stage-03/gradle-test-build.log`, `logcat-default.log`, `logcat-continuation-20.log`, `logcat-continuation-off.log`, `logcat-mcp-style.log`, `generated-mcp-config.yaml`, `settings-ui-continuation.xml`, `continuation-spinner.xml`.

### POCO — результаты проверки Этапа 3

- `adb install -r` прошёл, модели сохранены (604 МиБ).
- **Defaults:** `reply_style=NORMAL`, `continuation=false`; local mode: `runtime configs prepared: room_selected=false, reply_style=NORMAL, continuation=false`; создан `config.gigaedge.local.yaml`, `system_prompt` содержит инструкцию NORMAL; `part function_calling registered (Stage 7 local dialogue, config.gigaedge.local.yaml)`; `part offline_assistant registered (config.yaml)` (continuation override отсутствует).
- **Включение продолжения через UI:** CheckBox + Spinner 20 секунд → в `assistant_prefs` `conversation_continuation_enabled=true`, `conversation_window_seconds=20`; при старте создан `config.gigaedge.continuation.yaml` с `session_timer timer: 540`, в логе `part offline_assistant registered (config.gigaedge.continuation.yaml)`.
- **Выключение продолжения:** `continuation=false`; ранее созданный `config.gigaedge.continuation.yaml` удалён, native использовал `config.yaml`, лог `part offline_assistant registered (config.yaml)`.
- **Test MCP + ReplyStyle:** `virtual_house` на `192.168.1.237:8124`; сгенерирован `config.gigaedge.mcp.yaml` (14 274 байта): `current_room` outputs `speaker_room` сохранён, `params.current_room: ""`, `persona_system_prompt.default` и все 4 `prompts` содержат инструкцию NORMAL; native использовал `config.gigaedge.mcp.yaml`, MCP подключился (`tools/list count=13`, `context-snapshot bytes=5890`).
- **Не проверено голосом на POCO:** реальный цикл «ответ → окно → следующая команда без Wake Word», истечение окна и возврат к Wake Word, приоритет clarification follow-up, фактическое изменение формулировок ответов SHORT/NORMAL/DETAILED и сохранение tool calls. Нужен ручной голосовой тест.
- **Очистка:** тестовые `assistant_prefs`/`test_mcp_prefs` удалены, `virtual_house` остановлен, приложение остановлено; установлен финальный APK Этапа 3, модели на месте.

### Ограничения

- Включение продолжения требует перезапуска ассистента: `session_timer` и системный prompt читаются при создании Runtime.
- Общее окно открывается только после `ReplyOutcome.SUCCESS`; при `CLARIFICATION` работает штатный graph follow-up (`listen_again` + `reply_played`).
- В BEEP окно открывается после сигнала + 50 мс; в VOICE — после освобождения TTS AudioTrack (`onTtsStopped`).
- Если окно продолжения истекло, клиент отправляет `cancel_session`; при этом незавершённая фраза, начатая в последний момент окна, может быть отменена.
## Этап 4 (0.7.0) — Чувствительность Wake Word

- **Дата:** 2026-12-30
- **Ветка:** `feature/0.7.0-models-monitoring-personalization`
- **База:** `eee87f3`
- **Статус:** реальный threshold/sub_threshold spotter управляется пресетами LOW/NORMAL/HIGH через runtime override; диагностика score/событий работает на POCO. Полная калибровка (30 попыток на пресет в тишине и с шумом) не выполнена — нужен ручной голосовой тест.

### Исследование spotter

- `spotter/model/config.yaml`: узел `event_generator`, `classes` с `hotword: wake`, `threshold: 0.518`, `sub_threshold: 0.518` (upstream), `hotword: background` — 2.0; защита от повторов — `wake_quiet_timer` (12 тиков) в самом spotter-графе.
- threshold задаётся только в config при создании graph; runtime setter-а нет. Поэтому используется app-managed `config.gigaedge.spotter.yaml`, который генерируется до старта Runtime; под активным Runtime конфиг не меняется, UI сообщает о необходимости перезапуска.
- output `events_spotter` имеет тип `std::vector<SpotterEvent>` (batch of batches) и содержит события класса `wake` на каждом тике, включая `event_type=NONE` с сырым score ниже порога; на этой основе сделана диагностика без записи аудио.

### Изменения

- `wake/WakeSensitivityThresholds.kt`: `LOW=0.60`, `NORMAL=0.518` (поведение 0.6.1), `HIGH=0.48`; `effectiveThreshold` учитывает валидный `wakeThresholdOverride` (>0 и finite).
- `homeassistant/RuntimeConfigOverrides.kt`: `applySpotterThresholds` меняет только `threshold`/`sub_threshold` класса `wake` в узле `event_generator`, не затрагивая `background` и `features`; `ensureSpotterSensitivityConfig` атомарно пишет `config.gigaedge.spotter.yaml`, исходный `config.yaml` не изменяется.
- `native_engine.cpp`: `spotter` регистрируется с `config.gigaedge.spotter.yaml`, если файл есть; подписка на `events_spotter` (`std::vector<SpotterEvent>`) сохраняет последний score/тип/время в атомики; JNI `nativeGetWakeDiagnostics` возвращает JSON `{available, has_value, score, event, age_ms}` (аудио не пишется, score не логируется).
- `NativeEngine.kt`, `NativeRuntimeController.kt`, `AssistantService.kt`: генерация spotter override при старте, лог `wake_sensitivity=..., wake_threshold=...`, метод `wakeDiagnostics()`.
- `SettingsActivity.kt` + `activity_settings.xml` + `strings.xml`: карточка «Чувствительность Wake Word» (LOW/NORMAL/HIGH, показ порогов и текущего применённого, сообщение о перезапуске) и карточка «Диагностика Wake Word» (CheckBox «Показывать score детектора», опрос 2 раза/с только при включённом чекбоксе и запущенном движке, строка «Сигнал spotter: score … · событие … · N с назад · порог …»).
- `wake/WakeDiagnostics.kt`: парсер JSON и проверка свежести.

### Проверки

- `gradlew.bat testDebugUnitTest assembleDebug --console=plain` → **BUILD SUCCESSFUL**.
- Unit-тесты: **50**, 0 failures/errors:
  - `RuntimeConfigOverridesTest` — 16 (+5 тестов spotter: только wake-класс, форматирование, ошибки, derived-файл);
  - `WakeSensitivityThresholdsTest` — 4; `WakeDiagnosticsTest` — 5;
  - остальные тесты Этапов 1–3 без регрессий.
- APK: `app/build/outputs/apk/debug/app-debug.apk`, 51 948 963 байт, SHA-256 `540EDC0B2FE0D19DBCC3AA8C52B9434DFDF4FA31BC83A96D6ECF89716050CEC7`.
- Логи и артефакты: `logs/stage-04/` (`gradle-test-build.log`, logcat default/HIGH/BEEP/SILENT, sweep 0.46/0.48/0.50, `native-crash-events-spotter.log`, UI XML `s4*.xml`).

### POCO — результаты проверки Этапа 4

- Первая сборка на устройстве выявила native crash `Cannot cast data for output: events_spotter` (подписка была объявлена как `SpotterEvent` вместо `std::vector<SpotterEvent>`); исправлено, лог сохранён в `logs/stage-04/native-crash-events-spotter.log`. После исправления крашей нет.
- **Defaults:** `wake_sensitivity=NORMAL, wake_threshold=0.518`; создан `config.gigaedge.spotter.yaml` с `threshold: 0.518` / `sub_threshold: 0.518`; лог `part spotter registered (config.gigaedge.spotter.yaml)`; оригинальный `config.yaml` не изменился (md5 `cb404a251e8faca140cc4c8427c02cac`).
- **UI:** «Порог spotter: низкая 0.600 · обычная 0.518 · высокая 0.480. Сейчас применяется: 0.518.»; выбран NORMAL; переключатель диагностики по умолчанию выключен, текст «Диагностика выключена.».
- **Выбор HIGH через UI:** `wake_sensitivity=HIGH` в `assistant_prefs`, статус «Чувствительность Wake Word сохранена. Изменение вступит в силу после перезапуска ассистента…». После force-stop и повторного запуска: `wake_sensitivity=HIGH, wake_threshold=0.480`; `config.gigaedge.spotter.yaml` содержит `threshold: 0.48` / `sub_threshold: 0.48`, native использует его; радио HIGH сохраняется после перезапуска.
- **Диагностика:** `wake diagnostics subscribed to events_spotter`; после включения чекбокса на запущенном движке экран показывает «Сигнал spotter: score 0.414 · событие NONE · 0 с назад · порог 0.518» (реальный score из SDK). `uiautomator dump` при включённой диагностике сначала падал `could not get idle state` из-за обновления текста на каждом 100-мс снапшоте; обновление перенесено на фазовые переходы и 500-мс таймер, после чего дампы работают.
- **BEEP и SILENT:** `part spotter registered (config.gigaedge.spotter.yaml)`, `wake diagnostics subscribed to events_spotter`, `part tts skipped (reply output mode BEEP/SILENT)`; процесс жив, крашей нет. Акустическая проверка детекции в этих режимах не выполнялась.
- **Наблюдения по фоновому шуму (не замена калибровке):** при пороге 0.44 за ~30 с зафиксировано 6+ ложных `session started: activation=word`; 0.46 — 1 за ~24 с; 0.48, 0.50 и 0.518 — 0 за ~24–26 с в той же комнате без контролируемой речи. Поэтому `HIGH` уменьшен с 0.44 до 0.48 (проверки 0.46–0.50 выполнялись через `wake_threshold_override` в `assistant_prefs`).
- **Не проверено голосом на POCO:** 30 wake-попыток на каждый пресет в тишине и при умеренном фоновом шуме, false accept / false reject rate, реальный hit/miss для LOW/NORMAL/HIGH. Значения `LOW=0.60` и `HIGH=0.48` остаются предварительными до ручной голосовой калибровки.
- **Очистка:** тестовые `assistant_prefs`/`test_mcp_prefs` и derived `config.gigaedge.*.yaml` удалены, приложение остановлено, модели на месте (604 МиБ), установлен финальный APK Этапа 4.

### Ограничения

- Порог применяется только при создании Runtime (перезапуск ассистента); изменить порог у активного Runtime нельзя.
- Детектор работает в BEEP/SILENT (spotter остаётся в графе), но акустически это не проверено.
- Диагностика показывает последний сырой score класса `wake` (включая `NONE` ниже порога), а не только срабатывания; история не хранится.
- Калибровочные значения требуют ручной голосовой проверки по методике ТЗ (9.4/9.5).
## Этап 5 (0.7.0) — Диагностика

- **Дата:** 2026-12-30
- **Ветка:** `feature/0.7.0-models-monitoring-personalization`
- **База:** `0e66a96`
- **Статус:** экран диагностики, typed native/Kotlin события, latency recorder, системные метрики, очистка и безопасный JSON-экспорт реализованы и проверены на POCO (кроме голосовых задержек и полного 30–60-минутного soak-теста). `llm_first_token_ms` и `noise_processing_ms` честно показываются как N/A.

### Изменения

- `diagnostics/DiagnosticModels.kt`: список метрик (`wake_word_event_delivery_ms`, `asr_ms`, `llm_total_ms`, `llm_first_token_ms`, `mcp_connect_ms`, `mcp_call_ms`, `reply_total_ms`, `tts_prepare_ms`, `tts_playback_ms`, `beep_playback_ms`, `noise_processing_ms`), typed `DiagnosticEvent` (latency/error) и `NativeDiagnosticParser` JSON из native event queue (kind=`diag`).
- `diagnostics/DiagnosticsRecorder.kt`: потокобезопасный in-memory recorder: события за 15 минут (до 2000), агрегаты latency (p50/p95/mean/min/max/count, линейная интерполяция по рангу), счётчики ошибок, минутные агрегаты (до 720 минут), `clear()`.
- `diagnostics/SystemMetrics.kt`, `SystemMetricsCollector.kt`, `DiagnosticsFormatter.kt`:
  - PSS (`Debug.MemoryInfo`/`ActivityManager`), Java heap used/max, native heap allocated — раздельно;
  - CPU процесса по дельте `Process.getElapsedCpuTime()` и `SystemClock.elapsedRealtime()`, формула `100 * ΔCPU_ms / Δwall_ms / cpu_cores`, вывод числа ядер и нормализации;
  - thermal status через `PowerManager.currentThermalStatus` только как severity-текст (`Нормальная`/`Умеренная`/`Высокая`/`Критическая`/`Недоступно`), без выдуманных градусов;
  - заряд и ток батареи (`BATTERY_PROPERTY_CURRENT_NOW`, значения `MIN_VALUE`/`0`/вне ±15 А → N/A), изменение заряда за интервал как приблизительная системная оценка;
  - uptime процесса и сервиса, состояние Runtime/AudioRecord/AudioTrack, входной формат 16 кГц mono PCM16, режим ответа и шумоподавление;
  - `SystemMetricsStore`: кольцевой буфер 15 минут (до 400 выборок) + минутные агрегаты.
- `diagnostics/ModelManifestReader.kt`: версии core и частей модели из локального `meta.json`/`config.yaml` (без абсолютных путей).
- `diagnostics/DiagnosticsExporter.kt`: allowlist JSON-отчёт (schema 1): app, device (без IP/MAC/serial), версии Runtime/модели, feature config без секретов, системные current/summary/minute агрегаты, latency по всем метрикам (p50/p95/mean/min/max/count, count=0 и note для недоступных), errors, последние 50 событий; без токенов/URL/аудио/transcript/MCP args/results.
- `diagnostics/DiagnosticsActivity.kt`, `DiagnosticsChartView.kt`, `DiagnosticsExportProvider.kt`, `res/layout/activity_diagnostics.xml`: экран с системными метриками, live-графиком CPU/PSS, задержками, событиями/ошибками, кнопками «Обновить сейчас», «Очистить диагностику», «Экспорт JSON» (preview категорий → файл в `cache/diagnostics_exports` → системный Sharesheet через собственный read-only ContentProvider). Sampling 2.5 с на фоновом executor только при открытом экране.
- `native_engine.cpp`: typed `diag` события в существующей native event queue: `asr_ms` (session STARTED → transcript), `reply_total_ms` (transcript → semantic reply), `wake_word_event_delivery_ms` (raw spotter ACTIVATION → session STARTED, не выдается за инференс), `llm_total_ms` (finished `TurnTrace.ms` из `assistant_result`, дедуп по request_id), `mcp_connect_ms` (initialize+tools/list handshake), `mcp_call_ms` (каждый `tools/call`, tool name/ok/error_code без args/results), `tts_prepare_ms` (semantic reply → первый TTS chunk; только VOICE); `mcp_connect_failed`/`mcp_call_error_<code>`/`runtime_tick_failed` как error codes.
- `NativeRuntimeController.kt`: событие `diag` → parser → listener; `onTtsPlaybackCompleted` считает реальную длительность PCM, записанного в AudioTrack (`tts_playback_ms`).
- `BeepPlayer.kt`: `onPlaybackFinished` измеряет фактическую длительность сигнала (`beep_playback_ms`, только BEEP).
- `AssistantService.kt`: владелец `DiagnosticsRecorder` (живёт вместе с сервисом), запись `engine_error` при ошибке движка/запуска, API `diagnosticsSnapshot()`, `clearDiagnostics()`, uptime сервиса.
- `MainActivity.kt` + `activity_main.xml`: кнопка «Диагностика…»; `AndroidManifest.xml`: `DiagnosticsActivity`, `DiagnosticsExportProvider`.

### Проверки

- `gradlew.bat testDebugUnitTest assembleDebug --console=plain` → **BUILD SUCCESSFUL**.
- Unit-тесты: **73**, 0 failures/errors (+23 к Этапу 4):
  - `DiagnosticsRecorderTest` — 7 (p50/p95/mean/min/max/count, ошибки, 15-мин окно событий, минутные агрегаты, невалидные значения, clear);
  - `NativeDiagnosticParserTest` — 4; `SystemMetricsTest` — 6; `ModelManifestReaderTest` — 3; `DiagnosticsExporterTest` — 3 (включая запрет секретов/аудио/transcript/arguments и count=0 для недоступных метрик);
  - прежние тесты Этапов 1–4 без регрессий.
- APK: 52 014 516 байт, SHA-256 `97BD50180AB715A4566D99FBE509BFD6D378A74B2520E71A82EC2762C0039017`.
- Логи и артефакты: `logs/stage-05/` (`gradle-test-build.log`, UI XML `s5-*.xml`, скриншоты `diag-*.png`, `export-error-state.json`, `export-final-local.json`).

### POCO — результаты проверки Этапа 5

- Установлен финальный APK, модели на месте (604 МиБ); тестовые prefs и override-конфиги после проверки удалены.
- **Экран диагностики (движок остановлен):** реальные значения PSS ≈72 МБ, Java heap 3.9/256 МБ, native heap 29.9 МБ, CPU 0.5% (8 ядер, после второго замера), thermal `Нормальная`, заряд 100%, ток батареи `N/A (датчик недоступен)`, изменение заряда `0% за 5 с`, uptime процесса/сервиса, `Runtime: остановлен`, AudioRecord/AudioTrack не активны, входной формат, VOICE, шумоподавление выключено, история окна и live-график CPU/PSS (скриншот `diag-scrolled.png`).
- **Движок запущен (Test MCP virtual_house):** PSS ≈704 МБ, native heap ≈738 МБ, CPU 11.7% (нормировано на 8 ядер), thermal `Нормальная`, `Runtime: слушает`, `AudioRecord: 16 кГц, моно, PCM16 — активен`, сервис uptime растёт; системные метрики обновляются без блокировки движка.
- **Реальная native-задержка:** `mcp_connect_ms` = 143.1 мс (n=1) для handshake initialize+tools/list; UI показывает `p50/p95/mean/min/max`, в событиях `[native] latency mcp_connect_ms = 143.1 мс mode=test_mcp,ok=true`.
- **Ошибка движка:** при недоступном Test MCP (сервер ещё не слушал) записан код `engine_error × 1`; UI показывает `Ошибки: engine_error × 1` и событие `[kotlin] error engine_error`; в экспортированном JSON `errors: {"engine_error": 1}`.
- **Экспорт:** preview со списком включаемых/исключаемых категорий показан; после подтверждения создан `cache/diagnostics_exports/gigaedge-diagnostics-*.json`, открылся системный `MiuiChooserActivity`; JSON содержит schema 1, app 0.6.1 (7, debuggable), устройство Xiaomi 2201117PG/API 33/arm64-v8a, версии core (`offline_assistant.core.oss.1.0.0`, lib 1.34) и всех 6 частей, feature config (threshold 0.518 после округления, `mcp_mode=local_configured`/`test_mcp`), system current/summary, latency со всеми ключами (count=0 + note для `llm_first_token_ms`, `noise_processing_ms`), errors, recent_events. Проверка по запрещённым фрагментам (`http://`, `https://`, `Bearer`, `Authorization`, `transcript`, `pcm`, `wav`, `arguments`, `192.168.1`, `ssid`) — чисто.
- **Очистка:** диалог подтверждения → статус «Диагностика очищена.», события и latency обнулены, каталог `cache/diagnostics_exports` удалён.
- **Кнопка «Обновить сейчас»** запускает внеочередной замер; крашей и утечек AudioRecord/сервиса нет.
- **Не проверено на POCO:** реальные голосовые задержки `wake_word_event_delivery_ms`, `asr_ms`, `llm_total_ms`, `reply_total_ms`, `tts_prepare_ms`, `tts_playback_ms`, `beep_playback_ms` и `mcp_call_ms` (не выполнялся голосовой цикл/LLM/tool call; пути инструментированы и покрыты unit-тестами парсера/агрегации/экспорта). Не выполнен полный soak-тест 30–60 минут с экраном и без экрана; зафиксированы только краткие baseline-наблюдения выше.
- **Ограничения:** `llm_first_token_ms` — SDK не отдаёт timestamp первого токена; `noise_processing_ms` — Enhance появится на Этапе 8; ток батареи на POCO недоступен; системные метрики снимаются только при открытом экране диагностики, recorder задержек живёт вместе с `AssistantService` и очищается при его остановке.
## Этап 6 (0.7.0) — Журнал команд

- **Дата:** 2026-12-30
- **Ветка:** `feature/0.7.0-models-monitoring-personalization`
- **База:** `fde2d65`
- **Статус:** SQLite-журнал (opt-in, по умолчанию выключен), retention 1/7/30 дней, лимит 5000 записей, экран списка/деталей/фильтров/удаления, экспорт JSON/CSV через Sharesheet и privacy audit выполнены. На POCO проверены схема БД, retention/overflow, список/детали/фильтры/удаление/очистка/экспорт на подготовленной БД; живая запись из голосового interaction требует ручного голосового теста.

### Изменения

- `history/CommandHistoryEntry.kt`: доменная модель (id, timestamp_utc, user_text, assistant_text, result_type SUCCESS/ERROR/CLARIFICATION/UNKNOWN, execution_mode LOCAL/TEST_MCP/HA_MCP, room_name, wake_source WAKE_WORD/MANUAL/FOLLOW_UP, total/asr/llm/mcp/output latency nullable, tool_names, error_code) и `CommandHistorySanitizer`: лимиты user_text 512 / assistant_text 1024 / room 200 / error_code 64, до 10 имён tools по 64 символа, строгая валидация error_code (только `[A-Za-z0-9_.:-]`), нормализация переводов строк/NUL, `retentionCutoffMs` 1/7/30 дней.
- `history/CommandHistoryDatabase.kt`: `SQLiteOpenHelper` (`command_history.db`, version 1) с таблицей `command_history` и индексами по `timestamp_utc` и `result_type`.
- `history/CommandHistoryRepository.kt`: единственный фоновый executor для всех операций с БД; `recordAsync` (insert + retention + лимит 5000 в одной транзакции), `enforceRetentionAsync`, `queryAsync` с параметризованными фильтрами result_type/execution_mode, `deleteByIdAsync`, `deleteAllAsync`; ошибки SQLite только логируются классом исключения и не прерывают voice pipeline.
- `history/CommandHistoryExporter.kt`: JSON (schema 1, exported_at_utc, entries с allowlist полей) и CSV (RFC4180 quoting, заголовок из 15 колонок).
- `history/CommandHistoryExportProvider.kt`: read-only ContentProvider (`com.gigaedge.android.history.provider`) для передачи экспорта из `cache/history_exports` через Sharesheet без AndroidX.
- `history/CommandHistoryActivity.kt` + `activity_command_history.xml` + `item_command_history.xml`: список (время, запрос, статус, режим, комната, общая задержка), фильтры все/успех/ошибка/уточнение и Local/Test MCP/HA MCP, экран деталей (все задержки, tools, error_code, тексты), удаление одной записи и всего журнала с подтверждением, экспорт JSON/CSV через preview-предупреждение и Sharesheet, статус «включён/выключен», пустое состояние.
- `AssistantService.kt`: opt-in запись завершённых interaction records (только при `commandHistoryEnabled`): отслеживание turn (wake source, transcript, assistant text, native `asr_ms`/`llm_total_ms`/`mcp_call_ms`/error codes, tool names, active execution mode, room), расчёт `total_latency_ms` (Kotlin `elapsedRealtimeNanos()` от старта сессии до semantic outcome) и `output_latency_ms` (от outcome до завершения VOICE TTS / BEEP сигнала; SILENT — null), fallback 20 с, дозахват diagnostic-событий того же тика после outcome (settle 250 мс для SILENT), классификация clarification/continuation follow-up как FOLLOW_UP; при выключенном журнале записи не создаются; ошибки записи не влияют на аудио/Runtime.
- `MainActivity.kt` + `activity_main.xml`: кнопка «Журнал команд…» и очистка по retention при запуске приложения, если журнал включён.
- `SettingsActivity.kt` + `activity_settings.xml` + строки: карточка «Журнал команд» (CheckBox, Spinner 1/7/30 дней, пояснение при первом включении, статус, кнопка «Открыть журнал…»); при выключенном журнале сохранённые записи не удаляются автоматически.
- `AndroidManifest.xml`: `CommandHistoryActivity`, `CommandHistoryExportProvider`.

### Проверки

- `gradlew.bat testDebugUnitTest assembleDebug --console=plain` → **BUILD SUCCESSFUL**.
- Unit-тесты: **81**, 0 failures/errors (+8 к Этапу 5):
  - `CommandHistorySanitizerTest` — 5 (лимиты/ellipsis, строгая нормализация error_code, дедупликация/лимит tools, clamp задержек, retention cutoff);
  - `CommandHistoryExporterTest` — 3 (JSON allowlist/null, CSV quoting comma/quote/newline, пустой экспорт);
  - прежние тесты Этапов 1–5 без регрессий.
- APK: 52 278 902 байт, SHA-256 `8E72640D24C6BAD49578204F299118DA26E2ED5003A9E4528B5A15103AC9EA30`.
- Логи и артефакты: `logs/stage-06/` (`gradle-test-build.log`, `app-empty.db`, `seed_history.py`, `seed-main.db`, `seed-overflow.db`, `db-disabled-after-start.db`, `db-enabled-after-retention.db`, `db-overflow-after-start.db`, `history-export.json`, `history-export.csv`, UI XML `s6-*.xml`, скриншоты `history-*.png`).

### POCO — результаты проверки Этапа 6

- **Default OFF:** после установки `assistant_prefs` пуст, `databases/` отсутствует; в настройках `historySwitch=false`, при включении показывается пояснение о сохраняемых/несохраняемых данных и сроке хранения.
- **Включение через UI:** после подтверждения `command_history_enabled=true`, `command_history_retention_days=7`, статус «Журнал команд включён…»; создан `databases/command_history.db`; экран журнала открывается, показывает «Записей нет» и «Журнал включён · хранение 7 дн. · показано записей: 0».
- **Смена retention и выключение через UI:** выбран «30 дней» → `command_history_retention_days=30`, статус «Срок хранения журнала сохранён: 30 дней.»; выключение → `command_history_enabled=false`, статус «Журнал команд выключен…», файл БД сохраняется.
- **Схема БД:** `PRAGMA user_version=1`; таблица `command_history` из 15 колонок (`id, timestamp_utc, user_text, assistant_text, result_type, execution_mode, room_name, wake_source, total_latency_ms, asr_latency_ms, llm_latency_ms, mcp_latency_ms, output_latency_ms, tool_names, error_code`), индексы `idx_command_history_timestamp` и `idx_command_history_result_type`; колонок для токенов/URL/аудио/raw MCP payload нет.
- **Retention при выключенном журнале:** в подготовленную БД (4 записи, одна старше 3 дней) при `command_history_enabled=false` запуск приложения оставил все 4 записи (устаревшая не удалена молча).
- **Retention при включённом журнале (1 день):** после запуска приложения осталось 3 записи, запись старше 1 дня удалена.
- **Лимит записей:** подготовлено 5005 записей (retention 30 дней) → после запуска осталось 5000, удалены 5 самых старых.
- **Список/детали:** при 3 записях экран показал статус «Журнал включён · хранение 1 дн. · показано записей: 3» и строки: «Включи свет на кухне» (Успех · Local · Кухня · 2500 мс), «Выключи свет в спальне» (Ошибка · Test MCP · Спальня · 4200 мс), «Включи свет» (Уточнение · HA MCP · Комната не задана · 1500 мс). В деталях первой записи: UTC-время, `Успех`, `Local`, `Кухня`, `Wake Word`, задержки `Общая 2500 / ASR 300 / LLM 1800 / MCP N/A / Вывод 650 мс`, `Инструменты: —`, `Код ошибки: N/A`, команда и ответ. Удаление записи из деталей → 2 записи.
- **Фильтры:** «Ошибка» → 1 запись; «Уточнение» → 1; «Test MCP» → 1; «HA MCP» → 1; «Все режимы/Все статусы» → 2.
- **Экспорт:** preview-предупреждение (полные тексты команд/ответов, передача через Sharesheet) → для JSON и CSV созданы файлы в `cache/history_exports/` и открылся системный `MiuiChooserActivity`. Проверено содержимое: JSON schema 1, 2 записи, allowlist поля, `room_name: null`, `mcp_latency_ms: null`, `tool_names` массив, `error_code: "mcp_call_error_-2"`; CSV с заголовком из 15 колонок, пустые nullable-поля, русский текст в UTF-8.
- **Очистка всего журнала:** подтверждение → статус «Журнал включён · хранение 1 дн. · показано записей: 0», «Записей нет»; в БД после `force-stop` 0 строк.
- **Privacy audit:** схема и экспорт содержат только разрешённые поля; в `history/*.kt` нет обращений к токенам/URL/заголовкам/raw MCP payload; `allowBackup=false` (локальная БД удаляется при clear data/удалении приложения); логи содержат только класс ошибки, не текст записи.
- **Не проверено живым голосом на POCO:** фактическая запись interaction record через `AssistantService.recordAsync` из реального голосового цикла (user/assistant text, result/mode/room/wake_source, latencies breakdown, tools/error_code, output_latency для VOICE/BEEP/SILENT, clarification→FOLLOW_UP). Логика записи и sanitizer/export покрыты unit-тестами; БД/репозиторий/UI/экспорт/retention/overflow проверены на устройстве на подготовленной БД.
- **Очистка:** тестовые `assistant_prefs`, `command_history.db`, `cache/history_exports`, временные файлы на устройстве удалены; приложение остановлено; модели на месте (604 МиБ); установлен финальный APK Этапа 6.

### Ограничения

- Журнал хранится только локально в `databases/command_history.db`; при выключенном журнале новые записи не пишутся, а сохранённые не удаляются автоматически до явной очистки или повторного включения (тогда применяется retention).
- `llm_latency_ms` берётся из native `llm_total_ms` (TurnTrace), `asr_latency_ms` — из native `asr_ms`, `mcp_latency_ms` — сумма `mcp_call_ms` за ход; при отсутствии события поле остаётся null.
- `output_latency_ms` для SILENT — null; для VOICE/BEEP измеряется до завершения воспроизведения, при отсутствии callback используется fallback 20 с (поле остаётся null).
- `wake_source`: FOLLOW_UP для clarification follow-up (окно 60 с) и продолжения диалога; WAKE_WORD для wake word; MANUAL для остальных manual-активаций.
- Имена устройств/сущностей и raw MCP arguments/results не сохраняются; отдельного переключателя для них нет (не требуется для базового журнала).
## Этап 7 (0.7.0) — Менеджер моделей

- **Дата:** 2026-12-30
- **Ветка:** `feature/0.7.0-models-monitoring-personalization`
- **База:** `f63ea72`
- **Статус:** pinned-каталог с реальными SHA-256, HTTPS-клиент с redirect/LFS/Range-resume/backoff, foreground `ModelDownloadService` (`dataSync`), staging + атомарная установка/rollback, integrity checker, экран «Менеджер моделей» и preflight-проверка перед запуском AssistantService реализованы и проверены на POCO. Полный цикл обновления и отката выполнен на реальных файлах Hugging Face.

### Pinned manifest

- Источники: `ai-sage/GigaEdge-Models` @ `d73a095e41605a0c943b3058d37b63e62c77fb5f` и `ai-sage/GigaEdge-LLM` @ `90f4c04fa7611ecec7f8c9294d2055cf5070befc` (Hugging Face API tree/commit metadata, `logs/stage-07/hf/`).
- `app/src/main/assets/model-catalog.json` (17 673 байта, SHA-256 `0cec2e0b5e161ed7e12a592403e0a72efcf5d7ab3846a256d80d3dc09be31b58`): schemaVersion 1, catalogVersion 1, sdkCompatibility `1.35–1.35`, model set `gigaedge-offline-assistant` версии `1.0.0-d73a095e-90f4c04f`, 7 обязательных частей (core, spotter, offline_assistant, asr, eou, tts, function_calling), 77 файлов, 632 334 018 байт.
- Для каждого из 77 файлов зафиксированы точный repo-path, size и SHA-256. LFS-файлы сверены с `lfs.oid` HF; non-LFS — по git blob SHA-1 + вычисленный SHA-256; все файлы совпали с локальным backup модели (632 334 018 байт upstream-файлов).
- App-maintained overrides (`core/config.stage6.yaml`, `function_calling/model/config.local_dialogue.yaml`) в manifest не входят (их нет в upstream), упаковываются в APK как assets через `rootProject.file("model-overrides")` и сохраняются/восстанавливаются при установке; корневой `meta.json` генерируется приложением как индекс частей.

### Изменения

- `models/ModelCatalog.kt`: парсер/валидатор каталога (schemaVersion, pinned revision только commit/tag, безопасные относительные пути, SHA-256 не пустой/нулевой, уникальные части/файлы, привязка пути к part id), проверка sdkCompatibility по правилу SDK (`major == 1`, `minor <= 35`); неизвестная схема → понятная ошибка `unsupported_catalog_schema`.
- `models/ModelStorage.kt`: единый path resolver (`modelDir`, `model.staging/files`, `model.backup`, `model.trash`, `model-install.json`, `model-install.backup.json`) в `getExternalFilesDir(null)/files` с fallback на `filesDir`; atomic move/replace через `java.nio.file`; `recoverIfNeeded` возвращает backup на место при прерванном переключении; SHA-256 и свободное место.
- `models/ModelInstallManifest.kt`: локальный manifest установленного комплекта (id/version/catalogVersion/installedAtUtc + список path/size/sha256), запись/чтение/валидация.
- `models/ModelRepositoryClient.kt`: HTTPS-only клиент HF (`/repo/resolve/<revision>/<path>`), ручная цепочка redirects (лимит 5, только HTTPS), `Accept-Encoding: identity`, потоковая запись в `.part`, resume через `Range` только при корректном `206` + `Content-Range` (иначе удаление part и повтор с нуля; `416` и игнор Range → restart), retry на 429/408/5xx с ограниченным backoff (1/2/4 с, `Retry-After` до 5 с), отмена с сохранением `.part`, ошибки `size_mismatch`/`incomplete_download`/`network_error`/`http_<code>`.
- `models/ModelDownloadService.kt` + `ModelDownloadState.kt`: foreground-сервис `dataSync` (permission `FOREGROUND_SERVICE_DATA_SYNC`), уведомление с прогрессом/скоростью/текущим файлом и действием Cancel, partial WakeLock, проверка свободного места с запасом 32 МБ, проверка SHA-256 каждого файла до перехода к установке, подготовка overrides/meta.json, структурная проверка staging, атомарная установка, статусы RUNNING/VERIFYING/INSTALLING/SUCCESS/CANCELLED/ERROR.
- `models/ModelInstaller.kt`: сохранение текущих overrides (или копирование из assets), генерация корневого `meta.json`, staging manifest, атомарная замена каталога с сохранением backup и backup-manifest, rollback на предыдущий комплект, удаление комплекта и staging/backup; `ModelInstallException` с кодами.
- `models/ModelIntegrityChecker.kt`: проверка наличия/размера/SHA-256 файлов (по локальному install manifest, а для legacy-установки без manifest — по pinned-каталогу), required parts/каталогов, `meta.json` частей и ссылок на конфиги, корневого `meta.json`, GGUF magic, локальных overrides, `lib_version` всех YAML-конфигов по правилу Runtime 1.35, совместимости каталога; состояния NOT_INSTALLED/INSTALLED/UPDATE_AVAILABLE/CORRUPTED/INCOMPATIBLE; не запускает инференс.
- `models/ModelsActivity.kt` + `activity_models.xml` + `item_model_part.xml` + строки: статус комплекта/версии/SDK/файлы/размер/свободное место, legacy-примечание, список 7 компонентов с состоянием, версией и размером, кнопки «Проверить модели» (полный SHA-256 с прогрессом), «Скачать/Обновить/Переустановить/Восстановить модели», Cancel, «Откатиться на предыдущий комплект», «Удалить модели», подтверждение остановки AssistantService перед операциями, progress card, backup-статус.
- `MainActivity.kt` + `activity_main.xml`: кнопка «Модели…», `ModelStorage.recoverIfNeeded` при запуске.
- `AssistantService.kt`: preflight `ModelIntegrityChecker.check` (quick, без полного SHA) перед созданием Runtime; частичный/повреждённый/несовместимый комплект → понятная ошибка запуска со ссылкой на «Модели…»; `modelDir` переведён на `ModelStorage.modelDir`; recovery при создании сервиса.
- `DiagnosticsInfoCollector.kt`: `modelRoot` использует единый `ModelStorage.modelDir`.
- `AndroidManifest.xml`: permission `FOREGROUND_SERVICE_DATA_SYNC`, activity `ModelsActivity`, service `ModelDownloadService` с `foregroundServiceType="dataSync"`.
- `app/build.gradle.kts`: assets srcDirs `src/main/assets` + `rootProject.file("model-overrides")`.

### Проверки

- `gradlew.bat testDebugUnitTest assembleDebug --console=plain` → **BUILD SUCCESSFUL**.
- Unit-тесты: **104**, 0 failures/errors (+23 к Этапу 6):
  - `ModelCatalogTest` — 4 (реальный asset: 7 частей, 77 файлов, 632 334 018 байт, pinned revisions, LFS SHA-256 GGUF; sdk compatibility; unknown schema; unpinned/unsafe/zero SHA);
  - `ModelInstallManifestTest` — 2;
  - `ModelRepositoryClientTest` — 11 (direct, redirect chain, too many redirects, HTTPS-only, Range resume 206, ignore Range 200 restart, invalid Content-Range/416 restart, 429+503 retry/backoff, exhausted retries, cancel keeps partial `.part`, oversized/incomplete body);
  - `ModelIntegrityCheckerTest` — 6 (valid legacy, not installed, SHA mismatch по части, отсутствующий override/битый GGUF/meta, несовместимый lib_version/каталог, manifest версии 0.9.0 → UPDATE_AVAILABLE + SHA-проверка по manifest);
  - прежние тесты Этапов 1–6 без регрессий.
- APK: 52 078 855 байт, SHA-256 `E6643612E273B20C9A23CC3C1BF89962C0802897EB2E9D5A821988309EAFCA75`. В APK нет весов моделей: assets содержит только `cacert.pem`, `model-catalog.json`, `core/config.stage6.yaml`, `function_calling/model/config.local_dialogue.yaml`.
- Артефакты: `logs/stage-07/` (`gradle-test-build.log`, `hf/` ответы HF API, `build_catalog.py`, `model-catalog.json`, `model-install-legacy.json`, `phone-model-install-after-update.json`, скриншоты/XML `models-*`, `after-update.png`, `after-rollback.png`, `after-cancel2.png`).

### POCO — результаты проверки Этапа 7

- Установлен APK, существующая модель (604 МиБ, 80 файлов) сохранена. **Экран «Менеджер моделей»:** legacy-комплект без install manifest определён как `Установлена` по pinned-каталогу (80 файлов, 603.1 МБ, свободно ~200 ГБ, 7 компонентов с версиями конфигов: core `offline_assistant.core.oss.1.0.0`, spotter `spotter.gigaezh.1.0.0`, offline_assistant/asr/eou/tts/function_calling — свои версии; примечание об отсутствии локального manifest).
- **Полная проверка:** кнопка «Проверить модели» → «Полная проверка SHA-256 пройдена: 77/77 файлов.» (без запуска инференса).
- **Обновление с реальной загрузкой HF:** в `files/model-install.json` подставлен локальный manifest старой версии `0.9.0-legacy` (80 файлов) и тестовые настройки (комната «Кухня», стиль `DETAILED`, wake `HIGH`). UI показал `Обновление доступно`, установленная версия `0.9.0-legacy`, доступная `1.0.0-d73a095e-90f4c04f`, кнопку «Обновить модели (603.0 МБ)». Загрузка с `huggingface.co` по HTTPS (LFS) прошла полностью: прогресс в UI/уведомлении (`1% … 85%`, текущий файл, скорость), итог «Модели установлены: версия 1.0.0-d73a095e-90f4c04f». После обновления: `model-install.json` версии 1.0.0 (80 файлов, включая `meta.json` и overrides), `model.backup` и `model-install.backup.json` сохранены, staging удалён, MD5 обоих overrides не изменились (`a6e73c0c…`, `bfe5e6c1…`), настройки `room_name=Кухня` и `reply_style=DETAILED` сохранились.
- **Откат:** кнопка «Откатиться на предыдущий комплект» → подтверждение → статус «Выполнен откат на предыдущий комплект.», `model.backup`/`model-install.backup.json`/staging удалены, восстановлен manifest `0.9.0-legacy`, overrides и настройки не изменились.
- **Cancel + Resume:** запущена переустановка; через ~8 с нажата «Отменить загрузку» → в логе `model download cancel requested` / `model download cancelled; partial files kept for resume`, статус «Загрузка отменена. Частичные файлы сохранены для возобновления.», в `model.staging/files` сохранены уже загруженные файлы (core, spotter, offline_assistant, ~11 МБ), рабочий комплект не тронут. Повторный запуск переиспользовал staging и завершился успешно (`model set installed successfully`, ~58 с), после чего staging удалён.
- **Preflight AssistantService:** при удалённом `spotter/model/hotword.tflite` запуск ассистента отклонён с понятным статусом «Модели не готовы к запуску: Файл отсутствует: spotter/model/hotword.tflite. Откройте «Модели…» и проверьте или скачайте комплект.» (лог + errorText UI). Файл восстановлен из backup-копии (MD5 `485d71a2117c2af01c778f337e47187e`).
- **Локальный запуск после обновления:** `runtime configs prepared: room_selected=true, reply_style=DETAILED, wake_sensitivity=HIGH, wake_threshold=0.480`; зарегистрированы spotter, offline_assistant, asr, eou, tts, function_calling (local dialogue); `model is ready: tts=1, function_calling=1 (local dialogue, no MCP, no tools)`; `engine ready: continuous listening active`.
- **Не проверено на POCO (покрыто unit-тестами с локальным HTTP-сервером):** неверный SHA-256 ответа, нехватка места, 429/5xx, слишком много redirects, некорректный Content-Range/416; действие Cancel из уведомления (проверена кнопка Cancel в UI); сценарий обновления проверен при подставленном manifest старой версии (в каталоге закреплён один актуальный model set), при этом сама загрузка, SHA-проверка, staging, backup и rollback выполнены на реальных файлах HF.
- **Очистка:** тестовые prefs, `model-install*.json`, `model.backup`, `model.staging`, производные `config.gigaedge.*.yaml` и временные файлы удалены; модель на месте (80 файлов, 604 МиБ, исходные MD5 `spotter/model/config.yaml cb404a…` и `hotword.tflite 485d71…`, overrides на месте); приложение остановлено; установлен финальный APK Этапа 7.

### Ограничения

- В манифесте закреплён один актуальный model set; «обновление» появляется при отличии версии локального install manifest от версии каталога; новый каталог поставляется с новой версией APK. Хранится один предыдущий комплект для отката.
- Все 7 частей, включая TTS, помечены `required: true` (TTS не удаляется автоматически в BEEP/SILENT; удаление возможно только для всего комплекта явным действием).
- Проверка `lib_version` повторяет правило SDK `CheckIfCompatible` (major 1, minor ≤ 1.35), т.к. отдельного публичного API версии в установленных заголовках SDK нет; инференс при проверке не запускается.
- При прерванном переключении каталогов `recoverIfNeeded` возвращает backup на место при следующем запуске приложения/сервиса; staging с частично скачанными файлами сохраняется для resume.
- Ошибки/повреждения staging не заменяют рабочий комплект: установка выполняется только после полной SHA-256 и структурной проверки.

## Этап 8 (0.7.0) — GigaEdge Enhance (шумоподавление)

- **Дата:** 2026-12-30
- **Ветка:** `feature/0.7.0-models-monitoring-personalization`
- **База:** `996a31d`
- **Статус:** код, unit-тесты, сборка и базовые проверки на POCO выполнены. Акустические сценарии (20 фраз на сценарий on/off в 5 условиях), реальный low-performance/fallback на устройстве и 30-минутный CPU/thermal soak не выполнены — требуется ручной голосовой тест.

### Зависимость Enhance (pinned release)

- Исследован `https://github.com/salute-developers/giga-edge-enhance`: `v1.0.1` (`61d0b2c20d7116dad3604be6fb18a93a97541090`) — тег/исходники без опубликованных Android-бинарников; сборка `v1.0.1` из исходников через Gradle modules на Windows упала на CPM-клоне TFLite (`Filename too long` для путей `tensorflow/compiler/xla/mlir_hlo/...`, лог `logs/stage-08/enhance-gradle-build.log`).
- Использован официальный pinned release **`v1.0.0`** (commit `d55d693be6c73df4804f296687e4e4bbb5783938`): `gigaedge-enhance-android-v1.0.0.zip` (39 922 374 байта, SHA-256 `4a47d62193731b300549772b701145abe1978cc73a5d0ae6a3138b73fe7ecf35`, совпадает с `SHA256SUMS` релиза). AAR содержат namespace `com.gigaedge.enhance` и публичный API `Processor`/`Features`/`Models`/`Settings`/`Telemetry`/`LowPerformanceEvent`, совпадающий с документацией v1.0.1 (`Processor.kt`, `docs-api-reference`).
- Локально закреплены в `GigaEdgeAndroid/app/libs/`:
  - `gigaedge-enhance-sdk-1.0.0-release.aar` — 22 920 206 байт, SHA-256 `4a16b94e361a90d095476208afd026791aec747bfcc9324461d98168160e8a72`;
  - `gigaedge-enhance-model-quality48-1.0.0-release.aar` — 8 040 806 байт, SHA-256 `338198190c7c3c7ae92557b3f78e2e7099063d16a83b22cb1c8fa2b83dd9231c`; asset `assets/enhance/models/quality48.enhance` — 9 161 208 байт, SHA-256 `59369cd262108604338d4d34af7b5b60d0703c64499e29f728e7cffa2f7e3967` (совпадает с LFS-объектом `quality48.enhance` из v1.0.1).
- Лицензия SDK/модели: MIT (`LICENSE.txt`), third-party notices из release zip сохранены в `GigaEdgeAndroid/licenses/giga-edge-enhance/` (включая soxr LGPL, TFLite, Eigen, etc.).
- **AndroidX:** AAR использует `androidx.annotation.Keep` только как compile-time аннотацию; в `app/build.gradle.kts` AndroidX-зависимости не добавлялись, сборка/рантайм без AndroidX работают.
- **Gradle/SDK compatibility (Windows):** установлены `platforms;android-35` и `build-tools;36.0.0`; в `app/build.gradle.kts` подняты `compileSdk = 35`, `buildToolsVersion = "36.0.0"`; `targetSdk = 34`, `minSdk = 31`, AGP `8.7.3`, Kotlin `2.0.21`, NDK `29.0.14206865` сохранены. Сборка проходит.
- **Размер/упаковка модели:** официальный SDK загружает модели только через merged assets (`Models.available(context)`), API загрузки модели из внешнего файла нет; поэтому `quality48` подключена отдельным официальным `model AAR` (9,16 МБ asset, 8,7 МиБ) и упакована в APK. В APK оставлен только `arm64-v8a` (`packaging.jniLibs.excludes` для armeabi-v7a/x86/x86_64): `libgigaedge-enhance-sdk.so` 5,56 МБ + `libtensorflow-lite.so` 6,06 МБ. APK вырос с 52 078 855 до **73 264 165 байт (+21,2 МБ)**. В экране «Менеджер моделей» показывается строка о встроенной модели Enhance и её размере; загрузка основной модели не затрагивается.

### Реализация

- `enhance/EnhanceModelInfo.kt`: константы pinned SDK/модели, `EnhanceModelStatus` (`INSTALLED`/`MISSING`/`ERROR`), определение статуса через `Models.available(context)`, размер 8,7 МиБ.
- `enhance/EnhanceProcessor.kt`: `EnhanceTelemetry` (средние/дельта гистограмм, аналог `Telemetry.minus`), `EnhanceLowPerformanceEvent`, интерфейсы `EnhanceProcessor`/`EnhanceProcessorFactory`, продакшн-адаптер `AndroidEnhanceProcessorFactory` над `com.gigaedge.enhance.Processor`.
- `enhance/AudioPreprocessor.kt`: PCM16 ↔ FloatArray по официальному контракту (`sample / 32768.0f`, `sample * 32767.0f` с `roundToInt` и clamp); chunks 800 сэмплов (50 мс, 16 кГц); учёт warm-up (default `minLatency=64 мс` → 2 стартовых чанка нулевого output по контракту SDK), строгая 1:1 последовательность кадров; `process()` вызывается только в `GigaEdgeMic`.
- `enhance/NoiseSuppressionController.kt`:
  - выключено (default): `Processor` не создаётся, возвращается тот же `ShortArray` PCM16 (byte-for-byte bypass);
  - включено: один `Processor` на audio session (ленивое создание при первом включении), переиспользуется при toggle, `close()` при Stop/ошибке/перегрузке;
  - `Features(normalization, noiseSuppression="quality48")`; нормализация громкости — отдельная независимая опция (может работать без шумоподавления);
  - `onLowPerformance` (синхронно в mic-потоке) → текущий чанк сразу raw PCM, `Processor.close()`, причина `LOW_PERFORMANCE`, счётчик/последняя latency/mean; ошибки `setFeatures`/`process`/`telemetry` и отсутствие модели → `INIT_ERROR`/`PROCESS_ERROR`/`MODEL_MISSING` + bypass без остановки ассистента; повторные попытки не выполняются до изменения настроек/перезапуска;
  - телеметрия: раз в 1 с считается дельта гистограмм (`noiseSuppressionMeanMs` или `normalizationMeanMs`) и публикуется `EnhanceState` (active, fallback, mean, low-perf count, warm-up).
- `NativeRuntimeController.kt`: конструктор получил `Context`; в `micLoop` создаётся `NoiseSuppressionController` на сессию, вызов `controller.process()` и `nativePushAudio` остаются в единственном mic-потоке; off → исходный массив PCM; во время mute TTS в процессор подаётся silence (чтобы не было устаревшего аудио после unmute); `finally`/`stop()` закрывают контроллер; добавлены `setNoiseSuppressionEnabled`/`setNormalizationEnabled` (живое применение) и `currentEnhanceState()`.
- `AssistantService.kt`: в `Snapshot` добавлены `replyOutputMode`, `roomName`, `noiseSuppressionEnabled`, `volumeNormalizationEnabled`, `enhanceState`; `savedCompactSnapshot()` сохраняет компактные поля при Stop/ERROR; `applyNoiseSuppressionSetting`/`applyVolumeNormalizationSetting` (живое применение); `onEnhanceStateChanged` пишет `noise_processing_ms` (source `enhance`, meta model/noise/normalization) в `DiagnosticsRecorder`, ошибки `enhance_low_performance`/`enhance_fallback`, логи только статусов/задержек (без аудио/транскриптов).
- `settings/AssistantSettings.kt`, `SettingsMigration.kt`: `volumeNormalizationEnabled=false` по умолчанию, ключ `volume_normalization_enabled`, обратная совместимость schema 1.
- `settings/SettingsActivity.kt` + `activity_settings.xml` + `strings.xml`: карточка «Аудио» — переключатели «Шумоподавление (GigaEdge Enhance, quality48)» и «Нормализация громкости (Enhance)»; статус модели (установлена/отсутствует/ошибка + 8,7 МБ); телеметрия (средняя обработка мс, low-performance, прогрев/bypass); предупреждение fallback; применение на лету при активном движке, иначе при следующем запуске.
- `MainActivity.kt` + `activity_main.xml`: компактный индикатор «Ответ · Комната · Шумоподавление вкл/выкл», предупреждение bypass при fallback.
- `DiagnosticsActivity.kt`, `DiagnosticModels.kt`, `DiagnosticsExporter.kt`, `DiagnosticsInfoCollector.kt`: реальные состояния шумоподавления (активно/bypass с причиной/выключено/нормализация), строка телеметрии Enhance, `noise_processing_ms` больше не N/A при работе, в JSON-экспорт добавлен `volume_normalization_enabled`.
- `ModelsActivity.kt`: строка о встроенной модели Enhance (8,7 МБ) в статусе менеджера моделей.
- `README.md`: требования Android SDK обновлены на platform 35 / build-tools 36.0.0, добавлено примечание о локальных AAR Enhance и лицензиях.

### Проверки

- `gradlew.bat testDebugUnitTest assembleDebug --console=plain` → **BUILD SUCCESSFUL**.
- Unit-тесты: **124**, 0 failures/errors (+20 к этапу 7):
  - `AudioPreprocessorTest` — 7 (warm-up 64 мс/2 чанка, официальная конвертация PCM16↔float и clamp, порядок/число кадров при warm-up→steady-state, zero-frames, проброс ошибки процессора для fallback, невалидные аргументы);
  - `NoiseSuppressionControllerTest` — 13 (off по умолчанию byte-for-byte и без создания Processor; один Processor на сессию + reuse при toggle; off→raw PCM; идемпотентный close; missing model; ошибки init/create/process/telemetry → bypass и close; low-performance → bypass текущего чанка, счётчик и причина; дельта телеметрии по интервалу; normalization-only);
  - `SettingsMigrationTest` обновлён (volume normalization default/round-trip/invalid), `DiagnosticsExporterTest` проверяет `volume_normalization_enabled`.
- APK: `app/build/outputs/apk/debug/app-debug.apk`, **73 264 165 байт**, SHA-256 `decf8567a42db879accd090b5d1f51a7708dfb0d7a5709f1bc551ead7f37ee0c`. В APK: `lib/arm64-v8a/{libgigaedge-enhance-sdk.so,libtensorflow-lite.so}` и `assets/enhance/models/quality48.enhance`; версия пока `versionCode 7 / 0.6.1` (поднимется на финальном этапе).
- Логи: `logs/stage-08/` (`enhance-gradle-build.log`, `test-01.log`, `test-02.log`, `gradle-test-build-final.log`, `install*.log`, `logcat-*.txt`, `settings-audio-*.xml`, `diagnostics-ui*.xml`, `models-ui-final.xml`, скриншоты).

### POCO — результаты проверки Этапа 8

- **Default (шумоподавление выключено):** после очистки `assistant_prefs` и холодного запуска главный экран показывает «Ответ: Голос · Комната: не задана · Шумоподавление: выкл»; в настройках оба переключателя сняты, статус «Модель Enhance (quality48): установлена — встроена в APK отдельным model AAR, 8.7 МБ», телеметрия «Enhance: выключено (исходный PCM)». При запуске движка: `engine start: ... noise_suppression=false, volume_normalization=false`; `Enhance controller ready: noise=false, normalization=false, model_status=INSTALLED`; `Processor` не создавался, путь `AudioRecord PCM16 -> nativePushAudio` без изменений.
- **Живое включение на работающем движке:** переключатель «Шумоподавление» → `Enhance setting applied: noise_suppression=true`, через 50-мс чанк `Enhance state: active=true noise=true normalization=false model=quality48 status=INSTALLED fallback=none low_perf=0`; UI: «Enhance: активно · средняя обработка 7.40 мс · low-performance: 0». Реальный `quality48` загружен из APK asset, native worker работает, крашей нет.
- **Нормализация громкости:** отдельный переключатель → `active=true ... normalization=true`, телеметрия «0.41 мс» (normalization-only stage); выключение обоих → `Enhance state: active=false noise=false normalization=false`, UI «Enhance: выключено (исходный PCM)». Повторное включение шумоподавления в той же сессии снова дало `active=true ... 7.84 мс` (переиспользование Processor, без пересоздания/креша).
- **Холодный запуск с сохранённым `noise_suppression_enabled=true`:** `engine start: ... noise_suppression=true`, `Enhance controller ready: noise=true, normalization=false, model_status=INSTALLED`, `Enhance state: active=true ...`; Stop корректно закрыл процессор.
- **Диагностика:** на работающем движке с включённым шумоподавлением экран диагностики показал `Enhance: средняя обработка 3.34 мс · low-performance: 0`, реальные события `[enhance] latency noise_processing_ms=... model=quality48,noise=true,normalization=false` и агрегат `noise_processing_ms: p50 6.0 · p95 7.4 · mean 5.0 · min 0.4 · max 8.5 мс (n=157)` (до этого были и normalization-only замеры 0.41 мс). Системный срез во время активной обработки: `CPU avg/max 16.4%/17.2%`, thermal «Нормальная», PSS ~730 МБ.
- **Stop при включённом Enhance:** `Enhance processor closed: status=INSTALLED, fallback=none`, `AudioRecord released`, `service stopped`, `FATAL`/`AndroidRuntime` crash нет — `Processor.close()` вызывается при Stop.
- **Idle-toggle и очистка:** при остановленном движке включение шумоподавления показывает «Enhance: включится при следующем запуске ассистента» и сохраняет `noise_suppression_enabled=true`, `volume_normalization_enabled=false`; затем тестовые `assistant_prefs` удалены, приложение оставлено в состоянии покоя с дефолтным `выкл`. Финальный APK Этапа 8 установлен на POCO, модель 604 МиБ не тронута.
- **Менеджер моделей:** строка `GigaEdge Enhance: quality48 встроена отдельным model AAR в APK (8.7 МБ, SHA-256 проверен, лицензия MIT + third-party notices); шумоподавление по умолчанию выключено...` отображается рядом со статусом основной модели.

### Не проверено на POCO / ограничения

- **Не выполнены акустические тесты ТЗ 13.5/13.6:** 20 фраз на сценарий on/off в тихой комнате, с вентилятором/постоянным шумом, речь с 1–2 м, музыка/ТВ на низкой громкости, тишина; сравнение wake hit/miss, false activations, ASR word error qualitatively, «на слух/по PCM реально меняет аудио». Косвенно подтверждено: реальный `quality48` worker активен, даёт ненулевую телеметрию обработки, UI/диагностика получают живые замеры; при выключении путь возвращает исходный PCM (unit-тест + код).
- **Не выполнены 30-минутный CPU/thermal/battery soak и замер дополнительной нагрузки on/off:** выполнена только короткая активная проверка (~4 минуты суммарно с Stop/Start между сессиями) и системный срез в диагностике. Требуется отдельный 30-минутный прогон с on/off.
- **Fallback на устройстве не воспроизводился:** сценарии отсутствующей модели/ошибки init/process/low-performance проверены unit-тестами с fake Processor; на реальном `Processor` low-performance не вызывался (загрузка ~3–8 мс на 50-мс чанк).
- Warm-up после включения/смены features даёт штатные 2 чанка (~100 мс) нулевого выхода SDK (официальный контракт `Processor.process`), затем выход идёт 1:1 по 50-мс чанкам; при выключении/fallback сразу идёт raw PCM. При низкой производительности адаптивная latency SDK может увеличивать задержку; в приложении low-performance event переводит поток на bypass.
- Модель Enhance встроена в APK (официальный SDK v1.0.0 читает только assets); отдельная загрузка/удаление модели Enhance средствами Model Manager невозможны без изменения/расширения SDK. Следующий возможный шаг — внешний model AAR или обновление SDK при появлении API файловой загрузки.
- После fallback повторная попытка включения происходит только при переключении настройки (off/on) или перезапуске ассистента — автоматический retry на каждом чанке отключён, чтобы не перегружать телефон.

### Следующий шаг

- Этап 9: регрессия и релиз — поднять `versionCode` до 8 / `versionName` 0.7.0, проверить полный набор функций/сборку APK/`aapt`/permissions/SHA-256, обновить release notes/README; по возможности выполнить оставшиеся ручные POCO-проверки (акустика 20 фраз на сценарий on/off и 30-минутный soak) до релиза.

## Этап 9 (0.7.0) — Регрессия, документация, релиз

- **Дата:** 2026-12-30
- **Ветка:** `feature/0.7.0-models-monitoring-personalization`
- **База:** `35b53a6` (этап 8)
- **Статус:** релизный кандидат 0.7.0 собран, документация/dist обновлены, статические проверки и основные POCO-сценарии (обновление, чистая установка, сброс настроек, 3 цикла Start/Stop с BEEP+Enhance) выполнены. **Не выполнены** длительный 60-минутный тест, 30-минутный soak Enhance и ручные акустические/голосовые сценарии — см. «Не проверено». Поэтому пункт 14 Definition of Done остаётся открытым до ручного прогона.

### Изменения

- `app/build.gradle.kts`: `versionCode = 8`, `versionName = "0.7.0"` (compileSdk 35 / buildTools 36.0.0 / targetSdk 34 / minSdk 31 сохранены).
- `settings/SettingsActivity.kt`, `res/layout/activity_settings.xml`, `res/values/strings.xml`: добавлена кнопка **«Сбросить настройки ассистента»** с подтверждением (нефункциональное требование ТЗ 17): `AssistantSettingsRepository.reset`, возврат всех разделов к дефолтам, живое применение audio/Enhance off при активном движке; токены/MCP/модели/журнал не затрагиваются.
- `dist/GigaEdgeAndroid-0.7.0.apk` (итог после дополнения с валидацией URL/токена HA — 72 102 243 байта, SHA-256 `b92e85493eab6752fd34553e7405cbd6c5fcad275862f4660ad9645099612541`), обновлён `dist/SHA256SUMS.txt` (0.7.0 + 0.6.1).
- `README.md` (корневой) переписан под 0.7.0: APK/SHA-256, новые возможности, установка моделей через Model Manager, описание экранов/настроек/приватности журнала/Enhance, совместимость, POCO-проверки, ограничения.
- `GigaEdgeAndroid/README.md`: добавлен раздел «Версия 0.7.0 — архитектура и новые функции» (настройки/миграции, режимы ответа, continuation/style, room override, wake sensitivity, Model Manager, диагностика, журнал, Enhance dependency/API/лицензия, manifest, POCO-проверки, ограничения); обновлены версии SDK/compileSdk и ссылка на APK 0.7.0.
- `RELEASE_NOTES.md`: release notes v0.7.0.

### Сборка и статические проверки

- Команда: `.\gradlew.bat testDebugUnitTest --rerun-tasks assembleDebug --console=plain` → **BUILD SUCCESSFUL**, `exit=0`, 44 задачи.
- Unit-тесты: **128**, failures 0, errors 0, skipped 0 (124 этапа 9 + 4 новых теста валидатора URL/токена Home Assistant; логи `logs/stage-09/gradle-test-build-rerun.log`, `logs/stage-09-ha-validation/gradle-test-build.log`).
- APK: `app/build/outputs/apk/debug/app-debug.apk` / `dist/GigaEdgeAndroid-0.7.0.apk`, **72 102 243 байта**, SHA-256 `b92e85493eab6752fd34553e7405cbd6c5fcad275862f4660ad9645099612541`.
- `aapt2 dump badging` (`logs/stage-09/aapt-badging.txt`): `package com.gigaedge.android`, `versionCode=8`, `versionName=0.7.0`, `minSdk=31`, `targetSdk=34`, `compileSdk=35`, `application-debuggable`, launchable `MainActivity`, label `Giga Edge`.
- `aapt2 dump permissions` (`logs/stage-09/aapt-permissions.txt`): ровно 8 permissions — `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS`, `WAKE_LOCK`, `INTERNET`, `ACCESS_NETWORK_STATE`; новых разрешений Enhance AAR не добавил.
- APK содержимое (`logs/stage-09/apk-contents.txt`): только `lib/arm64-v8a` — `libc++_shared.so` (1 374 336), `libgiga_edge_runtime.so` (46 500 432), `libgigaedge-enhance-sdk.so` (5 562 456), `libgigaedge_jni.so` (808 240), `libtensorflow-lite.so` (6 061 240); `assets/enhance/models/quality48.enhance` присутствует; других ABI нет.
- `llvm-readelf -h` (`logs/stage-09/readelf-libs.txt`): все 5 `.so` — `ELF64`, `AArch64`.
- Подпись (`apksigner verify --print-certs`): APK Signature Scheme v2, `CN=Android Debug`, SHA-256 сертификата `090a875dab6fd09598f98f1ed34daa42bee1a54840b8092c7b6d8a3006c6df6f`; у публичного `dist/GigaEdgeAndroid-0.6.1.apk` другой debug-сертификат (`278a58e6…`).

### POCO — результаты проверки Этапа 9

- **Обновление поверх локальной 0.6.1-сборки (versionCode 7, тот же debug-ключ):** перед установкой в `assistant_prefs` заданы старые настройки без нового ключа `volume_normalization_enabled` (`BEEP`, `SHORT`, continuation=20 с, wake `HIGH`, noise=true); `adb install -r` 0.7.0 → `Success`, `versionCode=8/0.7.0`. После обновления: `assistant_prefs` сохранил все ключи, `volume_normalization_enabled` отсутствует и прочитан как `false` (UI: нормализация выкл.); `test_mcp_prefs` SHA-256 до/после совпал (`2589F2D6…`); модель — 82 файла, 618 383 КБ, MD5 overrides `a6e73c0c…`/`bfe5e6c1…`/`cb404a…` совпали; `RECORD_AUDIO` и `POST_NOTIFICATIONS` остались granted; главный экран показал «Ответ: Сигналы · Комната: не задана · Шумоподавление: вкл» (`screen`/лог `logs/stage-09/main-after-update.png`).
- **Обновление поверх публичного `dist/GigaEdgeAndroid-0.6.1.apk`:** `INSTALL_FAILED_UPDATE_INCOMPATIBLE` — публичный APK подписан другим debug-ключом. Это известное ограничение debug-подписи (см. README); для такого перехода нужен `adb uninstall` с потерей данных/моделей и повторной установкой.
- **Сброс настроек:** в настройках 0.7.0 нажата кнопка «Сбросить настройки ассистента» → диалог подтверждения → «Сбросить»: `assistant_prefs.xml` стал `<map />` (дефолты), переключатели шумоподавления/нормализации выключены, статус «Настройки сброшены…», `test_mcp_prefs` SHA-256 не изменился; главный экран вернулся к «Ответ: Голос · Шумоподавление: выкл».
- **Stop/Start cycles (3 цикла, BEEP + Enhance active):** каждый цикл — `engine start: ... reply_mode=BEEP, noise_suppression=true`, `part tts skipped (reply output mode BEEP)`, `Enhance controller ready: noise=true ... model_status=INSTALLED`, `Enhance state: active=true ...`; Stop → `Enhance processor closed: status=INSTALLED, fallback=none`, `AudioRecord released`, `service stopped`. Итого: 3 старта, 3 `engine ready`, 3 закрытия Processor, 3 `service stopped`, `FATAL`/`AndroidRuntime` — 0 (`logs/stage-09/logcat-cycles-beep-noise.txt`).
- **Чистая установка:** модель предварительно сохранена на ПК (`adb pull`, 82 файла, 632 357 712 байт, 21 с); `adb uninstall` удалил пакет и `/sdcard/Android/data/com.gigaedge.android`; установка 0.7.0 (из-за MIUI «Установка через USB» потребовалось подтвердить диалог на телефоне) → `Success`, versionCode 8/0.7.0, prefs пусты, permissions не выданы; приложение запускается без крашей. После `pm grant RECORD_AUDIO/POST_NOTIFICATIONS` и нажатия Start без модели — понятная preflight-ошибка «Модели не готовы к запуску: Модели не установлены. Откройте «Модели…» и проверьте или скачайте комплект.» (`logs/stage-09/logcat-clean-install-no-model.txt`). Модель восстановлена из backup (`adb push`, 17 с): 82 файла, 618 383 КБ, MD5 overrides совпали; после запуска Start — `Enhance controller ready: noise=false, normalization=false, model_status=INSTALLED`, движок `model is ready: tts=1...`, Stop чистый (`logs/stage-09/logcat-clean-install-restored-model.txt`). Приложение оставлено остановленным, модель на месте, `assistant_prefs` отсутствует (дефолты).
- **Финальное состояние устройства:** установлен финальный APK 0.7.0 (versionCode 8), модель 82 файла/604 МиБ, `test_mcp_prefs` сохранён, `assistant_prefs` отсутствует; сервис остановлен.
- Артефакты: `logs/stage-09/` (`aapt-badging.txt`, `aapt-permissions.txt`, `manifest-xmltree.txt`, `apk-contents.txt`, `readelf-libs.txt`, `gradle-test-build-rerun.log`, `install-*.log`, `model-backup/`, `model-pull.log`, `test_mcp_prefs_*.xml`, `assistant_prefs_*.xml`, `main-ui-*.xml`, `settings-*.xml`, `diagnostics-ui-*.xml`, `logcat-*.txt`, скриншоты).

### Не проверено / ограничения

- **Не выполнен 60-минутный тест ТЗ 16.10** (20 мин VOICE + 20 мин BEEP + 20 мин BEEP+Enhance при погашенном экране) и **30-минутный soak Enhance** с фиксацией CPU/thermal/memory/battery — в этой сессии не проводились; в `PROGRESS.md` нет выдуманных результатов.
- **Не выполнены ручные акустические тесты ТЗ 13.5/16.9/16.2/16.3/16.5/16.6:** 20 фраз на сценарий on/off в 5 условиях, 10 циклов на каждый режим VOICE/BEEP/SILENT, 30 позитивных/негативных попыток Wake Word на пресет, голосовое продолжение диалога и clarification follow-up, реальный low-performance/fallback Enhance на устройстве (покрыт unit-тестами).
- **Clean install проверен с восстановлением модели из локального backup**; полная повторная загрузка 603 МБ с Hugging Face в рамках этапа 9 не повторялась (реальная загрузка/обновление/откат/Cancel/Resume проверены на этапе 7).
- **Обновление поверх публичного APK 0.6.1 невозможно без удаления** из-за разных debug-ключей подписи; проверено обновление поверх локальной 0.6.1-сборки с тем же ключом.
- Релизный APK 0.7.0 остаётся debug-подписанным; для Google Play нужна отдельная release-подпись.

### Следующий шаг

- Выполнить на POCO оставшиеся ручные проверки (60-минутный тест по 20 мин VOICE/BEEP/BEEP+Enhance, акустические сценарии Enhance on/off, калибровка Wake Word, голосовые циклы режимов ответа/продолжения), зафиксировать результаты в `PROGRESS.md` и только после этого закрыть Definition of Done релиза 0.7.0 (при необходимости обновить release notes/APK, если будут найдены дефекты).

### Дополнение (2026-12-30): проверка URL и токена Home Assistant при сохранении

- **Файлы:** новый `HomeAssistantInputValidator.kt` (чистый Kotlin, `java.net.URI`, без Android-зависимостей), изменения в `HomeAssistantSettingsActivity.kt` (валидация до сохранения), `HomeAssistantSettings.kt` (`isHttpUrl` через валидатор, повторная проверка в `saveToken` как защита от прямого вызова), `strings.xml` (ошибки формата URL/токена), новый `HomeAssistantInputValidatorTest.kt`.
- **URL:** проверяется всегда при нажатии «Сохранить», даже если Connect to Home Assistant выключен: обязателен `http://` или `https://`, хост, непустой путь `/...`; запрещены пробелы/управляющие символы, логин/пароль в URL (`user:pass@host`), фрагмент `#...`, некорректный порт, длина > 2048. Ошибки: пустой URL, слишком длинный, некорректный URL.
- **Токен:** если поле заполнено — до шифрования/сохранения проверяется формат Long-Lived Access Token: JWT из трёх непустых base64url-сегментов через точку, header начинается с `eyJ`, длина 32…4096, без пробелов/переводов строк/посторонних символов; отдельная ошибка при префиксе `Bearer `. Пустой токен разрешён, если Connect выключен или уже есть сохранённый токен; при Connect on без сохранённого токена — ошибка «Введите Long-Lived Access Token». Токен не логируется и не попадает в текст ошибок.
- **Проверки:** `gradlew.bat testDebugUnitTest assembleDebug` → **BUILD SUCCESSFUL**, unit-тестов **128** на момент дополнения (4 теста `HomeAssistantInputValidatorTest`; итог после следующего дополнения — 135), 0 failures/errors. `aapt2 dump badging/permissions` подтверждают versionCode 8/0.7.0, minSdk 31, targetSdk 34, compileSdk 35 и те же 8 permissions.
- **APK:** `dist/GigaEdgeAndroid-0.7.0.apk` — итог после обоих дополнений: **72 137 007 байт**, SHA-256 `d7b0968bb3bab8380f281282d815be4b0f5b7d9a92b145b6746261ff021855d6`; `dist/SHA256SUMS.txt` обновлён (0.6.1 без изменений). README/RELEASE_NOTES/PROGRESS обновлены.
- **POCO:** финальный APK установлен поверх 0.7.0 (versionCode 8, тот же ключ), приложение запускается без крашей; тексты проверки читаются через `uiautomator dump` (скриншоты экрана HA блокируются `FLAG_SECURE`). Приложение оставлено остановленным; модель на месте (82 исходных файла + 2 производных `config.gigaedge.*.yaml`, созданных приложением).

### Дополнение (2026-12-30): кнопка «Проверить подключение» к Home Assistant

- **Причина:** пользователь ввёл URL и токен HA, но подключение не работало; добавлена явная проверка подключения без запуска голосового движка и без сохранения настроек.
- **Файлы:** `HomeAssistantConnectionTester.kt` (чистый Kotlin: Streamable HTTP JSON-RPC handshake `initialize → notifications/initialized → tools/list`, разбор JSON и SSE `data:`, `Mcp-Session-Id`, `MCP-Protocol-Version`, `Authorization: Bearer`; коды ошибок `INVALID_URL/TOKEN_UNAVAILABLE/NETWORK_ERROR/TIMEOUT/TLS_ERROR/HTTP_UNAUTHORIZED/HTTP_FORBIDDEN/HTTP_NOT_FOUND/REDIRECT/HTTP_ERROR/INVALID_RESPONSE/MCP_ERROR/TOOLS_LIST_FAILED`; редакция токена в тексте ошибок), `AndroidMcpHttpTransport.kt` (`HttpURLConnection`/`HttpsURLConnection`, `instanceFollowRedirects=false`, таймауты 6/15 с, лимит ответа 1 МиБ, для HTTPS — CA bundle `assets/cacert.pem` как у native curl, hostname verification включён), `HomeAssistantSettingsActivity.kt` + `activity_ha_settings.xml` + строки (кнопка `haTestButton` «Проверить подключение»; проверка в фоновом потоке; использует введённый токен или расшифрованный сохранённый; результат/ошибка в `haActionStatusText`, токен не логируется), `HomeAssistantConnectionTesterTest.kt`.
- **Проверки:** `gradlew.bat testDebugUnitTest assembleDebug` → **BUILD SUCCESSFUL**, unit-тестов **135**, 0 failures/errors (+7 тестов: handshake и заголовки, SSE-ответы, HTTP 401/403/404/302/500, JSON-RPC ошибки initialize/tools/list, invalid response/таймаут/TLS/сеть, invalid URL/пустой токен, редакция токена в ответе сервера).
- **POCO с реальными сохранёнными настройками пользователя:** кнопка «Проверить подключение» отработала в фоне и вернула `HTTP 403 Forbidden` на `initialize`; UI показал «Доступ запрещён (HTTP 403): сервер отклонил токен или права…» с деталями `initialize: 403: Forbidden`, в лог записано только `success=false error=HTTP_FORBIDDEN http=403 tools=null` (без токена/тела). Проверка с ПК: без Authorization и с произвольным non-JWT Bearer сервер отвечает 401, а со структурированным JWT (и с сохранённым на телефоне токеном) — 403: сеть/URL/путь достижимы, сервер отклоняет именно JWT-токен/права (не ошибка сети/приложения). Рекомендация: создать новый Long-Lived Access Token в этом же Home Assistant (Профиль → Безопасность → Долгосрочные токены доступа), убедиться, что пользователь — администратор (или используется `/api/mcp/assist` с Assist-доступом) и что IP телефона не в `ip_bans.yaml`; затем ввести токен, нажать «Проверить подключение», после успеха — «Сохранить» и «Запустить».
- **APK:** `dist/GigaEdgeAndroid-0.7.0.apk` — **72 137 007 байт**, SHA-256 `d7b0968bb3bab8380f281282d815be4b0f5b7d9a92b145b6746261ff021855d6`; установлен на POCO (versionCode 8), приложение оставлено остановленным, настройки/модель пользователя не изменялись.

## UI/UX-редизайн (2026-12-30, ТЗ GigaEdgeAndroid_UI_UX_TZ_OpenCode_RU)

- **Ветка:** `feature/0.7.0-models-monitoring-personalization`, база `3b09fb8`.
- **Аудит:** `logs/ui-redesign/baseline.md` (карта экранов/View ID/действий/длинных текстов/риски), baseline APK сохранён в `logs/ui-redesign/baseline-0.7.0.apk`; полный отчёт — `logs/ui-redesign/summary.md`.
- **Согласованное меню:** 3 нижние вкладки `Ассистент` / `Диагностика` / `Настройки`; «Модели» внутри `Настройки → Система`; каждая строка настроек — отдельный подэкран; диагностика = аудиокарточки сверху + существующие системные показатели/латентность/экспорт ниже.
- **Главный экран:** переписан `activity_main.xml`/`MainActivity.kt`: верхняя панель `Giga Edge` + шестерёнка, одна карточка состояния с индикатором и одной кнопкой (`Запустить`/`Остановить`/`Загрузка…`/`Повторить`), индикатор срабатывания Wake Word `wakeIndicatorText` («Сработала ключевая фраза «Гига Ёж»», виден при `snapshot.wakeDetected && phase == RUNNING`), chips `Модель …`, строка интеграции (`Локально` / `Test MCP · …` / `Home Assistant · …`), компактный уровень микрофона, 3 быстрые строки (Комната/Голос и сигналы/Ключевая фраза) с переходами в подэкраны, карточка последней активности + ссылка «Журнал». Строка «Голос и сигналы» показывает сводку `режим · стиль · Диалог: N с`. Убраны длинные инструкции, Test MCP URL/переключатель, карточка HA с текстом, аудиопроба.
- **Навигация:** `BottomNavHelper.kt` + `view_bottom_nav.xml` (стандартные View, без AndroidX/Material/Compose), `view_screen_header.xml` + `ScreenHeaderHelper.kt`, `AssistantBoundActivity.kt` (bind/unbind listener строго onStart/onStop), `SettingsRowHelper.kt` + `item_settings_row.xml`.
- **Настройки:** `SettingsActivity.kt`/`activity_settings.xml` — хаб из 3 групп:
  - Поведение ассистента: Голос и сигналы (режим ответа + стиль ответов + продолжение диалога), Аудио и Enhance, Ключевая фраза, Комната;
  - Подключения: Home Assistant, Тестовый MCP;
  - Система: Модели, Диагностика, Журнал команд, О приложении;
  - внизу — «Сбросить настройки ассистента» (подтверждение, применение audio/Enhance off на лету).
  Созданы отдельные Activity: `VoiceSettingsActivity` (объединяет режим/стиль/продолжение), `AudioSettingsActivity`, `WakeWordSettingsActivity`, `RoomSettingsActivity`, `TestMcpSettingsActivity`, `AboutActivity`; все `exported=false`, зарегистрированы в manifest. Отдельный экран «Диалог» и `DialogSettingsActivity`/`activity_dialog_settings.xml`/`ic_chat.xml` удалены по обратной связи.
- **Test MCP:** вынесен с главного в `TestMcpSettingsActivity`: Switch, URL, inline-ошибка при некорректен URL, короткий статус, сворачиваемая справка «Как подключить»; сохранены prefs-ключи `test_mcp_prefs`, default OFF, блокировка при активном движке и взаимоисключение с HA (включение Test MCP отключает HA, HA отключает Test MCP).
- **Home Assistant:** `activity_ha_settings.xml`/`HomeAssistantSettingsActivity.kt` — заголовок с back-стрелкой, карточка статуса с иконкой и коротким статусом, Switch «Подключить Home Assistant», URL, токен, короткий статус токена, краткая заметка «Токен хранится в Android Keystore…», кнопки «Проверить подключение» / «Сохранить» / «Отключить и удалить токен», свёрнутый по умолчанию блок «Инструменты и устройства» (сводка counts + раскрытие). Сохранены `FLAG_SECURE`, password input, `setSaveEnabled(false)`, Keystore, CA bundle, проверка MCP handshake, валидация URL/токена.
- **Диагностика:** `activity_diagnostics.xml`/`DiagnosticsActivity.kt` — аудиокарточки «Микрофон» (запись, уровень, сворачиваемые «Подробности» RMS/peak/длительность) и «Динамик» (тон 440 Гц), permission flow перенесён сюда; при активном ассистенте кнопки заблокированы и показана подсказка; `onStop` вызывает `audioController.stopAll()`, `onDestroy` — `shutdown()`; ниже сохранены системные метрики/график/латентность/события/экспорт; добавлена нижняя навигация.
- **Журнал команд:** настройки opt-in/retention перенесены из SettingsActivity в сворачиваемую строку «Настройки журнала» внутри `CommandHistoryActivity` (подтверждение включения, prefs-ключи и лимиты не изменены).
- **Ресурсы:** `dimens.xml`, `status_warning`/`chip_background`/`wake_badge_background` в `colors.xml`, стиль `SettingsSectionHeader`; 20+ векторных иконок 24×24 (`ic_mic/play/stop/settings/memory/activity/home/hub/flask/volume/bell/waveform/history/info/chevron_right/error/check_circle/arrow_back/speaker`), `bg_chip`/`bg_nav_item`; новые строки в `strings.xml` (`summary_voice_format`, `wake_indicator_triggered`, `settings_reply_note_short`), удалены неиспользуемые старые строки (76 + 19 после слияния «Диалога» с «Голосом и сигналами») и `ic_warning.xml`/`ic_chat.xml` после проверки ссылок. Ключи SharedPreferences, package/applicationId, signing key, версия 0.7.0 не менялись.
- **Не тронуто:** `AssistantService`, `NativeRuntimeController`, `NativeEngine`, `native_engine.cpp`, JNI, модели/конфиги, MCP-протокол, permissions (8 прежних).
- **Сборка/тесты:** `gradlew.bat clean testDebugUnitTest assembleDebug --console=plain` → BUILD SUCCESSFUL, 135 тестов, 0 failures/errors; финальный APK **71 938 130 байт**, SHA-256 `6ee3eb51fdabb0568e6062ed9cce611a8c367860f6458ce75b833597ed380bcb` (локальная UI-сборка; `dist/` не перезаписывался).
- **POCO M4 Pro 4G:**
  - главный экран компактный, все ключевые элементы и нижняя навигация видны без прокрутки; кнопка Start/Stop одна, при работе показывает «Слушает / Модель готова / Home Assistant · подключён»;
  - Settings hub показывает 3 группы, строки с иконками/подписями/chevron; подэкраны Audio, Test MCP, About (0.7.0/8, Runtime 1.35, Xiaomi 2201117PG, Android 13 API 33, ABI) и History открываются/закрываются без крашей; HA-экран показывает короткий статус «Ожидает запуска», Switch, поля URL/токена, свёрнутый блок инструментов; About/History/Test MCP/Audio проверены скриншотами, HA — `uiautomator dump` (скриншоты блокируются `FLAG_SECURE`);
  - при работающем ассистенте переходы Ассистент → Настройки → Диагностика → Ассистент не перезапустили сервис; на главном осталось «Слушает»; в Диагностике аудиокнопки disabled и показана подсказка «Остановите ассистента…»; Stop с главного освободил AudioRecord/Enhance processor, `service stopped`, `FATAL` нет;
  - Stop из уведомления: действие «ОСТАНОВИТЬ» в раскрытом уведомлении → `stop requested: reason=notification_action`, сервис остановлен, при возврате на главный экран UI показал «Остановлен» и кнопку «Запустить»;
  - аудиопроба в Диагностике при остановленном ассистенте: запись 16000 Гц mono PCM16, RMS/peak/длительность в раскрытых «Подробностях», тестовый тон 24000 Гц воспроизведён, ресурсы освобождены;
  - настройки пользователя (HA URL/токен, `assistant_prefs`) не сбрасывались; приложение оставлено остановленным.
- **Доработка по обратной связи (2026-12-30):**
  - «Голос и сигналы» (`VoiceSettingsActivity`, `activity_voice_settings.xml`) объединяет режим ответа (`VOICE`/`BEEP`/`SILENT`), стиль ответов (`SHORT`/`NORMAL`/`DETAILED`) и продолжение диалога (Switch + окно 5/10/20 с); строка «Диалог» удалена из `SettingsActivity`, `DialogSettingsActivity`/layout/`ic_chat.xml` удалены, manifest обновлён.
  - Сводка `режим · стиль · Диалог: N с` отображается и на главном (`quickReplyValue`), и в хабе настроек; после изменения стиля она обновляется сразу.
  - `ReplyStylePrompts` переписаны контрастно: прежние `SHORT` и `NORMAL` были почти синонимичны, поэтому модель фактически не меняла ответ; новые инструкции задают разную длину/структуру (1 короткое предложение / обычное предложение с пояснением / 2–4 предложения). Проверено на локальной GGUF-модели (trimmed без MTP, PC): новые `SHORT`/`NORMAL` дают разные ответы на части запросов, но компактная 160M модель всё ещё часто отвечает шаблонно кратко — это ограничение модели, а не конфига.
  - В `activity_main.xml`/`MainActivity.kt` добавлен `wakeIndicatorText` («Сработала ключевая фраза «Гига Ёж»»): виден при `snapshot.wakeDetected && state == RUNNING`, скрыт в idle/stopped/error; фон `wake_badge_background` + `ic_waveform`, `accessibilityLiveRegion="polite"`.
  - POCO: экран «Голос и сигналы» показывает три карточки, выбор «Обычный» сохраняется в `assistant_prefs.reply_style=NORMAL`; после запуска ассистента `runtime configs prepared: ... reply_style=NORMAL`, в `config.gigaedge.mcp.yaml` обновлены `default` и все `prompts`; главный показывает `Голос · Обычный · Диалог: 10 с`; выбор возвращён на `SHORT`. Индикатор Wake Word визуально проверен через временную подмену условия на `phase == RUNNING` (скриншот `25-main-wake-indicator-demo.png`), затем правка откатана и финальная сборка пересобрана/установлена; в финале используется реальный `snapshot.wakeDetected`. Крашей нет, `AndroidRuntime FATAL` отсутствует.
  - Настройки пользователя: HA URL/токен и `ha_prefs` не менялись; `reply_style` возвращён на исходный `SHORT`, `conversation_continuation_enabled=true`, окно 10 с; приложение оставлено остановленным.
- **Не проверено:** TalkBack-озвучка новых строк, масштаб шрифта 1.3x, landscape/поворот всех подэкранов, полный голосовой сценарий и реальное срабатывание Wake Word в финальной сборке; фактическое влияние стиля на ответы 160M модели ограничено (промпты и конфиг обновляются корректно); релизный APK/dist/README hash релиза не обновлялись (UI-спринт поверх 0.7.0).
- **Артефакты:** `logs/ui-redesign/` (`baseline.md`, `summary.md`, `baseline-0.7.0.apk`, `01-main-idle.png`…`27-final-voice-short.png`, `20-main-new.png`, `21-voice-combined-top.png`, `22-voice-combined-bottom.png`, `23-settings-hub-new.png`, `24-main-running-normal.png`, `25-main-wake-indicator-demo.png`, `26-final-main-idle.png`, `*.xml` UI-дампы, `build-*.log`, `install*.log`).
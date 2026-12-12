# Сборка SoundTether из исходников

Готовые файлы есть в [Releases](https://github.com/lredi1337/SoundTether/releases/latest), собирать самому не обязательно.

## Что нужно установить

| Что | Зачем | Где взять |
|---|---|---|
| .NET 8 SDK | сборка сервера | https://dotnet.microsoft.com/download/dotnet/8.0 или `winget install Microsoft.DotNet.SDK.8` |
| .NET 8 Desktop Runtime | запуск SoundTether.exe на других ПК (если собран без `--self-contained`) | там же |
| Android Studio (или JDK 17+ и Android SDK) | сборка APK | https://developer.android.com/studio |
| VB-Cable | виртуальный микрофон Windows | https://vb-audio.com/Cable/ — распаковать, запустить `VBCABLE_Setup_x64.exe` от администратора, перезагрузить |
| adb (Platform-Tools) | только для подключения по USB | входит в Android SDK, или https://developer.android.com/tools/releases/platform-tools |

## Команды сборки

### ПК

```powershell
cd pc
dotnet build SoundTether.sln -c Release
# один exe-файл (нужен установленный .NET 8 Desktop Runtime):
dotnet publish SoundTether.Server -c Release -o publish
# полностью автономный exe (~70 МБ, runtime не нужен):
dotnet publish SoundTether.Server -c Release -o publish-sc --self-contained true -p:EnableCompressionInSingleFile=true
```

Результат: `pc\publish\SoundTether.exe`.

### Android

```powershell
cd android
.\gradlew.bat assembleDebug
```

APK: `android\app\build\outputs\apk\debug\app-debug.apk`. Установить на телефон: `adb install -r app-debug.apk` или скопировать файл на телефон и открыть.

Если Gradle не находит Android SDK, создайте `android\local.properties` со строкой `sdk.dir=C\:\\Users\\<имя>\\AppData\\Local\\Android\\Sdk` (или откройте папку `android` в Android Studio, она создаст файл сама). Для Gradle нужен JDK 17+; подойдёт JDK из Android Studio: `$env:JAVA_HOME="C:\Program Files\Android\Android Studio\jbr"`.

### Релизная сборка

```powershell
# автономный exe (runtime .NET не нужен), ~65 МБ
cd pc
dotnet publish SoundTether.Server -c Release -o ..\dist\exe --self-contained true -p:EnableCompressionInSingleFile=true

# подписанный APK
cd ..\android
.\gradlew.bat assembleRelease
```

Ключ подписи APK в репозиторий не входит. Gradle берёт его из файла, путь к которому указан в переменной `SOUNDTETHER_SIGNING`, или из `%USERPROFILE%\.soundtether-signing\keystore.properties`:

```properties
storeFile=C:/путь/к/release.jks
storePassword=...
keyAlias=soundtether
keyPassword=...
```

Без этого файла релизный APK подписывается отладочным ключом. Его можно установить, но обновить поверх версии из Releases не получится.

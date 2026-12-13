<div align="center">

<img src="docs/images/logo.svg" width="96" alt="SoundTether">

# SoundTether

**Звук компьютера на телефоне. Микрофон телефона на компьютере.**

Бесплатно, без рекламы и ограничений, с открытым кодом.

[![Windows 10/11](https://img.shields.io/badge/Windows-10%20%2F%2011-1f1f23?style=flat-square)](#установка)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-1f1f23?style=flat-square)](#установка)
[![Лицензия GPL-3.0](https://img.shields.io/badge/лицензия-GPL--3.0-1f1f23?style=flat-square)](LICENSE)
[![Последняя версия](https://img.shields.io/github/v/release/lredi1337/SoundTether?style=flat-square&color=e53935&label=версия)](https://github.com/lredi1337/SoundTether/releases/latest)

<br>

[![Скачать для Windows](https://img.shields.io/badge/Скачать_для_Windows-SoundTether.exe-e53935?style=for-the-badge)](https://github.com/lredi1337/SoundTether/releases/latest/download/SoundTether.exe)
&nbsp;
[![Скачать для Android](https://img.shields.io/badge/Скачать_для_Android-SoundTether.apk-e53935?style=for-the-badge)](https://github.com/lredi1337/SoundTether/releases/latest/download/SoundTether.apk)

<br>

<img src="docs/images/pc-home.png" width="760" alt="SoundTether на Windows">

</div>

## Что умеет

- **Телефон как колонка.** Весь звук Windows играет на телефоне: фильмы, музыка, игры. Можно слушать в наушниках, подключённых к телефону.
- **Телефон как микрофон.** Микрофон телефона становится микрофоном Windows. Его видят Discord, OBS, Zoom, Telegram и игры.
- **Wi-Fi без настроек.** Компьютер появляется в списке сам. Можно ввести IP вручную или отсканировать QR-код.
- **По кабелю.** Через USB-модем, без режима разработчика. Пинг обычно единицы миллисекунд.
- **Низкая задержка.** Opus или PCM без сжатия, кадр от 5 мс, буфер подстраивается под сеть.
- **Несколько телефонов** к одному компьютеру одновременно.

## Установка

**1. Компьютер.** Скачайте [SoundTether.exe](https://github.com/lredi1337/SoundTether/releases/latest/download/SoundTether.exe) и запустите. Установка не нужна, .NET ставить тоже не нужно.
При первом запуске программа предложит разрешить её в брандмауэре: согласитесь. Сеть Wi-Fi в Windows должна быть **частной**.

> Windows может показать окно «Windows защитила ваш компьютер», потому что у программы нет платной цифровой подписи. Нажмите «Подробнее» → «Выполнить в любом случае».

**2. Телефон.** Скачайте [SoundTether.apk](https://github.com/lredi1337/SoundTether/releases/latest/download/SoundTether.apk) на телефон и откройте файл. Android попросит разрешить установку из этого источника: разрешите.

**3. Готово.** Откройте приложение на телефоне. Компьютер появится в списке, нажмите **«Динамик»** или **«Микрофон»**. При первом подключении компьютер спросит, пускать ли этот телефон: нажмите **«Разрешить»**. Чужие устройства в вашей сети без такого разрешения подключиться не смогут.

## Микрофон для Discord, OBS, Zoom

Чтобы Windows видела телефон как микрофон, нужен бесплатный виртуальный аудиокабель **VB-Cable**:

1. Скачайте его с [vb-audio.com/Cable](https://vb-audio.com/Cable/), распакуйте и запустите `VBCABLE_Setup_x64.exe` от имени администратора. Перезагрузите компьютер.
2. На телефоне нажмите **«Микрофон»**. SoundTether сам отправит звук в VB-Cable.
3. В Discord, OBS или другой программе выберите микрофон **«CABLE Output (VB-Audio Virtual Cable)»**.

## Подключение по кабелю

Кабель стабильнее Wi-Fi и даёт минимальную задержку.

1. Подключите телефон к компьютеру USB-кабелем.
2. Включите на телефоне **«USB-модем»**. В приложении есть кнопка, которая открывает эту настройку.
3. Компьютер появится в списке с меткой **USB-МОДЕМ** и выберется сам.

Для разработчиков есть ещё режим **adb reverse**: включите отладку по USB и нажмите на компьютере «Подключить по USB».

## Если что-то не работает

<details>
<summary><b>Телефон не видит компьютер</b></summary>

- Телефон и компьютер должны быть в одной сети Wi-Fi.
- В Windows сеть должна быть **частной**: «Параметры → Сеть и Интернет → Wi-Fi → свойства сети».
- Разрешите SoundTether в брандмауэре: кнопка «Брандмауэр» в программе.
- Добавьте компьютер вручную: «+» на телефоне и IP:порт из окна программы, или кнопка «QR-код».
</details>

<details>
<summary><b>Звук прерывается или заикается</b></summary>

Увеличьте буфер в настройках телефона (ползунок ближе к «стабильно»), используйте Wi-Fi 5 ГГц или подключитесь кабелем.
</details>

<details>
<summary><b>Звук идёт и из колонок компьютера, и из телефона</b></summary>

На главном экране программы включите «Приглушать звук на ПК во время трансляции».
</details>

<details>
<summary><b>Discord не слышит микрофон</b></summary>

Проверьте, что установлен VB-Cable и в Discord выбран вход «CABLE Output». В «Параметры → Система → Звук → Ввод» шкала CABLE Output должна двигаться, когда вы говорите в телефон.
</details>

<details>
<summary><b>Какие порты нужны</b></summary>

59110 (TCP и UDP, управление и звук) и 59111 (UDP, поиск компьютера). Порт сервера меняется в настройках компьютера, порт поиска всегда на единицу больше. На телефоне в настройках укажите тот же порт.
</details>

## Для разработчиков

- [Подробные настройки](docs/ADVANCED.md): виртуальный динамик, задержка, файлы программы, ограничения.
- [Сборка из исходников](docs/BUILD.md): .NET 8 (WPF, NAudio, Concentus) и Android (Kotlin, Jetpack Compose).
- [Протокол](protocol/PROTOCOL.md): TCP-управление и UDP-звук, можно написать свой клиент.
- [Проверка и измерения](docs/TESTING.md): автотесты сервера и результаты на реальном телефоне.

```
pc/        программа для Windows
android/   приложение для Android
protocol/  описание протокола
docs/      сборка, проверки, картинки
```

## Лицензия

[GPL-3.0](LICENSE). Используются NAudio (MIT), Concentus (BSD-3, порт libopus), QRCoder (MIT), AndroidX и Jetpack Compose (Apache-2.0).
VB-Cable — отдельный бесплатный драйвер от VB-Audio, в SoundTether не входит.

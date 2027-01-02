---
title: Настільний додаток
parent: Посібник користувача
nav_order: 14
last_updated: 2026-12-31
description: Встановлення та використання настільного додатка Meshtastic на Linux, macOS і Windows — підключення, відповідність функцій і клавіатурні скорочення.
aliases:
  - desktop
  - linux
  - macos
  - windows
  - jvm
---

# Настільний додаток

Ця сторінка описує встановлення настільного додатка Meshtastic, підключення вузла та його відмінності від версії для Android. Настільний додаток має спільну кодову базу з Android завдяки Kotlin Multiplatform, тому більшість функцій працюють однаково на Linux, macOS і Windows.

## Встановлення

### Linux

- Завантажте пакет `.deb`, `.rpm` або `.AppImage` зі [сторінки релізів](https://github.com/meshtastic/Meshtastic-Android/releases). Кожен доступний у збірках для x86_64 та arm64 (aarch64).
- Пакет `.deb` рекомендує встановити пакет `fonts-noto-color-emoji`. Емодзі малюються системними шрифтами, тому на мінімальному робочому столі без кольорового шрифту емодзі, як-от Raspberry Pi OS, встановіть його — інакше емодзі відображатимуться квадратиками. It also recommends `libnotify4`, which desktop notifications need. The `.rpm` and `.AppImage` carry no such recommendations.
- AppImage містить власні метадані оновлення, тому AppImageUpdate та інші утиліти на базі zsync можуть оновлювати його на місці до останнього стабільного релізу.
- Або встановіть із Flathub: `flatpak install flathub org.meshtastic.MeshtasticDesktop`
- Або зберіть із вихідного коду командою `./kotlin run -m desktopApp`

### macOS

- Завантажте пакет `.dmg` зі [сторінки релізів](https://github.com/meshtastic/Meshtastic-Android/releases). Він зібраний лише для Apple silicon.
- Або зберіть із вихідного коду

### Windows

- Завантажте інсталятор `.msi` або `.exe` зі [сторінки релізів](https://github.com/meshtastic/Meshtastic-Android/releases). Обидва є збірками x64.
- Або зберіть із вихідного коду

## Підключення вузла

Усі три транспорти розташовані на вкладці **Підключити**, так само як на Android. Оберіть потрібний у перемикачі транспорту. Докладний опис див. у розділі [Підключення](connections).

### Послідовний порт USB (основний)

Найнадійніший спосіб підключення на комп'ютері:

Підключіть вузол через USB, оберіть **USB** у перемикачі транспорту та клацніть послідовний порт вузла у списку. Список оновлюється автоматично в міру появи та зникнення портів.

### TCP/IP

Для мережевих вузлів оберіть **Мережа** у перемикачі транспорту, а потім:

1. Увімкніть **Пошук мережевих пристроїв** і клацніть знайдений вузол, або
2. Клацніть **Додати пристрій вручну…** і введіть IP-адресу або ім'я хоста та порт вузла (типово: `4403`).

### Bluetooth (BLE)

Bluetooth Low Energy підтримується на комп'ютері через бібліотеку [Kable](https://github.com/JuulLabs/kable):

1. Переконайтеся, що система має адаптер Bluetooth, і оберіть **Bluetooth** у перемикачі транспорту.
2. Клацніть **Пошук пристроїв Bluetooth**, а потім оберіть свій вузол зі списку.

## Відповідність функцій

| Функція                                              | Android | Настільний | Нотатки                                                                                                                                                                                                                                                 |
| ---------------------------------------------------- | ------- | ---------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Обмін повідомленнями                                 | ✓       | ✓          | Повна відповідність                                                                                                                                                                                                                                     |
| Список вузлів                                        | ✓       | ✓          | Повна відповідність                                                                                                                                                                                                                                     |
| Мапа                                                 | ✓       | ✓          | Інтерактивна мапа MapLibre із вибором базової мапи, накладень і власних джерел тайлів. Офлайн-рельєф (відмивка та ізолінії) можна завантажувати; офлайн-пакети базової мапи та локальні архіви `.mbtiles` недоступні |
| Шари мапи (`.kml`/`.kmz`/GeoJSON) | ✓       | ✓          | Те саме сховище шарів і панель, що й на Android; імпортовані файли відображаються на настільній мапі                                                                                                                                                    |
| Планувальник покриття                                | ✓       | ✓          | Обчислює оцінку покриття в додатку та додає її на мапу як шар, так само як на Android                                                                                                                                                                   |
| Налаштування                                         | ✓       | ✓          | Повна відповідність                                                                                                                                                                                                                                     |
| Bluetooth (BLE)                   | ✓       | ✓          | Через Kable на комп'ютері                                                                                                                                                                                                                               |
| Оновити прошивку                                     | ✓       | ✓          | Вбудоване оновлення через USB, BLE та Wi-Fi (ESP32) працює так само, як на Android. Процес обслуговування через USB — заводське очищення nRF52/RP2040 і оновлення завантажувача — доступний лише на Android          |
| Сповіщення                                           | ✓       | ✓          | Системні сповіщення ОС                                                                                                                                                                                                                                  |
| Віджети                                              | ✓       | ✗          | Лише на Android                                                                                                                                                                                                                                         |
| ШІ-асистент (Chirpy)              | ✓\*     | ✗          | Лише збірка Android для Google Play                                                                                                                                                                                                                     |
| Функції додатка (системний ШІ)    | ✓†      | ✗          | Лише збірка Android для Google Play                                                                                                                                                                                                                     |

\*Chirpy AI потребує Android 14+ у збірках Google Play на підтримуваному обладнанні.

†Функції додатка відкривають дії додатка для системного ШІ Android у збірках Google Play. Див. [Функції додатка](app-functions).

## Відмінності інтерфейсу

Настільний додаток використовує той самий інтерфейс Compose Multiplatform з адаптацією для більших екранів і керування на комп'ютері.

### Клавіатурні скорочення

Скорочення використовують **⌘** (Command) на macOS і **Ctrl** на Windows та Linux. (Клавіша Super / Windows не прив'язана.)

| Скорочення   | Дія                               |
| ------------ | --------------------------------- |
| **⌘/Ctrl+Q** | Вийти з додатка                   |
| **⌘/Ctrl+,** | Відкрити Налаштування             |
| **⌘/Ctrl+1** | Перейти на вкладку «Повідомлення» |
| **⌘/Ctrl+2** | Перейти на вкладку «Вузли»        |
| **⌘/Ctrl+3** | Перейти на вкладку «Мапа»         |
| **⌘/Ctrl+4** | Перейти на вкладку «Підключити»   |
| **⌘/Ctrl+/** | Відкрити «Про додаток»            |

### Вікно та системний трей

- **Зміна розміру вікна** — адаптивний інтерфейс підлаштовується під розмір вікна
- **Системний трей** — закриття вікна згортає додаток у системний трей для фонової роботи mesh-мережі, за умови що значок у треї можна натиснути, щоб повернути вікно. У Linux для цього потрібне стільничне середовище з треєм StatusNotifierItem. Там, де такого трею немає, закриття вікна завершує роботу додатка
- **Tray menu** — right-click the tray icon for **Show Meshtastic** or **Quit**. While a node is connected, the menu also shows its name, unread messages and battery level
- **Unread count** — on macOS, the Dock icon shows how many messages are unread
- **More windows** — **Window → Open Map in New Window** opens the map in a window of its own, and **Open in panel** at the top of a conversation or a node's details does the same for that screen
- **Pinned boards** — **Window → Pin board** pins **Telemetry**, **Node Tracker** or **Trace Route** as a small window that stays on top of other apps. Buttons along its top turn **Always on top** off, step the opacity down to 40%, and close it
- **Remembered layout** — windows and boards that are open when you quit come back where they were at the next start
- **Sleep** — the computer stays awake during a firmware update, and during a mesh discovery scan that is set to keep the device awake, for as long as the scan screen stays open
- **Взаємодія мишею** — стани наведення та стандартна навігація на комп'ютері

### Налаштування сповіщень

Настільний додаток містить внутрішні перемикачі для вибору того, які сповіщення показувати. Знайдіть їх у розділі **Сповіщення додатка** на екрані «Налаштування»: **Сповіщення про особисті повідомлення**, **Сповіщення про нові вузли**, **Сповіщення про низький заряд**, **Сповіщення про реакції** та **Сповіщення про дорожні точки**.

On Windows, an app installed with the `.msi` or `.exe` installer shows Windows notifications, where a newer one for a conversation replaces the older one. Clicking one shows the app's window and opens the conversation or screen it is about; once the app has quit, a notification left in the notification center does nothing when clicked. An app run any other way, or one Windows notifications fail for, shows its notifications from the tray icon.

## Вбудований браузер документації

Настільний додаток містить вбудований браузер документації для швидкого доступу до довідки без виходу з додатка.

![Браузер документації зі змістом](../../assets/screenshots/docs-browser_toc.png)

Браузер шукає за заголовками сторінок і ключовими словами по всій документації:

![Пошук у браузері документації](../../assets/screenshots/docs-browser_search.png)

Окремі сторінки документації відображаються з повним форматуванням:

![Сторінка документації](../../assets/screenshots/docs-browser_page.png)

## Збірка з вихідного коду

```shell
git clone https://github.com/meshtastic/Meshtastic-Android.git
cd Meshtastic-Android
./kotlin run -m desktopApp
```

Вимоги:

- Встановлювати JDK не потрібно: обгортка `./kotlin` сама завантажує Kotlin Toolchain і налаштовує власний JDK
- Для збірки лише настільної версії Android SDK не потрібен

## Відомі обмеження

- Завантаження офлайн-базових мап і локальних архівів `.mbtiles` недоступне на комп'ютері. Офлайн-рельєф доступний — див. [Мапа та дорожні точки](map-and-waypoints).
- Імпорт шарів `.kml`/`.kmz`/GeoJSON працює — див. [Мапа та дорожні точки](map-and-waypoints#map-layers). Власні мережеві джерела тайлів також працюють — див. [Мапа та дорожні точки](map-and-waypoints#adding-your-own-tile-source)
- Процес обслуговування через USB — заводське очищення nRF52/RP2040 і оновлення завантажувача — доступний лише на Android, і настільний додаток його не пропонує. Натомість скористайтеся [Вебпрошивальником](https://flasher.meshtastic.org)
- Деякі специфічні для Android функції (віджети, окремі канали сповіщень) недоступні
- Продуктивність може відрізнятися на слабкому обладнанні під керуванням Compose Desktop. JVM сама визначає розмір купи — щонайбільше чверть оперативної пам'яті машини, тому на слабкій платі купа буде невеликою, а велика mesh-мережа працюватиме повільніше
- Прив'язка BLE не підтримується на комп'ютері (сполучення працює без прив'язки)

## If the app doesn't start

Each launch writes a new `startup.log` to the `.meshtastic` folder in your home folder (`%USERPROFILE%\.meshtastic` on Windows). It lists the app version, the operating system, and the startup steps the app reached. If an error stops the app, a message names the cause and the file.

Attach `startup.log` to your report on the [issue tracker](https://github.com/meshtastic/Meshtastic-Android/issues). Copy it before you start the app again, because the next launch replaces it.

## Пов'язані теми

- [Підключення](connections) — огляд способів підключення
- [Оновлення прошивки](firmware) — вбудоване оновлення через USB, BLE та Wi-Fi працює так само, як на Android
- [Мапа та дорожні точки](map-and-waypoints) — базові мапи, шари, власні джерела тайлів і чого не підтримує настільна мапа

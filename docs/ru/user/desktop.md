---
title: Настольное приложение
parent: Руководство пользователя
nav_order: 14
last_updated: 2026-12-31
description: Установка и использование приложения Meshtastic Desktop на Linux, macOS и Windows — подключения, функционал и сочетания клавиш.
aliases:
  - desktop
  - linux
  - macos
  - windows
  - jvm
---

# Настольное приложение

Эта страница описывает установку приложения Meshtastic для десктопа, подключение ноды и как оно отличается от Android. Десктопное приложение разделяет основной код с Android через Kotlin Multiplatform, так что большинство функций работают идентично Linux, macOS и Windows.

## Установка

### Linux

- Скачай `.deb`, `.rpm`, или `.AppImage` со [страницы релизов](https://github.com/meshtastic/Meshtastic-Android/releases). Каждый из них содержит сборку x86_64 и arm64 (aarch64).
- `.deb` пакет рекомендует `fonts-noto-color-emoji`. Эмодзи рисуются из системных шрифтов, поэтому на минимальном десктопе без шрифта цветовых эмодзи, таких как Raspberry Pi OS, установи его или эмодзи будут отображаться как коробки. It also recommends `libnotify4`, which desktop notifications need. The `.rpm` and `.AppImage` carry no such recommendations.
- AppImage содержит свою собственную информацию об обновлении, так что AppImageUpdate и другие обновляющие серверы могут обновить её до последнего выпуска продукта.
- Или установи из Flathub: `flatpak install flathub org.meshtastic.MeshtasticDesktop`
- Or build from source using `./kotlin run -m desktopApp`

### macOS

- Загрузи `.dmg` со [страницы релизов](https://github.com/meshtastic/Meshtastic-Android/releases). Он создан только для Apple silicon.
- Или соберите из исходных кодов

### Windows

- Загрузи `.msi` или `.exe` инсталлятор со [страницы релизов](https://github.com/meshtastic/Meshtastic-Android/releases). Обе сборки x64.
- Или соберите из исходных кодов

## Подключение к ноде

Все три вида транспорта доступны на вкладке "Подключение", так же, как и на Android. Выбери один с помощью транспортного селектора. Полное пошаговое руководство приведено в разделе [Подключения] (connections).

### Последовательная USB (Основной)

Самый надежный метод подключения к компьютеру:

Подключите свою ноду по USB, выбери **USB** в транспортном селекторе и нажми на последовательный порт ноды в списке. The list refreshes on its own as ports appear and disappear.

### TCP/IP

For network-connected nodes, select **Network** in the transport selector, then either:

1. Turn on **Scan for network devices** and click a node the scan finds, or
2. Click **Add device manually…** and enter the node's IP address or hostname and port (default: `4403`).

### Bluetooth (BLE)

Bluetooth Low Energy is supported on desktop via the [Kable](https://github.com/JuulLabs/kable) library:

1. Ensure your system has a Bluetooth adapter, and select **Bluetooth** in the transport selector.
2. Click **Scan for Bluetooth devices**, then select your node from the list.

## Паритет функций

| Функция                                               | Android | Desktop | Заметки                                                                                                                                                                                                                                         |
| ----------------------------------------------------- | ------- | ------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Обмен сообщениями                                     | ✓       | ✓       | Полное равенство                                                                                                                                                                                                                                |
| Список узлов                                          | ✓       | ✓       | Полное равенство                                                                                                                                                                                                                                |
| Карта                                                 | ✓       | ✓       | Interactive MapLibre map, with base map and overlay pickers and custom tile sources. Offline terrain (hillshade and contours) can be downloaded; offline base-map packs and local `.mbtiles` archives cannot |
| Map layers (`.kml`/`.kmz`/GeoJSON) | ✓       | ✓       | Same layer store and sheet as Android; imported files draw on the desktop map                                                                                                                                                                   |
| Планировщик участков                                  | ✓       | ✓       | Computes the coverage estimate in the app and adds it to the map as a layer, as on Android                                                                                                                                                      |
| Настройки                                             | ✓       | ✓       | Полное равенство                                                                                                                                                                                                                                |
| Bluetooth (BLE)                    | ✓       | ✓       | Через Kable в настольном приложении                                                                                                                                                                                                             |
| Обновление прошивки                                   | ✓       | ✓       | In-app USB, BLE, and Wi-Fi (ESP32) update work the same as Android. The USB maintenance flow — nRF52/RP2040 factory erase and bootloader upgrade — is Android-only                                           |
| Уведомления                                           | ✓       | ✓       | Системные уведомления                                                                                                                                                                                                                           |
| Виджеты                                               | ✓       | ✗       | Только Android                                                                                                                                                                                                                                  |
| AI-ассистент (Chirpy)              | ✓\*     | ✗       | Только в Google-версии для Android                                                                                                                                                                                                              |
| Функции приложения (системный ИИ)  | ✓†      | ✗       | Только в Google-версии для Android                                                                                                                                                                                                              |

\*Chirpy AI требует Android 14+ в Google-версии на поддерживаемом оборудовании.

†Функции приложения предоставляют действия приложения системному ИИ Android в Google-версии. См. [Функции приложения](app-functions).

## Различия интерфейса

The desktop app uses the same Compose Multiplatform UI with adaptations for larger screens and desktop interaction.

### Сочетания клавиш

Сочетания клавиш используют ⌘ (Command) на macOS и Ctrl на Windows и Linux. (Клавиша Super / Windows не используется.)

| Сочетание    | Действие                         |
| ------------ | -------------------------------- |
| **⌘/Ctrl+Q** | Quit the app                     |
| **⌘/Ctrl+,** | Открыть настройки                |
| **⌘/Ctrl+1** | Перейти во вкладку "Сообщения"   |
| **⌘/Ctrl+2** | Перейти во вкладку "Узлы"        |
| **⌘/Ctrl+3** | Перейти во вкладку "Карта"       |
| **⌘/Ctrl+4** | Перейти во вкладку "Подключение" |
| **⌘/Ctrl+/** | Открыть "О программе"            |

### Окно и системный трей

- **Изменение размера окна** — адаптивный макет подстраивается под размеры окна
- **System tray** — closing the window minimizes to the system tray for background mesh operation, provided the tray icon can be clicked to bring the window back. On Linux that needs a desktop environment with a StatusNotifierItem tray. Where there is no such tray, closing quits the app instead
- **Tray menu** — right-click the tray icon for **Show Meshtastic** or **Quit**. While a node is connected, the menu also shows its name, unread messages and battery level
- **Unread count** — on macOS, the Dock icon shows how many messages are unread
- **More windows** — **Window → Open Map in New Window** opens the map in a window of its own, and **Open in panel** at the top of a conversation or a node's details does the same for that screen
- **Pinned boards** — **Window → Pin board** pins **Telemetry**, **Node Tracker** or **Trace Route** as a small window that stays on top of other apps. Buttons along its top turn **Always on top** off, step the opacity down to 40%, and close it
- **Remembered layout** — windows and boards that are open when you quit come back where they were at the next start
- **Sleep** — the computer stays awake during a firmware update, and during a mesh discovery scan that is set to keep the device awake, for as long as the scan screen stays open
- **Взаимодействие с мышью** — состояния при наведении и стандартная настольная навигация

### Настройки уведомлений

The desktop app provides in-app toggles for controlling which notifications are shown. Find them in the **App Notifications** section of the Settings screen: **Direct message notifications**, **New node notifications**, **Low battery notifications**, **Reaction notifications**, and **Waypoint notifications**.

On Windows, an app installed with the `.msi` or `.exe` installer shows Windows notifications, where a newer one for a conversation replaces the older one. Clicking one shows the app's window and opens the conversation or screen it is about; once the app has quit, a notification left in the notification center does nothing when clicked. An app run any other way, or one Windows notifications fail for, shows its notifications from the tray icon.

## Встроенный браузер документации

The desktop app includes a built-in documentation browser for quick access to help content without leaving the app.

![Браузер документации с оглавлением](../../assets/screenshots/docs-browser_toc.png)

The browser searches page titles and keywords across all documentation:

![Поиск в браузере документации](../../assets/screenshots/docs-browser_search.png)

Отдельные страницы документации отображаются с полным форматированием:

![Страница документации](../../assets/screenshots/docs-browser_page.png)

## Сборка из исходного кода

```shell
git clone https://github.com/meshtastic/Meshtastic-Android.git
cd Meshtastic-Android
./kotlin run -m desktopApp
```

Требования:

- Nothing to install for the JDK: the `./kotlin` wrapper downloads the Kotlin Toolchain and provisions its own JDK
- Для сборки только настольной версии Android SDK не требуется

## Известные ограничения

- Offline base-map downloads and local `.mbtiles` archives are not available on desktop. Offline terrain is — see [Map & Waypoints](map-and-waypoints).
- `.kml`/`.kmz`/GeoJSON layer import works — see
  [Map & Waypoints](map-and-waypoints#map-layers). Custom network tile sources work
  too — see [Map & Waypoints](map-and-waypoints#adding-your-own-tile-source)
- The USB maintenance flow — nRF52/RP2040 factory erase and bootloader upgrade — is Android-only, and the
  desktop app does not offer it. Use the [Web Flasher](https://flasher.meshtastic.org) instead
- Некоторые специфичные для Android функции (виджеты, отдельные каналы уведомлений) недоступны
- Performance may vary on low-spec hardware running Compose Desktop. The JVM sizes the heap itself, at most a quarter of the machine's RAM, so a small board gets a small heap and a large mesh slows it down
- BLE bonding is not supported on desktop (pairing works without bonding)

## If the app doesn't start

Each launch writes a new `startup.log` to the `.meshtastic` folder in your home folder (`%USERPROFILE%\.meshtastic` on Windows). It lists the app version, the operating system, and the startup steps the app reached. If an error stops the app, a message names the cause and the file.

Attach `startup.log` to your report on the [issue tracker](https://github.com/meshtastic/Meshtastic-Android/issues). Copy it before you start the app again, because the next launch replaces it.

## Связанные темы

- [Подключения](connections) — обзор методов подключения
- [Firmware Updates](firmware) — in-app USB, BLE, and Wi-Fi update all work the same as on Android
- [Map & Waypoints](map-and-waypoints) — base maps, layers, custom tile sources, and what the desktop map does not do

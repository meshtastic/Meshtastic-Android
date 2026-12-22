---
title: Обновления прошивки
parent: Руководство пользователя
nav_order: 13
last_updated: 2026-12-18
description: Обновление встроенного ПО вашей ноды через Bluetooth, Wi-Fi или USB — процесс OTA, каналы обновления версий, предполетную проверку и восстановление.
aliases:
  - firmware
  - update
  - ota
  - flash
---

# Обновления прошивки

Поддерживай свою ноду Meshtastic с помощью последней версии встроенного ПО для получения новых функций, исправлений ошибок и улучшений безопасности.

## Проверка обновлений

1. Открой **Настройки** для подключенной ноды и в разделе **Дополнительно** нажми **Обновление прошивки**. Этот пункт появляется только для нод, поддерживающих OTA.
2. The screen opens with a card for your radio: its picture and name, the firmware it runs, and how the selected release compares: **Up to date**, **Version X is available**, or **Version X is older than this firmware** when installing it would downgrade the radio. **Advanced** on the card shows the PlatformIO target and architecture, for support.
3. Below the card, pick a release channel. The selected release's notes sit under the **Update** button.

![The radio card with an update available](../../assets/screenshots/firmware_radio_card.png)

Приложение также сообщает, когда подключенная нода находится за последним стабильным выпуском. The **Connect** tab shows a **Firmware update available** card naming the installed and the stable version, and a notification says the same once per node and release. Its button reads **Update** when the app can update the node over the current connection, and opens the Firmware Update screen with the stable release selected. It reads **Open Meshtastic Flasher** when the app can't.

## Методы обновления

The Firmware Update screen picks the method from how the node is connected. Its **Update** button carries the method's icon: Bluetooth, Wi-Fi or USB.

| Соединения | nRF52                                   | ESP32                                   | RP2040                    |
| ---------- | --------------------------------------- | --------------------------------------- | ------------------------- |
| Bluetooth  | BLE OTA (по воздуху) | BLE OTA (по воздуху) | —                         |
| Сеть       | —                                       | Wi-Fi OTA                               | —                         |
| USB        | Передача файлов через USB               | —                                       | Передача файлов через USB |

Where the table has no method, the screen says firmware updates are not supported over this connection. Connect another way, or use the [Web Flasher](https://flasher.meshtastic.org).

### OTA (беспроводное обновление) через Bluetooth

Наиболее распространённый способ обновления для пользователей Android:

> ⚠️ **Warning:** Interrupting a firmware update can leave the node unable to boot. Держите телефон рядом и оба устройства включенными до завершения обновления.

1. Ensure your node is connected via Bluetooth.
2. Перейдите на экран "Обновление прошивки".
3. Pick **Stable**, **Alpha**, **Nightly** or **Local File**, then select the desired firmware version.
4. Check the **Before you update** list above the button: the radio is charged or plugged in, this device stays close to it, and the app stays open until it finishes. Over Wi-Fi the second line reads "This device and the radio stay on the same network", over USB "The cable stays plugged in".
5. Нажмите **Обновить**. The update starts right away. With **Erase device during update** on, **Erase and update?** asks first. For **Local File** the button reads **Select Local File** and opens the file picker.
6. Wait for the update to complete. The screen names the step it is on: **Getting your radio ready**, **Sending firmware**, then **Restarting your radio**. While the app is talking to the radio, **Details** shows what it is doing at that moment.

![The checklist above the Update button](../../assets/screenshots/firmware_checklist.png)

![Sending firmware, with the transfer's progress](../../assets/screenshots/firmware_sending.png)

While the update downloads, processes, uploads or verifies, the screen stays on. During an update, including the bootloader review, the system back button or gesture and the arrow in the top bar ask **Stop update?** with **Stop** and **Keep going**. A node that is mid-update stays in update mode until you finish or recover it. You can also tap **Play Chirpy Hop** to play a short runner game: tap to jump, swipe down to crouch. The update's progress stays visible above the game, and back returns to the update screen. When the update finishes or fails, the game stops and offers **Back to update**. Your best score is kept on this device.

![Проверка обновлений прошивки](../../assets/screenshots/firmware_checking.png)

Some boards ship with a bootloader that cannot take a Bluetooth update. For these, the screen shows a warning card before you start, with a hint for the board where one exists. **Don't show again for this device** hides it for that node. When a stock nRF bootloader limits how fast the upload can run, the screen says so during the upload, and again on the success screen, with a link to the Meshtastic nRF52 Bootloader, which makes Bluetooth updates much faster.

#### Очистить устройство при обновлении

Where the app offers it, an **Erase device during update** switch appears above the update button. It is a per-update opt-in and is never remembered.

| Метод           | Что делает стирание                                                                                                                                          |
| --------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| BLE / Wi-Fi OTA | После подтверждения обновления устройство сбрасывается к заводским настройкам. Все настройки и Bluetooth-соединение удалены. |
| USB             | Полностью стирает флэш-память устройства, а затем устанавливает выбранную прошивку с нуля.                                                   |

It is not offered for a local firmware file, during a recovery update, or over USB in the desktop app — the USB erase runs the Android-only maintenance sequence below. Over USB it is offered for nRF52 and RP2040 nodes only, and when the app can't erase one safely, the switch is shown disabled with the reason. После этого устройство необходимо снова настроить и выполнить сопряжение.

### OTA через Wi-Fi (подключенный к сети ESP32)

Когда нода ESP32 подключена по сети, а не по Bluetooth, приложение предлагает \*\* Wi-Fi OTA\*\*, которая отправляет то же обновление по протоколу TCP:

1. Подключиться к ноде по сети (см. [Подключения](connections)).
2. Открой экран "Обновление прошивки" и выбери версию.
3. Нажмите **Обновить**. Держи ноду и телефон в одной сети в течение всего процесса передачи данных.

Wi-Fi OTA installs the ESP32 app image, a `.bin` file, rather than the `.uf2` a USB update uses. The app selects the right file from the release for you.

### Обновление внутри приложения по USB

When your nRF52 or RP2040 node is connected over **USB/serial** (rather than Bluetooth), the Firmware Update screen offers **USB File Transfer**. The app restarts the device into update mode, then shows **Update over USB** as numbered steps: the first, putting the radio in update mode, is already done, and **Choose drive** asks for the device's drive, then the app writes the `.uf2` file onto it. On desktop that step reads **Save firmware** and saves the file through a file picker. This option appears only on a USB/serial connection. It is not available over Bluetooth, and ESP32 nodes have no USB update path in the app.

![Update over USB as numbered steps, as desktop shows them](../../assets/screenshots/firmware_usb_steps.png)

The web app runs the same update over Web Serial: it reboots the node into DFU mode and saves the `.uf2` through the browser's save dialog; pick the node's DFU drive there. Where the browser has no save dialog the file arrives as a download instead, and the update finishes only once you copy it to that drive. It is the only update the web app offers; Bluetooth updates and ESP32 nodes need the Android or desktop app, or the [Web Flasher](https://flasher.meshtastic.org). The release list downloads only on sites the firmware host allows, so a self-hosted copy of the web app updates from a local file.

A vendor nRF bootloader supplied as a `.zip` (e.g. RAK WisBlock RAK4631) can't be copied to the drive. Use the app's bootloader upgrade, or flash the `.zip` with a serial DFU tool such as `adafruit-nrfutil`. Загрузчик, поставляемый в виде `update-....uf2`, **можно** установить, скопировав его на диск; именно так работает обновление загрузчика из самого приложения. Приложение показывает подсказку, когда требуется использование последовательного способа.

### Полное стирание и обновление загрузчика

On a **USB/serial** connection, nRF52 and RP2040 devices can be wiped as part of an update — that is the **Erase device during update** opt-in described earlier on this page. nRF52 devices additionally offer **Upgrade bootloader** where an upgraded bootloader is published for the board; RP2040 devices run no Adafruit bootloader, so they never see it. The upgrade installs the [Meshtastic nRF52 Bootloader](https://github.com/meshtastic/nRF52_Bootloader) release named on the card.

Both are Android-only. They depend on Android's update-drive checks, so the desktop app does not show them — use the [Web Flasher](https://flasher.meshtastic.org) there instead.

Select a firmware version before either one: the app hides both until a release is chosen, because the firmware is reinstalled after the device is wiped or the new bootloader is written.

Both a USB erase and a bootloader upgrade write two files in turn, so you are asked to choose the device's update drive twice: once for the erase or bootloader image, then again for the firmware. Each pass shows its numbered steps. An erase starts as soon as you tap **Choose drive** and pick the drive; a bootloader upgrade first shows the installed and latest versions, and nothing is written until you tap **Install bootloader**. **Skip** reinstalls the firmware without it.

Приложение считывает `INFO_UF2.TXT` с выбранного тобою диска, чтобы убедиться, что это действительно диск обновления устройства, и определить плату до записи чего-либо.

For a bootloader upgrade, the app also reads the installed bootloader version from `INFO_UF2.TXT` and shows it next to the latest release before writing anything. When the running firmware doesn't report its bootloader, the installed version appears only once the device has restarted into update mode. If the two match, the bootloader is left as it is: tap **Next** to reinstall the firmware. Otherwise choose **Install bootloader** to write it, or **Skip** to reinstall the firmware without changing it.

![The installed and latest bootloader before anything is written](../../assets/screenshots/firmware_bootloader_review.png)

On nRF52 the app must already know which Bluetooth stack your device uses before it starts, because it can't read the bootloader until the device has rebooted. If it can't confirm the stack, it refuses to erase and points you at the [Web Flasher](https://flasher.meshtastic.org) instead. In the Web Flasher, choosing the wrong Bluetooth stack can leave the node recoverable only with a hardware programmer.

Once the drive is readable, how an nRF52 device is erased depends on its bootloader:

- **Newer bootloaders erase themselves.** A bootloader that advertises factory-erase support in `INFO_UF2.TXT` (OTAFIX 2.4 and later) takes a single, board-agnostic erase file. The bootloader wipes your settings, channels, keys and the stored node list itself, leaves the installed firmware in place, and comes back as an update drive a second or two later for the firmware file. There is no Bluetooth-stack choice to get wrong on this path.
- **Older bootloaders need a Bluetooth-stack-specific erase.** On these the app writes a small erase program matched to your device's Bluetooth stack, then starts it over the serial port. If the drive reports a different stack than expected, the app refuses rather than guessing.

The app picks the path from what the drive reports; you don't choose it.

### Bootloader version and upgrade over Bluetooth

An nRF52 node on firmware that reports its bootloader version shows it while it runs. The device card on the firmware screen then shows a **Bootloader** row with the latest release beside it, on any connection. Every bootloader before 2.6.0 reports the same value, so those read **Bootloader: older than 2.6.0**. A node that reports no version shows no row. A node that reports the latest release isn't offered an upgrade.

The screen offers **Upgrade bootloader** over Bluetooth when all of these hold:

- the node is connected over Bluetooth
- it reports a bootloader older than the latest release
- a firmware version is selected

Unplug the USB cable before starting. With a cable attached, the new bootloader comes up as an update drive, not over Bluetooth, and the app cannot send the firmware.

The app sends the new bootloader over Bluetooth, then reinstalls the selected firmware, because writing the bootloader erases it. The whole upgrade takes about 10 minutes. Afterward the **Bootloader** row shows the latest release.

Before writing, the app verifies the download and reads the board name from the bootloader. If the package fails verification, nothing is written. Over Bluetooth the upgrade works only on a bootloader that uses Legacy DFU. On any other the update stops with nothing written and the app tries to return the node to its firmware. If it stays in update mode, see [Update Stuck](#update-stuck). If the bootloader names a different board or none, nothing is written and the node restarts into its firmware.

A node that doesn't come back over Bluetooth after the bootloader is written can be finished either way: install the firmware from its update drive over USB, or unplug it, reset it, and use **Resume firmware update** on the **Connect** tab.

### What the nRF52 bootloader does

Version 2.6.0 and later of the Meshtastic nRF52 Bootloader does the following while the update drive is up.

- **Backup.** `CURRENT.UF2` on the drive is a copy of the installed firmware. Copy it off to back up, or back onto the drive to reinstall.
- **Screen.** On a node with a screen, the title reads BOOTLOADER, ERASE, WRONG FILE or NO FIRMWARE, and a progress bar shows the copy.
- **Fault report.** After a fault the bootloader records it once, and the app shows **Bootloader reported a fault:** with the `id`, `pc` and `info` values the first time it reads the drive during a USB update.
- **Wrong file.** A firmware file the board cannot take is refused as WRONG FILE.
- **Interrupted copy.** If the cable is pulled mid-copy, the node has no firmware. Plug it in again and copy the firmware once more.
- **Idle.** After 6 minutes with no update activity, a node with firmware boots it. A node with no firmware keeps waiting.
- **Single-button boards.** The T1000-E and the MeshTracker X1 have no reset button. Hold the button for about 3 seconds while the node powers on to enter update mode. Eject the drive from the computer to leave without copying a file. The app's USB update needs no button.

### Другие способы прошивки

Для восстановления или когда ни OTA, ни внутри приложение USB недоступны:

- Используйте [Meshtastic Web Flasher](https://flasher.meshtastic.org)
- Или инструмент командной строки [Meshtastic CLI](https://meshtastic.org/docs/getting-started/flashing-firmware) на компьютере

## Каналы версий

| Канал          | Описание                                                                                                                                                                                          |
| -------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Стабильная     | Рекомендуется для большинства пользователей; протестированные релизы                                                                                                                              |
| Альфа          | Предварительные релизы; могут содержать ошибки                                                                                                                                                    |
| Локальный файл | Flash a firmware file you select yourself, instead of a downloaded release. The button reads **Select Local File**, and the app asks you to confirm the file name before flashing |

## Предполётная проверка

Перед обновлением:

- [ ] Battery above 50%, recommended. The app itself refuses to start an update only when the node reports 10% or less
- [ ] A stable connection over the method you're updating with: Bluetooth, Wi-Fi, or USB
- [ ] Запишите свои текущие настройки (они могут сброситься при смене мажорной версии)
- [ ] Проверьте примечания к релизу на наличие критических изменений
- [ ] Update the Meshtastic app itself, before or alongside firmware updates, to ensure compatibility

## После обновления

После записи прошивки приложение проверяет обновление и ждёт, пока устройство снова станет доступным:

![Restarting your radio while the app waits for it to reconnect](../../assets/screenshots/firmware_verifying.png)

После успешного обновления:

- The node reboots automatically
- The Bluetooth connection re-establishes
- Убедись, что твои настройки сохранились
- Confirm the new version on the radio card at the top of the Firmware Update screen — it's also shown on the node's detail page and the Connections screen

![Успешное обновление прошивки](../../assets/screenshots/firmware_success.png)

## Устранение неполадок

### Обновление зависло

Если обновление кажется зависшим:

- Give it a minute. After writing the image the app waits up to **60 seconds** for the node to come back and report its new version, so a pause at the verify step is expected.
- If it is still stuck after that, power-cycle the node.
- Attempt the update again.

The message **Verification timed out. Device did not reconnect in time.** means the image was written but the node did not come back within that window. **Try again** waits for the node again without writing anything, and **Done** leaves the screen. If the node still doesn't return, power-cycle it, then reopen the Firmware Update screen and check the version on the radio card before re-running the update.

### The update didn't finish

When an update stops, the screen reads **The update didn't finish** with what to do next. Where the only explanation is a technical error, it says the update stopped before it finished, and **Details** shows that error. **Try again** checks the node again; when a Bluetooth update left it waiting in update mode, the screen offers the recovery update instead.

![Ошибка обновления прошивки](../../assets/screenshots/firmware_error.png)

### Your radio didn't go into update mode

An nRF52 radio on a bootloader older than 2.6.0 often restarts straight back into its firmware when a Bluetooth update asks it to wait in update mode. The screen says so when all of these hold: the radio took the Bluetooth update's restart request, no scan then found it in update mode, its bootloader is older than 2.6.0 or unreported, and the app has a newer bootloader for that board. Update the bootloader over USB, then try the Bluetooth update again: on Android, connect the radio to the app with a cable and tap **Upgrade bootloader** on **Firmware Updates**; from a computer, follow [Update the nRF52 bootloader](https://meshtastic.org/docs/getting-started/flashing-firmware/nrf52/update-nrf52-bootloader/), the guide **Learn more** opens. If the bootloader is already current, forget the radio in the phone's Bluetooth settings, pair it again and retry: a stale pairing can also keep it from going into update mode.

### Radio Won't Boot After Update

A Bluetooth update that stops partway can leave the node waiting in bootloader mode. While the app is disconnected, the **Connect** tab then shows a **Finish updating** card naming the node. Tap **Resume firmware update** and keep the node nearby so the app can re-flash it, or dismiss the card if the update can't be finished from the phone.

If the app told you the Bluetooth update could not be finished, follow the instruction it gave: connect the node over USB and save the firmware onto its update drive. A serial DFU tool such as `adafruit-nrfutil` also works from a computer. A stock nRF bootloader cannot reliably complete an interrupted over-the-air update.

On the Meshtastic nRF52 Bootloader 2.6.0 and later, a dropped Bluetooth update can start over, and where the node waits depends on its power:

- On battery, it waits for the Bluetooth update, so **Resume firmware update** can reach it.
- Plugged into a computer, it shows NO FIRMWARE and comes up as its update drive, not over Bluetooth. Copy your board's firmware `.uf2` onto the drive, or use the [Web Flasher](https://flasher.meshtastic.org). Unplug it to resume over Bluetooth. The app's USB update cannot start here.

Otherwise, if your node fails to boot:

1. Попробуйте подключиться по USB к компьютеру
2. Используйте Web Flasher в режиме восстановления/DFU
3. Прошивайте заведомо рабочую версию прошивки
4. Обратитесь к Discord-серверу Meshtastic для получения инструкций по восстановлению, специфичных для твоего устройства

### Предупреждения о совместимости

On connecting, the app compares the node's firmware against two thresholds and reacts differently to each:

| Версия прошивки                                                                                                 | What you see                                  | What happens                                                                                                                                                                                                                                                                                         |
| --------------------------------------------------------------------------------------------------------------- | --------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Below **2.3.15**                                                                | **Firmware update required.** | The app disconnects from the node. It does not operate against firmware this old.                                                                                                                                                                                    |
| **2.3.15** up to, but not including, **2.5.14** | **Firmware update required**                  | The node stays connected, but the dialog blocks the rest of the app until the firmware is updated. It names the installed, minimum, and latest stable versions. **Update firmware** opens the Firmware Update screen; **Disconnect** drops the node. |
| **2.5.14** or newer                                                             | Nothing                                       | —                                                                                                                                                                                                                                                                                                    |

A version string the app cannot parse is ignored rather than treated as too old, so a transient read never disconnects a working node.

## Связанные темы

- [Подключения](connections) — восстановление соединения после обновления прошивки
- [Руководство по прошивке](https://meshtastic.org/docs/getting-started/flashing-firmware)— полное пошаговое руководство по полной прошивке на meshtastic.org
- [Поддерживаемые устройства](https://meshtastic.org/docs/hardware/devices) — проверьте совместимость прошивки с устройством
- [FAQ](https://meshtastic.org/docs/faq/) — общие вопросы на meshtastic.org

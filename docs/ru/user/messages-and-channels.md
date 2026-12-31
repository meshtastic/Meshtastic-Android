---
title: Сообщения и каналы
parent: Руководство пользователя
nav_order: 3
last_updated: 2026-12-30
description: Отправляйте и получайте сообщения, управляйте каналами, настраивайте шифрование, ищите по перепискам, а также используйте быстрый чат, реакции и действия с сообщениями.
aliases:
  - channels
  - direct-messages
  - messaging
  - conversations
---

# Сообщения и каналы

Meshtastic поддерживает два режима связи: **вещание по каналам** и **личные сообщения**.

## Каналы

Каналы - это общие группы для связи. Все узлы, настроенные с одинаковым ключом канала, могут читать и отправлять сообщения в этом канале.

### Канал по умолчанию

Каждая нода Meshtastic поставляется с каналом **LongFast** по умолчанию. Он зашифрован с помощью хорошо известного ключа по умолчанию, поэтому любой, кто запускает Meshtastic на том же пресете, может его прочитать.

### Безопасность канала

На каждом канале есть значок блокировки, который показывает, насколько хорошо он защищен. Нажми на значок, чтобы увидеть то же объяснение внутри приложения.

| Иконка                                           | Что это значит                                                                                                                                                      |
| ------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Зелёный закрытый замок                           | Канал надежно зашифрован с помощью 128-битного или 256-битного ключа AES.                                                                           |
| Жёлтый открытый замок                            | Канал небезопасно зашифрован — в нем вообще не используется ключ или хорошо известный однобайтовый ключ - и в нем не указано точное местоположение. |
| Красный открытый замок                           | Канал не зашифрован надежно, и по нему передаются точные данные о местоположении.                                                                   |
| Красный открытый замок с предупреждающим значком | Небезопасно зашифрованный, содержащий точные данные о местоположении и передающий эти данные в Интернет через MQTT.                                 |

Key length alone does not change the icon: a 128-bit key and a 256-bit key both show the green lock.

> 🔒 **Security:** Always configure a unique PSK for private communications. Канал по умолчанию намеренно открыт, чтобы новые пользователи могли обнаружить mesh-сеть — но вам следует создать отдельный зашифрованный канал для любой конфиденциальной информации.

### Добавление канала

1. Подключиться к своей ноде. The **Channels** row stays grayed out until the app has a connection — see [Connections](connections).
2. Go to **Settings**, then tap **Channels** under **Configuration**.
3. Нажми кнопку **+** чтобы добавить канал. Редактор открывает новую запись.
4. Set the channel name and the **PSK**, and choose whether the channel uses MQTT uplink and downlink. Naming a new channel generates a fresh 256-bit key for you; the refresh icon beside **PSK** generates another one.
5. Нажми **Сохранить** для закрытия редактора. Изменения все еще только на твоём телефоне.
6. Нажми **Отправить** внизу списка каналов, чтобы записать изменения в ноду. **Отменить** или покинуть экран, не касаясь **Отправить**, отбрасывает их.
7. Optional: share the channels with the people who need access — see [Sharing and importing channels](#sharing-and-importing-channels).

Tapping an existing channel opens the same editor, where you can change the name, the PSK, MQTT uplink and downlink, and position precision. On a channel that is not securely encrypted, **Precise location** is disabled and the precision slider stops at 15 bits. On firmware 2.7.13 or newer the editor also has **Mute on radio**, for your own node and over remote admin. It silences the channel's buzzer, LED and screen alerts on the radio, and its notifications in every app connected to it, except a critical alert or a message that mentions you. A message with a bell character still sets off the radio's bell alerts, if those are on. On the **Messages** tab such a channel shows the mute icon, and its **Mute notifications** dialog says it is muted on the radio. A shared channel code never carries a mute, and an import keeps the mutes the app last read from your node. Every edit on this screen — adding, editing, deleting, or dragging a channel into a new order — waits on **Send** the same way.

### Sharing and importing channels

On the **Channels** screen, tap **Share Channels** to show a QR code and a link for the channels on your node. On Android, sharing the link attaches the QR code as an image too. On desktop, **Save QR code** saves the code as a PNG, as it does in a browser that can't share text. Choose what the code does on the other person's node before you hand it out:

- **Replace** overwrites every channel on their node with yours and applies your LoRa settings.
- **Add** keeps their channels and LoRa settings and appends yours.

On an Android phone with Bluetooth, **Print label** in that dialog prints the code as a channel label on a Niimbot D110 or B1 label printer, the same way a [contact prints as a name tag](nodes#printing-a-name-tag). The label names the first channel, its region and preset, and says whether scanning it adds channels or replaces them. A set of channels whose QR code would be too dense to scan from the label is not printed; share fewer channels to print one.

To take in someone else's channels, use the import button on the same screen: **Scan Shared Channels QR Code**, **Input Shared Channels URL**, or, on a phone with NFC, **Scan Shared Channels NFC**. The **Import channels** dialog lists the incoming channels. A code made with **Replace** opens with **Replace** selected, a code made with **Add** offers only **Add**, and the **Replace** and **Add** control only picks the mode: nothing changes on your node until you tap **Replace channels** or **Add channels**. A channel that forwards messages to or from MQTT, or shares your location, says so on its row.

- **Replace** removes the channels on your node, then lists every LoRa setting that will change. Changes to sending and receiving, such as turning transmit off, come first in their own group.
- **Add** keeps your node's channels and LoRa settings, lets you select the incoming channels you want, and shows how many channel slots are in use. If the selection doesn't fit, a line says how many new channels to uncheck. Only when your node is full can you uncheck a channel already on it to make room, and a red line then says how many of your channels will be removed. An incoming channel with the same name as one of yours but a different key is marked on its row.

The title and the **Cancel** and confirm buttons stay in view while the list scrolls. If the import fails, for example because the node disconnected, a message says so with a **Retry** button. Until the app has read your node's channels, the dialog says so and neither confirm button can be tapped.

A channel link shared into Meshtastic from another app, on its own, opens the same **Import channels** dialog. Any other shared text opens as a message to send.

### Archived Channels

A conversation belongs to the channel it was held on, not to the slot that channel occupied. When a channel leaves your node — you scan a different channel QR, replace a channel's key, or switch the modem preset — its conversation is **archived** rather than deleted or merged into whatever takes the slot.

An archived conversation:

- stays in the **Channels** list under the name the channel had, below the channels on your node, marked with a history icon;
- keeps its full message history, searchable as usual;
- is read-only — you cannot send, reply, or react, because the channel is no longer on the node to send on, and it is not offered as a share target;
- comes back automatically if you re-add that exact channel, taking its messages back to the live slot.

Changing the modem preset archives the channel too: the preset is part of a default channel's identity, so **LongFast** and **MediumFast** are different channels even though neither the name nor the key changed. Changing only the region does not archive anything.

To remove an archived conversation for good, swipe it left in the conversation list, or touch & hold it and delete it from the action bar.

## Личные сообщения

Direct messages (DMs) go to one specific node. When both nodes hold each other's public keys, your node encrypts the message to the other node's public key, so no one else on the mesh can read it — not even nodes that share your channel. A licensed (Ham) node never encrypts: its direct messages go out unencrypted, readable by anyone in range, and only a licensed node accepts them.

Unless your node is licensed, it must already hold the other node's public key before it can send a DM. Keys travel inside node info, which nodes broadcast periodically, so the key usually arrives on its own once you have heard from that node. Until it does, a node that has its own key pair — the default — refuses the send rather than falling back to channel encryption, and the message shows **Recipient key unavailable**.

A public-key conversation carries an encryption icon in its top bar. A green closed lock means the direct message is protected by public-key encryption; a red crossed-out key means the node's public key changed and no longer matches the one your node stored. Tap the icon for the details. This icon describes the conversation's encryption, so it keeps the locks at every firmware version rather than showing the signed or verified badges from the node list. A reply that arrives encrypted with a channel key instead of public-key encryption stays in the same conversation and carries a yellow open lock beside its signal details; anyone with that channel key can read it. Long-press the message for the details.

### Отправка личного сообщения

1. Open the **Messages** tab and select a conversation, or touch & hold a node in the node list and choose **Message**.
2. Введите сообщение и нажмите **"Отправить"**.

On a hardware keyboard, Enter sends the message and Shift+Enter starts a new line. The on-screen keyboard's Enter key always starts a new line.

### Managing the Conversation List

The **Messages** tab lists your conversations. Each row shows what you need at a glance, and you
can act on it directly:

- **Unsent drafts survive.** Type into a conversation and leave without sending, and the text is
  still there when you come back. The row shows it as `Draft: …` in place of the last message —
  an unsent draft is the thing the row is waiting on _you_ for.
- **Unread badge.** A count sits on the row until you open the conversation.
- **Swipe right to mute** (swipe again to unmute) and **swipe left to delete**. A swipe mutes
  until you unmute. Deleting asks first; muting shows a snackbar with **Undo**. These mutes are
  the phone's own; a channel muted on the radio stays muted until you turn off **Mute on radio** in
  the [channel editor](#adding-a-channel).
- **Touch & hold to select** one or more conversations, then use the action bar to **Pin**,
  **Mark unread**, mute or delete them together. The action bar's mute opens **Mute notifications**,
  where you choose **8 hours**, **1 week**, or **Always**, or **Unmute**. When every selected conversation is already
  pinned, **Pin** becomes **Unpin**. Pinned conversations carry a pin marker and rise to the top
  of **their own section**.
- **The list is split into Channels and Direct Messages**, each with a collapsible header and each
  sorted independently — so a pinned direct message rises within its own section, not above the
  Channels one.

### Conversation Bubbles

On Android 11 and later, a message notification can be opened as a floating **bubble** that
stays on top of whatever else you are doing. Tap the bubble icon on the notification to promote
a conversation; Android remembers the choice per conversation, and the system Bubbles settings
control whether they are offered at all.

### Состояние сообщения

Метка статуса отображается только **под твоими** исходящими сообщениями (входящие сообщения от других не имеют метки статуса):

| Состояние                                                   | Значение                                                                                                                                                                                                                                 |
| ----------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Отправка... | Queued or already handed to your node, not yet resolved either way. Both stages share this text, but the icon and color change as it progresses — a yellow upload cloud while queued, a blue arrow once your node has it |
| Доставлено получателю                                       | An acknowledgment came back for a direct message                                                                                                                                                                                         |
| Доставлено получателю - доказано                            | The strongest confirmation. The acknowledgment carried a proof that only the recipient could have produced. Needs firmware 2.8.1 or newer                                |
| Сбой проверки доставки                                      | Something acknowledged the message without the key only the recipient holds, so the acknowledgment doesn't show that the recipient received it                                                                                           |
| Отправлено в сеть                                           | Для широковещательного сообщения в канале — сообщение достигло mesh-сети (у широковещательных сообщений нет подтверждений для каждого получателя)                                                                     |
| Передано, не подтверждено получателем                       | Для личного сообщения, отображается предупреждающим цветом — сообщение было ретранслировано, но подтверждение ещё не получено                                                                                                            |
| Маршрутизация по SF++ цепочке…                              | Находится в процессе маршрутизации/буферизации в цепочке Store & Forward Plus Plus                                                                                                                                   |
| Подтверждено в цепочке SF++                                 | Подтверждена доставка через цепочку SF++                                                                                                                                                                                                 |
| Ошибки                                                      | Delivery failed — tap the status for the specific reason (see [Delivery Errors](#delivery-errors))                                                                                                                    |

Tap the status under any message you sent to open its delivery details. For a failed message, or a direct message marked **Relayed, not confirmed by recipient**, choose **Resend** to send it again. The message keeps its place in the conversation and its status starts over. **Resend** isn't offered for **Channel/key mismatch** or **Message is too large to send**, which a second attempt can't fix, or in an archived conversation.

The same dialog names the relaying node: for a channel message the node that relayed it, and for a direct message the node that relayed the acknowledgment back, such as **Ack relayed by Ridge (0x5A)**. A packet carries only the last byte of the relay's node ID, so the name is the app's best match among the nodes it knows and can be wrong. No line appears when no relay was recorded, when the acknowledgment came straight back from the recipient, or when your node got it over MQTT. An acknowledgment that crossed an MQTT bridge and then reached your node over LoRa names its last LoRa relay, if your node runs firmware 2.7.5 or later.

### Ошибки доставки

Когда сообщение не удаётся доставить, индикатор ошибки показывает, что пошло не так:

| Ошибки                                                     | Значение                                                                                                                                                                                                                                                                                                                                  | Что делать                                                                                                                                    |
| ---------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------- |
| Нет маршрута                                               | Путь к целевой ноде отсутствует                                                                                                                                                                                                                                                                                                           | Получатель может быть не в сети или вне зоны действия mesh-сети. Повторите попытку позже или подойдите ближе. |
| Нет радиоинтерфейса                                        | Нет доступного радиоинтерфейса для отправки                                                                                                                                                                                                                                                                                               | Check that your node is connected and available.                                                                              |
| Не удалось доставить в сеть                                | Retries exhausted. The same label covers three underlying causes — a relay refusing (NAK), a plain timeout, and running out of retransmits. A message a relay already acknowledged keeps **Delivered to mesh** or **Relayed, not confirmed by recipient** when its retransmits run out | Move closer, improve signal, or wait for conditions to improve. Tap the error for the specific cause.         |
| Ограничение скорости                                       | The mesh is throttling you for sending too fast                                                                                                                                                                                                                                                                                           | Wait before sending again.                                                                                                    |
| Не авторизовано                                            | The destination refused the request                                                                                                                                                                                                                                                                                                       | Check you have the right channel and keys for that node.                                                                      |
| Получателю нужен ваш ключ                                  | Direct-message encryption could not complete because the other node does not have your public key yet                                                                                                                                                                                                                                     | Exchange node info — the key travels with it. Common on a first DM to a new contact.                          |
| Ключ получателя недоступен                                 | You do not have the recipient's public key                                                                                                                                                                                                                                                                                                | Wait for their node info to arrive, or ask them to broadcast it.                                                              |
| Не удалось отправить зашифрованное сообщение               | Encryption failed for this direct message                                                                                                                                                                                                                                                                                                 | Verify both nodes have exchanged keys and are on compatible firmware.                                                         |
| Сеанс администратора истёк                                 | A remote-admin session timed out                                                                                                                                                                                                                                                                                                          | Reopen the remote node's settings to start a new session.                                                                     |
| Ключ администратора не авторизован                         | The target node does not accept your admin key                                                                                                                                                                                                                                                                                            | Проверьте соответствие ключа администратора на обоих узлах.                                                                   |
| Несовпадение канала/ключа                                  | Канал/ключ назначения не совпадает                                                                                                                                                                                                                                                                                                        | Убедитесь, что обе ноды используют один и тот же канал и PSK.                                                                 |
| Слишком большое сообщение для отправки                     | Сообщение превышает максимальный размер полезной нагрузки                                                                                                                                                                                                                                                                                 | Сократи сообщение и повтори попытку.                                                                                          |
| Нет ответа приложения                                      | Приложение или плагин не ответили на запрос                                                                                                                                                                                                                                                                                               | Повтори попытку или проверь состояние приложения или модуля назначения.                                                       |
| Ограничение рабочего цикла (Dity cycle) | Достигнут региональный лимит эфирного времени                                                                                                                                                                                                                                                                                             | Дождись сброса окна рабочего цикла.                                                                                           |
| Неверный запрос                                            | Повреждённый или неверный запрос                                                                                                                                                                                                                                                                                                          | Если проблема сохраняется, повтори попытку после обновления или перезапуска приложения.                                       |

> 💡 **Совет:** Большинство ошибок доставки разрешаются сами собой. Если нода доступна с перебоями, mesh-сеть будет повторять попытки. For persistent **No route** errors, check that intermediate Router nodes are online.

## Функции сообщений

### Быстрый чат

Pre-configured messages for rapid communication, useful when typing is impractical (gloves, small screen, urgent):

- The quick chat row is hidden until you turn it on. Open a conversation, tap the overflow menu in the top bar, then tap **Show quick chat menu**. **Hide quick chat menu** puts the row away again.
- The row carries one built-in entry, the 🔔 alert bell. It appends an alert message that includes a bell character, which clients that support it flag as an alert. Every other button on the row is one you created.
- Add, edit, reorder, and delete your own entries from the same overflow menu — tap **Quick chat options**.

![Опция быстрого чата](../../assets/screenshots/messages_quick_chat.png)

Each quick chat entry has a **Name** — the button label, capped at five characters, forced to uppercase, and filled in for you from the message text — and the **Message** it carries. A switch decides what tapping the button does. A new entry starts on **Instantly send**, so a tap sends the message straight away; turn the switch off and the label changes to **Append to message**, which puts the text in the input field for you to edit first.

![Диалог создания быстрого чата с именем, сообщением и переключателем мгновенной отправки](../../assets/screenshots/messages_edit_quick_chat.png)

### Поиск сообщений

Search covers the full history of any conversation, from the chat screen:

1. Откройте переписку (канал или личное сообщение).
2. Нажмите **значок поиска** в верхней панели.
3. Введите текст в поле **"Поиск сообщений…"**. Поиск выполняется по мере твоего ввода по всем сохранённым сообщениям в этой переписке.
4. Используйте счётчик результатов **N / M** и стрелки **вперёд / назад** для перехода между совпадениями, которые подсвечиваются в переписке.

![Панель поиска сообщений со счётчиком результатов и стрелками вперёд/назад](../../assets/screenshots/messages_search_bar.png)

Search stays within the conversation you opened it from and doesn't reach other channels or contacts. It matches the messages stored on your phone, so it works offline.

### Message filter

The conversation's overflow menu also reaches the message filter, which hides messages containing words you list. **Message Filter** opens its settings, **Show N filtered** reveals what it hid in this conversation, and **Disable filter here** turns it off for this conversation alone. See [Settings — Modules & Admin](settings-module-admin) for the word list.

### Пузырьки сообщения

Сообщения отображаются в виде пузырьков чата — отправленные справа, полученные слева. В каждом пузырьке отображаются отправитель, время и статус доставки. Сообщения с ответами содержат цитируемый предпросмотр исходного сообщения над ответом.

### Форматирование текста

Сообщения поддерживают облегчённую встроенную разметку Markdown. Полученные сообщения отображают оформление со скрытыми символами синтаксиса:

| Тип            | Синтаксис                      | Отображается как      |
| -------------- | ------------------------------ | --------------------- |
| Жирный         | `**жирный**`                   | **жирный**            |
| Курсив         | `*курсив*`                     | _курсив_              |
| Зачёркнутый    | `~~зачёркнутый~~`              | ~~зачёркнутый~~       |
| Встроенный код | `` `код` ``                    | моноширинный `код`    |
| Ссылка         | `[текст](https://example.com)` | нажимаемая **ссылка** |

При создании сообщения установите фокус на поле ввода и введите не менее трёх символов — под полем появится **панель форматирования**. Выделите текст и нажмите на стиль, чтобы применить его (повторное нажатие убирает форматирование); если текст не выделен, будет вставлена пустая пара символов разметки, а курсор окажется между ними. Кнопка вставки ссылки открывает диалог для ввода URL-адреса. As you type, the field shows the styled text, but the message you send still contains the Markdown characters.

Formatting is carried as literal characters on the mesh, the same bytes the Apple client sends. Clients that don't support Markdown (older apps, plain firmware clients) show the raw `**`/`~~` characters. URLs, email addresses, and phone numbers are auto-linked whether or not you use Markdown.

### Упоминания

Введите `@` при написании сообщения, чтобы упомянуть ноду — по мере твоего ввода будет появляться список подходящих контактов. В полученном сообщении упоминание отображается как выделенный элемент с именем ноды; нажмите на него, чтобы сразу перейти на страницу сведений о ноде.

### Реакции

Реагируйте на сообщения с помощью эмодзи:

- **Touch & hold** a message — or double-tap it — to raise a quick reaction bar above the bubble. Opening the bar sends nothing.
- Tap an emoji in the bar to send it; tap **More reactions** to open the full picker, or anywhere outside
  the bar to dismiss it without sending. A reaction is a real mesh packet, so it only goes out
  when you pick an emoji.
- Реакции появляются под пузырьком сообщения
- Несколько пользователей могут отреагировать на одно и то же сообщение
- Реагируйте на свои сообщения или сообщения других
- Touch & hold a reaction badge to open the same bar
- Tap a reaction badge to see who reacted. A received reaction names the node that relayed it, and the delivery details of your own reaction name the relay the same way a sent message does

![Значки реакций-эмодзи, отображаемые под сообщением](../../assets/screenshots/messages_reaction.png)

Reactions use less mesh bandwidth than full text messages.

### Replying

**Swipe a message to the right** to reply to it — the composer opens with that message quoted.
Swiping past the reply threshold arms the action; releasing before it springs back with nothing sent.
Reply is also in the actions sheet, reached by touching & holding and then tapping **More message actions**.

### Day Separators

Messages are grouped by day. The separator above the first message of each day reads **Today**
or **Yesterday** for the two most recent days, and the date itself for older ones.

### Jump to Latest

Scrolling back through a conversation raises a jump-to-latest control. When messages arrive
while you are scrolled up, it names the most recent sender and adds a count of the other unread
messages. That count is messages, not people — five unread from one person reads as their name
**+4**.

### Действия с сообщениями

Touch & hold or double-tap a message to open the quick reaction bar, then tap **More message actions**
(the overflow icon on that bar) to open the actions sheet. The emoji row runs across the top of the
sheet — that is where reactions live. Beneath it, **Signed · verified** appears on a message whose
signature your node checked against the sender's key, and **Delivery proven**, **Delivery proof
failed**, or **Delivery proof unchecked** appears when the acknowledgment for your message carried
a delivery proof. The message's timestamp and delivery status follow, and for a received message
the node that relayed it to you, such as **Relayed by Ridge (0x5A)**. No relay shows for a message
heard directly from its sender or one your node got over MQTT. A message that crossed an MQTT bridge
and then reached your node over LoRa shows its last LoRa relay, if your node runs firmware 2.7.5 or
later. Then these actions:

- **Ответить** — процитировать сообщение в твоём ответе
- **Copy** — copy the message text to the clipboard
- **Translate** — translate a received message into your device language, and toggle between the original and translated text (Google Play build only; uses on-device translation). The first translation into a language asks to download a one-time language model and tells you its size, then translates once the download finishes. If the download fails, or the message is already in your language, the app says so instead of translating
- **Select** — start multi-select, so you can act on several messages at once
- **Delete** — remove the message from this phone. It works on any message in the conversation, yours or not, and does not remove it from anyone else's node or phone

### Приоритет сообщений

The app sends every message you compose at the same, default priority — there is no
emergency or alert tier to choose, and nothing in the app raises a direct message above a
channel broadcast. Any prioritizing between them happens in firmware, not here. (The app
does mark some of its own internal traffic, such as admin and traceroute packets, as
reliable or background, but that is not something you control from the message composer.)

### Ограничения сообщений

- **Максимальная длина**: 200 байт (примерно 200 символов для текста в ASCII)
- The 200-byte cap applies to the in-app composer — the mesh payload limit itself is 233 bytes, so messages from other senders (e.g., App Functions) may arrive slightly longer
- **Ограничение скорости**: Mesh-сеть обеспечивает справедливое распределение эфирного времени; большой объем сообщений может быть ограничен
- **Доставка**: Сообщения автоматически повторяются при отсутствии подтверждения

## Рекомендации

- Используйте каналы для координации в группах
- Используйте личные сообщения для приватного общения один на один
- Пишите короткие сообщения — пропускная способность mesh-сети ограничена
- Настройте шифрование для конфиденциальной связи

## Связанные темы

- [Ноды](nodes) — нажмите на ноду, чтобы начать личный чат
- [Настройки — Радио и пользователь](settings-radio-user) — настройка шифрования каналов и пресетов
- [MQTT](mqtt) — мост для передачи сообщений канала в интернет
- [Конфигурация каналов](https://meshtastic.org/docs/configuration/radio/channels) — подробные параметры каналов на meshtastic.org

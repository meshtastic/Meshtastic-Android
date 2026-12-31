---
title: Sõnumid ja kanalid
parent: Kasutusjuhend
nav_order: 3
last_updated: 2026-12-30
description: Saada ja võta vastu sõnumeid, halda kanaleid, konfigureeri krüpteerimist ning kasuta kiirvestlust, reaktsioone ja sõnumitoiminguid.
aliases:
  - kanalid
  - otsesõnumid
  - messaging
  - conversations
---

# Sõnumid ja kanalid

Meshtastic toetab kahte suhtlusrežiimi: **kanalite levitamine** ja **otsesõnumid**.

## Kanal

Kanalid on jagatud suhtlusgrupid. Kõik sama kanalivõtmega seadistatud sõlmed saavad sellel kanalil sõnumeid lugeda ja saata.

### Vaikekanal

Every Meshtastic node comes with a default **LongFast** channel. It is encrypted with a well-known default key, so anyone running Meshtastic on the same preset can read it.

### Kanali turvalisus

Each channel carries a lock icon that shows how well it is protected. Tap the icon to see the same explanation inside the app.

| Ikoon                              | What it means                                                                                                                                         |
| ---------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------- |
| Green closed lock                  | The channel is securely encrypted, with either a 128-bit or a 256-bit AES key.                                                        |
| Yellow open lock                   | The channel is not securely encrypted — it uses no key at all, or a well-known one-byte key — and it does not carry precise location. |
| Red open lock                      | Not securely encrypted, and the channel carries precise location data.                                                                |
| Red open lock with a warning badge | Not securely encrypted, carrying precise location data, and uplinking that data to the internet over MQTT.                            |

Key length alone does not change the icon: a 128-bit key and a 256-bit key both show the green lock.

> 🔒 **Security:** Always configure a unique PSK for private communications. Vaikimisi kanal on tahtlikult avatud, et uued kasutajad saaksid kärgvõrku avastada – aga kõige tundliku jaoks peaksite looma eraldi krüptitud kanali.

### Lisa kanal

1. Connect to your node. The **Channels** row stays grayed out until the app has a connection — see [Connections](connections).
2. Go to **Settings**, then tap **Channels** under **Configuration**.
3. Tap the **+** button to add a channel. The editor opens on the new entry.
4. Set the channel name and the **PSK**, and choose whether the channel uses MQTT uplink and downlink. Naming a new channel generates a fresh 256-bit key for you; the refresh icon beside **PSK** generates another one.
5. Tap **Save** to close the editor. The change is still only on your phone.
6. Tap **Send** at the bottom of the channel list to write the changes to the node. **Cancel**, or leaving the screen without tapping **Send**, throws them away.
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

## Otsesõnumid

Direct messages (DMs) go to one specific node. When both nodes hold each other's public keys, your node encrypts the message to the other node's public key, so no one else on the mesh can read it — not even nodes that share your channel. A licensed (Ham) node never encrypts: its direct messages go out unencrypted, readable by anyone in range, and only a licensed node accepts them.

Unless your node is licensed, it must already hold the other node's public key before it can send a DM. Keys travel inside node info, which nodes broadcast periodically, so the key usually arrives on its own once you have heard from that node. Until it does, a node that has its own key pair — the default — refuses the send rather than falling back to channel encryption, and the message shows **Recipient key unavailable**.

A public-key conversation carries an encryption icon in its top bar. A green closed lock means the direct message is protected by public-key encryption; a red crossed-out key means the node's public key changed and no longer matches the one your node stored. Tap the icon for the details. This icon describes the conversation's encryption, so it keeps the locks at every firmware version rather than showing the signed or verified badges from the node list. A reply that arrives encrypted with a channel key instead of public-key encryption stays in the same conversation and carries a yellow open lock beside its signal details; anyone with that channel key can read it. Long-press the message for the details.

### Sending a Direct Message

1. Open the **Messages** tab and select a conversation, or touch & hold a node in the node list and choose **Message**.
2. Tippi oma sõnum ja puuduta nuppu **Saada**.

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

### Sõnumi olek

Olekumärgis kuvatakse ainult **sinu enda** väljaminevate sõnumite all (teiste sissetulevate sõnumite puhul olekumärgist ei kuvata):

| Olek                                                      | Tähendus                                                                                                                                                                                                                                 |
| --------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Saadan... | Queued or already handed to your node, not yet resolved either way. Both stages share this text, but the icon and color change as it progresses — a yellow upload cloud while queued, a blue arrow once your node has it |
| Saajale kätte toimetatud                                  | An acknowledgment came back for a direct message                                                                                                                                                                                         |
| Delivered to recipient · proven                           | The strongest confirmation. The acknowledgment carried a proof that only the recipient could have produced. Needs firmware 2.8.1 or newer                                |
| Delivery proof failed                                     | Something acknowledged the message without the key only the recipient holds, so the acknowledgment doesn't show that the recipient received it                                                                                           |
| Kärgvõrku kohale jõudnud                                  | Kanali leviedastuse puhul jõuab sõnum kärgvõrku (leviedastustel puudub saajapõhine kinnitus)                                                                                                                          |
| Vahendatud, saaja pole kinnitanud                         | Otsesõnumi puhul kuvatakse hoiatusvärviga – sõnum edastati, kuid kinnitust pole veel tulnud                                                                                                                                              |
| Marsruutimine SF++ ahela kaudu…                           | Being routed/buffered by the Store & Forward Plus Plus chain                                                                                                                                                         |
| Kinnitatud SF++ ahel                                      | Kinnitatud kohaletoimetamine SF++ keti kaudu                                                                                                                                                                                             |
| Tõrge                                                     | Delivery failed — tap the status for the specific reason (see [Delivery Errors](#delivery-errors))                                                                                                                    |

Tap the status under any message you sent to open its delivery details. For a failed message, or a direct message marked **Relayed, not confirmed by recipient**, choose **Resend** to send it again. The message keeps its place in the conversation and its status starts over. **Resend** isn't offered for **Channel/key mismatch** or **Message is too large to send**, which a second attempt can't fix, or in an archived conversation.

The same dialog names the relaying node: for a channel message the node that relayed it, and for a direct message the node that relayed the acknowledgment back, such as **Ack relayed by Ridge (0x5A)**. A packet carries only the last byte of the relay's node ID, so the name is the app's best match among the nodes it knows and can be wrong. No line appears when no relay was recorded, when the acknowledgment came straight back from the recipient, or when your node got it over MQTT. An acknowledgment that crossed an MQTT bridge and then reached your node over LoRa names its last LoRa relay, if your node runs firmware 2.7.5 or later.

### Delivery Errors

Kui sõnumit ei õnnestu kohale toimetada, näitab veaindikaator, mis valesti läks:

| Tõrge                                    | Tähendab                                                                                                                                                                                                                                                                                                                                  | Mida teha                                                                                                                             |
| ---------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------- |
| Marsruuti pole                           | Sihtkoha sõlmeni pole teed olemas                                                                                                                                                                                                                                                                                                         | Saaja võib olla võrguühenduseta või võrguühenduse levialast väljas. Try later or move closer.         |
| No radio interface                       | No radio interface available to send                                                                                                                                                                                                                                                                                                      | Check that your node is connected and available.                                                                      |
| Failed to deliver to mesh                | Retries exhausted. The same label covers three underlying causes — a relay refusing (NAK), a plain timeout, and running out of retransmits. A message a relay already acknowledged keeps **Delivered to mesh** or **Relayed, not confirmed by recipient** when its retransmits run out | Move closer, improve signal, or wait for conditions to improve. Tap the error for the specific cause. |
| Piiratud määr                            | The mesh is throttling you for sending too fast                                                                                                                                                                                                                                                                                           | Wait before sending again.                                                                                            |
| Pole autoriseeritud                      | The destination refused the request                                                                                                                                                                                                                                                                                                       | Check you have the right channel and keys for that node.                                                              |
| Saaja vajab sinu võtit                   | Direct-message encryption could not complete because the other node does not have your public key yet                                                                                                                                                                                                                                     | Exchange node info — the key travels with it. Common on a first DM to a new contact.                  |
| Saaja võti pole saadaval                 | You do not have the recipient's public key                                                                                                                                                                                                                                                                                                | Wait for their node info to arrive, or ask them to broadcast it.                                                      |
| Krüptitud sõnumi saatmine ebaõnnestus    | Encryption failed for this direct message                                                                                                                                                                                                                                                                                                 | Verify both nodes have exchanged keys and are on compatible firmware.                                                 |
| Admin sessioon aegunud                   | A remote-admin session timed out                                                                                                                                                                                                                                                                                                          | Reopen the remote node's settings to start a new session.                                                             |
| Administraatori võti pole autoriseeritud | The target node does not accept your admin key                                                                                                                                                                                                                                                                                            | Veendu, et administraatori võti sobiks mõlemas sõlmele.                                                               |
| Channel/key mismatch                     | Destination channel/key does not match                                                                                                                                                                                                                                                                                                    | Verify both nodes share the same channel and PSK.                                                                     |
| Sõnum on saatmiseks liiga pikk           | Sõnum ületab maksimaalset sõnumi mahtu                                                                                                                                                                                                                                                                                                    | Lühenda sõnumit ja proovi uuesti.                                                                                     |
| No app response                          | App or plugin did not respond to the request                                                                                                                                                                                                                                                                                              | Proovi uuesti või kontrolli sihtrakenduse või -mooduli olekut.                                                        |
| Töötsükli piirang                        | Regional airtime limit reached                                                                                                                                                                                                                                                                                                            | Oota, kuni töötsükli aken lähtestub.                                                                                  |
| Invalid request                          | Malformed or invalid request                                                                                                                                                                                                                                                                                                              | Retry after updating or restarting the app if this persists.                                                          |

> 💡 **Vihje:** Enamik kohaletoimetamise vigu laheneb iseenesest. If a node is intermittently reachable, the mesh will retry. For persistent **No route** errors, check that intermediate Router nodes are online.

## Sõnumi omadused

### Kiirvestlus

Pre-configured messages for rapid communication, useful when typing is impractical (gloves, small screen, urgent):

- The quick chat row is hidden until you turn it on. Open a conversation, tap the overflow menu in the top bar, then tap **Show quick chat menu**. **Hide quick chat menu** puts the row away again.
- The row carries one built-in entry, the 🔔 alert bell. It appends an alert message that includes a bell character, which clients that support it flag as an alert. Every other button on the row is one you created.
- Add, edit, reorder, and delete your own entries from the same overflow menu — tap **Quick chat options**.

![Kiirvestluse võimalus](../../assets/screenshots/messages_quick_chat.png)

Each quick chat entry has a **Name** — the button label, capped at five characters, forced to uppercase, and filled in for you from the message text — and the **Message** it carries. A switch decides what tapping the button does. A new entry starts on **Instantly send**, so a tap sends the message straight away; turn the switch off and the label changes to **Append to message**, which puts the text in the input field for you to edit first.

[Uus kiirvestluse dialoog nime, sõnumi ja kohese saatmise lülitiga](../../assets/screenshots/messages_edit_quick_chat.png)

### Otsin sõnumeid

Search covers the full history of any conversation, from the chat screen:

1. Ava vestlus (kanal või otsesõnum).
2. Puuduta ülemisel ribal **otsinguikooni**.
3. Tipi väljale **Otsi sõnumeid…**. Otsing toimub tippimise ajal kõigis selle vestluse salvestatud sõnumites.
4. Use the **N / M** result counter and the **previous / next arrows** to jump between matches, which are highlighted in the conversation.

![Sõnumite otsinguriba tulemuste loenduri ja eelmise/järgmise noolega](../../assets/screenshots/messages_search_bar.png)

Search stays within the conversation you opened it from and doesn't reach other channels or contacts. It matches the messages stored on your phone, so it works offline.

### Message filter

The conversation's overflow menu also reaches the message filter, which hides messages containing words you list. **Message Filter** opens its settings, **Show N filtered** reveals what it hid in this conversation, and **Disable filter here** turns it off for this conversation alone. See [Settings — Modules & Admin](settings-module-admin) for the word list.

### Sõnumimullid

Sõnumid kuvatakse vestlusmullidena – saadetud sõnumid paremal, vastuvõetud sõnumid vasakul. Iga mull näitab saatjat, ajatempli ja kohaletoimetamise olekut. Messages with replies include a quoted preview of the original message above the response.

### Teksti vormindamine

Messages support lightweight inline **Markdown**. Received messages render the styling with the syntax characters removed:

| Tüüp             | Syntax                        | Renders as           |
| ---------------- | ----------------------------- | -------------------- |
| Paks             | `**paks**`                    | **paks**             |
| Italic           | `*italic*`                    | _italic_             |
| Läbikriipsutatud | `~~läbikriips~~`              | ~~läbikriips~~       |
| Inline code      | `` `kood` ``                  | monospace `code`     |
| Ühendus          | `[silt](https://example.com)` | a tappable **label** |

When composing, focus the message field and type at least three characters to reveal a **formatting toolbar** below the input. Vali tekst ja puuduta stiili, et see murda (puuduta uuesti, et see eemaldada); kui valikut pole, lisab stiil tühja paari, kusjuures kursor on markerite vahel. Linginupp avab URL-i sisestamiseks dialoogiboksi. As you type, the field shows the styled text, but the message you send still contains the Markdown characters.

Formatting is carried as literal characters on the mesh, the same bytes the Apple client sends. Clients that don't support Markdown (older apps, plain firmware clients) show the raw `**`/`~~` characters. URLs, email addresses, and phone numbers are auto-linked whether or not you use Markdown.

### Mainimine

Type `@` while composing to mention a node — a picker suggests matching contacts as you type. Saadud sõnumis kuvatakse mainimine esiletõstetud kiibina, mis näitab sõlme nime; puuduta seda, et hüpata otse selle sõlme üksikasjade lehele.

### Reaktsioonid

React to messages with emoji:

- **Touch & hold** a message — or double-tap it — to raise a quick reaction bar above the bubble. Opening the bar sends nothing.
- Tap an emoji in the bar to send it; tap **More reactions** to open the full picker, or anywhere outside
  the bar to dismiss it without sending. A reaction is a real mesh packet, so it only goes out
  when you pick an emoji.
- Reaktsioonid kuvatakse sõnumimulli all
- Mitu kasutajat saavad samale sõnumile reageerida
- Reageeri oma või teiste sõnumitele
- Touch & hold a reaction badge to open the same bar
- Tap a reaction badge to see who reacted. A received reaction names the node that relayed it, and the delivery details of your own reaction name the relay the same way a sent message does

![Emotikonide reaktsioonimärgid kuvatakse sõnumi all](../../assets/screenshots/messages_reaction.png)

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

### Message Actions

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

- **Vasta** – tsiteeri oma vastuses sõnumit
- **Copy** — copy the message text to the clipboard
- **Translate** — translate a received message into your device language, and toggle between the original and translated text (Google Play build only; uses on-device translation). The first translation into a language asks to download a one-time language model and tells you its size, then translates once the download finishes. If the download fails, or the message is already in your language, the app says so instead of translating
- **Select** — start multi-select, so you can act on several messages at once
- **Delete** — remove the message from this phone. It works on any message in the conversation, yours or not, and does not remove it from anyone else's node or phone

### Sõnumi prioriteet

The app sends every message you compose at the same, default priority — there is no
emergency or alert tier to choose, and nothing in the app raises a direct message above a
channel broadcast. Any prioritizing between them happens in firmware, not here. (The app
does mark some of its own internal traffic, such as admin and traceroute packets, as
reliable or background, but that is not something you control from the message composer.)

### Message Limits

- **Maximum length:** 200 bytes (approximately 200 characters for ASCII text)
- The 200-byte cap applies to the in-app composer — the mesh payload limit itself is 233 bytes, so messages from other senders (e.g., App Functions) may arrive slightly longer
- **Kiiruse piiramine:** Võrk tagab eetriaja õigluse; suurte sõnumite mahtu võidakse piirata
- **Kohaletoimetamine:** Kui kinnitust ei ole saabunud, proovitakse sõnumeid automaatselt uuesti saata

## Parimad tavad

- Kasuta kanaleid grupi koordineerimiseks
- Kasutage privaatseks inimestevaheliseks suhtluseks otsesõnumeid
- Hoidke sõnumid lühikesed – võrgu ribalaius on piiratud
- Configure encryption for sensitive communications

## Seotud teemad

- [Sõlmed] (nodes) — otsesõnumi alustamiseks puuduta sõlme
- [Seaded — Raadio ja kasutaja](settings-radio-user) — kanalite krüpteerimise ja eelseadete konfimine
- [MQTT](mqtt) — silda kanali sõnumid internetti
- [Kanali konf](https://meshtastic.org/docs/configuration/radio/channels) — üksikasjalikud kanali seaded leiate aadressilt meshtastic.org

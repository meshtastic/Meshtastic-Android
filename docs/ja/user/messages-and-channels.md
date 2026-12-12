---
title: メッセージとチャンネル
nav_order: 3
last_updated: 2026-12-11
description: メッセージの送受信、チャンネルの管理、暗号化の設定、会話の検索、クイックチャット・リアクション・メッセージ操作の使い方を説明します。
aliases:
  - channels
  - direct-messages
  - messaging
  - conversations
---

# メッセージとチャンネル

Meshtastic は、**チャンネルブロードキャスト**と**ダイレクトメッセージ**の 2 つの通信モードをサポートしています。

## チャンネル

チャンネルは、共有された通信グループです。同じチャンネル鍵を設定したすべてのノードが、そのチャンネルでメッセージを読み書きできます。

### デフォルトチャンネル

Every Meshtastic node comes with a default **LongFast** channel. It is encrypted with a well-known default key, so anyone running Meshtastic on the same preset can read it.

### チャンネルのセキュリティ

Each channel carries a lock icon that shows how well it is protected. Tap the icon to see the same explanation inside the app.

| アイコン                               | 意味                                                                                                                                                    |
| ---------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------- |
| Green closed lock                  | The channel is securely encrypted, with either a 128-bit or a 256-bit AES key.                                                        |
| Yellow open lock                   | The channel is not securely encrypted — it uses no key at all, or a well-known one-byte key — and it does not carry precise location. |
| Red open lock                      | Not securely encrypted, and the channel carries precise location data.                                                                |
| Red open lock with a warning badge | Not securely encrypted, carrying precise location data, and uplinking that data to the internet over MQTT.                            |

Key length alone does not change the icon: a 128-bit key and a 256-bit key both show the green lock.

> 🔒 **Security:** Always configure a unique PSK for private communications. デフォルトチャンネルは、新規ユーザーがメッシュを見つけられるよう意図的にオープンになっています。ただし、機密性の高い内容には別途、暗号化されたチャンネルを作成してください。

### チャンネルを追加する

1. Connect to your node. The **Channels** row stays grayed out until the app has a connection — see [Connections](connections).
2. Go to **Settings**, then tap **Channels** under **Configuration**.
3. Tap the **+** button to add a channel. The editor opens on the new entry.
4. Set the channel name and the **PSK**, and choose whether the channel uses MQTT uplink and downlink. Naming a new channel generates a fresh 256-bit key for you; the refresh icon beside **PSK** generates another one.
5. Tap **Save** to close the editor. The change is still only on your phone.
6. Tap **Send** at the bottom of the channel list to write the changes to the node. **Cancel**, or leaving the screen without tapping **Send**, throws them away.
7. Optional: share the channels with the people who need access — see [Sharing and importing channels](#sharing-and-importing-channels).

Tapping an existing channel opens the same editor, where you can change the name, the PSK, MQTT uplink and downlink, and position precision. On a channel that is not securely encrypted, **Precise location** is disabled and the precision slider stops at 15 bits. Every edit on this screen — adding, editing, deleting, or dragging a channel into a new order — waits on **Send** the same way.

### Sharing and importing channels

On the **Channels** screen, tap **Share Channels** to show a QR code and a link for the channels on your node. Choose what the code does on the other person's node before you hand it out:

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

## ダイレクトメッセージ

Direct messages (DMs) go to one specific node. When both nodes hold each other's public keys, your node encrypts the message to the other node's public key, so no one else on the mesh can read it — not even nodes that share your channel. A licensed (Ham) node never encrypts: its direct messages go out unencrypted, readable by anyone in range, and only a licensed node accepts them.

Unless your node is licensed, it must already hold the other node's public key before it can send a DM. Keys travel inside node info, which nodes broadcast periodically, so the key usually arrives on its own once you have heard from that node. Until it does, a node that has its own key pair — the default — refuses the send rather than falling back to channel encryption, and the message shows **Recipient key unavailable**.

A public-key conversation carries an encryption icon in its top bar. A green closed lock means the direct message is protected by public-key encryption; a red crossed-out key means the node's public key changed and no longer matches the one your node stored. Tap the icon for the details. This icon describes the conversation's encryption, so it keeps the locks at every firmware version rather than showing the signed or verified badges from the node list. A reply that arrives encrypted with a channel key instead of public-key encryption stays in the same conversation and carries a yellow open lock beside its signal details; anyone with that channel key can read it. Long-press the message for the details.

### ダイレクトメッセージを送信する

1. Open the **Messages** tab and select a conversation, or touch & hold a node in the node list and choose **Message**.
2. メッセージを入力し、「**送信**」をタップします。

On a hardware keyboard, Enter sends the message and Shift+Enter starts a new line. The on-screen keyboard's Enter key always starts a new line.

### Managing the Conversation List

The **Messages** tab lists your conversations. Each row shows what you need at a glance, and you
can act on it directly:

- **Unsent drafts survive.** Type into a conversation and leave without sending, and the text is
  still there when you come back. The row shows it as `Draft: …` in place of the last message —
  an unsent draft is the thing the row is waiting on _you_ for.
- **Unread badge.** A count sits on the row until you open the conversation.
- **Swipe right to mute** (swipe again to unmute) and **swipe left to delete**. A swipe mutes
  until you unmute. Deleting asks first; muting shows a snackbar with **Undo**.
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

### メッセージの状態

ステータスラベルは、**自分が**送信したメッセージの下にのみ表示されます（他のユーザーからの受信メッセージにはステータスラベルは表示されません）：

| 状態                              | 意味                                                                                                                                                                                                                                       |
| ------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 送信中…                            | Queued or already handed to your node, not yet resolved either way. Both stages share this text, but the icon and color change as it progresses — a yellow upload cloud while queued, a blue arrow once your node has it |
| 受信者に配信済み                        | An acknowledgment came back for a direct message                                                                                                                                                                                         |
| Delivered to recipient · proven | The strongest confirmation. The acknowledgment carried a proof that only the recipient could have produced. Needs firmware 2.8.1 or newer                                |
| Delivery proof failed           | Something acknowledged the message without the key only the recipient holds, so the acknowledgment doesn't show that the recipient received it                                                                                           |
| メッシュに配信済み                       | チャンネルブロードキャストでは、メッセージがメッシュに届いたことを示します（ブロードキャストには受信者ごとの確認応答はありません）                                                                                                                                                                        |
| 中継済み、受信者による確認なし                 | ダイレクトメッセージでは警告色で表示されます。メッセージは中継されましたが、まだ受信確認が返ってきていません                                                                                                                                                                                   |
| SF++ チェーン経由でルーティング中…            | Store & Forward Plus Plus チェーンによってルーティング／バッファリングされています                                                                                                                                                               |
| SF++ チェーンで確認済み                  | SF++ チェーン経由で配信が確認されました                                                                                                                                                                                                                   |
| エラー                             | Delivery failed — tap the status for the specific reason (see [Delivery Errors](#delivery-errors))                                                                                                                    |

Tap the status under any message you sent to open its delivery details. For a failed message, or a direct message marked **Relayed, not confirmed by recipient**, choose **Resend** to send it again. The message keeps its place in the conversation and its status starts over. **Resend** isn't offered for **Channel/key mismatch** or **Message is too large to send**, which a second attempt can't fix, or in an archived conversation.

The same dialog names the relaying node: for a channel message the node that relayed it, and for a direct message the node that relayed the acknowledgment back, such as **Ack relayed by Ridge (0x5A)**. A packet carries only the last byte of the relay's node ID, so the name is the app's best match among the nodes it knows and can be wrong. No line appears when no relay was recorded, when the acknowledgment came straight back from the recipient, or when your node got it over MQTT. An acknowledgment that crossed an MQTT bridge and then reached your node over LoRa names its last LoRa relay, if your node runs firmware 2.7.5 or later.

### 配信エラー

メッセージの配信に失敗すると、エラーインジケーターが何が問題だったかを示します：

| エラー                      | 意味                                                                                                                                                                                                                                                                                                                                        | 対処方法                                                                                                                                  |
| ------------------------ | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------- |
| ルートがありません                | 宛先ノードへの経路が存在しません                                                                                                                                                                                                                                                                                                                          | 受信者がオフラインか、メッシュの範囲外の可能性があります。時間をおくか、距離を縮めてください。                                                                                       |
| No radio interface       | 送信に使える無線インターフェースがありません                                                                                                                                                                                                                                                                                                                    | Check that your node is connected and available.                                                                      |
| メッシュへの配信に失敗しました          | Retries exhausted. The same label covers three underlying causes — a relay refusing (NAK), a plain timeout, and running out of retransmits. A message a relay already acknowledged keeps **Delivered to mesh** or **Relayed, not confirmed by recipient** when its retransmits run out | Move closer, improve signal, or wait for conditions to improve. Tap the error for the specific cause. |
| Rate limited             | The mesh is throttling you for sending too fast                                                                                                                                                                                                                                                                                           | Wait before sending again.                                                                                            |
| Not authorized           | The destination refused the request                                                                                                                                                                                                                                                                                                       | Check you have the right channel and keys for that node.                                                              |
| 受信者にあなたの鍵が必要です           | Direct-message encryption could not complete because the other node does not have your public key yet                                                                                                                                                                                                                                     | Exchange node info — the key travels with it. Common on a first DM to a new contact.                  |
| 受信者の鍵を利用できません            | You do not have the recipient's public key                                                                                                                                                                                                                                                                                                | Wait for their node info to arrive, or ask them to broadcast it.                                                      |
| 暗号化メッセージを送信できませんでした      | Encryption failed for this direct message                                                                                                                                                                                                                                                                                                 | Verify both nodes have exchanged keys and are on compatible firmware.                                                 |
| Admin session expired    | A remote-admin session timed out                                                                                                                                                                                                                                                                                                          | Reopen the remote node's settings to start a new session.                                                             |
| Admin key not authorized | The target node does not accept your admin key                                                                                                                                                                                                                                                                                            | 両方のノードで管理者鍵が一致しているか確認してください。                                                                                                          |
| Channel/key mismatch     | Destination channel/key does not match                                                                                                                                                                                                                                                                                                    | Verify both nodes share the same channel and PSK.                                                                     |
| メッセージが大きすぎて送信できません       | メッセージが最大ペイロードサイズを超えています                                                                                                                                                                                                                                                                                                                   | Shorten the message and try again.                                                                                    |
| No app response          | App or plugin did not respond to the request                                                                                                                                                                                                                                                                                              | Retry or check the destination app or module state.                                                                   |
| Duty cycle limit         | 地域ごとの電波利用時間の上限に達しました                                                                                                                                                                                                                                                                                                                      | Wait for the duty cycle window to reset.                                                                              |
| Invalid request          | Malformed or invalid request                                                                                                                                                                                                                                                                                                              | Retry after updating or restarting the app if this persists.                                                          |

> 💡 **ヒント：** ほとんどの配信エラーは自然に解消します。ノードに断続的に到達できる場合、メッシュは再試行します。 For persistent **No route** errors, check that intermediate Router nodes are online.

## メッセージの機能

### クイックチャット

Pre-configured messages for rapid communication, useful when typing is impractical (gloves, small screen, urgent):

- The quick chat row is hidden until you turn it on. Open a conversation, tap the overflow menu in the top bar, then tap **Show quick chat menu**. **Hide quick chat menu** puts the row away again.
- The row carries one built-in entry, the 🔔 alert bell. It appends an alert message that includes a bell character, which clients that support it flag as an alert. Every other button on the row is one you created.
- Add, edit, reorder, and delete your own entries from the same overflow menu — tap **Quick chat options**.

![クイックチャットのオプション](../../assets/screenshots/messages_quick_chat.png)

Each quick chat entry has a **Name** — the button label, capped at five characters, forced to uppercase, and filled in for you from the message text — and the **Message** it carries. A switch decides what tapping the button does. A new entry starts on **Instantly send**, so a tap sends the message straight away; turn the switch off and the label changes to **Append to message**, which puts the text in the input field for you to edit first.

![名前・メッセージ・即時送信トグルを備えた新規クイックチャットのダイアログ](../../assets/screenshots/messages_edit_quick_chat.png)

### メッセージを検索する

Search covers the full history of any conversation, from the chat screen:

1. 会話（チャンネルまたはダイレクトメッセージ）を開きます。
2. 上部バーの**検索アイコン**をタップします。
3. 「**メッセージを検索…**」欄に入力します。検索は入力に応じて、その会話に保存されているすべてのメッセージを対象に実行されます。
4. **N／M** の結果カウンターと**前へ／次への矢印**を使って、一致箇所間を移動できます。一致箇所は会話内でハイライト表示されます。

![結果カウンターと前へ／次への矢印を備えたメッセージ検索バー](../../assets/screenshots/messages_search_bar.png)

Search stays within the conversation you opened it from and doesn't reach other channels or contacts. It matches the messages stored on your phone, so it works offline.

### Message filter

The conversation's overflow menu also reaches the message filter, which hides messages containing words you list. **Message Filter** opens its settings, **Show N filtered** reveals what it hid in this conversation, and **Disable filter here** turns it off for this conversation alone. See [Settings — Modules & Admin](settings-module-admin) for the word list.

### メッセージの吹き出し

メッセージはチャットの吹き出しとして表示され、送信メッセージは右側、受信メッセージは左側に並びます。各吹き出しには、送信者・タイムスタンプ・配信状況が表示されます。返信付きのメッセージでは、応答の上に元メッセージの引用プレビューが表示されます。

### テキストの書式

メッセージは、軽量なインライン **Markdown** に対応しています。受信したメッセージは、記法の文字が取り除かれた状態でスタイルが適用されて表示されます：

| 種別       | 記法                             | 表示結果          |
| -------- | ------------------------------ | ------------- |
| 太字       | `**bold**`                     | **太字**        |
| 斜体       | `*italic*`                     | _斜体_          |
| 取り消し線    | `~~strike~~`                   | ~~取り消し線~~     |
| インラインコード | `` `code` ``                   | 等幅の `code`    |
| リンク      | `[label](https://example.com)` | タップできる**ラベル** |

メッセージを作成するときは、入力欄にフォーカスして 3 文字以上入力すると、入力欄の下に**書式ツールバー**が表示されます。テキストを選択してスタイルをタップすると、そのテキストが囲まれます（もう一度タップすると解除されます）。選択していない場合は、空のペアが挿入され、カーソルがマーカーの間に置かれます。リンクボタンをタップすると、URL を入力するダイアログが開きます。 As you type, the field shows the styled text, but the message you send still contains the Markdown characters.

Formatting is carried as literal characters on the mesh, the same bytes the Apple client sends. Clients that don't support Markdown (older apps, plain firmware clients) show the raw `**`/`~~` characters. URLs, email addresses, and phone numbers are auto-linked whether or not you use Markdown.

### メンション

メッセージ作成中に `@` を入力するとノードにメンションできます。入力に応じて、一致する連絡先がピッカーに提案されます。受信メッセージでは、メンションはノード名を表示したハイライト付きのチップとして現れます。タップすると、そのノードの詳細ページに直接移動できます。

### リアクション

絵文字でメッセージにリアクションできます：

- **Touch & hold** a message — or double-tap it — to raise a quick reaction bar above the bubble. Opening the bar sends nothing.
- Tap an emoji in the bar to send it; tap **More reactions** to open the full picker, or anywhere outside
  the bar to dismiss it without sending. A reaction is a real mesh packet, so it only goes out
  when you pick an emoji.
- リアクションはメッセージの吹き出しの下に表示されます
- 複数のユーザーが同じメッセージにリアクションできます
- 自分のメッセージにも、他の人のメッセージにもリアクションできます
- Tap a reaction badge to see who reacted. A received reaction names the node that relayed it, and the delivery details of your own reaction name the relay the same way a sent message does

![メッセージの下に表示された絵文字リアクションのバッジ](../../assets/screenshots/messages_reaction.png)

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

### メッセージの操作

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

- **返信：** そのメッセージを引用して返信します
- **Copy** — copy the message text to the clipboard
- **Translate** — translate a received message into your device language, and toggle between the original and translated text (Google Play build only; uses on-device translation). The first translation into a language asks to download a one-time language model and tells you its size, then translates once the download finishes. If the download fails, or the message is already in your language, the app says so instead of translating
- **Select** — start multi-select, so you can act on several messages at once
- **Delete** — remove the message from this phone. It works on any message in the conversation, yours or not, and does not remove it from anyone else's node or phone

### メッセージの優先度

The app sends every message you compose at the same, default priority — there is no
emergency or alert tier to choose, and nothing in the app raises a direct message above a
channel broadcast. Any prioritizing between them happens in firmware, not here. (The app
does mark some of its own internal traffic, such as admin and traceroute packets, as
reliable or background, but that is not something you control from the message composer.)

### メッセージの制限

- **最大長：** 200 バイト（ASCII テキストで約 200 文字）
- The 200-byte cap applies to the in-app composer — the mesh payload limit itself is 233 bytes, so messages from other senders (e.g., App Functions) may arrive slightly longer
- **レート制限：** メッシュは電波利用時間の公平性を確保するため、大量のメッセージは制限されることがあります
- **配信：** 受信確認がない場合、メッセージは自動的に再送されます

## ベストプラクティス

- グループでの連携にはチャンネルを使います
- 個人間のプライベートな通信にはダイレクトメッセージを使います
- メッセージは短くしてください。メッシュの帯域は限られています
- 機密性の高い通信には暗号化を設定します

## 関連トピック

- [ノード](nodes)：ノードをタップするとダイレクトメッセージを開始できます
- [設定：無線機とユーザー](settings-radio-user)：チャンネルの暗号化とプリセットを設定します
- [MQTT](mqtt)：チャンネルのメッセージをインターネットに橋渡しします
- [チャンネル設定](https://meshtastic.org/docs/configuration/radio/channels)：meshtastic.org にある詳細なチャンネル設定

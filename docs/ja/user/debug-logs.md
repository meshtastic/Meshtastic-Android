---
title: デバッグログ
parent: ユーザーガイド
nav_order: 22
last_updated: 2026-12-27
description: アプリのデバッグログをアプリ内で表示・エクスポートし、バグの診断に役立つよう GitHub の issue にキャプチャを添付できます。adb は不要です。
aliases:
  - debug-logs
  - logcat
  - app-logs
  - bug-report
---

# デバッグログ

何か不具合が起きたとき、アプリのデバッグログは、バグ報告に添付できる最も役立つものです。 Meshtastic は、**アプリ内から自動で**ログを取得できます。収集するのに `adb` やパソコンのツールは必要ありません。

「**設定 → 詳細設定 → デバッグパネル**」から「**デバッグパネル**」を開きます。

issue を作成する場合は、ログをエクスポートし（[エクスポート](#exporting)を参照）、[Meshtastic-Android の issue トラッカー](https://github.com/meshtastic/Meshtastic-Android/issues)の報告に `.txt` ファイルを添付してください。問題が起きた瞬間を含むログのキャプチャは、「動かない」という報告を、開発者が実際に追跡できるものに変えます。

## The three tabs

デバッグパネルには 3 つのタブがあります：

- 「**パケット**」：ノードが送受信した、デコード済みのメッシュのトラフィック（プロトコルレベルのメッセージ）。メッシュやルーティングの動作を診断するのに役立ちます。
- **アプリログ**：アプリ自身の診断ログ（Android の _logcat_）。アプリからの警告、エラー、スタックトレースを含みます。通常、バグ報告に必要なのはこちらです。
- 「**ミラー**」：接続中のノードの画面をリアルタイムで表示し、リモートで操作できます。[ミラー](#mirror)を参照してください。

「**パケット**」タブと「**アプリログ**」タブには、それぞれ専用の**エクスポート**ボタンがあり、別々のファイルを作成するため、必要なほう、または両方を取得できます。

## パケットを表示する

「**パケット**」タブには、記録された各パケットが一覧表示されます。タップすると展開され、デコードされたペイロードがあればそれも表示されます。 Under its type, an entry shows how the radio was connected (**Bluetooth**, **Network**, **Serial** or **Demo Mode**) and when that connection started, and **Replayed by the radio** on a packet the radio heard before the app connected. Entries logged by a version before 2.8.7 do not show these.

- 「**検索**」：「**ログ内で検索…**」に入力すると一致した箇所が強調表示され、矢印でその間を移動できます。
- 「**フィルタ**」：独自のテキストのフィルタを追加するか、「**プリセットフィルタ**」から選びます。自分のノード ID、ブロードキャストアドレス `!ffffffff`、`decoded`、今日の日付、各ポート名があります。一致のトグルで、いずれかのフィルタに一致するか、すべてに一致するかを切り替えます。
- **Settings** — the gear icon shows **Packet log**: from one hour to a year, **Keep forever**, or **Don't store**, which deletes the stored packets of every radio, after you confirm, and saves no new ones. Choosing a period again turns the log back on. Node charts, position tracks and traceroutes are built from this log.
- **Clear Logs** — the delete icon removes the stored packets of every radio, after you confirm. New packets are still saved.

In the Android and desktop apps, each radio has its own packet log. **Clear Logs** and **Don't store** clear them all. A shorter period applies to the radio you are using at once, and to another radio's log within about an hour of switching to it.

## アプリログを表示する

「**アプリログ**」タブには、**このアプリだけ**の最新のログの行が表示されます。スマートフォンの他のアプリのログが表示されることはありません。

- **検索**：検索ボックスに入力すると、一致する行に絞り込めます。
- **レベルフィルター**：**V／D／I／W／E** のチップで、Verbose、Debug、Info、Warn、Error の行を切り替えます。レベルをタップすると非表示になり、もう一度タップすると再表示されます。 Fatal の行は常に表示されます。
- **更新**：更新アイコンで最新のログを読み直します。

エラーと警告の行は色付けされ、問題が目立つようになっています。

## ミラー

「**ミラー**」タブには、接続中のノードの画面が表示されます。接続がない場合は「**デバイスに接続されていません。**」、ノードがディスプレイを報告しない場合は「**画面のミラーリングには新しいファームウェアが必要です**」と表示されます。その場合も、十字キーでキーを送ることはできます。

- 「**ミラーオフ／ミラーリング中**」：スイッチで画面を連続して配信し、「**更新**」で 1 フレームだけ取得します。電子ペーパーのディスプレイでは画面の更新が遅いため、「**更新**」を使ってください。
- 「**十字キー**」：矢印キー、「**OK**」「**戻る**」で、ノードのボタンを押します。
- 「**キーボード**」：「**キーボード**」のチップでキー入力を取り込みます。矢印で移動し、Enter が OK、Esc が戻るで、入力したテキストはノードに送られます。タッチパネルのないノードでは、ミラーの画面をタップしても切り替わります。タッチ操作に対応したノードでは、画像をタップまたは長押しするとタッチが送られ、スワイプすると 1 方向の操作が送られます。

タブを離れるとミラーリングは止まり、管理モードのノードでは操作は無効になります。

ミラーリングには、BaseUI で動作し、ファームウェアが 2.8.2 より新しいノードが必要です。 InkHUD のノードはミラーリングできません。Meshtastic UI（MUI）のノードは、MUI のミラーリングを有効にしたファームウェア（どのリリースも有効にしていません）で、BaseUI も動作するボードの場合にのみミラーリングできます。 MUI のノードは一度に 1 つの接続にしか配信しないため、2 つ目のアプリには、1 つ目が止めるまで画像が届きません。

## エクスポート

**ダウンロード**アイコンをタップすると、現在のログをファイルに保存できます。アプリはまず、ファイルに含まれる内容についての警告を表示します。確認したら、システムのファイル選択画面で保存先を選びます。ファイル名にはタイムスタンプが付く（例：`meshtastic_logcat_20260701_143312.txt`）ため、繰り返しエクスポートしても上書きされることはありません。「**パケット**」タブのエクスポートでも、同じ警告が表示されます。

A large packet log takes a while to save. If a **Packets** export stops partway, the file ends with **Export stopped early: older entries are missing**. Export again to get the whole log.

そのファイルを GitHub の issue に添付してください。

> 🔒 **プライバシー：** エクスポートでは、秘密鍵、管理者鍵、セッションのパスキー、チャンネルの PSK が自動的に**伏せられ**、パケットの生のバイトは出力されません。それ以外はすべて残るため、ファイルにはメッセージの本文、正確な位置、ノードの詳細が含まれることがあります。公開で共有する前に内容を確認し、少しでも不安があれば非公開で共有してください。

## デスクトップ

デスクトップアプリにはシステムの logcat がないため、「**アプリログ**」タブは代わりに、アプリ自身がキャプチャしたログ出力を表示します。検索、絞り込み、エクスポートは同じように機能します。リリースビルドでは Info、Warn、Error の行を取得します。Verbose と Debug の行は、開発ビルドでのみ表示されます。

## 関連トピック

- [ヘルプとアプリ内ドキュメント](help-and-docs)：このドキュメントをアプリ内でオフラインで読む
- [接続](connections)：そもそもノードに接続できないことが問題の場合

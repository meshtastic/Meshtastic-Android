---
title: デスクトップアプリ
parent: User Guide
nav_order: 14
last_updated: 2026-12-27
description: Linux、macOS、Windows で Meshtastic デスクトップアプリをインストールして使う方法。接続、機能の対応状況、キーボードショートカットを説明します。
aliases:
  - desktop
  - linux
  - macos
  - windows
  - jvm
---

# デスクトップアプリ

このページでは、Meshtastic デスクトップアプリのインストール、ノードの接続、Android との違いを説明します。デスクトップアプリは Kotlin Multiplatform で Android とコアのコードベースを共有しているため、ほとんどの機能が Linux、macOS、Windows で同じように動作します。

## インストール

### Linux

- [リリースページ](https://github.com/meshtastic/Meshtastic-Android/releases)から、`.deb`、`.rpm`、`.AppImage` のいずれかのパッケージをダウンロードします。それぞれ、x86_64 と arm64（aarch64）のビルドがあります。
- `.deb` は、`fonts-noto-color-emoji` パッケージを推奨パッケージにしています。絵文字はシステムのフォントで描かれるため、Raspberry Pi OS のようなカラー絵文字のフォントがない最小構成のデスクトップでは、これをインストールしないと絵文字が四角で表示されます。 It also recommends `libnotify4`, which desktop notifications need. The `.rpm` and `.AppImage` carry no such recommendations.
- AppImage には独自の更新情報が含まれているため、AppImageUpdate など zsync ベースの更新ツールで、最新の正式リリースにその場で更新できます。
- または、Flathub からインストールします：`flatpak install flathub org.meshtastic.MeshtasticDesktop`
- Or build from source using `./kotlin run -m desktopApp`

### macOS

- [リリースページ](https://github.com/meshtastic/Meshtastic-Android/releases)から `.dmg` パッケージをダウンロードします。 Apple シリコン専用のビルドです。
- または、ソースからビルドします

### Windows

- [リリースページ](https://github.com/meshtastic/Meshtastic-Android/releases)から、`.msi` または `.exe` のインストーラーをダウンロードします。どちらも x64 のビルドです。
- または、ソースからビルドします

## ノードを接続する

3 つの接続方法は、Android と同じく、すべて「**接続**」タブにあります。接続方法の選択で、1 つを選びます。詳しい手順は、[接続](connections)を参照してください。

### USB シリアル（主要）

デスクトップで最も安定した接続方法です：

ノードを USB で接続し、接続方法の選択で「**USB**」を選んで、一覧からノードのシリアルポートをクリックします。ポートが現れたり消えたりすると、一覧は自動で更新されます。

### TCP/IP

ネットワークに接続したノードの場合は、接続方法の選択で「**ネットワーク**」を選び、次のいずれかを行います：

1. 「**ネットワークデバイスをスキャン**」をオンにして、スキャンで見つかったノードをクリックする、または
2. 「**手動でデバイスを追加…**」をクリックし、ノードの IP アドレスまたはホスト名とポート（デフォルト：`4403`）を入力する。

### Bluetooth（BLE）

デスクトップでは、[Kable](https://github.com/JuulLabs/kable) ライブラリを使って Bluetooth Low Energy に対応しています：

1. システムに Bluetooth アダプターがあることを確認し、接続方法の選択で「**Bluetooth**」を選びます。
2. 「**Bluetooth デバイスをスキャン**」をクリックし、一覧からノードを選びます。

## 機能の対応状況

| 機能                              | Android | デスクトップ | 備考                                                                                                                               |
| ------------------------------- | ------- | ------ | -------------------------------------------------------------------------------------------------------------------------------- |
| メッセージング                         | ✓       | ✓      | 完全対応                                                                                                                             |
| ノードリスト                          | ✓       | ✓      | 完全対応                                                                                                                             |
| マップ                             | ✓       | ✓      | ベースマップとオーバーレイの選択、カスタムタイルソースを備えた、操作できる MapLibre のマップ。オフラインの地形（陰影起伏と等高線）はダウンロードできますが、オフラインのベースマップのパックとローカルの `.mbtiles` アーカイブは使えません |
| マップのレイヤー（`.kml`／`.kmz`／GeoJSON） | ✓       | ✓      | Android と同じレイヤーの保存場所とシート。インポートしたファイルはデスクトップのマップに描かれます                                                                            |
| サイトプランナー                        | ✓       | ✓      | Android と同じく、アプリ内でカバレッジの推定を計算し、レイヤーとしてマップに追加します                                                                                  |
| 設定                              | ✓       | ✓      | 完全対応                                                                                                                             |
| Bluetooth（BLE）                  | ✓       | ✓      | デスクトップでは Kable 経由                                                                                                                |
| ファームウェアの更新                      | ✓       | ✓      | アプリ内での USB、BLE、Wi-Fi（ESP32）の更新は、Android と同じように動作します。 USB の保守手順（nRF52／RP2040 の出荷時の状態への消去とブートローダーのアップグレード）は Android のみです           |
| 通知                              | ✓       | ✓      | OS ネイティブの通知                                                                                                                      |
| ウィジェット                          | ✓       | ✗      | Android のみ                                                                                                                       |
| AI アシスタント（Chirpy）               | ✓\*     | ✗      | Google 版の Android のみ                                                                                                             |
| アプリ機能（システム AI）                  | ✓†      | ✗      | Google 版の Android のみ                                                                                                             |

\*Chirpy AI には、対応ハードウェアを備えた Google 版ビルドで Android 14 以降が必要です。

†アプリ機能は、Google 版ビルドで、アプリの操作を Android のシステム AI に公開します。[アプリ機能](app-functions) を参照してください。

## UI の違い

デスクトップアプリは同じ Compose Multiplatform の UI を使い、大きな画面とデスクトップでの操作に合わせて調整しています。

### キーボードショートカット

ショートカットは、macOS では **⌘**（Command）、Windows と Linux では **Ctrl** を使用します。 （Super／Windows キーは割り当てられていません。）

| ショートカット      | 操作           |
| ------------ | ------------ |
| **⌘/Ctrl+Q** | アプリを終了       |
| **⌘/Ctrl+,** | 設定を開く        |
| **⌘/Ctrl+1** | メッセージタブに切り替え |
| **⌘/Ctrl+2** | ノードタブに切り替え   |
| **⌘/Ctrl+3** | マップタブに切り替え   |
| **⌘/Ctrl+4** | 接続タブに切り替え    |
| **⌘/Ctrl+/** | バージョン情報を開く   |

### ウィンドウとシステムトレイ

- **ウィンドウのサイズ変更**：レスポンシブなレイアウトがウィンドウの寸法に合わせて調整されます
- **システムトレイ**：ウィンドウを閉じると、バックグラウンドでメッシュを動かし続けるためにシステムトレイに最小化されます。ただし、トレイのアイコンをクリックしてウィンドウを戻せる場合に限ります。 Linux では、StatusNotifierItem のトレイがあるデスクトップ環境が必要です。そのようなトレイがない場合は、閉じるとアプリが終了します
- **Tray menu** — right-click the tray icon for **Show Meshtastic** or **Quit**. While a node is connected, the menu also shows its name, unread messages and battery level
- **Unread count** — on macOS, the Dock icon shows how many messages are unread
- **More windows** — **Window → Open Map in New Window** opens the map in a window of its own, and **Open in panel** at the top of a conversation or a node's details does the same for that screen
- **Pinned boards** — **Window → Pin board** pins **Telemetry**, **Node Tracker** or **Trace Route** as a small window that stays on top of other apps. Buttons along its top turn **Always on top** off, step the opacity down to 40%, and close it
- **Remembered layout** — windows and boards that are open when you quit come back where they were at the next start
- **Sleep** — the computer stays awake during a firmware update, and during a mesh discovery scan that is set to keep the device awake, for as long as the scan screen stays open
- **マウス操作**：ホバー状態と標準的なデスクトップのナビゲーション

### 通知の設定

デスクトップアプリには、どの通知を表示するかを切り替えるアプリ内のトグルがあります。設定画面の「**アプリ通知**」セクションにあります：「**ダイレクトメッセージの通知**」「**新しいノードの通知**」「**バッテリー残量低下通知**」「**リアクションの通知**」「**ウェイポイントの通知**」。

## 組み込みのドキュメントブラウザー

デスクトップアプリには組み込みのドキュメントブラウザーがあり、アプリを離れずにヘルプの内容をすぐに参照できます。

![目次付きのドキュメントブラウザー](../../assets/screenshots/docs-browser_toc.png)

ブラウザーでは、すべてのドキュメントのページタイトルとキーワードを検索できます：

![ドキュメントブラウザーの検索](../../assets/screenshots/docs-browser_search.png)

個々のドキュメントページは、完全な書式で表示されます：

![ドキュメントページ](../../assets/screenshots/docs-browser_page.png)

## ソースからビルドする

```shell
git clone https://github.com/meshtastic/Meshtastic-Android.git
cd Meshtastic-Android
./kotlin run -m desktopApp
```

要件：

- Nothing to install for the JDK: the `./kotlin` wrapper downloads the Kotlin Toolchain and provisions its own JDK
- デスクトップのみのビルドに Android SDK は不要です

## 既知の制限

- オフラインのベースマップのダウンロードとローカルの `.mbtiles` アーカイブは、デスクトップでは使えません。オフラインの地形は使えます。[マップとウェイポイント](map-and-waypoints)を参照してください。
- `.kml`／`.kmz`／GeoJSON のレイヤーのインポートは使えます。[マップとウェイポイント](map-and-waypoints#map-layers)を参照してください。カスタムのネットワークタイルソースも使えます。[マップとウェイポイント](map-and-waypoints#adding-your-own-tile-source)を参照してください
- USB の保守手順（nRF52／RP2040 の出荷時の状態への消去とブートローダーのアップグレード）は Android のみで、デスクトップアプリにはありません。代わりに [Web Flasher](https://flasher.meshtastic.org) を使ってください
- 一部の Android 固有の機能（ウィジェット、特定の通知チャンネル）は利用できません
- Compose Desktop を実行する性能の低いハードウェアでは、パフォーマンスが異なることがあります。 JVM はヒープのサイズを自分で決め、上限はマシンの RAM の 4 分の 1 です。そのため、小さなボードではヒープも小さくなり、大きなメッシュでは動作が遅くなります
- デスクトップでは BLE のボンディングに対応していません（ボンディングなしでペアリングは使えます）

## If the app doesn't start

Each launch writes a new `startup.log` to the `.meshtastic` folder in your home folder (`%USERPROFILE%\.meshtastic` on Windows). It lists the app version, the operating system, and the startup steps the app reached. If an error stops the app, a message names the cause and the file.

Attach `startup.log` to your report on the [issue tracker](https://github.com/meshtastic/Meshtastic-Android/issues). Copy it before you start the app again, because the next launch replaces it.

## 関連トピック

- [コネクション](connections)：接続方法の概要
- [ファームウェア更新](firmware)：アプリ内での USB、BLE、Wi-Fi の更新は、すべて Android と同じように動作します
- [マップとウェイポイント](map-and-waypoints)：ベースマップ、レイヤー、カスタムタイルソース、デスクトップのマップでできないこと

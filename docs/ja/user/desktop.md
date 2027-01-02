---
title: デスクトップアプリ
parent: User Guide
nav_order: 14
last_updated: 2026-12-31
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
- `.deb` は、`fonts-noto-color-emoji` パッケージを推奨パッケージにしています。絵文字はシステムのフォントで描かれるため、Raspberry Pi OS のようなカラー絵文字のフォントがない最小構成のデスクトップでは、これをインストールしないと絵文字が四角で表示されます。デスクトップ通知に必要な `libnotify4` も推奨パッケージに含まれています。 `.rpm` と `.AppImage` には、こうした推奨パッケージの指定はありません。
- AppImage には独自の更新情報が含まれているため、AppImageUpdate など zsync ベースの更新ツールで、ファイルをそのまま最新の正式リリースに更新できます。
- または、Flathub からインストールします：`flatpak install flathub org.meshtastic.MeshtasticDesktop`
- または、`./kotlin run -m desktopApp` でソースからビルドします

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
| サイトプランナー                        | ✓       | ✓      | Android と同じく、アプリ内で推定カバレッジを計算し、レイヤーとしてマップに追加します                                                                                   |
| 設定                              | ✓       | ✓      | 完全対応                                                                                                                             |
| Bluetooth（BLE）                  | ✓       | ✓      | デスクトップでは Kable 経由                                                                                                                |
| ファームウェアの更新                      | ✓       | ✓      | アプリ内での USB、BLE、Wi-Fi（ESP32）の更新は、Android と同じように動作します。 USB の保守手順（nRF52／RP2040 の出荷時の状態への消去とブートローダーのアップグレード）は Android のみです           |
| 通知                              | ✓       | ✓      | OS ネイティブの通知                                                                                                                      |
| ウィジェット                          | ✓       | ✗      | Android のみ                                                                                                                       |
| AI アシスタント（Chirpy）               | ✓\*     | ✗      | Google 版の Android のみ                                                                                                             |
| アプリ機能（システム AI）                  | ✓†      | ✗      | Google 版の Android のみ                                                                                                             |

\*Chirpy AI には、Google 版ビルド、Android 14 以降、対応ハードウェアが必要です。

†アプリ機能は、Google 版ビルドで、アプリの操作を Android のシステム AI に公開します。[アプリ機能](app-functions)を参照してください。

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
| **⌘/Ctrl+/** | 概要を開く        |

### ウィンドウとシステムトレイ

- **ウィンドウのサイズ変更**：ウィンドウの大きさに合わせてレイアウトが変わります
- **システムトレイ**：ウィンドウを閉じると、バックグラウンドでメッシュを動かし続けるためにシステムトレイに最小化されます。ただし、トレイのアイコンをクリックしてウィンドウを戻せる場合に限ります。 Linux では、StatusNotifierItem のトレイがあるデスクトップ環境が必要です。そのようなトレイがない場合は、閉じるとアプリが終了します
- **トレイメニュー**：トレイのアイコンを右クリックすると、「**Meshtastic を表示**」と「**終了**」が表示されます。ノードに接続している間は、ノードの名前、未読メッセージの数、バッテリー残量も表示されます
- **未読の数**：macOS では、Dock のアイコンに未読メッセージの数が表示されます
- **複数のウィンドウ**：「**ウィンドウ → 新しいウィンドウでマップを開く**」で、マップを専用のウィンドウで開けます。会話やノードの詳細の上部にある「**パネルで開く**」を使うと、その画面も同じように開けます
- **ボードのピン留め**：「**ウィンドウ → ボードをピン留め**」で、「**テレメトリ**」「**ノードトラッカー**」「**ルート追跡**」のいずれかを、ほかのアプリより手前に表示される小さなウィンドウとしてピン留めできます。上端のボタンで、「**常に手前に表示**」をオフにしたり、不透明度を 40% まで段階的に下げたり、ボードを閉じたりできます
- **配置の記憶**：終了したときに開いていたウィンドウとボードは、次に起動したときに同じ場所に表示されます
- **スリープ**：ファームウェアの更新中は、コンピューターがスリープしません。メッシュの探索も、デバイスをスリープさせない設定にしていれば、スキャン画面を開いている間はスリープしません
- **マウス操作**：マウスを重ねたときの表示と、デスクトップの標準的な操作

### 通知の設定

デスクトップアプリには、どの通知を表示するかを切り替えるアプリ内のトグルがあります。設定画面の「**アプリ通知**」セクションにあります：「**ダイレクトメッセージの通知**」「**新しいノードの通知**」「**バッテリー残量低下通知**」「**リアクションの通知**」「**ウェイポイントの通知**」。

On Windows, an app installed with the `.msi` or `.exe` installer shows Windows notifications, where a newer one for a conversation replaces the older one. Clicking one shows the app's window and opens the conversation or screen it is about; once the app has quit, a notification left in the notification center does nothing when clicked. An app run any other way, or one Windows notifications fail for, shows its notifications from the tray icon.

## 組み込みのドキュメントブラウザ

デスクトップアプリには組み込みのドキュメントブラウザがあり、アプリを離れずにヘルプの内容をすぐに参照できます。

![目次付きのドキュメントブラウザ](../../assets/screenshots/docs-browser_toc.png)

ブラウザでは、すべてのドキュメントのページタイトルとキーワードを検索できます：

![ドキュメントブラウザの検索](../../assets/screenshots/docs-browser_search.png)

各ドキュメントページは、書式もそのまま表示されます：

![ドキュメントページ](../../assets/screenshots/docs-browser_page.png)

## ソースからビルドする

```shell
git clone https://github.com/meshtastic/Meshtastic-Android.git
cd Meshtastic-Android
./kotlin run -m desktopApp
```

要件：

- JDK のインストールは不要です。`./kotlin` のラッパーが Kotlin Toolchain をダウンロードし、専用の JDK を用意します
- デスクトップのみのビルドに Android SDK は不要です

## 既知の制限

- オフラインのベースマップのダウンロードとローカルの `.mbtiles` アーカイブは、デスクトップでは使えません。オフラインの地形は使えます。[マップとウェイポイント](map-and-waypoints)を参照してください。
- `.kml`／`.kmz`／GeoJSON のレイヤーのインポートは使えます。[マップとウェイポイント](map-and-waypoints#map-layers)を参照してください。カスタムのネットワークタイルソースも使えます。[マップとウェイポイント](map-and-waypoints#adding-your-own-tile-source)を参照してください
- USB の保守手順（nRF52／RP2040 の出荷時の状態への消去とブートローダーのアップグレード）は Android のみで、デスクトップアプリにはありません。代わりに [Web Flasher](https://flasher.meshtastic.org) を使ってください
- 一部の Android 固有の機能（ウィジェット、特定の通知チャンネル）は利用できません
- Compose Desktop を性能の低いハードウェアで動かすと、パフォーマンスにばらつきが出ることがあります。 JVM はヒープのサイズを自分で決め、上限はマシンの RAM の 4 分の 1 です。そのため、小さなボードではヒープも小さくなり、大きなメッシュでは動作が遅くなります
- デスクトップでは BLE のボンディングに対応していません（ボンディングなしでペアリングは使えます）

## アプリが起動しない場合

アプリは起動するたびに、ホームフォルダーの `.meshtastic` フォルダー（Windows では `%USERPROFILE%\.meshtastic`）に新しい `startup.log` を書き込みます。このファイルには、アプリのバージョン、オペレーティングシステム、起動処理がどこまで進んだかが記録されます。エラーでアプリが停止した場合は、原因とこのファイルの場所を示すメッセージが表示されます。

[issue トラッカー](https://github.com/meshtastic/Meshtastic-Android/issues)で報告するときに、`startup.log` を添付してください。次に起動すると上書きされるため、アプリを再び起動する前にコピーしておいてください。

## 関連トピック

- [接続](connections)：接続方法の概要
- [ファームウェア更新](firmware)：アプリ内での USB、BLE、Wi-Fi の更新は、すべて Android と同じように動作します
- [マップとウェイポイント](map-and-waypoints)：ベースマップ、レイヤー、カスタムタイルソース、デスクトップのマップでできないこと

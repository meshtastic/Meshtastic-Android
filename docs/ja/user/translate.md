---
title: アプリを翻訳する
parent: User Guide
nav_order: 17
last_updated: 2026-12-26
description: アプリとそのドキュメントが Crowdin を通じてどう翻訳されるか、および翻訳に貢献するためのガイドラインを説明します。
aliases:
  - translate
  - crowdin
  - localization
---

# アプリを翻訳する

アプリとアプリ内ドキュメントは Crowdin で翻訳されています。このページでは、貢献する方法を説明します。アプリは、ユーザーインターフェースとアプリ内ドキュメントの両方のコミュニティ翻訳を管理するために [Crowdin](https://crowdin.com/) を使用しています。

## 翻訳される対象

| リソース           | ソースの場所                                                      | 備考                                         |
| -------------- | ----------------------------------------------------------- | ------------------------------------------ |
| UI 文字列         | `core/resources/composeResources/values/strings.xml`        | ボタン、ラベル、メッセージ、およびユーザーに表示されるすべてのテキスト        |
| 設定の名前          | `core/resources/composeResources/values/schema_strings.xml` | Meshtastic の protobuf から生成された、ノードの設定の名前と説明 |
| ユーザーガイドのページ    | `docs/en/user/*.md`                                         | 「ヘルプとドキュメント」に表示されるアプリ内ドキュメント               |
| Fastlane メタデータ | `fastlane/metadata/android/en-US/`                          | Google Play の掲載情報のタイトル、説明、変更履歴             |

> ℹ️ **注意：** 開発者ガイドのページは英語のみです。コントリビューター向けの、コード中心のドキュメントは翻訳されません。

## 貢献する方法

1. **Crowdin プロジェクトにアクセスします。** [Meshtastic Android の Crowdin プロジェクト](https://crowdin.com/project/meshtastic-android) を開き、サインインするか、無料アカウントを作成します。
2. **言語を選びます。** 既存の言語を選択するか、[GitHub の issue](https://github.com/meshtastic/Meshtastic-Android/issues/new) を作成して新しい言語をリクエストします。
3. **文字列を翻訳します。** Crowdin では、左側に英語の原文、右側に自分の翻訳が表示されます。各文字列を翻訳して保存します。
4. **コンテキストを確認します。** 多くの文字列には、スクリーンショットやコンテキストのコメントが含まれています。これらを確認して、テキストがアプリのどこに表示されるかを把握してください。定期的なジョブが Crowdin から翻訳を取り込んでプルリクエストを作成します。メンテナーがそれをマージし、新しいビルドが公開されると、翻訳が反映されます。

> 💡 **ヒント：** 翻訳は短くしてください。 UI 文字列は、ボタン、チップ、狭い列に表示されることがよくあります。翻訳が英語の原文よりも大幅に長くなる場合は、意味が明確なままになる範囲で短縮することを検討してください。

## 新しい言語を追加する

自分の言語が Crowdin にない場合：

1. [GitHub](https://github.com/meshtastic/Meshtastic-Android/issues/new) で issue を作成し、新しいロケールをリクエストします。
2. メンテナーが Crowdin のプロジェクトにその言語を追加します。
3. 追加されたら、翻訳を始められます。アプリは strings フォルダーのあるすべての言語を選択肢に表示するため、その言語を取り込む最初の同期で、アプリにも追加されます。

## 翻訳の構成

Android アプリは、ユーザーに表示されるすべての文字列に **Compose Multiplatform リソース**を使用しています：

```text
core/resources/composeResources/
├── values/              ← English (default)
│   └── strings.xml
├── values-de/           ← German
│   └── strings.xml
├── values-fr/           ← French
│   └── strings.xml
└── ...
```

アプリ内ドキュメントも、`docs/` の下で同様のパターンに従います：

```text
docs/
├── en/user/             ← 英語の原文（デフォルト）
│   ├── onboarding.md
│   └── ...
├── fr/user/             ← フランス語
│   ├── onboarding.md
│   └── ...
├── de/user/             ← ドイツ語
│   └── ...
└── ...
```

アプリの文字列とドキュメントのページは同じロケール名を使うため、`values-de` と `docs/de` は同じ言語です。ほとんどは言語コードだけで、その言語のすべての地域に対応します。言語によっては、地域や文字体系を名前に含みます：`pt-rBR`（ポルトガル語、ブラジル）、`zh-rTW`（中国語、繁体字。`zh` だけの場合は簡体字）、ラテン文字のセルビア語の `b+sr+Latn`（`sr` だけの場合はキリル文字）。 Serbian Latin app strings are on hold for now; its doc pages are translated as usual. ノルウェー語（ブークモール）は `nb` です。

アプリの設定の「**言語設定**」で選ばない限り、アプリはスマートフォンの言語に従います。

Crowdin から来たページには、アプリ内でタイトルの下に「**コミュニティによる翻訳**」と表示されます。 If a page has no Crowdin translation for your language, the Google-flavor Android build machine-translates the English source on the fly and labels it **Auto-translated** instead; FOSS and desktop builds show the English page. Crowdin の翻訳が反映されると、すぐに機械翻訳と置き換わります。

## 翻訳ガイドライン

- 「LoRa」「MQTT」「BLE」「TAK」「SNR」「RSSI」などの技術用語は**翻訳しないでください**。これらは共通です。
- **Device role names stay in English.** Names such as **Client** and **Router** match the other apps and the Meshtastic docs, so they can't be translated. Their descriptions can.
- **プレースホルダーはそのまま保ちます。** `%1$s` や `%d` のような文字列は、実行時に値が埋め込まれます。自分の言語の文法上必要な場合を除き、削除したり並び替えたりしないでください。
- **トーンを合わせます。** アプリは、親しみやすく率直な語り口を使っています。過度に堅い言葉は避けてください。
- **できればテストします。** スマートフォンの言語を切り替えてアプリを開き、実際の画面で翻訳がどう見えるかを確認します。

## 質問がありますか？

特定の文字列のコンテキストについて質問がある場合や、始め方について助けが必要な場合は、[Meshtastic GitHub Discussions](https://github.com/orgs/meshtastic/discussions) のページでディスカッションを作成してください。

Meshtastic をより多くの人に届けるためのご協力に感謝します。

## 関連トピック

- [単位・計測・ロケール](units-and-locale)：アプリが地域に合わせて数値、日付、単位の形式を選ぶ仕組み
- [ヘルプとアプリ内ドキュメント](help-and-docs)：これらのページが公開される、アプリ内のドキュメントブラウザー
- [はじめに](onboarding)：新しいユーザーが、翻訳された文字列に最初に出会う場所

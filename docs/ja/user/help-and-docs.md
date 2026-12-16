---
title: ヘルプとアプリ内ドキュメント
parent: User Guide
nav_order: 21
last_updated: 2026-10-21
description: このドキュメントをアプリ内で閲覧・検索し、オンデバイスの AI アシスタント Chirpy に Meshtastic について質問できます。
aliases:
  - help
  - docs-browser
  - chirpy
  - assistant
---

# ヘルプとアプリ内ドキュメント

このユーザードキュメントは**アプリ内**にも同梱されており、Meshtastic を離れることなくオフラインで読めます。「**設定 → ヘルプとドキュメント**」から開きます。

## 閲覧する

ドキュメントブラウザーには、ユーザーガイドのすべてのページが一覧表示されます。ページをタップすると読めます。画像やページ間のリンクは、ここと同じように動作します。

![アプリ内ドキュメントブラウザーの目次](../../assets/screenshots/docs-browser_toc.png)

### 検索

ドキュメントブラウザーの上部にある検索欄をタップすると、全画面の検索ビューが開きます。入力すると、タイトルとキーワードでページが絞り込まれ、結果は入力に合わせて同じ欄の下で更新されます。戻る矢印か、キーボードの検索ボタンで、ビューを閉じます。ページの一覧を下にスクロールしている間は欄が隠れ、上にスクロールすると再び表示されます。

![アプリ内ドキュメントの検索](../../assets/screenshots/docs-browser_search.png)

ブラウザーで開いたページ：

![アプリ内で表示されたドキュメントページ](../../assets/screenshots/docs-browser_page.png)

### 自分の言語のページ

アプリの言語を英語以外にしている場合、コミュニティによる翻訳があるページはその言語で開き、タイトルの下に「**コミュニティによる翻訳**」と表示されます。 Google 版の Android のビルドでは、コミュニティによる翻訳がないページは英語で開いてから端末上で機械翻訳され、「**自動翻訳**」と表示されます。 FOSS and desktop builds show such a page in English.

## Chirpy：AI アシスタント

**Chirpy** は、この同梱ドキュメントを情報源として、Meshtastic に関する平易な質問に答えます。ドキュメントブラウザーで Chirpy ボタンをタップして質問を入力すると、回答と、関連ページへのリンクが返ってきます。

![ページリンク付きで質問に答える Chirpy AI アシスタント](../../assets/screenshots/docs-browser_chirpy.png)

Chirpy は、Google 版の Android でのみ使えます。 On FOSS and desktop builds the assistant button does not appear at all — the same is true on a phone whose hardware cannot run the on-device model. 閲覧と、ドキュメントブラウザー自体の検索は、どのプラットフォームでも通常どおり使えます。

> 🔒 **プライバシー：** Google 版のビルドを実行している対応スマートフォンでは、Chirpy は Gemini Nano を使って**端末上で**動作します。質問がスマートフォンの外に送られることはありません。初回使用時に、小さなモデルがダウンロードされます。

## 関連トピック

- [アプリを翻訳する](translate)：これらのページが他の言語にどう翻訳されるか
- [アプリ機能](app-functions)：Chirpy とは別の、システム AI 連携

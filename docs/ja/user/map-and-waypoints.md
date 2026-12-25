---
title: マップとウェイポイント
parent: User Guide
nav_order: 6
last_updated: 2026-12-24
description: マップ上でノードの位置を表示し、ウェイポイントを作成・共有し、マップのレイヤー、サイトプランナー、信号調査を管理し、位置の共有とプライバシーを設定します。
aliases:
  - map
  - waypoints
  - gps
  - location
  - site-planner
  - signal-survey
  - map-layers
  - geojson
  - kml
---

# マップとウェイポイント

マップ画面には、メッシュ上のノードの地理的な位置が、共有されたウェイポイントとともに表示されます。

In the web app the map, node maps, tracks, the traceroute map and the discovery map work on MapLibre, and the [Site Planner](#site-planner) and [map layers](#map-layers) work there too. Imported files and coverage estimates last until you reload or close the browser tab, and `.kmz` files can't be imported. Offline terrain downloads are in the Android and desktop apps only, and offline maps and the AR mesh view on Android only.

## マップビュー

マップには次のものが表示されます：

- **ノードの位置：** 位置を報告している各ノードの色付きマーカー
- **ウェイポイント：** 共有された注目地点
- **自分の位置：** 現在の GPS 位置

### ノードのマーカー

位置を報告している各ノードは、そのノードの短縮名を表示する**ノードチップ**マーカーとして表示されます。チップは、そのノード固有のアイデンティティカラー（ノード番号から導かれる一定の色）で色付けされます。ノードリストで使われるのと同じチップなので、どこでも同じ見た目になります。マーカーの色は、オンライン／オフラインの状態を**表しません**。ノードの位置がライブで更新されると、そのマーカーが短く脈打つように点滅します。チップをタップすると、そのノードの詳細が開きます。

互いに 5 m 以内にあるノードは（位置の精度を下げて共有している場合や、同じ場所に設置されている場合によくあります）、角に数が付いた 1 つのチップとして描かれ、お気に入りや自分のノードがあればそれが表示されます。タップすると、その場所のすべてのノードがお気に入りを先頭に一覧表示されます。縮小すると、近くのマーカーはまとめて表示（クラスタリング）されます。クラスターをタップすると、そのノードが収まるようにズームインし、すべてのノードが同じ場所にあるクラスターでは、代わりに一覧が表示されます。「**精度サークルを表示**」がオンの場合は、クラスターの中でも各地点の円が表示されたままです。

### マップの操作

- **ズーム：** ピンチ操作、または +/− ボタンを使います
- **移動：** ドラッグして見て回ります
- 「**中心**」：位置のボタンをタップすると、自分の位置を追従します
- **ノードのタップ：** ノードのマーカーをタップすると詳細を表示します

The floating toolbar provides quick access to the compass, the map type and layers pickers, node filters, the planning tools (Site Planner and Line of sight), and location tracking. コンパスをタップすると北が上に戻り、位置のボタンをタップすると現在の位置を追従します。マップが自分を追従している間は、コンパスをタップすると進行方向のロックのオンとオフが切り替わり、マップがスマートフォンと一緒に回転します。 On **Google Play** builds a refresh button joins them while a network layer is showing; on **FOSS** and **Desktop**, refresh a network layer from its own row in the layers sheet instead.

![コンパス、絞り込み、更新、位置のボタンがあるマップのフローティングツールバー](../../assets/screenshots/map_controls_overlay.png)

### マップを絞り込む

フローティングツールバーの絞り込みボタンをタップすると、「**マップを絞り込む**」が開きます。「**表示**」では、何を描くかを決めます：「**お気に入りのみ**」「**ウェイポイントを表示**」「**精度サークルを表示**」と、最近受信していないノードを非表示にするスライダーがあります。「**ノードの役割**」には、デバイスの役割ごとのチップと、すべての役割を表示する「**すべて**」があります。選択したチップの役割が表示されます。「**ノード**」では、「**オフラインノードを非表示**」「**ダイレクトノードのみ表示**」「**署名されたもののみ**」「**暗号化されたもののみ**」「**MQTT を除外**」「**無視したノードを表示**」「**不明なものを含める**」で、さらに絞り込めます。ノードリストの[絞り込みの切り替え](nodes)と同じルールです。

絞り込みボタンに点が付いている場合は、少なくとも 1 つの絞り込みがノードを隠しています。メッシュが静かだと判断する前に確認してください。「**ウェイポイントを表示**」をオフにすると、自分のものも含めてすべてのウェイポイントが非表示になります。「**無視したノードを表示**」は、ノードリストの「**無視されたノードのみ表示**」とは異なり、無視したノードだけを表示するのではなく、マップに追加します。

## AR メッシュビュー

メッシュビューは、スマートフォンのカメラの映像の上に、ノードとウェイポイントをそれぞれの方向と高さに、距離と位置の経過時間とともに表示します。 It needs a back camera and an orientation sensor, so it appears only on Android phones that have both, on Google Play and FOSS builds alike. デスクトップ版では使えません。開くと、カメラへのアクセスを求め、続いて位置情報を求めます。

Tap the AR button in the map's toolbar to see the whole mesh; if a menu opens, pick **Look around**. The view is filtered by the same **Filter map** settings as the map. The node list's touch & hold menu, a node's detail page, its compass sheet, its position log, and a traceroute map open the view too, as **Find with camera** or **Look around**. ノードから開いた場合は、そのノードと、たどってきた軌跡またはルートだけが表示されます。

- ノードを**タップ**すると詳細ページが、ウェイポイントをタップするとその情報が開きます。
- ノードやウェイポイントを**長押し**すると、その場所を探せます。どれだけ向きを変えて傾ければよいかが表示され、近づくとスマートフォンが小さく振動し、目標に合うと脈打つように振動します。
- 位置の不確かさが自分の場所を含んでいるノードには意味のある方向がないため、代わりに下部のレーダーに表示されます。スマートフォンを下に向けると、レーダーが大きくなります。
- ウェイポイントのジオフェンスは輪郭で表示され、その中にいるときは画面に表示されます。
- マップに表示している[信号調査](#signal-survey)のセッションは、同じ色で、周囲約 300 m までの地面に描かれます。調査の記録中は、その旨と測定値の数が表示されるため、ルートを歩きながらカバレッジが埋まっていく様子を見られます。

スマートフォンの位置に高度がない場合、目標は自分と同じ高さに置かれ、標高はおおよそであると表示されます。カメラにアクセスできない場合や、スマートフォンが熱くなりすぎている間は、コンパスとして動作し続けます。

## Android XR での 3D マップ

Android XR のヘッドセットでは、Google Play 版に「**フルスペース**」ボタンが加わります。フルスペースは、アプリが 3D のコンテンツと空間を共有するヘッドセットのモードです。 There the app stays as its own panel and gains a row of controls:

- **Home Space** leaves Full Space, and **3D map** opens or closes the terrain table.
- **Map panel** docks the 2D map beside the app. **Open in panel**, at the top of a conversation or a node's details, docks that screen too, up to three at once. In Home Space it opens a separate window instead.
- **Meshtastic Hardware Showcase** puts your mesh's nodes on a wall rack and device models on a table, at real size.
- **Cinema rooms** lists rooms to download and open, such as a lighthouse or a space station, and **Leave room** returns to the headset's own surroundings.
- **Passthrough** steps between the headset's own setting, a dimmed room and a hidden room, on headsets that let apps change it.

Turn a palm up to see a card with your node's name, connection, battery level and unread messages. Chirpy stands beside the app and reacts to messages, alerts and lost connections, and a new message plays a sound.

Choosing a cinema room asks for head tracking, and the palm card needs hand tracking, which **Allow hand tracking** in the controls asks for. The showcase, setting the table on a desk and scanning QR codes ask for access to the room's surfaces. Everything else works if you refuse. FOSS builds run on a headset as the flat app only.

**3D map** stands a terrain table beside the app, built from the positions your nodes have shared and centered on your connected node when it has a position. **Show in 3D** in a node's details opens the table centered on that node. テーブルには次のものが表示されます：

- 起伏のある地形。2D マップのラスターのベースマップ（衛星が先頭）を重ねるか、「**標高**」を選ぶと標高の色で表示します
- elevation contours when you turn on **Contours**, in meters or feet by your [units setting](units-and-locale), with the elevation printed along the longer of every fifth line
- 建物（ダウンロードしたオフラインのリージョンがズーム 13 以上に達している場所）
- the names of cities, towns, neighborhoods and lakes from a downloaded offline region, the bigger places first, printed flat on the ground
- 2D マップと同じようなチップで表示されるノード。ルーターなどのインフラのノードは塔として表示されます
- a thin straight line between each pair of nodes that Neighbor Info reports from the last day say hear each other, colored by the weaker direction's signal quality and dashed when only one of the two reports the other
- comets that fly along the links from each node your node hears, colored by signal quality, and along both directions of a traceroute: the last one that had a route, or the one you pick under **Trace routes**
- a pulse from each node your node hears, as its packets arrive, and rings rippling out from the light of a tower that is heard, while **Traffic** is on
- waypoints as pins with their icon and name, and their geofences outlined on the ground; the 2D map's **Show Waypoints** filter hides them here too
- the space station turning slowly over the table, while the space station is the cinema room; it holds still with the headset's Reduce Motion on

Nodes stay live while the table is open: one that moves or first reports a position gets its marker without the ground being rebuilt.

Tap a node for a card with its signal, altitude and when it was last heard. **Center** moves the table to it and **Node Details** opens it in the app. Pinch with both hands to zoom.

The table's control panel holds the base map and **Elevation** chips, **Contours**, **Buildings**, **Places**, **Links** and a **Zoom** slider, plus the credits for what is on the table. **Buildings** appears only when a downloaded region has them, **Places** only when a region is downloaded, and **Links** only when there are links to show. Terrain that isn't already saved downloads as the table builds, which needs a network connection; if that fails the app says the terrain could not be loaded. 位置のあるノードがない場合は、表示するエリアがありません。地形のデータがない場所では、地面は平らに描かれます。

The control panel also has:

- **On desk** — sets the table on a real desk within 3 m, where it returns the next time you open it.
- **Download this area** — downloads the offline region that supplies buildings and place names. It goes away once a downloaded region covers the table.
- **Coverage** — lays saved [Site Planner](#site-planner) estimates over the ground, and appears once one is saved. **Selected node** shows the estimates of the node whose card is open, or your connected node's with no card open; **All estimates** shows every estimate that reaches the table; **Off** hides them. **Light**, **Medium** and **Strong** set how see-through they are. An estimate hidden in the 2D map's layers is hidden here too, and the choices are kept between sessions.
- **Line of sight** — checks the link between two nodes: tap one node, then the other. A rod joins their antennas, colored stretch by stretch as **Clear**, **Fresnel zone partly blocked** or **No line of sight**, and a card shows the verdict over a side view of the ground between them, as [Line of sight](#line-of-sight) on the 2D map does. While it is on, a tap picks an end of the link instead of opening a card. Close the card or tap **Line of sight** again to end the check.
- **Rain radar** — shows NOAA radar over the contiguous United States, refreshed every five minutes. It appears only when the headset's region setting is the United States.
- **Bearings** and **Room markers** — mark each node's direction from your node, on the table's rim or out in the room. Room markers point the right way only after you turn the table to match north.
- **Scan QR codes in view** — watches for a channel or connect code in the room and offers to join or connect.

## Terrain table on a phone

On a phone that supports Google Play Services for AR, the AR button in the Google Play build's main map toolbar offers **View on a table**. It opens the same terrain table over the camera: tap a surface to place it, pinch to resize, and drag to turn.

- **Check a link.** Tap two node labels. The link between them is colored stretch by stretch as **Clear**, **Fresnel zone partly blocked** or **No line of sight**, with a side profile above it. Antenna heights and the frequency are estimates, so treat the result as a guide. Waypoints are not link endpoints.
- **Plan a relay.** Touch & hold the ground to try a relay on a 10 m mast there. A card says how many of the table's nodes it would see; touch & hold elsewhere to move it.

The table needs camera access, and a network connection for any terrain that isn't already saved. If AR can't start, for example because the camera is in use, the app says AR is unavailable.

## ウェイポイント

ウェイポイントは、メッシュの全員に見える、共有された地点です。

### ウェイポイントを作成する

ノードが接続されている必要があります。ウェイポイントを保存するとブロードキャストされるため、接続していない間はマップを長押ししても反応しません。

1. マップ上の目的の場所を長押しします。
2. 名前と、任意で説明を入力します。
3. ウェイポイントのアイコン／絵文字を選びます。
4. 「**送信**」をタップしてメッシュに共有します。

ウェイポイントは、常にプライマリチャンネルでメッシュ全体にブロードキャストされます。メッセージとは異なり、ウェイポイントを 1 つのチャンネルに宛てたり、ダイレクトメッセージとして送ったりすることはできません。

### ウェイポイントのプロパティ

| プロパティ  | 説明                                                             |
| ------ | -------------------------------------------------------------- |
| 名前     | 短い識別子（最大 29 文字）                                                |
| 説明     | 任意の、より詳しい説明                                                    |
| アイコン   | マップ上の視覚的なマーカー絵文字                                               |
| ロック済み  | ロックすると、作成者だけが編集・削除できます                                         |
| 有効期限   | 任意の、自動削除する日時                                                   |
| ジオフェンス | 任意で、出入りを通知するエリア。[ウェイポイントのジオフェンス](#waypoint-geofences)を参照してください |

### ウェイポイントの有効期限

ウェイポイントのエディターで「**有効期限**」をオンにしない限り、ウェイポイントは削除されるまで残ります。スイッチをオンにすると、有効期限は 8 時間後に設定されます。「**日付**」と「**時刻**」で変更できます。その時刻を過ぎるとウェイポイントは削除されるため、集合場所、危険箇所、待ち合わせ場所などの一時的な目印に向いています。

期限切れのウェイポイントは、表示が煩雑にならないよう、自動的にマップから隠されます。有効期限のカウントダウンは、指定した絶対時刻を基準とし、ウェイポイントが作成または受信されてからの経過時間ではありません。

### ウェイポイントのジオフェンス

どのウェイポイントにも**ジオフェンス**（通知エリア）を設定できます。これにより、ノードがそのエリアに進入または退出したときに、あなたや他のメンバーに通知が届きます：

1. プリセットのチップから**ジオフェンスの半径**を設定する（無効にするには**オフ**）か、「**マップ上でエリアを設定**」をタップして、任意の四角形のエリアを描画します。
2. エリアを設定したら、「**進入時に通知**」や「**退出時に通知**」を切り替えます。
3. 任意で「**お気に入りのみ**」を有効にすると、通知をお気に入りのノードに限定できます。

ウェイポイント（およびそのジオフェンス）はメッシュ全体にブロードキャストされるため、デフォルトでは**作成者**だけに通知されます。他の人がジオフェンス付きのウェイポイントを共有した場合、その詳細画面に「**通過を通知する**」の選択肢があり、オンにするとそのウェイポイントの出入りの通知も受け取れます。

### ウェイポイントを管理する

- ウェイポイントをタップすると、名前、説明、ジオフェンスの半径が表示されます。 **Google Play** 版では、最初のタップでマーカーの情報の吹き出しが開きます。吹き出しをタップすると、ウェイポイント自体が開きます
- **ロックされたウェイポイント**は、ロックしたノードだけがメッシュ上で変更できます
- ロックされていないウェイポイントは、ノードに接続していればメッシュの誰でも編集でき、保存するとウェイポイントが再びブロードキャストされます
- 削除を確定すると、自分のコピーが削除されます。他の全員のマップからも削除するには、削除のダイアログで「**全員のデバイスから削除**」を選びます。このボックスは、自分が変更できるウェイポイント（ロックされていないもの、または自分がロックしたもの）で、接続している間だけ表示されます

## マップレイヤー

マップのレイヤーのアイコンをタップすると、「**マップレイヤーを管理**」が開きます。独自のオーバーレイを `.kml`、`.kmz`、GeoJSON 形式でインポートできます。KMZ のグラウンドオーバーレイ（書き出した地形図や航空写真のタイルなど、位置情報付きの画像）も含まれ、指定された範囲に重ねて表示されます。レイヤーを追加するには、「**レイヤーを追加**」でファイルを選ぶか、Meshtastic でファイルを開くか、他のアプリからこのアプリにファイルを共有します。この方法で開いたり共有したりしたファイルは、50 MB（GeoJSON は 10 MB）を超えると拒否されます。「**ネットワークレイヤーを追加**」では、代わりに名前と、KML または GeoJSON のファイルを指す `https://` の URL を入力します（`http://` はデスクトップでも使えますが、Android では `localhost` のみ）。そのレイヤーには、シート内に専用の更新ボタンが付きます。シートは 1 つのページとしてスクロールするため、ダウンロードしたリージョンのリストが長くても、レイヤーのリストに届きます。 **Google Play** 版では、ツールバーの更新ボタンで、表示中のすべてのネットワークレイヤーを一度に再取得します。

メモリを守るため、レイヤーのサイズには上限があります。10 MB を超える GeoJSON のレイヤーと、50 MB を超える KML または KMZ はインポート時に拒否されて描画されず、GeoJSON ではない `.json` ファイルも拒否されます。 **Google Play** 版では、マップで描画できる量より詳細なレイヤーは描画されず、そのレイヤーの名前を示すメッセージが表示されます。

インポートしたレイヤーは、それぞれ表示／非表示を切り替えるトグルと、削除するオプションとともに一覧表示されます。各レイヤー（インポートしたものも組み込みのオーバーレイも）には、オンの間は専用の不透明度のスライダーがあるため、オーバーレイをオフにするだけでなく、薄くすることもできます。 This works on the Google Play build, the FOSS build, and **Desktop**, which shares the same layer store and file picker.

### サイトプランナー

**サイトプランナー**は、送信機の RF カバレッジを推定し、色分けされたオーバーレイとしてマップに描画します。マップのツールバーのサイトプランナーのボタンか、ノードの詳細ページの「**カバレッジを推定**」（位置がわかっているノードにのみ表示）から開きます。フォームには 4 つのセクションがあります：

- 「**サイト／送信機**」：名前、緯度と経度、「**送信出力（W）**」「**周波数（MHz）**」「**アンテナの高さ（m）**」「**アンテナ利得（dBi）**」。「**現在のノードの位置を使用**」や「**マップの中心を使用**」などのチップで、座標を入力できます。
- 「**受信機**」：「**受信機の感度（dBm）**」と「**受信機の高さ（m）**」。
- 「**シミュレーションのオプション**」：「**最大範囲（km）**」（1〜150）。
- 「**表示**」：「**カラーパレット**」。

「**カバレッジを推定**」をタップして実行します。 The app computes the estimate itself, using the ITU-R P.1812 propagation model over Mapterhorn terrain, on Google Play, FOSS, Desktop, and the web app alike. 地形はそのエリアを初めて推定するときにダウンロードされるため、その段階ではネットワーク接続が必要です。失敗した場合は、接続を確認するよう促すメモとともにフォームに戻ります。完了した推定は、「**マップレイヤーを管理**」にカバレッジの推定のレイヤーとして追加され、マップがその場所に移動します。

### Line of sight

**Line of sight** checks whether two nodes can see each other over the terrain between them. Open it from the planning tools button in the map toolbar, then choose a **From** and a **To** node; only nodes with a position are listed, and **From** starts on your connected node.

The sheet reads the ground along the path from the same terrain data as Site Planner, and draws the link from the side: the ground, the straight line between the two antennas, and the first Fresnel zone around that line. The verdict is **Clear** when the ground leaves at least 60% of the zone free, **Fresnel zone partly blocked** when the line clears the ground but the zone does not, and **No line of sight** when the ground reaches the line, with the offending ground marked on the chart. **Elevation unavailable** means the terrain could not be read.

The check uses your primary channel's frequency and estimated antenna heights, as nodes report none: 10 m for routers and base stations, 2 m for every other node. It accounts for terrain and the curve of the earth, not for buildings or trees.

### 信号調査

サイトプランナーはカバレッジを予測し、「**信号調査**」は実際に測定します。レイヤーシートの下部で「**記録**」をオンにしてから、無線機を持って歩くか車で移動します。無線機が LoRa で受信した各パケットが、信号強度（RSSI と SNR）と、その時点のスマートフォンの位置とともに記録されます。調査は受信するだけで、メッシュには何も送信しません。

![信号調査でセッションを記録中のコントロール。色の凡例、ヒートマップのスイッチ、2 つのセッションの一覧](../../assets/screenshots/map_signal_survey.png)

「**記録**」をオンにするたびに新しいセッションが始まり、オフにすると終わります。セッションは記録しながらマップに描かれます。ルートに沿った色付きの四角で、それぞれ、その中で得られた最も良い測定値を表します。四角は道路の縮尺で約 50 m 四方で、ズームアウトすると大きくなるため、市街の縮尺でも調査が見えるままです。

- **色**は、四角の最も良い SNR を、セッションを記録したときのモデムプリセットを基準に評価したもので、信号メーターと同じ評価です。緑は良好、黄はまずまず、オレンジは不良、赤は弱すぎて頼れません。[信号メーターの仕組み](signal-meter)を参照してください。
- **四角をタップ**すると、その SNR と RSSI、含まれる測定値の数、そこで受信したノードの数、最後の測定値が届いた時刻が表示されます。四角から、そこで直接受信した各ノードへ、そのノードの信号の色で線が引かれるため、どのノードがどの通りをカバーしているかがわかります。線は、ノードが共有している精度で、ノードが報告した位置で終わります。位置を共有していないノードには線は引かれません。
- 「**ヒートマップで表示**」で、四角が同じ色のなめらかな光に変わります。各色は、その評価の四角をルートが通った場所で光るため、しばらく立ち止まった場所が、車で通り過ぎた場所より明るく光ることはありません。ヒートマップの表示中は、四角をタップできません。
- **[AR メッシュビュー](#ar-mesh-view)では**、表示中のセッションが周囲の地面に描かれます。
- **セッション**はスイッチの下に、新しい順に一覧表示されます。目のアイコンでセッションのマップへの表示を切り替え、ダウンロードボタンで測定値を CSV として選んだファイルに書き出し、ごみ箱で削除します。

記録はオンにするまでオフで、オフにするかアプリが終了するまでオンのままです。そのため、アプリがバックグラウンドで動作している間も位置情報を使い続けます。測定値は無線機ごとに保存されます。書き出さない限り端末に保存されたままで、データベースのバックアップに含まれます。測定値は無線機のある場所に置かれます。無線機自身の GPS の最後の測位が 15 秒以内であればその位置、そうでなければ、スマートフォンの測位が 15 秒以内で精度が 50 m 以内、または精度を報告していない場合はスマートフォンの位置を使います。位置を固定している無線機や、GPS が静止していると報告している無線機は、その位置に置かれます。ネットワークで接続している無線機は別の場所にある可能性があるため、スマートフォンの位置は、無線機が自身の位置を報告していない間だけ使われます。どちらもない場合は何も記録されず、「**記録**」の下の行に何が足りないかが、アクセスを許可するか位置情報の設定を開くボタンとともに表示されます。無線機が接続されていない間と、接続後の最初の 15 秒間も、記録は一時停止します。信号調査は Android のみで使えます。

## 位置の共有

### 位置の共有を有効にする

ノードは、次のいずれかに基づいて GPS 位置を共有します：

- 「**ブロードキャスト間隔**」：一定の間隔で位置を共有します
- 「**スマート位置情報**」：十分に移動したときだけ共有します。「**最小間隔**」でブロードキャストの最短の間隔を、「**最小距離**」で移動が必要な距離を設定します
- 「**固定位置**」：GPS の測定値の代わりに、手動で入力した緯度、経度、高度を公開します
- 「**GPS モード**」：「**有効**」「**無効**」、またはこのハードウェアにない場合は「**なし**」。「**固定位置**」がオフのときだけ表示されます

位置の動作は「**設定 → デバイス設定 → 位置**」で設定します。保存するとノードが再起動します。接続していない場合、画面は読み取り専用で開き、変更する前に接続するよう促されます。すべての項目については、[設定：無線機とユーザー](settings-radio-user)を参照してください。

### プライバシーに関する注意

> 🔒 **プライバシー：** 位置データは、チャンネル上のすべてのノードにブロードキャストされます。位置を共有したくない場合は、「**GPS モード**」を「**無効**」にするか、別の場所を「**固定位置**」にしてください。正確な場所を知られずに位置の共有を続けるには、「**設定 → チャンネル**」でチャンネルを編集し、「**正確な位置情報**」をオフにして、その下のスライダーを設定します。するとチャンネルは正確な地点ではなく、± の距離で示されるおおよその範囲を公開します。安全に暗号化されていないチャンネル（1 バイトの鍵、デフォルトの鍵、またはプライマリチャンネル、もしくはプライマリがそれらのいずれかであるセカンダリチャンネルで鍵がない場合）では、正確な位置情報は送れません。スイッチは「安全に暗号化されていないチャンネルでは利用できません」と表示されて無効になり、スライダーは 15 ビットまでになります。

## マップソース

どのビルドでも、マップのツールバーからベースマップを選べます。 **Google Play** builds open on Google's own
map types; **FOSS** and **Desktop** builds open on MapLibre's vector styles. ベースマップの選択画面をさらに下に進むと、3 つとも同じラスターのベースマップを選べます：

| ベースマップ                 | 備考                                                                            |
| ---------------------- | ----------------------------------------------------------------------------- |
| 標準／衛星／地形／ハイブリッド        | Google Play のみ。Google 独自のマップの種類                                               |
| Liberty                | Default on FOSS and Desktop. ベクターの道路地図                        |
| Positron               | FOSS and Desktop only. コントラストの低いベクター地図。上に重ねたノードのマーカーが見やすくなります |
| ダーク                    | FOSS and Desktop only. ダークテーマに適したベクター地図                       |
| OpenStreetMap          | 従来のラスターの道路地図タイル                                                               |
| OpenTopoMap            | ラスターの地形図                                                                      |
| USGS Topo／USGS Imagery | 米国のみ対応                                                                        |
| Esri Topo／Esri Imagery | 地形図と衛星画像                                                                      |

レイヤーシートから、どのベースマップの上にもオーバーレイを重ねて表示できます：

- **気象レーダー**：NOAA NEXRAD の反射強度（米国のみ）
- **Hillshade** — terrain relief from an online tile source, on **FOSS** and **Desktop** only; Google
  Play draws hillshade from downloaded offline terrain instead. LoRa の通信距離は地形に制限されるため、リンクが失敗する理由を理解するのに役立ちます

### 独自のタイルソースを追加する

どの XYZ タイルのエンドポイントも、すべてのビルドとデスクトップでベースマップとして追加できます。ベースマップの選択画面の下部にある「**カスタムタイルソースを管理**」を開き、`{z}`、`{x}`、`{y}`（プロバイダーがサブドメインを切り替える場合は `{s}` も）を使った URL テンプレートを貼り付けます。たとえば、国の地図サービス：

```text
https://wmts.geo.admin.ch/1.0.0/ch.swisstopo.pixelkarte-farbe/default/current/3857/{z}/{x}/{y}.jpeg
```

**Android** では、テンプレートに `https://` を使う必要があります。通常の `http://` は `localhost` でのみ使えます。

タイルはディスクにキャッシュされるため、パンしても直前に見ていた部分を再ダウンロードすることはありません。

**Android** では、同じ画面から、完全にオフラインで使うためのローカルの `.mbtiles` アーカイブもインポートできます。

On **FOSS** builds, select a vector base map first — Liberty, Positron, or Dark — since a download is defined
against a vector style and **Start Download** stays disabled over a raster one. 必要なエリアを画面に収めてから、レイヤーシートの「**キャッシュの管理**」セクションで「**ダウンロード開始**」をタップします。現在のズームとその 2 段階先までをカバーする一時停止中のパックが作成されます。パックの行の再生ボタンを押すと、ダウンロードが始まります。オフラインのデータベースを開いている間は、セクションに進捗バーが表示されます。開けない場合は、セクションに「**このデバイスではオフラインマップを利用できません**」と表示され、「**ダウンロード開始**」は使えません。エリアを保存できない場合は、セクションに「**このエリアをオフライン用に保存できませんでした**」と表示されます。

**Google Play** 版では、代わりにレイヤーシートの「**オフライン地図の管理**」セクションで独自のオフラインのリージョンをダウンロードします。公開されている Protomaps のベースマップのデータから取り出した水域、道路、行政界を、ラスタータイルではなく図形として直接描きます。必要なエリアを画面に収めて「**ダウンロード開始**」をタップし、完了したら「**マップに表示**」をオンにして描画します。このスイッチはデフォルトでオフなので、ダウンロードしたものが勝手にライブのマップを覆うことはありません。ネットワークがない場合は、表示されている地名や水域の名前も表示します。**デスクトップ**版にはオフラインのベースマップのダウンロードはありませんが、次に説明するオフラインの地形は使えます。

### オフラインの地形

陰影起伏と等高線もオフライン用にダウンロードできるため、ネットワークがなくても、ダウンロードしたエリアでリンクが失敗する理由がわかります。地形のデータは Mapterhorn から取得しており、マップ上にクレジットが表示されます。 **Google Play** 版では、「**オフライン地図の管理**」のリストにある、ダウンロードした各リージョンに「**地形をダウンロード**」ボタンがあります。地形はそのリージョンに付属して保存容量の上限を共有し、地形には大きすぎるエリアでは、ズームインするか、より小さなリージョンを選ぶよう求められます。地形をダウンロードすると、ボタンが「**陰影起伏**」と「**等高線**」のスイッチに変わります。どちらもオンにするまではオフです。陰影起伏は、その場所でダウンロードした最も詳細な地形より 1 段階先のズームまでは最大の濃さで描かれ、2 段階先で半分の濃さになり、3 段階先で消えます。等高線は描かれ続けます。
**Google Play** 版では、「**陰影起伏**」をオンにすると「**谷に陰影を付ける**」（デフォルトはオフ）も選べます。光に向いている方向にかかわらず、空が見える範囲の狭さに応じて谷や峡谷を暗くします。 On **FOSS** and **Desktop** builds, the layers sheet
has an **Offline Terrain** section of its own: frame the area, tap **Start Download**, and the hillshade and
contours draw automatically from then on, whenever the downloaded area is in view.

On **Google Play**, the **Offline Manager** section also has **Download Terrain Automatically**, on by default. Once you have opened the 3D map or the terrain table on a phone, it keeps terrain for your mesh's area, listed as **3D map area**, and grows it while the app is open. It downloads over mobile data too, so turn it off on a metered plan.

### オフラインで使う

デバイスがネットワークに接続していないときは、マップの上に「**オフライン：キャッシュ済みのマップデータを表示しています**」という表示が出ます。 **Google Play** 版では、ローカルの `.mbtiles` アーカイブをインポートしている場合、ネットワークが切れた瞬間にマップが自動的にそれに切り替わり（オンにする必要はありません）、その間に自分で別のベースマップを選んでいなければ、再接続したときに元に戻ります。 On **FOSS** builds, a downloaded offline area keeps rendering on
its own; the pill is purely informational there. **デスクトップ**版はオフラインの地形をダウンロードしますが、ベースマップのパックはダウンロードしないため、ここでも表示は情報のためのものです。

## 関連トピック

- [ノード](nodes)：ノードリストの表示と絞り込み
- [ノードメトリクス](node-metrics)：各ノードの信号品質と位置履歴
- [ローカルメッシュの探索](discovery)：メッシュのトポロジーを理解するためのルート追跡と隣接ノード情報
- [単位とロケール](units-and-locale)：距離と座標の表示形式

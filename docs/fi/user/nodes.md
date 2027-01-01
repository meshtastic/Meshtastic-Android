---
title: Laitteet
parent: Käyttöopas
nav_order: 4
last_updated: 2027-01-01
description: Selaa, suodata ja lajittele verkon radioita — tarkastele tietoja, signaalin laatua, rooleja ja pikatoimintoja.
aliases:
  - radiolista
  - mesh-radiot
  - vertaisradiot
  - Hyppymääräjakauma
  - remote-shell
  - terminal
---

# Laitteet

Radionäkymässä luetellaan kaikki mesh-verkossasi näkyvät radiot.

## Node list

The node list shows every node your node has heard, including:

- **Node name** — the node's long name, or the display name you gave it (see [Display names](#display-names))
- **Lyhyt nimi** — 4-merkkinen tunniste
- **Signal quality** — SNR, RSSI, and a quality word, shown only for nodes your node heard directly. In the Complete layout a node reached through a relay shows its hop count here instead; a node heard only over MQTT shows neither
- **Viimeksi kuultu** — aika viimeisimmästä yhteydestä
- **Etäisyys** — arvioitu etäisyys (jos sijaintitiedot jaetaan)
- **Elevation** — altitude from the node's last position, shown only when that position carries one
- **Akku** — etäradion akun varaustaso (jos telemetria on käytössä)

### Choosing what the list shows

The list has two densities, set at **Settings → Node Layout**. **Complete** shows every field a node has reported and hides the ones it hasn't. **Compact** fits more nodes on screen and lets you pick the fields yourself — **Power**, **Last Heard Time**, **Relative Last Heard Time**, **Distance and Bearing**, **Hops Away**, **Signal (Direct Only)**, **Channel**, and **Device & Role**. The **Environment Metrics** toggle applies to both densities. A preview above the toggles shows the effect before you leave the screen.

### Node Status indicators

| Ilmaisin                                              | Tarkoitus                                                                  |
| ----------------------------------------------------- | -------------------------------------------------------------------------- |
| Green last-heard time                                 | Radio kuultu viimeisen 2 tunnin aikana                                     |
| Plain last-heard time                                 | Radiosta ei ole kuultu yli 2 tuntiin                                       |
| Orange last-heard time with a crossed-out signal icon | Your radio has no record of hearing this node on its current LoRa settings |
| Struck-through name                                   | Node you have ignored                                                      |
| ⭐ Suosikki                                            | Radio, jonka olet merkinnyt suosikiksi.                    |

There is no separate "away" tier, but the orange unreachable state takes precedence over the
green one: a node can be online and still be unreachable on your current settings. Nodes known
only over MQTT and nodes last heard over the UDP bridge are never shown as unreachable. The orange
state needs your node on firmware 2.8.1 or newer, the first release that reports which nodes it has
heard on its current LoRa settings.

### Radioiden roolit

Radioille voidaan määrittää erilaisia rooleja, jotka vaikuttavat niiden toimintaan verkossa:

| Rooli             | Kuvaus                                                                                                                                                                         |
| ----------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| Client            | Tavallinen käyttäjäradio                                                                                                                                                       |
| Client Base       | Käsittelee suosikkiradioiden liikenteen Router Late -prioriteetilla, kaiken muun liikenteen Client -prioriteetilla                                                             |
| Client Mute       | Vastaanottaa viestejä, mutta ei lähetä niitä edelleen                                                                                                                          |
| Client Hidden     | Kuten Client Mute, mutta piilotetaan myös radioluettelosta                                                                                                                     |
| Router            | Priorisoi viestien välittämistä; pysyy hereillä välittääkseen viestejä                                                                                                         |
| Router Late       | Infrastruktuuriradio, joka lähettää viestin uudelleen kerran, mutta vasta kaikkien muiden tilojen jälkeen (tarjoaa lisäpeittoa)                             |
| ~~Router Client~~ | ⚠️ **Vanhentunut** (poistettu laiteohjelmistossa 2.3.15) — ei enää valittavissa; käytä sen sijaan Router- tai Client-roolia |
| ~~Repeater~~      | ⚠️ **Vanhentunut** (poistettu laiteohjelmistossa 2.7.11) — ei enää valittavissa; käytä sen sijaan Router-roolia             |
| Tracker           | Optimoitu sijainnin raportointiin säännöllisin väliajoin                                                                                                                       |
| Sensor            | Optimoitu telemetrian raportointiin                                                                                                                                            |
| TAK               | Yhteensopiva TAK-järjestelmien kanssa (lähettää ja vastaanottaa CoT-viestejä)                                                                               |
| TAK Tracker       | Vain TAK-sijainnin raportointi                                                                                                                                                 |
| Lost and Found    | Sends its position to the default channel as a text message at regular intervals, to help recover a lost node                                                                  |

### Choosing a role

Useimpien käyttäjien kannattaa käyttää oletusarvoista **Client**-roolia. Harkitse muuta roolia seuraavissa tilanteissa:

- **Router** — Sinulla on radio kiinteässä, korkealla sijaitsevassa paikassa, jossa on luotettava virransyöttö (katto, mäki). Routerit pysyvät jatkuvasti hereillä välittääkseen muiden viestejä ja ovat tärkeitä verkon peittoalueen laajentamisessa. Don't use Router on battery-powered handheld nodes.
- **Router Late** — Infrastruktuuriradio, joka lähettää paketit uudelleen kerran, mutta vasta kaikkien muiden reititystilojen jälkeen. Tarjoaa lisäpeittoa paikallisille ryhmille kilpailematta ensisijaisten Routerien kanssa.
- **Client Base** — Käsittelee suosikkiradioihisi menevän tai niistä tulevan liikenteen Router Late -prioriteetilla (varmistaen näille viesteille ylimääräisen välityspeiton), samalla kun kaikki muu käsitellään tavallisen Client-roolin tavoin.
- **Client Mute** — Voit vastaanottaa verkkoliikennettä, mutta et osallistu viestien välittämiseen. Useful for monitoring-only nodes or to reduce congestion in dense areas.
- **Tracker** — An unattended node whose sole purpose is broadcasting its GPS position (e.g., a vehicle, pet, or asset). Nukkuu lähetysten välillä akun säästämiseksi.
- **Sensor** — An unattended node reporting environmental telemetry (temperature, humidity, air quality). Samanlainen virrankulutusprofiili kuin Tracker-roolissa.
- **TAK / TAK Tracker** — Tarvitaan vain yhteensopivuuteen ATAK-/WinTAK-järjestelmien kanssa. Katso [TAK-integraatio](tak) lisätietoja varten.

> 💡 **Vinkki:** Verkko toimii parhaiten, kun suurin osa radioista käyttää **Client**- tai **Router**-roolia. Liian suuri määrä Client Mute (mykistetty) -radioita heikentää mesh-verkon vikasietoisuutta. Liian useat Router -roolin radiot tiheällä alueella voivat aiheuttaa ruuhkaa. Hyvä nyrkkisääntö on yksi Router jokaista 5–10 Client-roolia kohden alueellasi.

### Security indicators

Each node carries one security icon beside its name in the node list. Tap it to read what it means, and choose **Show All Meanings** in that dialog for the full legend. The detail screen shows the same state in words, as a **Security** row that opens the same dialog.

| Kuvake                                                    | Merkitys                                                                                                                                                                                                                                                                                    | Shown for                                                                                         |
| --------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------- |
| Person with a shield check (green)     | **Verified contact** — you verified this node's key in person by exchanging contact QR codes, so its identity is confirmed. The strongest trust the list shows. Your own connected node carries it too                                                      | Any firmware version                                                                              |
| Nodes icon with a shield check (green) | **Signed node** — this node signs its broadcasts with its identity key, so its identity is consistent over time, but you haven't verified it in person. On firmware 2.8 the icon appears from the version alone, before any signed broadcast has been heard | Firmware 2.8 or newer, and any node whose signed broadcast your node has verified |
| 🔒 Closed lock (green)                 | **Public Key Encryption**: a public key is on file and matches, so direct messages to this node are encrypted, unless your own node is licensed                                                                                                                             | Firmware before 2.8, or no reported version                                       |
| 🔓 Open lock (yellow)                  | **No public key**: no public key has been received for this node, so it can't be direct messaged unless your own node is licensed. Use **Request User Info** on the node detail page to ask for one                                                         | Firmware before 2.8, or no reported version                                       |
| Crossed-out key (red)                  | **Public key mismatch** — a different key arrived for this node after one was stored. Investigate before trusting                                                                                                                                                           | Any firmware version                                                                              |

Every node on firmware 2.8 or newer signs its broadcasts, so on that firmware the signed state is the baseline and the locks aren't shown.

Direct messages use public-key encryption, so your node needs the other node's public key before it can send one. It refuses the send rather than falling back to channel encryption. A licensed (Ham) node needs no key: it never encrypts, so its direct messages go out unencrypted, and only a licensed node accepts them. Keys arrive inside node info, which is why an open lock usually clears itself once that node is heard from properly.

A mismatch never replaces the key you already hold. The app keeps the first key it recorded and refuses the new one, as the firmware does, so a stray or hostile node info can't silently break encrypted messaging to a contact. The node's detail page shows both keys, **Public Key on File** and **New Public Key**; touch & hold either one to copy it.

On firmware 2.8 the node number is derived from the public key, but a key that produces a chosen number is easy to generate, so a matching number proves nothing. When both keys produce the node number, the warning says so.

Compare both keys with the owner before trusting either. Only once the owner confirms the new key, for example after resetting a node on firmware older than 2.8, touch & hold the node while connected to your radio, choose **Remove**, and let the two nodes exchange keys again. Removing it any sooner means your node trusts whichever key it hears first, which may not be the owner's key.

## Pikatoiminnot

Radioluettelosta voit:

- **Napauttaa** radiota avataksesi sen tietosivun
- **Kosketa ja pidä painettuna** nähdäksesi pikatoiminnot:
  - **Message**, to open a direct message
  - **Set display name**, to give the node a [local name](#display-names)
  - **Add to favorites** or **Remove from favorites**
  - **Mute notifications** or **Unmute**, shown only once your own node has reported firmware 2.7.18 or newer
  - **Trace Route**, which reads **Trace Route in** _N_ **s** and stays disabled for 30 seconds after any traceroute request
  - **Open Compass**, for a node with a position
  - **Find with camera**, for a node with a position on a phone that supports the [AR mesh view](map-and-waypoints#ar-mesh-view)
  - **Ignore** or **Remove from ignored**
  - **Remove**

While a node is ignored, its favorite, message, trace route, and remove actions are disabled.

Touch & hold **your own node** instead and you get a menu of its own, with only these actions, each shown only while the node is connected:

- **Update status** opens the User settings screen with the cursor already in the Status Message field. It needs firmware 2.7.20 or newer with the Status Message module included. See [Settings — Radio & User](settings-radio-user) for the field itself.
- **Edit name** opens [Settings - Radio & User](settings-radio-user), where you change the name your node broadcasts to everyone.
- **Share Contact** opens the [contact dialog](#sharing-a-contact), on firmware 2.6.8 or newer.

### Requesting on a secondary channel

To send a request on a secondary channel, go to the **Telemetry** section of the node's detail page, touch & hold or right-click the refresh button on the **User Info**, **Traceroute** or **Position** row, and pick a channel under **Request on channel**. The **Exchange position** button in the compass and the refresh buttons of the position and traceroute logs have the same menu. It lists your radio's enabled secondary channels, and doesn't open when there are none.

The other node has to have that channel to read the request. Whether it answers with its position depends on its own position sharing for the channel, not yours.

## Sharing a contact

On a node's detail screen, tap **Share Contact** to produce a link and a QR code for that node. From the same dialog, **Share link** opens the Android share sheet with the QR code attached as an image, so the person you send it to can scan it from another screen (on desktop, **Save QR code** saves the code as a PNG instead), **Write to NFC tag** saves it to a writable NFC tag, and **Copy** puts it on the clipboard. While that dialog is open and in front of you, the phone also offers the same link to any NFC reader, so someone can take the contact by tapping their phone against yours with no tag involved.

Sharing your own contact this way marks it as verified in person, so whoever imports it sees the **Verified contact** icon rather than the signed one. Relaying someone else's contact passes on only what your app had already recorded about them.

### Printing a name tag

On an Android phone with Bluetooth, **Print label** in the same dialog prints the contact as a name tag on a Niimbot D110 label printer loaded with 12 mm die-cut labels, or on a Niimbot B1 loaded with 50 mm wide die-cut labels. The tag carries the contact's QR code, its short and long name, and its node ID. On a D110, a short name that is a single emoji sits on the right like a pin, and the long name becomes the big line.

The print sheet shows the label as it will print. Pick **Label length** to match the roll: 30 mm or 40 mm on a D110, where a 40 mm label adds a header band, and 30 mm, 50 mm round, 70 mm or 80 mm on a B1. A B1 prints a card with a header band across the top, the names and node ID on the left and the QR code on the right; the 80 mm card is the same one, larger. A round label has the band across its top, the short name over the QR code, and the long name and node ID under it. A 70 mm label prints like a stick-on name tag: the band's words large across the top, the long name under them, the short name big beside the QR code, and the node ID in a strip along the bottom. The sheet lays the label out for the D110 until a B1 has been connected, and from then on for the printer used last. Turn the printer on, close the Niimbot app if it is open, and tap the printer when it appears under **Printer**, then tap **Print**. The app remembers the length and the printer, and connects to that printer again the next time it is on and the sheet is open. The printer has its own Bluetooth connection, so your node stays connected.

A long name that would make the QR code too dense to scan is shortened inside the code only, not on the label. A name too long to fit the label is cut with an ellipsis (…). When the printer stops, the sheet says why, such as an open cover or no labels.

To add someone else's contact, use the import button on the node list and choose **Scan Shared Contact QR Code**, **Scan Shared Contact NFC**, or **Input Shared Contact URL**. The app asks you to confirm with **Import Shared Contact?**, and warns you when the contact is one you already have.

## Display names

You can give any node a local display name that replaces its long name in the node list, node details, messages, notifications, maps and the node tracker widget. Set it from the node's long-press menu (**Set display name**) or from the **Display name** card in node details. Saving an empty name clears it. Names are limited to 36 bytes of UTF-8, the same limit as the Apple app.

The avatar always shows the node's broadcast short name. While a display name is set, node details shows the node's broadcast long name in a **Long Name** row under the name, so the real name stays readable.

Display names are stored only on this device. They are never sent over the mesh or handed to another app, so QR codes, contact sharing, opening a position in a maps app, and the message, node database and GPX exports all use the node's real name. App backups do include display names, the same as notes. Removing a node also removes its display name.

Your own node can have a display name too, from its **Display name** card. The **Edit name** item in your own node's long-press menu does something different: it changes the name your node broadcasts to everyone.

## Filtering & sorting

### Text search

Type in the **Filter** field to filter nodes by long name, short name, node ID (in hex or decimal), or status message. The list updates as you type, and the line above the field counts the nodes online, shown, and in total.

### Filter toggles

The sort button at the end of the search field opens a menu with the sort options under **Sort by** and these toggles under **Filter by**.

| Suodatus                          | Kuvaus                                                                                                                                                                                                                                                                                                                                                              |
| --------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Hide offline nodes**            | Näytä vain radiot, joista on kuultu viimeisten 2 tunnin aikana                                                                                                                                                                                                                                                                                                      |
| **Only show direct nodes**        | Show only nodes your node heard directly over LoRa, with no relay in between. Nodes heard over MQTT are left out                                                                                                                                                                                                                                    |
| **Näytä tuntemattomat**           | Näytä radiot, jotka eivät ole vielä lähettäneet käyttäjätietoja. **On by default**, so a node heard before its info arrives stays visible; these carry a badge marking them incomplete, and can't be direct messaged until their user info brings a public key, unless your own node is licensed, and then only a licensed node accepts the message |
| **Ohita infrastruktuurilaitteet** | Hide infrastructure-role nodes (Router, Router Late, Client Base, and legacy Repeater nodes) and any node that can't be messaged, whatever its role                                                                                                                                                                                              |
| **Rajaa MQTT pois**               | Piilottaa radiot, joista on kuultu vain MQTT-internetsillan kautta                                                                                                                                                                                                                                                                                                  |
| **Hide unheard nodes**            | Hide nodes your radio has no record of hearing on its current LoRa settings. Off by default, and it does nothing unless your node runs firmware 2.8.1 or newer                                                                                                                                                      |
| **Signed only**                   | Show only nodes whose signed broadcasts your node has actually heard and verified. Stricter than the icon: a node on 2.8 shows as signed by its firmware version before any signed broadcast arrives, and a contact verified in person on older firmware isn't signed at all                                        |
| **Encrypted only**                | Show nodes with a matching public key on file, the key an encrypted direct message needs. A node with a key mismatch is excluded                                                                                                                                                                                                                    |
| **Only show ignored Nodes**       | Replace the list with the nodes you have ignored. Every other node is hidden while this is on, and a banner appears at the top of the list to take you back                                                                                                                                                                                         |

### Nodes not heard on your current Settings

On firmware 2.8.1 or newer, your radio remembers which LoRa settings it was using when it last heard
each node over the air. When it has no record of hearing a node on the settings it uses now, the app
marks that node with an orange last-heard time and a crossed-out signal icon. A node is marked when
your radio:

- last heard it on other settings: a different region, preset or custom modem settings, frequency
  slot, frequency override, or primary channel name
- last heard it before it ran firmware 2.8.1
- never heard it over LoRa, unless it was heard over MQTT or the UDP bridge

The app can't tell which of these applies. If you go back to earlier settings, the nodes last heard on
them are no longer marked.

A banner at the top of the list counts the marked nodes: **Your radio has no record of hearing N nodes
on its current LoRa settings.** The count leaves out your favorites, your own node, nodes heard only
over MQTT, and nodes last heard over the UDP bridge. The banner offers two actions:

- **Keep** dismisses the banner and leaves every node in place. The app remembers the choice for
  each of those nodes, so the banner returns only for nodes you haven't kept. A kept node that your
  radio hears again is forgotten, and is counted again if it is marked later.
- **Remove** asks you to confirm, then deletes every node the banner counted from the app and your
  radio.

**Remove** cannot be undone, so use **Keep** if you expect to switch back to earlier settings. A
removed node returns if your radio hears it again.

The **Hide unheard nodes** filter hides the marked nodes without deleting anything.

### Sort options

| Lajittelu                                     | Kuvaus                                                                            |
| --------------------------------------------- | --------------------------------------------------------------------------------- |
| **Last heard**                                | Näytä viimeksi kuullut radiot ensin                                               |
| **A-Z**                                       | Lajiteltu radion pitkän nimen mukaan                                              |
| **Etäisyys**                                  | Lähimpänä olevat radiot ensin (edellyttää sijainnin jakamista) |
| **Hyppyjä**                                   | Vähiten välityshyppyjä vaativat radiot ensin                                      |
| **Kanava**                                    | Ryhmitelty kanavaindeksin mukaan                                                  |
| **via MQTT**                                  | Grouped by MQTT vs. node-heard                                    |
| **via Favorite** (default) | Favorited nodes first, then the rest                                              |

## Nodes per hop

Tap the hop-histogram icon in the node list's app bar to open **Nodes per Hop**, a bar chart of how many nodes sit at each hop distance (0 = direct, 1 = one relay away, and so on). Filter the chart to a last-heard window — **All**, **1 Hour**, **8 Hours** or **24H** — to compare the last hour with a longer period and gauge how busy and spread out your local mesh is.

## Node detail

Radion napauttaminen avaa tietonäkymän, jossa on kattavat tiedot. Katso [Radion mittarit](node-metrics) saadaksesi täydelliset tiedot mittareista ja telemetriasta.

Signal quality is rated against your radio's demodulation floor: its modem preset's, or its spreading factor's on custom LoRa settings. The same SNR can be good on a long-range preset and poor on a faster one. Traceroute and neighbor-info SNR colors use that floor too. RSSI text has its own strength colors; it affects the quality rating only when a noise-floor reading is also available.

The Details card carries the node's short name, role, status message, IDs, last heard time, hops away, uptime, SNR and RSSI, the transport it was last heard over, its **Security** state, and its public key:

![Radion tietonäkymän osio](../../assets/screenshots/nodes_detail_section.png)

Rivinsisäiset tilailmaisimet näyttävät tärkeimmät tiedot yhdellä silmäyksellä:

| Ilmaisin        | Kuvakaappaus                                                      |
| --------------- | ----------------------------------------------------------------- |
| Signaalin laatu | ![Signaali](../../assets/screenshots/nodes_signal_info.png)       |
| Akun varaus     | ![Akku](../../assets/screenshots/nodes_battery_info.png)          |
| Hyppymäärä      | ![Hypyt](../../assets/screenshots/nodes_hops_info.png)            |
| Viimeksi kuultu | ![Viimeksi kuultu](../../assets/screenshots/nodes_last_heard.png) |
| Etäisyys        | ![Etäisyys](../../assets/screenshots/nodes_distance_info.png)     |

### Hardware support status

When a node's hardware is recognized, the detail view names the device and marks its support status, taken from the Meshtastic device registry rather than the app:

| Mark                                 | Merkitys                                                                                                                                        |
| ------------------------------------ | ----------------------------------------------------------------------------------------------------------------------------------------------- |
| Rosette (green)   | **Supported** — hardware the Meshtastic project actively supports                                                                               |
| Wrench (sky blue) | **Independent maker hardware** — built and tested by an independent maker, shown as its own rung whether or not the project has promoted it yet |
| Unverified (red)  | **Supported by Meshtastic Community** — hardware the project does not actively support, including legacy boards                                 |

The label always accompanies the mark, so the status is never conveyed by color alone.

### 3D device model

When the Meshtastic web flasher has a 3D model of the node's hardware, the device picture on the detail screen carries a 3D badge. Tap it to open the model full screen, where a drag turns it. On Google Play builds, **View in your space** places the model on a real surface at real size through ARCore, and on Android 10 and later the shutter button saves the view to Pictures/Meshtastic. FOSS and desktop builds show the model without the AR view.

The banana button (**Banana for scale**) stands a real-size banana beside the device, in the model viewer and in the AR view. The banana is 185 mm (7.3 in) tall, so it shows how big the device is. It is off each time you open the model.

On an Android XR headset, the Google Play build's **View in your space** stands the model in the room beside the app, at real size. The banana comes with it when it is on. Pinch and drag the model to move it.

On Android, the model of the node you are connected to shows that node's live screen on its display, in the model viewer, in the AR view and on an Android XR headset. It is the same picture as the [Mirror](debug-logs#mirror) tab, so it needs the same firmware.

### Device links ("I want one")

Kun radion laitteisto tunnistetaan, tietonäkymä näyttää avattavan **"Haluan sellaisen"** -osion, jossa on linkkejä laitteen ostamiseen tai lisätietojen hankkimiseen: valmistajan tuotesivu, tuoteversiot sekä alueelliset kauppapaikkalistaukset (esim. AliExpress, Amazon ja tuetut jälleenmyyjät), suodatettuna maasi mukaan. Jokainen linkki avautuu mesh.to -uudelleenohjauspalvelun kautta. Laitteet, joille ei löydy vastaavia linkkejä, eivät näytä tätä osiota.

A full, browsable directory of every link is also available at **Settings → Device Links**. The item is hidden while you have Settings open for a remote node.

Some of these are affiliate links. Both places say so above the links: product links may be affiliate links, and purchases may earn Meshtastic a commission.

### Remote shell

**Open terminal**, in the node's **Administration** card, opens a shell on a Linux node running `meshtasticd` 2.8.2 or later, carried over the mesh. The node accepts it only from a node whose public key is in its **Security → Admin key** list, the same list remote administration uses. The shell is off unless the node's operator turns it on, with `DMShell: true` under `Security` in its `config.yaml`. The app starts that admin session first if there isn't one, and the card's title shows whether it is active. The row can appear on any `meshtasticd` node before the app knows its firmware version; an older node refuses the shell when it opens. The terminal takes the whole window. If the node never answers, the screen says so after a minute; a node with the shell off answers nothing.

The mesh carries a few hundred bytes a second, and the terminal is built around that:

- Once the node has echoed the first character of a line, what you type appears **underlined** at the cursor until the node echoes it back. At a prompt that doesn't echo, such as a password, nothing you type is shown; in line mode the command box masks its text and keeps it out of history.
- The subtitle shows the measured round trip. When the node stops answering, a line at the top of the terminal says how long ago it was last heard.
- The two rows of extra keys give **ESC**, **TAB**, arrows, **HOME**, **END**, **PGUP** and **PGDN**. **CTRL** and **ALT** are sticky: tap once to apply to the next key, twice to lock, a third time to release. **CTRL** then **c** interrupts a running command. A hardware keyboard's Ctrl and Alt work as usual.
- **Line mode**, in the **⋮** menu, gives you a command box: each command goes out in one transmission, **↑** and **↓** recall earlier commands without asking the node, and chips offer common commands for a `meshtasticd` host. It is the cheapest way to use the shell on a busy mesh.
- The **⋮** menu also pastes from the clipboard and changes the text size.

Color, progress lines and `clear` display as they would in a desktop terminal. Full-screen programs such as `vi` or `top` redraw the whole screen for each key, which the mesh cannot carry, so the terminal shows a notice instead.

## When no nodes appear

The list stays empty until your node hears another node.

- **No device connected** — the app isn't connected to a node. See [Connections](connections).
- **Searching for nodes** — the node is connected and listening, but nothing has arrived yet. Check that its region and modem preset match the mesh around you, and leave **Include unknown** on so a node that hasn't yet sent its name still appears. See [Settings — Radio & User](settings-radio-user).
- A node you expect is missing — check the filter toggles. **Only show direct nodes**, **Exclude MQTT**, and **Exclude infrastructure** each hide a whole category of node.

## Aiheeseen liittyvät aiheet

- [Radion mittarit](node-metrics) — yksityiskohtaiset telemetriakoontinäytöt jokaiselle radiolle
- [Viestit ja kanavat](messages-and-channels) — lähetä yksityisviesti radiolle
- [Kartta ja reittipisteet](map-and-waypoints) — tarkastele radioiden sijainteja kartalla
- [Paikallinen mesh-verkon etsintä](discovery) — reitiselvitys ja naapuritiedot verkon rakenteen hahmottamiseen
- [Signaalimittari](signal-meter) — ymmärrä, mitä signaalipalkit tarkoittavat

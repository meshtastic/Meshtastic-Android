---
title: Yhteydet
parent: Käyttöopas
nav_order: 2
last_updated: 2027-01-01
description: Connect your phone, desktop or browser to a Meshtastic node over Bluetooth, USB, TCP/IP or WebSocket.
aliases:
  - bluetooth
  - usb
  - tcp
  - websocket
  - pariliitos
---

# Yhteydet

Meshtastic supports multiple transport methods to communicate between your phone or desktop and a node.

## Bluetooth (BLE)

Bluetooth Low Energy on oletus ja yleisin yhteystapa Androidilla.

### Radion pariliittäminen

1. Power on your node. Most nodes advertise over Bluetooth as soon as they boot, so there is no pairing mode to enter. Nodes with a color touchscreen ship with Bluetooth switched off, so turn it on from the node's own on-screen menu first.
2. Avaa sovellus ja siirry **Yhdistä**-välilehdelle.
3. Tap **Scan for Bluetooth devices**. Nearby Meshtastic nodes appear in the list.
4. Select your node from the list.
5. Android asks you to pair. If your node has a screen, it shows a six-digit PIN. Type that into the Android dialog. If your node has no screen, the PIN is `123456`.

![Scanning for Bluetooth devices, with a discovered node in the list](../../assets/screenshots/connections_bluetooth_scan.png)

### Connecting from a QR code or NFC tag

Some nodes come with a connect code, printed on a label or shown on the node's screen. Scan it with your phone's camera, or open the floating button on the **Connect** tab, tap **Scan Connect Code QR Code** and point it at the code. The same button takes the link pasted as a URL. A code can also come from an NFC tag: hold the phone to a tag holding the `meshtastic://meshtastic/connections` form of the link, or pick **Scan Connect Code NFC** from the button first. The app asks whether to connect and shows the node's address, plus its pairing PIN when the code has one. Tap **Connect** and the app copies the PIN and pairs. Up to Android 16 the app enters the PIN for you, and if Android refuses that, the pairing dialog asks instead; on Android 17 the pairing dialog asks, and you paste it.

A scanned code that isn't a Meshtastic connect code, or one with an address the app can't use, shows "That code isn't a Meshtastic connect code." and connects to nothing. A network address needs a host, and a USB address needs a port name. A PIN in the code that isn't six digits from 100000 to 999999 (so no leading zero) is ignored, and pairing asks for it as usual.

To make a connect code for the node you are connected to, tap **Print label** on the connection card. It prints a connect label on a Niimbot D110 or B1 label printer, the same way a [contact prints as a name tag](nodes#printing-a-name-tag), with the node's names beside the code under a SCAN TO CONNECT band on every label length. The bottom line says how scanning connects (Bluetooth, Wi-Fi or Ethernet, with "PIN" when the code carries one) and adds the node ID where it fits; a B1's card has the node ID on a line of its own, and its 70 mm label says how scanning connects under the short name, with the node ID in the strip along the bottom. The button appears on an Android phone with Bluetooth, for a node connected over Bluetooth or the network; a USB connection has no code to share.

> 🔒 **Security:** When the node is connected over Bluetooth and pairs with a fixed PIN from 100000 to 999999, the code carries that PIN, and anyone who scans the label can pair with the node. Turn off **Include the pairing PIN** in the print sheet to print the address alone. The PIN is never printed as text, and the app never sets or changes it. A node connected over the network, or one that pairs with a random PIN or none, gets a code with no PIN.

To change the pairing method, or to turn Bluetooth on for a node that ships with it off, open **Settings → Device configuration → Bluetooth**. See [Settings — Radio & User](settings-radio-user). For more information, see [Bluetooth configuration](https://meshtastic.org/docs/configuration/radio/bluetooth) on meshtastic.org.

Vaihda bluetooth-, verkko- ja USB-yhteyksien välillä käyttämällä yhteyskortin alapuolella olevaa yhteysvalitsinta (vain yksi yhteystapa voi olla aktiivinen kerrallaan):

![Yhteydet-näkymä, jossa yhteystavan valitsin näyttää Bluetooth-, Verkko- ja USB-vaihtoehdot](../../assets/screenshots/connections_transport_filters.png)

On hardware with no Bluetooth LE the selector leaves out **Bluetooth**, and on hardware with no USB host it leaves out **USB**. With **Network** as the only transport left, the selector is hidden.

> 💡 **Tip:** If your node doesn't appear, check that it isn't already connected to another phone, or out of range.

Näytössä kerrotaan kaikki sovelluksen puolella olevat syyt, jotka estävät haun, sekä niiden ratkaisut:

| Näet seuraavan                                                           | Mitä se tarkoittaa                                                                                                                                                                           |
| ------------------------------------------------------------------------ | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Kortti pyytää **Lähistön laitteet** -käyttöoikeutta                      | Käyttöoikeutta ei ole myönnetty. **Myönnä käyttöoikeus** pyytää sitä. Kun Android lakkaa kysymästä, painikkeeksi muuttuu **Avaa asetukset**. |
| **Bluetooth on pois käytöstä**                                           | Bluetooth-sovitin on poistettu käytöstä – kortti avaa Bluetooth-asetukset.                                                                                                   |
| **Bluetooth-laitteiden haku edellyttää myös sijaintipalvelujen käyttöä** | Vain Android 11:ssä ja vanhemmissa versioissa: käyttöoikeus on myönnetty, mutta järjestelmän sijaintipalvelut ovat pois käytöstä.            |
| No card, and **No Bluetooth devices seen** under the header              | Nothing on this side is blocking the scan. The node is out of range, off, or already connected elsewhere.                                                    |

The explanation lives in that card, not in the scan control: tapping **Scan for Bluetooth devices** after you have declined once asks Android again directly.

### Yhteyden tila

The **Connect** tab icon in the navigation bar shows the connection state by color:

| Ikoni | Tila                 | Kuvaus                                                                                                                                |
| ----- | -------------------- | ------------------------------------------------------------------------------------------------------------------------------------- |
| 🟢    | Yhdistetty           | Active link to the node. The badge shows the transport in use: Bluetooth, Wi-Fi, or USB               |
| 🟠    | Yhdistetään          | Connecting, loading the node's config and node list, or reconnecting after a drop with a countdown to the next attempt                |
| 🔴    | Ei yhdistetty        | No active connection, or the app stopped trying after a failure. Tap **Connect** to try again                         |
| 🟡    | Laite on lepotilassa | A power-saving node dropped its Bluetooth link to sleep. The app is waiting for it to wake and reconnect, not failing |

Nämä ovat neljä yhteystilaa, joita sovellus käyttää. "Laite lepotilassa" on normaali virransäästöasetuksissa eikä vaadi mitään toimenpiteitä.

Yhteyttä muodostettaessa tilailmaisin näyttää nykyisen yhteyden tilan — napauta **Lopeta yhteyden muodostaminen** keskeyttääksesi yrityksen:

![Yhdistämisen tila](../../assets/screenshots/connections_connecting.png)

The status line names the step in progress: connecting to the radio, then loading its config and its node list. A step that lasts under half a second is skipped rather than flashed. After a drop it counts down to the next attempt. **Waiting to connect** means something else in the app is using the link, such as a firmware update over USB; the connection starts when that finishes. When an attempt fails, a line under it says why:

| Viesti                               | What to do                                                                                                                                                             |
| ------------------------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Radio not found                      | Turn the node on and move closer.                                                                                                                      |
| Could not connect                    | Disconnect the node from any other app or device. Otherwise move closer, or forget the node in your Bluetooth settings and pair again. |
| The radio needs pairing              | Pair when the system asks, with the PIN on the node's screen, or its fixed PIN if one is set.                                                          |
| The radio turned the connection down | Usually a missing pairing: try again and enter the PIN when asked.                                                                     |
| Pairing failed                       | Check the PIN and pair again.                                                                                                                          |
| The connection dropped               | Move closer. The app keeps retrying.                                                                                                   |
| Bluetooth is off                     | Turn it on. On Android 11 and older the message also names location services, which scanning needs there.                              |

The platform's own error text goes to the app log, not the card.

Once connected, the connection card shows the node's name and firmware version, its signal strength over Bluetooth, and its LoRa modem preset and region, for example "Long Range - Fast · United States". A node on custom modem settings shows **Custom** in place of the preset. Tap the preset row to open the LoRa screen.

With no node chosen yet, the connection card reads **No device selected**. A pane with nothing to list says so under its header, with a hint:

| Pane      | What it shows                                                                                                                                                                                                                                                                |
| --------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Bluetooth | **No Bluetooth devices seen**, and "Ensure you're within range of the device." Start a scan from the header.                                                                                                                                 |
| Verkko    | **No network devices seen**, and "Ensure you're connected to the same network as the device." Shown only while nothing has been discovered and **Recent Network Devices** is empty. **Add device manually…** stays below it. |
| USB       | **No USB devices detected**, and "Connect a device with a USB data cable to use serial." In a browser, **No serial devices added**, pointing at **Add serial device…**.                                                                      |

### Bluetoothin vianmääritys

- **Node not found:** Turn Bluetooth off and back on. On Android 11 and older, also check that system location services are switched on. Those releases do not return scan results without them.
- **Bluetooth scan couldn't start:** Try again, and toggle Bluetooth off and on if it repeats.
- **Connection drops:** Move closer to the node; check for interference.
- **Pairing failed, or pairing did not complete:** Check that the **Nearby devices** permission is granted, then pair again.
- **Paritus hylätty:** Poista laite Androidin Bluetooth-asetuksista ja yritä uudelleen.
- **Could not establish a stable connection after repeated attempts:** The app stopped retrying after three failed handshakes. A node that keeps failing here is usually crashing on reconnect. Power-cycle the node, then tap it again on the **Connect** tab to start a fresh attempt.

## USB-sarjaporttiyhteys

USB-yhteydet tarjoavat langallisen vaihtoehdon, hyödyllinen työpöytäkäytössä tai kun Bluetooth ei ole käytettävissä.

### Asetukset

1. Connect your node to your phone with a USB data cable. Charge-only cables carry no data lines, and a node on one never appears in the list.
2. The app prompts for USB permission. Tap **Allow**.
3. Yhteys muodostetaan automaattisesti.

> ℹ️ **Huomautus:** USB-yhteydet edellyttävät Android-laitteissa OTG-tukea.

### Troubleshooting USB

- **USB permission denied:** Unplug the node and plug it back in. Android asks again on reconnect.
- **No node in the list:** Check that the cable carries data rather than only power, and that the phone supports OTG.

## TCP/IP (Verkko)

Some Meshtastic nodes support Wi-Fi/Ethernet connectivity, allowing TCP-based connections over your local network. Get the node onto your network first. Connect to it over Bluetooth or USB, open **Settings → Device configuration → Network**, and under **Wi-Fi Options** turn on **WiFi Enabled** and enter the **SSID** and **Password**. The Network screen appears only for nodes whose hardware supports Wi-Fi or Ethernet. Once the node has an address, come back and connect to it over the network.

### Yhdistäminen verkon kautta

1. Make sure the node is on the same local network as your phone or desktop.
2. On the **Connect** tab, select **Network** in the transport selector.
3. Choose the node one of two ways:
   - **Scan for network devices**: toggle this on to auto-discover nodes that advertise themselves on the local network (mDNS / `_meshtastic._tcp`). Löydetyt laitteet näkyvät luettelossa; yhdistä napauttamalla haluamaasi laitetta.
   - **Add device manually…**: enter the node's IP address (or hostname) and port (default: `4403`), or a `ws://` or `wss://` URL to reach it over WebSocket (below).
4. Previously used network addresses are remembered under **Recent Network Devices** for reconnection (touch & hold to remove one).

### WebSocket

A node whose firmware serves the WebSocket phone API answers at `/api/v1/ws`. Released firmware does not serve it yet. Enter its address as a URL, such as `ws://192.168.1.50` or `wss://meshtastic.local:9443`. The path defaults to `/api/v1/ws`, and the port goes in the URL, so the port field is not used. Nodes use a self-signed certificate that the app doesn't trust, so on Android and desktop connect with `ws://`.

If the node has nothing at `/api/v1/ws`, the app says its firmware doesn't support WebSocket connections yet and to update the firmware or connect over TCP. If it refuses the connection for another reason, or the address has a different path, the app says to check that the path is `/api/v1/ws` and that the node's firmware has the WebSocket API. The app refuses a WebSocket address on port `4403`, the node's TCP API, and one whose scheme doesn't fit the port: `ws://` on `443` or `9443`, the ports firmware serves TLS on. Addresses that differ only in the letter case of the scheme or host, or in a default port (`80` for `ws://`, `443` for `wss://`) are the same device.

Network discovery uses mDNS, which only works when both your phone and the node are on the same subnet. If the phone is not on Wi-Fi at all, the app warns that a network scan may find nothing. On Android 17 and newer, the app needs the **Local network permission** to reach a node on your own Wi-Fi at all, not only to discover it, so typing the address by hand does not work around a denied permission. Grant it from the card on the Network pane, or from the **Permissions** section of **Settings**. A node on a public address, or one reached over a VPN, needs no permission.

### Milloin TCP-yhteyttä kannattaa käyttää

- Node is on the same local network
- Testing with a simulated node
- Ympäristöt, joissa Bluetoothissa on häiriöongelmia

### WiFi-määritys mPWRD-OS:lle

**Settings → Wi-Fi Provisioning for mPWRD-OS** is a separate, narrower tool. It sends Wi-Fi credentials over Bluetooth to **mPWRD-OS** devices only, using their own protocol. It does not configure Wi-Fi on an ordinary Meshtastic node. It is available on Android, desktop and web.

1. Open the screen and wait while the app searches over Bluetooth, then tap your device in the list. Each row shows the device's name and signal strength, and its Bluetooth address where the platform reports one (Android, and desktop on Linux). On macOS, iOS and in the browser the platform hides the address, so choose by name. Tap **Scan again** if the device is not listed. In a browser, **Choose device** opens the browser's own list.
2. A link that names a device by address shows that address and **Connect** and **Cancel** buttons first. Compare the address with the one on the device, then tap **Connect**. Where the platform does not report addresses, the link can't be used: the screen says so and you choose the device yourself.
3. Tap **Scan for networks**, then pick a network from **Available networks**, or turn on **Hidden network** and type the name into **Network name (SSID)**.
4. Enter the **Password** and tap **Apply**.
When the device joins the network, the screen shows **Device Connected** with its **IP Address** (**IP unavailable** when it didn't report one), and a **Complete Device Setup** card with the default sign-in and an **Open SSH Client** button. Kirjaudu SSH-yhteydellä muuttaaksesi oletuskäyttäjätunnuksen ja salasanan.

If the scan reports **No networks found** or fails outright, move the phone closer to the device and scan again. If **Failed to apply Wi-Fi configuration** comes back, check the password and try again.

## After Your First Connection

Being connected is not the same as being able to transmit.

A node leaves the factory with no LoRa region set, and it does not transmit until you set one. The first time you connect such a node, the app opens a guided setup, and the **Connect** tab shows a **Set your region** card that reopens it. The setup opens on an introduction (**Next**, or **Not now** to leave) and takes you through four choices before a summary:

1. **Region.** Search the list for the region you are in. The app suggests the one that matches your language and region settings; confirm it or pick another. **Next** stays unavailable until a region is chosen.
2. **Preset.** The modem preset sets the range and speed of the mesh, and everyone on a mesh uses the same one. **Save** writes the region and the preset together. On firmware older than 2.8 the node restarts after saving, and the setup continues once it reconnects.
3. **Name.** Enter the names other people see in their node lists and on their maps. On firmware that offers it, the page also has a **Status Message**. **Save** writes the names, and **Skip** moves on without saving. Licensed operators skip this page.
4. **Nearby meshes.** On a node with the [Mesh Beacon](discovery#mesh-beacon) module, turn on **Listen for beacons** to keep invitations from nearby meshes, then tap **Join** or **Add channel** on one you have heard.

The setup writes only to the node you are connected to, and only while that connection holds. If you close the setup, the app doesn't open it for that node again on its own. Once the region is set, the card reads **Edit radio settings**. The **Settings** screen has a row for your own node that reads **Set up radio** until the region is set and **Edit radio settings** after.

Once the region is set, the tab also warns you if the node is receive-only: a **Transmit is disabled** card, reading "This device can receive but will not send anything over LoRa." Tap it to open the LoRa screen and turn **Transmit Enabled** back on. An unset region already stops the node transmitting, so the app names that first and holds the transmit card back until you have set a region.

These cards appear only for the node you are connected to when it is not in managed mode and its settings are writable.

For more information, see [Settings — Radio & User](settings-radio-user#lora-config).

### Transparent mode

A node in transparent mode is the radio for another program, such as meshtasticd. It passes raw LoRa frames to that program and does nothing else, so messaging, positions, node updates and remote admin do not work from the app.

When you connect to a node that has transparent mode on, the app shows a notice with two choices:

- **Turn off** clears transparent mode and leaves every other LoRa setting as it was. This stops any host that is using the node as its radio. The app reports success once the node confirms the setting is off. If the node still reports it on, or does not answer, the notice says so and offers **Retry**.
- **Leave on** closes the notice. A **Transparent mode is on** card stays on the **Connections** tab for the rest of the connection; tap it to open the notice again. The notice also returns the next time you connect to the node.

While transparent mode is on, the message composer is replaced by a line saying that sending is off, and a resend or a reaction is refused with the same reason. A reply typed into a message notification is refused too, and a notification says why.

You can also change the setting on **Settings → LoRa**, on the **Advanced** card, for the node you are connected to. Turning it off there is confirmed the same way: the notice reads the setting back and reports the result. Turning it on is confirmed too: the save finishes once the node reports transparent mode on. Firmware that does not support transparent mode ignores the setting, and the save then says so.

Replacing your channels from a link or QR code, or importing a configuration file, leaves transparent mode as it is on the node.

## Live Update

On Android 16 and newer, the **Connect** tab has a **Live Update** row while you are connected. It puts one thing you choose in the status bar and in the Meshtastic notification in the notification shade; nothing changes inside the app:

- **Mesh status:** the connection, how many nodes are online, your unread messages and your node's battery. The status bar shows the nodes online, such as `5/12`.
- **Track a node:** one node's battery, signal, when it was last heard, its hops and its distance from your node. The status bar shows its battery, or how long ago it was heard when it reports no battery. Pick the node from a list with favorites first, then the most recently heard, or search it by name.

Tap the row to start one or switch to the other. Only one runs at a time, and it is off until you start it. On a node's details, **Track in Live Update** starts tracking that node directly.

While one runs, the row says what it shows and has a **Stop** button, and the notification itself has a **Stop Live Update** action. Either ends it and leaves the radio connected; the notification goes back to its usual connection state and mesh statistics.

A dropped link keeps it running and shows the connection state until the node is back. Disconnecting, switching nodes, or deleting or ignoring the tracked node stops it. If the row says Live Updates are turned off for Meshtastic, Android shows it as an ordinary notification until you allow them in system settings.

## Uudelleenyhdistämisen toiminta

The app reconnects to the last selected node on startup. You can switch transports from the **Connect** tab at any time.

A node serves one WebSocket connection at a time. When another app takes it ("Another app took this radio's WebSocket connection"), or the node closes it over a message that was too large, the app does not reconnect on its own, even when the network comes back. Connect again from the **Connect** tab to take it back.

To disconnect, tap the disconnect button on the **Connect** tab:

![Disconnect from the node](../../assets/screenshots/connections_disconnect.png)

## Quick Settings Tile

On Android you can add a **Meshtastic** tile to Quick Settings: pull down the notification shade, tap the edit (pencil) button, and drag the tile into place.

- **Connected** - the tile is on and shows your node's short name. Tap it to disconnect, the same as the disconnect button on the **Connect** tab.
- **Connecting** - the tile is on and reads "Connecting". Tap it to cancel.
- **Disconnected** or **Device sleeping** - the tile is off. Tap it to reconnect to the node you last selected.
- **No device selected** - tap the tile to open the **Connect** tab and pick a node.

Disconnecting forgets the selected node, so after a disconnect the tile opens the **Connect** tab. If Android does not let the app reconnect in the background, the tile opens the app instead and the connection starts from there. On a locked phone the tile asks you to unlock first.

## Työpöytäyhteydet

Työpöydällä (Linux/macOS/Windows) sovellus tukee:

- **Bluetooth (BLE)** — Kable-kirjaston kautta; toimii macOS:llä, Linuxilla ja Windowsilla
- **USB-sarjaportti** — ensisijainen langallinen yhteystapa
- **TCP/IP** — for network-connected nodes, or [WebSocket](#websocket) with a `ws://` URL

Katso [Työpöytäsovellus](desktop) alustakohtaiset tiedot ja pikanäppäimet.

## Web Connections

The web app reaches a radio through the browser's own Bluetooth and serial APIs, and over [WebSocket](#websocket) on the network, so what it offers depends on the browser:

| Kuljetus   | Works in                                                                                                                                                                           |
| ---------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Bluetooth  | Chrome, Edge and Opera on Windows, macOS, ChromeOS and Android. Chrome on Linux needs `chrome://flags/#enable-experimental-web-platform-features`. |
| USB serial | Chrome, Edge and Opera on a computer.                                                                                                                              |
| Verkko     | Every browser, to a node that serves the WebSocket phone API. A browser cannot open the TCP connection on port `4403`.                             |

The selector shows only the transports this browser has, and a card names what is missing and which browsers have it. Firefox and Safari have neither Bluetooth nor serial, so they offer only **Network**.

- **Bluetooth:** **Scan for Bluetooth devices** opens the browser's device chooser. Picking a node there is the selection, and the app connects at once. A node that needs pairing makes the system ask for its PIN, the one on the node's screen or its fixed PIN.
- **USB serial:** the browser lists only the ports you have allowed this site to use, so a plugged-in node does not appear on its own. **Add serial device…** opens the browser's port chooser, filtered to the USB serial chips and boards Meshtastic nodes use, and connects to the port you pick. **Show all serial ports…** opens it unfiltered. A known board shows by name, such as RAK4631, and other ports by their chip or USB ID.
- **Network:** **Add device manually…** takes a `ws://` or `wss://` URL, or a bare host. A bare host on port `443` or `9443`, the ports firmware serves TLS on, connects with `wss://`, and on port `80` with `ws://`; on any other port it uses `wss://` when the page itself was opened over `https://` and `ws://` otherwise. On meshtasticd use port `9443`: its plain `HTTPPort` listens only on the node itself unless `HTTPBindAll` is set. An IPv6 address goes in brackets, such as `[fd00::1]`. There is no network scan in a browser. A `wss://` address needs the node's certificate accepted first: open `https://` and the node's address and port in a tab, such as `https://192.168.1.50:9443`, and accept the warning. Chrome asks to allow local network access the first time a page opened over `https://` reaches a node; some browsers block a `ws://` address from such a page, so use `wss://` there. A browser does not tell the page why a WebSocket failed, so the app's message lists what to check for the address it tried.

## Aiheeseen liittyvät aiheet

- [Aloitus](onboarding) — ensikäynnistyksen käyttöönotto ja käyttöoikeudet
- [Settings — Radio & User](settings-radio-user) — Bluetooth, region, and network configuration
- [Messages & Channels](messages-and-channels) — send your first message once the node is connected
- [Radiot](nodes) — katso, ketkä muut ovat mesh-verkossasi
- [Työpöytäsovellus](desktop) — työpöytäkohtaiset yhteystiedot
- [Supported devices](https://meshtastic.org/docs/hardware/devices) — full list of compatible nodes on meshtastic.org

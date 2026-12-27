---
title: Sõlme mõõdikud
parent: Kasutusjuhend
nav_order: 5
last_updated: 2026-12-26
description: Telemeetria armatuurlauad iga võrgusõlme kohta – seadme tervis, keskkonnaandurid, õhu kvaliteet, signaali kvaliteet, võimsus, marsruut ja asukoha ajalugu.
aliases:
  - meetriline
  - telemeetria
  - sõlme-mõõdikud
  - signaal
---

# Sõlme mõõdikud

Sõlme detailvaates on iga kärgvõrgu sõlme kohta põhjalikud telemeetria ja mõõdikud.

## Viewing Metrics

1. Mine **Seadmed**.
2. Puuduta sõlme, mida soovite kontrollida.
3. Scroll to the **Telemetry** section and find the category you want — **Signal Quality**, **Device Metrics**, **Environment Metrics**, **Air-Quality Metrics**, **Power Metrics**, **Position**, and the rest.
4. Tap the refresh button on a row to ask the node for a fresh reading. The chart button beside it opens that category's history, and appears once the node has reported that kind of telemetry.

![Sõlme detailid — kohalik seade](../../assets/screenshots/nodes_detail_local.png)

The **Position** row expands to show location data for nodes that share GPS:

![Asukoha tekstisisene sisu](../../assets/screenshots/nodes_position.png)

> ℹ️ **Note:** Metrics are only available when they have been reported by the remote node. Mõõdikud värskendatakse iga sõlme telemeetria sätetes seadistatud intervallidega.

## Seadme mõõdikud

Basic operating information reported by each node:

| Meetriline     | Kirjeldus                                                |
| -------------- | -------------------------------------------------------- |
| Aku tase       | Praegune aku protsent                                    |
| Vool           | Aku pinge näit                                           |
| Kanali kasutus | Percentage of local airtime in use                       |
| Saate kasutus  | Percentage of the last hour this node spent transmitting |
| Töötamise aeg  | Viimasest taaskäivitamisest möödunud aeg                 |

Device Metrics has no cards on the node detail screen. Use the chart button on its row to open the Device Metrics screen, where battery level, voltage, ChUtil, and AirUtil are plotted over time and every reading — uptime included — is listed with its timestamp underneath. Pick a time frame at the top of the screen, and use the save icon in the app bar to export the visible history as CSV.

Charts, lists and exports of telemetry cover the newest 10,000 readings the packet log holds for a node. Past that, **All** says so under the time frames.

> 💡 **Tip:** Where a category does show cards — Environment, Air Quality, and Power — touch & hold a card to copy its value to the clipboard. On a chart screen, pinch to zoom the time axis. A break in a line means the node went quiet for longer than usual, and a dot is a reading with a break on both sides.

## Keskkonnamõõdikud

Environmental sensor data (requires compatible hardware):

| Meetriline                           | Sensor Examples       |
| ------------------------------------ | --------------------- |
| Temperatuur                          | BME280, BME680, SHT31 |
| Niiskus                              | BME280, BME680, SHT31 |
| Baromeetri rõhk                      | BME280, BMP280        |
| Gaasi surve                          | BME680                |
| IAQ (Air Quality) | BME680                |

Environment metrics are charted over time, one chart per unit, stacked: temperature, humidity, pressure, and each other reading the node reports get their own chart with the unit on the Y axis. Humidity and soil moisture run from 0 to 100%. A unit with no data gets no chart. Gas resistance is in kΩ, and starts off while the node reports IAQ, which is derived from it. Tap its chip to show it.

The BME680 **IAQ (Indoor Air Quality)** index is a single 0–500+ value derived from gas resistance, shown against a seven-band scale. Each band has a color and a label:

| IAQ        | Label               |
| ---------- | ------------------- |
| 0–50       | Suurepärane         |
| 51–100     | Hea                 |
| 101–150    | Lightly Polluted    |
| 151–200    | Moderately Polluted |
| 201–250    | Heavily Polluted    |
| 251–350    | Severely Polluted   |
| 351 and up | Extremely Polluted  |

The IAQ chart shades these bands behind the line.

On a node's detail screen the **IAQ** tile leads the environment readings. It shows the value with its band label, such as **120 (Lightly Polluted)**, in the band's color, with a gradient bar marking where the value falls on the scale. Tap it to open the legend.

![IAQ legend listing the seven bands with their colors](../../assets/screenshots/node-metrics_iaq_scale.png)

> 💡 **Vihje:** Keskkonnamõõdikute jaoks on vaja kaugsõlmega ühendatud andurit. Not all nodes report environmental data. Vaata [Telemeetria & Sensorid](telemetry-and-sensors), et näha toetatud andurite täieliku loendit.

## Air Quality Metrics

Air Quality is a dedicated metrics view for nodes equipped with a particulate-matter, gas index or CO₂ sensor. It is **separate from the BME680 IAQ reading** listed under Environment Metrics — IAQ is a single gas-resistance-derived index, while the Air Quality view charts the particulate, VOC, NOx and CO₂ measurements.

The indexes come first, then CO₂, then the raw particulate readings: AQI, VOC Index, NOx Index, CO₂, PM2.5, PM1.0, PM10.

| Meetriline            | Unit       | Kirjeldus                                                                                                                                                                                                                                                                                       |
| --------------------- | ---------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| AQI                   | EPA indeks | EPA **NowCast** AQI computed from the node's recent PM2.5 history, with a color-coded severity label and a gradient bar. Readings are averaged per clock hour, as EPA does, and the AQI shows while 2 of the last 3 clock hours have a reading. |
| VOC Index             | 1–500      | Sensirion VOC index (SGP40, SGP41, SEN5x): **Normal** up to 100, **Moderate** up to 250, **High** up to 400, **Very High** above, with a gradient bar                                                                                                        |
| NOx Index             | 1–500      | Sensirion NOx index (SGP41, SEN5x): **Normal** up to 20, **Moderate** up to 150, **High** up to 300, **Very High** above, with a gradient bar                                                                                                                |
| CO₂                   | ppm        | Süsinikdioksiidi kontsentratsioon                                                                                                                                                                                                                                                               |
| PM2,5                 | µg/m³      | Particulate matter up to 2.5 microns                                                                                                                                                                                                                                            |
| PM1.0 | µg/m³      | Particulate matter up to 1.0 micron                                                                                                                                                                                                                                             |
| PM10                  | µg/m³      | Particulate matter up to 10 microns                                                                                                                                                                                                                                                             |
| CO₂ temperatuur       | °C / °F    | Temperature reported by the CO₂ sensor itself (e.g. SCD4x)                                                                                                                                                                                   |
| CO₂ niiskus           | %          | Relative humidity reported by the CO₂ sensor                                                                                                                                                                                                                                                    |

CO₂ readings are color-coded by severity so you can read air quality at a glance. Dark mode uses lighter shades of the same colors:

| Band         | CO₂ ulatus (ppm) | Värv        |
| ------------ | ----------------------------------- | ----------- |
| Hea          | < 1000     | Roheline    |
| Stuffy       | < 2000     | Merevaik    |
| Kehv         | < 5000     | Oranž       |
| Ebaturvaline | < 30000    | Punane      |
| Evakueeru    | ≥ 30000                             | Tume punane |

![Õhukvaliteedi näidud koos värvikoodiga CO₂ sisalduse raskusastme kohta](../../assets/screenshots/node-metrics_air_quality.png)

The **Air-Quality Metrics** row is always listed on the node detail screen; its chart button appears once the node has reported air-quality telemetry. From the Air Quality view you can:

- Vali diagrammide jaoks **ajaraam**. Particulate readings share one axis scaled so zero readings stay visible, and CO₂ has its own axis on the right so it can't flatten them.
- Filtreeri **mõõdikute kiipide** abil — kuvatakse ainult andmeid sisaldavad mõõdikud. While the log has an AQI, the chart starts on the indexes and CO₂, and the particulate readings stay off the chart and out of the log entries that have an AQI. With AQI, VOC, NOx, or CO₂ charted alone, its severity bands shade the background. A chip you turn on or off stays that way the next time you open the view; the Environment chart's legend chips work the same way.
- Tap the **AQI**, **VOC Index** or **NOx Index** tile on the node's detail screen to open its legend.
- **Refresh / request** the latest air-quality telemetry.
- **Ekspordi CSV** analüüsimiseks arvutustabeli vaates.

See [Telemetry & Sensors](telemetry-and-sensors) for supported air-quality hardware.

## Levi Kvaliteet

Radio signal quality information:

| Meetriline  | Kirjeldus                                                                      |
| ----------- | ------------------------------------------------------------------------------ |
| SNR         | Signal-to-Noise Ratio (higher is better)                    |
| RSSI        | Received Signal Strength Indicator (closer to 0 is better)  |
| Noise Floor | Local background RF noise in dBm (more negative is quieter) |

### Signal Quality Reference

Signal quality is rated from **SNR relative to your radio's demodulation floor** (its modem preset's, or its spreading factor's on custom LoRa settings), not from fixed thresholds — a given SNR means different things on different presets (for example, −16 dB rates Good on Long Fast but None on Short Fast). When RSSI and a noise-floor reading are both available, the app also rates their difference against the same limit and uses the worse rating. Otherwise, RSSI is display-only. In the table, _limit_ is that SNR limit.

| Kvaliteet | Kriteerium                                |
| --------- | ----------------------------------------- |
| Hea       | SNR above the limit                       |
| Rahuldav  | vähem kui 5,5 dB piirväärtusest allpool   |
| Halb      | 5,5 dB kuni 7,5 dB piirväärtusest allpool |
| Puudub    | üle 7,5 dB piirväärtusest allpool         |

See [Understanding the Signal Meter](signal-meter) for the full explanation.

Local Stats from your connected node are also shown in Signal Quality when available. These logs include noise floor, traffic counters, relay counters, online node counts, and uptime. The noise floor chart uses a dashed reference line at −85 dBm to help identify a busy RF environment. Where SNR is charted, labeled lines mark where the Good, Fair, and Bad ratings start for your LoRa preset.

- **Request** — ask the connected node for a fresh Local Stats telemetry report
- **Clear** — remove Local Stats logs for that node
- **Save** — export the visible Local Stats history as CSV

## Võimsusnäitajad

Power management telemetry (requires INA sensor or compatible hardware):

| Meetriline | Kirjeldus                      |
| ---------- | ------------------------------ |
| Vool       | Per-channel voltage reading    |
| Pinge      | Per-channel draw, in milliamps |

The node detail screen shows a card for every channel that reported data, up to eight, under the name you gave the channel or **Channel** _N_. A channel that reported only voltage or only current shows only that reading. The chart button on the **Power Metrics** row opens the chart screen. It lists a chip for every channel that reported data, up to eight, and charts the one you select. Use the label field under the chips to give a channel a name of your own, such as Solar or Battery. The app does not derive a wattage figure from voltage and current.

## Marsruudi

Traceroute näitab sõnumi teed läbi kärgvõrgu:

1. From the node detail screen's **Telemetry** section, tap the refresh button on the **Traceroute** row. You cannot traceroute your own node. The app sends at most one traceroute every 30 seconds, to any node, and **Trace Route** in the node list's touch & hold menu shares that cooldown.
2. Rakendus saadab sihtsõlmele traceroute-päringu. The request reads **Waiting for response** in the history until it settles.
3. Results show each hop with its SNR.

The ring on the traceroute button shows the seconds left until the next request is allowed, and the node list's **Trace Route** reads **Trace Route in** _N_ **s** over the same wait.

### Traceroute'i tulemuste lugemine

A traceroute is a round trip, so each saved result carries a hop count in each direction, **Forward Hops** and **Return Hops**, plus the **Round Trip** time in seconds. A result marked **Direct** reached the target with no relay in between. Tap a result to read the route traced toward the destination and the route traced back to you, with the SNR of every hop. That view offers **View on map**, which draws the same path with the route toward the destination solid and the route back to you dashed, as long as the start and destination nodes have both shared a position.

A relay that didn't record itself in the route shows as **Unknown hop**, and a relay your node has no record of shows as its node ID, such as `!a1b2c3d4`. A hop whose node was last heard over MQTT is marked `(MQTT)`.

The history also keeps traceroutes this app didn't request:

- **Observed** marks a response from this node to a request made elsewhere, such as one started from your node's own screen. It has hop counts but no round-trip time, and its points on the chart are hollow rings.
- **Traced by** _node_ marks a traceroute that node ran to yours. It shows the inbound route with the SNR of each hop, but no return route, no round-trip time, and no map, and it stays off the chart.

A result marked **No Response** means the target didn't answer within two minutes, or the mesh reported that the request couldn't be delivered. The target may be out of range, asleep, or configured not to reply. Wait for the 30-second cooldown to clear and try again; if it keeps failing, send a direct message first to confirm the node is reachable at all.

A result marked **Rate limited** means your node refused the request because it sends one traceroute every 30 seconds. Wait for the cooldown and try again.

## Asukoha logi

The chart button on the **Position** row opens the node's position history: its track on a map, and a list of every position report with latitude, longitude, satellites in view, altitude, speed, heading, and timestamp. From the app bar you can:

- **Export GPX** to save the track as a GPX file. Reports without a GPS fix are left out.
- Save the list as CSV.
- **Clear** the recorded track, after a confirmation. This can't be undone.
- Ask a remote node for a fresh position.

## Naabruse teave

Näitab, milliseid sõlmi antud sõlm otse kuuleb, kasulik kärgvõrgu topoloogia mõistmiseks. The **Neighbor Info** row appears once that node's neighbor list has reached the app, or while the module is on for your connected node. Its log charts the neighbor count and mean SNR of each report, and lists each report and each request that got no answer. See [Local Mesh Discovery](discovery#neighbor-info) for turning the module on.

## Hosti mõõdik

Nodes that run Meshtastic on a Linux host, such as a Raspberry Pi, report the host's own health — free memory, free disk space, one-, five-, and fifteen-minute load averages, and how long the host has been up. A load bar is full at a load of 1.00. The **Host Metrics** row is always listed; its chart button appears once a node has reported them.

## Pax mõõdiku logi

A node running the PAX counter module reports how many Wi-Fi and Bluetooth devices it saw nearby, as a crowd-size estimate, and charts the two counts alongside their total. The **PAX Metrics** row is always listed; its chart button appears once a node has reported them. The counts are of devices, not people.

## Seotud teemad

- [Nodes](nodes) — node list, filtering, and sorting
- [Telemeetria & Sensorid](telemetry-and-sensors) — toetatud andurid ja seadistus
- [Signal Meter](signal-meter) — how signal quality is calculated from SNR and RSSI
- [Local Mesh Discovery](discovery) — traceroute details and neighbor info
- [Ühikud ja lokaat](units-and-locale) — temperatuuri, kauguse ja kiiruse kuvamise ühikud

---
title: Arendaja logid
parent: Kasutaja juhis
nav_order: 22
last_updated: 2026-12-27
description: Vaata ja ekspordi rakenduse arendajalogi rakenduse seest ning lisa GitHubi probleemile jäädvustus vigade diagnoosimiseks – adb-d pole vaja.
aliases:
  - arendaja-logid
  - logcat
  - app-logs
  - bug-report
---

# Arendaja logid

Kui midagi töötab valesti, on rakenduse arendajalogid kõige kasulikum asi, mida saad veateatele lisada. Meshtastic can capture them **for you, from inside the app** — you don't need `adb` or any desktop tooling to collect them.

Ava **Arendajapaneel**, valides **Seaded → Täpsemad → Arendajapaneel**.

If you're filing an issue, export your logs (see [Exporting](#exporting)) and attach the `.txt` file to your report on the [Meshtastic-Android issue tracker](https://github.com/meshtastic/Meshtastic-Android/issues). A log capture that covers the moment the problem happened turns "it doesn't work" into something a developer can actually track down.

## The three tabs

The Debug Panel has three tabs:

- **Packets** — the decoded mesh traffic your node has sent and received (protocol-level messages). Useful for diagnosing mesh and routing behavior.
- **App logs** — the app's own diagnostic log (Android _logcat_), including warnings, errors, and stack traces from the app itself. This is usually what a bug report needs.
- **Mirror** — a live view of the connected node's screen with remote controls; see [Mirror](#mirror).

The **Packets** and **App logs** tabs each have their own **export** button and produce their own file, so you can grab whichever is relevant — or both.

## Viewing packets

The **Packets** tab lists each logged packet; tap one to expand it, including its decoded payload where there is one. Under its type, an entry shows how the radio was connected (**Bluetooth**, **Network**, **Serial** or **Demo Mode**) and when that connection started, and **Replayed by the radio** on a packet the radio heard before the app connected. Entries logged by a version before 2.8.7 do not show these.

- **Search** — type in **Search in logs…** to highlight matches, and step between them with the arrows.
- **Filters** — add your own text filters, or pick from **Preset Filters**: your own node ID, the broadcast address `!ffffffff`, `decoded`, today's date, and each port name. The match toggle switches between matching any filter and matching all of them.
- **Settings** — the gear icon shows **Packet log**: from one hour to a year, **Keep forever**, or **Don't store**, which deletes the stored packets of every radio, after you confirm, and saves no new ones. Choosing a period again turns the log back on. Node charts, position tracks and traceroutes are built from this log.
- **Clear Logs** — the delete icon removes the stored packets of every radio, after you confirm. New packets are still saved.

In the Android and desktop apps, each radio has its own packet log. **Clear Logs** and **Don't store** clear them all. A shorter period applies to the radio you are using at once, and to another radio's log within about an hour of switching to it.

## Viewing app logs

The **App logs** tab shows the most recent log lines from **this app only** — never other apps on your phone.

- **Otsi** – sisesta otsingukasti otsing, et filtreerida sobivate ridade hulgast.
- **Tasemefilter** — **V / D / I / W / E** kiibid lülitavad sisse üksikasjaliku, arendaja-, teabe-, hoiatus- ja vearea. Tap a level to hide it; tap again to bring it back. Fataalseid jooni näidatakse alati.
- **Värskenda** – värskendamise ikoon loeb uuesti viimased logid.

Error and warning lines are tinted so problems stand out.

## Mirror

The **Mirror** tab shows the screen of the connected node. It reads **Not connected to a device.** with no connection, and **Screen mirroring needs newer firmware** when the node does not report a display; the D-pad still sends keys in that case.

- **Mirror off / Mirroring** — the switch streams the screen continuously, and **Refresh** fetches one frame. On an e-ink display prefer **Refresh**, since the screen updates slowly.
- **D-pad** — arrow keys, **OK**, and **Back** press the node's buttons.
- **Keyboard** — the **Keyboard** chip captures keys: arrows navigate, Enter is OK, Esc is back, and typed text reaches the node. On a node without a touch panel, tapping the mirrored screen toggles it too. On a touch-capable node, a tap or touch & hold on the image sends a touch, and a swipe sends one direction.

Mirroring stops when you leave the tab, and the controls are off on a managed node.

Mirroring needs firmware newer than 2.8.2 on a node running BaseUI. InkHUD nodes can't be mirrored, and Meshtastic UI (MUI) nodes only on firmware built with MUI mirroring, which no release enables, and only on boards that can also run BaseUI. An MUI node streams to one connection at a time, so a second app gets no picture until the first stops.

## Eksportimine

Praeguste logide faili salvestamiseks puuduta ikooni **allalaadimine**. The app first shows a warning about what the file contains — confirm it, then choose where the file goes through the system file picker. The file is named with a timestamp (for example `meshtastic_logcat_20260701_143312.txt`) so repeated exports never overwrite each other. The same warning guards the **Packets** tab export.

A large packet log takes a while to save. If a **Packets** export stops partway, the file ends with **Export stopped early: older entries are missing**. Export again to get the whole log.

Attach that file to your GitHub issue.

> 🔒 **Privacy:** Exports automatically **redact** private keys, admin keys, session passkeys, and channel PSKs, and suppress raw packet bytes. Everything else stays — the file can contain your message text, precise locations, and node details. Read it before sharing it publicly, and share privately if you have any doubt.

## Töölaud

Töölauarakendusel puudub süsteemi logcat, seega kuvatakse vahekaardil **Rakenduse logid** rakenduse enda jäädvustatud logide väljundit. Otsimine, filtreerimine ja eksportimine toimivad samamoodi. Release builds capture Info, Warn, and Error lines; Verbose and Debug lines appear only in development builds.

## Seotud teemad

- [Abi ja rakendusesisesed dokumendid](help-and-docs) — selle dokumentatsiooni lugemine rakenduses võrguühenduseta
- [Connections](connections) — if the problem is getting connected to your node in the first place

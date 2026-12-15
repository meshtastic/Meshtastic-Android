---
title: Rakenduse funktsioonid
parent: Kasutaja juhis
nav_order: 19
last_updated: 2026-10-21
description: Expose mesh capabilities to the Android system and on-device AI assistants such as Gemini, so they can run mesh workflows without opening the app.
aliases:
  - rakenduse funktsioonid
  - süsteemi-ti
  - gemini
  - assistent
---

# Rakenduse funktsioonid

Rakendusfunktsioonid avaldavad Meshtasticu võimalused Androidi süsteemile ja seadmesisestele TI assistentidele (näiteks Gemini) Androidi rakenduste funktsioonide API kaudu. Kui need on lubatud, saab assistent sinu eest kärgvõrgu töövooge avastada ja käivitada – näiteks sõnumi saata või kärgvõrgu olekut kontrollida – ilma, et peaksid rakendust avama. App Functions are available on **Google-flavor Android builds only**.

> ℹ️ **Note:** This is separate from the in-app **Chirpy** assistant. Rakenduse funktsioonid lasevad _süsteemi_ TI assistendil kärgvõrgu kallal tegutseda; Chirpy on vestlusassistent Meshtasticu rakenduses endas.

## Luba rakenduse funktsioonid

Control App Functions from **Settings → System AI**. The screen has:

- **Pealüliti** sildiga **"Luba tehisintellektile juurdepääs"** alapealkirjaga _"Luba süsteemi TI assistentidel (nt Gemini) kärgvõrgu funktsioone avastada ja kasutada"_. Väljalülitatud olekus pole süsteemile ühtegi funktsiooni avatud.
- **Iga funktsiooni jaoks on eraldi lüliti**, nii et saad kuvada ainult soovitud võimalusi.

> ⚠️ **Important:** App Functions ship switched on. On a Google-flavor build the master toggle and every individual function, **Send message** included, start enabled — so an assistant can read your mesh data and send messages to your mesh until you turn **Allow AI access** off.

The functions are grouped into a **Write functions** section (functions that change something or send data to your mesh) and a **Read functions** section (functions that only return information).

![Rakenduse funktsioonide ekraan põhi- ja funktsioonipõhiste lülititega](../../assets/screenshots/app-functions_settings.png)

The screenshot has **Send message** and **Get recent messages** switched off to illustrate per-function control; a fresh install shows every switch on.

### Kirjutamis funktsioonid

| Funktsioon       | What it does                                                                                                                                                                                                                                |
| ---------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Send message** | Sends a text message to a contact (direct message) or to a channel. It refuses text over 228 bytes, and sends at most five messages a minute, so keep assistant-composed messages short. |

### Lugemis funktsioonid

| Funktsioon              | What it returns                                                                    |
| ----------------------- | ---------------------------------------------------------------------------------- |
| **Get mesh status**     | Whether you're connected to a node, and how many nodes are online. |
| **Get node list**       | Teie kärgvõrgu sõlmede loend.                                      |
| **Get channel info**    | Teave kanalite kohta.                                              |
| **Get device status**   | Status of your connected node.                                     |
| **Get node details**    | Detailed information about a specific node.                        |
| **Get mesh metrics**    | Telemetry and metrics from your mesh.                              |
| **Get recent messages** | Recent messages from your conversations.                           |
| **Get unread summary**  | A summary of unread messages.                                      |

## Privacy

> 🔒 **Privacy:** The **Send message** function lets an assistant send messages to your mesh on your behalf, and the read functions expose node, message, and metric data to it. Because all of them start enabled, the choice you make here is what to turn off rather than what to turn on. Each function has its own toggle, and **Allow AI access** turns all of them off at once.

## Seotud teemad

- [Sõnumid ja kanalid](user/messages-and-channels)— sõnumite saatmine otse rakenduses
- [Sõlmed](nodes) — sõlmede loend, millest lugemisfunktsioonid ammutavad
- [Node Metrics](node-metrics) — the telemetry behind Get mesh metrics

---
title: Kuinka Meshtastic-signaalimittari toimii
parent: Käyttöopas
nav_order: 15
last_updated: 2026-12-02
description: Miten signaalimittari arvioi signaalin laadun SNR-arvon perusteella suhteessa LoRa-modeemiesiasetukseen — hajaspektri, esiasetukset ja mitä palkit todellisuudessa tarkoittavat.
aliases:
  - signaali
  - signaalimittari
  - snr
  - rssi
---

# Kuinka Meshtastic-signaalimittari toimii

Meshtasticin signaalimittari — radion vieressä näkyvät palkit tai tilaväri — lasketaan eri tavalla kuin matkapuhelimen tai WiFi-reitittimen signaalipalkit. Tällä sivulla kerrotaan, mitä se mittaa ja miksi sama lukema voi tarkoittaa eri asiaa toisessa esiasetuksessa.

## RSSI ja SNR

Joka kerta kun LoRa-radio vastaanottaa viestin, se raportoi kaksi mittausta:

- **RSSI (Received Signal Strength Indicator)** — antenniin saapuvan signaalin raakateho.
- **SNR (Signal-to-Noise Ratio)** — kuinka paljon signaali erottuu taustakohinan yläpuolelle.

> 💡 **Vinkki:** Ajattele RSSI:tä ystävän puheen voimakkuutena ja SNR:ää siinä, kuinka helposti erotat hänen äänensä huoneen taustamelusta. Ystävä, joka huutaa rock-konsertissa, voi kuulua kovaa (korkea RSSI) mutta olla epäselvä (huono SNR), kun taas hiljaisessa kirjastossa kuiskattu puhe voi olla vaimea (matala RSSI) mutta täysin selkeä (erinomainen SNR).

## Vastaanotto kohinatason alapuolelta

Tavalliset radiot, kuten FM tai WiFi, menettävät signaalin kohinaan, kun taustakohina on sitä voimakkaampi (negatiivinen SNR). LoRan hajaspektrimodulaatio mahdollistaa signaalin vastaanottamisen kohinasta myös silloin, kun kohina on signaalia voimakkaampi, joten negatiiviset SNR-arvot ovat Meshtasticissa tavallisia ja odotettuja — esimerkiksi −10 dB tarkoittaa, että signaali on 10 desibeliä taustakohinaa heikompi.

Jokaisella modeemiesiasetuksella on SNR-raja: pienin SNR-arvo, jolla kyseinen esiasetus pystyy vielä purkamaan viestin. Hitaammat esiasetukset sietävät heikomman ja kohinaisemman signaalin (negatiivisempi raja, pidempi kantama); nopeammat esiasetukset tarvitsevat voimakkaamman signaalin (vähemmän negatiivinen raja, lyhyempi kantama). The limit is set by the spreading factor alone, from −7.5 dB at SF7 to −20 dB at SF12. With custom LoRa settings (**Use modem preset** off), the limit is the one for the spreading factor you set.

## Signaalin laadun arviointi

The app rates signal quality (None, Bad, Fair, or Good) from SNR relative to your radio's SNR limit: its preset's, or its spreading factor's on custom LoRa settings. When RSSI and a noise-floor reading are both available, it also rates the difference between them against that limit and uses the worse rating. Otherwise, it uses SNR alone.

Koska arviointi suhteutetaan esiasetukseen, sama SNR saa eri arvioinnin eri esiasetuksilla. SNR −16 dB arvioidaan Hyväksi Long Fast -esiasetuksella (SNR-raja −17.5 dB), mutta Ei mitään -tasolle Short Fast -esiasetuksella (SNR-raja −7.5 dB). Let `limit` be your radio's SNR limit:

| Taso        | Palkit | Kriteerit                                                      | Merkitys                                                                                                              |
| ----------- | ------ | -------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------- |
| Hyvä        | Full   | SNR yli `rajan`                                                | Selvästi demodulointirajan yläpuolella — yhteys on hyvä.                                              |
| Kohtalainen | 3      | alle 5.5 dB `rajan` alapuolella                | Voidaan vielä purkaa, mutta lähellä rajaa.                                                            |
| Huono       | 2      | 5.5–7.5 dB `rajan` alapuolella | Esiasetuksen vastaanottokyvyn rajalla.                                                                |
| ei mitään   | 1      | yli 7.5 dB `rajan` alapuolella                 | Selvästi esiasetuksen rajan alapuolella; tältä radiolta tulevia lisäpaketteja todennäköisesti katoaa. |

The icon never goes blank, so count the bars carefully: a single bar means None, not a weak but usable link, and Good is a solid wedge rather than a set of bars. A gray three-bar icon labeled Unknown is a different state again — the packet carried no SNR measurement at all, which is not the same as measuring one and finding it too weak.

> ℹ️ **Note:** Traceroute and neighbor-info SNR colors use the same limit. RSSI text has separate strength colors: green above −115 dBm, yellow above −120 dBm, orange above −126 dBm, and red at or below −126 dBm.

## Paikallisten häiriöiden tunnistaminen

A great RSSI paired with a one- or two-bar rating (None or Bad) points to local interference, not distance. Halpa virtalähde, häiriöinen tietokone tai lähellä oleva lähetin voi aiheuttaa niin paljon kohinaa, että muuten vahva signaali peittyy.

## Missä signaalitieto näkyy

Sovelluksessa signaalitiedot näkyvät useassa paikassa:

- **Node list** — a signal-bars icon, shown only for nodes your node heard directly over LoRa. A node reached through a relay shows its hop count instead, because the SNR your node measured describes the last hop, not the whole path
- **Node detail** — SNR, RSSI, and the quality word in the **Details** card at the top of the screen
- **Reitinselvitys** — signaalin laatu jokaisessa välivaiheessa jokaiselle välittävälle radiolle
- **Signal Quality** — historical SNR and RSSI data in the metrics charts

![Radioluettelon merkintä, jossa näkyy hyvä signaali: 12.5 dB SNR, −42 dBm RSSI ja vihreä signaalipalkkikuvake](../../assets/screenshots/nodes_signal_info.png)

## Aiheeseen liittyvät aiheet

- [Radiot](nodes) — missä signaalipalkit näkyvät radioluettelossa
- [Radion mittarit](node-metrics) — SNR ja RSSI-historia ja radion signaalin laadun viitearvot
- [Asetukset — Radio ja käyttäjä](settings-radio-user) — modeemiesiasetukset ja niiden SNR-rajat

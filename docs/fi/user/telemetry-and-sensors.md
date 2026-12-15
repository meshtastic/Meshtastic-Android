---
title: Telemetria ja anturit
parent: Käyttöopas
nav_order: 9
last_updated: 2026-11-15
description: Anturitiedot verkossa — tuetut ympäristö-, ilmanlaatu- ja virta-anturit sekä määritys- ja katseluohjeet.
aliases:
  - sensorit
  - ympäristö
  - sää
  - virtamittarit
---

# Telemetria ja anturit

Meshtastic-radiot voivat kerätä ja jakaa anturitietoja koko verkon laajuisesti. Telemetria mahdollistaa antureilla varustettujen radioiden lähettää ympäristö-, virta- ja laitteen kuntotietoja, jotka näkyvät radion tietonäytössä ja kirjataan lokiin ajan mittaan.

## Laitteen telemetriatiedot

Kaikki Meshtastic-radiot raportoivat peruslaitetelemetrian:

| Metrijärjestelmä       | Kuvaus                                          | Tyypillinen vaihteluväli                                           |
| ---------------------- | ----------------------------------------------- | ------------------------------------------------------------------ |
| Akun varaustaso        | Varausprosentti                                 | 0–100%                                                             |
| Jännite                | Akun jännite                                    | 3.0–4.2V (LiPo) |
| Kanavan käyttöaste     | % of local airtime in use                       | 0–100%                                                             |
| Lähetysajan käyttöaste | % of the last hour this node spent transmitting | 0–100%                                                             |
| Käyttöaika             | Sekuntia viimeisestä käynnistyksestä            | Vaihtelee                                                          |

## Ympäristöanturit

Tuetut ympäristöanturit:

### Lämpötila ja kosteus

| Sensor  | Lämpötila | Kosteus | Ilmanpaine | Viestit                             |
| ------- | --------- | ------- | ---------- | ----------------------------------- |
| BME280  | ✓         | ✓       | ✓          | Suositeltu all-in-one-anturi        |
| BME680  | ✓         | ✓       | ✓          | Lisää kaasuvastus ja IAQ-mittaukset |
| SHT31   | ✓         | ✓       | —          | Korkea tarkkuus                     |
| MCP9808 | ✓         | —       | —          | Tarkka lämpötilamittaus             |
| LPS22   | —         | —       | ✓          | Vain ilmanpaine                     |

### Ilmanlaatu

| Sensor   | Metrijärjestelmä                                   | Viestit                                                                                                                                                                                                                    |
| -------- | -------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| BME680   | Kaasuvastus ja IAQ                                 | Haihtuvat orgaaniset yhdisteet                                                                                                                                                                                             |
| PMSA003I | PM1.0, PM2.5, PM10 | Katso [Ilmanlaatumittaukset](#air-quality-metrics)                                                                                                                                                                         |
| SEN55    | PM, VOC, NOx, Temp, Humidity                       | Monianturi. Its VOC and NOx indexes show as cards and chart series                                                                                                                                         |
| SEN6x    | PM, CO₂, Temp, Humidity                            | Its status register is always exported; when it reports a fault (fan, RH&T, gas, CO₂, HCHO or PM), the fault names appear as a Sensor Status card and on each Air Quality log entry |

### Maaperä

| Metrijärjestelmä   | Yksikkö | Viestit                                                                     |
| ------------------ | ------- | --------------------------------------------------------------------------- |
| Maaperän lämpötila | °C / °F | Näytetään maaperän kosteuslukemien yhteydessä maaperäkosteusanturien kanssa |
| Maaperän kosteus   | %       | Tilavuusvesipitoisuus                                                       |

Molemmat näkyvät tietokorteissa radion tietonäytössä muiden ympäristömittausten rinnalla.

Soil probe and water-quality sonde chemistry (pH, conductivity, salinity, NPK, dissolved oxygen, ORP, turbidity, nitrate, ammonium, oxygen demand, solar irradiance) appears as a **Soil & Water** row of info cards on the node detail screen once a node reports any of it, and is included in the node database export. It has no chart or log screen, and the row has no request button.

### Valo ja UV

| Sensor   | Metrijärjestelmä                              |
| -------- | --------------------------------------------- |
| OPT3001  | Ympäristön valoisuus (lux) |
| VEML7700 | Ympäristön valoisuus (lux) |
| LTR390   | UV-indeksi                                    |

### Weather and Other Readings

| Metrijärjestelmä                                       | Yksikkö              | Where it appears                                                                                                                                                                                                              |
| ------------------------------------------------------ | -------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Wind speed                                             | km/h or mph          | Card and chart. Sensors report meters per second; the app converts to match your unit setting, and the chart uses the same unit as the card                                                                   |
| Wind direction, gust, and lull                         | degrees, km/h or mph | Listed with each reading on the Environment Metrics screen; not charted                                                                                                                                                       |
| Rainfall, last hour and last 24 hours                  | mm or in             | Listed with each reading on the Environment Metrics screen; not charted                                                                                                                                                       |
| Lightning, strikes in the last hour and storm distance | count, km or mi      | Card and listed with each reading on the Environment Metrics screen; not charted. From an AS3935 detector. Storm distance is always in km or mi, since the detector resolves whole kilometers |
| Säteily                                                | µR/h                 | Card and chart                                                                                                                                                                                                                |
| Paino                                                  | kg or lb             | Card only — load cells, such as a beehive scale                                                                                                                                                                               |
| Etäisyys                                               | mm or in             | Card only — water level, from a distance sensor                                                                                                                                                                               |
| Dew point                                              | °C or °F             | Card only — computed from temperature and humidity                                                                                                                                                                            |
| 1-Wire temperature                                     | °C or °F             | Card and chart, up to eight DS18B20-style probes                                                                                                                                                                              |
| ADC voltage                                            | V                    | Card and chart, up to eight raw analog channels                                                                                                                                                                               |

## Virranhallinnan arvot

INA-sarjan virta-antureilla varustetut radiot voivat raportoida:

| Metrijärjestelmä | Kuvaus                                        |
| ---------------- | --------------------------------------------- |
| Jännite          | Kanavakohtainen jännitemittaus                |
| Virta            | Kanavakohtainen virta (mA) |

The node detail screen shows read-only cards for every channel that reported data, up to eight. Use the chart button on the **Power Metrics** row to open the chart screen, which lists a chip for every channel that reported data — up to eight — and charts the one you select. Rename a channel there, in the label field under the chips, to something like Solar or Battery. Erillistä tehomittausta ei ole. Sovellus näyttää kaavioissa jännitteen ja virran, mutta ei laske niistä tehoa.

Hyödyllinen aurinkolatauksen tai etäradioiden akun kunnon seurantaan.

## Telemetrian määrittäminen

1. Navigate to **Settings → Module configuration → Telemetry**.
2. Jokaisella mittausryhmällä on oma käyttöönottokytkin ja oma mittausväli:

   - **Device Metrics** — battery, voltage, uptime, ChUtil, and AirUtil. Its toggle, **Broadcast Device Metrics**, appears only on firmware 2.7.13 and later. Turned off, the node stops broadcasting these metrics to the mesh but still sends them to the connected app; on older firmware you can change the interval but not stop the broadcast
   - **Ympäristömittaukset** — lämpötila, kosteus, paine ja muut anturimittaukset
   - **Ilmanlaatumittaukset** — hiukkas- ja CO₂-mittaukset
   - **Virtamittaukset** — kanavakohtaiset jännite- ja virtamittaukset

   Environment has an extra toggle, **Show on device screen**, to show its readings on the node's own
   screen, and **Display Fahrenheit** to show its temperatures there in Fahrenheit. Power has
   **Power Screen** for the same purpose.

### Mittausvälin valitseminen

Nämä ovat nimellisiä arvoja, eivät tarkkoja aikatauluja. Ruuhkaisessa mesh-verkossa laiteohjelmisto pidentää mittausvälejä automaattisesti verkossa olevien radioiden määrän mukaan, joten niitä ei tarvitse säätää käsin verkon koon perusteella. Pidennä niitä tarkoituksella vain akun säästämiseksi.

## Ilmanlaatumittarit

Hiukkas- tai CO₂-antureilla varustetut radiot raportoivat ilmanlaatutietoja:

| Metrijärjestelmä      | Yksikkö | Kuvaus                                                             |
| --------------------- | ------- | ------------------------------------------------------------------ |
| PM1.0 | µg/m³   | Erittäin pienet hiukkaset                                          |
| PM2.5 | µg/m³   | Pienhiukkaset                                                      |
| PM10                  | µg/m³   | Karkeat hiukkaset                                                  |
| VOC Index             | 1–500   | Volatile organic compounds, from a Sensirion SGP40, SGP41 or SEN5x |
| NOx Index             | 1–500   | Nitrogen oxides, from a Sensirion SGP41 or SEN5x                   |
| CO₂                   | ppm     | Hiilidioksidipitoisuus                                             |

Myös CO₂ anturit, kuten SCD4x, ilmoittavat oman lämpötilansa ja ilmankosteutensa, jotka näytetään edellä olevien mittausten yhteydessä. PM2.5-historiasta sovellus laskee lisäksi **EPA NowCast AQI** -arvon.

CO₂-arvo on värikoodattu vakavuuden mukaan (Hyvä → Tunkkainen → Huono → Epäturvallinen → Evakuoi). Katso [Radion mittarit — Ilmanlaatu](node-metrics#air-quality-metrics), josta löytyvät tarkat ppm-arvot, värit ja AQI-luokituksen tiedot.

Ilmanlaatutiedot voidaan näyttää tietokortteina radion tietonäytössä, esittää kaavioina ajan kuluessa ja viedä CSV-tiedostoon.

## Telemetrian tarkastelu

1. Siirry kohtaan **Radiot** ja valitse radio.
2. The **Telemetry** section lists a row for each metric type — Device, Environment, Air Quality, Power, Host, PAX, and the rest — whether or not this node has reported it. A row fills in with readings, and grows a chart button, once that node has sent that kind of telemetry. An empty row means nothing has arrived, not that the sensor is missing. **Soil & Water** is the exception: its row appears only after the node reports soil or water readings.
3. Use the chart button on a row to open that metric's history, where you can pick a time frame. The Device, Environment, Air Quality, Power, Signal Quality, and Position screens also export their readings as CSV.

![Radion tietonäyttö, jossa telemetriakaavion toimintovalikko on avattuna](../../assets/screenshots/node-metrics-telemetric_actions.png)

## Vianetsintä

- **Ympäristötiedot eivät näy?** Etäradio tarvitsee fyysisen anturin (esim. BME280 I²C-väylässä). Laitetelemetria (akun varaustaso, käyttöaika) on aina käytettävissä, mutta ympäristömittarit edellyttävät laitteistoa.
- **Vanhentuneita lukemia?** Tarkista raportointiväli — erittäin pitkät välit (7200 s tai enemmän) tarkoittavat, että tiedot päivittyvät harvoin. Varmista myös, että etäradio on edelleen verkossa.
- **Anturiristiriita I²C-väylässä?** Jotkin anturit käyttävät samoja I²C-osoitteita. If you have multiple sensors on the same bus, check for address collisions in the node's serial debug output.

## Aiheeseen liittyvät aiheet

- [Radion mittarit](node-metrics) — tarkastele telemetriatietoja radion tietonäytössä
- [Asetukset — Moduulit ja ylläpito](settings-module-admin) — telemetriamoduulin määritys
- [Yksiköt ja aluekohtaiset asetukset](units-and-locale) — lämpötilan ja ilmanpaineen näyttöyksiköt

---
title: Telemeetria & Sensorid
parent: Kasutusjuhend
nav_order: 9
last_updated: 2026-11-15
description: Kärgvõrgu andurite andmed — toetatud keskkonna-, õhukvaliteedi- ja võimsusandurid ning konfiguratsiooni- ja vaatamisjuhendid.
aliases:
  - sensorid
  - environment
  - ilm
  - power-metrics
---

# Telemetria & sensorid

Meshtastic sõlmed saavad koguda ja jagada andurite andmeid kärgvõrgu kaudu. Telemetry allows nodes equipped with sensors to broadcast environmental, power, and device health information, visible on the node detail screen and logged over time.

## Device Telemetry

Kõik Meshtastic sõlmed edastavad seadme põhitelemeetriat:

| Meetriline     | Kirjeldus                                       | Tüüpiline ulatus                   |
| -------------- | ----------------------------------------------- | ---------------------------------- |
| Aku tase       | Charge percentage                               | 0–100%                             |
| Vool           | Aku pinge                                       | 3,0–4,2V (LiPo) |
| Kanali kasutus | % of local airtime in use                       | 0–100%                             |
| Saate kasutus  | % of the last hour this node spent transmitting | 0–100%                             |
| Töötamise aeg  | Seconds since last boot                         | Varies                             |

## Environment Sensors

Supported environmental sensors:

### Temperature & Humidity

| Andur   | Temperatuur | Niiskus | Õhurõhk | Sõnumid                 |
| ------- | ----------- | ------- | ------- | ----------------------- |
| BME280  | ✓           | ✓       | ✓       | Recommended all-in-one  |
| BME680  | ✓           | ✓       | ✓       | Adds gas resistance/IAQ |
| SHT31   | ✓           | ✓       | —       | High accuracy           |
| MCP9808 | ✓           | —       | —       | Precision temperature   |
| LPS22   | —           | —       | ✓       | Pressure only           |

### Air Quality

| Andur    | Meetriline                   | Sõnumid                                                                                                                                                                                                                    |
| -------- | ---------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| BME680   | Gas Resistance / IAQ         | Volatile organic compounds                                                                                                                                                                                                 |
| PMSA003I | PM1,0, PM2,5, PM10           | See [Air Quality Metrics](#air-quality-metrics)                                                                                                                                                                            |
| SEN55    | PM, VOC, NOx, Temp, Humidity | Multi-sensor. Its VOC and NOx indexes show as cards and chart series                                                                                                                                       |
| SEN6x    | PM, CO₂, Temp, Humidity      | Its status register is always exported; when it reports a fault (fan, RH&T, gas, CO₂, HCHO or PM), the fault names appear as a Sensor Status card and on each Air Quality log entry |

### Soil

| Meetriline          | Ühik    | Sõnumid                                         |
| ------------------- | ------- | ----------------------------------------------- |
| Pinnase temperatuur | °C / °F | Reported alongside soil moisture by soil probes |
| Pinnase niiskus     | %       | Volumetric water content                        |

Both appear as info cards on the node detail screen, next to the other environment readings.

Soil probe and water-quality sonde chemistry (pH, conductivity, salinity, NPK, dissolved oxygen, ORP, turbidity, nitrate, ammonium, oxygen demand, solar irradiance) appears as a **Soil & Water** row of info cards on the node detail screen once a node reports any of it, and is included in the node database export. It has no chart or log screen, and the row has no request button.

### Valgus & UV

| Andur    | Meetriline                                    |
| -------- | --------------------------------------------- |
| OPT3001  | Ambient valgus (lux)       |
| VEML7700 | Ümbritseva valguse (luksi) |
| LTR390   | UV indeks                                     |

### Weather and Other Readings

| Meetriline                                             | Ühik                 | Where it appears                                                                                                                                                                                                              |
| ------------------------------------------------------ | -------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Wind speed                                             | km/h or mph          | Card and chart. Sensors report meters per second; the app converts to match your unit setting, and the chart uses the same unit as the card                                                                   |
| Wind direction, gust, and lull                         | degrees, km/h or mph | Listed with each reading on the Environment Metrics screen; not charted                                                                                                                                                       |
| Rainfall, last hour and last 24 hours                  | mm or in             | Listed with each reading on the Environment Metrics screen; not charted                                                                                                                                                       |
| Lightning, strikes in the last hour and storm distance | count, km or mi      | Card and listed with each reading on the Environment Metrics screen; not charted. From an AS3935 detector. Storm distance is always in km or mi, since the detector resolves whole kilometers |
| Radiatsioon                                            | µR/h                 | Card and chart                                                                                                                                                                                                                |
| Kaal                                                   | kg or lb             | Card only — load cells, such as a beehive scale                                                                                                                                                                               |
| Kaugus                                                 | mm or in             | Card only — water level, from a distance sensor                                                                                                                                                                               |
| Dew point                                              | °C or °F             | Card only — computed from temperature and humidity                                                                                                                                                                            |
| 1-Wire temperature                                     | °C or °F             | Card and chart, up to eight DS18B20-style probes                                                                                                                                                                              |
| ADC voltage                                            | V                    | Card and chart, up to eight raw analog channels                                                                                                                                                                               |

## Võimsusnäitajad

Nodes with INA-series power sensors can report:

| Meetriline | Kirjeldus                       |
| ---------- | ------------------------------- |
| Vool       | Per-channel voltage reading     |
| Pinge      | Per-channel current draw, in mA |

The node detail screen shows read-only cards for every channel that reported data, up to eight. Use the chart button on the **Power Metrics** row to open the chart screen, which lists a chip for every channel that reported data — up to eight — and charts the one you select. Rename a channel there, in the label field under the chips, to something like Solar or Battery. There is no separate wattage reading; the app charts voltage and current, and does not compute power from them.

Kasulik päikesepaneelide laadimise või aku seisundi jälgimiseks kaugsõlmedes.

## Configuring Telemetry

1. Navigate to **Settings → Module configuration → Telemetry**.
2. Each metric group has its own enable toggle and its own interval:

   - **Device Metrics** — battery, voltage, uptime, ChUtil, and AirUtil. Its toggle, **Broadcast Device Metrics**, appears only on firmware 2.7.13 and later. Turned off, the node stops broadcasting these metrics to the mesh but still sends them to the connected app; on older firmware you can change the interval but not stop the broadcast
   - **Environment Metrics** — temperature, humidity, pressure and the other sensor readings
   - **Air Quality Metrics** — particulate and CO₂ readings
   - **Power Metrics** — the per-channel voltage and current readings

   Environment has an extra toggle, **Show on device screen**, to show its readings on the node's own
   screen, and **Display Fahrenheit** to show its temperatures there in Fahrenheit. Power has
   **Power Screen** for the same purpose.

### Choosing an Interval

These are nominal values, not hard schedules. On a congested mesh the firmware automatically
backs off to longer intervals based on how many nodes are online, so you do not need to
hand-tune them for mesh size. Lengthen them deliberately only to save battery.

## Air Quality Metrics

Nodes with particulate matter or CO₂ sensors report air quality data:

| Meetriline            | Ühik  | Kirjeldus                                                          |
| --------------------- | ----- | ------------------------------------------------------------------ |
| PM1.0 | µg/m³ | Ultrafine particulate matter                                       |
| PM2.5 | µg/m³ | Fine particulate matter                                            |
| PM10                  | µg/m³ | Coarse particulate matter                                          |
| VOC Index             | 1–500 | Volatile organic compounds, from a Sensirion SGP40, SGP41 or SEN5x |
| NOx Index             | 1–500 | Nitrogen oxides, from a Sensirion SGP41 or SEN5x                   |
| CO₂                   | ppm   | Süsinikdioksiidi kontsentratsioon                                  |

CO₂ sensors such as the SCD4x also report their own temperature and humidity, which appear alongside the readings above. From PM2.5 history the app additionally derives an **EPA NowCast AQI** value.

CO₂ näit on värvikoodiga märgitud vastavalt raskusastmele (Hea → Umbne → Halb → Ohtlik → Evakueeruda). Täpsete ppm-vahemike, värvide ja õhukvaliteedi indeksite üksikasjade saamiseks vaata [Sõlme mõõdikud — õhukvaliteet](node-metrics#air-quality-metrics).

Õhukvaliteedi andmeid saab vaadata infokaartidena sõlme detailvaates, aja jooksul graafikule lisada ja CSV-vormingusse salvestada.

## Viewing Telemetry

1. Mine **Seadmed** ja vali seade.
2. The **Telemetry** section lists a row for each metric type — Device, Environment, Air Quality, Power, Host, PAX, and the rest — whether or not this node has reported it. A row fills in with readings, and grows a chart button, once that node has sent that kind of telemetry. An empty row means nothing has arrived, not that the sensor is missing. **Soil & Water** is the exception: its row appears only after the node reports soil or water readings.
3. Use the chart button on a row to open that metric's history, where you can pick a time frame. The Device, Environment, Air Quality, Power, Signal Quality, and Position screens also export their readings as CSV.

![Node detail screen with the telemetry chart action menu open](../../assets/screenshots/node-metrics_telemetric_actions.png)

## Veaotsing

- **Keskkonnaandmeid ei kuvata?** Kaugühenduse jaoks on vaja ühendada füüsiline andur (nt BME280 I2C-l). Seadme telemeetria (aku, tööaeg) on ​​alati saadaval, kuid keskkonnamõõdikute jaoks on vaja riistvara.
- **Vananenud näidud?** Kontrolli aruandlusintervalli – väga pikad intervallid (7200+ sekundit) tähendavad harva andmete uuendamist. Samuti veendu, et kaugsõlm on endiselt võrgus.
- **Sensor conflict on I2C bus?** Some sensors share I2C addresses. If you have multiple sensors on the same bus, check for address collisions in the node's serial debug output.

## Seotud teemad

- [Node Metrics](node-metrics) — view telemetry data on the node detail screen
- [Seaded — Moodulid ja administreerimine](settings-module-admin) — telemeetriamooduli konfiguratsioon
- [Ühikud ja lokaat](units-and-locale) — temperatuuri ja rõhu kuvamise ühikud

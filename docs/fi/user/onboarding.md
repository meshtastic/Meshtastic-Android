---
title: Aloittaminen
parent: Käyttöopas
nav_order: 1
last_updated: 2026-12-18
description: First-launch setup — permissions, onboarding flow, and next steps after connecting your node.
aliases:
  - ensimmäinen käynnistys
  - asetukset
  - esittely
---

# Aloittaminen

Tällä sivulla kerrotaan Meshtastic Android -sovelluksen ensimmäisen käynnistyksen käyttöönotosta, mitä kukin käyttöoikeus tarkoittaa ja miten niihin voi palata myöhemmin.

## Ensimmäinen käynnistys

Kun avaat sovelluksen ensimmäisen kerran, se ohjaa sinut käyttöönottoon, jossa määritetään tarvittavat käyttöoikeudet ja asetukset. Suorita vaiheet järjestyksessä tai ohita ne — mikään täällä ei ole kertaluonteinen mahdollisuus. Every permission can be reviewed and granted later from the **Permissions** section of **Settings** inside the app.

### Aloitusnäkymä

Tervetulonäkymä esittelee Meshtasticin kolmella ominaisuusrivillä:

|                                |                                                                                                                                        |
| ------------------------------ | -------------------------------------------------------------------------------------------------------------------------------------- |
| **Pysy yhteydessä kaikkialla** | Viestitä ilman verkkoyhteyttä ystäviesi ja yhteisösi kanssa ilman matkapuhelinverkkoa.                                 |
| **Luo omat verkkosi**          | Luo vaivattomasti yksityisiä meshtastic verkkoja turvalliseen ja luotettavaan viestintään kaukana asutuista paikoista. |
| **Seuraa ja jaa sijainteja**   | Jaa sijaintisi reaaliaikaisesti ja varmista ryhmäsi yhteistoiminta GPS-toimintojen avulla.                             |

Napauta **Aloita** siirtyäksesi käyttöönottoon.

![Tervetulonäyttö](../../assets/screenshots/onboarding_welcome.png)

## Käyttöoikeudet

Sovellus pyytää määrityksen aikana useita käyttöoikeuksia. Jokaisella niistä on oma tarkoituksensa, ja osa niistä on välttämättömiä perustoimintojen kannalta.

### Bluetooth-käyttöoikeus

Bluetooth is the primary connection method between your phone and a Meshtastic node. The **Bluetooth** screen shows what the permission buys you:

- **Discovery** — find and identify Meshtastic devices near you.
- **Configuration** — wirelessly manage your device settings and channels.

On Android 12 and newer, Android asks once, for **Nearby devices**, and that one grant covers both scanning and connecting. Without it, you'll need to use USB or TCP connections instead. On hardware with no Bluetooth LE, setup skips this screen.

### Sijaintikäyttöoikeus

> ℹ️ **Note:** Location is not required for Bluetooth on Android 12 and newer. **Android 11 and older** show one location step, on the Bluetooth screen, rather than two — those releases treat a Bluetooth scan as a location capability, so the app asks for Location instead of "Nearby devices". Käyttöoikeuden pyytäminen kahdesti voisi johtaa tilanteeseen, jossa Android lakkaa näyttämästä valintaikkunaa kokonaan (toinen hylkäys Android 11:ssä, **Älä kysy uudelleen** -valintaruutu Android 10:ssä ja sitä vanhemmissa versioissa). On **Android 12 and newer** the two are separate: "Nearby devices" is declared `neverForLocation`, and declining Location does not stop you finding or connecting to a node.

Meshtastic käyttää sijaintiasi myös seuraaviin tarkoituksiin:

- Sijaintisi näyttäminen mesh-kartalla
- Etäisyyksien laskeminen muihin radioihin
- GPS-koordinaattiesi jakaminen muiden verkon jäsenten kanssa (jos käytössä)

On Android 12 and newer, choose **Precise** to share your position with the mesh: an approximate grant still shows you on the map, but position sharing needs precise location.

Myönnä **Sovelluksen käytön aikana**. Sovellus ei pyydä taustasijaintia — sen manifestissa ei ole ACCESS_BACKGROUND_LOCATION-oikeutta — joten Android ei tarjoa **Aina**-vaihtoehtoa, ja sijaintipäivitykset tapahtuvat sovelluksen ollessa etualalla tai sen suorittaessa taustapalvelua.

Sijaintikäyttöoikeuden hylkääminen ei estä sovelluksen muuta toimintaa. Android 12:ssa ja uudemmissa versioissa Bluetooth toimii edelleen, ja vain kartta, sijainnin näyttäminen ja sijainnin jakaminen poistuvat käytöstä. Android 11:ssä ja uudemmissa versioissa myös Bluetooth-skannaus estyy, koska Android liittää sen tähän käyttöoikeuteen — lisäksi järjestelmän **Sijaintipalvelut** on oltava käytössä, jotta skannaus palauttaa tuloksia.

### Ilmoituskäyttöoikeus

Ilmoitukset kertovat sinulle:

- Saapuvista viesteistä kanavilta ja yksityisviesteistä
- Uusista mesh-verkkoon liittyvistä radioista
- Etäradion akun vähäisestä virrasta

Notification preferences can be fine-tuned later in Android system settings — the app creates a separate notification channel per category (plus a few internal ones, like the background service), so you can enable or silence them individually.

### Kriittisten hälytysten käyttöoikeus

Kriittiset hälytykset ovat korkean prioriteetin ilmoituksia, jotka ohittavat Älä häiritse -tilan — niitä käytetään mesh-verkon hätähälytyksiin ja kiireellisiin viesteihin.

Tämä vaihe ei ole käyttöoikeuspyyntö. There is no grant/deny dialog: the button opens the Android system settings page for the app's **Alert notifications** channel, where you turn the breakthrough behavior on yourself. Tap **Configure Critical Alerts** to open that page, or **Skip** to move on — you can reach the same page later from Android's notification settings for Meshtastic. This step appears only if you granted notifications on the previous screen — skip or decline them and setup ends there.

### Käyttöoikeuksien tarkistaminen myöhemmin

The **Permissions** section of **Settings** summarizes where every runtime permission stands. On Android 12 and newer it lists five: **Nearby devices permission** (Bluetooth), **Location permission**, **App Notifications**, **Camera permission** (scanning channel, contact and connect-code QR codes) and **Local network permission** (finding and reaching nodes on your Wi-Fi network). On hardware with no Bluetooth LE the **Nearby devices permission** row is left out. On Android 11 and older a single **Location permission** row covers both Bluetooth and location, so there are four. The last two are never asked for during setup, only when a feature first needs them.

The section reads _All allowed_ when every permission is granted, _Nothing needs your attention_ when some have never been asked for, and names a count when one is denied — in which case it expands itself. Tap the row to expand or collapse it at any time:

| Tila                                         | Mitä rivin napauttaminen tekee                                                                                                                      |
| -------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Sallittu**                                 | Avaa järjestelmän sivun, jossa voit tarkistaa tai peruuttaa käyttöoikeuden                                                                          |
| **Ei kysytty vielä**                         | Pyytää sitä                                                                                                                                         |
| **Denied — select to allow**                 | Selittää, mihin käyttöoikeutta tarvitaan, ja pyytää sitä uudelleen, jos hyväksyt                                                                    |
| **Blocked — select to open system settings** | Android ei enää näytä käyttöoikeusikkunaa, joten tämä avaa sivun, jossa voit ottaa käyttöoikeuden uudelleen käyttöön                                |
| **Ei tarvita tässä Android-versiossa**       | Ei mitään – tätä käyttöoikeutta ei ole laitteessasi                                                                                                 |
| **Approximate only**                         | Shown on the location row while position sharing is on and Android grants only approximate location. Sharing needs precise location |

Tämä koskee erityisesti ilmoituksia. Jos hylkäät ne käyttöönoton aikana, tämä rivi toimii paluutienä: Android lakkaa näyttämästä valintaikkunaa, kun olet hylännyt pyynnön lopullisesti (toinen hylkäys), jolloin tämän rivin tilaksi vaihtuu **Estetty** ja se avaa sen sijaan järjestelmäasetukset. Ilmoituskäyttöoikeutta pyydetään vain Android 13:ssa ja uudemmissa versioissa — vanhemmissa versioissa ilmoitukset ovat oletusarvoisesti käytössä ja niitä hallitaan Androidin omista asetuksista.

## Määrityksen jälkeen

Kun olet myöntänyt käyttöoikeudet, sovellus avaa pääkäyttöliittymän. Your first action should be connecting to a Meshtastic node — see [Connections](connections) for detailed instructions. A node that has no LoRa region yet opens a guided setup the first time you connect it — see [After your first connection](connections#after-your-first-connection).

> 💡 **Tip:** If you skipped any permissions during setup, open the **Permissions** section of **Settings** in the app. Kaikki käyttöaikaiset käyttöoikeudet näkyvät siellä nykyisessä tilassaan sekä linkkinä niiden hallintaan, mukaan lukien ilmoitukset, joita järjestelmä ei pyydä toista kertaa automaattisesti.

Sovelluksen toiminnot pyytävät käyttöoikeuksia myös tarpeen mukaan. On the **Connect** tab, a card above the device list explains what the Bluetooth permission is for and offers **Grant permission**; once Android stops prompting, that button becomes **Open settings**.

## On Google TV

The app installs on Google TV and works with only the remote. Setup ends after the Bluetooth step. Focus shows as a ring, and the node and contact lists open on their first row; **Back** from a screen's content moves to the active tab, and a second **Back** goes home. On the map, **Select** starts panning with the D-pad, **Select** again zooms in, holding it zooms out, and **Back** leaves. In **Channels**, each channel has **Move up**, **Move down** and **Delete** beside it.

Uusi Meshtasticissa? The [getting started guide](https://meshtastic.org/docs/getting-started) on meshtastic.org covers hardware selection, initial node configuration, and your first mesh setup.

## Aiheeseen liittyvät aiheet

- [Connections](connections) — pair your first node
- [Viestit ja kanavat](messages-and-channels) — lähetä ensimmäinen viestisi
- [Radiot](nodes) — katso, ketkä muut ovat mesh-verkossasi
- [Kartta ja reittipisteet](map-and-waypoints) — tarkastele radioiden sijainteja
- [Settings — Radio & User](settings-radio-user) — configure your node and user profile

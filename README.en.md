<div align="center">

[![한국어](https://img.shields.io/badge/KR-%ED%95%9C%EA%B5%AD%EC%96%B4-2d333b?style=for-the-badge)](README.md)
[![English](https://img.shields.io/badge/EN-English-2fae9c?style=for-the-badge)](README.en.md)
[![Español](https://img.shields.io/badge/ES-Espa%C3%B1ol-2d333b?style=for-the-badge)](README.es.md)

# 🚘 Gen5W ccNC Home Theme (`88_ccNC_Theme`)

**Next-gen ccNC Home Theme for Hyundai · Kia Gen5W (1920×720) — All Models Supported**

[![Support via KakaoPay](https://img.shields.io/badge/%E2%98%95_Support_via_KakaoPay-FFCD00?style=for-the-badge&logoColor=191919)](https://qr.kakaopay.com/FMm9YAeVZ)
[![Latest Release](https://img.shields.io/badge/Release-v1.0.140-2fae9c?style=for-the-badge)](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/latest)
[![One-Shot USB](https://img.shields.io/badge/%F0%9F%8E%81_One--Shot_USB-Make--K8--USB.bat-1f6feb?style=for-the-badge)](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.140/Make-K8-USB.bat)
[![Languages](https://img.shields.io/badge/Language-%ED%95%9C%EA%B5%AD%EC%96%B4%20%C2%B7%20English%20%C2%B7%20Espa%C3%B1ol-6f42c1?style=for-the-badge)](#-multilingual-support-한국어--english--español)

<br/>

![ccNC Home Theme (English)](demo/home_en.png)

</div>

---

## 🚘 Compatible Vehicles — All Gen5W Models

> **Compatible with all Hyundai · Kia Standard-class Gen5W (1920×720 wide navigation, Android 4.4 / API 19) vehicles.**

- **All Models Supported**: Works on K8, Grandeur/Azera, Sorento, Carnival, Sportage, Tucson, Elantra/Avante (including N), Sonata, Santa Fe, IONIQ 5, EV6, and **any Hyundai · Kia Gen5W 1920×720 head unit capable of running NEMESIS Manager**.
- **All Powertrains**: Supports Gasoline, Diesel, Hybrid (HEV), and Electric (EV) vehicles.
- **Automatic Option Detection**: Ventilated/heated seats, heated steering wheel, climate controls, and hybrid energy flow buttons **automatically hide if your trim does not have them**, syncing cleanly with stock vehicle APIs.

---

## ⬇️ Download & Quick Install (`v1.0.140` · Split Module `1.0.69`)

| File | Purpose |
|---|---|
| [**`Make-K8-USB.bat` (Easiest 1-Click USB Maker)**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.140/Make-K8-USB.bat) | Double-click on Windows with a FAT32 USB plugged in → automatically downloads and prepares the All-In-One USB |
| [**`Gen5W-ccNC-AllInOne-NEMESIS-1.0.140-USB.zip`**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.140/Gen5W-ccNC-AllInOne-NEMESIS-1.0.140-USB.zip) | All-in-One USB bundle (Home Theme `1.0.140` + optional HMG Split Widgets `1.0.69` + Korea 2D Map Pack) |
| [**`Gen5W-ccNC-Home-NEMESIS-1.0.140-USB.zip`**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.140/Gen5W-ccNC-Home-NEMESIS-1.0.140-USB.zip) | Home Theme + Helper USB bundle (for quick updates) |
| [**`Gen5W-ccNC-Split-Optional-NEMESIS-1.0.69-USB.zip`**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.140/Gen5W-ccNC-Split-Optional-NEMESIS-1.0.69-USB.zip) | Optional HMG Split-Screen Widget module (requires HMG-API 1.0.2+, based on `blackr`/`neev-c5g`) |
| [**`k8home-1.0.140.apk`**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.140/k8home-1.0.140.apk) | Standalone Theme APK |
| [**Latest Official Release (Releases · Latest)**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/latest) | Always points to the latest ✅ official release |

> **Credits & Licenses**: The optional HMG Split-Screen Widget module (`1.0.69`) is a free, non-commercial derivative of [`blackr` (`neev-c5g`) — New Generation Theme for 5W](https://github.com/neev-c5g/new-gen-theme-for-5w) and [Custom Split Widgets for 5W](https://github.com/neev-c5g/custom-split-widgets-5w). Offline 2D map data is © OpenStreetMap contributors (ODbL 1.0). For full visual changelog, see [Korean README](README.md).

### 3-Step USB Installation
1. Extract `Gen5W-ccNC-Home-NEMESIS-1.0.17-USB.zip` and copy both `NEMESIS.data` and `packages` folders to the root of a USB drive *(back up any existing `NEMESIS.data` first)*.
2. While parked, open **NEMESIS Manager → Package Store → USB → Install `88_ccNC_Theme`**.
3. Open **My Packages → `88_ccNC_Theme` → Launch** *(Detailed Korean guide: [NEMESIS_INSTALL.md](docs/NEMESIS_INSTALL.md))*.

> **Settings Preserved Across Updates**: Home layout, selected theme, Day/Night mode, language, and feature switches are automatically backed up outside the app and restored after every NEMESIS update.

---

## 📖 User Guide

> [!TIP]
> **Top 3 Essential Tips Most New Users Miss**
> 1. **Long-press any app tile** → Drag to reorder · **Hide** unused tiles · **Unhide** default hidden tiles
> 2. **`Add Shortcut` tile** → Add any **NEMESIS / Android app** installed on your head unit directly to All Apps *(up to 20 tiles)*
> 3. **Swipe up from the bottom** → Open the **Climate & Seat Popup** instantly from Home or Stock Navigation

### 1. 👆 Gestures & Long-Press Cheat Sheet

| Action | Where to Touch | Result |
|---|---|---|
| **⬆️ Swipe Up** | **Bottom center** of screen (pager dots / bottom bar center) or **stock nav bottom bar** (outside media box) | **❄️ Open Climate & Seat Popup** *(temp · fan · AUTO · A/C · SYNC · FRONT/REAR defroster · ventilated/heated seats · heated steering wheel)* |
| **⬇️ Swipe Down** | **Top status bar** | **⚡ Open Quick Control Drawer** *(Wi-Fi · brightness · navi volume · display off · split screen · voice memo · rear quiet mode / swipe up to close)* |
| **👇 Long-Press (~1 s)** | **Any tile** on the All Apps pages | **🧩 Tile Edit / Reorder Mode** *(drag to move across positions or pages · `Hide`/`Show` · `Delete` custom shortcuts)* |
| **👈👉 Swipe Left / Right** | **Bottom media box** *(Home · detail screens · stock nav bottom bar)* | **Swipe left = Next track / Swipe right = Previous track** |
| **⬆️ Swipe Up** | **Media box** on detail screens or stock nav bottom bar | **🎵 Open Media Detail & Live Synced Lyrics Sheet** |
| **👇 Long-Press (~0.5 s)** | **Slots 2–5** on the Media screen bottom bar | **🎛 Edit Media Bar Shortcuts** *(Slot 1 is fixed to Media Hub; customize Slots 2–5 with your favorite sources)* |
| **👈 Pull Left** | **Right-edge handle** while in Stock Navigation | **📱 Open / Close Split Screen** *(swipe up/down on the split widget to cycle widgets)* |

### 2. 🧩 Customize All Apps — Reorder, Hide & Add NEMESIS Apps

#### ① Move & Hide / Show Tiles (`Long-Press`)
1. Swipe left from Home to open **All Apps**.
2. **Press and hold any app tile for ~1 second** to enter Tile Edit (Reorder) mode.
3. **Move tiles**: **Drag** any tile freely to reorder it or move it to another page.
4. **Hide / Show tiles**: Tap **`Hide`** below a tile to remove clutter. Scroll to the back pages to see dimmed default-hidden tiles (`Climate · Weather · DMB · Hybrid · Kia Connect · USB Video · Rear Care · Alerts · Modes`, etc.) and tap **`Show`** to bring any of them back.
5. Tap **`✓ Save`** at the bottom or press **Back (←)** to save and exit.

#### ② Add Any NEMESIS / Installed App (`Add Shortcut`)
1. Tap the **`Add Shortcut`** tile in All Apps.
2. The right-hand list displays **all NEMESIS and Android apps installed on your vehicle** *(scroll up/down by dragging)*.
3. Tap any app to instantly create a **custom shortcut tile** in All Apps *(named automatically · up to 20 custom tiles)*.
4. Custom tiles can be **long-pressed and dragged** just like built-in tiles, and removed anytime via the **`Delete`** button in `Add Shortcut` or Tile Edit mode.

### 3. ❄️ Climate & Seat Popup & ⚡ Quick Control

- **❄️ Climate & Seat Popup (Swipe Up from Bottom)**
  - Swipe up from the **bottom center** on Home/Theme screens or from the **stock nav bottom bar** (outside the media box) to pull up the Climate & Seat sheet anytime.
  - Control driver/passenger temperature, fan speed/direction, `AUTO · A/C · SYNC`, `FRONT`/`REAR` defrosters, air intake/purifier, ventilated/heated seats, and heated steering wheel in one place *(options not equipped on your trim are automatically hidden)*.
  - You can also unhide the **`Climate`** tile in All Apps or open it via `Settings › Vehicle › Climate`.
- **⚡ Quick Control (Swipe Down from Top)**
  - Pull down from the top bar to open Quick Control.
  - **`Wi-Fi` tile**: Tap to toggle Wi-Fi on/off, or **long-press to jump directly to stock Wi-Fi settings**.
  - Tap the top-right **gear (Edit)** button to show/hide and reorder Quick Control tiles.

### 4. 🎛 Hardware Buttons, Stock Navigation & Media Tips

| Feature | How to Use |
|---|---|
| **Star (`☆`) Button** | **Short press** → `ccNC Home Theme` / **Long press** → `Stock 5W Home` *(enabled by default)* |
| **`MEDIA` Button** | **Short press** → `ccNC Media Hub` / **Long press** → `Stock 5W Media` *(enabled by default)* |
| **Direct Stock Settings** | Tiles on Settings Home (Vehicle, Nav, Sound, Connections, etc.) open the exact matching stock 5W settings screen *(`5W Settings` always opens stock Settings Home; toggleable under `Screen Layout › Theme Settings`)* |
| **Stock Navigation Bar** | Attaches automatically over stock nav (auto-hides in SVM / Reverse). Tap map for **4 buttons (`Destination · Waypoint · Save · Nearby`)**, or **3 buttons (`Start · Waypoint · Options`)** on route selection |
| **Dual-Screen USB Seek** | On USB Music, touch or drag the progress bar on **both Screen 1 and Screen 2** for second-accurate seeking |
| **Offline Synced Lyrics** | While on Wi-Fi / hotspot, tap `Screen Layout › Theme Settings › Prefetch Lyrics` to cache synced lyrics for offline playback while driving |
| **Themes & Language** | Change **5 Display Themes · Day/Night · Stock 5W Blue / Digital Photo Frame · Language (`한국어 · English · Español`)** under `Screen Layout › Theme Settings` |
| **USB Diagnostic Log** | If an issue occurs, plug in a USB drive and tap `Screen Layout › Theme Settings › Save Diagnostic Log to USB` |

---

## 🎨 Theme Gallery

Under `Screen Layout › Theme Settings`, switch freely between **Default ccNC Dark · Stock 5W Blue · Digital Photo Frame** and **4 custom illustrated themes (each with Day & Night modes)**.

### 1. Default ccNC Dark & Stock 5W Blue
| Default ccNC Dark | Stock 5W Blue |
| :---: | :---: |
| ![Default ccNC Dark](demo/home_dark.png) | ![Stock 5W Blue](demo/home_blue.png) |

### 2. Christmas Theme (Winter Night Navy · Champagne Gold / White Christmas Day)
| Night | Day |
| :---: | :---: |
| ![Christmas Night](demo/theme_christmas_night.png) | ![Christmas Day](demo/theme_christmas_day.png) |

### 3. Capybara 2D Theme (Cocoa Night · Butter Cream Gold)
| Night | Day |
| :---: | :---: |
| ![Capybara Night](demo/theme_capybara_night.png) | ![Capybara Day](demo/theme_capybara_day.png) |

### 4. Cheese Cat 2D Theme (Midnight Purple · Moonlight Gold)
| Night | Day |
| :---: | :---: |
| ![Cheese Cat Night](demo/theme_cheesecat_night.png) | ![Cheese Cat Day](demo/theme_cheesecat_day.png) |

### 5. CityPop Drive Theme (Midnight Violet · Rose Magenta & Cyan)
| Night | Day |
| :---: | :---: |
| ![CityPop Night](demo/theme_citypop_night.png) | ![CityPop Day](demo/theme_citypop_day.png) |

---

## 🌐 Multilingual Support (한국어 · English · Español)

Switch instantaneously between **한국어 · English · Español** under `Screen Layout › Theme Settings › Language`. Every screen updates together — including the stock navigation bottom bar, media sheet, split panel, climate sheet, and route overlays.

![Theme Settings Language Selector](demo/theme_settings_i18n.png)

| 한국어 (Korean) | Español (Spanish) |
| :---: | :---: |
| ![Korean Home](demo/home_dark.png) | ![Spanish Home](demo/home_es.png) |

---

## ✨ Key Features & Core Screens

| USB 3-Column Browser & Dual-Screen Seek Bar | Media Hub (Recent Sources · Swipe Switching) |
| :---: | :---: |
| ![USB 3-Column Browser](demo/media_usb.png) | ![Media Hub](demo/media_hub.png) |

| Quick Control (Wi-Fi · Brightness · Navi Vol · Voice Memo) | Settings Home (6×2 Grid · Direct `5W Settings`) |
| :---: | :---: |
| ![Quick Control](demo/quick_control.png) | ![Settings Home](demo/settings.png) |

- **Unified ccNC Interface**: Home (live stock map + CAN vehicle speed + 3-line media + phone) · All Apps (drag-and-drop reorder · hide tiles · custom app shortcuts) · Media Hub · Phone (recent calls / contacts / keypad / messages / privacy mode) · Settings (6×2 grid + direct `5W Settings` jump) · Standby Screen (clock / digital photo frame / seasonal artwork)
- **ccNC Bottom Bar & Split Screen Over Stock Navigation**: Instant pre-warmed attachment when entering stock nav, 4-button map tap bar (`Set Destination · Waypoint · Save · Search Nearby`), 3-button route selection (`Start Guidance · Waypoint · Options`), automatic hide during Surround View (SVM) / Reverse, and right-edge split-screen handle
- **Media & Synced Lyrics**: USB Music (Folders / Albums / Artists / Favorites, **touch & drag seek bar on both Screen 1 and Screen 2**), Melon & Genie (fast playlist jump and reliable track-change metadata sync), Bluetooth, FM/AM Radio, Sounds of Nature, Android Auto & CarPlay integration, plus Wi-Fi offline lyrics prefetch
- **Quick Control & Climate / Seat Sheet**: Pull-down Quick Control (Wi-Fi toggle & long-press settings, display off, split screen, brightness, navi voice/beeps, voice memo, rear quiet mode) + pull-up Climate/Seat Sheet (temp, fan, AUTO, A/C, SYNC, FRONT/REAR defroster, ventilated/heated seats, heated steering wheel)
- **Status Bar & Ready-to-Use Defaults**: Wi-Fi 3-arc signal icon + Bluetooth + single wireless charging indicator; out-of-the-box auto-launch on ignition, nav bottom bar, Star (☆) button to Home, and MEDIA button to Media Hub

---

## 📝 Changelog

### **`v1.0.17` (2026-12-11) — Quick Control on the Map · ≡ Stock Map Menu · Day Popups · Radio Programs · Synced Lyrics**
- **🩹 1.0.17**: Fixes 1.0.16 showing an error screen over the map when opening Quick Control (missing file) and the driver name not showing on Home
- **🎛 Quick Control on the stock map**: Swipe down from the top-center edge of the map to open Quick Control directly over the map; closing it keeps the map
- **☰ Bottom-bar ≡ = stock map "Menu"**: Opens the stock map popup (route search, nearby info, save location, share my car location, nearby traffic, screen off) with the bar still attached
- **☀️ Unified day theme**: Climate popup, now-playing details, Quick Control and the map media popup turn light in day mode; split screen now matches the bottom bar day/night colors
- **👤 Profile**: The ≡ next to the driver name is replaced by the stock user profile photo (tap to open the stock profile)
- **🧹 Mock screens removed · ccNC theme settings in 9 tabs**: Imitation screens now open the stock screens directly; the weather tile opens stock weather
- **📻 Radio**: KBS/MBC/SBS program name and artwork (schedule, on Wi-Fi), less stutter from the stock radio's repeated broadcasts
- **🎵 Music**: Synced lyrics, lyrics download for cars without Wi-Fi (dongle), instant USB like, USB folder back one level, distinct color for the dial-seek track
- **🔊 Other**: Touch beep (toggle in settings), language follows the system, Quick Control brightness steps fixed, bottom bar touch freeze/lag fixes, Hyundai vehicle detection
- The helper changed too, so **install with the USB bundle**

### **`v1.0.4` (2026-12-09) — Home Play Button · Seeking Track Color · Melon Album Art**
- **▶️ Home Play/Pause Button Fix**: The icon no longer stays stuck on its initial (pause) shape in the car browser (Chrome 30)
- **🎨 "Seeking" Track Highlight in Playlists**: The track being jumped to is now shown in amber (background, left bar and text) instead of the same teal as the current track (day and seasonal themes included)
- **🖼 Melon / Genie Album Art Fix**: The helper now pairs each stock cover URL with its song title and only returns covers whose title matches, fixing the previous track's cover appearing when skipping quickly with the dial and the 2.5 s wait on consecutive tracks from the same album. The helper changed too, so **install with the USB bundle**

### **`v1.0.3` (2026-12-08) — In-Car i18n Fix · Direct Stock 5W Settings · Custom App Shortcuts**
- **🌐 English & Spanish In-Car Fix**: Bundled the missing `i18n.js` engine into the release APK so language switching works on real vehicles, eliminated brief Korean flashes during swipe/scroll (driver profile, etc.), and translated remaining Korean labels (Weather, Hybrid, Media Hub, Lyrics Prefetch, etc.)
- **⚙️ Settings Tiles → Direct Stock 5W Settings**: Vehicle, Navigation, Sound, Device Connections, User Profile, Voice Recognition, Display, Button, and General tiles now open the exact matching stock 5W settings screen directly (enabled by default; toggleable under `Screen Layout › Theme Settings › Open Stock Settings from Tiles`)
- **➕ Create & Delete Custom App Shortcuts**: Use `Add Shortcut` in All Apps to create tiles for any app installed on the head unit (up to 20 tiles), delete from manage or reorder mode, and fixed the unresponsive legacy shortcut dialog

### **`v1.0.0` (2026-12-08) — Official Main Release**
- **🌐 Multilingual Support (`한국어 · English · Español`)**: Added `Language` selector in Theme Settings, translating the main theme + all 6 overlays (nav bottom bar, media sheet, split panel, climate sheet, route panel, corner buttons) with automatic backup/restore
- **🎵 Melon & Genie Track-Change Metadata Fix**: Fixed `HKMC_MusicStreaming` `invisible=true` ("Time Dim") broadcasts clearing metadata during track transitions, plus LTE-aware multi-stage widget refresh and rollover detection on both Home and Bottom Bar sheet
- **⏩ Dual-Screen USB Seek Bar**: Added touch & drag second-accurate seeking on Screen 1 (3-column right progress bar and 2-column progress bar) in addition to Screen 2 (bottom bar media sheet)
- **🎨 GitHub Showcase Overhaul**: Added full theme gallery (Default, 5W Blue, Christmas, Capybara, Cheese Cat, CityPop Night/Day), feature showcase, and multilingual previews

<details>
<summary><b>Expand earlier test releases (test65 ~ test165)</b></summary>

<br/>

**test165 (2026-12-07, includes test164~165)**
- Added top-bar Wi-Fi signal icon and deduplicated wireless charging icon
- Improved Melon >12 track jumps (`maxInFlight=1` serial ACK + 100-track fallback), 3-tier USB diagnostic log export, and stock map → Home bottom-bar crossfade sync
- Fixed 7 in-car reported bugs (split widget route swipe, DMB return audio conflict, route details button, split marquee, USB track number, standby date) + `Artist · Album` layout

**test163 (2026-12-07, includes test158~163)**
- Added Quick Control `Wi-Fi` tile (tap toggle / long-press stock Wi-Fi settings), fixed Climate Sheet FRONT indicator and added REAR defroster
- Optimized slide gestures & animations across screens, fixed USB seek (`TX_SEEK_TO = 97`), and added offline lyrics prefetch

**test157 (2026-12-06, includes test154~157)**
- Refined Home/Work map icons, app reorder UI & 25 icon alignment, automatic white-map detection, and top-center date alignment

**test153 (2026-12-06, includes test141~153)**
- Added 4 illustrated themes (Christmas, Capybara 2D, Cheese Cat 2D, CityPop Drive) with Day/Night modes, USB folder playback improvements, 5W Quick Control links, and USB diagnostic logs

**test140 ~ test65 (2026-11-26 ~ 2026-12-05)**
- Christmas theme, digital photo frame home background, CAN speed, Media Hub, 3-column USB/Melon/Genie browser, auto settings backup/restore, stock nav ccNC bottom bar (pre-warm, map coordinate pick, route selection, SVM auto-hide), climate/seat popup, and Chrome 30 60fps smoothness optimizations

</details>

---

## 🛠 Build Instructions & Notes

```bash
python build.py --sdk "<Android_SDK_Path>" --jdk "<JDK_Path>" --output "<Output_APK_Path>"
python tools/build_nemesis.py --home-apk "<Output_APK_Path>" --jdk "<JDK_Path>" --out "<Output_USB_Zip_Path>"
```

- **Known Behavior**: After an update install, the first press of the Home button may show Android's "Select a Home app" prompt — choose `88_ccNC_Theme → Always`. SMS messages appear starting from newly received texts after Bluetooth connects.
- **Disclaimer**: This is an independent community project running via NEMESIS on top of the stock head unit software. Install and use at your own risk; removing the package in NEMESIS Manager restores the stock launcher cleanly.
- **Docs**: [NEMESIS Install Guide (KO)](docs/NEMESIS_INSTALL.md) · [Handoff Notes (KO)](docs/AI_HANDOFF.md) · [In-Car Checklist (KO)](docs/설정-차시험.md)

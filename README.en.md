<div align="center">

[![한국어](https://img.shields.io/badge/KR-%ED%95%9C%EA%B5%AD%EC%96%B4-2d333b?style=for-the-badge)](README.md)
[![English](https://img.shields.io/badge/EN-English-2fae9c?style=for-the-badge)](README.en.md)
[![Español](https://img.shields.io/badge/ES-Espa%C3%B1ol-2d333b?style=for-the-badge)](README.es.md)

# 🚘 Gen5W ccNC Home Theme (`88_ccNC_Theme`)

**Next-gen ccNC Home Theme for Hyundai · Kia Gen5W (1920×720 & 8-inch 1280×720) — All Models Supported**

[![Support via KakaoPay](https://img.shields.io/badge/%E2%98%95_Support_via_KakaoPay-FFCD00?style=for-the-badge&logoColor=191919)](https://qr.kakaopay.com/FMm9YAeVZ)
[![Latest Release](https://img.shields.io/badge/Release-v1.0.207-2fae9c?style=for-the-badge)](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/latest)
[![One-Shot USB](https://img.shields.io/badge/%F0%9F%8E%81_One--Shot_USB-Make--K8--USB.bat-1f6feb?style=for-the-badge)](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.207/Make-K8-USB.bat)
[![Photo Install Guide](https://img.shields.io/badge/%F0%9F%93%B8_Photo_Install_Guide-INSTALL__EN.md-0969da?style=for-the-badge)](docs/INSTALL_EN.md)

</div>

> [!TIP]
> ### ☕ Support Development
> This project is developed and distributed as **free open-source software**. If you enjoy the theme and would like to support ongoing updates and in-car testing, feel free to buy me a coffee!  
> 👉 **[Support via KakaoPay (`qr.kakaopay.com/FMm9YAeVZ`)](https://qr.kakaopay.com/FMm9YAeVZ)** *(Opens KakaoPay on mobile · Displays QR code on PC)*  
> 🙏 **Cafe sponsors**: 성남ll용갈 · 진해ll돌삐 · 평택ll쪼사코난컴돌 · 서산ll민 · 아산ll꼬뭉 · 경기광주ll해커 · 서울ll안성 · 서울ll서민  
> <sub>※ Donations are purely voluntary support for the home theme development. The optional HMG Split-Screen module is distributed free of charge in compliance with the non-commercial terms of upstream author `blackr` (`neev-c5g`).</sub>

<div align="center">

![2D Home Map with TBT-Guided Route Line](demo/v140_tbt_alert.png)

</div>

---

## 🆕 Latest Updates on `main` (`1.0.229 → 1.0.241` · Split `1.0.94`)

> [!IMPORTANT]
> This is the newest **source code on `main`** (`1.0.241` · split module `1.0.94`). The download links below are still the official **`v1.0.207`** release and will be updated together with the phone companion app in the next official release.

| 🎵 Browse phone music | 🎤 Sing-along lyrics |
| :---: | :---: |
| ![Media Bridge](demo/v229_bridge_browse.png) | ![Lyrics](demo/v229_bridge_lyrics.png) |
| **🗺️ Next to navigation** | **💬 Notifications & quick reply** |
| ![Split lyrics](demo/v229_split_lyrics.png) | ![Quick reply](demo/v229_notif_popup.png) |

- **Media Bridge upgrades (`1.0.230~1.0.241`)**: LP vinyl split-screen design with 9-colour cover-matched palettes, `±10s` seek, smooth vertical slide transition when flipping Media Bridge pages in split screen, one-tap open from the Home media card when connected, and rock-solid BT↔Wi-Fi handoff without losing queues/lyrics.
- **Smoother transitions & faster boot (`1.0.231~1.0.241`)**: Single-frame warm-standby restore when switching between split-screen Navigation and Home, skeleton-to-live boot cover (`0.4s`), unified `0.4s` ccNC home swipe & motion presets, pre-warmed HMG split neighbour widgets, and dedicated smooth Quick Sheet window.
- **EV6 (CVEV) compatibility & clean uninstall (`1.0.239~1.0.241`, split `1.0.94`)**: Supports EV6 644px split window, obfuscated-field fallbacks, read-only climate/outside-temp binder fallback, CAN-FD detailed window state, EV efficiency (`km/kWh`) & TPMS, and reliable `journal.json` cleanup when uninstalling HMG split.

**Quick start for Media Bridge** *(Android phones only)*
1. Pair your phone with the car via Bluetooth, open `88 미디어 브리지`, and grant all 4 items under `필수 설정` (Required setup).
2. Tap `차량 선택` (Choose car) → `연결 시작` (Connect). Next time it reconnects automatically.
3. In the car, tap the **Home media card** directly (or press `MEDIA` → `Media Bridge`).

> These screens and the [full photo guide](docs/스마트폰미디어.md) are currently in Korean only.
>
> ⚠️ If you installed the old separate `88 Media Bridge` (formerly `ccNC Media Bridge`) car app, **remove it first**. The phone will not connect to the theme while it is installed.

---

## ⬇️ Easiest Download & One-Shot USB Install (`v1.0.207` · Split Module `1.0.91`)

Install the Home Theme + bundled HMG Split Widgets (`1.0.91`) + Korea offline 2D Home Map & Parking Pack **all at once using a single USB drive**.

> [!NOTE]
> ### ✅ Prerequisites
> - **Required**: Hyundai / Kia Gen5W head unit with **`NEMESIS`** already installed.
> - **USB**: **32GB or smaller FAT32 USB** recommended *(Windows built-in formatter does not show FAT32 on 64GB+ drives)*.
> - **Release note**: GitHub's `Releases` list may show experimental `Pre-release` builds at the top. Use the **official `Latest` (`v1.0.207`)** links below for stable use.

### 👍 Option 1. One-Click USB Maker (Windows PC Only · Recommended)
*(Mac / mobile OTG users: download and extract the `AllInOne` ZIP in **Option 2** directly to the USB root.)*

1. 👉 [**Download `Make-K8-USB.bat`**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.207/Make-K8-USB.bat)
   - *If your browser flags `.bat`, choose **Keep**; if Windows SmartScreen pops up, click **More info → Run anyway**.*
2. Plug a **FAT32 USB drive (400MB+ free)** into a Windows PC, **double-click `Make-K8-USB.bat`**, and press **`Y`** *(auto-downloads ~180MB with progress bar, sets up the USB, and backs up any existing `NEMESIS.data`)*.
3. With the car in **P (Park)**, plug in the USB → **NEMESIS → `Package Store` → `USB`** → install **`88_ccNC_Theme`** → **restart the vehicle ignition (keep the USB plugged in if you plan to copy the 2D map)**!
   - *(Korea only)* Enable the offline 2D map once via `Settings › ccNC Theme Settings › Home Card › Draw 2D Home Map`, and **unplug the USB only after "Shared storage complete"** appears.

> 📖 **First time installing? Follow the step-by-step screenshots**: [**📸 One-Shot Photo Install Guide (`docs/INSTALL_EN.md`)**](docs/INSTALL_EN.md)

### 📦 Option 2. Direct File Downloads

| File | Best For | Direct Link |
|---|---|---|
| **`Make-K8-USB.bat`** | **Windows 1-click USB creator** (auto-downloads & prepares the All-in-One USB) | [**Download**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.207/Make-K8-USB.bat) |
| **`Gen5W-ccNC-AllInOne-NEMESIS-1.0.207-USB.zip`** | **First-time / Mac / Manual All-in-One Bundle** (Theme `1.0.207` + HMG Split `1.0.91` + Korea 2D Map & Parking, ~180MB — **extract directly to USB root, no nested folder**) | [**Download**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.207/Gen5W-ccNC-AllInOne-NEMESIS-1.0.207-USB.zip) |
| **`Gen5W-ccNC-Home-NEMESIS-1.0.207-USB.zip`** | **Home Theme Update Only** (includes HMG Split `1.0.91`; keeps saved 2D map) | [**Download**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.207/Gen5W-ccNC-Home-NEMESIS-1.0.207-USB.zip) |
| **Latest Official Release (`Latest`)** | Permanent share link (always points to the newest official release) | [**Releases · Latest**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/latest) |

<details>
<summary>🔧 Advanced / Manual Files (Most users only need the bundles above)</summary>

> ⚠️ Installing **`k8home-*.apk` alone** omits the helper service (`k8home.keys`), automatic HMG split setup, and 2D map data. Use the `AllInOne` or `Home` USB bundle above for normal installation.

| File | Purpose | Direct Link |
|---|---|---|
| **`k8home-1.0.207.apk`** | Standalone Theme APK for developers / ADB testing (`versionCode 436`) | [**Download**](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.207/k8home-1.0.207.apk) |

</details>

> **Settings Preserved Across Updates**: Home layout, selected theme, Day/Night mode, language, and option toggles are automatically backed up outside the app and restored after every NEMESIS update.

---

## 🆕 What's New Since `v1.0.167` (`v1.0.207` · Split `1.0.91`)

- **Native 60fps Home Swipe, Climate Sheet & Detail Transitions (`1.0.191~1.0.206`)**: Replaced sluggish WebView swipes/sheets with pure Android HWUI 60fps overlays (`HomeSwipeOverlay`, `DetailTransitionCover`, `ClimateNativeSheetView`), zero tap loss during landing, 2–4× faster Home↔Navigation entry with 15s warm standby, and zero split-screen leftovers on Home return (`Split 1.0.91`).
- **Unified Top-Right ccNC Banners for Stock Popups (`1.0.178 · 1.0.187~1.0.200`)**: Replaces intrusive Ergo Motion Seat, Air Purifier, Tunnel Recirculation, and Relaxation Seat stock popups at 0ms with clean top-right ccNC banners.
- **Apple CarPlay & Android Auto Enhancements (`1.0.179~1.0.198`)**: CarPlay home card support, track-change top popups with direct launch, configurable Navi/AA split behavior, and fixed stale CarPlay call banners (`#38`).
- **EV / ICE / HEV Full Vehicle Status (`1.0.179~1.0.207`)**: EV battery SOC% & range, ICE average fuel economy & DTE, HEV regenerative braking lamp fix via read-only CAN-FD `ESC_03 DriverBraking` + hydraulic pressure (`1.0.207`) with P-gear noise rejection (`1.0.181`), persistent parked TPMS / auto-hide for non-TPMS cars, DMB logos, built-in photo picker, and `K8UiSans` font.

## 📌 Earlier Changes (`v1.0.141` → `v1.0.167`)

- **1.8× Larger Split Tire Pressure & Fixed Fuel Economy (`1.0.163` · `1.0.167`)**: Enlarged all four tire pressure badges (`50×38 → 66×58`, digits `20 → 36`) with full-orange low-pressure highlights (540 combinations, 0 overlaps), plus fixed CAN-FD/TPMS11 tire pressure reading and hybrid average fuel economy.
- **New `Initial D Manga` Theme (`1.0.161`)**: Night-only manga theme with 4A-GE tachometer and AE86 map marker.
- **Direct Stock ADAS Route Line, Parking Overlay & Update-Safe Maps (`1.0.144` · `1.0.162` · `1.0.167`)**: Decodes stock navigation ADAS links directly (`VIT_KOR_ADAS.hafaip`) with OSM alley gap bridging, adds parking lot markers, and prevents post-update storage permission loss.
- **Synchronized 3-Way Navi Enter/Exit & Zero Leftover Split (`1.0.166` · `1.0.167`, Split `1.0.75`)**: Synchronizes bottom bar, side climate rail, and HMG split panel/handle transitions with a shared fade timeline, eliminates non-map split leftovers, and removes non-HMG split-bar flashing.
- **Projection Popup Guard, Full EN/ES Translations & Zero-Lag Tuning (`1.0.142~1.0.166`)**: Blocks Android Auto/CarPlay stock track-change popups, completes English/Spanish UI strings, fixes 8-inch Venue issues, and reduces UI thread overhead.

---

## 🌟 Earlier Major Features (`v1.0.17` → `v1.0.141`)

A full overhaul since `v1.0.17`: **Custom 2D Home Map · TBT-Guided Route Line · Theme-Matched 2D Map Palettes · HMG Split-Screen Widgets · Split-Only Side Climate Bar · ccNC Overlay Skins · 8-inch Screen Support · One-Shot USB**. *(Screenshots captured on Android 4.4 head-unit emulator.)*

### 1. 🗺️ Custom 2D Home Map · Offline Korea Map Pack · Stock TBT-Guided Route Line
Renders a crisp **ccNC-style heading-up 2D map** directly on the home card instead of the stock 3D bird's-eye widget. *(Offline map data currently covers South Korea; overseas cars seamlessly use the stock live map widget while keeping every other feature below.)*
- **Offline Korea 2D Map (`k8map2d.pack`)**: Combines nationwide OpenStreetMap roads, buildings, and coastlines with Korea Public Data Portal POI names for sharp offline labels. Tap the small `ⓘ` button in the bottom-right corner for attribution.
- **Unified TBT-Guided State-Space `(node, k)` Routing (`1.0.140`)**: Merges stock navigation destination coordinates with the next 5 TBT maneuvers (turn type, distance, entry bearing `inAngle`, road name) to keep solid route lines, chevrons, and turn arrows accurate across alternative routes, divided-road crossings, and parking exits — while automatically blocking contradictory A* predictions.
- **Compact `0.62h` Turn Card · Marquee Labels · Speed/Camera Alerts · Scale Toggle**: Auto-scrolling marquee for long road names, left-side CAN speed and speed-camera/school-zone/bump alert cards, `AUTO / 50m / 100m` scale button, and bottom-center lane guidance.

| 2D Home Map + TBT-Guided Left Turn (Real-Car Replay) | Gwanghwamun 2D Map + Buildings + Speed Alert + `0.62h` TBT Card |
| :---: | :---: |
| ![2D Home Map Left Turn](demo/v140_map2d_route.png) | ![2D Map Speed Alert and TBT Card](demo/v140_tbt_alert.png) |

---

### 2. 🎨 Theme-Matched 2D Map Palettes · Custom Vehicle Markers · Destination Pins
Your chosen display theme (Default ccNC · Christmas · Capybara 2D · Cheese Cat 2D · CityPop Drive) and Day/Night mode automatically style the **2D map colors, route line hue, custom vehicle icon (e.g., Santa sleigh), and destination pin**.

| Christmas Day 2D Map (Santa Sleigh · Red Route) | CityPop Night 2D Map (Neon Magenta Route · Custom Marker) |
| :---: | :---: |
| ![Christmas 2D Map](demo/v140_map2d_theme_xmas.png) | ![CityPop 2D Map](demo/v140_map2d_theme_citypop.png) |

---

### 3. 🧩 HMG Split-Screen Widgets & Dedicated `Split Widgets` Settings App (`1.0.69`)
> **Upstream Credit**: This optional HMG Split-Screen extension is a free, non-commercial derivative based on [New Generation Theme for 5W](https://github.com/neev-c5g/new-gen-theme-for-5w) and [Custom Split Widgets for 5W](https://github.com/neev-c5g/custom-split-widgets-5w) by **`blackr` (`neev-c5g`)**, adapted for seamless integration with this Gen5W ccNC Home Theme.

- **Custom Widgets on Stock Navigation Split Panel**: Cycle endlessly through **My Drive** (speedometer, lateral G, throttle, suspension/steering/engine status), **Vehicle Status** (doors, windows, sunroof, trunk, fuel, gauges), **Media** (album art & lyrics), **Clock** (analog/digital), **Hybrid**, and external widget SDK apps.
- **Dedicated `Split Widgets` Settings App (`1.0.5-k8`)**: Toggle widgets, rounded corners, stock screen button, clock style, and reorder widgets intuitively via `Add`/`Remove`, arrows, or long-press drag. *(Unverified/unsupported split-screen heated/ventilated seat items are hidden in `1.0.69`; seat controls remain fully available in the theme's pull-up climate sheet and side climate bar.)*
- **NEMESIS Auto-Hide**: Automatically turns the split overlay and handle transparent when entering NEMESIS Manager so touches never conflict, then restores cleanly on exit.

| My Drive & Vehicle Status Split Widgets | Dedicated `Split Widgets` Settings App (`1.0.5-k8`) |
| :---: | :---: |
| ![My Drive and Vehicle Status](demo/v140_split_widgets.png) | ![Split Widgets Settings App](demo/v140_split_settings.png) |

---

### 4. ❄️ Split-Only Right Side Climate Bar (`94px`) & Bottom Bar Sync
Appears on the far right edge **only while stock navigation split-screen is open**.
- Adjust driver/passenger temperature, fan speed/mode, `AUTO` (3 levels), `A/C`, heated/ventilated seats (amber for heat, sky blue for vent), and heated steering wheel without covering the map.
- Synchronizes bottom bar width (`1920px ↔ 1826px`) and split card width (`522px` etc.) from the very first animation frame, supports swipe-to-open/close from the climate bar edge, and stays visible during incoming calls.

![Split-Only Right Side Climate Bar and Bottom Bar Alignment](demo/v140_side_climate.png)

---

### 5. 🔔 Unified ccNC System Skins (Banners · Volume · Voice · CarPlay/AA)
When the optional HMG split module is installed, legacy stock popups are unified into **ccNC Day/Night styling**:
- **Top Notification Banners**: Driver memory seat, CarPlay / Android Auto connection, Bluetooth, smart ventilation, built-in cam, and air purifier banners positioned cleanly without overlapping the clock.
- **Volume Slider · Voice Recognition Overlay · Incoming Call Banner**: Unified ccNC look for media/navi/call volume bars, voice prompts, and incoming calls, suppressing duplicate stock media popups.

![ccNC Notification Banners, Volume, Voice and CarPlay Overlay Skins](demo/v140_ccnc_overlays.png)

---

### 6. 📐 8-Inch (`1280×720`, 16:9) Head-Unit Support & Card Shape Selector
- **8-inch 16:9 Gen5W Support** *(e.g. Hyundai Venue)*: Automatically switches to a 2-card Home layout (3:2 map/media split), 4-column All Apps grid, consistent typography, and 16:9-scaled Media Hub, bottom bar, volume, and Quick Control overlays. *(1920×720 wide displays remain untouched.)*
- **Card Corner Style (`Screen Layout › Theme Settings`)**: Pick between **Kia (chamfered corner) / Kia (borderless) / Hyundai (rounded corners)** for Home & All Apps cards.

![8-Inch 16:9 2-Card Home and Media Hub](demo/v140_8inch.png)

---

### 7. 🎁 One-Shot USB Installer (`Make-K8-USB.bat`)
Bundles the Home Theme + optional HMG Split Widgets + Korea 2D Map Pack into a single `NEMESIS.data` catalog so anyone can build a ready-to-install USB with one double-click. See the [**📸 Photo Install Guide (`docs/INSTALL_EN.md`)**](docs/INSTALL_EN.md).

---

## 🔧 Bug Fixes & Optimizations (`v1.0.17` → `v1.0.141`)

- **2D Home Map & Routing**
  - Adopted map pack v3 metadata (`F_LINK` ramps, lane counts, turn restrictions) plus road-only LRU cache and zero-allocation rendering for low KitKat CPU/GC overhead
  - Unified TBT-guided `(node, k)` routing resolves alternative-route, divided-road, and parking-exit breaks while blocking contradictory predictions
  - Preserves previous route on brief detours, trims passed geometry immediately every 4m, fixes edge-clipping/duplicate/route-overlapping building labels, stabilizes visual-only road snapping, and corrects stale remaining-distance cache values
- **HMG Split-Screen · Bottom Bar · Side Climate Bar**
  - Restored all 3 split-close paths (handle, card swipe, climate bar swipe) and prevented unintended auto-close
  - Reduced split open/close stutter, synced first-frame card widths (`522/540/616px`), and unified Home↔Navi bottom bar & climate bar crossfade
  - Removed RGB565 green banding/border tint on My Drive & Vehicle Status widgets, aligned `g`/`%` units, and adjusted 522/540 padding & touch targets
  - Fixed Now Playing↔Split card `0.951×` aspect mismatch, restored bottom bar on destination preview map (`Map_Preview`), preserved side climate bar during incoming calls, and adjusted split notification banner offset (`y=24`)
  - Hid unverified/unsupported split-screen seat heat/vent items in `CustomSplit-k8` (`1.0.5-k8`) and module `1.0.69`
- **Media · Album Art · Vehicle Integration**
  - Prevented album art disappearing after returning Home (6-track LRU restore) and upgraded BT/Streaming/CarPlay/AA/USB cover quality (`ARGB_8888`, JPEG 92)
  - Fixed stuck CarPlay track-change metadata, prevented metadata reset on failed source tab switch, and improved bottom-bar track switching & touch feedback
  - Fixed climate `HI` displaying as `"--"` (`drTempC=141.0` normalization), added physical `SETUP` button integration, and restored corner back-button beep over stock apps
  - Staggered boot initialization, dropped helper privileges `root → uid system / gid log(1007)` for reliable post-reboot stock navi ExSL log reading, and expanded USB diagnostic log export

---

## 🚘 Compatible Vehicles — All Gen5W Models

> **Compatible with all Hyundai · Kia Standard-class Gen5W (1920×720 wide & 8-inch 1280×720, Android 4.4 / API 19) vehicles.**

- **All Models Supported**: K8, Grandeur/Azera, Sorento, Carnival, Sportage, Tucson, Elantra/Avante (including N), Sonata, Santa Fe, Venue (8-inch), IONIQ 5, EV6, and **any Hyundai · Kia Gen5W head unit capable of running NEMESIS Manager**.
- **All Powertrains**: Gasoline, Diesel, Hybrid (HEV), and Electric (EV).
- **Automatic Option Detection**: Ventilated/heated seats, heated steering wheel, climate, and hybrid energy buttons **automatically hide if not equipped on your trim**.

---

## 📖 Quick User Guide

> [!TIP]
> **Top 3 Features New Users Often Miss**
> 1. **Long-press any App Tile** → drag to reorder · **hide** unused tiles · **restore** default hidden tiles
> 2. **`Add Shortcut` tile** → pin **any installed NEMESIS app** directly onto the All Apps menu *(up to 20)*
> 3. **Swipe up from the bottom** → open the **Climate & Seat Popup** anywhere on Home or Navigation

| Action | Result |
|---|---|
| **Swipe down from top** (Home / Stock Map) | Open **⚡ Quick Control** (long-press `Wi-Fi` for stock Wi-Fi settings · brightness · navi vol · voice memo) |
| **Swipe up from bottom** (Home / Nav Bar) | Open **❄️ Climate & Seat Popup** (temp · fan · `AUTO/A/C/SYNC` · `FRONT/REAR` · ventilated/heated seats · heated wheel) |
| **Long-press App Tile (1s)** | **Tile Edit Mode** (drag reorder · hide · show hidden tiles) |
| **Star (`☆`) physical button** | Short press: `ccNC Home Theme` / Long press: `Stock 5W Home` *(enabled by default)* |
| **`MEDIA` physical button** | Short press: `ccNC Media Hub` / Long press: `Stock 5W Media` *(enabled by default)* |
| **`SETUP` physical button** | Opens ccNC Settings Home / Stock 5W Settings |
| **Stock Nav Bottom Bar `≡`** | Opens stock map menu (Route · Nearby · Save · Share Location · Traffic · Display Off) |
| **Save Diagnostic Logs to USB** | Plug in USB → `Settings › ccNC Theme Settings › Advanced › Save Diagnostic Logs to USB` |

---

## 🎨 Theme Gallery

Under `Screen Layout › Theme Settings`, switch freely between **Default ccNC Dark/Day · Stock 5W Blue · Digital Photo Frame** and **4 custom illustrated themes (Day & Night)**.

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

Switch instantaneously between **한국어 · English · Español** under `Screen Layout › Theme Settings › Language` — updating Home, the navigation bottom bar, media sheet, split panel, and climate sheet together.

| English | Español |
| :---: | :---: |
| ![English Home](demo/home_en.png) | ![Español Home](demo/home_es.png) |

---

## 📜 Credits & Licenses

- **HMG Split-Screen Widget Module (`1.0.69` · Optional Add-on)**
  - Original Author: **`blackr` (`neev-c5g`)**
  - Upstream Projects:
    - [New Generation Theme for 5W (`https://github.com/neev-c5g/new-gen-theme-for-5w`)](https://github.com/neev-c5g/new-gen-theme-for-5w)
    - [Custom Split Widgets for 5W (`https://github.com/neev-c5g/custom-split-widgets-5w`)](https://github.com/neev-c5g/custom-split-widgets-5w)
  - `tools/k8_split/` and the optional split widget package are modified and distributed free of charge under the upstream **non-commercial derivative & attribution** terms for compatibility with this Gen5W ccNC Home Theme.
  - HMG Hooking Runtime: [HMG-API (`https://github.com/Open-HMG/HMG-API`)](https://github.com/Open-HMG/HMG-API)
- **Offline 2D Home Map Data (`k8map2d.pack`)**
  - Roads, buildings & place names: **© OpenStreetMap contributors** ([openstreetmap.org/copyright](https://www.openstreetmap.org/copyright)), licensed under [Open Database License (ODbL) 1.0](https://opendatacommons.org/licenses/odbl/1-0/)
  - Coastlines (water polygons): OSM water polygons ([osmdata.openstreetmap.de](https://osmdata.openstreetmap.de))
  - Korea POI enhancement: Public Data Portal — Small Enterprise & Market Service Commercial District Data (unrestricted public use)

---

## 🛠 Build Instructions & Notes

```bash
python build.py --sdk "<Android_SDK_Path>" --jdk "<JDK_Path>" --output "build/k8home-1.0.141.apk"
python tools/build_nemesis.py --home-apk "build/k8home-1.0.141.apk" --jdk "<JDK_Path>" --out "deliverables/검수전"
```

- **Known Notes**: After an update install, the first Home button press may ask "Select a Home app" — choose `88_ccNC_Theme → Always`. Because `CustomSplit-k8` (`1.0.5-k8`) uses a different signature from the original `kr.blackr.customsplit`, uninstall the original app first if previously installed.
- **Disclaimer**: This is an independent community NEMESIS module running on top of the stock vehicle system. Install and use at your own risk; uninstalling from NEMESIS Manager cleanly restores the stock launcher.

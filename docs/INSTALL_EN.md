[한국어](한방설치.md) · [English](INSTALL_EN.md) · [Español](INSTALL_ES.md)

# 🚗 Gen5W ccNC Home Theme — One-Shot USB Install Guide

> Install the **Home Theme + Optional HMG Split Widgets + Korea Offline 2D Home Map** from **a single USB drive**.
> Screenshots below were captured on an Android 4.4 head-unit emulator; your in-car screen looks identical.

**What you need**: 1 USB drive (400MB+ free, formatted **FAT32**), Windows PC

---

## Option A. One-Click USB Maker (Easiest 👍)

1. Download **`Make-K8-USB.bat`** from the [Latest Official Release (Releases · Latest)](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/latest).
2. Plug your FAT32 USB drive into your Windows PC.
3. **Double-click `Make-K8-USB.bat`** → type **`Y`** when prompted → wait until it finishes (automatically downloads ~169MB and sets up the USB).

> [!TIP]
> If Windows SmartScreen ("Windows protected your PC") appears, click **More info → Run anyway**.  
> If `Gen5W-ccNC-AllInOne-...zip` is already in the same folder, it skips downloading and uses the local file.  
> Any existing `NEMESIS.data` on your USB is automatically backed up as `NEMESIS.data.bak-date`.

## Option B. Extract Manually

1. Download **`Gen5W-ccNC-AllInOne-NEMESIS-<version>-USB.zip`** from the latest release. *(For overseas vehicles that don't need the Korea 2D map pack, you can also use the smaller `Gen5W-ccNC-Home-NEMESIS-<version>-USB.zip`.)*
2. Extract directly to the **root of your USB drive** (not inside a subfolder). When you open the USB, it should look like this:

![USB Root Structure](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.124/guide-01-usb.png)

> [!IMPORTANT]
> The USB drive must be formatted as **FAT32** so the head unit can read it (right-click USB in Explorer → Properties → File system).

---

## Installing in the Vehicle

**② Shift into P (Park), plug in the USB, and open NEMESIS → `Package Store`**

![Package Store](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.124/guide-02-package-store.png)

**③ Tap `USB` at the top — two items appear. Install them in order from top to bottom:**

![USB Package List](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.124/guide-03-usb-list.png)

| Item Name | What is it? | Install? |
| --- | --- | --- |
| `88_ccNC_Theme` | Core ccNC Home Theme | **Required** |
| (automatic) HMG split widgets | On cars that already have HMG-API 1.0.2+, installed together with the theme (1.0.155+) | Nothing to do |

**④ Turn the vehicle ignition completely OFF and back ON** *(wait until full boot completes)*

> If the home screen doesn't switch automatically: NEMESIS → My Packages → `88_ccNC_Theme` → **Launch**

**⑤ *(Korea 2D Home Map only — optional)* Open Settings → `ccNC Theme Settings`**

![Settings](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.124/guide-04-settings.png)

**⑥ Tap `Home Card` → ⑦ Enable `Draw 2D Home Map` once**

![Enable 2D Home Map](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.124/guide-05-map-toggle.png)

> **Home map storage in 1.0.141**
>
> If you used the Korea 2D map on 1.0.140 or earlier, update with the **All-in-One USB** once. Keep it plugged in until the map setting shows **공용 저장 완료** (saved to shared storage). You can then use theme-only updates.
>
> Removing `88_ccNC_Theme` in NEMESIS also removes the shared home map. Removing only the APK leaves the map in place. The factory navigation map and USB original are unaffected.

> [!WARNING]
> On the first toggle, the map pack is copied from USB into head-unit storage (**1–2 minutes**). **Do not unplug the USB until the copy completes.**  
> Once finished, you can unplug the USB and the 2D map stays available offline. *(Outside South Korea, leave this off to use the stock live map widget.)*

**Done! 🎉 Your ccNC Home Screen is ready**

![Done](https://github.com/dlatnqls0815-spec/gen5w-ccnc-home-theme/releases/download/v1.0.124/guide-06-done.png)

---

## Troubleshooting

- **Nothing shows up under the `USB` tab** → Make sure `NEMESIS.data` is directly in the USB root and the drive is formatted **FAT32**.
- **I have HMG-API, what else do I do?** → Nothing. Installing the theme also installs the split widgets, maps this car for HMG-API and checks the map (1–2 minutes the first time; keep the ignition on), then restart. If you installed HMG-API later, install the theme once more.
- **2D map says data missing** → Verify `K8Home\map2d\k8map2d.pack` exists on the USB and retry with the USB plugged in.
- **Need to report an issue** → Plug in a USB → `Settings › ccNC Theme Settings › Advanced › Save Diagnostic Logs to USB` and share the `K8-ccNC-log-…txt` file.

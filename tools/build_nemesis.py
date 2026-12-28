#!/usr/bin/env python3
"""Build Gen5W packages for NEMESIS Manager."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "private" / "nemesis"
PACKAGE_ID = "k8home.shortcuts"
PACKAGE_VERSION = "0.4.13"
HOME_PACKAGE_ID = "k8home.install"
HOME_APP_ID = "io.github.k8home"
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
ATTR_VERSION_CODE = 0x0101021B
ATTR_VERSION_NAME = 0x0101021C


def read_manifest_version(manifest_path=None):
    """AndroidManifest.xml에서 (versionName, versionCode)를 읽는다."""
    path = Path(manifest_path) if manifest_path is not None else (ROOT / "AndroidManifest.xml")
    root = ET.parse(path).getroot()
    version_name = (root.attrib.get(ANDROID_NS + "versionName") or "").strip()
    version_code_raw = (root.attrib.get(ANDROID_NS + "versionCode") or "").strip()
    if not version_name or not version_code_raw:
        raise ValueError(f"{path}: android:versionName 또는 android:versionCode가 없습니다")
    return version_name, int(version_code_raw, 0)


def _decode_axml_strings(buf, start, header_size, chunk_size):
    string_count, _style_count, flags, strings_start, _styles_start = struct.unpack_from("<5I", buf, start + 8)
    is_utf8 = bool(flags & 0x100)
    offsets_pos = start + header_size
    data_base = start + strings_start
    strings = []
    for i in range(string_count):
        rel = struct.unpack_from("<I", buf, offsets_pos + i * 4)[0]
        pos = data_base + rel
        if is_utf8:
            # UTF-16 code unit count (1 or 2 bytes), then UTF-8 byte length (1 or 2 bytes).
            c = buf[pos]
            pos += 2 if (c & 0x80) else 1
            b = buf[pos]
            if b & 0x80:
                byte_len = ((b & 0x7F) << 8) | buf[pos + 1]
                pos += 2
            else:
                byte_len = b
                pos += 1
            strings.append(buf[pos:pos + byte_len].decode("utf-8", "replace"))
        else:
            u = struct.unpack_from("<H", buf, pos)[0]
            if u & 0x8000:
                char_len = ((u & 0x7FFF) << 16) | struct.unpack_from("<H", buf, pos + 2)[0]
                pos += 4
            else:
                char_len = u
                pos += 2
            strings.append(buf[pos:pos + char_len * 2].decode("utf-16-le", "replace"))
    return strings


def read_apk_version(apk_path):
    """서명된 APK 안의 이진 AndroidManifest.xml에서 (versionName, versionCode, package)를 읽는다."""
    with zipfile.ZipFile(apk_path) as apk:
        buf = apk.read("AndroidManifest.xml")
    if len(buf) < 8:
        raise ValueError(f"{apk_path}: AndroidManifest.xml이 너무 짧습니다")
    res_type, header_size, total_size = struct.unpack_from("<HHI", buf, 0)
    if res_type != 0x0003:
        raise ValueError(f"{apk_path}: 이진 AndroidManifest.xml 형식이 아닙니다 (type=0x{res_type:04x})")
    limit = min(len(buf), total_size)
    pos = header_size
    strings = []
    res_map = []
    version_name = None
    version_code = None
    package_name = None
    while pos + 8 <= limit:
        ctype, chdr, csize = struct.unpack_from("<HHI", buf, pos)
        if csize < 8 or pos + csize > limit:
            break
        if ctype == 0x0001:  # RES_STRING_POOL_TYPE
            strings = _decode_axml_strings(buf, pos, chdr, csize)
        elif ctype == 0x0180:  # RES_XML_RESOURCE_MAP_TYPE
            count = (csize - chdr) // 4
            res_map = list(struct.unpack_from(f"<{count}I", buf, pos + chdr))
        elif ctype == 0x0102:  # RES_XML_START_ELEMENT_TYPE
            ext = pos + chdr
            _ns, elem_name, attr_start, attr_size, attr_count = struct.unpack_from("<iiHHH", buf, ext)
            tag = strings[elem_name] if 0 <= elem_name < len(strings) else ""
            if tag == "manifest":
                attr_pos = ext + attr_start
                for i in range(attr_count):
                    aoff = attr_pos + i * attr_size
                    _ans, aname, araw, _vsize, _vres0, vtype, vdata = struct.unpack_from("<iiiHBBI", buf, aoff)
                    rid = res_map[aname] if 0 <= aname < len(res_map) else 0
                    key = strings[aname] if 0 <= aname < len(strings) else ""
                    if rid == ATTR_VERSION_NAME or key == "versionName":
                        if vtype == 0x03 and 0 <= vdata < len(strings):
                            version_name = strings[vdata]
                        elif 0 <= araw < len(strings):
                            version_name = strings[araw]
                    elif rid == ATTR_VERSION_CODE or key == "versionCode":
                        if vtype in (0x10, 0x11):
                            version_code = int(vdata)
                        elif 0 <= araw < len(strings):
                            version_code = int(strings[araw], 0)
                    elif key == "package":
                        if vtype == 0x03 and 0 <= vdata < len(strings):
                            package_name = strings[vdata]
                        elif 0 <= araw < len(strings):
                            package_name = strings[araw]
                break
        pos += csize
    if not version_name or version_code is None:
        raise ValueError(f"{apk_path}: APK AndroidManifest.xml에서 versionName/versionCode를 읽지 못했습니다")
    return version_name, version_code, package_name


HOME_PACKAGE_VERSION, HOME_VERSION_CODE = read_manifest_version()
ZIP_TIME = (2026, 11, 21, 0, 0, 0)
# 곡 넘김 도우미(NEMESIS 서비스, root 로 떠서 uid system·gid log 로 내려감). 일반 앱은 핸들 키(166/167/91)를 순정 모드 관리자에 넣을 수 없어
# 도우미가 대신 보낸다. K8 Now Playing 의 k8np.keys 와 같은 코드(2026-11-16 이 차에서 확인).
HELPER_SRC = ROOT / "helper" / "src"
HELPER_MAIN = b"Lio/github/k8home/helper/KeyHelper;"
HELPER_LAUNCH = b"Lio/github/k8home/helper/HelperLaunch;"
NEMESIS_DIR = ROOT / "nemesis"
DEFAULT_ANDROID_JAR = ROOT.parent / "k8-ambient-sync" / ".tools" / "android19" / "android-4.4.2" / "android.jar"
DEFAULT_D8 = Path.home() / ".local/share/android-sdk/build-tools/35.0.1/lib/d8.jar"

# Launcher components observed on the K8 head unit.
SHORTCUTS = (
    ("map", "Navigation", "com.mnsoft.navi/.NaviApp"),
    ("media", "Media", "com.hkmc.av.app.mediagate/.MediaGateActivity"),
    ("phone", "Bluetooth Phone", "com.hkmc.bluetooth/com.android.contacts.DialtactsActivity"),
    ("radio", "Radio", "com.hkmc.av.app.radioge/.RadioMainActivity"),
    ("bt-audio", "Bluetooth Audio", "com.daudio.av.app.btaudio.ui/.BtMusicMainActivity"),
    ("usb-audio", "USB Music", "com.daudio.av.app.usbmusic/.ui.MusicActivity"),
    ("nature", "Sounds of Nature", "com.hkmc.av.app.naturesound/.ui.NatureSoundActivity"),
    ("projection", "Phone Projection", "com.daudio.app.phoneprojection/.settings.ui.DeviceConnectionSettings"),
    ("settings", "Settings", "com.android.settings/.Settings"),
    ("vehicle", "Vehicle Settings", "com.android.vehiclesettings/.VehicleSetting"),
    ("profile", "Driver Profile", "com.hkmc.system.app.userprofile/.UserProfileMainActivity"),
)


def descriptor(package_id, label):
    return "\n".join([
        "[nemesis]",
        "version=1.1",
        f"id={package_id}",
        f"name=Gen5W {label}",
        "type=application",
        f"package-version={PACKAGE_VERSION}",
        f'short-desc="Open stock {label} on Gen5W"',
        f'detailed-desc="Opens the stock {label} screen from NEMESIS Manager."',
        "os=any",
        "models=any",
        "",
        "[app.0]",
        "kind=sh",
        "path=bin/open.sh",
        "uid=system",
        "",
    ])


def launch(component):
    return (
        "exec /system/bin/am start -a android.intent.action.MAIN "
        f"-c android.intent.category.LAUNCHER -n '{component}'\n"
    )


def script(key, component):
    lines = ["#!/system/bin/sh\n"]
    if key == "usb-audio":
        lines.extend([
            "while read -r device mountpoint options; do\n",
            '  case "$mountpoint" in\n',
            "    /storage/usb[0-2]|/mnt/media_rw/usb[0-2])\n",
            "      " + launch(component),
            "      ;;\n",
            "  esac\n",
            "done < /proc/mounts\n",
            'echo "USB media is not mounted. Opening Media."\n',
        ])
        component = "com.hkmc.av.app.mediagate/.MediaGateActivity"
    lines.append(launch(component))
    return "".join(lines)


def entry(name, mode=0o644, compress=zipfile.ZIP_DEFLATED):
    info = zipfile.ZipInfo(name, ZIP_TIME)
    info.create_system = 3
    info.compress_type = compress
    info.external_attr = mode << 16
    return info


def package_bytes(package_id, key, label, component):
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w", allowZip64=False) as archive:
        archive.writestr(entry("NEMESIS.data"), descriptor(package_id, label))
        archive.writestr(entry("bin/open.sh", 0o755), script(key, component))
    return buffer.getvalue()


def shell_script(path):
    text = path.read_bytes().decode("utf-8")
    if not text.startswith("#!/system/bin/sh\n") or "\r" in text:
        raise ValueError(f"{path}: must be an LF-only /system/bin/sh script")
    return text


def compile_helper(jdk, d8_jar, android_jar):
    """helper/src → API 19 DEX (javac 8 → D8 --min-api 19)."""
    suffix = ".exe" if os.name == "nt" else ""
    javac = str(Path(jdk) / "bin" / ("javac" + suffix))
    java = str(Path(jdk) / "bin" / ("java" + suffix))
    sources = sorted(str(p) for p in HELPER_SRC.rglob("*.java"))
    with tempfile.TemporaryDirectory(prefix="k8home-keys-") as stage:
        stage = Path(stage)
        classes, dex_dir = stage / "classes", stage / "dex"
        classes.mkdir()
        dex_dir.mkdir()
        jar = stage / "android.jar"
        shutil.copyfile(android_jar, jar)
        subprocess.run([javac, "-encoding", "UTF-8", "-source", "8", "-target", "8", "-Xlint:-options",
                        "-bootclasspath", str(jar), "-d", str(classes)] + sources, check=True)
        class_files = sorted(str(p) for p in classes.rglob("*.class"))
        subprocess.run([java, "-cp", str(d8_jar), "com.android.tools.r8.D8", "--min-api", "19",
                        "--lib", str(jar), "--output", str(dex_dir)] + class_files, check=True)
        data = (dex_dir / "classes.dex").read_bytes()
    if not data.startswith(b"dex\n035\x00") or HELPER_MAIN not in data:
        raise SystemExit("unexpected helper DEX output")
    # 부팅 뒤에도 순정 내비 ExSL 로그를 읽으려면 root 로 떠서 gid log 로 내려가야 한다(2026-12-04). 빠지면 묶지 않는다.
    keys_sh = (NEMESIS_DIR / "svc" / "keys.sh").read_text(encoding="utf-8")
    if HELPER_LAUNCH not in data or "K8_HELPER_DATA" not in keys_sh:
        raise SystemExit("helper must start as root and drop to uid system + gid log (HelperLaunch / keys.sh)")
    return data


def numeric_version(text):
    """NEMESIS 는 package-version 에 점으로 이은 숫자만 받는다(차에서 "0.5.0-test27" 거부, 2026-11-23).
    0.5.0-test27 → 0.5.0.27 처럼 숫자만 남긴다."""
    parts = re.findall(r"\d+", text)
    return ".".join(parts) if parts else "0"


def read_split(path):
    """분할 모듈(서명된 HMG-API 모듈 zip)을 확인하고 (바이트, 버전)을 돌려준다. 한 바이트도 바꾸지 않고 싣는다."""
    raw = Path(path).read_bytes()
    with zipfile.ZipFile(io.BytesIO(raw)) as mod:
        if mod.testzip():
            raise ValueError(f"{path}: 깨진 분할 모듈")
        meta = json.loads(mod.read("mod.json"))
        names = mod.namelist()
    if meta.get("id") != "custom-split-main" or not str(meta.get("name", "")).startswith("K8 ccNC "):
        raise ValueError(f"{path}: K8 분할 모듈이 아닙니다: {meta.get('id')}")
    if not any(n.endswith("/signature") for n in names):
        raise ValueError(f"{path}: 서명되지 않은 분할 모듈")
    return raw, meta["version"]


def check_no_drive_profile(archive, label):
    """전송 열쇠가 든 진단용 APK 가 공개 묶음에 섞이지 않게 막는다(안에 든 zip·apk 까지 본다)."""
    raw = archive if isinstance(archive, bytes) else Path(archive).read_bytes()
    with zipfile.ZipFile(io.BytesIO(raw)) as z:
        for name in z.namelist():
            if "drive-reports" in name.lower():
                raise SystemExit(f"빌드를 멈춘다: {label} 안에 진단 전송 설정({name})이 들어 있다. 일반 APK 로 다시 묶을 것")
            if name.lower().endswith((".apk", ".zip")):
                check_no_drive_profile(z.read(name), f"{label} > {name}")


def check_private_owner(apk, out):
    """내 차 전용 묶음(--private-owner): 소유자용 진단 APK 만, 커밋되지 않는 private/drive-reports 안에만 만든다."""
    if (ROOT / "private/drive-reports").resolve() not in (Path(out) / "x").resolve().parents:
        raise SystemExit("빌드를 멈춘다: --private-owner 결과는 private/drive-reports 안에만 만들 수 있다")
    with zipfile.ZipFile(apk) as z:
        config = json.loads(z.read("assets/drive-reports.json")) if "assets/drive-reports.json" in z.namelist() else {}
    if config.get("role") != "owner" or "LOCALTEST" in config.get("url", ""):
        raise SystemExit("빌드를 멈춘다: --private-owner 는 실제 주소가 든 소유자용 APK 만 받는다")


def build_home(out, apk, helper_dex, version=None, split=None, private_owner=False):
    if private_owner:
        check_private_owner(apk, out)
    else:
        check_no_drive_profile(apk, Path(apk).name)
    apk_version, apk_code, apk_pkg = read_apk_version(apk)
    if apk_pkg and apk_pkg != HOME_APP_ID:
        raise ValueError(f"{apk}: 예상 패키지({HOME_APP_ID})가 아닙니다: {apk_pkg}")
    package_version = version or apk_version
    manifest_version, _ = read_manifest_version()
    if version is None and apk_version != manifest_version:
        sys.stderr.write(
            f"주의: APK 버전({apk_version}, code={apk_code})이 현재 AndroidManifest.xml({manifest_version})과 다릅니다. "
            f"APK 실제 버전({apk_version})으로 묶습니다.\n"
        )
    apk_path = "app/k8-home.apk"
    package_name = f"{HOME_PACKAGE_ID}-{package_version}.zip"
    usb_path = f"packages/{package_name}"
    package_descriptor = "\n".join([
        "[nemesis]",
        "version=1.1",
        f"id={HOME_PACKAGE_ID}",
        "name=88_ccNC_Theme",
        "type=application,service",
        f"package-version={numeric_version(package_version)}",
        "short-desc=Gen5W ccNC home with stock navigation",
    ] + (['detailed-desc="ccNC 홈 테마. HMG-API가 있는 차는 분할 위젯 설치와 HMG 지도 확인까지 함께 합니다."'] if split else []) + [
        "os=any",
        "models=any",
        "postinstall=scripts/postinstall.sh",
        "preuninstall=scripts/preuninstall.sh",
        "",
        "[app.0]",
        "kind=apk",
        f"path={apk_path}",
        f"package={HOME_APP_ID}",
        f"component={HOME_APP_ID}/com.android.launcher3.view.Launcher",
        "",
        "[service.0]",
        "name=keys",
        "kind=sh",
        "path=svc/keys.sh",
        # root 로 띄우고 도우미가 곧바로 uid system·gid log 로 내려간다(HelperLaunch). uid=system 으로 띄우면 부팅 뒤
        # 도우미가 순정 내비(u0_a19)의 ExSL 로그를 못 읽어 경로 선택·좌표 찍기가 안 나왔다(2026-12-04 원인 확정).
        "uid=root",
        "mode=restart",
        "",
    ])
    if "path=svc/keys.sh\nuid=root\n" not in package_descriptor:
        raise SystemExit("keys service must be uid=root (HelperLaunch drops to uid system + gid log)")
    package = io.BytesIO()
    with zipfile.ZipFile(package, "w", allowZip64=False) as archive:
        archive.writestr(entry("NEMESIS.data"), package_descriptor)
        archive.writestr(entry(apk_path, compress=zipfile.ZIP_STORED), apk.read_bytes())
        archive.writestr(entry("svc/keys.sh", 0o755), shell_script(NEMESIS_DIR / "svc" / "keys.sh"))
        archive.writestr(entry("scripts/postinstall.sh", 0o755),
                         shell_script(NEMESIS_DIR / "scripts" / "postinstall.sh"))
        archive.writestr(entry("scripts/preuninstall.sh", 0o755),
                         shell_script(NEMESIS_DIR / "scripts" / "preuninstall.sh"))
        archive.writestr(entry("bin/k8home-keys.dex"), helper_dex)
        if split:  # 1.0.155: HMG-API 가 있는 차는 테마만 설치해도 분할 위젯까지 들어간다(hmg_split.sh)
            raw, split_version = split
            archive.writestr(entry("scripts/hmg_split.sh", 0o755),
                             shell_script(NEMESIS_DIR / "scripts" / "hmg_split.sh"))
            archive.writestr(entry("hmg/split.zip", compress=zipfile.ZIP_STORED), raw)
            archive.writestr(entry("hmg/version"), split_version + "\n")
    usb_descriptor = "\n".join([
        "[nemesis]",
        "version=1.1",
        "type=list",
        "",
        "[package.0]",
        f"path={usb_path}",
        "name=88_ccNC_Theme",
        "short-desc=Gen5W ccNC home with stock navigation",
        "published=2026-11-21",
        "",
    ])
    usb = out / f"Gen5W-ccNC-Home-NEMESIS-{package_version}-USB.zip"
    with zipfile.ZipFile(usb, "w", allowZip64=False) as archive:
        archive.writestr(entry("NEMESIS.data"), usb_descriptor)
        archive.writestr(entry(usb_path, compress=zipfile.ZIP_STORED), package.getvalue())
    return usb


def build_shortcuts(out):
    rows = ["[nemesis]", "version=1.1", "type=list", ""]
    usb = out / f"Gen5W-NEMESIS-Shortcuts-{PACKAGE_VERSION}-USB.zip"
    with zipfile.ZipFile(usb, "w", allowZip64=False) as archive:
        for index, (key, label, component) in enumerate(SHORTCUTS):
            package_id = PACKAGE_ID if key == "map" else f"{PACKAGE_ID}.{key}"
            package = package_bytes(package_id, key, label, component)
            package_name = f"{package_id}-{PACKAGE_VERSION}.zip"
            (out / package_name).write_bytes(package)
            usb_path = f"packages/{package_name}"
            archive.writestr(entry(usb_path, compress=zipfile.ZIP_STORED), package)
            rows.extend([
                f"[package.{index}]",
                f"path={usb_path}",
                f"name=Gen5W {label}",
                f"short-desc=Open stock {label} on Gen5W",
                "published=2026-11-21",
                "",
            ])
        archive.writestr(entry("NEMESIS.data"), "\n".join(rows))
    return usb


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, default=OUT)
    parser.add_argument("--home-apk", type=Path, help="Signed K8 Home APK to package instead of shortcuts")
    parser.add_argument("--split", type=Path, help="서명된 분할 모듈 zip (HMG-API 차에서 테마와 함께 설치)")
    parser.add_argument("--private-owner", action="store_true", help="내 차 전용 진단 묶음. private/drive-reports 안에만 만들고 절대 나누지 않는다")
    parser.add_argument("--jdk", default=os.environ.get("JAVA_HOME"), help="JDK for the key helper DEX")
    parser.add_argument("--d8", type=Path, default=DEFAULT_D8)
    parser.add_argument("--android-jar", type=Path, default=DEFAULT_ANDROID_JAR)
    args = parser.parse_args()
    # 차량 WebView(Chrome 30) 호환 검사. 걸린 것이 있으면 APK 를 만들지 않는다.
    for check in ("legacy_clamp.py", "c30_check.py"):
        script = Path(__file__).resolve().parent / check
        # test81: 분할화면 우리 칸(split_panel.html)도 차 WebView 에서 돈다.
        targets = [str(ROOT / "assets" / name) for name in ("index.html", "navbar.html", "split_panel.html")]
        cmd = [sys.executable, str(script)] + targets
        if check == "legacy_clamp.py":
            cmd += ["--check"]
        env = dict(os.environ, PYTHONIOENCODING="utf-8")  # 검사 출력이 한글이다(Windows 기본 코드페이지로는 못 읽는다)
        result = subprocess.run(cmd, cwd=str(ROOT), capture_output=True, env=env)
        out = result.stdout.decode("utf-8", "replace")
        err = result.stderr.decode("utf-8", "replace")
        sys.stdout.buffer.write(out.encode("utf-8")) if hasattr(sys.stdout, "buffer") else sys.stdout.write(out)
        sys.stdout.flush()
        sys.stderr.write(err)
        if result.returncode != 0:
            sys.stderr.write("빌드를 멈춘다: %s 검사 실패\n" % check)
            sys.exit(1)
    # 1.0.126: 8인치(16:9) 글자·아이콘 자동 규칙(tools/ar169_scale.py)이 index.html CSS 와 맞는지. 다르면 도구를 다시 돌릴 것.
    scale = subprocess.run([sys.executable, str(Path(__file__).resolve().parent / "ar169_scale.py"), "--check"],
                           cwd=str(ROOT), capture_output=True, env=dict(os.environ, PYTHONIOENCODING="utf-8"))
    sys.stdout.write(scale.stdout.decode("utf-8", "replace"))
    if scale.returncode != 0:
        sys.stderr.write("빌드를 멈춘다: 8인치 자동 규칙이 오래됐다 → python tools/ar169_scale.py\n")
        sys.exit(1)
    # 상단바·하단바 비율 지킴이(tools/bar_guard.cjs). 기준값(tools/bar_baseline.json)과 1px 넘게 다르면 멈춘다.
    # 일부러 바꿨으면 사용자 확인 뒤 `node tools/bar_guard.cjs --update`. Edge·playwright-core 가 없는 PC 만
    # K8_SKIP_BAR_GUARD=1 로 건너뛸 수 있다(이때는 크게 경고한다).
    if os.environ.get("K8_SKIP_BAR_GUARD") == "1":
        sys.stderr.write("경고: 상단바·하단바 비율 검사를 건너뛰었다(K8_SKIP_BAR_GUARD=1). 이 묶음은 검수 전에 다시 검사해야 한다.\n")
    else:
        guard = subprocess.run(["node", str(Path(__file__).resolve().parent / "bar_guard.cjs")], cwd=str(ROOT),
                               capture_output=True)
        out = guard.stdout.decode("utf-8", "replace") + guard.stderr.decode("utf-8", "replace")
        sys.stdout.buffer.write(out.encode("utf-8")) if hasattr(sys.stdout, "buffer") else sys.stdout.write(out)
        sys.stdout.flush()
        if guard.returncode != 0:
            sys.stderr.write("빌드를 멈춘다: 상단바·하단바 비율이 기준값과 다르다(bar_guard)\n")
            sys.exit(1)
    if args.home_apk:
        if not args.home_apk.is_file() or not zipfile.is_zipfile(args.home_apk):
            parser.error("--home-apk must point to a signed K8 Home APK")
        with zipfile.ZipFile(args.home_apk) as apk:
            required = {
                "AndroidManifest.xml", "classes.dex", "assets/index.html", "assets/navbar.html",
                "assets/route_panel.html", "assets/corners.html", "assets/split_panel.html",
            }
            if not required.issubset(apk.namelist()) or apk.testzip() is not None:
                parser.error("--home-apk is missing K8 Home contents or is corrupted")
    args.out.mkdir(parents=True, exist_ok=True)
    if args.home_apk:
        if not args.jdk:
            parser.error("--jdk (or JAVA_HOME) is needed to build the key helper")
        apk_version, apk_code, _ = read_apk_version(args.home_apk)
        usb = build_home(args.out, args.home_apk, compile_helper(args.jdk, args.d8, args.android_jar),
                         split=read_split(args.split) if args.split else None, private_owner=args.private_owner)
        print(f"version={apk_version} (code={apk_code})")
    else:
        usb = build_shortcuts(args.out)
    print(f"usb={usb}")
    print(f"sha256={hashlib.sha256(usb.read_bytes()).hexdigest()}")


if __name__ == "__main__":
    main()

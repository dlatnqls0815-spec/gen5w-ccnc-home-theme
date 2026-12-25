#!/usr/bin/env python3
"""Unit tests for automatic version reading in build.py and tools/build_nemesis.py."""
import io
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
sys.path.insert(0, str(ROOT / "tools"))

import build as apk_build
import build_nemesis as bn


def aapt_path():
    candidates = [
        Path.home() / ".local/share/android-sdk/build-tools/35.0.1/aapt.exe",
        Path("C:/Users/dlatn/.local/share/android-sdk/build-tools/35.0.1/aapt.exe"),
    ]
    for p in candidates:
        if p.is_file():
            return p
    return None


def test_manifest_sync():
    m_ver, m_code = bn.read_manifest_version()
    b_ver, b_code = apk_build.read_manifest_version()
    assert (m_ver, m_code) == (b_ver, b_code)
    assert bn.HOME_PACKAGE_VERSION == m_ver
    assert bn.HOME_VERSION_CODE == m_code
    assert re.match(r"^\d+\.\d+\.\d+", m_ver), m_ver
    assert m_code >= 300, m_code
    print(f"[OK] manifest sync: versionName={m_ver}, versionCode={m_code} (0x{m_code:x})")


def test_apk_axml_and_non_overwrite():
    sample_dir = ROOT / "deliverables" / "검수전"
    candidates = [
        sample_dir / "k8home-1.0.118.apk",
        sample_dir / "k8home-1.0.121.apk",
        sample_dir / "k8home-0.5.0-test100.apk",
    ]
    existing = [p for p in candidates if p.is_file()]
    if not existing:   # 새 작업 폴더에는 옛 견본이 없다 → 있는 정식 APK 중 최신 3개로 본다
        existing = sorted((p for p in sample_dir.glob("k8home-[0-9]*.apk")), key=lambda p: p.stat().st_mtime)[-3:]
    assert existing, f"No sample APKs found in {sample_dir}"
    aapt = aapt_path()

    fake_dex = b"dex\n035\x00" + b"\x00" * 64
    with tempfile.TemporaryDirectory(prefix="k8-ver-test-") as tmp:
        out = Path(tmp)
        created = {}
        for apk in existing:
            ver, code, pkg = bn.read_apk_version(apk)
            assert pkg == bn.HOME_APP_ID, (apk, pkg)
            expected_from_name = apk.stem.removeprefix("k8home-")
            assert ver == expected_from_name, f"{apk}: parsed {ver} != {expected_from_name}"
            if aapt:
                # aapt.exe on Windows rejects non-ASCII paths, so copy to ASCII temp file for cross-check.
                tmp_apk = out / "check.apk"
                tmp_apk.write_bytes(apk.read_bytes())
                badging = subprocess.check_output([str(aapt), "dump", "badging", str(tmp_apk)]).decode("utf-8", "replace")
                tmp_apk.unlink()
                m_name = re.search(r"versionName='([^']+)'", badging)
                m_code = re.search(r"versionCode='(\d+)'", badging)
                assert m_name and m_name.group(1) == ver, (apk, ver, badging[:200])
                assert m_code and int(m_code.group(1)) == code, (apk, code, badging[:200])
            usb = bn.build_home(out, apk, fake_dex)
            assert usb.name == f"Gen5W-ccNC-Home-NEMESIS-{ver}-USB.zip", usb
            with zipfile.ZipFile(usb) as uz:
                inner_name = f"packages/k8home.install-{ver}.zip"
                assert inner_name in uz.namelist(), uz.namelist()
                usb_meta = uz.read("NEMESIS.data").decode("utf-8")
                assert f"path={inner_name}\n" in usb_meta
                with zipfile.ZipFile(io.BytesIO(uz.read(inner_name))) as pz:
                    pkg_meta = pz.read("NEMESIS.data").decode("utf-8")
                    assert f"package-version={bn.numeric_version(ver)}\n" in pkg_meta
                    assert pz.read("app/k8-home.apk") == apk.read_bytes()
            created[ver] = (usb, usb.read_bytes())
            print(f"[OK] APK -> USB: {apk.name} => {usb.name} (code={code}, pkg-ver={bn.numeric_version(ver)})")

        # Verify building a newer/different APK never overwrote earlier USB zips in the same directory.
        for ver, (usb, raw) in created.items():
            assert usb.read_bytes() == raw, f"{usb} was overwritten!"
        print(f"[OK] non-overwrite verified across {len(created)} distinct APK versions")


def test_pack_imports():
    code = (
        "import sys; sys.path.insert(0, r'" + str(ROOT / "tools" / "k8_split") + "'); "
        "import pack; "
        "print(pack.HOME_PACKAGE_VERSION, pack.HOME_VERSION_CODE, pack.HOME)"
    )
    out = subprocess.check_output([sys.executable, "-c", code], cwd=str(ROOT)).decode("utf-8").strip()
    parts = out.split()
    assert parts[0] == bn.HOME_PACKAGE_VERSION, parts
    assert int(parts[1]) == bn.HOME_VERSION_CODE, parts
    assert parts[2] == f"Gen5W-ccNC-Home-NEMESIS-{bn.HOME_PACKAGE_VERSION}-USB.zip", parts
    print(f"[OK] k8_split/pack.py synced: {parts[2]} (code=0x{int(parts[1]):x})")


def main():
    test_manifest_sync()
    test_apk_axml_and_non_overwrite()
    test_pack_imports()
    print("BUILD_VERSION_AUTO_OK")


if __name__ == "__main__":
    main()

#!/usr/bin/env python3
"""Build the K8 Net Keep NEMESIS package (Wi-Fi + wireless adb right after boot)."""
import argparse
import io
from pathlib import Path
import zipfile

HERE = Path(__file__).resolve().parent
PACKAGE_ID = "k8net.keep"
VERSION = "0.1.1"
ZIP_TIME = (2026, 12, 13, 0, 0, 0)


def entry(name, mode=0o644, compress=zipfile.ZIP_DEFLATED):
    info = zipfile.ZipInfo(name, ZIP_TIME)
    info.create_system = 3
    info.compress_type = compress
    info.external_attr = mode << 16
    return info


def shell_script(path):
    text = path.read_bytes().decode("utf-8")
    if not text.startswith("#!/system/bin/sh\n") or "\r" in text:
        raise SystemExit(f"{path}: must be an LF-only /system/bin/sh script")
    if "persist.service.adb.tcp.enable" in text.replace("Never touches persist.service.adb.tcp.enable", ""):
        raise SystemExit(f"{path}: must not touch persist.service.adb.tcp.enable")
    return text


DESCRIPTOR = "\n".join([
    "[nemesis]",
    "version=1.1",
    f"id={PACKAGE_ID}",
    "name=K8 Net Keep",
    "type=application,service",
    f"package-version={VERSION}",
    'short-desc="Wi-Fi on + wireless adb 5555 right after boot"',
    "os=any",
    "models=any",
    "",
    "[app.0]",
    "kind=sh",
    "path=bin/status.sh",
    "uid=root",
    "",
    "[service.0]",
    "name=keep",
    "kind=sh",
    "path=svc/keep.sh",
    "uid=root",
    "mode=restart",
    "",
])


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=str(HERE.parent / "private" / "nemesis"))
    args = ap.parse_args()
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    pkg = io.BytesIO()
    with zipfile.ZipFile(pkg, "w", allowZip64=False) as z:
        z.writestr(entry("NEMESIS.data"), DESCRIPTOR)
        z.writestr(entry("svc/keep.sh", 0o755), shell_script(HERE / "svc" / "keep.sh"))
        z.writestr(entry("bin/status.sh", 0o755), shell_script(HERE / "bin" / "status.sh"))
    name = f"{PACKAGE_ID}-{VERSION}.zip"
    (out / name).write_bytes(pkg.getvalue())
    usb = out / f"K8-NetKeep-NEMESIS-{VERSION}-USB.zip"
    with zipfile.ZipFile(usb, "w", allowZip64=False) as z:
        z.writestr(entry("NEMESIS.data"), "\n".join([
            "[nemesis]", "version=1.1", "type=list", "",
            "[package.0]", f"path=packages/{name}", "name=K8 Net Keep",
            "short-desc=Wi-Fi on + wireless adb 5555 right after boot", "published=2026-12-13", "",
        ]))
        z.writestr(entry(f"packages/{name}", compress=zipfile.ZIP_STORED), pkg.getvalue())
    print(out / name)
    print(usb)


if __name__ == "__main__":
    main()

"""Build a signed Gen5W APK with the local SDK, JDK and no Gradle."""

import argparse
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parent
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"


def read_manifest_version(manifest_path=None):
    path = Path(manifest_path) if manifest_path is not None else (ROOT / "AndroidManifest.xml")
    root = ET.parse(path).getroot()
    version_name = (root.attrib.get(ANDROID_NS + "versionName") or "").strip()
    version_code_raw = (root.attrib.get(ANDROID_NS + "versionCode") or "").strip()
    if not version_name or not version_code_raw:
        raise ValueError(f"{path}: missing android:versionName or android:versionCode")
    return version_name, int(version_code_raw, 0)


def run(*args):
    subprocess.run([str(arg) for arg in args], check=True)


def build(sdk, jdk, output, drive_profile=None, drive_offline=False):
    exe = ".exe" if os.name == "nt" else ""
    tools = sdk / "build-tools" / "35.0.1"
    android = sdk / "platforms" / "android-19" / "android.jar"
    java = jdk / "bin" / ("java" + exe)
    javac = jdk / "bin" / ("javac" + exe)
    keytool = jdk / "bin" / ("keytool" + exe)
    aapt = tools / ("aapt" + exe)
    aapt2 = tools / ("aapt2" + exe)
    zipalign = tools / ("zipalign" + exe)
    d8 = tools / "lib" / "d8.jar"
    signer = tools / "lib" / "apksigner.jar"
    key = ROOT / ".build" / "k8-home.p12"
    key.parent.mkdir(exist_ok=True)
    output.parent.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory(prefix="k8-home-") as temp:
        stage = Path(temp)
        classes = stage / "classes"
        classes.mkdir()
        jar = stage / "android.jar"
        shutil.copyfile(android, jar)
        manifest = stage / "AndroidManifest.xml"
        shutil.copyfile(ROOT / "AndroidManifest.xml", manifest)
        resources = stage / "resources.zip"
        shutil.copytree(ROOT / "res", stage / "res")
        gen = stage / "gen"
        gen.mkdir()
        run(aapt2, "compile", "--dir", stage / "res", "-o", resources)
        unsigned = stage / "unsigned.apk"
        run(aapt2, "link", "-o", unsigned, "--manifest", manifest, "-I", jar, "--java", gen, resources)
        # Compile-only copies of the firmware's optional automotive library; never packaged.
        stubs = stage / "stubs"
        stubs.mkdir()
        run(javac, "-encoding", "UTF-8", "-source", "8", "-target", "8", "-Xlint:-options",
            "-bootclasspath", jar, "-d", stubs, *sorted((ROOT / "stubs").rglob("*.java")))
        run(javac, "-encoding", "UTF-8", "-source", "8", "-target", "8", "-Xlint:-options",
            "-bootclasspath", jar, "-classpath", stubs, "-d", classes,
            *sorted(gen.rglob("*.java")), *sorted((ROOT / "src").rglob("*.java")))
        classes_jar = stage / "classes.jar"
        with zipfile.ZipFile(classes_jar, "w", zipfile.ZIP_STORED) as cj:
            for cls in sorted(classes.rglob("*.class")):
                cj.write(cls, cls.relative_to(classes).as_posix())
        run(java, "-cp", d8, "com.android.tools.r8.D8", "--min-api", "19", "--lib", jar,
            "--output", stage, classes_jar)
        with zipfile.ZipFile(unsigned, "a", zipfile.ZIP_DEFLATED) as apk:
            if drive_profile:
                import json
                cfg = ROOT / "private" / "drive-reports" / ("offline-only" if drive_offline else "") / (drive_profile + ".json")
                if json.loads(cfg.read_text(encoding="utf8"))["role"] != drive_profile:
                    raise ValueError("Wrong report profile")
                apk.write(cfg, "assets/drive-reports.json")
            apk.write(stage / "classes.dex", "classes.dex")
            apk.write(ROOT / "assets" / "index.html", "assets/index.html")
            apk.write(ROOT / "assets" / "navbar.html", "assets/navbar.html")
            apk.write(ROOT / "assets" / "corners.html", "assets/corners.html")
            apk.write(ROOT / "assets" / "naviskin.html", "assets/naviskin.html")
            apk.write(ROOT / "assets" / "motion.js", "assets/motion.js")
            apk.write(ROOT / "assets" / "marquee.js", "assets/marquee.js")
            apk.write(ROOT / "assets" / "i18n.js", "assets/i18n.js")   # 1.0.0 다국어 엔진(빠져서 기기에서 언어가 안 바뀌었음)
            apk.write(ROOT / "assets" / "weather_icons.js", "assets/weather_icons.js")   # 1.0.19 날씨 아이콘(홈·지도 분할 화면 공용)
            apk.write(ROOT / "assets" / "route_panel.html", "assets/route_panel.html")
            apk.write(ROOT / "assets" / "media_sheet.html", "assets/media_sheet.html")   # test57 내비 재생 상세 시트(빠져 있었음)
            apk.write(ROOT / "assets" / "climate_sheet.html", "assets/climate_sheet.html")   # test66 시트·공조 팝업
            apk.write(ROOT / "assets" / "split_panel.html", "assets/split_panel.html")   # test81 분할화면 우리 칸(앨범·가사)
            apk.write(ROOT / "assets" / "quick_sheet.html", "assets/quick_sheet.html")   # 1.0.16 지도 위 퀵 컨트롤(1.0.16 APK 에 빠져 있었음)
            apk.write(ROOT / "assets" / "licenses" / "MDI-LICENSE.txt", "assets/licenses/MDI-LICENSE.txt")   # 팝업 아이콘 라이선스
            apk.write(ROOT / "assets" / "licenses" / "MATERIAL-SYMBOLS-LICENSE.txt", "assets/licenses/MATERIAL-SYMBOLS-LICENSE.txt")   # 내기·외기 아이콘(구글) 라이선스
            apk.write(ROOT / "assets" / "licenses" / "SUIT-OFL-LICENSE.txt", "assets/licenses/SUIT-OFL-LICENSE.txt")   # UI 글자 폰트(SUIT, SIL OFL 1.1)
            apk.write(ROOT / "assets" / "licenses" / "IBM-PLEX-OFL-LICENSE.txt", "assets/licenses/IBM-PLEX-OFL-LICENSE.txt")   # UI 숫자·유럽어 폰트(IBM Plex, SIL OFL 1.1)
            apk.write(ROOT / "assets" / "fonts" / "K8Ui-Regular.ttf", "assets/fonts/K8Ui-Regular.ttf")   # 경량 결합 UI 폰트 Regular
            apk.write(ROOT / "assets" / "fonts" / "K8Ui-Medium.ttf", "assets/fonts/K8Ui-Medium.ttf")   # 경량 결합 UI 폰트 Medium
            apk.write(ROOT / "assets" / "radio_logos.tsv", "assets/radio_logos.tsv")
            xmas_dir = ROOT / "assets" / "xmas"
            for i in range(9):
                art = xmas_dir / f"tile-{i}.webp"
                if not art.is_file():
                    raise FileNotFoundError(f"Missing Christmas tile asset: {art}")
                apk.write(art, "assets/xmas/" + art.name, compress_type=zipfile.ZIP_STORED)
            for name in ("standby-tree.webp", "standby-day.webp"):   # test142~145 대기 화면 풀블리드(야간/주간)
                art = xmas_dir / name
                if not art.is_file():
                    raise FileNotFoundError(f"Missing Christmas standby asset: {art}")
                apk.write(art, "assets/xmas/" + name, compress_type=zipfile.ZIP_STORED)
            # test139~146 크리스마스 미디어 허브 타일 + 주간 전용 카드(assets/xmas/day/).
            for art in sorted(xmas_dir.glob("hub-*.webp")):
                apk.write(art, "assets/xmas/" + art.name, compress_type=zipfile.ZIP_STORED)
            xmas_day = xmas_dir / "day"
            for i in range(9):
                art = xmas_day / f"tile-{i}.webp"
                if not art.is_file():
                    raise FileNotFoundError(f"Missing Christmas day tile asset: {art}")
                apk.write(art, "assets/xmas/day/" + art.name, compress_type=zipfile.ZIP_STORED)
            for art in sorted(xmas_day.glob("hub-*.webp")):
                apk.write(art, "assets/xmas/day/" + art.name, compress_type=zipfile.ZIP_STORED)
            # test143~146 일러스트 테마 에셋(야간 + 주간 day/ 카드 포함). initiald 는 야간 전용(tile-0..9, day/ 제외).
            for theme_name in ("capybara", "cheesecat", "citypop", "initiald"):
                theme_dir = ROOT / "assets" / theme_name
                night_only = theme_name == "initiald"
                tile_count = 10 if night_only else 9
                for i in range(tile_count):
                    art = theme_dir / f"tile-{i}.webp"
                    if not art.is_file():
                        raise FileNotFoundError(f"Missing {theme_name} tile asset: {art}")
                    apk.write(art, f"assets/{theme_name}/" + art.name, compress_type=zipfile.ZIP_STORED)
                standby_names = ("standby-art.webp",) if night_only else ("standby-art.webp", "standby-day.webp")
                for sname in standby_names:
                    theme_standby = theme_dir / sname
                    if not theme_standby.is_file():
                        raise FileNotFoundError(f"Missing {theme_name} standby asset: {theme_standby}")
                    apk.write(theme_standby, f"assets/{theme_name}/" + theme_standby.name, compress_type=zipfile.ZIP_STORED)
                for art in sorted(theme_dir.glob("hub-*.webp")):
                    apk.write(art, f"assets/{theme_name}/" + art.name, compress_type=zipfile.ZIP_STORED)
                if night_only:
                    continue
                day_dir = theme_dir / "day"
                for i in range(9):
                    art = day_dir / f"tile-{i}.webp"
                    if not art.is_file():
                        raise FileNotFoundError(f"Missing {theme_name} day tile asset: {art}")
                    apk.write(art, f"assets/{theme_name}/day/" + art.name, compress_type=zipfile.ZIP_STORED)
                for art in sorted(day_dir.glob("hub-*.webp")):
                    apk.write(art, f"assets/{theme_name}/day/" + art.name, compress_type=zipfile.ZIP_STORED)
        aligned = stage / "aligned.apk"
        run(zipalign, "-f", "4", unsigned, aligned)
        stage_key = stage / "k8-home.p12"
        if key.exists():
            shutil.copyfile(key, stage_key)
        else:
            run(keytool, "-genkeypair", "-noprompt", "-storetype", "PKCS12", "-keystore", stage_key,
                "-storepass", "android", "-alias", "k8home", "-dname", "CN=K8 Home Test",
                "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000")
            shutil.copyfile(stage_key, key)
        signed = stage / "signed.apk"
        run(java, "-jar", signer, "sign", "--ks", stage_key, "--ks-key-alias", "k8home",
            "--ks-pass", "pass:android", "--v1-signing-enabled", "true", "--out", signed, aligned)
        run(java, "-jar", signer, "verify", "--min-sdk-version", "19", "--verbose", signed)
        run(zipalign, "-c", "4", signed)
        run(aapt, "dump", "badging", signed)
        shutil.copyfile(signed, output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sdk", type=Path, required=True)
    parser.add_argument("--jdk", type=Path, required=True)
    parser.add_argument("--output", type=Path, help="Output APK path (default: build/k8home-<versionName>.apk)")
    parser.add_argument("--drive-profile", choices=("owner", "guest"), help="Opt-in diagnostic build in private/ only")
    parser.add_argument("--drive-offline", action="store_true", help="With --drive-profile: LOCALTEST config that can never send")
    args = parser.parse_args()
    version_name, version_code = read_manifest_version()
    output = args.output or (ROOT / "build" / f"k8home-{version_name}.apk")
    m = re.fullmatch(r"k8home-(\d+\.\d+\.\d+.*)\.apk", output.name)
    if m and m.group(1) != version_name:
        sys.stderr.write(
            f"주의: 출력 파일명 버전({m.group(1)})이 AndroidManifest.xml({version_name}, code={version_code})과 다릅니다.\n"
        )
    if args.drive_profile:
        if args.output:
            parser.error("Report builds use isolated private/<role>/ outputs")
        folder = ROOT / "private" / "drive-reports"
        output = folder / "offline-only" / f"{args.drive_profile}-offline.apk" if args.drive_offline else folder / args.drive_profile / output.name
    build(args.sdk, args.jdk, output, args.drive_profile, args.drive_offline)

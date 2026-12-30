"""Build isolated diagnostic APKs without changing the home app or its signing key."""
import os
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile

here = Path(__file__).resolve().parent
root = here.parents[1]
sdk = Path(os.environ["ANDROID_SDK_ROOT"])
bt = sdk / "build-tools/35.0.1"
jar = sdk / "platforms/android-35/android.jar"
if not jar.exists():
    jar = root / "build/audio-sdk/android.jar"
out = root / "build/audio-probe"
out.mkdir(parents=True, exist_ok=True)
key = root / ".build/audio-probe.p12"
key.parent.mkdir(exist_ok=True)


def run(*args):
    subprocess.run(args, check=True)


if not key.exists():
    run("keytool", "-genkeypair", "-keystore", key, "-storepass", "android",
        "-keypass", "android", "-alias", "probe", "-keyalg", "RSA",
        "-validity", "3650", "-dname", "CN=Audio Probe Test")

for target, api in [("phone", 29), ("car", 19)]:
    src = here / target
    platform = jar if target == "phone" else sdk / "platforms/android-19/android.jar"
    with tempfile.TemporaryDirectory() as folder:
        tmp = Path(folder)
        apk = tmp / "base.apk"
        run(bt / "aapt2", "link", "-I", platform, "--manifest", src / "AndroidManifest.xml", "-o", apk)
        run("javac", "-encoding", "UTF-8", "-source", "8", "-target", "8",
            "-bootclasspath", os.pathsep.join(map(str, [platform, bt / "core-lambda-stubs.jar"])), "-d", tmp, *src.glob("*.java"))
        run(bt / "d8", "--min-api", str(api), "--lib", platform, "--output", tmp,
            *tmp.rglob("*.class"))
        with ZipFile(apk, "a") as z:
            z.write(tmp / "classes.dex", "classes.dex")
        run(bt / "zipalign", "4", apk, tmp / "aligned.apk")
        dest = out / f"k8-{target}-probe.apk"
        run(bt / "apksigner", "sign", "--ks", key, "--ks-pass", "pass:android",
            "--out", dest, tmp / "aligned.apk")
        run(bt / "apksigner", "verify", "--verbose", dest)
        print(dest)

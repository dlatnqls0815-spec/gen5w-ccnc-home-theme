"""1.0.150: 공기압 해석 PC 시험. 사용: python tools/test_tire_pressure.py"""
import fake_r
import os, subprocess, tempfile
from pathlib import Path

root = Path(__file__).resolve().parents[1]
jar = Path.home()/'.local/share/android-sdk/platforms/android-19/android.jar'
with tempfile.TemporaryDirectory() as tmp:
    gen = Path(tmp, 'gen'); fake_r.write(root, gen)
    subprocess.run(['javac', '-nowarn', '-encoding', 'UTF-8', '-source', '8', '-target', '8', '-bootclasspath', str(jar),
                    '-sourcepath', os.pathsep.join([str(root/'src'), str(root/'stubs'), str(gen)]), '-d', tmp,
                    str(root/'tools/widget_test/TpmsParserTest.java')], check=True, stderr=subprocess.DEVNULL)
    subprocess.run(['java', '-cp', tmp + os.pathsep + str(jar), 'io.github.k8home.TpmsParserTest'], check=True)

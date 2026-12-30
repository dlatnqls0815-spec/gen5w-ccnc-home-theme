"""Run the Android-free tests of the actual Java colour sampler with a tiny bitmap stub."""
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
CORE = ROOT / 'src/io/github/k8home/bridge/core'
PALETTE = CORE / 'VinylPalette.java'

BITMAP = """
package android.graphics;
public final class Bitmap {
    public int calls;
    private final int color;
    public Bitmap(int color) { this.color = color; }
    public int getWidth() { return 193; }
    public int getHeight() { return 91; }
    public boolean isRecycled() { return false; }
    public int getPixel(int x, int y) {
        if (x<0 || y<0 || x>=getWidth() || y>=getHeight()) throw new AssertionError();
        calls++;
        return color;
    }
}
"""
TEST = """
package io.github.k8home.bridge.core;
import android.graphics.Bitmap;
public class PaletteTest {
    public static void main(String[] args) {
        int[] rgb = {0x00ffc8,0xff0033,0xff5500,0xffcc00,0x22ff00,0x0099ff,
                     0x0022ff,0x9900ff,0xff00bb,0,0xffffff,0x999999,0x220000};
        for (int i=0; i<rgb.length; i++) {
            Bitmap b = new Bitmap(0xff000000 | rgb[i]);
            int p = VinylPalette.sample(b);
            if (p != (i<9 ? i : 0) || b.calls != 144) throw new AssertionError(i+" -> "+p);
            if (VinylPalette.background(p,true)==VinylPalette.background(p,false)
                || VinylPalette.play(p,true)==VinylPalette.play(p,false)
                || VinylPalette.disc(p)==0) throw new AssertionError(i);
        }
        if (VinylPalette.sample(null)!=0 || VinylPalette.sample(new Bitmap(0x00ff0000))!=0)
            throw new AssertionError("missing or transparent");
    }
}
"""


def main():
    names = sorted(set(re.findall(r'R\.drawable\.(mb_lp_\w+)', PALETTE.read_text(encoding='utf8'))))
    assert len(names) == 45
    fields = []
    for n, name in enumerate(names, 1):
        assert (ROOT / 'res/drawable-nodpi' / (name + '.png')).is_file(), name
        fields.append(f'public static final int {name}={n};')
    resources = 'package io.github.k8home; public class R {public static class drawable {' + ''.join(fields) + '}}'
    with tempfile.TemporaryDirectory() as td:
        for name, code in [('Bitmap', BITMAP), ('R', resources), ('PaletteTest', TEST)]:
            (Path(td) / (name + '.java')).write_text(code, encoding='utf8')
        subprocess.run(['javac', '-encoding', 'UTF-8', '-d', td, PALETTE, CORE / 'BridgeModels.java',
                        CORE / 'MiniJson.java', CORE / 'BridgeProtocol.java', 'Bitmap.java', 'R.java', 'PaletteTest.java'], cwd=td, check=True)
        subprocess.run(['java', '-cp', td, 'io.github.k8home.bridge.core.PaletteTest'], check=True)
    print('9색, 기본색, 144개 점 추출, 주야간 이미지 검사 통과')


if __name__ == '__main__':
    main()

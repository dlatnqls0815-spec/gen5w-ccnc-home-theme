"""미리 거는 후크 목록(StockHookPrimer)이 실제로 나중에 거는 곳을 모두 담는지 확인한다."""
import re
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT/'private/blackr-split/hook/src'
text = (ROOT/'tools/k8_split/StockHookPrimer.java').read_text(encoding='utf8')
targets = {(b, c) for b, c in re.findall(r'\{(?:SERVICE|HOME), "(\w+)", "(\w+)"\}', text)}
want = {('updateBtAudioSplitStatus', 'BtAudioSplitStatus'), ('updateMusicStreamingSplitStatus', 'MusicStreamingSplitStatus'),
        ('updateRadioSplitStatus', 'RadioSplitStatus'), ('updateNatureSoundSplitStatus', 'NatureSoundSplitStatus'), ('a', 'BtPhoneSplitStatus')}
assert targets == want, targets ^ want
feeds = {p.name for p in SRC.rglob('*.java') if 'Bridge.hookMethod' in p.read_text(encoding='utf8')}
assert feeds == {'StockPhoneFeed.java', 'StockPhoneUiProbe.java', 'StationArtworkFeed.java', 'StreamingStatusFeed.java', 'StockBluetoothFeed.java'}, feeds
code = ''.join(p.read_text(encoding='utf8') for p in SRC.rglob('*Feed.java'))
for method, arg in want:
    kind = re.fullmatch(r'update(Radio|NatureSound)SplitStatus', method)
    assert (f'"{kind.group(1)}"' in code and '"SplitStatus"' in code) if kind else (f'getDeclaredMethod("{method}"' in code and arg in code), method
overlay = (ROOT/'tools/k8_split/overlay.py').read_text(encoding='utf8')
assert overlay.index('StockHookPrimer.install(app.classLoader)') < overlay.index('VoiceSplitGate.install(m);VoiceSplitGate.setHold')
print('PRIMER_TEST_OK', len(targets))

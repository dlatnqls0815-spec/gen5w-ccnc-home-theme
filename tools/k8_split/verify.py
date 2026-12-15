"""Read saved dumpsys window windows from a parked K8. Never contacts a device."""
import argparse
from pathlib import Path
import re

NAV = 'com.mnsoft.navi'
RIGHT = 'com.mobis.splitscreen.right'

def matches(text, opened):
    expected = {NAV: (0,0,1920,720)}
    if opened:
        expected[RIGHT] = (1444,0,1920,635)
    found = {}
    for block in re.split(r'(?m)^\s*Window #\d+ ', text)[1:]:
        package = re.search(r'\bpackage=([\w.]+)', block)
        if not package or package[1] not in (NAV, RIGHT):
            continue
        app = package[1]
        if app == RIGHT and 'ty=2045 ' not in block:
            continue
        if 'mHasSurface=true' not in block or 'isReadyForDisplay()=true' not in block:
            continue
        if app == NAV and not re.search(r'\bty=(?:1|2|base_app|app)\b',block):
            continue
        frame = re.search(r'mFrame=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]',block)
        if not frame or app in found:
            return False
        found[app] = tuple(map(int,frame.groups()))
    return found == expected

def sample(w, panel):
    def window(name, kind, x, end, bottom):
        return (f'  Window #1 Window{{u0 {name}}}:\n package={name} appop=NONE\n'
                f' mAttrs=WM.LayoutParams{{ty={kind} fl=#0}}\n mHasSurface=true isReadyForDisplay()=true\n'
                f' mFrame=[{x},0][{end},{bottom}]\n')
    return window(NAV,1,0,w,720) + (window(RIGHT,2045,panel,1920,635) if panel else '')

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--self-test',action='store_true')
    parser.add_argument('--open',type=Path)
    parser.add_argument('--closed',type=Path)
    a=parser.parse_args()
    if a.self_test:
        assert matches(sample(1920,1444),True)
        assert matches(sample(1920,None),False)
        for w,p in [(1280,1280),(1280,1444),(1444,1444),(1920,1443),(1920,None)]:
            assert not matches(sample(w,p),True)
        assert not matches(sample(1920,1444).replace('mHasSurface=true','mHasSurface=false'),True)
        assert not matches(sample(1920,1444),False)
        assert not matches(sample(1444,None),False)
        print('Synthetic checks passed. No vehicle verification.')
    elif not a.open or not a.closed:
        parser.error('both --open and --closed are required')
    elif not (matches(a.open.read_text(encoding='utf8',errors='replace'),True) and
              matches(a.closed.read_text(encoding='utf8',errors='replace'),False)):
        raise SystemExit('HOLD: exact visible window geometry was not confirmed.')
    else:
        print('Window sizes match. Check actual map pixels, touch, camera and restart separately.')

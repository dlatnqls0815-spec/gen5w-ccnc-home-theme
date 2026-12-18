#!/usr/bin/env python3
"""차 WebView(Chrome 30)용 clamp() 예비 값 넣기.

Chrome 30 은 clamp() 를 모르므로 그 선언을 버리고 앞의 예비 값(대개 작은 px)을 쓴다. 그래서 차에서만
글자·간격이 작아지거나 어긋났다. 이 도구는 `속성: ...clamp(A, B, C)...` 선언마다 바로 앞에 차 화면 폭
(1280 CSS px)에서 계산한 값을 같은 속성으로 넣는다. 최신 엔진은 뒤의 clamp() 를, 차는 계산값을 쓴다.
이미 넣은 자리는 건너뛰므로 여러 번 돌려도 같다.

사용: python tools/legacy_clamp.py assets/index.html [다른 파일 ...] [--check]
주의: vw 는 차 화면 폭 1280 CSS px 로 계산한다. 폭이 다른 창(분할 칸 split_panel.html 등)에는 clamp(..vw..)를 쓰지 말 것.
"""
import re
import sys

VIEWPORT = 1280.0
MARK = '/*c30*/'
CLAMP = re.compile(r'clamp\(\s*([^,()]+?)\s*,\s*([^,()]+?)\s*,\s*([^,()]+?)\s*\)')
DECL = re.compile(r'(?P<lead>[;{"\s])(?P<prop>[a-z-]+)\s*:\s*(?P<val>[^;{}"<>]*clamp\([^;{}"<>]*?)(?=[;}"])')


def px(term):
    term = term.strip()
    m = re.fullmatch(r'(-?[\d.]+)(px|vw|vh)?', term)
    if not m:
        raise ValueError('unsupported clamp term: ' + term)
    n = float(m.group(1))
    unit = m.group(2) or 'px'
    if unit == 'vw':
        return n * VIEWPORT / 100.0
    if unit == 'vh':
        raise ValueError('vh in clamp is not supported: ' + term)
    return n


def resolve(value):
    def one(m):
        lo, mid, hi = (px(t) for t in m.groups())
        v = min(max(lo, mid), hi)
        return ('%.2f' % v).rstrip('0').rstrip('.') + 'px'
    return CLAMP.sub(one, value)


def convert(text):
    out, pos, count = [], 0, 0
    for m in DECL.finditer(text):
        start = m.start('prop')
        before = text[max(0, start - 200):start]
        if before.rstrip().endswith(MARK):
            continue  # already done
        out.append(text[pos:start])
        out.append('%s: %s; %s ' % (m.group('prop'), resolve(m.group('val')).strip(), MARK))
        pos = start
        count += 1
    out.append(text[pos:])
    return ''.join(out), count


def main():
    # 파일을 여러 개 받는다(test81 전까지는 첫 파일만 봐서 build_nemesis 가 넘기던 navbar.html 은 검사가 안 됐다).
    paths = [a for a in sys.argv[1:] if not a.startswith('--')]
    check = '--check' in sys.argv
    missing = 0
    for path in paths:
        # newline='' 로 읽어 CRLF 를 그대로 둔다(예전엔 바꿀 게 0개여도 CRLF→LF 로 다시 써서 패키지 검사가 깨짐)
        text = open(path, encoding='utf-8', newline='').read()
        new, count = convert(text)
        if check:
            print('%s: %d clamp() declarations without a Chrome 30 value' % (path, count))
            missing += count
            continue
        if count:
            open(path, 'w', encoding='utf-8', newline='').write(new)
        print('%s: added %d Chrome 30 values' % (path, count))
    if check:
        sys.exit(1 if missing else 0)


if __name__ == '__main__':
    main()

"""8인치(16:9, html.ar169) 글자·아이콘 크기 자동 규칙.

K8(1920x720, 8:3)과 8인치(1280x720, 16:9)는 화면 세로 높이가 거의 같아(약 10cm) 글자도 같은 화소로 보여야 한다.
그런데 테마 CSS 는 가로 기준(vw)이라 8인치에서 글자·아이콘이 K8 의 2/3 로 작아진다.
이 도구는 정한 영역(상단바·하단바 아이콘·홈 카드 글자·앱 타일 글자·설정 타일·대기 화면·ccNC 테마 설정)의 규칙을 골라
vw 값을 같은 화소가 되는 vh 값(K8: 1vw = 12.8px = 2.6667vh)으로 바꾼 사본 규칙을 `.ar169` 아래에 만든다.

- 칸 크기·위치(카드 폭, 그림판 등)는 건드리지 않는다. 글자·아이콘·여백만.
- 같은 선택자의 px 값도 같이 옮겨 원래 덮어쓰기 순서를 그대로 지킨다(선택자마다 클래스 1개가 늘어 서로의 순위는 같다).
- clamp() 는 옮기지 않고(차는 앞의 px 값을 써 이미 K8 과 같은 화소), calc() 는 값 그대로 옮긴다(덮어쓰기 순서 유지).

사용:
  python tools/ar169_scale.py           index.html 의 자동 묶음을 새로 쓴다
  python tools/ar169_scale.py --check   자동 묶음이 최신인지 확인(다르면 종료 코드 1)
  python tools/ar169_scale.py --out F   index.html 은 그대로 두고 묶음을 넣은 사본을 F 로 쓴다(미리보기용)
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
INDEX = ROOT / 'assets' / 'index.html'
START = '/* ar169-auto:start — tools/ar169_scale.py 가 만듦. 직접 고치지 말고 도구를 고친 뒤 다시 돌릴 것. */'
END = '/* ar169-auto:end */'
VW_TO_VH = 1280 / 480   # K8 웹 화면 1280x480 에서 1vw 와 같은 화소가 되는 vh 배수

REGIONS = [
    # 상단바
    r'\.profile-btn|\.profile-avatar|#driver-name|\.top-date|\.clock\b|\.top-status|\.top-title-wrap|#detail-search-btn'
    r'|#detail-heading-text|\.top-tab\b|\.top-tabs > |\.device-switch-btn|#device-switch-btn|^\.top-right\b',
    # 하단바 아이콘(칸 폭은 8인치 값 그대로)
    r'\.bb-icon\b|\.bb-tab-btn svg',
    # 홈 카드 아래 글자·동그란 단추
    r'\.hcard-caption|\.circle-btn|\.hcard-circles',
    # 앱 타일 글자
    r'\.app-tile-caption|\.reorder-btn',
    # 설정 타일
    r'\.set-card',
    # 대기 화면 시계·미디어
    r'\.standby-(date|clock|weather|temp|media)|#standby-clock',
    # ccNC 테마 설정(왼쪽 메뉴·오른쪽 줄)
    r'\.sl-(tab|menu|row|main|desc|seg|title|sub|note|value|label|switch|toggle|btn|item|list|head)|\.screenlayout-stage \.sl-'
    r'|\.standby-option|\[data-standby-options\]|\.sl-profile|\.sl-theme-row|\.sl-radio-row|\.sl-check-row|\.sl-cluster'
    r'|\.detail-settings-row|\.stock-row-note|\.settings-sub-title|\.screenlayout-stage',
]
SKIP_SEL = re.compile(r'::?(before|after)|\.settings-grid\b(?! )|\.sl-preview|\.ar169')   # .ar169 = 이미 8인치 전용(손으로 쓴 규칙)
SKIP_PROP = re.compile(r'^(-webkit-)?(background|clip-path|transform|grid-template|transition|animation)')


def css_blocks(src):
    """<style> 안 CSS 를 @media 등 중괄호 묶음 밖의 일반 규칙만 순서대로 돌려준다."""
    out = []
    for style in re.findall(r'<style[^>]*>([\s\S]*?)</style>', src):
        style = style.split(START)[0] + (style.split(END, 1)[1] if END in style else '')
        style = re.sub(r'/\*[\s\S]*?\*/', '', style)
        depth, i, buf_start = 0, 0, 0
        while i < len(style):
            c = style[i]
            if c == '{':
                sel = style[buf_start:i].strip()
                if sel.startswith('@'):
                    # @media 등은 통째로 건너뛴다
                    d, j = 1, i + 1
                    while j < len(style) and d:
                        d += style[j] == '{'
                        d -= style[j] == '}'
                        j += 1
                    i = j
                    buf_start = i
                    continue
                j = style.index('}', i)
                out.append((sel, style[i + 1:j]))
                i = j + 1
                buf_start = i
                continue
            i += 1
    return out


def split_decls(body):
    decls = []
    for part in re.split(r';(?![^(]*\))', body):
        if ':' not in part:
            continue
        p, v = part.split(':', 1)
        p, v = p.strip().lower(), v.strip()
        if p and v:
            decls.append((p, v))
    return decls


def conv(v):
    return re.sub(r'(-?\d*\.?\d+)vw', lambda m: ('%.3f' % (float(m.group(1)) * VW_TO_VH)).rstrip('0').rstrip('.') + 'vh', v)


def prefix(part):
    part = part.strip()
    if part.startswith('.legacy '):
        return '.ar169.legacy ' + part[len('.legacy '):]
    if part.startswith('html'):
        return None
    return '.ar169 ' + part


def build(src):
    regions = re.compile('|'.join('(?:%s)' % r for r in REGIONS))
    rules = []
    for sel, body in css_blocks(src):
        parts = [p for p in sel.split(',') if regions.search(p.strip().replace('.legacy ', '', 1)) and not SKIP_SEL.search(p)]
        if parts:
            rules.append((parts, split_decls(body)))
    # 영역 안에서 한 번이라도 vw 로 쓴 속성만 옮긴다
    tracked = {p for _, ds in rules for p, v in ds
               if 'vw' in v and not SKIP_PROP.search(p) and not re.search(r'clamp\(|calc\(', v)}
    lines = []
    for parts, ds in rules:
        keep = []
        for p, v in ds:
            if p not in tracked:
                continue
            # clamp()/min()/max() 는 Chrome 30(차)이 버리는 값이라 옮기지 않는다(같은 규칙 앞의 px 값이 차 값, legacy_clamp 검사와도 맞음).
            # calc() 는 그대로 옮긴다(설정 타일 nth-child 자리 등 덮어쓰기 순서 유지).
            if re.search(r'clamp\(|min\(|max\(', v):
                continue
            keep.append('%s: %s' % (p, v if 'calc(' in v else conv(v)))
        if not keep:
            continue
        sels = [s for s in (prefix(p) for p in parts) if s]
        if sels:
            lines.append('%s { %s; }' % (', '.join(sels), '; '.join(keep)))
    return START + '\n' + '\n'.join(lines) + '\n' + END


def insert(src, block):
    if START in src:
        a = src.index(START)
        b = src.index(END, a) + len(END)
        return src[:a] + block + src[b:]
    anchor = '.ar169 .cc-s-confirm-box { left: 320px; }'
    if anchor not in src:
        raise SystemExit('8인치 묶음 끝(' + anchor + ')을 못 찾음')
    return src.replace(anchor, anchor + '\n' + block, 1)


def main():
    src = INDEX.read_text(encoding='utf-8')
    block = build(src)
    out = insert(src, block)
    if '--check' in sys.argv:
        if out != src:
            print('AR169_SCALE_STALE: python tools/ar169_scale.py 를 다시 돌릴 것')
            sys.exit(1)
        print('AR169_SCALE_OK (%d 규칙)' % block.count('\n'))
        return
    if '--out' in sys.argv:
        Path(sys.argv[sys.argv.index('--out') + 1]).write_text(out, encoding='utf-8')
    else:
        INDEX.write_text(out, encoding='utf-8')
    print('%d 규칙' % (block.count('\n') - 1))


if __name__ == '__main__':
    main()

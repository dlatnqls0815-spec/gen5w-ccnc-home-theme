"""odex(dey 036) 안의 dex 를 꺼내 Dalvik 최적화 명령을 같은 길이의 일반 명령으로 바꾼다(dexdump 가 끝까지 읽게).
필드 오프셋·vtable 번호는 이름으로 못 돌리므로 field@/method@ 번호는 의미 없음. 상수·문자열·흐름 확인용."""
import sys, struct, zlib, hashlib

src, dst = sys.argv[1], sys.argv[2]
raw = open(src, 'rb').read()
if raw[:4] == b'dey\n':
    off, ln = struct.unpack_from('<II', raw, 8)
    d = bytearray(raw[off:off + ln])
else:
    d = bytearray(raw)
d[0:8] = b'dex\n035\x00'

SIZE = [1] * 256
def setr(a, b, n):
    for i in range(a, b + 1): SIZE[i] = n
setr(0x00, 0x01, 1); SIZE[0x02] = 2; SIZE[0x03] = 3; SIZE[0x04] = 1; SIZE[0x05] = 2; SIZE[0x06] = 3
SIZE[0x07] = 1; SIZE[0x08] = 2; SIZE[0x09] = 3; setr(0x0a, 0x12, 1); SIZE[0x13] = 2; SIZE[0x14] = 3
SIZE[0x15] = 2; SIZE[0x16] = 2; SIZE[0x17] = 3; SIZE[0x18] = 5; SIZE[0x19] = 2; SIZE[0x1a] = 2; SIZE[0x1b] = 3
SIZE[0x1c] = 2; SIZE[0x1d] = 1; SIZE[0x1e] = 1; SIZE[0x1f] = 2; SIZE[0x20] = 2; SIZE[0x21] = 1; SIZE[0x22] = 2
SIZE[0x23] = 2; setr(0x24, 0x26, 3); SIZE[0x27] = 1; SIZE[0x28] = 1; SIZE[0x29] = 2; setr(0x2a, 0x2c, 3)
setr(0x2d, 0x3d, 2); setr(0x3e, 0x43, 1); setr(0x44, 0x6d, 2); setr(0x6e, 0x72, 3); SIZE[0x73] = 1
setr(0x74, 0x78, 3); setr(0x79, 0x8f, 1); setr(0x90, 0xaf, 2); setr(0xb0, 0xcf, 1); setr(0xd0, 0xe2, 2)
setr(0xe3, 0xeb, 2); SIZE[0xec] = 1; SIZE[0xed] = 2; setr(0xee, 0xf0, 3); SIZE[0xf1] = 1; setr(0xf2, 0xf7, 2)
setr(0xf8, 0xfb, 3); setr(0xfc, 0xfe, 2); SIZE[0xff] = 1

MAP = {0xe3: 0x52, 0xe4: 0x59, 0xe5: 0x60, 0xe6: 0x67, 0xe7: 0x54, 0xe8: 0x53, 0xe9: 0x5a, 0xea: 0x61, 0xeb: 0x68,
       0xee: 0x71, 0xef: 0x77, 0xf0: 0x76, 0xf1: 0x0e, 0xf2: 0x52, 0xf3: 0x53, 0xf4: 0x54, 0xf5: 0x59, 0xf6: 0x5a,
       0xf7: 0x5b, 0xf8: 0x6e, 0xf9: 0x74, 0xfa: 0x6f, 0xfb: 0x75, 0xfc: 0x5b, 0xfd: 0x62, 0xfe: 0x69}

def uleb(pos):
    r = s = 0
    while True:
        b = d[pos]; pos += 1
        r |= (b & 0x7f) << s; s += 7
        if b < 0x80: return r, pos

stats = {}
ncls, cdoff = struct.unpack_from('<II', d, 0x60)
for i in range(ncls):
    base = cdoff + i * 32
    struct.pack_into('<I', d, base + 4, struct.unpack_from('<I', d, base + 4)[0] & 0xFFFF)
    cdata = struct.unpack_from('<I', d, base + 24)[0]
    if not cdata: continue
    p = cdata
    sf, p = uleb(p); inf, p = uleb(p); dm, p = uleb(p); vm, p = uleb(p)
    for _ in range(sf + inf):
        _, p = uleb(p); _, p = uleb(p)
    for _ in range(dm + vm):
        _, p = uleb(p); _, p = uleb(p); code, p = uleb(p)
        if not code: continue
        n = struct.unpack_from('<I', d, code + 12)[0]
        ins = code + 16
        pc = 0
        while pc < n:
            a = ins + pc * 2
            op = d[a]
            if op == 0x00 and d[a + 1] in (1, 2, 3):
                kind = d[a + 1]
                if kind == 1:
                    sz = struct.unpack_from('<H', d, a + 2)[0]; pc += sz * 2 + 4
                elif kind == 2:
                    sz = struct.unpack_from('<H', d, a + 2)[0]; pc += sz * 4 + 2
                else:
                    w = struct.unpack_from('<H', d, a + 2)[0]; sz = struct.unpack_from('<I', d, a + 4)[0]
                    pc += (w * sz + 1) // 2 + 4
                continue
            if op in MAP:
                stats[op] = stats.get(op, 0) + 1
                d[a] = MAP[op]
            elif op == 0xed:
                d[a] = 0x13   # throw-verification-error → const/16 (같은 길이)
            pc += SIZE[op]

d[12:32] = hashlib.sha1(bytes(d[32:])).digest()
struct.pack_into('<I', d, 8, zlib.adler32(bytes(d[12:])) & 0xffffffff)
open(dst, 'wb').write(d)
print('classes', ncls, 'patched', sum(stats.values()))

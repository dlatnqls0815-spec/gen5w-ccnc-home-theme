#!/usr/bin/env python3
"""오픈스트리트맵(OSM) .pbf → K8 홈 2D 지도 묶음(k8map2d.pack).

홈 지도 칸을 순정 3D 대신 직접 그리는 시험(docs/홈지도-2D-연구.md)용 지도 자료를 만든다.
앱(Map2dData.java)이 이 파일 하나만 읽는다. 도로·건물·건물명·공원·물·철도와 주요 장소 이름을 담는다.

준비(한 번):
  python -m venv %LOCALAPPDATA%\\k8-tools\\mapenv && %LOCALAPPDATA%\\k8-tools\\mapenv\\Scripts\\pip install osmium
  한국 전체 OSM: https://download.geofabrik.de/asia/south-korea-latest.osm.pbf
쓰는 법:
  <mapenv>\\Scripts\\python tools/map2d_build.py --pbf south-korea-latest.osm.pbf --out k8map2d.pack
  --bbox 126.96,37.555,126.99,37.575  (경도,위도,경도,위도 — 일부 지역만, 시험·용량 줄이기)
지도 자료 © OpenStreetMap contributors (ODbL). 화면 오른쪽 아래에 표시한다.

파일 형식(빅엔디안, Map2dData.java 와 같아야 함):
  "K8M2" u16 판=1 u8 타일줌 u8 좌표비트(31) u32 타일수 u16 메타길이 메타(JSON UTF-8)
  색인: 타일수 × (i32 tx, i32 ty, i64 위치, i32 길이)  — (tx,ty) 순 정렬
  타일: zlib 압축. 좌표는 세계를 2^31 로 나눈 메르카토르 정수. 점은 지그재그 가변 길이 정수로
        첫 점은 타일 원점, 다음 점은 앞 점과의 차이.
    u8 판=1, u16 글자수 × (u16 길이, UTF-8)
    u32 면수 × (u8 종류, u8 고리수, 고리마다 u16 점수 + 점)
    u32 도로수 × (i32 조각번호, u8 등급, u8 표시(1 터널, 2 다리, 4 일방), u16 이름(0xFFFF 없음), u16 점수 + 점)
    u32 건물수 × (u16 이름, u16 점수 + 점)
    u32 이름표수 × (u8 종류, u8 중요도, u16 이름, 점 1개)
"""
import argparse
import json
import math
import os
import re
import struct
import sys
import time
import zlib

import osmium

ZOOM = 15
BITS = 31
WORLD = 1 << BITS
TILE = WORLD >> ZOOM          # 65536 단위 ≈ 위도 37도에서 977 m
CHUNK_UNITS = TILE // 4       # 도로를 이 길이·점 수로 잘라 타일 여러 개에 나눠 담는다
CHUNK_POINTS = 24

# 도로 등급(앱 그리기 순서·굵기와 같음)
ROAD = {
    'motorway': 0, 'motorway_link': 0, 'trunk': 1, 'trunk_link': 1,
    'primary': 2, 'primary_link': 2, 'secondary': 3, 'secondary_link': 3,
    'tertiary': 4, 'tertiary_link': 4,
    'residential': 5, 'unclassified': 5, 'living_street': 5, 'road': 5,
    'service': 6, 'pedestrian': 7,
}
RAIL_CLASS, WATERLINE_CLASS = 8, 9
# 면 종류
WATER, PARK, FOREST = 1, 2, 3
# 이름표 종류
L_HOSPITAL, L_SCHOOL, L_PARK, L_PUBLIC, L_STATION, L_APART, L_MALL, L_BUILDING, L_OTHER, L_PLACE = range(1, 11)
PRIO = {L_STATION: 9, L_HOSPITAL: 8, L_SCHOOL: 7, L_PARK: 7, L_PUBLIC: 6, L_MALL: 6, L_APART: 5,
        L_BUILDING: 4, L_OTHER: 3, L_PLACE: 2}
DONG = re.compile(r'^[0-9A-Za-z\-]{1,6}\s*동?$|^제?\d+\s*(동|호|층)$')


def project(lon, lat):
    s = math.sin(math.radians(max(-85.0, min(85.0, lat))))
    x = (lon + 180.0) / 360.0
    y = 0.5 - math.log((1 + s) / (1 - s)) / (4 * math.pi)
    return int(round(x * WORLD)), int(round(y * WORLD))


def zz(v):
    return (v << 1) ^ (v >> 63)


def varint(out, v):
    v = zz(v)
    while v >= 0x80:
        out.append((v & 0x7F) | 0x80)
        v >>= 7
    out.append(v)


def label_kind(tags):
    g = tags.get
    a, b, l = g('amenity'), g('building'), g('leisure')
    if a in ('hospital', 'clinic') or g('healthcare') == 'hospital':
        return L_HOSPITAL
    if a in ('school', 'university', 'college', 'kindergarten'):
        return L_SCHOOL
    if l in ('park', 'garden') or g('landuse') == 'recreation_ground':
        return L_PARK
    if a in ('townhall', 'police', 'fire_station', 'post_office', 'library', 'courthouse', 'community_centre') \
            or g('office') == 'government':
        return L_PUBLIC
    if g('railway') in ('station', 'halt') or g('public_transport') == 'station':
        return L_STATION
    if g('shop') in ('mall', 'department_store', 'supermarket') or b in ('retail', 'commercial') and g('name'):
        return L_MALL
    name = g('name') or ''
    if b == 'apartments' or g('landuse') == 'residential' and '아파트' in name or '아파트' in name:
        return L_APART
    if b and b != 'no':
        return L_BUILDING
    if g('place') in ('neighbourhood', 'quarter', 'suburb', 'village'):
        return L_PLACE
    if a or g('tourism') or g('office') or g('shop'):
        return L_OTHER
    return 0


def clip_ring(pts, x0, y0, x1, y1):
    """Sutherland–Hodgman: 사각형으로 자르기(면 채우기용)."""
    def cut(points, inside, inter):
        res = []
        n = len(points)
        for i in range(n):
            cur, prev = points[i], points[i - 1]
            ci, pi = inside(cur), inside(prev)
            if ci:
                if not pi:
                    res.append(inter(prev, cur))
                res.append(cur)
            elif pi:
                res.append(inter(prev, cur))
        return res

    def ix(a, b, x):
        t = (x - a[0]) / (b[0] - a[0])
        return (x, int(round(a[1] + t * (b[1] - a[1]))))

    def iy(a, b, y):
        t = (y - a[1]) / (b[1] - a[1])
        return (int(round(a[0] + t * (b[0] - a[0]))), y)

    for inside, inter in (
        (lambda p: p[0] >= x0, lambda a, b: ix(a, b, x0)),
        (lambda p: p[0] <= x1, lambda a, b: ix(a, b, x1)),
        (lambda p: p[1] >= y0, lambda a, b: iy(a, b, y0)),
        (lambda p: p[1] <= y1, lambda a, b: iy(a, b, y1)),
    ):
        if not pts:
            return pts
        pts = cut(pts, inside, inter)
    return pts


def simplify(pts, tol):
    """더글러스-포커(반복). 처음·끝 점 유지."""
    if len(pts) < 4 or tol <= 0:
        return pts
    keep = [False] * len(pts)
    keep[0] = keep[-1] = True
    stack = [(0, len(pts) - 1)]
    t2 = tol * tol
    while stack:
        a, b = stack.pop()
        ax, ay = pts[a]
        bx, by = pts[b]
        dx, dy = bx - ax, by - ay
        dd = dx * dx + dy * dy
        best, bi = -1.0, -1
        for i in range(a + 1, b):
            px, py = pts[i]
            if dd == 0:
                d = (px - ax) ** 2 + (py - ay) ** 2
            else:
                t = ((px - ax) * dx + (py - ay) * dy) / dd
                t = 0 if t < 0 else 1 if t > 1 else t
                qx, qy = ax + t * dx, ay + t * dy
                d = (px - qx) ** 2 + (py - qy) ** 2
            if d > best:
                best, bi = d, i
        if best > t2:
            keep[bi] = True
            stack.append((a, bi))
            stack.append((bi, b))
    return [p for p, k in zip(pts, keep) if k]


class Tile:
    __slots__ = ('names', 'name_ix', 'areas', 'roads', 'buildings', 'labels', 'na', 'nr', 'nb', 'nl')

    def __init__(self):
        self.names, self.name_ix = [], {}
        self.areas, self.roads, self.buildings, self.labels = bytearray(), bytearray(), bytearray(), bytearray()
        self.na = self.nr = self.nb = self.nl = 0

    def name(self, s):
        if not s:
            return 0xFFFF
        i = self.name_ix.get(s)
        if i is None:
            if len(self.names) >= 0xFFFE:
                return 0xFFFF
            i = self.name_ix[s] = len(self.names)
            self.names.append(s)
        return i


class Builder(osmium.SimpleHandler):
    def __init__(self, bbox):
        super().__init__()
        self.tiles = {}
        self.bbox = bbox
        self.chunk_id = 0
        self.count = {'road': 0, 'building': 0, 'area': 0, 'label': 0}

    def tile(self, tx, ty):
        t = self.tiles.get((tx, ty))
        if t is None:
            t = self.tiles[(tx, ty)] = Tile()
        return t

    def inside(self, lon, lat):
        b = self.bbox
        return b is None or (b[0] <= lon <= b[2] and b[1] <= lat <= b[3])

    @staticmethod
    def put_points(buf, pts, ox, oy):
        px, py = ox, oy
        for x, y in pts:
            varint(buf, x - px)
            varint(buf, y - py)
            px, py = x, y

    # ---- 도로·철도·물길(선) ----
    def way(self, w):
        tags = w.tags
        hw = tags.get('highway')
        cls = ROAD.get(hw) if hw else None
        if cls is None:
            rw = tags.get('railway')
            if rw in ('rail', 'light_rail') and tags.get('tunnel') in (None, 'no'):
                cls = RAIL_CLASS
            elif tags.get('waterway') in ('river', 'stream', 'canal'):
                cls = WATERLINE_CLASS
            else:
                return
        if cls == 7 and tags.get('area') == 'yes':
            return
        try:
            ll = [(n.lon, n.lat) for n in w.nodes]
        except osmium.InvalidLocationError:
            return
        if len(ll) < 2 or not any(self.inside(lo, la) for lo, la in ll):
            return
        pts = []
        for lo, la in ll:
            p = project(lo, la)
            if not pts or pts[-1] != p:
                pts.append(p)
        if len(pts) < 2:
            return
        flags = (1 if tags.get('tunnel') not in (None, 'no') or tags.get('layer', '0').startswith('-') and tags.get('covered') == 'yes' else 0) \
            | (2 if tags.get('bridge') not in (None, 'no') else 0) \
            | (4 if tags.get('oneway') in ('yes', '1') or hw in ('motorway', 'motorway_link') else 0)
        name = tags.get('name') or tags.get('ref') or ''
        if cls == WATERLINE_CLASS and tags.get('waterway') == 'stream':
            name = ''
        # 조각내기: 길이·점 수 한도. 끝점은 다음 조각의 첫 점(교차로 연결 유지).
        start = 0
        while start < len(pts) - 1:
            end, length = start + 1, 0
            while end < len(pts):
                dx = pts[end][0] - pts[end - 1][0]
                dy = pts[end][1] - pts[end - 1][1]
                length += math.hypot(dx, dy)
                if end - start + 1 >= CHUNK_POINTS or length >= CHUNK_UNITS:
                    break
                end += 1
            end = min(end, len(pts) - 1)
            self.add_road(pts[start:end + 1], cls, flags, name)
            start = end
        self.count['road'] += 1

    def add_road(self, pts, cls, flags, name):
        cid = self.chunk_id
        self.chunk_id += 1
        xs = [p[0] for p in pts]
        ys = [p[1] for p in pts]
        for tx in range(min(xs) // TILE, max(xs) // TILE + 1):
            for ty in range(min(ys) // TILE, max(ys) // TILE + 1):
                t = self.tile(tx, ty)
                b = t.roads
                b += struct.pack('>iBBHH', cid, cls, flags, t.name(name), len(pts))
                self.put_points(b, pts, tx * TILE, ty * TILE)
                t.nr += 1

    # ---- 장소 이름(점) ----
    def node(self, n):
        tags = n.tags
        name = tags.get('name')
        if not name or len(tags) < 2:
            return
        kind = label_kind(tags)
        if not kind or kind == L_BUILDING:
            return
        try:
            lon, lat = n.location.lon, n.location.lat
        except osmium.InvalidLocationError:
            return
        if not self.inside(lon, lat):
            return
        self.add_label(kind, name, project(lon, lat))

    def add_label(self, kind, name, p, boost=0):
        if DONG.match(name):
            return
        t = self.tile(p[0] // TILE, p[1] // TILE)
        t.labels += struct.pack('>BBH', kind, min(15, PRIO.get(kind, 1) + boost), t.name(name[:24]))
        self.put_points(t.labels, [p], (p[0] // TILE) * TILE, (p[1] // TILE) * TILE)
        t.nl += 1
        self.count['label'] += 1

    # ---- 건물·물·공원(면) ----
    def area(self, a):
        tags = a.tags
        g = tags.get
        b = g('building')
        kind = 0
        if b and b != 'no':
            kind = -1
        elif g('natural') == 'water' or g('waterway') == 'riverbank' or g('landuse') in ('reservoir', 'basin'):
            kind = WATER
        elif g('leisure') in ('park', 'garden', 'golf_course', 'pitch', 'playground') or \
                g('landuse') in ('grass', 'recreation_ground', 'village_green', 'cemetery', 'meadow'):
            kind = PARK
        elif g('landuse') == 'forest' or g('natural') == 'wood':
            kind = FOREST
        name = g('name') or ''
        if kind == 0 and not name:
            return
        rings = []
        try:
            for outer in a.outer_rings():
                rings.append([(n.lon, n.lat) for n in outer])
                if kind > 0:
                    for inner in a.inner_rings(outer):
                        rings.append([(n.lon, n.lat) for n in inner])
        except osmium.InvalidLocationError:
            return
        if not rings or not any(self.inside(lo, la) for lo, la in rings[0]):
            return
        prj = []
        for r in rings:
            pr = []
            for lo, la in r:
                p = project(lo, la)
                if not pr or pr[-1] != p:
                    pr.append(p)
            if len(pr) >= 3:
                prj.append(pr)
        if not prj:
            return
        outer = prj[0]
        cx = sum(p[0] for p in outer) // len(outer)
        cy = sum(p[1] for p in outer) // len(outer)
        if kind == -1:
            pts = outer[:-1] if outer[0] == outer[-1] else outer
            if len(pts) >= 3:
                t = self.tile(cx // TILE, cy // TILE)
                lk = label_kind(tags) if name else 0
                nm = t.name(name[:24]) if name and not DONG.match(name) and lk in (L_BUILDING, L_APART) else 0xFFFF
                t.buildings += struct.pack('>HH', nm, len(pts))
                self.put_points(t.buildings, pts, (cx // TILE) * TILE, (cy // TILE) * TILE)
                t.nb += 1
                self.count['building'] += 1
            if name and len(tags) >= 2:
                lk = label_kind(tags)
                if lk and lk != L_BUILDING and lk != L_APART:
                    self.add_label(lk, name, (cx, cy))
            return
        if kind > 0:
            tol = 120 if kind == FOREST else 60
            prj = [simplify(r, tol) for r in prj]
            xs = [p[0] for r in prj for p in r]
            ys = [p[1] for r in prj for p in r]
            for tx in range(min(xs) // TILE, max(xs) // TILE + 1):
                for ty in range(min(ys) // TILE, max(ys) // TILE + 1):
                    m = 64
                    x0, y0 = tx * TILE - m, ty * TILE - m
                    x1, y1 = (tx + 1) * TILE + m, (ty + 1) * TILE + m
                    cut = []
                    for r in prj:
                        rx = [p[0] for p in r]
                        ry = [p[1] for p in r]
                        if max(rx) < x0 or min(rx) > x1 or max(ry) < y0 or min(ry) > y1:
                            continue
                        c = r if (min(rx) >= x0 and max(rx) <= x1 and min(ry) >= y0 and max(ry) <= y1) \
                            else clip_ring(r, x0, y0, x1, y1)
                        if len(c) >= 3 and len(c) < 65535:
                            cut.append(c)
                    if not cut:
                        continue
                    t = self.tile(tx, ty)
                    t.areas += struct.pack('>BB', kind, min(255, len(cut)))
                    for c in cut[:255]:
                        t.areas += struct.pack('>H', len(c))
                        self.put_points(t.areas, c, tx * TILE, ty * TILE)
                    t.na += 1
            self.count['area'] += 1
        if name:
            lk = label_kind(tags)
            if lk in (L_PARK, L_SCHOOL, L_HOSPITAL, L_APART, L_PUBLIC, L_MALL):
                self.add_label(lk, name, (cx, cy), 1 if lk == L_APART else 0)


def tile_bytes(t):
    b = bytearray([1])
    b += struct.pack('>H', len(t.names))
    for s in t.names:
        e = s.encode('utf-8')[:65535]
        b += struct.pack('>H', len(e)) + e
    for n, part in ((t.na, t.areas), (t.nr, t.roads), (t.nb, t.buildings), (t.nl, t.labels)):
        b += struct.pack('>I', n)
        b += part
    return zlib.compress(bytes(b), 6)


def main():
    ap = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    ap.add_argument('--pbf', required=True)
    ap.add_argument('--out', required=True)
    ap.add_argument('--bbox', help='경도,위도,경도,위도')
    a = ap.parse_args()
    bbox = [float(v) for v in a.bbox.split(',')] if a.bbox else None
    t0 = time.time()
    h = Builder(bbox)
    h.apply_file(a.pbf, locations=True, idx='flex_mem')
    print('읽기 %.0f초 · 도로 %d · 건물 %d · 면 %d · 이름 %d · 타일 %d' % (
        time.time() - t0, h.count['road'], h.count['building'], h.count['area'], h.count['label'], len(h.tiles)))
    keys = sorted(h.tiles)
    meta = json.dumps({
        'source': os.path.basename(a.pbf), 'built': time.strftime('%Y-%m-%d'),
        'bbox': bbox, 'attribution': '© OpenStreetMap contributors', 'zoom': ZOOM,
    }, ensure_ascii=False).encode('utf-8')
    head = b'K8M2' + struct.pack('>HBBIH', 1, ZOOM, BITS, len(keys), len(meta)) + meta
    index_size = len(keys) * 20
    tmp = a.out + '.tmp'
    with open(tmp, 'wb') as f:
        f.write(head)
        f.write(b'\0' * index_size)
        index = bytearray()
        pos = len(head) + index_size
        for k in keys:
            blob = tile_bytes(h.tiles[k])
            f.write(blob)
            index += struct.pack('>iiqi', k[0], k[1], pos, len(blob))
            pos += len(blob)
            h.tiles[k] = None
        f.seek(len(head))
        f.write(index)
    os.replace(tmp, a.out)
    print('저장 %s  %.1f MB  (%.0f초)' % (a.out, os.path.getsize(a.out) / 1048576, time.time() - t0))


if __name__ == '__main__':
    sys.exit(main())

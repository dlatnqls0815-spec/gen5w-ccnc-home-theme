#!/usr/bin/env python3
"""오픈스트리트맵(OSM) .pbf → K8 홈 2D 지도 묶음(k8map2d.pack).

홈 지도 칸을 순정 3D 대신 직접 그리는 시험(docs/홈지도-2D-연구.md)용 지도 자료를 만든다.
앱(Map2dData.java)이 이 파일 하나만 읽는다. 도로·건물·건물명·공원·물·철도와 주요 장소 이름을 담는다.
이름 없는 건물은 안에 든 가게·사무실 점 하나를 건물 이름으로 올린다(1.0.59).

준비(한 번):
  python -m venv %LOCALAPPDATA%\\k8-tools\\mapenv && %LOCALAPPDATA%\\k8-tools\\mapenv\\Scripts\\pip install osmium
  한국 전체 OSM: https://download.geofabrik.de/asia/south-korea-latest.osm.pbf
쓰는 법:
  <mapenv>\\Scripts\\python tools/map2d_build.py --pbf south-korea-latest.osm.pbf --out k8map2d.pack
  --bbox 126.96,37.555,126.99,37.575  (경도,위도,경도,위도 — 일부 지역만, 시험·용량 줄이기)
지도 자료 © OpenStreetMap contributors (ODbL). 화면 오른쪽 아래에 표시한다.

파일 형식(빅엔디안, Map2dData.java 와 같아야 함):
  "K8M2" u16 판(1~3) u8 타일줌 u8 좌표비트(31) u32 타일수 u16 메타길이 메타(JSON UTF-8)
  색인: 타일수 × (i32 tx, i32 ty, i64 위치, i32 길이)  — (tx,ty) 순 정렬
  타일: zlib 압축. 좌표는 세계를 2^31 로 나눈 메르카토르 정수. 점은 지그재그 가변 길이 정수로
        첫 점은 타일 원점, 다음 점은 앞 점과의 차이.
    u8 판=3, u32 roadsOffset(판≥2), u16 글자수 × (u16 길이, UTF-8)
    u32 면수 × (u8 종류, u8 고리수, 고리마다 u16 점수 + 점)
    u32 도로수 × (i32 조각번호, u8 등급, u8 표시(bit0 터널, bit1 다리, bit2 일방, bit3 진출입로, bit4..7 차로수 0..15), u16 이름(0xFFFF 없음), u16 점수 + 점)
    [판≥3] u16 회전제한수 × (i32 진입조각, i32 진출조각, u8 종류(bit0: 0=금지/1=유일허용, bit1..3: 1=좌/2=우/3=직/4=U턴/5=기타), varint viaDx, varint viaDy)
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
import zipfile
import zlib

try:
    import osmium
    _OSMIUM_BASE = osmium.SimpleHandler
except ImportError:
    osmium = None
    _OSMIUM_BASE = object

ZOOM = 15
BITS = 31
WORLD = 1 << BITS
TILE = WORLD >> ZOOM          # 65536 단위 ≈ 위도 37도에서 977 m
MERC_MAX = 20037508.342789244 # EPSG:3857 반세계 폭(m)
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
LINK_HW = {'motorway_link', 'trunk_link', 'primary_link', 'secondary_link', 'tertiary_link'}
F_TUNNEL, F_BRIDGE, F_ONEWAY, F_LINK = 1, 2, 4, 8
# 회전 제한 종류: bit0 = 0(NO 금지) / 1(ONLY 유일허용), bit1..3 = 세부 코드
REST_KIND_MAP = {
    'no_left_turn': (1 << 1) | 0,
    'no_right_turn': (2 << 1) | 0,
    'no_straight_on': (3 << 1) | 0,
    'no_u_turn': (4 << 1) | 0,
    'no_entry': (5 << 1) | 0,
    'only_left_turn': (1 << 1) | 1,
    'only_right_turn': (2 << 1) | 1,
    'only_straight_on': (3 << 1) | 1,
    'only_u_turn': (4 << 1) | 1,
}
RAIL_CLASS, WATERLINE_CLASS = 8, 9
# 면 종류
WATER, PARK, FOREST = 1, 2, 3
# 이름표 종류
L_HOSPITAL, L_SCHOOL, L_PARK, L_PUBLIC, L_STATION, L_APART, L_MALL, L_BUILDING, L_OTHER, L_PLACE = range(1, 11)
PRIO = {L_STATION: 9, L_HOSPITAL: 8, L_SCHOOL: 7, L_PARK: 7, L_PUBLIC: 6, L_MALL: 6, L_APART: 5,
        L_BUILDING: 4, L_OTHER: 3, L_PLACE: 2}
DONG = re.compile(r'^[0-9A-Za-z\-]{1,6}\s*동?$|^제?\d+\s*(동|호|층)$')
# 건물 윤곽 단순화 허용 오차(단위 좌표, 1 m ≈ 67). 25 ≈ 0.37 m — 가장 큰 축척(2 px/m)에서도 1픽셀 미만.
BLDG_TOL = 25
# 이름 없는 건물 안의 가게·사무실(L_OTHER) 점을 건물 이름으로 올릴 때 찾는 격자(단위 좌표 2^12 ≈ 61 m)
POI_CELL = 12
# 건물 이름으로 쓰기엔 뜻이 없는 시설(그대로 작은 이름표로만 둠)
POI_SKIP = {'parking', 'parking_entrance', 'parking_space', 'bicycle_parking', 'motorcycle_parking', 'atm',
            'vending_machine', 'bench', 'toilets', 'telephone', 'post_box', 'waste_basket', 'waste_disposal',
            'recycling', 'charging_station', 'shelter', 'drinking_water', 'fountain', 'taxi', 'bus_station',
            'fuel', 'car_wash', 'smoking_area', 'loading_dock', 'entrance'}
# 건물 이름으로 올리면 오히려 헷갈리는 흔한 시설 이름
POI_GENERIC = re.compile(r'^(관리사무소|관리실|경비실|관리동|주차장|화장실|매표소|안내소|출입구|정문|후문|입구)$|(ATM|atm)$')


def project(lon, lat):
    s = math.sin(math.radians(max(-85.0, min(85.0, lat))))
    x = (lon + 180.0) / 360.0
    y = 0.5 - math.log((1 + s) / (1 - s)) / (4 * math.pi)
    return int(round(x * WORLD)), int(round(y * WORLD))


def merc3857_to_unit(mx, my):
    x = (mx + MERC_MAX) / (2.0 * MERC_MAX) * WORLD
    y = (MERC_MAX - my) / (2.0 * MERC_MAX) * WORLD
    return (0 if x < 0 else WORLD if x > WORLD else int(round(x)),
            0 if y < 0 else WORLD if y > WORLD else int(round(y)))


def ring_area2(pts):
    """닫힌 다각형의 부호 있는 면적×2 (신발끈 공식)."""
    n = len(pts)
    if n < 3:
        return 0
    s = 0
    px, py = pts[-1]
    for x, y in pts:
        s += px * y - x * py
        px, py = x, y
    return s


def simplify_closed(pts, tol):
    if len(pts) < 6 or tol <= 0:
        return pts
    res = simplify(pts + [pts[0]], tol)
    if len(res) >= 2 and res[0] == res[-1]:
        res = res[:-1]
    return res if len(res) >= 3 else pts


def zz(v):
    return (v << 1) ^ (v >> 63)


def varint(out, v):
    v = zz(v)
    while v >= 0x80:
        out.append((v & 0x7F) | 0x80)
        v >>= 7
    out.append(v)


def poi_score(tags):
    """건물 대표로 올릴 만한 정도(높을수록). 0 이면 후보 아님."""
    g = tags.get
    a, t = g('amenity'), g('tourism')
    if a in POI_SKIP or t in ('information', 'viewpoint', 'picnic_site') or g('entrance'):
        return 0
    if t in ('hotel', 'museum', 'gallery', 'attraction', 'motel') or \
            a in ('cinema', 'theatre', 'arts_centre', 'place_of_worship', 'conference_centre', 'events_venue'):
        return 3
    if g('office') or a in ('bank', 'dentist', 'doctors', 'pharmacy', 'veterinary', 'social_facility', 'studio'):
        return 2
    return 1


def point_in_ring(x, y, ring):
    inside = False
    px, py = ring[-1]
    for qx, qy in ring:
        if (qy > y) != (py > y) and x < (px - qx) * (y - qy) / (py - qy) + qx:
            inside = not inside
        px, py = qx, qy
    return inside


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


# ---- 1.0.77 소상공인시장진흥공단 상가(상권)정보(공공데이터포털, 이용허락 제한 없음) ----
# 칸: 1 상호명 · 3 대분류코드 · 8 소분류명 · 29 건물관리번호 · 30 건물명 · 35 층정보 · 37 경도 · 38 위도
SG_NAME, SG_CAT, SG_SUB, SG_BID, SG_BNAME, SG_FLOOR, SG_LON, SG_LAT = 1, 3, 8, 29, 30, 35, 37, 38
# 건물명 칸에 건물 이름이 아닌 자리 설명이 많이 들어 있다(일부·우측·1~2층·명칭없음 …)
SG_JUNK = re.compile(r'일부|좌측|우측|왼쪽|오른쪽|가운데|코너|전체|전부|명칭|없음|미상|주건축물|외관|부속|'
                     r'동쪽|서쪽|남쪽|북쪽|동편|서편|남측|북측|동측|서측|안쪽|옥탑|필지|'
                     r'^지상|^지하|^지층|층$|^\d+\s*~|^[0-9A-Za-z가-힣]?\s*(동|호|호실)$|^(주|부|제)?\s*\d*\s*동$|'
                     r'^내?제\s*\d*$|^[A-Za-z]{1,2}$|(중앙|중간|상가|좌|우)호$|'
                     # 1.0.79 검수: "출구외·홈플러스내·계단옆·입구쪽·죄측" 같은 자리 설명, "아빌딩·산상가" 같은 잘린 이름
                     r'(옆|앞|뒤|측|쪽|입구|구내|사이|편|편호|쪽호)$|외$|부분|^일원$|^일대$|^앞쪽|^뒤쪽|'
                     r'(마트|플러스|슈퍼|시장|역|역사|센터|단지|클럽|건물|시설|터미널|장|코트|휴게소|쇼핑|상가|골목|조선|해양|칼텍스|탕)내$|'
                     r'^[가-힣](빌딩|상가|시장)$|^(제이|에스|에프|엠|케이|비|씨|디)$')
SG_GENERIC = re.compile(r'^(상가|점포|사무실|사무소|창고|건물|주택|단독주택|다가구주택|다세대주택|연립주택|공동주택|'
                        r'근린생활시설|근린시설|제[12]종근린생활시설|공장|빌라|아파트|오피스텔|주상복합|상가동|관리동|'
                        r'본관|별관|신관|구관|본동|본건물|가건물|컨테이너|비닐하우스|하우스|축사|기숙사|숙소|'
                        r'업무시설|판매시설|숙박시설|의료시설|종교시설|운동시설|위락시설|교육연구시설|시장|중앙|타워|현대|'
                        r'빌딩|맨션|타운|프라자|플라자|상가건물|근생|사무동|단독|중간|일층|별관|칸|실|내|산|블럭|소매점|음식점|'
                        r'주유소|주식|제상가|일부분|중일부|내제|제비|에이|종합상가|공구상가|아울렛|타워빌딩|상가내|단지내)$')
# 가게 이름표로 낼 업종(1층·층 모름만): 보건의료·숙박 > 소매·음식 > 예술·스포츠. 부동산·수리·교육·사무는 뺀다
SG_CAT_SCORE = {'Q1': 3, 'I1': 3, 'G2': 2, 'I2': 2, 'R1': 1}
# 가게 이름표 솎기 격자(단위 좌표 2^11 ≈ 30 m 에 하나)
SG_CELL = 11


def sangga_ok_building(name):
    name = name.strip()
    return len(name) >= 2 and not SG_JUNK.search(name) and not SG_GENERIC.match(name) and not DONG.match(name)


def load_sangga(path, bbox):
    """상가정보 zip(시도별 CSV) → (건물: {관리번호: [이름, x합, y합, 가게 수]}, 가게: {격자: [점수, 이름, x, y]})."""
    import zipfile
    import io as _io
    import csv
    bld, shops = {}, {}
    rows = 0
    z = zipfile.ZipFile(path)
    for info in z.infolist():
        if not info.filename.lower().endswith('.csv'):
            continue
        with z.open(info) as f:
            r = csv.reader(_io.TextIOWrapper(f, encoding='utf-8-sig', newline=''))
            next(r, None)
            for row in r:
                if len(row) <= SG_LAT:
                    continue
                try:
                    lon, lat = float(row[SG_LON]), float(row[SG_LAT])
                except ValueError:
                    continue
                if bbox and not (bbox[0] <= lon <= bbox[2] and bbox[1] <= lat <= bbox[3]):
                    continue
                rows += 1
                x, y = project(lon, lat)
                bn = row[SG_BNAME].strip()
                if bn and row[SG_BID] and sangga_ok_building(bn):
                    b = bld.get(row[SG_BID])
                    if b is None:
                        bld[row[SG_BID]] = [bn[:24], x, y, 1]
                    else:
                        b[1] += x
                        b[2] += y
                        b[3] += 1
                fl = row[SG_FLOOR].strip()
                sc = SG_CAT_SCORE.get(row[SG_CAT], 0)
                nm = row[SG_NAME].strip()
                if not sc or fl not in ('', '1') or len(nm) < 2 or DONG.match(nm) or POI_GENERIC.search(nm):
                    continue
                if row[SG_SUB] in ('편의점', '약국', '카페', '의원', '치과 의원', '한의원'):
                    sc += 1
                if fl == '1':
                    sc += 1
                cell = (x >> SG_CELL, y >> SG_CELL)
                old = shops.get(cell)
                if old is None or sc > old[0] or sc == old[0] and len(nm) < len(old[1]):
                    shops[cell] = [sc, nm[:24], x, y]
    print('상가정보 %d곳 · 이름 있는 건물 %d · 가게 이름표 후보 %d' % (rows, len(bld), len(shops)))
    return bld, shops


class Tile:
    __slots__ = ('names', 'name_ix', 'areas', 'roads', 'rests', 'buildings', 'labels', 'na', 'nr', 'nrest', 'nb', 'nl')

    def __init__(self):
        self.names, self.name_ix = [], {}
        self.areas, self.roads, self.rests, self.buildings, self.labels = bytearray(), bytearray(), bytearray(), bytearray(), bytearray()
        self.na = self.nr = self.nrest = self.nb = self.nl = 0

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


def _parse_int_lane(val):
    if not val:
        return 0
    s = val.split(';')[0].split(',')[0].strip()
    try:
        v = int(round(float(s)))
        return 0 if v <= 0 else (15 if v > 15 else v)
    except ValueError:
        return 0


def parse_lanes(tags, oneway, reversed_ow):
    """OSM lanes 태그 → 0(미지정) 또는 1..15. lanes 가 없으면 lanes:forward/backward 로 보강."""
    v = _parse_int_lane(tags.get('lanes'))
    if v > 0:
        return v
    fwd = _parse_int_lane(tags.get('lanes:forward'))
    bwd = _parse_int_lane(tags.get('lanes:backward'))
    if oneway:
        return bwd if reversed_ow else fwd
    if fwd > 0 and bwd > 0:
        return min(15, fwd + bwd)
    return 0


class RestrictionScanner(_OSMIUM_BASE):
    """Pre-pass: OSM type=restriction 릴레이션만 빠르게 수집(~4초, locations 불필요)."""
    def __init__(self):
        super().__init__()
        self.restrictions = []   # (from_wid, via_nid, to_wid, kind)
        self.needed_ways = set()
        self.needed_vias = set()
        self.total_rel = 0

    def relation(self, r):
        if r.tags.get('type') != 'restriction':
            return
        self.total_rel += 1
        rv = r.tags.get('restriction') or r.tags.get('restriction:motorcar') or r.tags.get('restriction:motor_vehicle')
        kind = REST_KIND_MAP.get(rv)
        if kind is None:
            return
        exc = (r.tags.get('except') or '').lower()
        if 'motorcar' in exc or 'motor_vehicle' in exc:
            return
        fws, tws, vns, vws = [], [], [], []
        for m in r.members:
            if m.role == 'from' and m.type == 'w':
                fws.append(m.ref)
            elif m.role == 'to' and m.type == 'w':
                tws.append(m.ref)
            elif m.role == 'via':
                if m.type == 'n':
                    vns.append(m.ref)
                elif m.type == 'w':
                    vws.append(m.ref)
        if len(fws) != 1 or len(tws) != 1 or vws or len(vns) > 1:
            return
        vn = vns[0] if vns else 0
        self.restrictions.append((fws[0], vn, tws[0], kind))
        self.needed_ways.add(fws[0])
        self.needed_ways.add(tws[0])
        if vn:
            self.needed_vias.add(vn)


class Builder(_OSMIUM_BASE):
    def __init__(self, bbox, rest_scanner=None, roads_only=False, drop_pedestrian=False):
        super().__init__()
        self.tiles = {}
        self.bbox = bbox
        self.roads_only = roads_only
        self.drop_pedestrian = drop_pedestrian
        self.chunk_id = 0
        self.count = {'road': 0, 'road_chunks': 0, 'link_roads': 0, 'lane_roads': 0, 'rest_in': 0, 'rest_out': 0,
                      'rest_no': 0, 'rest_only': 0,
                      'building': 0, 'area': 0, 'label': 0, 'promoted': 0, 'bldg_pts_in': 0, 'bldg_pts_out': 0}
        self.needed_ways = rest_scanner.needed_ways if rest_scanner else set()
        self.raw_rests = rest_scanner.restrictions if rest_scanner else []
        self.way_chunks = {}   # way_id -> [(cid, oneway, [(nid, x, y), ...]), ...]
        # 작은 가게·사무실 점: 이름 없는 건물 이름으로 올릴 수 있어 끝(flush_pois)까지 미룬다
        self.poi = []          # [이름, x, y, 점수, 쓰임]
        self.poi_grid = {}     # (x>>POI_CELL, y>>POI_CELL) → poi 번호 목록
        # 이름표가 따로 나가는 중요 장소(병원·관공서·큰 가게 등) 점: 그 건물엔 가게 이름을 올리지 않는다
        self.major_grid = {}
        # 1.0.77 상가정보 건물 이름(관리번호별 가게 위치 평균): [이름, x, y, 가게 수, 쓰임]
        self.sg_bld = []
        self.sg_grid = {}
        self.sg_shops = {}
        self.label_near = set()   # (이름, x>>13, y>>13): 1.0.79 상가정보 건물 점 이름이 이웃 칸의 같은 이름과 겹치지 않게
        self.label_keys = set()   # (이름, x>>12, y>>12): 같은 자리 같은 이름 이름표 겹침 막기

    def set_sangga(self, bld, shops):
        for name, sx, sy, n in bld.values():
            x, y = sx // n, sy // n
            self.sg_grid.setdefault((x >> POI_CELL, y >> POI_CELL), []).append(len(self.sg_bld))
            self.sg_bld.append([name, x, y, n, False])
        self.sg_shops = shops

    def sangga_in(self, ring, mark_only=False):
        """건물 윤곽 안의 상가정보 건물 이름(가게가 가장 많은 것). mark_only 면 쓰인 것으로 표시만(이미 이름 있는 건물)."""
        if not self.sg_grid:
            return None
        xs = [q[0] for q in ring]
        ys = [q[1] for q in ring]
        x0, x1, y0, y1 = min(xs), max(xs), min(ys), max(ys)
        best = None
        for cx in range(x0 >> POI_CELL, (x1 >> POI_CELL) + 1):
            for cy in range(y0 >> POI_CELL, (y1 >> POI_CELL) + 1):
                for i in self.sg_grid.get((cx, cy), ()):
                    q = self.sg_bld[i]
                    if q[4] or not (x0 <= q[1] <= x1 and y0 <= q[2] <= y1) or not point_in_ring(q[1], q[2], ring):
                        continue
                    q[4] = True
                    if best is None or q[3] > best[3]:
                        best = q
        if best is None or mark_only:
            return None
        self.count['sg_bld_footprint'] = self.count.get('sg_bld_footprint', 0) + 1
        return best[0]

    def flush_sangga(self):
        """윤곽에 못 붙은 상가정보 건물 이름은 점 이름표로(같은 이름은 약 120 m 안에 하나), 가게는 작은 이름표로."""
        seen = set()
        for name, x, y, n, used in sorted(self.sg_bld, key=lambda q: -q[3]):
            if used:
                continue
            key = (name, x >> 13, y >> 13)
            if key in seen:
                continue
            # 1.0.79: OSM·윤곽 이름표에 이미 같은 이름이 둘레(약 120 m 칸 3×3)에 있으면 또 안 넣음(같은 아파트 이름 두 번)
            if any((name, key[1] + i, key[2] + j) in self.label_near for i in (-1, 0, 1) for j in (-1, 0, 1)):
                self.count['sg_bld_dup'] = self.count.get('sg_bld_dup', 0) + 1
                continue
            seen.add(key)
            self.add_label(L_APART if '아파트' in name else L_BUILDING, name, (x, y), 1 if '아파트' in name else 0)
            self.count['sg_bld_label'] = self.count.get('sg_bld_label', 0) + 1
        for sc, name, x, y in self.sg_shops.values():
            if (name, x >> 12, y >> 12) in self.label_keys:
                continue
            self.add_label(L_OTHER, name, (x, y))
            self.count['sg_shop'] = self.count.get('sg_shop', 0) + 1
        self.sg_bld, self.sg_grid, self.sg_shops = [], {}, {}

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
        if cls == 7 and (tags.get('area') == 'yes' or self.drop_pedestrian):
            return
        track_rest = (cls <= 6 and w.id in self.needed_ways)
        try:
            if track_rest:
                ll = [(n.ref, n.lon, n.lat) for n in w.nodes]
            else:
                ll = [(0, n.lon, n.lat) for n in w.nodes]
        except osmium.InvalidLocationError:
            return
        if len(ll) < 2 or not any(self.inside(lo, la) for _, lo, la in ll):
            return
        pts = []
        nids = [] if track_rest else None
        for nid, lo, la in ll:
            p = project(lo, la)
            if not pts or pts[-1] != p:
                pts.append(p)
                if track_rest:
                    nids.append(nid)
        if len(pts) < 2:
            return
        # 일방: oneway=yes/1/true, 고속도로, 회전교차로(junction=roundabout·circular 는 따로 안 써도 일방).
        # oneway=-1 은 그린 방향의 반대로 다니는 일방이라 점 순서를 뒤집어 담는다(1.0.57, 네온 검토: 경로선이 역주행 길로 빠지지 않게).
        ow = tags.get('oneway')
        reversed_ow = (ow == '-1' and cls < RAIL_CLASS)
        if reversed_ow:
            pts.reverse()
            if track_rest:
                nids.reverse()
        oneway = ow in ('yes', '1', 'true', '-1') or (ow != 'no' and (hw in ('motorway', 'motorway_link')
                                                                     or tags.get('junction') in ('roundabout', 'circular')))
        is_link = (hw in LINK_HW)
        lanes = parse_lanes(tags, oneway, reversed_ow) if cls < RAIL_CLASS else 0
        flags = (F_TUNNEL if tags.get('tunnel') not in (None, 'no') or tags.get('layer', '0').startswith('-') and tags.get('covered') == 'yes' else 0) \
            | (F_BRIDGE if tags.get('bridge') not in (None, 'no') else 0) \
            | (F_ONEWAY if oneway and cls < RAIL_CLASS else 0) \
            | (F_LINK if is_link and cls < RAIL_CLASS else 0) \
            | ((lanes & 0x0F) << 4)
        if is_link and cls < RAIL_CLASS:
            self.count['link_roads'] += 1
        if lanes > 0 and cls < RAIL_CLASS:
            self.count['lane_roads'] += 1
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
            sub = pts[start:end + 1]
            cid = self.add_road(sub, cls, flags, name)
            if track_rest:
                self.way_chunks.setdefault(w.id, []).append((cid, oneway, list(zip(nids[start:end + 1], sub))))
            start = end
        self.count['road'] += 1

    def add_road(self, pts, cls, flags, name):
        cid = self.chunk_id
        self.chunk_id += 1
        self.count['road_chunks'] += 1
        xs = [p[0] for p in pts]
        ys = [p[1] for p in pts]
        for tx in range(min(xs) // TILE, max(xs) // TILE + 1):
            for ty in range(min(ys) // TILE, max(ys) // TILE + 1):
                t = self.tile(tx, ty)
                b = t.roads
                b += struct.pack('>iBBHH', cid, cls, flags, t.name(name), len(pts))
                self.put_points(b, pts, tx * TILE, ty * TILE)
                t.nr += 1
        return cid

    def flush_restrictions(self):
        """수집된 OSM 회전 제한을 (fromRoadId, toRoadId, viaX, viaY, kind) 로 매칭해 교차점 타일에 기록."""
        if not self.raw_rests:
            return
        self.count['rest_in'] = len(self.raw_rests)
        seen = set()
        for fw, via_nid, tw, kind in self.raw_rests:
            fchunks = self.way_chunks.get(fw)
            tchunks = self.way_chunks.get(tw)
            if not fchunks or not tchunks:
                continue
            if via_nid == 0:
                fnids = {nid for _, _, np in fchunks for nid, _ in np if nid}
                tnids = {nid for _, _, np in tchunks for nid, _ in np if nid}
                common = fnids & tnids
                if len(common) != 1:
                    continue
                via_nid = next(iter(common))
            # from 조각: via 로 진입할 수 있는 조각 (일방이면 첫 점 idx==0 제외)
            fcands = []
            for cid, ow, npts in fchunks:
                for idx, (nid, pt) in enumerate(npts):
                    if nid == via_nid:
                        if not ow or idx > 0:
                            fcands.append((cid, pt[0], pt[1]))
                        break
            if not fcands:
                continue
            # to 조각: via 에서 진출할 수 있는 조각 (일방이면 끝점 idx==len-1 제외)
            tcands = []
            for cid, ow, npts in tchunks:
                nlen = len(npts)
                for idx, (nid, pt) in enumerate(npts):
                    if nid == via_nid:
                        if not ow or idx < nlen - 1:
                            tcands.append((cid, pt[0], pt[1]))
                        break
            if not tcands:
                continue
            is_uturn = ((kind >> 1) == 4)
            for fcid, vx, vy in fcands:
                tx, ty = vx // TILE, vy // TILE
                ox, oy = tx * TILE, ty * TILE
                t = self.tile(tx, ty)
                for tcid, _, _ in tcands:
                    if fcid == tcid and not is_uturn:
                        continue
                    key = (fcid, tcid, vx, vy, kind)
                    if key in seen:
                        continue
                    seen.add(key)
                    if t.nrest >= 65535:
                        continue
                    t.rests += struct.pack('>iiB', fcid, tcid, kind)
                    varint(t.rests, vx - ox)
                    varint(t.rests, vy - oy)
                    t.nrest += 1
                    self.count['rest_out'] += 1
                    if kind & 1:
                        self.count['rest_only'] += 1
                    else:
                        self.count['rest_no'] += 1
        self.way_chunks.clear()
        self.raw_rests = []

    # ---- 장소 이름(점) ----
    def node(self, n):
        if self.roads_only:
            return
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
        p = project(lon, lat)
        cell = (p[0] >> POI_CELL, p[1] >> POI_CELL)
        if kind == L_OTHER and not DONG.match(name) and not POI_GENERIC.search(name):
            sc = poi_score(tags)
            if sc:
                self.poi_grid.setdefault(cell, []).append(len(self.poi))
                self.poi.append([name, p[0], p[1], sc, False])
                return
        elif kind != L_PLACE:
            self.major_grid.setdefault(cell, []).append(p)
        self.add_label(kind, name, p)

    def promote_poi(self, ring):
        """이름 없는 건물(투영 바깥 고리) 안의 가게·사무실 점 하나를 건물 이름으로. 고른 점은 따로 이름표를 안 낸다.
        하나뿐이거나 점수가 가장 높은 것이 하나일 때만(같은 급 가게가 여럿인 상가는 건물 이름을 짐작하지 않음).
        중요 장소 점이 이미 들어 있으면 그 이름표가 건물 이름 노릇을 하므로 올리지 않는다."""
        if not self.poi_grid:
            return None
        xs = [q[0] for q in ring]
        ys = [q[1] for q in ring]
        x0, x1, y0, y1 = min(xs), max(xs), min(ys), max(ys)
        found = []
        for cx in range(x0 >> POI_CELL, (x1 >> POI_CELL) + 1):
            for cy in range(y0 >> POI_CELL, (y1 >> POI_CELL) + 1):
                for mp in self.major_grid.get((cx, cy), ()):
                    if x0 <= mp[0] <= x1 and y0 <= mp[1] <= y1 and point_in_ring(mp[0], mp[1], ring):
                        return None
                for i in self.poi_grid.get((cx, cy), ()):
                    q = self.poi[i]
                    if not q[4] and x0 <= q[1] <= x1 and y0 <= q[2] <= y1 and point_in_ring(q[1], q[2], ring):
                        found.append(i)
        if not found:
            return None
        found.sort(key=lambda i: (-self.poi[i][3], len(self.poi[i][0])))
        if len(found) > 1 and self.poi[found[0]][3] == self.poi[found[1]][3]:
            return None
        q = self.poi[found[0]]
        q[4] = True
        self.count['promoted'] += 1
        return q[0]

    def flush_pois(self):
        """건물 이름으로 쓰이지 않은 가게·사무실 점은 예전처럼 작은 이름표(L_OTHER)로."""
        for name, x, y, sc, used in self.poi:
            if not used:
                self.add_label(L_OTHER, name, (x, y))
        self.poi, self.poi_grid, self.major_grid = [], {}, {}

    def add_label(self, kind, name, p, boost=0):
        if DONG.match(name):
            return
        t = self.tile(p[0] // TILE, p[1] // TILE)
        t.labels += struct.pack('>BBH', kind, min(15, PRIO.get(kind, 1) + boost), t.name(name[:24]))
        self.put_points(t.labels, [p], (p[0] // TILE) * TILE, (p[1] // TILE) * TILE)
        t.nl += 1
        self.count['label'] += 1
        self.label_keys.add((name, p[0] >> 12, p[1] >> 12))
        self.label_near.add((name, p[0] >> 13, p[1] >> 13))

    # ---- 건물·물·공원(면) ----
    def area(self, a):
        if self.roads_only:
            return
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
                if nm == 0xFFFF and not name:
                    sname = self.sangga_in(pts)
                    if sname:
                        nm = t.name(sname)
                else:   # 지도에 이미 이름이 있는 건물: 안의 상가정보 이름은 따로 안 냄
                    self.sangga_in(pts, mark_only=True)
                if nm == 0xFFFF and not name:
                    pname = self.promote_poi(pts)
                    if pname:
                        nm = t.name(pname[:24])
                self.count['bldg_pts_in'] += len(pts)
                pts = simplify_closed(pts, BLDG_TOL)
                self.count['bldg_pts_out'] += len(pts)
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


def _open_shp_stream(path):
    """ESRI .shp 스트림 열기(.shp 파일, .zip 아카이브, 또는 .shp 가 들어 있는 폴더 모두 지원)."""
    if os.path.isdir(path):
        for root, _, files in os.walk(path):
            for fn in sorted(files):
                if fn.lower().endswith('.shp'):
                    p = os.path.join(root, fn)
                    return open(p, 'rb'), None, True
        raise FileNotFoundError('폴더 안에 .shp 파일이 없음: ' + path)
    if path.lower().endswith('.zip'):
        zf = zipfile.ZipFile(path, 'r')
        names = [n for n in zf.namelist() if n.lower().endswith('.shp')]
        if not names:
            zf.close()
            raise FileNotFoundError('ZIP 안에 .shp 파일이 없음: ' + path)
        return zf.open(names[0], 'r'), zf, False
    return open(path, 'rb'), None, True


def iter_water_polygons(path, wx0, wy0, wx1, wy1):
    """water-polygons-split-3857 (.shp/.zip)에서 3857 bbox 와 겹치는 Polygon 레코드의 링 목록(단위 좌표)을 yield."""
    stream, owner, seekable = _open_shp_stream(path)
    try:
        hdr = stream.read(100)
        if len(hdr) < 100 or struct.unpack('>i', hdr[0:4])[0] != 9994:
            raise ValueError('ESRI Shapefile 형식이 아님: ' + path)
        while True:
            rh = stream.read(8)
            if len(rh) < 8:
                break
            _, content_words = struct.unpack('>ii', rh)
            nbytes = content_words * 2
            if nbytes < 4:
                if nbytes > 0:
                    stream.read(nbytes)
                continue
            head44 = stream.read(min(44, nbytes))
            rem = nbytes - len(head44)
            shape_type = struct.unpack('<i', head44[0:4])[0]
            if shape_type != 5 or len(head44) < 44:
                if rem > 0:
                    if seekable:
                        stream.seek(rem, 1)
                    else:
                        stream.read(rem)
                continue
            rx0, ry0, rx1, ry1 = struct.unpack('<4d', head44[4:36])
            if rx1 < wx0 or rx0 > wx1 or ry1 < wy0 or ry0 > wy1:
                if rem > 0:
                    if seekable:
                        stream.seek(rem, 1)
                    else:
                        stream.read(rem)
                continue
            num_parts, num_points = struct.unpack('<2i', head44[36:44])
            body = stream.read(rem)
            parts_end = 4 * num_parts
            parts = struct.unpack('<%di' % num_parts, body[:parts_end])
            coords = struct.unpack('<%dd' % (num_points * 2), body[parts_end:parts_end + 16 * num_points])
            rings = []
            for pi in range(num_parts):
                s = parts[pi]
                e = parts[pi + 1] if pi + 1 < num_parts else num_points
                ring = []
                for idx in range(s, e):
                    p = merc3857_to_unit(coords[idx * 2], coords[idx * 2 + 1])
                    if not ring or ring[-1] != p:
                        ring.append(p)
                if len(ring) >= 2 and ring[0] == ring[-1]:
                    ring.pop()
                if len(ring) >= 3:
                    rings.append(ring)
            if rings:
                yield rings
    finally:
        stream.close()
        if owner is not None:
            owner.close()


def expand_tile_pad(tiles, pad):
    """타일 집합의 경계에서 바깥으로 pad 타일(체비쇼프 거리)까지 확장한 허용 타일 집합을 반환."""
    allowed = set(tiles)
    if pad <= 0 or not allowed:
        return allowed
    border = [
        (tx, ty) for (tx, ty) in allowed
        if (tx - 1, ty) not in allowed or (tx + 1, ty) not in allowed
        or (tx, ty - 1) not in allowed or (tx, ty + 1) not in allowed
        or (tx - 1, ty - 1) not in allowed or (tx + 1, ty + 1) not in allowed
        or (tx - 1, ty + 1) not in allowed or (tx + 1, ty - 1) not in allowed
    ]
    max_t = (1 << ZOOM) - 1
    for tx, ty in border:
        x0, x1 = max(0, tx - pad), min(max_t, tx + pad)
        y0, y1 = max(0, ty - pad), min(max_t, ty + pad)
        for nx in range(x0, x1 + 1):
            for ny in range(y0, y1 + 1):
                allowed.add((nx, ny))
    return allowed


def add_water_shp(builder, shp_path, bbox, pad=4):
    """water-polygons-split-3857 바다 폴리곤을 타일별 클립해 AREA_WATER 로 삽입한다."""
    t0 = time.time()
    land_tiles = set(builder.tiles.keys())
    max_t = (1 << ZOOM) - 1
    if bbox is not None:
        bx0, by1 = project(bbox[0], bbox[1])
        bx1, by0 = project(bbox[2], bbox[3])
        tx0, tx1 = max(0, bx0 // TILE - pad), min(max_t, bx1 // TILE + pad)
        ty0, ty1 = max(0, by0 // TILE - pad), min(max_t, by1 // TILE + pad)
        allowed = {(tx, ty) for tx in range(tx0, tx1 + 1) for ty in range(ty0, ty1 + 1)}
    else:
        allowed = expand_tile_pad(land_tiles, pad)
    if not allowed:
        return 0, 0, 0
    min_tx = min(k[0] for k in allowed)
    max_tx = max(k[0] for k in allowed)
    min_ty = min(k[1] for k in allowed)
    max_ty = max(k[1] for k in allowed)
    # 허용 타일 범위 → EPSG:3857 bbox (Y축 반전 주의)
    wx0 = (min_tx * TILE / WORLD) * 2.0 * MERC_MAX - MERC_MAX
    wx1 = ((max_tx + 1) * TILE / WORLD) * 2.0 * MERC_MAX - MERC_MAX
    wy1 = MERC_MAX - (min_ty * TILE / WORLD) * 2.0 * MERC_MAX
    wy0 = MERC_MAX - ((max_ty + 1) * TILE / WORLD) * 2.0 * MERC_MAX

    m = 64
    full_side = TILE + 2 * m
    full_area2 = 2 * full_side * full_side
    full_water = set()
    coast_tiles = set()
    rec_used = 0
    for rings in iter_water_polygons(shp_path, wx0, wy0, wx1, wy1):
        rec_used += 1
        ring_boxes = []
        gmin_x = gmin_y = WORLD
        gmax_x = gmax_y = 0
        for r in rings:
            rx = [p[0] for p in r]
            ry = [p[1] for p in r]
            r0, r1, r2, r3 = min(rx), min(ry), max(rx), max(ry)
            ring_boxes.append((r, r0, r1, r2, r3))
            if r0 < gmin_x: gmin_x = r0
            if r1 < gmin_y: gmin_y = r1
            if r2 > gmax_x: gmax_x = r2
            if r3 > gmax_y: gmax_y = r3
        rtx0 = max(min_tx, gmin_x // TILE)
        rtx1 = min(max_tx, gmax_x // TILE)
        rty0 = max(min_ty, gmin_y // TILE)
        rty1 = min(max_ty, gmax_y // TILE)
        for tx in range(rtx0, rtx1 + 1):
            for ty in range(rty0, rty1 + 1):
                key = (tx, ty)
                if key not in allowed or key in full_water:
                    continue
                x0, y0 = tx * TILE - m, ty * TILE - m
                x1, y1 = (tx + 1) * TILE + m, (ty + 1) * TILE + m
                cut = []
                full_cnt = 0
                for r, rmin_x, rmin_y, rmax_x, rmax_y in ring_boxes:
                    if rmax_x < x0 or rmin_x > x1 or rmax_y < y0 or rmin_y > y1:
                        continue
                    c = r if (rmin_x >= x0 and rmax_x <= x1 and rmin_y >= y0 and rmax_y <= y1) \
                        else clip_ring(r, x0, y0, x1, y1)
                    if len(c) < 3:
                        continue
                    a2 = abs(ring_area2(c))
                    if a2 < 64:
                        continue
                    if a2 >= full_area2 - 1024:
                        full_cnt += 1
                        continue
                    c = simplify_closed(c, 30)
                    if 3 <= len(c) < 65535:
                        cut.append((c, a2))
                # 짝수 개의 전체 사각형(예: 바다 외곽 + 거대 내륙 구멍)은 EVEN_ODD 로 서로 상쇄되므로 제거
                has_full = (full_cnt % 2) == 1
                if not has_full and not cut:
                    continue
                rect = [(x0, y0), (x1, y0), (x1, y1), (x0, y1)]
                if has_full and not cut:
                    # 100% 전체 바다 타일: 사각형 1개만 삽입(압축 ~25바이트)
                    t = builder.tile(tx, ty)
                    t.areas += struct.pack('>BBH', WATER, 1, 4)
                    builder.put_points(t.areas, rect, tx * TILE, ty * TILE)
                    t.na += 1
                    full_water.add(key)
                    continue
                cut.sort(key=lambda item: -item[1])
                rings_out = ([rect] if has_full else []) + [c for c, _ in cut[:254 if has_full else 255]]
                t = builder.tile(tx, ty)
                t.areas += struct.pack('>BB', WATER, len(rings_out))
                for c in rings_out:
                    t.areas += struct.pack('>H', len(c))
                    builder.put_points(t.areas, c, tx * TILE, ty * TILE)
                t.na += 1
                coast_tiles.add(key)
    print('바다 %.1f초 · 레코드 %d · 해안타일 %d · 전체바다타일 %d (pad=%d)' % (
        time.time() - t0, rec_used, len(coast_tiles), len(full_water), pad))
    return rec_used, len(coast_tiles), len(full_water)


def tile_bytes(t):
    """타일 v3 직렬화: u8 ver=3, u32 roadsOffset, names, areas, roads(F_LINK/lanes), restrictions, buildings, labels."""
    b = bytearray(b'\x03\x00\x00\x00\x00')
    b += struct.pack('>H', len(t.names))
    for s in t.names:
        e = s.encode('utf-8')[:65535]
        b += struct.pack('>H', len(e)) + e
    b += struct.pack('>I', t.na) + t.areas
    struct.pack_into('>I', b, 1, len(b))
    b += struct.pack('>I', t.nr) + t.roads
    b += struct.pack('>H', min(65535, t.nrest)) + t.rests
    b += struct.pack('>I', t.nb) + t.buildings
    b += struct.pack('>I', t.nl) + t.labels
    return zlib.compress(bytes(b), 6)


def _skip_varints(data, p, count):
    for _ in range(count):
        while data[p] & 0x80:
            p += 1
        p += 1
    return p


def _read_varint(data, p):
    v = 0
    shift = 0
    while True:
        c = data[p]
        p += 1
        v |= (c & 0x7F) << shift
        if (c & 0x80) == 0:
            break
        shift += 7
    return (v >> 1) ^ -(v & 1), p


def _read_points(data, p, n, ox, oy):
    pts = []
    x, y = ox, oy
    for _ in range(n):
        dx, p = _read_varint(data, p)
        dy, p = _read_varint(data, p)
        x += dx
        y += dy
        pts.append((x, y))
    return pts, p


def _put_points(buf, pts, ox, oy):
    px, py = ox, oy
    for x, y in pts:
        varint(buf, x - px)
        varint(buf, y - py)
        px, py = x, y


def _tile_is_pure_ocean(raw):
    """도로·건물·이름표가 0이고 면이 1개(전체 바다 사각형 4점)뿐인 순수 바다 패딩 타일 판별."""
    if not raw:
        return False
    ver = raw[0]
    p = 5 if ver >= 2 else 1
    ns = struct.unpack_from('>H', raw, p)[0]
    p += 2
    if ns != 0:
        return False
    na = struct.unpack_from('>I', raw, p)[0]
    p += 4
    if na != 1:
        return False
    kind, rings = raw[p], raw[p + 1]
    p += 2
    if kind != WATER or rings != 1:
        return False
    npts = struct.unpack_from('>H', raw, p)[0]
    p += 2
    if npts != 4:
        return False
    p = _skip_varints(raw, p, 8)
    nr = struct.unpack_from('>I', raw, p)[0]
    if nr != 0:
        return False
    p += 4
    if ver >= 3:
        nrest = struct.unpack_from('>H', raw, p)[0]
        if nrest != 0:
            return False
        p += 2
    nb = struct.unpack_from('>I', raw, p)[0]
    nl = struct.unpack_from('>I', raw, p + 4)[0]
    return nb == 0 and nl == 0


def enrich_pack(base_path, pbf_path, dst_path, drop_pedestrian=False):
    """기존 지도팩의 면(바다)·건물(상가)·이름표를 100% 보존하면서 OSM .pbf 에서
    도로(진출입로 F_LINK·차로 수 lanes)와 회전 금지(restrictions)를 추출해 타일 v3 팩을 만든다."""
    if osmium is None:
        raise RuntimeError('osmium module is required for --enrich mode')
    t0 = time.time()
    with open(base_path, 'rb') as f:
        magic = f.read(4)
        if magic != b'K8M2':
            raise ValueError('Not a K8M2 pack: ' + base_path)
        ver, zoom, bits, count, meta_len = struct.unpack('>HBBIH', f.read(10))
        if ver not in (1, 2, 3) or bits != BITS or zoom != ZOOM:
            raise ValueError(f'Unsupported pack header ver={ver} zoom={zoom} bits={bits}')
        src_meta = json.loads(f.read(meta_len).decode('utf-8'))
        bbox = src_meta.get('bbox')
        idx_raw = f.read(count * 20)
        entries = [struct.unpack_from('>iiqi', idx_raw, i * 20) for i in range(count)]

    print('[1/3] OSM 회전 제한 릴레이션 스캔...')
    scanner = RestrictionScanner()
    scanner.apply_file(pbf_path)
    print('  릴레이션 %d건 중 유효 %d건 (참조 도로 %d개, %.1f초)' % (
        scanner.total_rel, len(scanner.restrictions), len(scanner.needed_ways), time.time() - t0))

    t1 = time.time()
    print('[2/3] OSM 도로(진출입로·차로 수)·회전 제한 추출...')
    h = Builder(bbox, rest_scanner=scanner, roads_only=True, drop_pedestrian=drop_pedestrian)
    h.apply_file(pbf_path, locations=True, idx='flex_mem')
    h.flush_restrictions()
    c = h.count
    print('  추출 %.1f초 · 도로 %d(조각 %d) · 진출입로(F_LINK) %d · 차로수(lanes) %d · 회전제한 %d(금지 %d / 유일허용 %d)' % (
        time.time() - t1, c['road'], c['road_chunks'], c['link_roads'], c['lane_roads'],
        c['rest_out'], c['rest_no'], c['rest_only']))

    t2 = time.time()
    print('[3/3] 기존 팩(%d타일)과 v3 병합 저장...' % count)
    meta = dict(src_meta)
    meta['enriched_from'] = os.path.basename(base_path)
    meta['pack_v'] = 3
    meta['features'] = ['link', 'lanes', 'turn_restrictions']
    meta['built'] = time.strftime('%Y-%m-%d')
    meta_bytes = json.dumps(meta, ensure_ascii=False).encode('utf-8')
    head = b'K8M2' + struct.pack('>HBBIH', 3, zoom, bits, count, len(meta_bytes)) + meta_bytes
    index_size = count * 20

    old_roads_total = 0
    new_roads_total = 0
    new_rests_total = 0
    rest_tiles = 0
    tmp = dst_path + '.tmp'
    with open(base_path, 'rb') as in_f, open(tmp, 'wb') as out_f:
        out_f.write(head)
        out_f.write(b'\0' * index_size)
        out_index = bytearray()
        pos = len(head) + index_size

        for tx, ty, off, length in entries:
            in_f.seek(off)
            raw = zlib.decompress(in_f.read(length))
            rver = raw[0]
            p = 5 if rver >= 2 else 1

            ns = struct.unpack_from('>H', raw, p)[0]
            p += 2
            names = []
            name_map = {}
            for i in range(ns):
                sl = struct.unpack_from('>H', raw, p)[0]
                p += 2
                nb_bytes = raw[p:p + sl]
                p += sl
                names.append(nb_bytes)
                if nb_bytes not in name_map:
                    name_map[nb_bytes] = i

            areas_start = p
            if rver >= 2:
                roads_start = struct.unpack_from('>I', raw, 1)[0]
                p = roads_start
            else:
                na = struct.unpack_from('>I', raw, p)[0]
                p += 4
                for _ in range(na):
                    nrings = raw[p + 1]
                    p += 2
                    for _ in range(nrings):
                        npts = struct.unpack_from('>H', raw, p)[0]
                        p += 2
                        p = _skip_varints(raw, p, npts * 2)
                roads_start = p
            areas_raw = raw[areas_start:roads_start]

            # 기존 도로(+v3 회전제한) 건너뛰기
            nr_old = struct.unpack_from('>I', raw, p)[0]
            p += 4
            old_roads_total += nr_old
            for _ in range(nr_old):
                npts = struct.unpack_from('>H', raw, p + 8)[0]
                p += 10
                p = _skip_varints(raw, p, npts * 2)
            if rver >= 3:
                nrest_old = struct.unpack_from('>H', raw, p)[0]
                p += 2
                for _ in range(nrest_old):
                    p += 9
                    p = _skip_varints(raw, p, 2)
            tail_raw = raw[p:]   # buildings + labels 무손실 보존

            # 새 도로 + 회전 제한 조립
            nt = h.tiles.pop((tx, ty), None)
            roads_buf = bytearray()
            nr_new = 0
            nrest_new = 0
            rests_raw = b''
            if nt is not None:
                nr_new = nt.nr
                new_roads_total += nr_new
                nt_names_bytes = [s.encode('utf-8')[:65535] for s in nt.names]
                nt_remap = []
                for nb_bytes in nt_names_bytes:
                    ix = name_map.get(nb_bytes)
                    if ix is None:
                        if len(names) < 0xFFFE:
                            ix = len(names)
                            names.append(nb_bytes)
                            name_map[nb_bytes] = ix
                        else:
                            ix = 0xFFFF
                    nt_remap.append(ix)
                rb = nt.roads
                rp = 0
                for _ in range(nr_new):
                    rid, rcls, rfl, rname, npts = struct.unpack_from('>iBBHH', rb, rp)
                    rp += 10
                    pts_end = _skip_varints(rb, rp, npts * 2)
                    mapped_name = nt_remap[rname] if rname < len(nt_remap) else 0xFFFF
                    roads_buf += struct.pack('>iBBHH', rid, rcls, rfl, mapped_name, npts)
                    roads_buf += rb[rp:pts_end]
                    rp = pts_end
                nrest_new = min(65535, nt.nrest)
                if nrest_new > 0:
                    rest_tiles += 1
                    new_rests_total += nrest_new
                    rests_raw = bytes(nt.rests)

            tb = bytearray(b'\x03\x00\x00\x00\x00')
            tb += struct.pack('>H', len(names))
            for nb_bytes in names:
                tb += struct.pack('>H', len(nb_bytes)) + nb_bytes
            tb += areas_raw
            struct.pack_into('>I', tb, 1, len(tb))
            tb += struct.pack('>I', nr_new) + roads_buf
            tb += struct.pack('>H', nrest_new) + rests_raw
            tb += tail_raw

            blob = zlib.compress(bytes(tb), 6)
            out_f.write(blob)
            out_index += struct.pack('>iiqi', tx, ty, pos, len(blob))
            pos += len(blob)

        out_f.seek(len(head))
        out_f.write(out_index)
    os.replace(tmp, dst_path)

    src_mb = os.path.getsize(base_path) / 1048576.0
    dst_mb = os.path.getsize(dst_path) / 1048576.0
    print('v3 보강 완료 %s (%.2f MB) -> %s (%.2f MB, %+.2f MB / %+.2f%%, 병합 %.1f초, 전체 %.1f초)' % (
        base_path, src_mb, dst_path, dst_mb, dst_mb - src_mb, (dst_mb / max(0.01, src_mb) - 1.0) * 100.0,
        time.time() - t2, time.time() - t0))
    print('  타일도로 %d -> %d | 회전제한 %d건 (%d타일) | 미매핑 도로타일 %d' % (
        old_roads_total, new_roads_total, new_rests_total, rest_tiles, len(h.tiles)))
    return c


def repack_lite(src_path, dst_path, forest_tol=160, forest_min_area2=5000000,
                bldg_unnamed_tol=45, bldg_min_area2=220000, shop_cell=4096,
                ocean_pad=1, drop_pedestrian=True):
    """기존 k8map2d.pack 을 덮어쓰지 않고 별도 실험용 경량 v2 팩을 만든다.

    설계 원칙(성능·정확도 최우선):
      - 주행 도로(cls 0..6)·철도(8)·물길(9)의 모든 점·교차점·이름을 100% 무손실 보존한다.
      - 타일 v2 형식(roadsOffset 4B)으로 roadsOnly=true A* 디코드 시 면 섹션을 O(1) 건너뛴다.
      - 보행자 전용(cls=7)·먼 바다 패딩 타일·산림 세밀 정점·초소형 무명 건물·과밀 상가(L_OTHER)만 정리한다.
    """
    t0 = time.time()
    with open(src_path, 'rb') as f:
        magic = f.read(4)
        if magic != b'K8M2':
            raise ValueError('Not a K8M2 pack: ' + src_path)
        ver, zoom, bits, count, meta_len = struct.unpack('>HBBIH', f.read(10))
        if ver not in (1, 2, 3) or bits != BITS:
            raise ValueError(f'Unsupported pack header ver={ver} bits={bits}')
        out_ver = 3 if ver >= 3 else 2
        src_meta = json.loads(f.read(meta_len).decode('utf-8'))
        idx_raw = f.read(count * 20)
        entries = [struct.unpack_from('>iiqi', idx_raw, i * 20) for i in range(count)]

        # 1차 패스: 순수 바다 패딩 타일 분류 (연안으로부터 ocean_pad 칸 바깥만 제외)
        pure_ocean = set()
        land_tiles = set()
        for tx, ty, off, length in entries:
            if length <= 120:
                f.seek(off)
                raw = zlib.decompress(f.read(length))
                if _tile_is_pure_ocean(raw):
                    pure_ocean.add((tx, ty))
                    continue
            land_tiles.add((tx, ty))

        keep_ocean = set()
        if ocean_pad > 0:
            for tx, ty in land_tiles:
                for dx in range(-ocean_pad, ocean_pad + 1):
                    for dy in range(-ocean_pad, ocean_pad + 1):
                        k = (tx + dx, ty + dy)
                        if k in pure_ocean:
                            keep_ocean.add(k)
        keep_keys = land_tiles | keep_ocean

        stats = {
            'tiles_in': count, 'tiles_out': 0, 'ocean_dropped': len(pure_ocean) - len(keep_ocean),
            'roads_in': 0, 'roads_out': 0, 'ped_dropped': 0, 'rest_in': 0, 'rest_out': 0,
            'forest_pts_in': 0, 'forest_pts_out': 0,
            'bldg_in': 0, 'bldg_out': 0,
            'labels_in': 0, 'labels_out': 0,
        }

        kept_entries = [(tx, ty, off, length) for (tx, ty, off, length) in entries if (tx, ty) in keep_keys]
        stats['tiles_out'] = len(kept_entries)
        meta = dict(src_meta)
        meta['repacked_from'] = os.path.basename(src_path)
        meta['profile'] = 'lite-v3' if out_ver >= 3 else 'lite-p4-v2'
        meta['built'] = time.strftime('%Y-%m-%d')
        meta_bytes = json.dumps(meta, ensure_ascii=False).encode('utf-8')
        head = b'K8M2' + struct.pack('>HBBIH', out_ver, zoom, bits, len(kept_entries), len(meta_bytes)) + meta_bytes
        index_size = len(kept_entries) * 20

        tmp = dst_path + '.tmp'
        with open(tmp, 'wb') as out_f:
            out_f.write(head)
            out_f.write(b'\0' * index_size)
            out_index = bytearray()
            pos = len(head) + index_size

            for tx, ty, off, length in kept_entries:
                f.seek(off)
                raw = zlib.decompress(f.read(length))
                ox, oy = tx * TILE, ty * TILE
                rver = raw[0]
                p = 5 if rver >= 2 else 1

                # 문자열 표 읽기
                ns = struct.unpack_from('>H', raw, p)[0]
                p += 2
                old_names = []
                for _ in range(ns):
                    sl = struct.unpack_from('>H', raw, p)[0]
                    p += 2
                    old_names.append(raw[p:p + sl])
                    p += sl

                # 1) 면 읽기 및 산림 단순화
                na = struct.unpack_from('>I', raw, p)[0]
                p += 4
                areas_out = []
                for _ in range(na):
                    kind, nrings = raw[p], raw[p + 1]
                    p += 2
                    rings = []
                    for _ in range(nrings):
                        npts = struct.unpack_from('>H', raw, p)[0]
                        p += 2
                        pts, p = _read_points(raw, p, npts, ox, oy)
                        if kind == FOREST:
                            stats['forest_pts_in'] += len(pts)
                            if abs(ring_area2(pts)) < forest_min_area2:
                                continue
                            spts = simplify_closed(pts, forest_tol)
                            if len(spts) >= 3:
                                stats['forest_pts_out'] += len(spts)
                                rings.append(spts)
                        else:
                            if len(pts) >= 3:
                                rings.append(pts)
                    if rings:
                        areas_out.append((kind, rings))

                # 2) 도로 읽기 (주행 도로 cls 0..6, 철도 8, 물길 9는 100% 무손실)
                nr = struct.unpack_from('>I', raw, p)[0]
                p += 4
                roads_out = []
                kept_road_ids = set()
                for _ in range(nr):
                    rid, rcls, rfl, rname, npts = struct.unpack_from('>iBBHH', raw, p)
                    p += 10
                    pts, p = _read_points(raw, p, npts, ox, oy)
                    stats['roads_in'] += 1
                    if drop_pedestrian and rcls == 7:
                        stats['ped_dropped'] += 1
                        continue
                    stats['roads_out'] += 1
                    kept_road_ids.add(rid)
                    roads_out.append((rid, rcls, rfl, rname, pts))

                # 2b) 회전 제한 읽기 (tileVer >= 3)
                rests_out = []
                if rver >= 3:
                    nrest = struct.unpack_from('>H', raw, p)[0]
                    p += 2
                    for _ in range(nrest):
                        rf, rt, rk = struct.unpack_from('>iiB', raw, p)
                        p += 9
                        rdx, p = _read_varint(raw, p)
                        rdy, p = _read_varint(raw, p)
                        stats['rest_in'] += 1
                        if rf in kept_road_ids and rt in kept_road_ids:
                            rests_out.append((rf, rt, rk, rdx, rdy))
                            stats['rest_out'] += 1

                # 3) 건물 읽기 (이름 있는 건물 100% 보존, 무명 극소형 제거 + 경미 단순화)
                nb = struct.unpack_from('>I', raw, p)[0]
                p += 4
                bldgs_out = []
                for _ in range(nb):
                    bname, npts = struct.unpack_from('>HH', raw, p)
                    p += 4
                    pts, p = _read_points(raw, p, npts, ox, oy)
                    stats['bldg_in'] += 1
                    if bname == 0xFFFF:
                        if abs(ring_area2(pts)) < bldg_min_area2:
                            continue
                        pts = simplify_closed(pts, bldg_unnamed_tol)
                        if len(pts) < 3:
                            continue
                    stats['bldg_out'] += 1
                    bldgs_out.append((bname, pts))

                # 4) 이름표 읽기 (주요 POI 100% 보존, L_OTHER 상가만 60m 격자 1개로 정리)
                nl = struct.unpack_from('>I', raw, p)[0]
                p += 4
                labels_out = []
                shop_grid = {}
                for _ in range(nl):
                    lkind, lprio, lname = struct.unpack_from('>BBH', raw, p)
                    p += 4
                    dx, p = _read_varint(raw, p)
                    dy, p = _read_varint(raw, p)
                    lx, ly = ox + dx, oy + dy
                    stats['labels_in'] += 1
                    if lkind == L_OTHER and shop_cell > 0:
                        cell = (lx // shop_cell, ly // shop_cell)
                        prev = shop_grid.get(cell)
                        cur_len = len(old_names[lname]) if lname < ns else 999
                        if prev is None or (lprio, -cur_len) > (prev[1], -prev[5]):
                            shop_grid[cell] = (lkind, lprio, lname, lx, ly, cur_len)
                    else:
                        labels_out.append((lkind, lprio, lname, lx, ly))
                for lkind, lprio, lname, lx, ly, _ in shop_grid.values():
                    labels_out.append((lkind, lprio, lname, lx, ly))
                stats['labels_out'] += len(labels_out)

                # 문자열 표 재인덱싱 (미참조 문자열 제거)
                new_names = []
                name_map = {}

                def remap(old_ix):
                    if old_ix == 0xFFFF or old_ix >= ns:
                        return 0xFFFF
                    m = name_map.get(old_ix)
                    if m is None:
                        m = len(new_names)
                        if m >= 0xFFFF:
                            return 0xFFFF
                        name_map[old_ix] = m
                        new_names.append(old_names[old_ix])
                    return m

                roads_m = [(rid, rcls, rfl, remap(rname), pts) for (rid, rcls, rfl, rname, pts) in roads_out]
                bldgs_m = [(remap(bname), pts) for (bname, pts) in bldgs_out]
                labels_m = [(lkind, lprio, remap(lname), lx, ly) for (lkind, lprio, lname, lx, ly) in labels_out]

                # 타일 v2/v3 직렬화: u8 ver, u32 roadsOffset, names, areas, roads, [v3: restrictions], buildings, labels
                tb = bytearray([out_ver, 0, 0, 0, 0])
                tb += struct.pack('>H', len(new_names))
                for nb_bytes in new_names:
                    tb += struct.pack('>H', len(nb_bytes)) + nb_bytes

                tb += struct.pack('>I', len(areas_out))
                for kind, rings in areas_out:
                    tb += struct.pack('>BB', kind, len(rings))
                    for ring in rings:
                        tb += struct.pack('>H', len(ring))
                        _put_points(tb, ring, ox, oy)

                roads_offset = len(tb)
                struct.pack_into('>I', tb, 1, roads_offset)

                tb += struct.pack('>I', len(roads_m))
                for rid, rcls, rfl, rname, pts in roads_m:
                    tb += struct.pack('>iBBHH', rid, rcls, rfl, rname, len(pts))
                    _put_points(tb, pts, ox, oy)

                if out_ver >= 3:
                    tb += struct.pack('>H', min(65535, len(rests_out)))
                    for rf, rt, rk, rdx, rdy in rests_out[:65535]:
                        tb += struct.pack('>iiB', rf, rt, rk)
                        varint(tb, rdx)
                        varint(tb, rdy)

                tb += struct.pack('>I', len(bldgs_m))
                for bname, pts in bldgs_m:
                    tb += struct.pack('>HH', bname, len(pts))
                    _put_points(tb, pts, ox, oy)

                tb += struct.pack('>I', len(labels_m))
                for lkind, lprio, lname, lx, ly in labels_m:
                    tb += struct.pack('>BBH', lkind, lprio, lname)
                    varint(tb, lx - ox)
                    varint(tb, ly - oy)

                blob = zlib.compress(bytes(tb), 6)
                out_f.write(blob)
                out_index += struct.pack('>iiqi', tx, ty, pos, len(blob))
                pos += len(blob)

            out_f.seek(len(head))
            out_f.write(out_index)
        os.replace(tmp, dst_path)

    src_mb = os.path.getsize(src_path) / 1048576.0
    dst_mb = os.path.getsize(dst_path) / 1048576.0
    print('재포장 완료 %s (%.2f MB) -> %s (%.2f MB, %.1f%% 절감, %.1f초)' % (
        src_path, src_mb, dst_path, dst_mb, (1.0 - dst_mb / max(0.01, src_mb)) * 100.0, time.time() - t0))
    print('  타일 %d -> %d (먼바다 -%d) | 주행도로 보존 %d/%d (보행자 -%d) | 건물 %d -> %d | 이름표 %d -> %d | 산림점 %d -> %d' % (
        stats['tiles_in'], stats['tiles_out'], stats['ocean_dropped'],
        stats['roads_out'], stats['roads_in'] - stats['ped_dropped'], stats['ped_dropped'],
        stats['bldg_in'], stats['bldg_out'], stats['labels_in'], stats['labels_out'],
        stats['forest_pts_in'], stats['forest_pts_out']))
    return stats


def main():
    ap = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    ap.add_argument('--pbf', help='OSM .pbf 원본')
    ap.add_argument('--repack', help='기존 k8map2d.pack 에서 분리된 경량 v2/v3 실험 팩 생성(원본 불변)')
    ap.add_argument('--enrich', help='기존 k8map2d.pack 에 --pbf 의 진출입로·차로 수·회전 제한을 입혀 v3 팩 생성(원본 불변)')
    ap.add_argument('--drop-pedestrian', action='store_true', help='--enrich 에서 보행자 전용(cls=7) 제외')
    ap.add_argument('--out', required=True)
    ap.add_argument('--bbox', help='경도,위도,경도,위도')
    ap.add_argument('--water-shp', help='OSM water-polygons-split-3857 (.shp/.zip/폴더) — 바다·해안선 추가')
    ap.add_argument('--sangga', help='소상공인시장진흥공단 상가(상권)정보 zip — 건물 이름·가게 이름 보강')
    ap.add_argument('--water-pad', type=int, default=4, help='해안 타일 바깥으로 전체 바다 타일을 채울 칸 수(기본 4)')
    a = ap.parse_args()
    if a.enrich:
        if not a.pbf:
            ap.error('--enrich requires --pbf')
        if os.path.abspath(a.enrich) == os.path.abspath(a.out):
            ap.error('--out must be a separate file from --enrich (never overwrite the baseline pack)')
        enrich_pack(a.enrich, a.pbf, a.out, drop_pedestrian=a.drop_pedestrian)
        return 0
    if a.repack:
        if os.path.abspath(a.repack) == os.path.abspath(a.out):
            ap.error('--out must be a separate file from --repack (never overwrite the baseline pack)')
        repack_lite(a.repack, a.out)
        return 0
    if not a.pbf:
        ap.error('--pbf, --repack, or --enrich is required')
    if osmium is None:
        ap.error('osmium module is required for --pbf mode')
    bbox = [float(v) for v in a.bbox.split(',')] if a.bbox else None
    t0 = time.time()
    scanner = RestrictionScanner()
    scanner.apply_file(a.pbf)
    h = Builder(bbox, rest_scanner=scanner)
    if a.sangga:
        h.set_sangga(*load_sangga(a.sangga, bbox))
    h.apply_file(a.pbf, locations=True, idx='flex_mem')
    h.flush_restrictions()
    h.flush_pois()
    if a.sangga:
        h.flush_sangga()
        c = h.count
        print('상가정보: 건물 윤곽에 이름 %d · 점 이름표 건물 %d · 가게 %d' % (
            c.get('sg_bld_footprint', 0), c.get('sg_bld_label', 0), c.get('sg_shop', 0)))
    c = h.count
    print('읽기 %.0f초 · 도로 %d(진출입로 %d · 차로수 %d · 회전제한 %d) · 건물 %d · 면 %d · 이름 %d · 타일 %d' % (
        time.time() - t0, c['road'], c['link_roads'], c['lane_roads'], c['rest_out'], c['building'], c['area'], c['label'], len(h.tiles)))
    print('가게 이름 → 건물 이름 %d · 건물 점 %d → %d (%.0f%%)' % (
        c['promoted'], c['bldg_pts_in'], c['bldg_pts_out'], 100.0 * c['bldg_pts_out'] / max(1, c['bldg_pts_in'])))
    if a.water_shp:
        add_water_shp(h, a.water_shp, bbox, pad=max(0, a.water_pad))
    keys = sorted(h.tiles)
    meta = json.dumps({
        'source': os.path.basename(a.pbf), 'built': time.strftime('%Y-%m-%d'),
        'bbox': bbox, 'water': bool(a.water_shp), 'pack_v': 3,
        'features': ['link', 'lanes', 'turn_restrictions'],
        'attribution': '© OpenStreetMap contributors' + (' · 소상공인시장진흥공단 상가정보' if a.sangga else ''), 'zoom': ZOOM,
        'sangga': os.path.basename(a.sangga) if a.sangga else '',
    }, ensure_ascii=False).encode('utf-8')
    head = b'K8M2' + struct.pack('>HBBIH', 3, ZOOM, BITS, len(keys), len(meta)) + meta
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

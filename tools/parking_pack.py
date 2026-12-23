"""홈 2D 지도 주차장 자료(k8parking.bin) 만들기.

  python tools/parking_pack.py --parking %LOCALAPPDATA%/k8-tools/osm/parking-kr.json \
      --pbf %LOCALAPPDATA%/k8-tools/osm/south-korea-latest.osm.pbf --out private/map2d/k8parking.bin [--bbox 경도,위도,경도,위도]

- 공공데이터포털 전국주차장정보표준데이터(tools/parking_fetch.py): 이름·공영/민영·노상·무료
- OpenStreetMap: amenity=parking(점·면 가운데), parking=underground/multi-storey, amenity=parking_entrance
  이름 없는 작은 면(약 300㎡ 미만)·길가 주차(street_side/lane/on_kerb)는 뺀다.
- 공공 자료 주차장과 40 m 안의 OSM 주차장은 하나로 합친다(공공 이름 우선, OSM 의 지하·건물형 정보는 살림).

형식(빅엔디언) — 앱 Map2dParking.java 와 같음:
  'K8PK' u16 ver=1, u32 n, u16 metaLen, meta(UTF-8 JSON)
  i32 x[n] (오름차순), i32 y[n], u8 kind[n], i32 nameOff[n](-1 = 이름 없음), u32 blobLen, blob(u8 길이 + UTF-8)
  좌표는 k8map2d.pack 과 같은 단위(map2d_build.project, 2^31 세계).
  kind: 아래 3비트 종류(1 지상·모름, 2 지하, 3 건물형, 4 입구) | 0x08 공영 | 0x10 무료 | 0x20 노상
"""
import argparse, json, math, os, struct, sys, time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import map2d_build as mb  # noqa: E402

LOT, UNDER, MULTI, ENTR = 1, 2, 3, 4
F_PUBLIC, F_FREE, F_STREET = 0x08, 0x10, 0x20
M_UNIT = 67.0           # 위도 37도 부근 1 m ≈ 67 단위
MIN_AREA_M2 = 300.0
SKIP_PARKING = {'street_side', 'lane', 'on_kerb', 'half_on_kerb', 'shoulder'}


def osm_kind(tags):
    p = tags.get('parking') or ''
    if p == 'underground' or (tags.get('location') or '') == 'underground':
        return UNDER
    if p in ('multi-storey', 'rooftop') or tags.get('building') == 'parking':
        return MULTI
    try:
        if int(float(tags.get('layer') or 0)) < 0:
            return UNDER
    except ValueError:
        pass
    return LOT


class OsmParking(mb._OSMIUM_BASE):
    def __init__(self, bbox):
        super().__init__()
        self.bbox = bbox
        self.items = []   # [x, y, kind, name]
        self.skipped = 0

    def inside(self, lon, lat):
        b = self.bbox
        return b is None or (b[0] <= lon <= b[2] and b[1] <= lat <= b[3])

    def node(self, n):
        t = n.tags
        a = t.get('amenity')
        if a not in ('parking', 'parking_entrance'):
            return
        if a == 'parking' and (t.get('parking') or '') in SKIP_PARKING:
            self.skipped += 1
            return
        try:
            lon, lat = n.location.lon, n.location.lat
        except mb.osmium.InvalidLocationError:
            return
        if not self.inside(lon, lat):
            return
        x, y = mb.project(lon, lat)
        kind = ENTR if a == 'parking_entrance' else osm_kind(t)
        if a == 'parking_entrance' and (t.get('parking') or '') not in ('', 'underground', 'multi-storey'):
            return
        self.items.append([x, y, kind, (t.get('name') or '').strip()])

    def area(self, ar):
        t = ar.tags
        if t.get('amenity') != 'parking':
            return
        if (t.get('parking') or '') in SKIP_PARKING:
            self.skipped += 1
            return
        try:
            outer = next(iter(ar.outer_rings()))
            ring = [(nd.lon, nd.lat) for nd in outer]
        except (StopIteration, mb.osmium.InvalidLocationError):
            return
        if len(ring) < 3 or not any(self.inside(lo, la) for lo, la in ring):
            return
        pts = [mb.project(lo, la) for lo, la in ring]
        name = (t.get('name') or '').strip()
        area_m2 = abs(mb.ring_area2(pts)) / 2.0 / (M_UNIT * M_UNIT)
        if not name and area_m2 < MIN_AREA_M2:
            self.skipped += 1
            return
        cx = sum(p[0] for p in pts) // len(pts)
        cy = sum(p[1] for p in pts) // len(pts)
        self.items.append([cx, cy, osm_kind(t), name])


def load_public(path, bbox):
    with open(path, encoding='utf-8') as f:
        d = json.load(f)
    out = []
    for r in d['rows']:
        lon, lat = r['lon'], r['lat']
        if bbox and not (bbox[0] <= lon <= bbox[2] and bbox[1] <= lat <= bbox[3]):
            continue
        x, y = mb.project(lon, lat)
        k = LOT
        if (r.get('se') or '') == '공영':
            k |= F_PUBLIC
        if (r.get('fee') or '').strip() == '무료':
            k |= F_FREE
        if (r.get('type') or '') == '노상':
            k |= F_STREET
        name = (r.get('name') or '').strip()
        if name and not name.endswith('주차장') and len(name) <= 14:
            name += ' 주차장'
        out.append([x, y, k, name])
    return out, d.get('date', '')


def merge(public, osm):
    cell = int(40 * M_UNIT)
    grid = {}
    for i, p in enumerate(public):
        grid.setdefault((p[0] // cell, p[1] // cell), []).append(i)
    out = list(public)
    merged = 0
    # OSM 점·면끼리 겹침(같은 주차장의 점과 면)도 30 m 안이면 하나로
    ocell = int(30 * M_UNIT)
    ogrid = {}
    for x, y, k, name in osm:
        if k != ENTR:
            hit = None
            for gx in (x // cell - 1, x // cell, x // cell + 1):
                for gy in (y // cell - 1, y // cell, y // cell + 1):
                    for i in grid.get((gx, gy), ()):
                        q = public[i]
                        if (q[0] - x) ** 2 + (q[1] - y) ** 2 <= cell * cell:
                            hit = i
                            break
                    if hit is not None:
                        break
                if hit is not None:
                    break
            if hit is not None:
                q = out[hit]
                if k in (UNDER, MULTI) and (q[2] & 7) == LOT:
                    q[2] = (q[2] & ~7) | k
                if not q[3] and name:
                    q[3] = name
                merged += 1
                continue
        key = (x // ocell, y // ocell, k == ENTR)
        dup = False
        for gx in (key[0] - 1, key[0], key[0] + 1):
            for gy in (key[1] - 1, key[1], key[1] + 1):
                j = ogrid.get((gx, gy, key[2]))
                if j is not None and (out[j][0] - x) ** 2 + (out[j][1] - y) ** 2 <= ocell * ocell:
                    if not out[j][3] and name:
                        out[j][3] = name
                    if k in (UNDER, MULTI) and (out[j][2] & 7) == LOT:
                        out[j][2] = (out[j][2] & ~7) | k
                    dup = True
        if dup:
            merged += 1
            continue
        ogrid[key] = len(out)
        out.append([x, y, k, name])
    return out, merged


def write(items, meta, path):
    items.sort(key=lambda it: (it[0], it[1]))
    n = len(items)
    blob = bytearray()
    offs = []
    ix = {}
    for it in items:
        nm = (it[3] or '')[:24]
        if not nm:
            offs.append(-1)
            continue
        o = ix.get(nm)
        if o is None:
            e = nm.encode('utf-8')[:255]
            o = ix[nm] = len(blob)
            blob.append(len(e))
            blob += e
        offs.append(o)
    mj = json.dumps(meta, ensure_ascii=False).encode('utf-8')
    b = bytearray(b'K8PK') + struct.pack('>HIH', 1, n, len(mj)) + mj
    b += struct.pack('>%di' % n, *[it[0] for it in items])
    b += struct.pack('>%di' % n, *[it[1] for it in items])
    b += bytes(it[2] & 0xFF for it in items)
    b += struct.pack('>%di' % n, *offs)
    b += struct.pack('>I', len(blob)) + blob
    tmp = path + '.tmp'
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    with open(tmp, 'wb') as f:
        f.write(b)
    os.replace(tmp, path)
    return len(b)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--parking', required=True, help='parking_fetch.py 결과 JSON')
    ap.add_argument('--pbf', help='OSM .pbf (없으면 공공 자료만)')
    ap.add_argument('--bbox', help='경도,위도,경도,위도')
    ap.add_argument('--out', required=True)
    a = ap.parse_args()
    bbox = [float(v) for v in a.bbox.split(',')] if a.bbox else None
    t0 = time.time()
    public, pdate = load_public(a.parking, bbox)
    osm = []
    if a.pbf:
        if mb.osmium is None:
            ap.error('osmium 모듈이 필요합니다(--pbf)')
        h = OsmParking(bbox)
        h.apply_file(a.pbf, locations=True, idx='flex_mem')
        osm = h.items
        print('OSM 주차장 %d곳 (작은 면·길가 %d곳 제외, %.0f초)' % (len(osm), h.skipped, time.time() - t0))
    items, merged = merge(public, osm)
    kinds = {}
    for it in items:
        kinds[it[2] & 7] = kinds.get(it[2] & 7, 0) + 1
    meta = {'built': time.strftime('%Y-%m-%d'), 'public_date': pdate, 'bbox': bbox,
            'attribution': '공공데이터포털 전국주차장정보표준데이터' + (' · © OpenStreetMap contributors' if a.pbf else '')}
    size = write(items, meta, a.out)
    print('공공 %d + OSM %d → 합침 %d → %d곳 (지상 %d · 지하 %d · 건물형 %d · 입구 %d) · 이름 있음 %d · %.2f MB → %s' % (
        len(public), len(osm), merged, len(items), kinds.get(LOT, 0), kinds.get(UNDER, 0), kinds.get(MULTI, 0),
        kinds.get(ENTR, 0), sum(1 for it in items if it[3]), size / 1048576, a.out))


if __name__ == '__main__':
    main()

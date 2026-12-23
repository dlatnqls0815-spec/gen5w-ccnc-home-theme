"""공공데이터포털 '전국주차장정보표준데이터'(공영·민영 주차장 위치·구획수·요금)를 받아 JSON 한 파일로 저장한다.

  python tools/parking_fetch.py [--out %LOCALAPPDATA%/k8-tools/osm/parking-kr.json]

로그인·인증키 없이 포털 화면의 '전체 받기'와 같은 경로(/download/standard.json)를 쓴다.
저장 형식: {"date": 받은날, "rows": [{"no","name","se","type","cnt","fee","lat","lon","open","close"}, ...]}
지도 묶음은 tools/map2d_build.py --parking <이 파일> 로 넣는다.
"""
import argparse, datetime, json, os, sys, time, urllib.parse, urllib.request

BASE = 'https://www.data.go.kr'
PK = '15012896'
UA = {'User-Agent': 'Mozilla/5.0', 'Referer': BASE + '/data/15012896/standard.do'}


def get_json(url):
    for attempt in range(4):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=120) as r:
                raw = r.read()
            try:
                return json.loads(raw.decode('utf-8'))
            except UnicodeDecodeError:   # 자료 받기(standard.json)는 EUC-KR 로 온다
                return json.loads(raw.decode('cp949', errors='replace'))
        except Exception as e:  # 포털이 가끔 끊긴다
            if attempt == 3:
                raise
            print('  다시 시도:', e)
            time.sleep(3 + attempt * 3)


def fnum(v):
    try:
        return float(v)
    except (TypeError, ValueError):
        return None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--out', default=os.path.join(os.environ.get('LOCALAPPDATA', '.'), 'k8-tools', 'osm', 'parking-kr.json'))
    a = ap.parse_args()
    head = get_json(f'{BASE}/download/columList.json?pk={PK}&ext=JSON')
    cols = head['tableVO']['colNmList']
    table = head['tableVO']['svcTableNm']
    total = int(head['totalCount'])
    print(f'전체 {total}곳')
    rows, page = [], 1   # 쪽 번호는 1부터(0 은 빈 목록)
    while len(rows) < total:
        q = [('publicDataPk', PK), ('svcTableNm', table), ('perPage', '10000'), ('page', str(page)),
             ('totalCount', str(total))] + [('colNmList', c) for c in cols]
        data = get_json(f'{BASE}/download/standard.json?' + urllib.parse.urlencode(q))
        recs = data if isinstance(data, list) else (data.get('data') or data.get('records') or [])
        if isinstance(recs, dict):
            recs = recs.get('data') or recs.get('list') or []
        if not recs:
            break
        rows.extend(recs)
        print(f'  {page}쪽: {len(recs)}곳 (누적 {len(rows)})')
        page += 1
        if page > 12:
            break
    out, bad = [], 0
    for r in rows:
        g = lambda k: (r.get(k) or r.get(k.lower()) or '').strip() if isinstance(r.get(k) or r.get(k.lower()) or '', str) else r.get(k) or r.get(k.lower())
        lat, lon = fnum(g('LATITUDE')), fnum(g('LONGITUDE'))
        if lat is None or lon is None or not (33 <= lat <= 39 and 124 <= lon <= 132):
            bad += 1
            continue
        out.append({'no': g('PRKPLCE_NO'), 'name': g('PRKPLCE_NM'), 'se': g('PRKPLCE_SE'), 'type': g('PRKPLCE_TYPE'),
                    'cnt': g('PRKCMPRT'), 'fee': g('PARKINGCHRGE_INFO'), 'lat': lat, 'lon': lon,
                    'open': g('WEEKDAY_OPER_OPEN_HHMM'), 'close': g('WEEKDAY_OPER_COLSE_HHMM')})
    os.makedirs(os.path.dirname(os.path.abspath(a.out)), exist_ok=True)
    with open(a.out, 'w', encoding='utf-8') as f:
        json.dump({'date': datetime.date.today().isoformat(), 'source': '공공데이터포털 전국주차장정보표준데이터',
                   'rows': out}, f, ensure_ascii=False)
    print(f'저장 {a.out}: {len(out)}곳 (좌표 없음·이상 {bad}곳 제외)')
    if not out:
        sys.exit(1)


if __name__ == '__main__':
    main()

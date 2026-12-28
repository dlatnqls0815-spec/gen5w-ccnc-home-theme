#!/usr/bin/env python3
"""v1.0.195 회귀 테스트: 공기압을 받은 적 없는 차는 분할화면 '차량 상태'에 공기압 칸이 없다.
그림 자체는 에뮬레이터 검사 tools/widget_test/tire_check.py 가 본다."""
from pathlib import Path

SRC = Path(__file__).resolve().parents[1] / "src/io/github/k8home"


def main():
    draw = (SRC / "VehicleRenderer.java").read_text(encoding="utf-8")
    body = (SRC / "StockBody.java").read_text(encoding="utf-8")
    backup = (SRC / "SettingsBackup.java").read_text(encoding="utf-8")
    tp = (SRC / "TirePressure.java").read_text(encoding="utf-8")
    assert 'optBoolean("tireSeen", false)' in draw
    assert "if (tireShown) drawTires(" in draw and "if (!all && !hot) continue;" in draw
    assert "tireShown ? CAR_DX : 0f" in draw and "c.translate(carDx, CAR_DY)" in draw
    # 실제 공기압을 받았을 때만 기억하고, 신형·구형 두 경로 모두에서 부른다
    note = body[body.index("private void noteTireSeen()"):][:400]
    assert "tire.known()" in note and 'putBoolean("tire", true)' in note
    assert body.count("noteTireSeen(); kick();") == 2
    assert 'o.put("tireSeen", true)' in body
    # 1.0.201: 정차 중 센서 잠듦(0xFF)이어도 살아 있는 0x03A1 TPMS ECU 면 즉시 칸 유지 + 업데이트 백업 + 지문 반영
    assert "static boolean isLive(" in tp
    assert "TirePressure.isLive(" in body
    assert "(tireSeen ? 1L : 0L)" in body
    assert '"vehicle_caps"' in backup
    # 가솔린 연비: 하이브리드 평균이 없으면 이번 주행 평균 → 10초 평균 → 순간 연비
    assert all(k in draw for k in ('"econTrip"', '"econ10s"', '"econNow"'))
    print("v1.0.195 tires OK")


if __name__ == "__main__":
    main()

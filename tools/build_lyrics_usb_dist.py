#!/usr/bin/env python3
"""가사 USB 만들기 — 다른 사람에게 줄 배포 묶음(zip)을 만든다.

    python tools/build_lyrics_usb_dist.py [--node <node.exe>] [--pw <playwright-core 폴더>] [--out <폴더>]

묶음 안: 설치.cmd · 제거.cmd · 사용법.txt · app/(프로그램 + node/node.exe + node_modules/playwright-core)
받는 사람 PC 에는 Windows 10/11 과 Microsoft Edge 만 있으면 된다. 개인 정보(로그인 프로필·설정·가사 캐시)는 넣지 않는다.
"""
import argparse
import hashlib
import os
import re
import shutil
import sys
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TOOLS = ROOT / "tools"
APP_FILES = [
    "lyrics_usb.cjs", "lyrics_usb_app.cjs", "lyrics_usb_ui.html", "lyrics_usb_app.vbs",
    "lyrics_usb.ico", "lyrics_usb_install.ps1", "lyrics_usb_uninstall.ps1",
]
LOCAL = Path(os.environ.get("LOCALAPPDATA", ""))

INSTALL_CMD = """@chcp 65001 >nul
@echo off
echo.
echo  가사 USB 만들기 설치
echo  -------------------
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0app\\lyrics_usb_install.ps1"
set "result=%errorlevel%"
if not "%result%"=="0" (
  echo.
  echo  설치 중 문제가 생겼습니다. 위 메시지를 확인해 주세요.
) else (
  echo.
  echo  바탕화면의 [가사 USB 만들기] 아이콘으로 실행하세요.
)
echo.
pause
exit /b %result%
"""

UNINSTALL_CMD = """@chcp 65001 >nul
@echo off
echo.
echo  가사 USB 만들기 제거
echo  -------------------
choice /C YN /M " 로그인 정보와 받아 둔 가사까지 모두 지울까요? (Y=모두 지움, N=프로그램만)"
if errorlevel 3 exit /b 1
if not errorlevel 1 exit /b 1
if errorlevel 2 (
  powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0app\\lyrics_usb_uninstall.ps1"
) else (
  powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0app\\lyrics_usb_uninstall.ps1" -All
)
set "result=%errorlevel%"
echo.
pause
exit /b %result%
"""

GUIDE = """가사 USB 만들기 v{version}
=====================================

유튜브 뮤직·멜론·지니에서 "내가 듣는 곡"(보관함 노래·재생목록·좋아요·최근 들은 곡)의 가사를 PC 에서 미리 받아
USB 에 담습니다. 그 USB 를 차에 꽂으면 인터넷(데이터·Wi-Fi) 없이도 홈 화면 음악 가사가 나옵니다.

필요한 것
---------
- PC: Windows 10/11, Microsoft Edge (Windows 에 기본으로 있음)
- 차: Gen5W ccNC 홈 테마 0.5.0-test161 이상이 설치된 차
- USB 메모리 1개 (용량은 몇 MB 면 충분, 음악 USB 를 같이 써도 됨)

설치
----
1. 이 압축을 아무 폴더에 풉니다.
2. [설치.cmd] 를 더블클릭합니다.
3. 바탕화면에 [가사 USB 만들기] 아이콘이 생깁니다. 압축 푼 폴더는 지워도 됩니다
   (나중에 프로그램을 지울 땐 이 압축을 다시 풀어 [제거.cmd] 를 쓰면 됩니다).

사용
----
1. USB 를 PC 에 꽂고 [가사 USB 만들기] 를 엽니다.
2. 쓰는 서비스를 고르고 [로그인하기] → 열린 Edge 창에서 로그인 → Edge 창을 닫습니다. (처음 한 번)
   - 유튜브 뮤직 채널(브랜드 계정)을 여러 개 쓰면 화면에서 채널을 고르세요.
     자동 선택은 보관함·좋아요·재생목록에 저장한 곡이 가장 많은 채널을 고릅니다.
3. [가사 USB 만들기] 를 누릅니다. 처음엔 곡 수에 따라 수 분~십여 분, 다음부터는 새 곡만 받아 금방 끝납니다.
4. USB 를 "안전하게 제거" 한 뒤 차에 꽂으면 1분 안에 "USB 가사 N곡을 가져왔어요" 가 뜹니다.

알아 둘 것
----------
- 가사는 무료 공개 가사(LRCLIB, NetEase)에서 받습니다. 연주곡·모음 영상·일부 곡은 가사가 없을 수 있습니다.
  못 찾은 곡은 완료 화면의 [못 찾은 곡 보기] 로 볼 수 있습니다.
- 로그인 정보는 이 PC 의 전용 Edge 프로필(%LOCALAPPDATA%\\k8-tools\\lyrics-usb)에만 저장됩니다.
  비밀번호를 이 프로그램이 받거나 어디로 보내지 않습니다.
- 멜론·지니는 사이트 구조가 바뀌면 곡을 못 찾을 수 있습니다(유튜브 뮤직은 실사용 확인됨).

제거
----
[제거.cmd] 를 더블클릭합니다. (로그인 정보까지 지울지 물어봅니다)
"""


def version() -> str:
    m = re.search(r"const VERSION = '([^']+)'", (TOOLS / "lyrics_usb.cjs").read_text(encoding="utf-8"))
    return m.group(1) if m else "0"


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--node", default=str(LOCAL / "k8-tools" / "node" / "node.exe"))
    ap.add_argument("--pw", default=str(LOCAL / "k8-tools" / "pw" / "node_modules" / "playwright-core"))
    ap.add_argument("--out", default=str(ROOT.parent.parent / "deliverables" / "검수전"))
    a = ap.parse_args()
    node, pw = Path(a.node), Path(a.pw)
    if not node.is_file():
        sys.exit(f"node.exe 없음: {node}")
    if not (pw / "package.json").is_file():
        sys.exit(f"playwright-core 없음: {pw}")
    ver = version()
    name = f"가사USB만들기-{ver}"
    with tempfile.TemporaryDirectory() as tmp:
        top = Path(tmp) / name
        app = top / "app"
        (app / "node").mkdir(parents=True)
        for f in APP_FILES:
            shutil.copy2(TOOLS / f, app / f)
        shutil.copy2(node, app / "node" / "node.exe")
        lic = node.parent / "LICENSE"
        if lic.is_file():
            shutil.copy2(lic, app / "node" / "LICENSE")
        shutil.copytree(pw, app / "node_modules" / "playwright-core")
        (top / "설치.cmd").write_bytes(INSTALL_CMD.replace("\n", "\r\n").encode("utf-8"))
        (top / "제거.cmd").write_bytes(UNINSTALL_CMD.replace("\n", "\r\n").encode("utf-8"))
        (top / "사용법.txt").write_bytes(("﻿" + GUIDE.format(version=ver)).replace("\n", "\r\n").encode("utf-8"))
        out = Path(a.out)
        out.mkdir(parents=True, exist_ok=True)
        zpath = out / f"{name}.zip"
        with zipfile.ZipFile(zpath, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
            for p in sorted(top.rglob("*")):
                if p.is_file():
                    z.write(p, p.relative_to(Path(tmp)).as_posix())
    # 개인 정보가 섞이지 않았는지 확인
    with zipfile.ZipFile(zpath) as z:
        bad = [n for n in z.namelist() if re.search(r"(profile|settings\.json|cache/|login-done|app\.json|\.lnk$)", n, re.I)
               and "playwright-core" not in n]
        if bad:
            zpath.unlink()
            sys.exit(f"개인 파일이 섞였다: {bad[:5]}")
        count = len(z.namelist())
    digest = hashlib.sha256(zpath.read_bytes()).hexdigest()
    print(f"zip={zpath}")
    print(f"files={count} size={zpath.stat().st_size / 1e6:.1f}MB sha256={digest}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

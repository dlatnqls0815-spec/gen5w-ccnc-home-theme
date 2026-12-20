# K8 ccNC 홈 테마 — Claude 작업 지침

이 저장소의 모든 작업 규칙과 공통 개발·검수 원칙은 `AGENTS.md`를 단일 원본으로 따른다.

- 작업 시작 전 `AGENTS.md`와 `docs/AI_HANDOFF.md` 맨 위(최신)를 반드시 먼저 읽는다.
- 공통 6대 원칙(선 전체 분석, 깃허브 원본 확인·재사용, 선제적 개선 제안, 차량 성능·메모리·호환성·회귀 고려, 관련 화면 전체 검수·에뮬레이터/실차 구분 사진·미확인 정직 명시, 기존 차량 제어 방식 변경·실차 설치 사전 승인)을 준수한다.
- UI/레이아웃 수정 후 `node tools/bar_guard.cjs`, `python tools/c30_check.py`, `python tools/legacy_clamp.py --check` 통과를 확인한다.

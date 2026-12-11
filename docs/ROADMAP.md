# 기능 로드맵 (Axiom 기능 목록 25개 분류 기준)

범례: ✅ 구현 · 🟡 일부 미구현. 모든 기능은 CraftEngine 블록·가구를 바닐라와 동일하게 지원한다.
서버 작업은 Paper 26.3 + CraftEngine 26.9.2 자동 검사로, 편집기와 주요 조작은 실제 클라이언트 접속 테스트로 확인했다(모든 기능을 클라이언트에서 하나씩 눌러 본 것은 아니다).

| # | 분류 | 상태 | 구현된 것 | 남은 것 |
|---|---|---|---|---|
| 1 | Builder Mode | ✅ | Clone/Stack(간격)/Move(복제 이동)/Erase, 돌출(Extrude), 블록 집기(CE 포함), 번지기(Smear), 대칭(X·Z·XZ 거울, 2·4방향 회전 — 블록 방향도 맞춰 회전), 마커 엔티티 | — |
| 2 | Capabilities | ✅ | 무한 사거리, 앤젤 설치, 강제 설치, No Updates, No Clip, 비행 속도, Tinker, 블록 속성 편집, Fast Place, Replace Mode, Bulldozer(반지름) | — |
| 3 | Selection | ✅ | 박스/마법(type·same·solid·mask, 대각선)/브러시/올가미/도형 선택, 합·차·교집합, 확장·축소(면별), 부드럽게, 왜곡, 마스크 필터, 반전, 경계 상자, 자유형 선택 동기화, 볼록 껍질, 선택만 크기 조절 | — |
| 4 | Painting | ✅ | 가중치 패턴, 브러시 페인터(감쇠·강도), 노이즈 7종(Simplex/Perlin/White/Splatter/Voronoi/Worley/Metaball), 그라데이션(Bayer/무작위 디더), 바이옴 브러시, Lua 스크립트 브러시, 클립보드로 칠하기(반복·도장), 노이즈 미리보기와 분포 그래프, 색상표·그라데이션 도우미, 스탬프(벽·천장 포함)/타일/흩뿌리기 | — |
| 5 | Drawing | ✅ | Shape, Path, Sculpt 추가/제거, Rock, Weld, Melt, 제어점 모델링, Stamp, 3D Text(서버 글꼴 또는 내 PC의 글꼴 파일) | — |
| 6 | Shape Tool | ✅ | 기존 18종 + Metaball, Convex Hull, Bezier/Catmull-Rom/Flat/Smart Surface, Triangle Fan/Strip, 도형으로 깎기, 대칭 배치 | — |
| 7 | Path Tool | ✅ | Bezier, Catmull-Rom, Catenary, Bresenham, DDA, Loop, Invert, Easing 4종, 굵기 점감, 계단·반블록 자동 배치, 지면 연장 | — |
| 8 | Fluid | ✅ | Drain, Floodfill(분지 채우기), Fluid Ball, Waterlog | — |
| 9 | Heightmap | ✅ | Raise/Lower/Flatten(위·아래·양쪽)/Smooth/Slope/Cone/3점 평면, PNG 높이맵(set/add/max), 감쇠 | — |
| 10 | Manipulation | ✅ | Smooth, Roughen, Melt, Grow, Weld, Distort, Displace, Shatter, Extrude, Blend | — |
| 11 | Operations | ✅ | Fill 계열 전부, Replace, Type Replace, Fill Nearest/Gaps/Unreachable, Waterlog, Gravity, Trigger Updates(+틱), Hollow, Analyze, Animated Rebuild | — |
| 12 | Autoshade | ✅ | AO/Sun/GI/복합, 팔레트 자동 정렬(클라이언트가 실제 렌더링하는 텍스처 평균색 × 틴트, CE 블록은 자체 텍스처), 디더, 대비, 팔레트 블록만 | 모드가 없으면 맵 색으로 정렬 |
| 13 | Tool Masks | ✅ | 블록/속성, `!`, `&`, `\|`, 괄호, #surface/#sky/#sel/#air/#solid/#existing, biome(), above()/below(), adjacent/neighbor, near(r,m), angle(min,max), y(a,b), offset, src(), 블록 쌓기식 마스크 편집기 | — |
| 14 | Clipboard | ✅ | 복사/잘라내기(자유형 선택 반영)/붙여넣기(마스크), 엔티티 복사, 가구, 블록 엔티티, 90° 회전, X/Y/Z 반전, 임의 각도 회전, 스케일(Nearest/RotSprite/Scale2x·3x) | — |
| 15 | Gizmos | ✅ | 마우스 핸들(이동 화살표·크기 상자·회전 고리, 끄는 동안 결과 윤곽 표시), 키 이동(방향키/PgUp·PgDn), 축 고정, 면 밀고 당기기, 선택 내용 회전·크기 변경(selection_transform) | — |
| 16 | Blueprint | ✅ | `.lbp`(gzip NBT, 썸네일·태그·설명·작성자), 브라우저(썸네일 목록·검색·태그 필터), .schem(Sponge v2/v3)·.nbt(구조물) 입출력, 가구·엔티티·블록 엔티티 포함 | — |
| 17 | Display Entity Editor | ✅ | Block/Item/Text Display 생성·편집·복제·제거·목록, 3D 핸들로 이동(1/16 스냅)·크기·회전, 묶기, 소환 명령 복사, 게임 중 조작점, 되돌리기 | — |
| 18 | Block Attribute | ✅ | 상태 편집, 충돌 상자·밝기·구조물 공허/방벽/빛 블록 시각화, 꽉 찬 히트박스, 유체 조준 | — |
| 19 | Utility | ✅ | 자(거리·맨해튼·크기·경사·방위), 주석(월드별 공유, 글자 방향 고정), 대상 정보, 참조 이미지 | — |
| 20 | History | ✅ | Undo/Redo(N단계), 목록·점프, 되돌리기 미리보기(바뀔 블록 빨간 표시), 바이옴·디스플레이·마커·월드 설정까지 기록, 브러시 획(대칭 포함) 병합 | — |
| 21 | World Properties | ✅ | 시간/날씨 설정·고정, 블록 드롭·불 번짐·몹 스폰·블록 중력·경작지 밟기·랜덤 틱, 무적 | — |
| 22 | Editor UI | ✅ | 자체 UI 편집기(7개 모드, 메뉴·도구 막대·크기 조절 패널·단축키), 도킹 HUD 패널(정보·기록·최근 패턴·카메라·뷰포트, 끌어서 배치), 보조 뷰포트(위·동서남북 정사영), UI 배율, 테마(어두움·밝음), 팔레트 분류, 블록 끌어다 놓기 | — |
| 23 | Camera | ✅ | 궤도 카메라(휠 확대, 방향키 팬), 고정 카메라, 블록으로 점프, 시점 저장/이동/고정, 노클립 — 도구 조준도 편집 카메라 기준 | — |
| 24 | Presets & Scripting | ✅ | 도구·브러시 프리셋(저장·공유 문자열), Lua(luaj 샌드박스, 명령어 수 제한) 스크립트 업로드·실행·브러시 | — |
| 25 | Advanced | ✅ | 작업별 권한(120개), 월드 화이트리스트, 진단, `/lb reload`, 용량·브러시 반지름 제한, 틱 분산 처리 | — |
| 26 | 지형 제작 | ✅ | 12종 지형 생성(실시간 격자 미리보기), 침식, 계단, 재질 층, 강, 도로, 동굴, 지형 찍기 브러시 | — |
| 27 | WorldEdit | ✅ | `//` 명령, 지팡이, 브러시, CE 블록·가구를 담는 스키메틱, `//regen`, 스냅샷, 3축 회전, 선택 도형, 피처·구조물. 모두 편집기에서도 조작 | `//perf`·`//fast`·`//timeout`·`//world`, FAWE 전용 명령, `.tar.gz` 스냅샷 |
| 28 | 내 렌더 거리 | ✅ | 모드 사용자별 최대 127청크 | — |

## 아직 없는 Axiom 기능
- 패널을 떼어 내 자유롭게 놓는 창(편집기는 좌우 패널 고정), 편집기 전용 이동 키(게임 설정의 이동 키를 쓴다)
- 움직이는 사진 주석. 주석·참조 그림은 긴 쪽 최대 64칸으로 줄여 보인다

## 설계 원칙
- **서버 권위**: 클라이언트는 의도(작업 이름 + 인자)만 보내고, 블록 결정·검증·기록은 서버가 한다. 클라이언트가 블록을 위조할 수 없다.
- **공유 생성기**: 도형/경로/패턴은 `common` 에서 실행 → 클라이언트 미리보기와 서버 결과가 같다.
- **지연 계획(Plan)**: 마스크는 블록을 쓰는 순간의 현재 상태로 판정, 대형 영역도 메모리 일정.
- **틱 예산**: `blocks-per-tick` 와 `millis-per-tick` 안에서만 편집 → 서버 TPS 보호.

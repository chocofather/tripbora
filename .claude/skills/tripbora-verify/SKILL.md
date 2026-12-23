---
name: tripbora-verify
description: 'Use when TripBora 변경의 영향 범위와 완료 검증을 확인하거나, 리팩토링 기준선, UI·모바일·브라우저 회귀 또는 빌드·테스트 결과를 검토할 때.'
---

# TripBora 변경 검증

[AGENTS.md](../../../AGENTS.md)의 작업 범위·안전 규칙을 적용한다. 분석이나 리뷰 요청에서는 읽기 전용으로 진행한다. 테스트 편의를 위해 실제 DB에 직접 연결하거나 Flyway 적용용 앱을 기동하지 않는다.

## 범위와 기준선

- 사용자가 허용한 읽기 전용 `git status --short`, `git diff`, `git diff --cached`와 신규 파일 목록으로 확인한다. Controller → Service → Mapper Interface → Mapper XML, Model/DTO, template·CSS·JS, Security와 관련 테스트 중 연결된 범위만 읽는다. 초기에는 호출·참조 관계, 재사용 후보, 함께 확인할 파일, 관련 테이블·컬럼과 불확실성을 기록한다. DB 구조가 필요하면 [스키마 레퍼런스](../../../docs/db/tripbora_schema_reference.md)와 migration을 대조한다.
- 리팩토링 전에 기준 커밋, OS·JDK·Node·브라우저, 명령, 통과·실패·건너뜀, 브라우저 폭·화면·동작과 성능 측정 조건을 남긴다. UI 이전은 대표 화면의 스크린샷·레이아웃·상태를 고정한다. 환경 차이를 기록하고 기존 실패를 신규 실패에서 분리한다. 성능 변경은 같은 입력·환경에서 전후 지표를 비교한다.

## 가능한 가장 작은 검증부터 실행

1. 문서 작업은 `git diff -- <수정 파일>`, `git diff --check`, `git status --short`와 링크·내용 대조를 수행한다. 미추적 문서는 일반 diff에 나오지 않으므로 파일 본문이나 `git diff --no-index -- <비교본> <파일>`로 추가 검사한다. 데이터 파일은 해당 계약을 검증한다.
2. 앱 변경은 관련 테스트부터 실행한다. 예: `./gradlew test --tests "패키지.테스트클래스.메서드"`(Windows는 `gradlew.bat`). 단순 UI/CSS에 새 테스트를 억지로 추가하지 않는다. Controller·JS·상태 변경은 핵심 회귀 1~2개를 우선하고, 저장·트랜잭션·업로드·fallback·인증·보안 변경은 실패 시 rollback, 권한·소유권·정합성을 확인한다.
3. 앱 변경은 `./gradlew compileJava`, 변경에 해당하는 Java·JS 테스트, 필요 시 전체 `./gradlew test`와 `git diff --check`, `git status --short`를 실행한다. JS 단위는 `src/test/js/*.test.cjs`·`*.test.js` 목록을 Node 테스트 러너에 넘긴다. `*.browser.cjs`는 스크립트의 MVC fixture 전제에 맞춰 별도로 실행한다. 고정된 상태와 동일한 명령으로 기준선과 비교한다.
4. 컴파일 실패는 `error:`와 파일·줄을, 테스트 실패는 `build/test-results/test/*.xml`의 failure/error와 테스트 메서드·핵심 메시지를 확인한다. 긴 로그는 핵심 원인과 프로젝트 stack frame만 요약하며 판정이 불확실하면 구분한다. 상세 Java 보고서는 `build/reports/tests/test/index.html`에 있다.

## 브라우저·운영 경계

- 모바일/공통 UI는 360, 390 또는 393, 430, 768, 1440에서 레이아웃·잘림·버튼·탭·메뉴·이미지 비율을 실제로 확인한다. `document.documentElement.scrollWidth <= document.documentElement.clientWidth`를 document 폭 통과 조건으로 쓴다. 초과하면 `getBoundingClientRect()`로 뷰포트 밖 요소를 찾고 의도한 내부 slider 스크롤과 구분한다.
- 공통 또는 기본 selector 변경은 1440에서 직접 확인한다. slider·drawer 등은 touch/swipe도 확인한다. UI 이전은 승인된 기준과 화면 이미지·색상·크기·간격·배치·애니메이션 및 JS 상호작용을 비교한다. 인증·세션·WebSocket 등 fixture로 흉내 낸 것과 실제 동작을 구분한다.
- 확인 대상은 승인된 로컬 URL 또는 안전한 fixture다. 브라우저 또는 실제 기기 접근이 없으면 미검증 범위와 사용자 확인 항목을 남긴다. UI 이전에 필요한 시각·실제 브라우저 확인이 끝나거나 확인된 overflow·desktop 회귀를 해소하기 전에는 다음 단계로 진행하지 않는다.
- 정적 리소스나 배포 관련 검증은 [운영 문서 10절](../../../docs/ops/production-architecture.md#10-배포-cssjs와-cdn-캐시)에 따라 실제 렌더링·해시 요청·HTTP·Content-Type·Console/Network 및 필요한 경우 `bootJar` 내부를 확인한다. 마이그레이션은 같은 문서 5-1절과 현재 버전을 대조해 정적 검토한다. 로컬 결과가 운영 컨테이너·DB에 적용됐다고 판단하지 않는다.

## 리뷰와 완료

- diff에 의도하지 않은 수정이 있는지 확인한다. 여러 계층 변경의 리뷰에서는 정확성, 회귀·rollback, 권한·CSRF·소유권, Jsoup, 파일 삭제·비공개 경계, Mapper/스키마 일치, JPA 도입·국가 ID 하드코딩, 비밀정보·검증 누락을 확인한다. 높은 위험부터 파일·줄, 구체적인 실패 시나리오와 수정 방향을 제시한다. 값이나 원본 로그는 그대로 보고에 붙이지 않는다.
- 신규 실패나 동작·디자인 회귀를 해결하기 전 다음 단계로 진행하지 않는다. 테스트 삭제, 검증 완화, 임의 기대값 변경으로 실패를 숨기지 않는다. 다른 원인인 기존 실패·환경 제약·미검증을 각각 기록한다. 변경 파일, 핵심 동작, 실행 명령과 결과, 필요한 수동 확인만 한국어로 보고한다.

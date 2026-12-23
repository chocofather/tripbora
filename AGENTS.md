# TripBora 공통 작업 규칙

이 문서는 AI 코딩 도구와 작업자가 함께 따르는 기준이다. Claude Code 전용 지침은 `CLAUDE.md`, 기술적 차단은 `.claude/settings.json`과 `.claude/hooks/`에 있다. 차단 장치가 허용한 명령에도 이 규칙을 적용한다.

## 최우선 절대 조건

- 정상 작동하는 모든 기능·비즈니스 로직, 기존 DB·사용자 데이터·정합성, URL·상태 코드·리다이렉트·다국어·SEO, 인증·인가·세션·CSRF·개인정보 보호를 보존한다. 기능 삭제·단순화, 더미 코드나 Mock 데이터로 실제 기능 대체를 금지한다.
- UI/UX, CSS·JavaScript 동작, 색상·크기·여백·레이아웃·애니메이션·모바일 반응형을 보존한다. CSS/JS를 임의로 재작성하거나 삭제하지 않는다. 프레임워크 전환에 불가피한 변경은 이유와 영향을 설명하고 사전 승인을 받은 뒤 동등성을 검증한다. 디자인 가이드라인은 신규 UI나 승인된 UI 변경 범위에 적용한다.
- 리팩토링은 운영 코드·DB·파일 저장소와 격리된 개발 환경에서 진행한다. 운영 배포·재시작은 별도 승인과 검증 후 사용자가 수행한다. UI 라이브러리나 CSS 프레임워크는 승인된 변경 범위에서만 도입한다.

## TripBora 2.0 작업 원칙

- RESTful API Architecture와 Modular Monolith를 장기 목표로 삼는다. Web/Mobile 확장을 고려하되 기존 HTML, URL, 업무 정책을 유지한다. 계획은 `docs/refactoring/TripBora_2.0_ROADMAP.md`에서 확인하고 승인된 단계만 진행한다. 로드맵이 없으면 사용자에게 기존 파일 배치를 요청한다.
- 승인된 도메인 단위로 기존 REST·MVC, 호출자와 서비스·Mapper·파일·보안 경계를 분석하고 구현한다. 기존 API와 업무 로직을 우선 재사용하고, 도메인 안의 논리적 변경은 검토 가능한 diff로 나눈다.
- REST API 전환, 모듈화, Clean Code 개선, 디자인 패턴, 프론트엔드 전환은 각각 검토·검증 가능한 작업으로 나눈다. SOLID·DRY·KISS·YAGNI, 높은 응집도와 낮은 결합도를 지향한다. if문 개수보다 불필요한 분기·중첩·반복과 이해하기 어려운 로직을 개선한다. 패턴은 실제 문제를 풀 때 적용하며 과도한 추상화와 불필요한 클래스 생성을 피한다.
- 미사용·중복 코드를 제거하기 전에 정적 참조, Spring DI, Reflection, MyBatis XML, Thymeleaf, JavaScript 동적 호출을 확인하고 회귀 검증한다. 주요 클래스·공개 인터페이스·복잡한 업무 로직·설계 의도는 한국어 주석과 필요한 Javadoc으로 설명한다. 명백한 코드는 주석으로 반복하지 않는다.

## 작업 범위와 보고

- 작업 시작 시 사용자가 Git 조회를 금지하지 않았다면 `git status --short`로 작업 트리를 확인한다. 이미 있는 변경을 되돌리지 않는다. `git commit`, `git push`, 기존 변경을 폐기하는 `git reset`, `git restore`, `git checkout`은 실행하지 않는다. Git 반영은 사용자가 한다.
- 분석·검토·설계·계획은 읽기 전용이다. 명확한 구현 요청은 그 범위의 승인이다. 아키텍처·DB 범위 확대, 충돌하는 요구, 중대한 불확실성은 사용자에게 확인한다. 요청받은 단계까지만 수행한다.
- 관련 파일과 호출 경계만 읽고 기존 구조·스타일과 Service·Mapper·Fragment·CSS·JS·preview·renderer·파일 저장 서비스를 재사용한다. 대량 문자열 치환과 광범위한 재구성을 피한다.
- 대화와 보고는 한국어로 한다. 식별자, 경로, URL, 명령, 오류 메시지는 실제 표기를 유지한다. 개별 API마다 작업을 끊지 않고 승인된 도메인 구현과 자동 검증을 마친 뒤 변경 파일·동작·검증 결과·미확인 사항을 함께 보고한다. 실제 데이터 변경과 위험 작업은 영향과 정리·복구 범위를 설명하고 필요한 별도 승인을 받는다.

## 코드와 공통 경계

- Java 17, Spring Boot 3.5.16, Spring Security, Thymeleaf, MyBatis XML, Gradle, MySQL 9.2.0(Docker), Flyway. 버전·설정은 `build.gradle`, `application*.yml`, Compose를 확인한다.
- 기본 흐름은 Controller → Service → Mapper Interface → Mapper XML → MySQL이다. `repository/<feature>/`와 `src/main/resources/mapper/`의 대응 파일을 확인한다. MyBatis를 JPA/Hibernate로 전환하지 않는다. 관리자 Controller/템플릿과 사용자 영역을 분리하고 기존 Form/DTO, 변환, Validation과 기능별 예외 패턴을 따른다.
- 공통 화면·로그인 동작에 영향을 주면 `GlobalModelAttributes`, `GlobalRequestControllerAdvice`, `CustomLoginSuccessHandler`, `CustomLogoutSuccessHandler`, 관련 Security 설정을 먼저 확인한다.
- 국가·지역 ID는 하드코딩하지 않고 기존 Mapper 또는 Service로 조회한다. `CountryCategoryLoader`는 `json/country_categories.json`을 읽고 `CountryCategorySeedTransactionService`를 통해 누락을 채운다. 기동 시 기존 데이터·트랜잭션·실패 동작을 보존한다.

## 보안·파일·비밀정보

- `/admin/**`는 ADMIN, `/mypage/**`는 로그인한 USER 또는 ADMIN 영역이다. 실제 인증·권한·소유권과 예외 경로를 코드에서 확인한다. 기본 접근 정책과 기존 Spring Security·CSRF를 보존하고 상태 변경 endpoint는 `SecurityConfig`의 접근·CSRF matcher를 함께 검토한다. `WebSecurityIgnoreConfig`의 Filter Chain 제외와 `permitAll`을 구분한다. 회원 인증은 DB 기반 `CustomUserDetailsService`를 따른다.
- 사용자 HTML의 Jsoup sanitizing을 유지한다. 에디터 이미지는 `EditorImageUploadApi`, 저장은 `service/file/`의 기존 기능을 우선 확인한다. 실제 저장은 `custom.upload-path`와 환경 설정을 따르고 샘플 업로드와 구분한다. 다이어리·표지 비공개 저장소를 정적 경로에 노출하지 않는다. 실패·삭제·rollback에서 DB와 파일 일관성을 확인한다.
- 비밀번호, API key, SMTP/OAuth 인증정보, 토큰, secret, private key는 소스·문서·테스트·프롬프트·Git에 기록하지 않는다. 환경변수 또는 Git·Docker 빌드 컨텍스트에서 제외된 로컬 설정을 사용한다. 비밀값을 요청하거나 출력·로그에서 보고로 옮기지 않는다.

## DB와 Flyway

- AI 에이전트는 SQL 도구·터미널·IDE를 통해 DB에 직접 접속하거나 SQL을 실행하지 않는다. 조회·적용 확인도 포함한다. 승인되지 않은 스키마 변경과 실제 적용을 위한 DEV/PROD 앱 기동을 금지한다.
- Model, Mapper Interface/XML, JOIN·SQL, 신규 컬럼·테이블, FK·INDEX·CHECK, 저장 구조 작업 전 `docs/db/tripbora_schema_reference.md`의 관련 정의를 확인한다. reference와 dump는 스냅샷이며 실행용 migration이 아니다. 충돌하면 구성과 migration을 대조하고 확인 불가 시 추측하지 않는다. 사용자 적용 확인 전 reference를 적용 완료 상태로 갱신하지 않는다.
- 승인된 schema/data 변경은 `src/main/resources/db/migration/V<version>__<description>.sql`만 사용한다. `20261014.0` baseline보다 높고 기존 파일보다 뒤인 버전을 쓴다. 적용됐거나 적용 여부가 불명인 migration은 수정·이름 변경·삭제하지 않는다. 예: `V20261015_001__add_course_structure.sql`. 후속 수정은 새 migration으로 작성한다. 파괴적 변경은 새 구조 → 데이터 전환 → 코드 전환 → 안정화 후 제거 순으로 설계한다.
- AI 에이전트의 작성·정적 검토 → 사용자 DEV 기동 시 Spring Boot Flyway 자동 적용 → 사용자 검증·Git 반영 → PROD Docker 배포 시 자동 적용. 수동 Workbench/DBeaver SQL과 별도 Flyway 컨테이너는 배포 절차에 사용하지 않는다. 실패를 무시하거나 검증을 끄지 않고 기동 로그와 사용자 확인을 근거로 판단한다. `FLYWAY_BASELINE_ON_MIGRATE`는 처음 편입할 때만 사용하며 평소 `false`다. `flyway_schema_history`는 인프라 메타데이터다. DB dump·임시 SQL은 Git 제외, versioned migration은 Git 관리 대상이다.

## 운영 설정

- Docker·Cloudflare·배포·운영 DB 작업 전에 `docs/ops/production-architecture.md`와 Compose를 대조한다. 환경은 리팩터링 DEV, 기존 DEV, PROD 세 가지이며 명령 전에 Compose 파일과 project를 확인한다.
- 리팩터링 DEV는 `TripBora-refactor` 클론의 `compose.refactor.yaml`, project `tripbora-refactor`, Spring 프로필 `refactor`다. 앱은 `http://127.0.0.1:8181`, 메일 확인(Mailpit)은 `http://127.0.0.1:8182`이며 HAProxy만 포트를 게시한다. DB `tripbora_refactor`와 메일 서버는 내부 네트워크에 있고 호스트 포트가 없다. 기동은 `dev/refactor/dev.ps1`, 단계별 통합 검증은 `dev/refactor/*/run.ps1`을 사용자 승인 후 사용한다. `dev/refactor/replica.ps1`은 원본 DEV DB를 조회·덤프하므로 AI 에이전트가 실행하지 않는다. 세부 구성은 운영 문서 6.1절을 따른다.
- 기존 DEV는 `TripBora` 클론의 `compose.yaml`, project `tripbora-dev`, `tripbora-dev-mysql`, 앱 8081, DB `127.0.0.1:3308` → 3306이다. DB명은 `.env.docker.local`의 `DB_NAME`을 확인한다. 호스트 DEV는 `DB_URL`을 명시하며 application.yml의 3306 fallback과 혼동하지 않는다.
- PROD는 MacBook Air Docker Desktop, `compose.prod.yaml`, project `tripbora-prod`, `tripbora-prod-app`/ `tripbora-prod-mysql`, DB `tripbora_prod`, 호스트 앱 8080/DB 3307 loopback이다. 컨테이너 앱은 `mysql:3306`에 연결한다. Cloudflare Tunnel은 Mac 앱으로 요청을 전달한다. 사용자 승인 범위에서 운영 문서의 env·Compose·백업·중단·복구 절차를 따른다.

## 화면·검색·정적 리소스

- 공통 header·button·card·form·spacing을 재사용한다. 승인된 UI 범위에서는 밝은 neutral 배경, compact 버튼·절제된 hover와 명확한 정보 위계를 적용한다. 과도한 갈색·그림자·gradient·animation과 복잡한 화면을 피한다.
- 일반 사용자 검색은 header `/search`에 모은다. `/destinations`, `/travel-info` 등에 중복 검색을 추가하지 않는다. 다국어도 기존 경로를 우선 확장한다. 관리자·기능상 필수 검색은 예외다.
- 새로 추가하거나 수정한 로컬 CSS/JS는 `WebConfig`의 내용 해시, `ResourceUrlEncodingFilter`, `StaticResourceDialect`를 사용한다. `th:href`/`th:src`를 우선하고 공통·페이지별·독립·fragment·동적 로딩까지 적용한다. 고정 URL, 수동 query 버전, 해시 수동 계산·하드코딩을 도입하지 않는다. CSS `@import`/`url(...)` 의존 리소스와 부모 CSS 캐시도 확인한다.
- 새 참조는 브라우저에서 렌더링 HTML·해시 URL·HTTP·Content-Type·404·Console/Network를 검사한다. 배포 시 `bootJar`의 최신 파일과 경로 대소문자를 확인한다. Cloudflare의 해시 캐시 계약·기존 HTML/외부 CDN/WebJar/업로드 정책을 유지한다. 전체 `no-cache`나 HTML CDN 캐시로 우회하지 않는다. 변경 시 운영 문서 10절도 갱신한다.

## 검증

- 리팩토링 전에 동작·화면·테스트 기준선을 기록하고 기존 실패와 신규 실패를 구분한다. 신규 실패나 회귀를 해결하기 전 다음 단계로 진행하지 않는다. 테스트 삭제·조건 완화·임의 기대값 변경으로 실패를 숨기지 않는다. UI 이전은 시각적 회귀와 실제 브라우저 동작을 검증한다. 성능 최적화는 조건과 전후 측정을 기록한다.
- 앱 코드 변경은 관련 최소 테스트부터 시작해 `./gradlew compileJava`, 관련 테스트, `git diff --check`, `git status --short`를 실행한다. 일반 조회는 계약·Service 회귀 테스트를 중심으로, 일반 CRUD는 자동 테스트와 대표 실데이터로 검증한다. 인증·인가·개인정보·관리자 권한·삭제·파일·트랜잭션 경계는 집중 검증한다. 전체 `./gradlew test`는 주요 도메인 완료와 마일스톤에서 실행한다. 문서는 해당 diff·diff --check·status, 데이터는 계약을 검증한다. 문서·데이터 작업에 Gradle compile/test를 강제하지 않는다.
- 기존 Gradle·MockMvc·JS 테스트, 브라우저 fixture·러너에서 공통 검증을 자동화한다. 도메인 대표 실데이터 검증은 같은 승인된 격리 DEV 빌드에서 묶어 기능별 브라우저 스크립트와 사용자 수동 실행·재빌드 횟수를 줄인다.
- Phase 05는 REST 계약·핵심 업무 로직·보안, Phase 08은 프론트엔드 연동, Phase 09는 성능·종합 보안, Phase 10은 전체 사용자 흐름·운영 배포·롤백을 검증한다. 이관 항목은 증거·근거·대상 단계를 문서에 남긴다. 신규 결함과 보안 문제는 해소하고, 검증하지 못한 항목은 미완료 상태를 유지한다.
- 단순 UI 수정에 새 테스트를 강제하지 않는다. Controller/JS/상태 변경에는 핵심 회귀를, 저장·트랜잭션·업로드·fallback·보안 변경에는 rollback·권한·소유권·정합성 경계를 확인한다. 실패는 이전 기록과 비교하고 결과를 구분한다.
- 모바일/공통 UI는 360, 390 또는 393, 430, 768, 1440 폭의 실제 브라우저 레이아웃과 document 가로 overflow, desktop 회귀, 해당 화면의 터치 동작을 확인한다. 인증·세션·WebSocket·브라우저 상태는 실기와 자동 검증을 구분한다. 미확인 항목은 확인 방법과 함께 보고한다.

## 여행지 JSON 및 반복 작업

- “여행지 JSON 만들어줘” 또는 “제외된 여행지 다시 만들어줘” 요청은 `.claude/skills/tripbora-destination-import/SKILL.md`를 열어 수행한다. 자동 노출되지 않아도 직접 읽는다. `docs/destination-import-master.json`이 없으면 중단하고 사용자에게 파일을 요청한다. `docs/destination-registration.md`와 `docs/destination-import-master.json`의 `generatedAt`·계약을 확인한다. 코드·DB 수정 없이 스킬의 조사·좌표·번역·제외·저장·검증 규칙을 따른다.
- 검증·모바일 확인은 `.claude/skills/tripbora-verify/SKILL.md`를 사용한다. 과거 계획·복구 기록은 현행 절차와 구분한다.

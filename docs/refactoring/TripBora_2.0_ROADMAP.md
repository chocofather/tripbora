# TripBora 2.0 — Master Roadmap

- 작성일: 2026-12-12
- Windows 독립 DEV(8181)에서 Phase 02·03의 기준선을 확보하고 Phase 04의 랜덤 여행 본문 POC를 구현·비교했다. 2026-12-13에 DEV 데이터 복제본과 외부 연동 복구 상태를 개발 환경 문서에 반영했다.
- 목적: 기존 운영 서비스를 보존하면서 웹·앱 공통 REST API, 모듈러 모놀리스 및 현업 수준의 코드 품질을 갖춘 여행 플랫폼으로 발전시킨다.
- 이 문서는 개발 계획이다. 현재 구현 상태나 테스트 통과를 보증하지 않는다.

## 0. 최우선 절대 원칙 (P0)

- 현재 정상 동작하는 모든 기능, 비즈니스 규칙, 데이터 및 사용자 흐름을 보존한다.
- 기존 UI/UX, CSS, JavaScript, DOM 기반 동작, 색상, 폰트, 간격, 모달, 애니메이션, PC·모바일 반응형 레이아웃을 임의로 변경하지 않는다.
- 기존 CSS/JS 원본을 우선 재사용한다. 프레임워크 호환을 위한 수정도 별도 영향 분석 및 사용자 승인 후 진행하며, 화면과 동작의 동등성을 검증한다. 새로운 UI 라이브러리나 CSS 프레임워크를 임의 도입하지 않는다.
- 기존 URL, HTTP 상태, canonical, hreflang, sitemap, robots.txt, 구조화 데이터, 이미지 주소 및 검색엔진 소유권 확인을 보존한다. 색인 및 순위 유지 자체는 외부 검색엔진의 판단이므로 보장하지 않는다.
- 인증·인가, CSRF, HTML sanitizing, 비공개 파일, 동의 철회, 개인정보 파기, 실시간 협업 등 기존 정책을 약화시키지 않는다.
- MySQL, MyBatis, Flyway 및 기존 데이터를 최대한 유지한다. 적용된 Flyway migration은 변경·삭제하지 않는다. 승인 없는 스키마 변경, DB 직접 접속·SQL 직접 실행, 운영 재시작을 금지한다. 기존 사용자 주도 migration 절차를 따른다.
- AI 에이전트는 commit/push 및 기존 변경사항 폐기 명령을 직접 실행하지 않는다. 사용자가 직접 수행한다. 운영 배포는 별도 승인 및 검증 후 사용자가 진행한다.
- 기존 운영 코드·DB·파일 저장소와 격리된 개발 환경에서 작업한다. 변경 범위와 위험에 맞춰 검증하고 실패와 미검증 항목을 기록한다.
- 테스트를 통과시키기 위해 삭제·완화하거나 실제 기능을 더미로 대체하지 않는다. 확인되지 않은 데드 코드를 삭제하지 않는다.
- REST 전환, 모듈화, 동작 보존형 정리, 성능 개선을 구분한다. 도메인 단위의 작업 안에서 검토 가능한 논리적 변경으로 diff를 구성하고, 회귀 검증과 롤백을 통해 위험을 통제한다.

## 1. 최종 목표

- RESTful API Architecture
- Modular Monolith
- Clean Code & SOLID
- Design Patterns
- Technical Debt Reduction
- Performance Optimization
- Web & Mobile Platform
- Code Documentation
- Automated & Regression Testing
- Security & Data Integrity
- SEO & Backward Compatibility
- DevOps & Deployment Reliability
- Reusable Software Modules

### 확정 기술 스택

| 영역 | 기술과 역할 |
|---|---|
| 백엔드 및 API | Spring Boot, Modular Monolith, RESTful API. 웹과 향후 Android·iOS 앱의 공통 백엔드로 설계한다. |
| 웹 프론트엔드 | Next.js + TypeScript. 최종 전환 대상 후보에서 Nuxt와 일반 React SPA를 제외한다. |
| 데이터 | 기존 MySQL, MyBatis, Flyway를 유지한다. |
| 실시간 | 기존 WebSocket/STOMP를 유지한다. |
| 인프라 | Docker Compose |

모바일은 Next.js와의 기술 연관성과 TypeScript 코드 재사용 가능성을 고려해 React Native + Expo를 우선 검토한다. Flutter와의 최종 비교 및 확정은 Phase 11에서 진행한다. MSA·Redis·새 ORM·다른 DB는 요구와 측정 근거 없이는 도입하지 않는다.

## 2. 단계별 체크리스트

### Phase 00 — AI 개발 환경 및 문서 정리 (완료)
- [x] AGENTS.md, CLAUDE.md, README.md, .claude/, .agents/, .codex/, docs/ 및 참조 관계 조사
- [x] 중복 규칙, 오래된 문서, 실제 설정과 충돌하는 규칙 분류
- [x] 기존 규칙의 유지/통합/이전/삭제 후보 매핑 작성
- [x] AGENTS.md에 P0, 작업 범위, 보안, DB·Git 제한, 검증, 참조 규칙 집중 (4,000~6,000자 목표, 필수 규칙 우선)
- [x] 여행지 JSON 생성 전체 계약과 제외 항목 재생성 규칙을 Codex용 작업별 Skill로 이전; 관련 기존 docs 유지
- [x] DB migration, 기능 검증, 모바일 검증 등 필요한 세부 지침만 Codex용 Skill 또는 기존 문서로 정리
- [x] Claude Hook의 모의 판정과 Codex·IntelliJ의 기술적 차단 범위 확인
- [x] Codex·IntelliJ의 실행 경로 전체에 대한 차단 한계와 Phase 01 환경 격리 방안을 사용자 승인
- [x] CLAUDE.md와 .claude/의 유효 규칙 이전 및 로컬 보관. 사용자 승인에 따라 기존 Claude Hook·설정과 `.mcp.json` 유지
- [x] README는 현재 운영 사실을 유지; 목표 아키텍처를 구현 완료처럼 표기하지 않음
- [x] Git 반영 후보 10개 파일의 diff·링크·경로·비밀정보와 애플리케이션 변경 여부 점검
- [x] 운영 문서의 로컬 계정명 경로 4곳 일반화 및 스키마 레퍼런스 공개 범위·테스트 참조 점검
- [x] 사용자가 검증된 대상을 GitHub `main`에 반영 (`1d2ecee7`)

#### 2026-12-12 최종 점검 결과

- **지침·스킬.** 세션에 제공된 프로젝트 지침과 루트 `AGENTS.md`의 내용을 대조했다. 현재 세션의 스킬 목록에서 `tripbora-destination-import`, `tripbora-verify`를 확인하고 각 `SKILL.md`를 읽었다. 사용자가 이 검증 범위와 결과를 승인했다. [AGENTS.md 로딩 문서](https://developers.openai.com/codex/guides/agents-md)
- **기술적 차단.** Claude Hook의 모의 입력에서 기본 DB·Git 금지 사례는 종료 코드 `2`로 차단됐고 `mysql.exe`와 `git clean -fd`는 통과했다. Codex의 `workspace-write` 세션은 `.git` 쓰기 및 네트워크 접근을 제한한다. 사용자 `default.rules`에는 검사한 DB·Git 명령과 맞는 항목이 없었다. 임시 규칙에서 `codex execpolicy check`는 Git·MySQL 명령의 일치 사례를 `forbidden`으로 판정했고, Docker를 통한 MySQL 실행 형태는 같은 규칙에 일치하지 않았다. IntelliJ MCP의 DB·터미널·실행 구성 도구는 현재 노출되어 있다. MCP 서버 전송을 끄거나 도구를 제한할 수 있으며, Codex 셸의 명령 규칙은 IDE 실행에 별도로 적용되지 않는다. 실제 금지 동작은 실행하지 않았다. [Codex 명령 규칙](https://developers.openai.com/codex/rules), [Codex MCP 설정](https://developers.openai.com/codex/mcp), [IntelliJ MCP 설정](https://www.jetbrains.com/help/idea/mcp-server.html)
- **사용자 승인과 후속 안전 조건.** 사용자는 Codex·IntelliJ의 모든 실행 경로에서 기술적 차단을 보장할 수 없다는 한계를 수용했다. `AGENTS.md`의 DB 직접 접근·SQL 실행·Git commit/push·위험 명령 금지 규칙을 계속 적용한다. 전역 Codex 설정과 IntelliJ 호스트 설정의 변경 권한은 사용자에게 있다. 기존 Claude Hook·설정과 `.mcp.json`은 현 상태로 보존한다. 추가 안전성은 Phase 01에서 운영 환경과 독립 개발 환경을 분리하여 확보한다.
- **Git·운영 문서.** 로컬 `main`의 `HEAD`는 `678ffd66`이며 로컬 `origin/main`과 차이 0건, 스테이징 0개, 후보 수정 5개·신규 5개다. 후보에서 실제 인증정보 값이나 DB 데이터 행을 발견하지 않았고, 애플리케이션 소스·설정·테스트·마이그레이션 diff는 없다. [운영 문서](../ops/production-architecture.md)의 계정명 포함 절대경로 4곳을 홈 디렉터리 기준 경로로 일반화했다.
- **스키마 공개 범위.** [스키마 레퍼런스](../db/tripbora_schema_reference.md)는 정식 116개 테이블 구조 및 DEV 수동 백업 테이블 정의 1개의 정적 스냅샷이다. 원본 DB 덤프, 데이터 행, 인증정보, 여행지 마스터, 비밀 설정은 Git 반영 범위에서 제외한다. 레퍼런스를 읽는 테스트 파일 35개를 정적으로 검토한 결과 `diary_elements_backup_before_a5` 참조나 전체 테이블 수에 대한 검증은 발견되지 않았다. 부록은 DEV 구조 이력을 보존하기 위해 유지하며 스키마 정의와 테스트 계약은 그대로 둔다.

Phase 00은 사용자 최종 검증 승인과 GitHub 반영으로 완료됐다. Phase 01 작업 시작 시 로컬 `main`과 `origin/main`은 `1d2ecee7`을 가리켰고 작업 트리는 깨끗했다.

완료 기준: 규칙 손실·충돌 없이 Codex 단일 핵심 지침 체계 확립. 애플리케이션 코드·DB·운영환경 변경 없음.

### Phase 01 — 안정 버전 고정 및 격리 환경
- [x] 로드맵의 기술 결정과 Phase 00 완료 기록을 사용자 주도로 `main`에 반영. 반영 직후 `HEAD`와 `origin/main` 일치 및 작업 트리 clean 확인. 리팩토링 브랜치의 분기 기준은 `2ec913f8f9a34ecd34ceabe8b5743fdaef7231a6`으로 확정
- [x] 사용자가 운영 이미지·JAR·DB·파일·Compose·env 등 10개 백업의 SHA-256을 검증하고 복원 DB와 세 파일 저장소를 개별 대조
- [x] Windows 독립 clone `TripBora-refactor`에서 확정 SHA로 로컬 `refactor/tripbora-2.0` 브랜치 생성
- [x] 전용 Compose·MySQL 볼륨·내부망·파일 경로·Mailpit 구성. 당시 Compose 모델과 독립 빌드 JAR에서 Flyway 20개 및 로컬 비밀 설정 파일 제외를 확인했다.
- [x] 사용자가 Windows에서 `dev.ps1 Up`을 실행해 Spring, Flyway `20261106.001`, 로컬 HTML·Mailpit, DB 볼륨·마운트·네트워크·포트를 검증했다. MySQL·Spring Boot·Mailpit·HAProxy 모두 Healthy로 보고했다.

#### 운영 배포 전 필수 검증으로 이관 · 6건 모두 미검증

- [ ] 운영 앱 이미지를 복원 DB·파일로 격리 기동하고 동작 확인
- [ ] 별도 Docker 엔진에서 이미지 아카이브를 복원하고 이미지 ID와 JAR SHA-256 대조
- [ ] 운영 Git SHA와 실행 이미지의 직접 연결 증명
- [ ] DB와 파일의 동일 복구 시점 확인
- [ ] Cloudflare Tunnel 복구 검증
- [ ] 검증된 운영 커밋에 대한 안정 태그 `stable/tripbora-pre-2.0` 확정

#### 2026-12-12 운영 조회 결과

| 항목 | 사용자 확인 결과 |
| --- | --- |
| 운영 Git 체크아웃 | `678ffd666cda1f152b04fca461fe297d275ffa75`, clean |
| App 이미지 ID | `sha256:43fd28c921e2216a116f62e51944622c1f0645ea3828961e4497b893640ea7af` |
| MySQL 이미지 ID | `sha256:0596fa224cdf3b3355ce3ddbfd7ce77be27ec9e51841dfc5d2e1c8b81eea69d2` |
| 실행 JAR SHA-256 | `03f872493640a069edee27a7fbecea5970364a072ef6806f028204f35f2c4707` |
| 플랫폼·서비스 상태 | `linux/arm64`, 앱 `running`, MySQL 9.2.0 `healthy` |
| 앱 시각 (UTC) | 이미지 생성 `2026-12-11T18:18:25.669149634Z`, 컨테이너 생성 `2026-12-11T18:18:33.042487596Z`, 관측된 시작 `2026-12-11T18:18:34.958705972Z` |
| Flyway 기동 로그 | 21건 검증, `20261024.002`에서 10건 적용 후 `20261106.001` |
| 실행 이미지 Git revision | `unavailable`. 위 체크아웃과 실행 이미지의 직접 연결 증거 미확인 |

운영 체크아웃 SHA가 분기 기준 SHA의 선행 커밋임을 로컬 Git 이력에서 확인했다. 기존 배포·빌드 기록과 사용자의 배포 확인을 이미지 ID 또는 JAR 해시와 대조해 전체 SHA가 입증되면 `stable/tripbora-pre-2.0`의 대상을 확정한다. 현재는 보류한다. 실제 배포 시각과 관측된 컨테이너 시작 시각의 관계도 배포 기록으로 대조한다.

#### 2026-12-13 사용자 백업·복원 검증 결과

| 대상 | 확인한 범위 |
| --- | --- |
| 운영 DB·호스트 | 최신 Flyway `20261106.001`, 실패 0건. 127개 테이블 모두 InnoDB. MacBook Air FileVault 활성화 |
| 운영 백업 | `~/tripbora-backups/phase01-20261212T181520Z-1JUSVd`, 2.5 GB. 컨테이너 변경 없이 수집, SHA-256 10/10 통과 |
| 백업 파일 | `app.jar`, `docker-images.tar`, `compose.prod.yaml`, `docker-prod.env`, `runtime-metadata.txt`, `tripbora_prod.sql`, `db-metadata.txt`, `uploads.tar`, `diary-private.tar`, `cover-library-private.tar` |
| DB 복원 | `tripbora-phase01-restore-mysql`, 볼륨 `tripbora-phase01-restore-mysql-data` 유지. MySQL 9.2.0, `network=none`, `PortBindings={}`. 테이블 127개, Flyway 이력 21개, 최신 `20261106.001`, 실패 0건. 복원 전용 무작위 root 비밀번호는 복원 컨테이너 환경에 보관 |
| 파일 복원 | `~/tripbora-backups/phase01-file-restore-rwnIt2`의 `uploads`·`diary-private`·`cover-library-private` 모두 `MATCH`. 사용자가 rsync dry-run과 체크섬으로 확인 |
| 앱 실행 조건 | `linux/arm64`, `/app`에서 `java -jar app.jar`. 운영 이미지의 격리 기동과 HTTP 응답은 배포 전 검증으로 이관 |

#### macOS 격리 복원 검증 절차 · 실제 실행 미검증

사용자가 운영 배포 전에 [Mac 격리 검증 스크립트](../ops/phase01-restore-app.sh)를 실행한다. 검증에 사용하는 로컬 Docker context와 증거 파일을 명시한다. `~/tripbora-backups`는 심볼릭 링크가 없는 사용자 소유 `0700` 디렉터리여야 한다. Bash, Docker CLI, OpenSSL, `shasum`, `rsync`, Perl의 `File::Find`·`Digest::SHA`가 필요하다.

**필수 증거.** 복원 작업 기록과 독립적으로 보존한 원본 백업 체크섬을 근거로 저장소 외부에 증거 파일을 준비한다. 파일은 ASCII `key=value` 형식과 LF를 사용하며 키는 한 번만 쓴다. `$TRUSTED_SHA256`은 이 증거 파일의 SHA-256을 신뢰할 수 있는 별도 기록에서 가져온 값이다. 실행 직전에 현재 파일을 해시해 신뢰 기록을 대신하거나 파일·볼륨의 현재 상태만으로 복원 출처를 단정하지 않는다.

| 모드 | 필요한 증거 항목 |
| --- | --- |
| 공통 | `backup_id`는 위에 기록한 백업 ID, `docker_images_sha256`은 원본 `docker-images.tar`의 SHA-256, `restore_engine_id`는 검증된 복원 DB 엔진의 ID다. |
| `--verify-archive` | `archive_engine_id`는 복원 DB 엔진과 별개인 전용 로컬 엔진의 ID다. 검증 시작 시 이미지·컨테이너·볼륨이 비어 있어야 한다. |
| `--restore` | `restore_db_id`는 복원 당시 기록한 전체 컨테이너 ID, `restore_volume_created_at`은 볼륨의 `CreatedAt` 값, `restore_schema`는 복원한 업무 스키마다. `dump_sha256`, `uploads_sha256`, `diary_private_sha256`, `cover_private_sha256`은 각각 `tripbora_prod.sql`과 세 파일 아카이브의 원본 SHA-256이다. 전용 DB 볼륨은 복원 전에 지정한 `io.tripbora.phase01.backup` 및 `io.tripbora.phase01.dump-sha256` 레이블과 일치해야 한다. `restored_tree_sha256`은 검증된 파일 아카이브를 격리 경로에 복원·대조한 결과의 파일 트리 해시다. |

파일 트리 해시는 세 저장소 이름을 포함한 상대 경로를 원래 바이트 순서로 정렬해 계산한다. 디렉터리는 `D\0경로\0`, 일반 파일은 `F\0경로\0파일의 소문자 SHA-256\0`을 이어 붙인 뒤 전체를 SHA-256으로 해시한다. `\0`은 NUL 바이트다. 빈 디렉터리를 포함하며 심볼릭 링크와 특수 파일을 거부한다. `--restore`에서 동일 방식으로 실제 테스트용 복제본을 검사한다.

기존 기록에는 백업 10개 검증 결과와 복원 요약이 남아 있다. 실행에 필요한 개별 SHA-256, 엔진·컨테이너 식별값, 볼륨 레이블 및 파일 트리 해시는 이 기록만으로 확인할 수 없다. 사용자가 기존 검증 자료를 대조해 증거를 확보해야 한다. 출처를 증명할 수 없는 항목은 원본 백업의 신뢰 체크섬을 먼저 확보하고, 별도로 승인된 격리 복원에서 작업 시점의 증거를 기록한다. 기존 볼륨에 소급해서 레이블을 붙이거나 증거 없이 실행하지 않는다. 새 복원 대상을 사용해야 하는 경우 스크립트의 고정 복원 대상과 함께 별도 검토한다.

```bash
bash docs/ops/phase01-restore-app.sh --verify-archive "$ARCHIVE_CONTEXT" "$EVIDENCE_FILE" "$TRUSTED_SHA256"
bash docs/ops/phase01-restore-app.sh --restore "$RESTORE_CONTEXT" "$EVIDENCE_FILE" "$TRUSTED_SHA256"
bash docs/ops/phase01-restore-app.sh --cleanup "$RUN_ID" "$ORIGINAL_CONTEXT" "$EVIDENCE_FILE" "$TRUSTED_SHA256"
```

- **아카이브 모드.** private 작업 경로에 아카이브를 복사해 해당 바이트의 SHA-256을 확인한 뒤 전용 엔진에 로드한다. 예상 이미지 2개의 ID와 `linux/arm64` 플랫폼, 격리된 검사 컨테이너에서 JAR SHA-256을 대조한다. 로드한 이미지와 태그는 증거로 전용 엔진에 남긴다. 로드 이후 실패하여 다시 검증할 때도 빈 전용 엔진이 필요하다.
- **앱 복원 모드.** 기존 복원 DB의 이미지·볼륨·loopback 격리와 백업·파일 해시를 확인한 뒤 실행 ID가 붙은 임시 `SELECT` 계정, 검사·앱 컨테이너, 설정 및 파일 복제본을 만든다. Spring 기동, Flyway 적용 전후 이력 일치, 필수 HTML, 공개 이미지의 상태·MIME·바이트, 비공개 파일 경로의 익명 401과 HTML 로그인 302가 모두 확인돼야 한다. 익명 차단은 기대 결과이며, 기동 로그의 DB 권한·읽기 전용 파일·스케줄 작업 오류는 실패로 처리한다. 계정 소유권·PIN 동작 및 DB와 파일의 동일 복구 시점은 별도 검증 항목으로 남긴다.
- **정리와 보고서.** 스크립트는 정상 또는 오류 종료 시 실행 ID가 일치하는 컨테이너와 임시 계정만 제거하고, `~/tripbora-backups/phase01-runs/<RUN_ID>/private`의 설정·자격 증명·파일 복제본을 정리한다. 원본 백업, 기존 복원 DB·볼륨·파일과 아카이브 엔진에 로드한 이미지는 삭제하지 않는다. 실행 기록과 비밀값·개인정보를 제외한 `result.txt`를 남긴다. 강제 종료나 Docker 응답 단절 시 원래 실행이 끝난 뒤 같은 증거·context로 `--cleanup`을 실행한다. 정리가 실패하면 해당 리소스가 있는 엔진과 복원 DB를 확인한 뒤 같은 정리 명령을 다시 실행한다. 정리 실패가 있으면 본 검증도 통과로 기록하지 않는다.

macOS의 실제 복원과 정리 동작은 미검증이다. 운영 배포 전 필수 검증 6건은 미완료 상태를 유지한다.

Windows DEV 기동·격리에 대한 기존 사용자 검증 기록을 유지한다. 이후 사용자는 기존 DEV의 테스트 회원·여행 데이터·파일을 복제한 `dev-20261212t203855z-3c391cd9`를 8181 환경에 연결하고 외부 API 정상 동작을 확인했다. 현재 구성, 자격 증명 범위, 검증 결과와 잔여 위험은 [Windows 독립 리팩토링 DEV](../ops/production-architecture.md#61-windows-독립-리팩토링-dev)에 기록한다. 운영 배포 전 여섯 항목은 Phase 10에서 증거를 확인한다.

### Phase 02 — 기능·디자인·SEO·성능 기준선 확보
- [ ] 전체 기능 및 URL, 페이지, API, 권한, 예외 상황, 화면 상태, DB 결과 목록 작성
- [ ] 다이어리 자유배치·PDF·표지, 여행계획 공동 편집·채팅·투표·확정 스냅샷, 여행지/축제, 리뷰·사진·동의, 번역, 회원/관리자 등 복잡한 기능 세부 목록화
- [x] 템플릿 197개, CSS 104개, JS 184개와 명시적 리소스 참조 574개를 목록화했다. 대표 페이지의 실제 해시 URL·MIME·로드 결과와 메뉴·추천 클릭을 대조했다.
- [x] 독립 DEV의 익명 홈·여행지·코스·여행정보·검색·로그인·다이어리 데모를 Chrome에서 360·390·430·768·1440px로 촬영했다. 35/35 HTTP 200, 문서 가로 넘침과 로컬 리소스 실패 0건.
- [x] 익명 GET 27건과 대표 HTML의 title·meta·canonical·JSON-LD·hreflang 유무를 기록했다. 검색과 다이어리 데모는 noindex, 로그인은 X-Robots-Tag로 noindex, robots.txt와 sitemap.xml은 200이다. 비회원 다이어리는 HTML 302·JSON 401, 여행계획·마이페이지·관리는 302다.
- [ ] Search Console·서치어드바이저의 색인·클릭·노출은 자료 부재로 미측정이다. 사용자 결정에 따라 독립 DEV 기준으로 개발한다.
- [x] 변경 전 Java 8,524건 중 통과 8,387·실패 134·건너뜀 3, JS 408건 중 통과 403·실패 5, Chrome fixture 14개 중 통과 9·실패 5. 실패한 suite·메서드·예외를 측정 시점별로 보존했다.
- [ ] 대표 페이지 LCP/INP/CLS(가능한 측정 방식 명시), TTFB, API p50/p95, DB 쿼리 수/지연, 이미지 전송량, 서버 CPU/메모리 기준 측정
완료 기준: 모든 주요 기존 동작의 비교 기준과 핵심 회귀 테스트 확보. 미검증 항목은 명시하고 해당 기능 전환 전에 보완.

**독립 DEV 기준선 (2026-12-13, `2ec913f8`)**. 화면·네트워크·성능과 전체 테스트 결과는 `%LOCALAPPDATA%\TripBora-refactor\baselines\phase02-03-20261212T194437Z`에 보관한다. 루프백 예열 1회 후 20회 측정한 랜덤 여행 HTML TTFB p50/p95는 27.07/36.46ms, 국내 추천 API 응답은 5.40/24.06ms다. 실사용 INP·DB 쿼리 수/지연·외부 CDN·로그인 세션을 사용한 공동 편집은 미측정이다.

**별도 기존 결함 3건**. `AttractionInfoSchemaContractTest`의 관광지 및 체험·쇼핑 테스트 2건은 레퍼런스의 `admission_fee text`에서 명시적 `DEFAULT NULL`을 찾고, 번역 테스트 1건은 레퍼런스에 없는 mysqldump 종료 주석을 찾는다. 위 Java 실패 134건에 포함된다. 관련 기능의 기존 실패로 `RandomTravelControllerTest`의 공통 메뉴·레이아웃 기대값 2건도 기록했다.

### Phase 03 — 코드 품질 및 기술 부채 감사 (분석 전용)
- [x] 컴파일된 Controller 106개에서 HTTP 매핑 491개(응답 본문·ResponseEntity 195개 포함), STOMP 매핑 9개를 식별했다. MyBatis XML 82개·statement 989개 및 선언 필드 타입과 템플릿 자산 연결을 목록화했다.
- [ ] 깊은 if 중첩, 반복 분기, 복잡도, 대형 클래스/메서드, 중복, 순환 참조, 예외 삼킴, 하드코딩, 임시 우회 코드 조사
- [ ] Java/JS/CSS/템플릿/SQL/의존성의 데드 코드 후보 조사; Spring DI, reflection, MyBatis XML, 동적 DOM 호출 등을 포함해 확인
- [ ] IntelliJ 검사, SonarQube 등 필요한 정적 분석 도구 검토 및 기준 측정; 기존 테스트 커버리지·보안 위험 파악
- [ ] 각 문제의 증거, 영향, 위험도, 개선 후보, 검증 방법 및 우선순위 기록
완료 기준: 실제 근거에 기반한 기술 부채 목록. 추측으로 코드 변경·삭제하지 않음.

| 기능 경계 | 보존할 업무 계약과 전환 순서 |
| --- | --- |
| 추천·공개 카탈로그 | 랜덤 여행의 범위·이전 지역 제외·공개 노출·번역은 `RandomRecommendService`와 Mapper가 소유한다. 다음 읽기 후보는 필터·정렬·페이지를 이미 함께 처리하는 `CourseCatalogService.browse`다. 전역 HTML 검색과 `/api/search`의 여행지 자동완성은 각각의 계약을 유지한다. |
| 여행지·축제·번역 | `DestinationController`의 전체 페이지와 두 fragment가 국내 루트 `7L`·지역 선택 로직을 반복한다. 지역/언어·페이지 경계값을 먼저 고정한다. destination↔kto 양방향 필드 참조는 공개 조회와 외부 가져오기 경계를 나눌 후보다. |
| 다이어리·표지·파일 | PIN/소유권, 비공개 저장소, 자유배치·PDF를 한 시나리오로 검증한다. `DiaryPinAccessTest` 5건과 `DiaryPinGuardTest` 6건 통과. diary→file 필드 7개, `FileUploadService` 1,754줄에서 저장·실패 정리 책임을 추적할 수 있다. |
| 여행계획 | 편집 권한·채팅·투표·확정 스냅샷은 HTTP와 STOMP에 걸친다. 기존 Chat/Poll/Finalize 서비스 테스트 56/93/36건 통과. 실제 두 세션의 권한·메시지 순서는 해당 기능 전환 전에 검증한다. |
| 리뷰·회원·관리자 | 사진의 공개 동의·출처, 탈퇴·소셜 계정 연계, 관리자 권한·CSRF를 서버에 둔다. 관리자와 회원 Controller의 직접 Mapper 참조 4곳은 소유 서비스에 옮기기 전 권한·rollback 테스트가 필요하다. |

기능 간 Service/Mapper 필드 참조 188개(방향 78개)를 측정했다. `route-dependencies.tsv`는 HTTP 491개 매핑을 선언 Controller·직접 Service·Mapper XML·동명 테스트 및 실제 관측한 익명 GET과 연결한다. 479개 매핑의 Controller에서 직접 Service 필드를 찾았다. 비공개 파일·회원·여행계획 쓰기는 해당 기능의 전환 전에 별도로 검증한다.

### Phase 04 — 목표 아키텍처 및 전환 설계
- [x] 도메인 경계·공개 계약과 순환 의존 해소 방향을 설계하고 조건부 승인을 받았다.
- [x] v1의 리소스·HTTP·DTO·입력·오류·페이지·호환성 정책과 첫 공개 코스 목록 OpenAPI 계약을 문서화했다.
- [x] 웹의 동일 오리진 Spring 세션·OAuth2·CSRF와 기존 WebSocket/STOMP 보존 방향을 승인받았다. 모바일 인증 설계 확정과 구현은 Phase 11로 보류했다.
- [x] 독립 클론의 `poc/random-travel/`에 Next.js + TypeScript로 랜덤 여행 본문을 구현했다(`f53187dc`). `127.0.0.1:8183/random-travel`의 익명 GET은 8181 독립 Spring DEV의 추천 REST를 사용한다. 운영 및 기존 8081 DEV의 라우팅 전환은 별도 승인 대상이다.
- [x] 기존 URL 유지, 페이지별 병행 라우팅·복귀 기준 및 상태 변경 요청 재전송 방지를 설계했다.
- [x] ADR-04-01~06의 결정과 대안·근거를 기록했다. 검증은 기존 도구와 계약 테스트를 우선하고 새 패턴·도구는 필요성이 검증될 때 결정한다.
- [x] 사용자가 최종 설계에 따른 Phase 05 첫 공개 코스 읽기 작업의 착수를 승인했다.
- [ ] 전체 페이지 전환에 필요한 UI·언어 쿠키·인증·WebSocket·SEO 동등성과 롤백을 해당 기능의 전환 전에 검증한다.
완료 기준: 사용자가 승인한 설계 및 기능별 전환 순서와 Next.js 보존·이전 검증 결과를 확보한다. 중대한 기술적 문제가 확인된 경우에만 근거와 영향을 제시하고 사용자에게 기술 결정 재검토를 요청한다.

**초기 POC 기록.** 한국어 5개 폭 및 390px의 영어·일본어·중국어 간체/번체를 합친 9개 조건에서 본문 DOM·배치, 원본 해시 CSS/JS, 메타데이터·소셜 미리보기·JSON-LD, 터치·키보드·다시 뽑기를 비교했다. 루프백 API의 빈 결과 204·잘못된 범위 400은 실제 응답으로, 추천 200·오류 500 화면은 브라우저 fixture로 확인했다. 추천 영역 상단 23쌍·결과 카드 14쌍은 픽셀이 일치했다. 전체 본문 캡처 23쌍 중 13쌍이 완전히 일치했다. 차이가 난 10쌍에는 Spring 푸터 상단의 1px 경계 7쌍과 장식 원 주변의 미세한 픽셀 차이 4쌍이 있었으며 1쌍은 두 차이가 함께 있었다. 공통 푸터와 차이 허용 범위는 전체 화면 전환 승인에 남긴다.

**사용자 재검증.** 정식 설치한 Windows x64 Node.js `v24.24.0` LTS와 npm `11.21.3`에서 Next.js `16.5.1`의 최신 POC 소스 빌드와 TypeScript 검사가 통과했고, 사용자가 8183 기동을 확인했다. 8181의 `dev-20261212t203855z-3c391cd9` 복제 데이터에서 `verify.mjs`가 9/9 통과했다. 한국어 360·390·430·768·1440px와 390px의 영어·일본어·중국어 간체·번체를 합쳐 총 5개 언어를 비교했다. 이 결과는 POC 검증 범위에 해당한다. 공통 헤더·푸터, 인증·세션·CSRF, 기존 언어 쿠키의 발급·만료 전달, WebSocket 실기, 운영 SEO·라우팅·성능과 운영 복구 절차는 미완료다.

현재 POC는 번역 문구와 자산 URL을 익명 Spring HTML에서 읽는다. 두 포트를 번갈아 20회 조회한 HTML TTFB p50/p95는 Spring 30.24/33.73ms, Next 40.97/54.12ms였다. 추천 업무 정책은 Spring에 둔다. 미리보기는 noindex이며 공통 헤더·푸터와 회원 세션은 기존 Spring 화면에서 제공한다. 전체 페이지 교체, 독립 표시용 API, 인증, 운영 라우팅은 후속 설계 범위다.

**Phase 04 완료 조건 대조.** [목표 아키텍처와 ADR](phase04-architecture.adoc)의 01~06 방향은 조건부 승인됐으며 승인 조건과 기능별 전환 순서를 최종 설계 검토본에 반영했다. [공개 코스 목록 OpenAPI](phase04-openapi.json)는 동일 설계의 첫 v1 읽기 계약이다. 랜덤 여행 본문 POC에는 실데이터 9/9 증거가 있다. 전체 화면 동등성·인증·실시간·운영 라우팅과 롤백은 기능별 전환 검증에 남겨 두며, 운영 복구 6건과 기존 실패 상태도 유지한다. 첫 공개 읽기 API의 착수 승인을 받았고, Phase 04 전체 완료 표기는 보류한다.

#### Phase 04 재개 순서

1. 8181 복제본을 기준으로 POC의 실행 시점·커밋·브라우저·폭을 다시 기록한다. 기존 Java 실패 134건·건너뜀 3건, JS 실패 5건, Chrome fixture 실패 5건을 기준선에 남기고 신규 실패와 구분한다. 본문 캡처 차이, 실제 추천 API 200과 모바일 터치·해시 자산, 통제된 오류 500 시나리오를 확인한다. 외부 연동의 사용자 확인 결과는 POC 재검증과 별도로 유지한다.
2. 최종 검토본의 모듈 경계·웹 보안·명시 데이터 계약·SEO·롤백과 아래 첫 공개 읽기 범위를 대조하고 별도 착수 승인을 받는다.
3. 이후 화면 전환 전에 공통 헤더·푸터, CSS/JS·DOM 이벤트·언어 쿠키, 실제 웹 인증·CSRF·두 세션 WebSocket, SEO·캐시·Docker 자원 및 URL별 복귀를 검증한다. 모바일 인증은 Phase 11의 별도 ADR과 실기 검증으로 확정한다.

### Phase 05 — REST API 전환 (기존 화면 유지)
- [x] `CourseCatalogService.browse`를 재사용하는 `GET /api/v1/courses`를 구현하고 8181의 확보된 복제 데이터 표본에서 기존 목록과 비교했다.
- [x] 기존 Service/MyBatis 재사용 및 MVC와 REST 병행, 중복 비즈니스 로직 방지
- [x] 승인된 도메인 단위로 기존 REST·MVC의 계약과 재사용 범위를 분석하고 REST 구현과 OpenAPI 문서화, 핵심 비즈니스 로직 및 보안 자동 검증을 완료했다.
- [ ] 일반 조회는 자동 계약 및 Service 회귀 테스트, 일반 CRUD는 자동 테스트와 대표 실데이터 검증으로 확인
- [ ] 인증·인가·개인정보·관리자 권한·데이터 삭제·파일·트랜잭션 경계를 집중 검증하고, 도메인에서 발견된 신규 결함과 보안 문제를 해소
- [x] 기존 API 소비자 및 WebSocket/STOMP 계약을 유지했다. 브라우저 연동과 실제 세션·실시간 흐름 증거는 후속 검증에 포함한다.
완료 기준은 웹·앱 공통 REST 계약, 핵심 비즈니스 로직, 보안과 기존 소비자 회귀 증거를 확보하는 것이다. 기존 Thymeleaf 화면을 보존하며, 새 프론트엔드 연동 검증은 Phase 08에서 수행한다. 도메인 작업 절차와 검증 이관 기준은 [3절](#3-공통-작업-절차-도메인-단위)을 따른다.

#### 첫 공개 코스 API 작업 범위와 완료 기준 (이력)

- 변경 범위는 `GET /api/v1/courses`의 v1 입력 검증·공개 DTO·오류, 기존 `CourseCatalogService.browse` 호출, 해당 GET 전용 보안 정책과 테스트다. 기존 `/courses`와 API·CSS·JS·DB ID 자료형을 유지한다.
- 기존 코스 서비스·Mapper 계약·Controller·렌더링 기준선을 기록한다. 신규 계약은 필터 교집합, 정렬 동률, 첫·마지막·초과·빈 페이지, 문자열 ID 경계, 400·500, GET 허용과 다른 v1 요청 차단, 공개 DTO의 민감·내부 필드 누락을 검증한다.
- 컴파일과 관련 테스트를 통과하고, 사용자가 기동한 8181의 공개 데이터를 읽어 기존 목록과 v1 응답을 비교한 뒤 변경 범위와 함께 검증 증거를 제출한다. 상세 테스트는 [Phase 05 첫 작업](phase04-architecture.adoc#phase05-first-task)에 둔다.

#### 2026-12-14 8181 실데이터 검증

사용자가 첫 공개 코스 API의 구현 변경으로 독립 DEV를 재빌드하고 `dev-20261212t203855z-3c391cd9` 복제본을 기동했다. 비교 기준은 `refactor/tripbora-2.0`의 `c494b645`와 해당 API의 작업 트리 변경이다. 8181의 목록 GET·정적 이미지·브라우저 응답을 사용했다. 상세 URL은 링크값을 비교했으며 조회수가 바뀔 수 있는 상세 화면에는 진입하지 않았다. 앞선 구현 검증에서 DB를 쓰지 않는 단위·MockMvc 테스트 81건이 통과했다(기존 47건, 신규 34건).

| 검증 항목 | 결과 |
| --- | --- |
| 목록·카드·순서 | `/courses`와 `/api/v1/courses`의 상세 대조 30조건이 일치했다. 기본 URL, `page=1`, 공식 코스의 추가 교집합도 별도로 확인했다. 전체 공식 코스 1개(ID `16`), 여행자 코스 11개에서 제목·공개 작성자 표시·이미지 URL·변형금지 표시·상세 링크·정렬 순서·지역/소요일 표시가 일치했다. |
| 필터·정렬·페이지 | 공식/여행자 각각 국가·테마 단독 및 교집합의 결과 있음·없음을 확인했다. 여행자 목록에서는 단독 필터 양쪽에 결과가 있으나 교집합이 비어 있는 조합도 확인했다. `latest`·`views`, 빈 목록, 초과 요청의 실제 1페이지 보정과 `requestedPage` 보존이 일치했다. |
| 대표 이미지 | 고유 URL 10개가 HTTP 200 및 `image/jpeg`를 반환했다. Chrome `159.0.8154.58`의 390px·1440px에서 공식 1개와 여행자 11개 카드의 이미지를 각 폭에서 로드·표시했고 문서 가로 넘침은 0건이었다. |
| 언어 | 한국어·영어·일본어·중국어 간체·번체에서 HTML `lang`, API `Content-Language`, 카드 표시 문구가 일치했다. `TRIPBORA_LOCALE`이 브라우저 언어보다 우선했고, 두 경로에서 이전 `TRAVEL_DIARY_LOCALE`의 만료 및 새 쿠키 발급 헤더를 확인했다. |
| 공개 DTO·OpenAPI | 실제 200·400 응답을 공개 필드 허용 목록, 중첩 구조, 문자열 ID 및 상태·미디어 타입·`no-store`와 대조했다. 표본에서 내부 계정 필드·이메일·권한·비공개 파일 경로가 반환되지 않았고 공식 코스는 `TripBora`로 표시됐다. `page=0`, 페이지·ID 범위 초과, 중복 쿼리는 계약대로 400이었다. |
| `UNKNOWN_PARAMETER` | Chrome에서 `?page=1` 직접 탐색과 동일 링크 클릭은 200이었다. 실험용 `utm_source`를 넣은 링크는 `400 INVALID_INPUT` 및 `query UNKNOWN_PARAMETER`를 반환했다. 미정의 쿼리 거부는 현재 계약에 따른다. 사용자가 처음 클릭한 요청의 최종 URL이 확보되지 않아 실제 추가 파라미터와 삽입 주체는 미확정이다. |

**남은 실데이터 검증.** 각 목록이 1페이지 이내라 실제 2페이지 이상의 이동과 마지막 페이지 일부 노출을 확인하지 못했다. 조회수 동률, 탈퇴한 작성자 카드, 변경금지 이미지 표시, 비공개·임시·삭제 코스 배제의 실제 데이터 증거도 확보하지 못했다. 서버 500은 유발하지 않았으며 기존 격리 테스트에서 확인한 상태를 유지한다. 테스트 데이터를 추가하지 않았다. Phase 04 전체 완료와 상위 전환 단계는 보류한다.

#### 2026-12-14 코스 공개 읽기 확장

- [x] [현행 경로와 전환 대응표](phase05-course-api.adoc)를 작성하고 [코스 OpenAPI](phase04-openapi.json)에 `GET /api/v1/courses/{courseId}`와 `GET /api/v1/courses/filters`를 추가했다. 기존 코스·번역·댓글 경로를 보존한다.
- [x] 게시·미삭제 공개 상세와 국가·테마 옵션을 기존 읽기 서비스로 구현했다. 새 상세 GET은 저장 조회수를 읽으며, 기존 MVC 상세의 집계는 기존 트랜잭션에서 수행한다. Java 17에서 DB 없는 단위·MockMvc·Mapper 계약 테스트 204건이 통과했다(변경 전 183건, 신규 21건).
- [x] 새 코드로 재빌드한 8181의 공개 표본에서 상세 20건, 필터 5개 언어, 기존 목록 26조건을 비교했다. 상세 대표·일정 이미지 31개가 HTTP 200이었고 Chrome에서 표시됐다. 새 상세 GET 반복 호출은 조회수 증가 0, 기존 화면 1회 조회는 증가 1을 20건 모두 확인했다. 실제 HTTP 응답 123건을 OpenAPI와 대조했다. [세부 실데이터 검증 기록](phase05-course-api.adoc#phase05-live-validation)
- [ ] 비공개·초안·삭제 코스, 탈퇴 작성자, 본문 삽입 이미지의 실데이터 검증은 해당 표본을 확보한 뒤 진행한다. 기존 목록의 미검증 항목을 유지한다.
- [x] 여행자 코스 등록·수정·삭제를 구현했다. 권한·트랜잭션·파일 검증 결과와 남은 항목은 아래 쓰기 절에 기록했다.
- [ ] Phase 08 화면 연동에서 실제 화면 방문 단위 집계, 사용자별 동작·SEO·기존 화면 복귀를 검증한다.

#### 코스 회원 전용 읽기

- [x] 편집 데이터, 상세의 내 상태, 여행계획 가져오기 미리보기, 내 코스·북마크·댓글을 회원 전용 GET으로 구현했다. DB 없는 관련 테스트 426건 중 425건 통과, 변경 전부터 재현된 마이페이지 프로필 JS 경로 검증 실패 1건. 최종 공개·회원 코스 API와 OAuth2·로그인 복귀 집중 테스트 96건 및 코스 JavaScript 47건을 통과했다. [전환 대응 및 검증 절차](phase05-course-api.adoc#phase05-member-course-reads)
- [x] 최신 8181에서 회원 전용 GET 6개의 비로그인 응답 18건이 `401 UNAUTHENTICATED` 및 `no-store, private` 계약과 일치했다. 공개 API 응답 32건, 기존 페이지의 비로그인 로그인 이동, OAuth2 3종 진입 리다이렉트와 CSRF 누락 거부도 확인했다. [실데이터 검증 기록](phase05-course-api.adoc#phase05-member-live-validation)
- [x] 사용자가 8181의 승인된 소유자 계정으로 검증했다. API 응답 계약 17/17, 개인화 캐시 17/17, `userId` 조작 차단 6/6이 통과했다. 편집 데이터와 내 코스 6개·북마크 1개·댓글 3개가 기존 화면과 일치했다. 편집은 소유자 200·비소유자 403·공식 코스 404였으며, 미리보기 반복 응답이 일치했고 응답 토큰과 조회수 증가는 관찰되지 않았다. [실데이터 검증 기록](phase05-course-api.adoc#phase05-member-live-validation)
- [ ] 관리자 세션, 실제 초안·숨김·삭제 코스, 비공개 댓글 대상 정보 차단, 미리보기 호출의 서버 내부 세션 상태, 정상 로그아웃·OAuth2 콜백은 미검증이다. 이전 공개 읽기의 미검증 항목과 마이페이지 프로필 JS 경로의 기존 테스트 실패를 유지한다.
- [x] 코스 댓글·좋아요·북마크 변경과 생성 토큰 발급에는 기존 JSON API를 재사용한다. 코스에서 여행계획을 생성하는 JSON 계약은 아래 부가 기능 절에 기록했다.

#### 여행자 코스 등록·수정·삭제

- [x] 기존 여행자 코스 서비스와 파일 처리 흐름을 재사용해 `POST /api/v1/courses`, `PUT /api/v1/courses/{courseId}`, `DELETE /api/v1/courses/{courseId}`를 구현했다. 기존 MVC 화면과 회원·공개 조회를 함께 유지한다. [업무 정책과 작업 범위](phase05-course-api.adoc#phase05-traveler-course-writes)
- [x] `compileJava`, 기존 GET 9개 OpenAPI 보존 검증, 코스 JavaScript 47/47을 통과했다. DB 없는 Java 관련 검증 305건 중 304건이 통과했고, 기준 커밋부터 재현된 마이페이지 프로필 JS 경로 실패 1건을 유지한다. 신규 쓰기 MockMvc 25건과 재시도 단위 테스트 2건은 통과했다.
- [x] 최신 8181의 읽기 전용 검증에서 회원 GET 비로그인 응답 18건과 공개 응답 32건이 OpenAPI와 일치했다. 기존 목록 10조건, 공개 상세 12개, 필터 5개 언어 및 기존 비로그인 로그인 이동을 확인했다. [실데이터 검증 기록](phase05-course-api.adoc#phase05-traveler-course-write-live)
- [x] 사용자가 8181에서 검증 코스 17번으로 소유자 35/35, 비소유자 5/5, 논리 삭제 8/8을 확인했다. 총 48/48 HTTP 응답 계약이 통과했다. 인증·CSRF 차단, 등록·수정, 표지 등록·교체·제거, 재전송 및 409 충돌, 기존 상세 비교와 삭제 후 접근 차단을 검증했다. 삭제 재전송은 204였다. [실데이터 검증 기록](phase05-course-api.adoc#phase05-traveler-course-write-live)
- [ ] DB 트랜잭션과 파일의 실제 rollback, 커밋 경계의 장애 동작 및 고아 파일 여부는 미검증이다.

#### 여행 코스 부가 기능

- [x] 북마크 변경, 댓글·답글 조회와 변경 및 좋아요, 에디터 업로드, 여행지·지역 검색과 코스·댓글 번역은 기존 API를 재사용한다. 일정 선택은 기존 코스 저장 API에 여행지 ID를 제출한다. [전환 대응표](phase05-course-api.adoc#phase05-course-addons)
- [x] `POST /api/v1/courses/{courseId}/travel-plans`를 추가했다. 기존 JSON에서 발급한 생성 토큰과 결과를 기존 MVC 흐름과 공유하며, 기존 여행계획 서비스의 공개 원본·일정 복사·소유자·트랜잭션 정책을 호출한다. [OpenAPI 계약](phase04-openapi.json)
- [ ] 본문 이미지 파일의 실제 삭제 및 고아 파일 정리는 업로드 소유권, 공유 참조, 기존 데이터 전환과 rollback 정책을 설계한 뒤 별도 범위로 검토한다. 본문에서 이미지 참조를 제거하는 기존 코스 수정은 계속 사용한다.
- [x] 사용자 브라우저에서 8181 비로그인 읽기 16/16, 로그인 포함 읽기 25/25, 생성 검증 40/40을 통과했다. 코스 16에서 여행계획 18을 만들었고 3일·일정 7건의 복사 동등성, REST·XHR의 동일 ID, MVC 재전송 이후 검증 제목 한 건 유지, 코스 15에 원본 토큰 사용 시 400을 확인했다. [8181 검증 기록](phase05-course-api.adoc#phase05-course-plan-live-status)
- [x] DB 없는 MockMvc 통합 테스트에서 정상 로그인·로그아웃·동일 회원 재로그인 후 이전 생성 토큰이 REST·XHR에서 400으로 거부되고, 최초 생성 이후 저장 서비스가 재호출되지 않음을 확인했다. `compileJava`와 관련 Java 212건을 통과했다. 기존 보안과 OpenAPI 계약을 유지한다. [서버 세션 검증](phase05-course-api.adoc#phase05-course-plan-session-test)
- [x] 사용자가 8181에서 검증용 여행계획 18번을 정리했다. 방장 삭제 요청의 리다이렉트 추적 차단과 삭제 후 상세 접근 차단이 통과했으며 검증 중단 메시지는 없었다. [8181 검증 기록](phase05-course-api.adoc#phase05-course-plan-live-status)
- [ ] 8181에서 관찰한 201은 당시 실제 세션 전환이 확인되지 않아 서버 결함으로 확정하지 않는다. 브라우저에서의 세션·회원 경계와 MVC `Location`은 Phase 08 통합 검증에 남긴다. 기존 전체 관련 회귀 2,076건 중 기준선 실패 31건과 실제 DB·파일 rollback 등 기존 미검증 항목을 유지한다. [미검증 범위와 이관 근거](phase05-course-api.adoc#phase05-course-plan-validation-followup)

#### 관리자 코스와 남은 도메인 전환

- [x] 관리자 공식 코스 목록·작성 옵션·편집·미리보기·등록·수정과 코스·코스 댓글의 관리자 조치 목록·숨김·복원을 9개 JSON 연산으로 구현했다. 게시 상태는 공식 코스 수정에서 관리하고 기존 삭제 표시·조치 이력은 콘텐츠 조치 서비스가 관리한다. 공식 코스 독립 삭제에 해당하는 기존 기능은 없다. [전체 코스 대응표](phase05-course-api.adoc#phase05-course-admin-domain-preparation) · [OpenAPI](phase04-openapi.json)
- [x] 기존 v1 13개 계약 보존과 신규 관리자 MockMvc 8건 통과를 확인했다. 코스 관련 회귀 629건 중 기준선과 동일한 1건이 실패했다. 전체 회귀 8,651건의 실패 136건 중 135건은 기준 전체 실행에서, 나머지 Commons 사진 정리 단언 1건은 기준 코드 반복 실행에서 재현됐다. 건너뜀 3건을 유지한다. [자동 검증 기록](phase05-course-api.adoc#phase05-course-admin-domain-preparation)
- [ ] 대표 실데이터에서는 승인된 격리 DEV에서 관리자 권한, 공식 코스 일정·표지·게시 상태와 코스·댓글의 숨김·복원을 묶어 확인한다. 실제 DB·파일 rollback과 기존 통합 미검증은 유지한다. Next.js 관리자 화면·브라우저 연동은 Phase 08에서 검증한다. [후속 검증 범위](phase05-course-api.adoc#phase05-course-admin-domain-preparation)

#### 여행계획 도메인 전환

- [x] 기존 MVC의 일반 생성·목록·상세·삭제, 날짜별 제목·일정·대안·순서, 참여자·초대, 최종본 조회·개인 삭제를 신규 v1 JSON 연산 29개로 제공한다. Spring 세션·CSRF와 기존 서비스의 방장·참여자·비참여자 경계를 적용한다. 코스 API 22개와 코스 기반 생성 토큰 계약을 유지한다. [여행계획 기능 대응표](phase05-travel-plan-api.adoc) · [OpenAPI](phase04-openapi.json)
- [x] 코스 템플릿·대시보드·투표·채팅 내역·이미지·확정은 기존 HTTP를 재사용하고, 접속·공동 편집·채팅·커밋 후 상태 전파는 기존 STOMP를 사용한다. [재사용 경로](phase05-travel-plan-api.adoc)
- [x] 최종 작업 트리의 Java 컴파일, 신규 MockMvc 9건 및 29개 연산의 OpenAPI 대조를 검증했다. 관련 회귀 1,474건에서 실패 25건과 건너뜀 1건은 기준선과 같다. 최종 대안 요청 DTO 분리 직전에 실행한 전체 회귀 8,658건의 실패 136건과 건너뜀 3건도 기준선과 같다. 마지막 변경은 관련 회귀에 포함했다. [자동 검증 기록](phase05-travel-plan-api.adoc)
- [ ] 승인된 8181에서 초대·가입·방장·확정·삭제와 다중 클라이언트 동기화를 대표 여행계획 한 건으로 검증한다. Next.js·브라우저 동등성은 Phase 08, 성능·종합 보안은 Phase 09, 운영 흐름·실제 DB 및 파일 롤백은 Phase 10에서 검증한다. [후속 통합 범위](phase05-travel-plan-api.adoc)

#### 여행지 카탈로그 도메인 전환

- [x] 공개 국내·해외 목록·필터·다국어 상세·유형별 편의시설·지도·관련 콘텐츠·갤러리와 관리자 여행지·사진·기준정보를 신규 v1 연산 36개로 제공한다. 기존 MVC·Thymeleaf, Spring 세션·ADMIN·CSRF, 코스·여행계획 계약을 유지한다. [기능 대응표](phase05-destination-catalog-api.adoc) · [OpenAPI](phase04-openapi.json)
- [x] 기존 검색·지역 선택·북마크·리뷰, 공개 상태, 이미지 업로드·정렬·카드 위치를 재사용한다. KTO·Wikidata·Wikipedia·Commons·Pixabay·JSON 가져오기는 ingestion의 기존 진입점을 사용한다. [재사용 및 외부 연동 경계](phase05-destination-catalog-api.adoc)
- [x] Java 컴파일과 신규 REST 계약·보안 테스트 14건을 통과했다. 전체 Java 8,674건의 실패 135건·건너뜀 3건과 관련 JS 116건의 실패 5건은 기준선과 일치했다. [자동 검증 기록](phase05-destination-catalog-api.adoc#destination-verification)
- [ ] 승인된 격리 DEV에서 대표 조회·관리·사진·라이선스 및 DB·파일 롤백·실제 공급자 응답을 검증한다. Phase 08의 브라우저 연동, Phase 09의 성능·보안과 Phase 10의 운영 및 롤백은 미완료로 유지한다. [검증 및 이관 범위](phase05-destination-catalog-api.adoc#destination-verification)

#### 여행정보·축제·행사 도메인 전환

- [x] 국내·해외 여행정보와 가이드, 축제·행사와 이벤트의 공개 조회 및 관리자 등록·수정·삭제·카테고리를 신규 v1 연산 27개로 제공한다. 기존 콘텐츠 정화·STRUCTURED·다국어·사진 권리 표시와 세션·ADMIN·CSRF를 적용한다. 기존 87개 OpenAPI 연산을 유지한다. [기능 대응표](phase05-travel-information-api.adoc) · [OpenAPI](phase04-openapi.json)
- [x] 기존 본문 이미지 업로드, 이벤트 슬라이더, 통합 검색·북마크, TourAPI 검색·자동입력·일괄 가져오기를 재사용한다. [기존 진입점과 외부 연동 경계](phase05-travel-information-api.adoc)
- [x] Java 컴파일, 신규 11건을 포함한 REST·저장·파일 집중 검증 142건과 관련 JS 14건이 통과했다. 전체 Java 8,685건의 실패 136건·건너뜀 3건은 기준선과 일치했다. [자동 검증 기록](phase05-travel-information-api.adoc#travel-information-verification)
- [ ] 승인된 격리 DEV의 대표 CRUD·공개 노출·외부 서비스·DB 및 파일 롤백을 검증한다. Phase 08의 브라우저 연동, Phase 09의 성능·보안 및 Phase 10 운영 검증을 유지한다. [후속 검증 범위](phase05-travel-information-api.adoc#travel-information-verification)

#### 커뮤니티·리뷰 도메인 전환

- [x] 게시글 읽기·쓰기, 내 글·댓글·북마크·리뷰 사진, 관리자 콘텐츠 조치·리뷰 사진 심사를 신규 v1 연산 19개로 제공한다. 기존 댓글·리뷰·번역·북마크·동의 HTTP를 재사용한다. [전환 대응표](phase05-community-api.adoc) · [OpenAPI](phase04-openapi.json)
- [x] Java 컴파일과 신규 테스트 11건, 관련 JavaScript 30건을 통과했다. 전체 Java 8,696건의 실패 135건은 기준선 실패에 포함되며 신규 실패는 0건이다. [자동 검증 기록](phase05-community-api.adoc#community-verification)
- [ ] 커뮤니티 신고 접수와 저장 정책은 기존 게시글·댓글·리뷰에 해당 진입점이 없어 별도 결정이 필요하다.
- [ ] 승인된 격리 DEV의 대표 실데이터·관리자 조치·동의·실제 DB 및 파일 롤백과 Phase 08 이후 통합 검증은 [후속 검증 범위](phase05-community-api.adoc#community-verification)에 남긴다.

#### 여행일기 도메인 전환

- [x] 여행일기·페이지, 표지 디자인·라이브러리, 관리자 심사·스티커를 신규 v1 연산 39개로 제공한다. 기존 133개 계약과 자유배치 편집, PIN·사진, 게스트 가져오기, 브라우저 PDF 및 계정 파기 경로를 보존한다. [전환 대응표](phase05-diary-api.adoc) · [OpenAPI](phase04-openapi.json)
- [x] Java 컴파일과 신규 테스트 10건을 통과했다. 전체 8,706건의 실패 135건과 건너뜀 3건은 기준선과 일치한다. [자동 검증 기록](phase05-diary-api.adoc#diary-verification)
- [ ] 격리 DEV의 실제 개인 데이터·DB·파일 롤백과 탈퇴 파기를 검증한다. 기존 편집 화면과 신규 소비자의 시각적·기능적 동등성 및 PDF 출력은 Phase 08에 이관한다. [후속 검증 범위](phase05-diary-api.adoc#diary-verification)

#### 회원·계정·마이페이지 도메인 전환

- [x] 세션 확인, 가입 정책·로컬 가입·복구 요청, 공개·내 프로필, 언어·북마크·동의 조회, 계정 재인증·비밀번호 변경·탈퇴 신청을 신규 REST 연산 15개로 제공한다. 기존 172개 연산과 브라우저 로그인·로그아웃, OAuth2, 이메일 확인·소셜 연결·탈퇴 철회 경계를 유지한다. [전환 대응표](phase05-account-api.adoc) · [OpenAPI](phase04-openapi.json)
- [x] Java 컴파일, 신규 MockMvc 11건, 관련 JavaScript 9건이 통과했다. 전체 Java 8,717건에서 실패 135건·건너뜀 3건은 기준선과 동일하다. [자동 검증 기록](phase05-account-api.adoc#account-verification)
- [ ] 실제 OAuth 공급자·이메일·계정 변경·개인정보 파기와 브라우저 세션·화면 연동은 [후속 검증 범위](phase05-account-api.adoc#account-verification)에 남긴다.

#### 관리자 회원 운영·제재·이의제기 도메인 전환

- [x] 회원 목록·상세, 제재·해제, 이의제기 목록·상세·승인·기각을 신규 v1 연산 8개로 제공한다. 기존 관리 화면과 회원 서비스·세션을 사용하고 누적 OpenAPI 연산은 195개다. [전환 대응표](phase05-admin-member-operations-api.adoc) · [OpenAPI](phase04-openapi.json)
- [x] Java 컴파일과 관리자 권한·CSRF·로그인 복귀·상태 전이 집중 테스트 158건을 통과했다. 전체 Java 8,729건의 실패 135건과 건너뜀 3건은 기준선과 일치하고 신규 실패는 0건이다. [검증 기록](phase05-admin-member-operations-api.adoc#admin-member-verification)
- [ ] 격리 DEV의 실제 DB 잠금·트랜잭션과 브라우저 검증을 수행한다. 신규 REST의 브라우저 연동과 화면 동등성은 Phase 08에서 확인한다. [후속 검증 범위](phase05-admin-member-operations-api.adoc#admin-member-verification)

#### 고객지원 도메인 전환

- [x] 공개 공지·FAQ, 회원 1:1 문의, 관리자 공지·FAQ·카테고리 및 문의 답변을 신규 v1 연산 27개로 제공한다. 누적 OpenAPI 연산은 222개다. [전환 대응표](phase05-support-api.adoc) · [OpenAPI](phase04-openapi.json)
- [x] Java 컴파일과 신규 MockMvc 16건을 통과했다. 집중 테스트 233건에서 기존 실패 2건을 재현했다. 최종 전체 Java 8,745건의 실패 135건과 건너뜀 3건은 기준선과 일치하며 신규 실패는 0건이다. [검증 기록](phase05-support-api.adoc#support-verification)
- [ ] 격리 DEV의 실데이터·동시 처리·DB 롤백과 Phase 08의 실제 브라우저 연동을 검증한다. [후속 검증 범위](phase05-support-api.adoc#support-verification)

#### 탐색·추천 및 홈 데이터 조합 도메인 전환

- [x] 통합검색과 공개 홈 조합 신규 v1 연산 2개를 제공한다. 자동완성·지역 선택·추천·이벤트 슬라이드의 기존 JSON을 재사용하며 누적 OpenAPI 연산은 224개다. [전환 대응표](phase05-discovery-api.adoc) · [OpenAPI](phase04-openapi.json)
- [x] Java 컴파일과 신규 MockMvc 8건·전체 v1 매핑 검증 1건이 통과했다. 전체 8,754건의 실패 135건과 건너뜀 3건이 기준선과 일치하며 신규 실패는 0건이다. 홈 JavaScript 26건과 Chrome 인기 카드 fixture 6개 폭을 확인했다. [검증 기록](phase05-discovery-api.adoc#discovery-verification)
- [ ] 격리 DEV 실데이터와 Phase 08 브라우저·SEO·신규 소비자 동등성을 검증한다. [후속 검증 범위](phase05-discovery-api.adoc#discovery-verification)

#### 외부 자료 가져오기 도메인 전환

- [x] 외부 여행지·TourAPI 축제 단건 등록, 외부 사진 초기 정보, 관광사진·Commons·Pixabay 추가의 신규 v1 연산 6개를 구현했다. 검색·후보 조회·일괄 등록·JSON 미리보기와 병합은 기존 JSON을 재사용한다. 누적 OpenAPI 연산은 230개다. [전환 대응표](phase05-ingestion-api.adoc) · [OpenAPI](phase04-openapi.json)
- [x] Java 컴파일, 신규 MockMvc 8건, 전체 v1 매핑 검증을 통과했다. 전체 Java 8,762건의 실패 135건과 건너뜀 3건이 기준선과 일치하며 신규 실패는 0건이다. 기존 축제 일괄등록은 오프라인 Chrome fixture 8개 폭에서 검증했다. [검증 기록](phase05-ingestion-api.adoc#ingestion-verification)
- [ ] 격리 DEV의 동시 처리·롤백·파일 정리와 Phase 08의 관리자 브라우저 연동을 검증한다. [후속 검증 범위](phase05-ingestion-api.adoc#ingestion-verification)

#### 공통 운영 화면·유지보수 도메인 전환

- [x] 관리자 대시보드와 공공누리 제3유형 여행지 썸네일 정리의 dry-run·실행을 v1 연산 3개로 제공한다. 기존 관리자 세션·CSRF, 라이선스·파일 보호 규칙과 MVC를 유지한다. 누적 OpenAPI 연산은 233개다. [전환 대응표](phase05-operations-api.adoc) · [OpenAPI](phase04-openapi.json)
- [x] 컴파일, 신규 MockMvc 8건, 임시 디렉터리 파일 경계 테스트 2건과 전체 v1 매핑 검증을 통과했다. 최종 전체 8,772건에서 실패 135건과 건너뜀 3건이 기준선과 일치하고 신규 실패는 0건이다. [검증 기록](phase05-operations-api.adoc#operations-verification)
- [ ] 격리 DEV의 실제 라이선스·동시 처리·파일 저장소와 Phase 08 관리자 브라우저 연동을 검증한다.

#### Phase 05 전체 점검

- [x] 승인된 REST 구현 범위 전체의 Spring 매핑·OpenAPI, 기존 JSON 재사용, MVC·리다이렉트·STOMP 유지 근거와 기준선 실패 목록을 대조했다. [종합 완료 보고서](phase05-completion.adoc) · [기준선 실패 목록](phase05-baseline-failures.adoc)
- [ ] 대표 실데이터 CRUD·DB와 파일 롤백·실제 공급자 및 브라우저 통합의 잔여 검증을 수행한다. Phase 06의 격리 MySQL 실행으로 트랜잭션·잠금·롤백의 일부만 합성 데이터로 확인했다. 대표 실데이터, 실제 공급자, 브라우저는 미검증이다. [완료 조건과 이관](phase05-completion.adoc#phase05-gates) · [2026-12-27 현재 상태](phase05-completion.adoc#phase05-residual-status)

### Phase 06 — 모듈러 모놀리스 전환 (API 계약 유지)
- [x] B0에서 기준 커밋 전체 Java 8,772건과 고정 실패 135건, skip 3건을 대조했다. 같은 Wikimedia 테스트의 Retry-After 간헐 증상은 별도로 기록했다. [B0–B2 검증 결과](phase06-plan.adoc#phase06-b0-b2)
- [x] B1에서 OpenAPI 233개 연산과 기존 HTTP·STOMP의 매핑 조건을 고정했다. [Phase 06 작업 계획과 결과](phase06-plan.adoc#phase06-b0-b2)
- [x] B2에서 기존 모듈 경계 위반과 신규 위반을 구분하는 컴파일된 타입 검사를 도입했다. [모듈 경계 예외 목록](../../src/test/resources/phase06/module-boundaries.tsv)
- [x] B0–B2 전체 회귀 8,777건에서 고정 실패 135건과 skip 3건을 대조했다. 기존 Wikimedia 간헐 실패 1건을 별도로 확인했으며 신규 회귀는 0건이다. [검증 상세](phase06-plan.adoc#phase06-b0-b2)
- [x] C1에서 공개 코스 목록의 MVC·REST 공용 조회를 `course.application`으로 이동했다. 집중 111건과 전체 8,777건에서 REST 233개 연산과 기존 MVC·STOMP 계약을 확인했다. 신규 모듈 경계 위반과 신규 회귀는 각각 0건이다. [변경 전후 의존성과 검증 결과](phase06-plan.adoc#phase06-c1)
- [x] C2에서 공개 코스 목록 Mapper를 `course.persistence`로 이동했다. Spring DI와 기존 XML 전체 로딩, REST·MVC·STOMP 계약, 모듈 경계를 검증했고 집중 테스트 112건이 통과했다. [C2 검증 결과](phase06-plan.adoc#phase06-c2)
- [x] C3에서 공개 코스 MVC 목록과 v1 진입점을 각각 `course.web`과 `course.api`로 이동했다. 집중 197건이 통과했고 REST 233개 연산, HTTP 매핑 735개, STOMP 매핑 9개를 대조했다. 신규 모듈 경계 위반은 0건이다. [C3 구조와 검증 결과](phase06-plan.adoc#phase06-c3)
- [x] C1–C3 전체 Java 회귀 8,778건을 한 번 실행했다. 고정 실패 135건과 건너뜀 3건이 원장과 일치했고, 기존 Wikimedia 간헐 실패 1건을 포함해 신규 회귀는 0건이다. [종합 검증 결과](phase06-plan.adoc#phase06-c3)
- [x] R1에서 관리자 리뷰 사진 비교·매칭을 기존 community 서비스에 위임하고 운영 웹의 직접 Mapper 참조 1개를 제거했다. 집중 테스트 80건과 REST·HTTP·STOMP 계약 검증을 통과했으며 신규 모듈 경계 위반은 0건이다. [R1 의존성 및 검증 결과](phase06-plan.adoc#phase06-r1)
- [x] R2에서 마이페이지의 로컬 비밀번호 표시 조회를 기존 계정 서비스에 위임해 직접 Mapper 참조 1개를 제거했다. 집중 136건에서 고정 실패 1건이 기준과 일치했고 신규 실패와 신규 모듈 경계 위반은 각각 0건이다. [R2 의존성 및 검증 결과](phase06-plan.adoc#phase06-r2)
- [x] R3에서 OAuth 연결 대상 판정을 기존 소셜 계정 서비스에 위임하고 웹의 직접 Mapper 참조 1개를 제거했다. 집중 286건이 통과했고 REST·HTTP·STOMP 계약과 세션·권한 동작을 확인했다. 전체 Java 8,792건을 한 번 실행해 신규 회귀와 신규 모듈 경계 위반이 0건임을 확인했다. [R3 보안 및 회귀 검증](phase06-plan.adoc#phase06-r3)
- [x] R4에서 탈퇴 유예 안내의 표시 조회를 기존 서비스에 위임했다. 직접 Mapper 참조 1개를 제거하고 유예 판정·파기 호출 시점과 세션 처리 경계를 보존했다. 집중 433건을 통과했고 전체 Java 8,795건을 한 번 실행해 신규 회귀 0건과 신규 모듈 경계 위반 0건을 확인했다. [R4 보안 경계와 검증 결과](phase06-plan.adoc#phase06-r4)
- [x] R5에서 헤더와 인증 흐름의 계정 조회를 기존 서비스에 위임해 직접 Mapper 참조 6개를 제거했다. 집중 393건과 REST·HTTP·STOMP 계약 검증을 통과했고 신규 모듈 경계 위반은 0건이다. 전체 Java 8,796건을 한 번 실행했다. 기준선 비교에서 보고된 닉네임 추천 실패 1건은 R4에서도 같은 단언으로 재현됐다. [R5 의존성 및 검증 결과](phase06-plan.adoc#phase06-r5)
- [x] R6에서 룰렛 지역 조회를 discovery 웹 진입점에 귀속했다. 기존 서비스와 다섯 GET 응답을 유지했으며 집중 38건과 계약·모듈 경계 검증을 통과했다. [R6 검증 결과](phase06-plan.adoc#phase06-r6)
- [x] R7에서 고객지원·탐색의 웹 타입 의존을 정리하고 대시보드 집계 서비스를 운영 모듈에 귀속했다. 기존 경계 예외 18건을 제거했으며 집중 198건과 계약·모듈 경계 검증을 통과했다. [R7 검증 결과](phase06-plan.adoc#phase06-r7)
- [x] R8에서 원문 reader·언어 backfill 5종을 콘텐츠 소유자에 귀속해 도메인 외부 직접 Mapper 참조 10개를 내부화했다. 집중 132건과 계약·모듈 경계 검증을 통과했고 R6–R8 신규 경계 위반은 0건이다. [R8 의존성 및 검증 결과](phase06-plan.adoc#phase06-r8)
- [x] R6–R8 누적 Java 8,803건에서 고정 실패 135건, 건너뜀 3건이 원장과 일치했다. 신규 회귀는 0건이다. REST 233개, HTTP 735개, STOMP 9개와 기존 모듈 경계 예외 273건을 확인했다. R6–R8은 커밋 가능하다. [누적 검증 결과](phase06-plan.adoc#phase06-r6-r8-cumulative)
- [x] **Phase 07-0에서 해소.** R5 전체 회귀에서 발견되고 R4에서도 재현된 닉네임 추천 간헐 실패다. 당시 누적 실행에서는 닉네임 추천과 Wikimedia 간헐 실패가 모두 재현되지 않았다. [누적 검증의 간헐 실패 추적](phase06-plan.adoc#phase06-r6-r8-cumulative) · [해소 결과](phase07-plan.adoc#phase07-0)
- [x] R9 착수 전 S6의 여행지 MVC 필터·페이지 링크 검증을 보완했다. 기존 실패 2건이 통과했고 집중 Java 100건과 관련 JavaScript 14건을 확인했다. [S6 보완](phase06-plan.adoc#phase06-r9-s6)
- [x] R9에서 여행지 목록의 북마크·댓글 수와 갤러리 조회를 웹 조합으로 옮겼다. 집중 Java 296건 중 294건 통과, 기존 건너뜀 2건이며 REST·HTTP·STOMP 계약을 확인했다. 모듈 경계 예외 7건을 제거했고 신규 위반은 0건이다. 전체 Java 회귀는 R10 완료 후 누적 검증에서 수행한다. [R9 호출 흐름과 검증 결과](phase06-plan.adoc#phase06-r9)
- [x] R10에서 댓글·리뷰·콘텐츠 조치의 행위자 조회 5곳을 identity 계약에 연결했다. 집중 Java 441건 중 439건 통과, 원장과 일치하는 기존 실패 1건과 건너뜀 1건을 확인했다. REST·HTTP·STOMP 계약이 일치했고 모듈 경계 예외 5건을 제거했다. 전체 Java 회귀는 R9–R10 누적 검증에서 수행한다. [R10 호출 흐름과 검증 결과](phase06-plan.adoc#phase06-r10)
- [x] R9–R10 누적 Java 8,812건에서 8,675건 통과, 기존 실패 133건, 시각 의존 단언 실패 1건, 기존 건너뜀 3건을 확인했다. 신규 테스트 9건은 모두 통과했다. 테스트 누락과 구현 회귀는 0건이다. REST 233개, HTTP 735개, STOMP 9개와 모듈 경계 예외 261건을 대조했다. R9–R10은 자동 검증 기준으로 커밋 가능하다. [누적 검증 결과](phase06-plan.adoc#phase06-r9-r10-cumulative)
- [x] 전체 회귀에서 통과한 S6 두 행을 제거해 고정 실패 원장을 135건에서 133건으로 갱신했다. 기존 XML을 재대조한 결과 고정 실패 133건과 건너뜀 3건이 원장과 일치했다. [원장 갱신 및 재대조](phase06-plan.adoc#phase06-s6-ledger-update)
- [x] **Phase 07-0에서 해소.** 여행지 내보내기 테스트에서 `generatedAt`의 분이나 초가 `:55`일 때 발생하는 시각 의존 단언 실패다. [간헐 실패 근거](phase06-plan.adoc#phase06-destination-export-time-flake) · [해소 결과](phase07-plan.adoc#phase07-0)
- [x] P3에서 게시글·코스·여행정보 북마크 대상 잠금 조회를 각 소유 서비스에 위임했다. 변경 후 집중 Java 199건 중 197건 통과, 원장과 일치하는 기존 실패 2건, 신규 실패 0건이다. REST·HTTP·STOMP 계약을 확인했고 모듈 경계 예외는 261건에서 259건으로 줄었다. [P3 구현 및 자동 검증](phase06-plan.adoc#phase06-p3)
- [x] P3 격리 DEV에서 동시 북마크 요청, 삭제·숨김 경합, 실제 롤백을 변경 전후 각각 32건 통과했다. 저장 로그의 비교 결과가 일치하고 임시 컨테이너와 네트워크도 정리됐다. P3 완료 기준을 충족해 커밋 가능하다. [P3 통합 검증 결과](phase06-plan.adoc#phase06-p3-dev)
- [x] P4에서 여행지 접근 판정을 카탈로그 서비스에, 여행지 댓글의 좋아요 카운터 갱신을 댓글 서비스에 위임했다. 집중 Java 221건 중 220건 통과와 기존 건너뜀 1건을 확인했다. SQL과 REST·HTTP·STOMP 계약은 일치했고 모듈 경계 예외는 259건에서 257건으로 줄었다. [P4 구현 및 자동 검증](phase06-plan.adoc#phase06-p4)
- [x] P3의 격리 Docker 구조를 재사용해 P4 통합 검증 러너와 전후 비교를 준비했다. 동일 회원 취소의 0행 삭제 이후 중복 차감 시나리오가 포함되며, 결과가 일치해도 정합성이 깨지면 결함으로 분류한다. [P4 실행 절차와 판정](phase06-plan.adoc#phase06-p4-dev)
- [x] P4 격리 MySQL 실행 `23d5f82c9387`에서 변경 전후 20건의 결과가 일치했다. 신규 회귀는 0건이고 동일 회원 동시 취소의 기존 카운터 결함 1건이 재현됐다. 임시 컨테이너와 네트워크 정리를 확인했다. [P4 통합 검증 결과](phase06-plan.adoc#phase06-p4-dev)
- [x] P4 동일 회원 동시 취소의 후행 0행 삭제에서 카운터 갱신을 건너뛰도록 수정했다. 집중 Java 223건 중 222건 통과와 기존 건너뜀 1건을 확인했다. 계약과 모듈 경계 검사를 통과했고 사용자 실행 번들을 준비했다. [P4 취소 수정과 실행 명령](phase06-plan.adoc#phase06-p4-same-remove-fix)
- [x] P4 후속 격리 MySQL 실행 `fcf023f20552`에서 `same-remove`의 후행 카운터 갱신이 생략돼 실제 좋아요 0행·카운터 0을 확인했다. 나머지 19건이 일치했고 `P4_VERDICT PASS`와 임시 Docker 자원 정리를 확인했다. P4 구조 변경과 동시 취소 수정은 완료 기준을 충족해 커밋 가능하다. [P4 완료 판정](phase06-plan.adoc#phase06-p4-result)
- [ ] **Phase 09로 이관.** 동일 회원의 동시 좋아요 추가에서 중복 키 예외로 반환되는 HTTP 500의 응답 정책을 확정하고 검증한다. [P4 후속 추적](phase06-plan.adoc#phase06-p4-follow-ups)
- [ ] **Phase 09로 이관.** 비공개 여행지 댓글, 소프트 삭제 댓글, 관리자 숨김 댓글의 좋아요 쓰기 권한 검사 공백 3건을 별도로 다룬다. [P4 후속 추적](phase06-plan.adoc#phase06-p4-follow-ups)
- [ ] **Phase 09로 이관.** 기존 `destination_comments.likes`의 음수·실제 좋아요 행 수 불일치를 별도 승인된 복제본에서 감사한다. 발생 범위와 보정 필요 여부를 확인한다. [P4 후속 추적](phase06-plan.adoc#phase06-p4-follow-ups)
- [x] F2에서 여행지 썸네일의 변경금지 판정을 카탈로그에, 캐시 정리 계획과 실행을 운영 서비스에 귀속했다. 변경 전후 집중 Java 각각 121건과 격리 Linux 파일 검증 각각 10건이 통과했다. Linux 실행에서 Windows 링크 생성 문제로 실패하던 S1 테스트 7건을 확인했다. REST·HTTP·STOMP 계약은 일치했고 모듈 경계 예외는 257건에서 253건으로 줄었다. [F2 구현 및 검증](phase06-plan.adoc#phase06-f2)
- [ ] **Phase 09로 이관.** F1의 MVC 확인은 파일 수와 총량만 비교하고 REST는 fingerprint도 비교한다. 같은 크기의 경로 교체에서 두 동작을 재현했다. MVC 폼과 확인 정책은 별도 유지보수 항목이다. [F1 확인 절차 재현](phase06-plan.adoc#phase06-f2)
- [x] X1의 R9·P3·P4·F2 완료 근거를 대조하고 여행지·댓글 사진 조회와 영향 코스 조회·STOP 복구를 소유 서비스에 위임했다. 변경 전 184건과 REST 회귀 2건을 포함한 변경 후 186건이 통과했다. REST·HTTP·STOMP 계약은 일치했고 모듈 경계 예외는 253건을 유지했다. [X1 구현 및 자동 검증](phase06-plan.adoc#phase06-x1)
- [x] X1의 합성 MySQL·임시 파일 검증 7개 시나리오와 전후 비교기를 준비했다. 두 번들의 서비스·Mapper 로딩과 비교기의 합성 로그 처리를 확인했다. [격리 검증 준비](phase06-plan.adoc#phase06-x1-dev)
- [x] X1 최종 완료. 격리 MySQL 실행 `adf6c0a4c415`에서 변경 전후 각각 7건의 정합성·트랜잭션 결과와 SQL 호출 순서·행 수가 일치했다. `X1_COMPARE MATCH 7`, `X1_VERDICT PASS`, `X1_CLEANUP containers=0 networks=0`을 대조했다. [통합 검증 결과](phase06-plan.adoc#phase06-x1-dev)
- [x] X2에서 관리자 MVC·REST의 단건·일괄 삭제를 공통 트랜잭션 서비스로 옮기고 여행지 북마크 삭제를 커뮤니티에 위임했다. 기존 집중 192건과 트랜잭션 검증 2건이 통과했다. REST·HTTP·STOMP 계약이 일치했고 모듈 경계 예외는 253건에서 248건으로 줄었다. [X2 구현 및 자동 검증](phase06-plan.adoc#phase06-x2)
- [x] X2 최종 완료. 격리 MySQL 실행 `36fd9f942072`에서 변경 전후 7개 시나리오의 정합성·SQL 순서·행 수가 일치했다. 회원 3명의 북마크, 다른 대상 유형과 일괄 롤백 보존을 확인했고 `X2_COMPARE MATCH 7`, `X2_VERDICT PASS`, `X2_CLEANUP containers=0 networks=0`을 대조했다. [X2 통합 검증 결과](phase06-plan.adoc#phase06-x2-dev)
- [x] D1에서 표지 등록·심사의 회원 조회를 identity 계약에 위임했다. 집중 테스트 신규 실패는 0건이며, 격리 Linux 표지 파일 검증 6건은 전후 모두 통과했다. REST·HTTP·STOMP 계약과 모듈 경계 검증을 통과했고 예외는 248건에서 246건으로 줄었다. X3 기준선 중 공통 40건이 통과했다. [D1 구현 및 검증](phase06-plan.adoc#phase06-d1)
- [x] P1에서 동의 증명·보존기간 정리를 policy에, 계정 이메일 검증을 identity에 귀속했다. 공통 집중 테스트 279건이 전후 통과했고 모듈 경계 예외는 246건에서 244건으로 줄었다. [P1 구현 및 자동 검증](phase06-plan.adoc#phase06-p1)
- [x] P1 최종 완료. 격리 MySQL 실행 `f0e7895a9b20`에서 변경 전후 6개 시나리오의 결과와 SQL 호출 순서가 일치했다. 가입 롤백, 동의 증명 보존, 이메일 토큰의 재발급·만료·활성화를 확인했고 `P1_COMPARE MATCH 6`, `P1_VERDICT PASS`, `P1_CLEANUP containers=0 networks=0`을 대조했다. [P1 통합 검증 결과](phase06-plan.adoc#phase06-p1-dev)
- [x] P2에서 정책·약관 조회와 철회 증명을 policy에, 회원 잠금·사진 권한·사진 철회를 community에 귀속했다. 같은 57개 클래스의 자동 검증에서 562건 중 561건 통과와 기존 건너뜀 1건을 확인했고 모듈 경계 예외는 244건에서 239건으로 줄었다. [P2 구현 및 자동 검증](phase06-plan.adoc#phase06-p2)
- [x] P2 최종 완료. 격리 MySQL 실행 `c7295d8cd405`에서 변경 전후 7개 시나리오의 결과, SQL 호출 순서, 쓰기 행 수, SQL 해시가 일치했다. 철회 범위와 롤백, 승인·업로드 경합, 파일 정합성을 확인했고 `P2_COMPARE MATCH 7`, `P2_VERDICT PASS`, `P2_CLEANUP containers=0 networks=0`을 대조했다. [P2 통합 검증 결과](phase06-plan.adoc#phase06-p2-result)
- [ ] **Phase 09로 이관.** 심사 대기·반려·철회·숨김 리뷰 사진과 탈퇴 회원의 사진이 직접 URL로 열리는 보안 문제를 별도로 다룬다. P2에서 해소되지 않았으며 Phase 09 보안 검토 항목으로 유지한다. 접근 정책 결정이 필요하다. [리뷰 사진 직접 URL 노출](phase06-plan.adoc#phase06-p2-direct-url)
- [x] D1의 선행 조건 P2·S1·S2 충족을 확인하고 S5·S8의 기존 실패를 원인별로 분류했다. 일기 관련 테스트의 기존 실패 42건은 변경 전후가 같고 원장과 일치하며 신규 회귀는 0건이다. [S5·S8 분류](phase06-plan.adoc#phase06-d1-s5-s8)
- [x] D1 최종 완료. 격리 MySQL 실행 `75f6df6551de`에서 변경 전후 10개 시나리오의 결과, SQL 호출 순서, 쓰기 행 수, SQL·데이터 해시가 일치했다. 등록·심사 실패 시 DB와 파일의 롤백, 관리자 동시 심사, 중복 신고를 확인했고 `D1_COMPARE MATCH 10`, `D1_VERDICT PASS`, `D1_CLEANUP containers=0 networks=0`을 대조했다. [D1 통합 검증 결과](phase06-plan.adoc#phase06-d1-result)
- [ ] **Phase 08·10으로 이관.** D1의 표지 등록·신고·심사 화면과 세션 만료, PIN 잠김, 비공개 사진 응답은 실제 브라우저에서 검증하지 않았다. Phase 08·10 통합 검증에서 확인한다. [D1 완료 근거와 이관](phase06-plan.adoc#phase06-d1-remaining)
- [x] 일기 관련 기존 실패 42건을 Z1에서 원인별로 정비했다. 41건은 통과하고, 심볼릭 링크 테스트 1건은 이 PC에서 건너뛰므로 Phase 09에서 확인한다. [당시 분류](phase06-plan.adoc#phase06-d1-s5-s8) · [해소 결과](phase06-plan.adoc#phase06-z1-6-failures)
- [ ] **Phase 09로 이관.** 이용제한(`RESTRICTED`) 관리자가 신고 심사와 복구를 계속할 수 있는 기존 접근 정책을 Phase 09 보안 검토 항목으로 유지한다. [이용제한 관리자의 접근 정책](phase06-plan.adoc#phase06-d1-restricted-admin)
- [x] X3에서 계정 파기의 커뮤니티·일기·번역 데이터 정리를 각 소유 도메인에 위임했다. 파기 트랜잭션과 SQL 순서·본문은 유지했다. 공통 집중 테스트 2,301건의 결과가 전후 같고 추가 테스트 9건이 통과했으며 신규 회귀는 0건이다. 모듈 경계 예외는 239건에서 228건으로 줄었다. [X3 구현 및 자동 검증](phase06-plan.adoc#phase06-x3)
- [x] X3 최종 완료. 격리 MySQL 실행 `87ec9bd3815a`에서 변경 전후 12개 시나리오의 결과, SQL 호출 순서, 쓰기 행 수, SQL·데이터 해시가 일치했다. 쓰기 단계 15곳과 최종 갱신 실패의 전체 롤백, 복구와 파기의 경합, 파일 정합성을 확인했다. 서로 다른 회원의 동시 파기에서는 기존 교착이 전후 모두 재현됐고 전체 롤백과 재시도가 성공했다. `X3_COMPARE MATCH 12`, `X3_VERDICT PASS`, `X3_CLEANUP containers=0 networks=0`을 대조했다. [X3 통합 검증 결과](phase06-plan.adoc#phase06-x3-result)
- [x] X4 사전 분석을 마치고 결함 수정 분리, 파기 조율자만 이동, 비정상 대상의 실패 처리, 과거 잔존 파일의 Phase 09 점검을 결정했다. [X4 사전 분석 결과와 결정](phase06-plan.adoc#phase06-x4-preanalysis)
- [x] X4-0 최종 완료. 일기 사진의 삭제 실패와 일부 삭제가 파기 완료로 기록되던 결함을 고쳤다. 변경 전 실패한 테스트 10건이 통과했고 나머지 관련 테스트 1,397건은 전후가 같다. 격리 Linux 실행 `eab4174765b4`에서 변경 전 64건 중 17건이 의도대로 실패하고 변경 후 64건이 모두 통과했으며 `X4_0_VERDICT PASS`, `X4_0_CLEANUP containers=0`을 확인했다. 실제 MySQL의 작업 상태 저장은 X4 실행 `830aea6e1143`에서 확인했다. 운영 저장소의 소유자·권한·마운트 구성은 검증하지 않았다. [X4-0 결함 수정](phase06-plan.adoc#phase06-x4-0)
- [x] X4에서 파기 조율자를 `operations`로 옮기고 회원 단계를 identity 계약에 위임해, X3에서 추가한 모듈 방향 예외 2건을 삭제했다. 공통 집중 테스트 3,573건의 결과가 전후 같고 추가 테스트 5건이 통과했으며 신규 회귀는 0건이다. 모듈 경계 예외는 228건에서 225건으로 줄었다. 순환 행 1건은 출발점이 identity에서 `operations`로 바뀌었고 순환에 묶인 모듈은 늘지 않았다. [X4 구현 및 자동 검증](phase06-plan.adoc#phase06-x4)
- [x] X4 최종 완료. 격리 MySQL 실행 `830aea6e1143`에서 변경 전후 17개 시나리오의 결과, SQL 호출 순서, 쓰기 행 수, SQL·데이터 해시가 일치했다. 유예 만료 접근과 배치의 실패 롤백·재처리, 일기 사진 삭제 실패의 재시도와 10회 실패 후 상태를 확인했다. `X4_COMPARE MATCH 17`, `X4_VERDICT PASS`, `X4_CLEANUP containers=0 networks=0`을 대조했다. [X4 통합 검증 결과](phase06-plan.adoc#phase06-x4-result)
- [x] P5에서 여행정보·축제의 북마크 표시 조회와 삭제를 `TravelInfoBookmarks` 계약으로 분리하고 커뮤니티가 구현하게 했다. 삭제 순서와 트랜잭션, 커밋 후 파일 삭제는 유지했다. 집중 테스트 1,669건의 결과가 전후 같고 새 테스트 22건이 통과했으며 신규 회귀는 0건이다. 모듈 경계 예외는 225건에서 220건으로 줄었다. [P5 구현 및 자동 검증](phase06-plan.adoc#phase06-p5)
- [x] P5 최종 완료. 격리 MySQL 실행 `447ba92129ed`에서 변경 전후 12개 시나리오의 결과, SQL 호출 순서, 쓰기 행 수, SQL·데이터 해시가 일치했다. 여행정보·축제 삭제와 북마크의 경합, 동시 삭제, 북마크와 본체의 전체 롤백을 확인했다. 글 삭제 중 이웃 글 북마크의 대기는 관측되지 않았다. `P5_COMPARE MATCH 12`, `P5_VERDICT PASS`, `P5_CLEANUP containers=0 networks=0`을 대조했다. [P5 통합 검증 결과](phase06-plan.adoc#phase06-p5-result)
- [x] I1 선행 조건 J1·W1 완료. 둘 다 테스트의 문제였고 운영 코드는 바꾸지 않았다. J1은 기존 실패 5건을 해소해 8건이 모두 통과했고, 실제 Chrome에서 뒤로가기와 페이지 캐시 복원을 확인했다. W1은 완료 순서 4가지를 각각 120회 반복해 모두 통과했으며, 받은 파일만 한 번 지우고 `Retry-After` 20초를 유지한다. 집중 Java 1,791건의 결과가 전후 같고 신규 회귀는 0건이다. I1 구현은 시작하지 않았다. [J1·W1 결과](phase06-plan.adoc#phase06-j1-w1)
- [x] I1-1에서 관광공사 사진 추가 서비스를 `service.kto`로 옮겼다. 출처, 선별, 대표 사진, 트랜잭션과 실패 시 파일 정리는 그대로다. 집중 테스트 2,281건의 결과가 전후 같고, 전체 9,413건에서 신규 회귀는 0건이다. 모듈 경계 예외는 220건에서 217건으로 줄었다. 비교 스크립트의 W1 간헐 실패 예외도 없앴다. 실제 외부 API와 MySQL은 검증하지 않았다. [I1-1 결과](phase06-plan.adoc#phase06-i1-1)
- [x] I1-2에서 Commons 사진 추가 서비스를 `service.wikidata`로 옮기고, 저장 직전 사진 타입을 `PreparedDestinationImage`로 합쳤다. 라이선스 재검증, 출처, 중복 판정, 대표 사진, 실패 시 파일 정리와 응답은 그대로다. 전체 Java 9,427건에서 신규 회귀는 0건이고, 모듈 경계 예외는 217건에서 211건으로 줄었다. 실제 외부 API와 MySQL은 검증하지 않았다. [I1-2 결과](phase06-plan.adoc#phase06-i1-2)
- [x] I1-3에서 Pixabay 사진 추가 서비스를 `service.pixabay`로 옮기고, 저장 직전 중복을 공통 예외로 바꿨다. 검색 ID 확인, 라이선스, 출처, 다운로드 제한, 대표 사진, 실패 시 파일 정리와 응답은 그대로다. 전체 Java 9,440건에서 신규 회귀는 0건이고, 모듈 경계 예외는 211건에서 198건으로 줄었다. 실제 외부 API는 검증하지 않았다. [I1-3 결과](phase06-plan.adoc#phase06-i1-3)
- [x] I1 최종 완료. 격리 MySQL 실행 `e2283f7841c2`에서 변경 전후 11개 시나리오의 결과, SQL 호출 순서, 쓰기 행 수, SQL·데이터 해시가 일치했다. 세 공급자의 출처 저장과 전체 롤백·파일 정리, Commons·Pixabay 동시 추가의 잠금 대기를 확인했다. `I1_COMPARE MATCH 11`, `I1_VERDICT PASS`, `I1_CLEANUP containers=0 networks=0`을 대조했다. 실제 공급자 API와 관리자 브라우저는 검증하지 않았다. [I1 통합 검증 결과](phase06-plan.adoc#phase06-i1-result)
- [x] I2-1에서 여행지 등록 조율 서비스를 `service.destinationimport`로 옮기고, 번역 원문 해시 계산을 카탈로그로 옮겼다. 외부 요청 순서, 중복 검사, 출처·라이선스, 대표 사진, 트랜잭션, 실패 시 파일 정리와 응답은 그대로다. 전체 Java 9,468건에서 신규 회귀는 0건이고, 모듈 경계 예외는 198건에서 190건으로 줄었다. MySQL과 실제 외부 API는 검증하지 않았다. [I2-1 결과](phase06-plan.adoc#phase06-i2-1)
- [x] I2-2에서 여행지와 관광공사 사진을 함께 저장하는 트랜잭션의 진입점을 `KtoPhotoImportPersistenceService`로 옮겼다. 저장의 원자성, 일괄 등록의 항목별 트랜잭션과 재시도, SQL 순서, 응답, 파일 정리는 그대로다. 전체 Java 9,487건에서 신규 회귀는 0건이고, 모듈 경계 예외는 190건에서 187건으로 줄었다. 실제 외부 API는 검증하지 않았다. [I2-2 결과](phase06-plan.adoc#phase06-i2-2)
- [x] I2 최종 완료. 격리 MySQL 실행 `d1fd1defb0da`에서 변경 전후 13개 시나리오의 결과, SQL 호출 순서, 쓰기 행 수, SQL·데이터 해시가 일치했다. 등록의 전체 롤백·파일 정리, 일괄 등록의 항목별 커밋과 재시도, 같은 외부 ID 동시 등록의 거절을 확인했다. 앞선 두 실행의 실패는 러너의 잠금 관측 오류였으며 조건을 완화하지 않고 고쳤다. `I2_COMPARE MATCH 13`, `I2_VERDICT PASS`, `I2_CLEANUP containers=0 networks=0`을 대조했다. 실제 공급자 API와 관리자 브라우저는 검증하지 않았다. [I2 통합 검증 결과](phase06-plan.adoc#phase06-i2-result)
- [x] I3-1에서 축제·여행정보 서비스 5개의 분류·개최분 조회를 `InfoCategoryService`와 `FestivalInfoService`로 옮겼다. SQL, 조회 결과, 예외 유형, 트랜잭션과 응답은 그대로다. 전체 Java 9,507건에서 신규 회귀는 0건이고, 모듈 경계 예외는 187건에서 181건으로 줄었다. MySQL과 실제 외부 API는 검증하지 않았다. [I3-1 결과](phase06-plan.adoc#phase06-i3-1)
- [x] I3-2에서 관광공사 축제의 조회·검증·사진 다운로드를 `KtoFestivalRegistrationService`로 옮겨 저장 트랜잭션 밖에서 실행한다. 저장의 원자성, 사진·출처·썸네일, 중복 검사, 오류와 경고는 그대로다. 받은 파일은 한 곳에서만 정리한다. 전체 Java 9,528건에서 신규 회귀는 0건이고, 모듈 경계 예외는 181건에서 167건으로 줄었다. 실제 외부 API는 검증하지 않았다. [I3-2 결과](phase06-plan.adoc#phase06-i3-2)
- [x] I3 최종 완료. 격리 MySQL 실행 `a171e6b64aea`에서 변경 전후 13개 시나리오를 비교해, 승인된 차이 외에는 결과, SQL 호출 순서, 쓰기 행 수, 최종 데이터가 같음을 확인했다. 커넥션이 하나일 때 사진을 받는 동안 보낸 다른 조회는 변경 전에는 기다렸고 변경 후에는 바로 처리됐다. 전체 롤백·파일 정리, 일괄등록의 항목별 저장, 같은 개최분 동시 등록의 거절도 확인했다. `I3_COMPARE MATCH 13`, `I3_VERDICT PASS`, `I3_CLEANUP containers=0 networks=0`을 대조했다. 실제 관광공사 API와 관리자 브라우저는 검증하지 않았다. [I3 통합 검증 결과](phase06-plan.adoc#phase06-i3-result)
- [x] I4-1에서 JSON 보강의 저장소와 필드 보호 서비스, 저장 전후를 비교하는 스냅샷을 `service.destination`으로 옮겼다. JSON 형식, 미리보기, 티켓, 병합 규칙, 잠금 순서, 트랜잭션과 응답은 그대로다. 전체 Java 9,535건에서 신규 회귀는 0건이고, 모듈 경계 예외는 167건에서 163건으로 줄어 `persistence` 예외가 0건이 됐다. MySQL과 관리자 브라우저는 검증하지 않았다. [I4-1 결과](phase06-plan.adoc#phase06-i4-1)
- [x] I4-2에서 JSON 보강의 커밋 결과 안내를 고쳤다. 커밋을 보내기 전의 실패와 확인된 롤백은 `FAILED`, 커밋 결과가 불명확한 경우만 `UNKNOWN`이다. JSON 형식, HTTP 계약, 티켓, 병합 규칙과 화면은 그대로다. 전체 Java 9,553건에서 I4-2로 인한 신규 회귀는 0건이고, 모듈 경계 예외는 163건 그대로다. [I4-2 결과](phase06-plan.adoc#phase06-i4-2)
- [x] I4 최종 완료. 격리 MySQL 실행 `6588098ea549`에서 변경 전후 12개 시나리오의 최종 데이터, SQL 호출 순서, 쓰기 행 수, 트랜잭션 결과가 일치했다. 관리자 안내는 연결 유실 3건에서만 승인된 대로 달라졌다. 저장 도중, 커밋 직전, 커밋 후 응답 전에 실제 연결을 끊어 안내와 저장된 데이터를 대조했다. 전체 롤백과 재시도, 충돌, 티켓의 1회 사용도 확인했다. `I4_COMPARE MATCH 12`, `I4_VERDICT PASS`, `I4_CLEANUP containers=0 networks=0`을 대조했다. 관리자 브라우저와 실제 데이터는 검증하지 않았다. [I4 통합 검증 결과](phase06-plan.adoc#phase06-i4-result)
- [x] T1 완료. 코스를 여행계획으로 가져오는 Controller와 토큰 클래스를 여행계획 패키지로 옮기고, 코스 조회를 `CoursePlanTemplates` 계약으로 좁혔다. URL, 응답, 세션과 토큰 정책, 권한, STOMP 동작은 그대로다. 전체 Java 9,558건에서 신규 회귀는 0건이고, 모듈 경계 예외는 163건에서 157건으로 줄었다. S7 기존 실패 25건은 줄바꿈 20건과 오래된 문구 단언 5건으로 분류했다. 격리 MySQL 실행 `3789c509a767`에서 변경 전후 10개 시나리오의 응답, 데이터, SQL, 트랜잭션, 메시지가 일치했다. `T1_COMPARE MATCH 10`, `T1_VERDICT PASS`, `T1_CLEANUP containers=0 networks=0`을 대조했다. 이 실행에서 재현된 기존 동시성 결함 5건은 Phase 09에서 다룬다. IME, 로그인한 브라우저, 실제 WebSocket 구독, 실제 데이터는 검증하지 않았다. [T1 결과](phase06-plan.adoc#phase06-t1-result)
- [x] Z1-0에서 테스트의 로그 순서 의존성을 없애고, 소스 없는 클래스의 탐지를 추가하고, P5 번들과 결과의 출력 폴더를 분리했다. 운영 코드는 바꾸지 않았다. 전체 Java 9,562건에서 신규 회귀는 0건이고 실패 133건과 건너뜀 3건은 원장과 일치한다. MySQL은 실행하지 않았다. [Z1-0 결과](phase06-plan.adoc#phase06-z1-0)
- [x] Z1-1에서 기존 실패 133건을 원인별로 정비했다. 그중 하나는 일반 웹페이지의 403에도 API용 JSON이 나가던 운영 결함이며, 기존 403 화면이 나오도록 고쳤다. 접근 권한과 CSRF 규칙은 그대로다. [Z1-1~Z1-4 결과](phase06-plan.adoc#phase06-z1-1) · [원인별 해소](phase06-plan.adoc#phase06-z1-6-failures)
- [x] Z1-2~Z1-4에서 공통 타입, Controller와 예외 처리, 계정 남용 방지와 로그인 마무리의 소속을 정리했다. 모듈 경계 예외는 157건에서 24건으로 줄었다. 이 중 39건은 코드 이동이 아니라 공통 타입 재분류다. 전체 Java 회귀는 단위마다 실패 0건이다. 실제 소셜 가입 후 로그인은 검증하지 않았다. [Z1-1~Z1-4 결과](phase06-plan.adoc#phase06-z1-1)
- [x] Z1-6 최종 정리. Java 9,656건 중 실패 0건과 건너뜀 5건, JavaScript 409건 통과를 확인했다. 고정 실패 원장의 실패는 133건에서 0건이 됐다. 132건은 통과하고 1건은 건너뜀으로 바뀌었다. 남은 경계 예외 24건은 유지 근거와 담당 단계를 정했다. [최종 정리와 완료 판정](phase06-plan.adoc#phase06-z1-6)
- [ ] **Phase 09로 이관.** 관광공사 사진의 제목·촬영자로 화면이 보낸 값을 그대로 쓰는 문제를 동시 중복 등록과 함께 다룬다. [I1-1 결과](phase06-plan.adoc#phase06-i1-1)
- [x] 기본 `build/classes`에 남은 옛 클래스 28개를 2026-12-27 사용자 승인 후 정리했다. 재컴파일한 2,992개가 별도 폴더의 새 컴파일 결과와 모두 같고 잔존 클래스는 0개다. 기존 검증 기록은 보존했다. 자동 탐지는 소스 파일 안의 중첩 클래스만 지운 경우를 찾지 못한다. [정리 결과와 탐지의 한계](phase06-plan.adoc#phase06-z1-stale-classes)
- [x] `operations → translation` 순환 행의 근본 원인인 `shared → web` 참조를 Z1-2에서 해소했다. [원인과 해소 방안](phase06-plan.adoc#phase06-x4-boundary)
- [x] `HomeFestivalRegionService`의 지역 매칭 참조로 남아 있던 `travelinfo`와 `ingestion`의 순환을 Z1-2에서 해소했다. 매칭의 소유를 기준 데이터로 바꿨다. [근거와 결과](phase06-plan.adoc#phase06-z1-home-festival-region)
- [x] 다른 테스트가 바꾼 로그 수준이 남아 축제 등록의 로그 테스트가 실행 순서에 따라 실패하는 문제를 Z1-0에서 해소했다. 앞뒤 순서를 바꿔 실행해도 결과가 같다. [원인과 해소](phase06-plan.adoc#phase06-z1-log-level-order)
- [x] Z1-5 완료. 고친 P5 검증 도구를 격리 MySQL 실행 `4dec450b246e`로 다시 검증했다. 기준본과 Z1-4까지 반영한 적용본의 12개 시나리오가 일치했고 `P5_COMPARE MATCH 12`, `P5_VERDICT PASS`, `P5_CLEANUP containers=0 networks=0`을 대조했다. 기존 P5 기록은 보존했다. [재검증 결과](phase06-plan.adoc#phase06-z1-5-result)
- [x] 도메인별 패키지/공개 계약/내부 구현 경계 적용. 경계는 자동 검사로 유지하며 남은 예외 24건은 근거와 함께 관리한다. [남은 예외](phase06-plan.adoc#phase06-z1-6-boundaries)
- [x] 타 모듈 Mapper 직접 접근 및 순환 의존성 등 문제를 검증된 인터페이스로 개선. Mapper 직접 접근 예외는 0건이다. 순환 행은 93건에서 4건으로 줄었으며 `identity`와 `web`, `identity`와 `community` 사이에 남아 있다.
- [x] Spring DI, Mapper scan/XML namespace, 트랜잭션, Security, 테스트 경로 영향 확인
- [x] 실제 도메인 이동마다 경계 검사와 예외 목록을 갱신하고 Spring DI·MyBatis XML을 함께 검증
- [x] 하나의 애플리케이션으로 운영; MSA로 분리하지 않음
완료 기준: API 응답·비즈니스 동작 동일, 허용되지 않은 모듈 접근 및 순환 의존성 개선 확인.
**2026-12-27 완료 기준을 충족했다.** 이관 항목과 실제 브라우저·공급자·실데이터 검증은 완료로 보지 않는다. [완료 조건 대조](phase06-plan.adoc#phase06-z1-6-verdict) · [후속 과제](phase06-plan.adoc#phase06-z1-6-follow-ups)

### Phase 07 — Clean Code / 디자인 패턴 / 기술 부채 정리
2026-12-27 전체 방향을 승인받아 07-0~07-8로 나눴다. 07-1부터는 단계마다 별도 승인을 받는다. [Phase 07 작업 계획](phase07-plan.adoc#phase07-stages)
- [x] 07-0에서 계획 문서를 만들고 간헐 실패 테스트 2건의 원인을 없앴다. [07-0 결과](phase07-plan.adoc#phase07-0)
- [x] 07-1에서 승인된 미사용 코드만 지웠다. 클래스 15개, 필드 5개, 서비스·기타 메서드 41개, Mapper 메서드 31개다. 정책 판단이나 테스트 변경이 필요한 후보는 남겼다. [07-1 결과](phase07-plan.adoc#phase07-1)
- [x] 07-2에서 조건이 같은 이미지 주소 검사를 `PublicImageUrls`로 모으고 회원 응답의 정규화 검사는 따로 남겼다. 허용·거절 결과는 수정 전과 같고 모듈 경계 예외는 24건에서 19건으로 줄었다. [07-2 결과](phase07-plan.adoc#phase07-2)
- [x] 07-3에서 여행지 목록 세 응답의 지역 선택과 조회를 한곳으로 모으고, Controller의 대한민국 ID 하드코딩을 없애고, 관리자 검색 조건을 record로 묶었다. 화면과 API 응답은 수정 전과 같다. Mapper XML에 남은 하드코딩과 기존 결함은 [후속 항목](phase07-plan.adoc#phase07-3-follow-ups)에 남겼다. [07-3 결과](phase07-plan.adoc#phase07-3)
- [x] 07-4에서 여행지 등록·수정과 편의시설의 유형별 분기를 정리하고 미사용 `updateDestination` 2개를 지웠다. 격리 MySQL에서 수정 전후의 저장 순서, 데이터, 잠금 대기, 롤백이 같음을 확인했다. 기존 결함 4건은 고치지 않고 Phase 09로 넘겼다. [07-4 결과](phase07-plan.adoc#phase07-4) · [MySQL 검증](phase07-plan.adoc#phase07-4-mysql-result)
- [x] 07-5에서 스티커와 편의시설 아이콘 저장을 `FileUploadService`에서 분리하고, 조건이 같은 이미지 형식 판별 5곳을 `StoredImageFormat`으로 모았다. 업로드 결과, 예외, 파일 정리는 수정 전과 같다. 썸네일 테스트의 간헐 실패도 해소했다. 기존 문제 2건은 고치지 않고 Phase 09로 넘겼다. [07-5 결과](phase07-plan.adoc#phase07-5)
- [ ] 중복 분기·중첩 if·긴 메서드 개선 (단순 if는 유지, 개수 자체 목표 금지)
- [ ] Strategy, Adapter, State, Factory 등은 실제 설계 문제가 있는 곳에만 적용
- [ ] 검증된 미사용·더미·임시 코드 제거, 중복 로직 통합, 의미 있는 이름/상수/예외 처리 정비
- [ ] 주요 클래스·공개 계약·복잡한 로직에 한국어 Javadoc/주석(무엇보다 왜·제약·정책 설명)
- [ ] 공통 코드 중 독립적인 기능만 재사용 가능하도록 경계 정리; 라이브러리 추출은 실제 필요성 확인 후 별도 작업
- [x] Phase 06에서 넘어온 경계 정리: 이미지 주소 검사 통합과 `DiscoveryApiView` 예외 5건은 07-2에서 해소했다. `community → reference` 조회 예외 2건은 허용 규칙을 추가하지 않고 유지하기로 결정했다. [결정과 근거](phase07-plan.adoc#phase07-2-reference-rule)
- [x] 간헐 실패 테스트 2건의 원인 해소: 닉네임 추천의 무작위 값, 여행지 내보내기의 `generatedAt` 시각. 수정 전 실패를 재현하고 수정 후 반복 실행에서 실패 0회를 확인했다. [07-0 결과](phase07-plan.adoc#phase07-0)
완료 기준: 기존 동작 동일, 코드 품질 지표와 사례로 개선 증명. 불필요한 추상화 금지. REST 전환 중 필요한 최소 정리는 선행 가능하나 별도 diff로 관리.

### Phase 08 — 웹 프론트엔드 전환
- [ ] Phase 04에서 검증한 렌더링·이전 전략에 따라 기존 화면을 Next.js + TypeScript로 페이지 단위 이전
- [ ] Phase 05에서 확보한 REST 계약으로 화면 연동을 검증하고 이관한 UI·브라우저 상호작용·소비자 동등성 항목을 확인
- [ ] 기존 CSS/JS 원본·클래스·DOM 구조·정적 리소스·이벤트 보존 우선; 프레임워크 적응 변경은 사전 승인
- [ ] 공개 페이지 SEO 렌더링 및 비공개/개인화 페이지 캐시 격리
- [ ] 기존 URL, 200/301/404, canonical, sitemap, robots, 구조화 데이터, hreflang 검증
- [ ] 기존/신규 화면 스크린샷 및 E2E 비교(모달·스와이프·지도·편집·PDF·실시간 기능 포함)
- [ ] 대체 기능 검증 전 기존 Thymeleaf/JS/CSS 삭제 금지
- [ ] 마이페이지·프로필의 화면 조합 위치를 정하고 경계 예외 7건과 `identity`·`community` 순환을 해소. [근거](phase06-plan.adoc#phase06-z1-6-boundaries)
- [ ] **실제 소셜 가입 후 로그인 검증.** Z1-4에서 분리한 `LoginCompletion`을 승인된 격리 환경의 실제 공급자로 확인하고, 세션 전환과 로그인 복귀를 함께 본다. [Z1-4](phase06-plan.adoc#phase06-z1-1)
- [ ] Phase 06에서 브라우저로 확인하지 못한 403 화면, 일기 표지·PIN·비공개 사진, 관리자 가져오기, 다중 탭 STOMP, 한글 입력기의 자동 저장 검증. [후속 과제](phase06-plan.adoc#phase06-z1-6-follow-ups)
완료 기준: 모든 이전 화면의 시각·기능 동등성이 승인되고 운영 전환 가능. 원본과 차이는 명시적으로 승인된 것만 허용.

### Phase 09 — 성능·보안·운영 품질 개선
- [ ] 측정된 병목별로 SQL/인덱스, 페이지네이션, N+1, 이미지 크기/지연 로딩, 캐시, 외부 API, 번역 중복 호출 개선
- [ ] 정적 리소스 캐시 무효화, 개인정보 포함 응답의 캐시 안전성, 네트워크 및 Docker 메모리/CPU 확인
- [ ] 도메인 단위 검증 결과를 토대로 인증/권한/소유권/CSRF/XSS/파일 저장·다운로드/비밀정보·의존성을 서비스 전체에서 종합 점검
- [ ] 계정 파기의 기존 문제를 개인정보·보안·동시성 관점에서 검토: 공유 표지에 남는 탈퇴 회원의 이전 닉네임, 서로 다른 회원의 동시 파기 교착, 파기 중 추가된 사진으로 남는 고아 파일. X3 이전부터 있던 동작이다. [근거와 검토 범위](phase06-plan.adoc#phase06-x3-existing-issues)
- [ ] **배포 전 필수.** 비공개 저장소 루트가 아직 없는 환경과 마운트 누락을 구분하는 방법 검토. 마운트가 빠진 채 파기 작업자가 실행되면 사진을 지우지 않고 완료로 기록할 수 있다. [X4-0의 한계](phase06-plan.adoc#phase06-x4-0)
- [ ] **배포 전 점검.** X4-0 이전에 완료로 기록된 일기 사진 파기 작업의 잔존 파일을 읽기 전용으로 점검. 삭제는 결과 확인 후 별도 승인. [점검 범위](phase06-plan.adoc#phase06-x4-0-leftover)
- [ ] P5 코드 분석에서 발견한 잠재 문제 3건의 재현 여부 확인: 다른 화면에서 지운 여행정보·축제의 잔존 파일, 탈퇴 파기 뒤 추가되는 북마크, 카테고리 행 잠금에 따른 대기. 실제 발생은 확인하지 않았으며 확인된 결함과 구분한다. [근거](phase06-plan.adoc#phase06-p5-potential-issues)
- [ ] **미해결.** 같은 관광공사 사진을 동시에 추가하면 두 번 저장되는 문제의 해소. 여행지 행 잠금과 중복 검사가 없으며 격리 MySQL에서 재현했다. I1 이전부터 있던 동작이다. [재현과 검토 범위](phase06-plan.adoc#phase06-i1-kto-duplicate)
- [ ] **미해결.** 여행지 등록의 기존 결함 5건을 검토한다. 테스트로 재현한 3건은 관광공사 일괄등록의 전체 중단, Wikidata 일괄등록의 저장 후 실패 표시, 관광공사 사진 실패 시 등록 폼 유실이다. 코드로만 확인한 2건은 이름·위치가 같은 여행지의 동시 등록과 커밋 결과가 불명확할 때의 사진 삭제다. I2 이전부터 있던 동작이다. [근거와 검토 범위](phase06-plan.adoc#phase06-i2-existing-issues)
- [ ] **미해결.** 축제 등록의 기존 결함 4건을 검토한다. 대역 테스트로 일부만 재현한 2건은 커밋 결과가 불명확할 때의 사진 삭제와 255자를 넘는 사진 이름의 등록 실패다. 코드로만 확인한 1건은 관광공사 응답 지연이 다른 관리자의 일괄 작업까지 막는 문제, 스키마로만 확인한 1건은 이모지 저장 실패다. 실제 MySQL에서 재현한 항목은 없으며 I3 이전부터 있던 동작이다. [근거와 검토 범위](phase06-plan.adoc#phase06-i3-existing-issues)
- [ ] **미해결.** JSON 보강의 기존 위험 3건을 검토한다. 공유 기준 행의 잠금은 격리 MySQL에서 실제 대기를 관측했다. 서로 다른 여행지도 같은 지역이면 `country_categories`에서, 같은 카테고리면 `categories`에서 앞 요청의 커밋을 기다린다. 교착은 관측하지 않았다. 같은 Google Place ID의 동시 저장은 관측에서 거절됐지만 같은 카테고리 잠금에 따른 우연이라 해소로 보지 않는다. 먼저 열어 둔 관리자 수정 화면의 덮어쓰기는 코드로만 확인했다. 모두 I4 이전부터 있던 동작이다. [근거와 검토 범위](phase06-plan.adoc#phase06-i4-existing-issues)
- [ ] **미해결.** 격리 MySQL에서 재현한 여행지 수정의 기존 결함 4건을 고친다. 상세정보 행이 없는 여행지의 수정이 오류 없이 사라지거나 실패하는 문제, REST 수정이 유형 변경을 막지 않아 이전 유형의 데이터가 남는 문제, 번역 목록의 `null` 항목으로 수정이 실패하는 문제, 같은 번역 언어를 동시에 추가하면 뒤 요청이 실패하는 문제다. 실제 HTTP 요청으로는 재현하지 않았으며 07-4 이전부터 있던 동작이다. [재현과 근거](phase07-plan.adoc#phase07-4-existing-issues)
- [ ] 이미지 업로드의 기존 문제 2건을 검토한다. 손상된 이미지가 일부 업로드에서 입력 오류가 아닌 서버 오류가 될 수 있는 문제와, 관리자 스티커·아이콘에 픽셀 수 제한이 없어 메모리를 많이 쓸 수 있는 문제다. **코드로만 확인했으며 재현하지 않았다.** 07-5 이전부터 있던 동작이다. [근거](phase07-plan.adoc#phase07-5-existing-issues)
- [ ] **우선 해결 · 권한.** 여행계획에서 내보낸 참여자의 일정 저장이 통과하는 결함을 고친다. 내보내기 전에 시작한 저장이 내보내기 커밋 뒤에도 반영되는 것을 격리 MySQL에서 재현했다. 내보낸 뒤 새로 보낸 요청은 거절된다. 같은 검사를 쓰는 다른 일정 쓰기와 스스로 나가는 경우도 함께 확인한다. T1 이전부터 있던 결함이다. [재현과 검토 범위](phase06-plan.adoc#phase06-t1-existing-issues)
- [ ] **우선 검증 · 가입 정책.** 영구제한 회원이 탈퇴한 뒤 같은 이메일로 다시 가입할 수 있는지 확인한다. 차단용 이메일 해시는 저장하지만 가입할 때 조회하는 코드를 찾지 못했다. **코드로만 확인했으며 실제 결함은 아직 재현하지 않았다.** 관련 코드는 보존한다. [근거와 검증 범위](phase07-plan.adoc#phase07-1-blocked-email)
- [ ] **미해결.** 격리 MySQL에서 재현한 여행계획의 나머지 동시성 결함 4건을 고친다. 방금 끈 초대 링크로의 참여, 정원 8명 초과, 확정 직전 수정의 최종본 누락, 일정 순서 번호의 중복이다. T1 이전부터 있던 결함이다. [재현과 검토 범위](phase06-plan.adoc#phase06-t1-existing-issues)
- [ ] **정책 검토.** 비공개로 돌린 여행지가 이미 공개 코스에 있으면 이름과 짧은 소개가 가져온 여행계획에 복사된다. 복사는 격리 MySQL에서 확인했지만 의도한 동작인지는 확인하지 못했다. 표시 정책을 먼저 정한다. [근거와 검토 범위](phase06-plan.adoc#phase06-t1-hidden-destination)
- [ ] **우선 해결 · 접근 정책.** 리뷰 사진의 [직접 URL 노출](phase06-plan.adoc#phase06-p2-direct-url), 비공개·삭제·숨김 댓글의 [좋아요 쓰기 권한 3건](phase06-plan.adoc#phase06-p4-follow-ups), [이용제한 관리자의 접근 정책](phase06-plan.adoc#phase06-d1-restricted-admin)을 정하고 고친다.
- [ ] **보안 검토.** 이미지 주소 검사가 `///images/a.png`를 사이트 안의 경로로 허용하지만 브라우저는 외부 호스트로 해석할 수 있다. 저장된 사례가 있는지 확인하고 거절 여부를 정한다. 07-2 이전부터 있던 동작이다. [근거](phase07-plan.adoc#phase07-2-triple-slash)
- [ ] 동시 좋아요 추가의 HTTP 500과 기존 좋아요 수 감사([P4](phase06-plan.adoc#phase06-p4-follow-ups)), 기존 MVC 썸네일 정리 폼의 확인 방식([F1](phase06-plan.adoc#phase06-f2)), 화면이 보낸 관광공사 사진의 제목·촬영자 검증([I1-1](phase06-plan.adoc#phase06-i1-1)).
- [ ] Windows에서 건너뛰는 심볼릭 링크 테스트 5건을 격리 Linux에서 실행하고, 로그인 제한·세션 종료의 경계 예외 6건을 재확인. [건너뜀 목록](phase06-plan.adoc#phase06-z1-6-failures) · [예외 근거](phase06-plan.adoc#phase06-z1-6-boundaries)
- [ ] API 및 웹 성능을 기준선과 동일 조건에서 비교, 개선되지 않은 항목도 기록
- [ ] 건강 상태 점검, 로그·모니터링, CI 검증 및 롤백 절차 개선 검토
- [ ] 운영 Docker 이미지 빌드 시 빌드 입력의 전체 Git SHA를 `org.opencontainers.image.revision`에 자동 기록하고, 실행 이미지 ID·JAR SHA-256·배포 시점과 함께 대조해 배포 이력에 남기는 절차 검증
완료 기준: 실제 수치로 개선 효과 확인, 보안·기능·화면 회귀 없음. 필요성이 확인되지 않은 Redis 등 추가 금지.

### Phase 10 — 통합 검증 및 TripBora 2.0 배포
- [ ] 운영 배포에 앞서 Phase 01에서 이관한 복원·추적·안정 태그 필수 검증 6건의 결과와 증거 확인
- [ ] 전체 사용자 흐름과 기능·UI·권한·DB·SEO 회귀 테스트, 지원 브라우저 및 모바일 확인
- [ ] 기존 실패 및 신규 실패 구분; 새로 발생한 회귀는 0건을 배포 기준으로 삼고 기존 실패도 위험 검토
- [ ] 운영과 격리된 백업 복제 환경에서 사용자 주도로 migration 및 롤백 리허설
- [ ] 배포 대상 SHA, 이미지, 백업, SEO/성능 기준 고정 및 사용자 승인
- [ ] 사용자 운영 배포; 도메인·CSS/JS·핵심 기능·오류·데이터·성능 검증
- [ ] 검색엔진 수집/색인/404 및 실제 운영 성능 모니터링, 필요한 경우 안전한 복구
완료 기준: 모든 승인 기준 통과 및 운영 안정성 확인. DB 변경이 있으면 이미지 롤백만으로 복구 가능하다고 가정하지 않음.

### Phase 11 — 모바일 앱 개발
- [ ] Android·iOS 요구를 기준으로 React Native + Expo를 우선 검토하고, Flutter와 최종 비교 후 기술 확정. TypeScript 코드 재사용 범위, 네이티브 기능, 유지보수·배포를 검증하고 앱용 화면 설계는 별도로 사용자 승인
- [ ] 검증된 공통 REST API 및 WebSocket 재사용, 인증·권한·파일 업로드·딥링크 등 구현
- [ ] 실기기, 네트워크 실패, 권한, 세션 및 개인정보 보호 검증
- [ ] 스토어 심사 요건 확인 후 사용자 승인 및 출시
완료 기준: 웹·앱 동일 데이터와 비즈니스 로직 연동. 앱 전용 기능은 필요한 경우에만 추가.

### Phase 12 — 문서 및 포트폴리오 완성
- [ ] README 및 아키텍처/ERD/API/운영 문서를 실제 구현 상태에 맞게 갱신
- [ ] ADR, 모듈 경계, 리팩토링 전후 구조, 문제 해결 사례, 성능/복잡도/테스트 수치 기록
- [ ] 공통 모듈 재사용 예시는 실제 검증 범위만 기술
- [ ] 미해결 기술 부채 및 개선 과제 정리, 비밀정보 제외
완료 기준: 실제 서비스와 검증 결과를 근거로 기술 선택 이유를 설명할 수 있음. 문서화는 전 단계에서 병행하고 여기서 최종 정리.

## 3. 공통 작업 절차 (도메인 단위)

1. 현재 Phase와 승인된 도메인 범위를 확인한다. 분석 요청은 읽기 전용으로 수행한다. AGENTS.md, 관련 Skill, 작업 트리와 기준 커밋을 확인한다.
2. 도메인의 기존 REST·MVC·서비스·Mapper, 호출자와 파일·보안·트랜잭션 경계를 함께 분석한다. 기존 계약과 구현의 재사용 지점, 영향을 받는 소비자와 위험도별 검증을 정리한다.
3. 승인된 도메인 변경을 검토 가능한 논리적 diff로 구현한다. REST와 MVC가 기존 업무 로직을 공유하도록 하고, 정상 기능·UI/UX·디자인·다국어·URL·SEO·보안 정책을 보존한다.
4. 구현 중에는 변경 범위의 관련 자동 테스트를 실행한다. 일반 조회는 계약·Service 회귀, 일반 CRUD는 자동 테스트와 대표 실데이터 시나리오를 사용한다. 인증·인가·개인정보·관리자 권한·삭제·파일·트랜잭션은 권한·소유권·실패·rollback·정합성 경계를 집중 확인한다. 전체 회귀는 주요 도메인 완료와 마일스톤에서 실행한다.
5. Gradle·MockMvc·Service 테스트, 기존 JS 테스트와 브라우저 fixture·러너를 재사용한다. 여러 도메인이 공통으로 쓰는 계약 비교, 인증·CSRF·오류 검증, 브라우저 시나리오와 결과 수집을 기존 테스트 기반에서 자동화한다. 브라우저 검증은 기존 러너에 시나리오를 추가하고 도메인의 대표 실데이터 검증을 같은 격리 DEV 빌드에서 묶어 재빌드와 사용자 수동 실행을 줄인다.
6. 도메인 구현과 자동 검증을 마친 뒤 변경 범위, 통과·실패·건너뜀, 기준선과의 차이, 미검증 항목과 후속 단계를 한 번에 보고한다. 실제 데이터 변경과 위험 작업은 영향 범위와 정리·복구 절차를 제시하고 필요한 별도 승인을 받는다. Git 반영과 승인된 운영 작업은 사용자가 수행한다.

### 검증의 단계별 배치

| 단계 | 검증 범위 |
|---|---|
| Phase 05 | REST 구현과 OpenAPI 계약, 핵심 비즈니스 로직, 변경에 따른 보안·정합성 및 기존 소비자 회귀. 승인된 대표 CRUD 실데이터와 고위험 경계 검증을 도메인별로 묶는다. |
| Phase 08 | 새 프론트엔드의 API·인증·실시간 연동, 기존 화면 동등성, 브라우저·모바일 상호작용, URL과 SEO 동작. |
| Phase 09 | 같은 조건에서 성능 전후 비교, 서비스 전체의 종합 보안과 운영 품질 점검. |
| Phase 10 | 전체 사용자 흐름과 운영 배포 전후의 통합 회귀, 사용자 주도의 배포 및 롤백 리허설. |

검증 이관은 각 도메인 문서에 항목, 확보한 증거, 남은 범위, 이관 단계와 근거를 함께 기록한다. 확인하지 못한 항목은 미완료 상태로 남긴다. 현재 변경에서 발견된 신규 결함·보안 문제와 해소되지 않은 필수 검증은 해당 범위에 남겨 원인을 확인하고 필요한 보완을 마친다. 기존 기준선 실패와 환경 제약은 결과에 구분해 기록한다.

## 4. 현재 출발점 및 참고

- [AGENTS.md](../../AGENTS.md)가 현행 지침이다. Spring Boot 3.5.16, Flyway 자동 적용, Docker Compose 운영 흐름을 명시하며 버전과 환경은 현재 설정에서 확인한다.
- 2026-12-23에 AI 개발 환경을 Codex 중심에서 Claude Code 중심으로 전환했다. 공통 규칙은 `AGENTS.md`, Claude Code 진입점은 `CLAUDE.md`, 차단 규칙은 `.claude/settings.json`과 `.claude/hooks/guard.mjs`, 작업별 스킬은 `.claude/skills/`에 있다. Phase 00의 Codex 기록은 당시 이력이다.
- Phase 00에서 Claude 규칙을 AGENTS.md, Codex 스킬 및 기존 문서로 이전했다. 과거 Spring Boot 3.4.3, Workbench 수동 적용, launchd 절차는 이력으로 보존한다.
- 과거 Codex 감사 기준 SHA는 678ffd66이었다. 당시 Java 8,524건 중 71건 실패·3건 건너뜀, JS 408건 중 5건 실패, Chrome 14개 스크립트 중 2개 실패였다. 이는 과거 측정이며 현재 운영 배포 SHA나 테스트 상태는 재확인해야 한다.
- 사용자가 기존 버전 재배포를 정상 완료했다고 확인했다. 실제 운영 서버와 전체 저장소, .claude/ 내부 파일은 이 로드맵 작성 시 직접 검증하지 않았다.
- 현재는 Windows 독립 DEV 검토와 문서 갱신까지 진행했다. Phase 02·03의 기능별 잔여 검증과 Phase 04 재개 순서는 위에 기록했다. 운영 배포 전 필수 검증 여섯 항목은 미검증·이관 상태다.

## 5. 최초 읽기 전용 감사 요청 (이력)

아래는 문서 개편 승인 전에 사용한 요청이다. Phase 00의 현재 범위는 2절과 최근 사용자 승인에 따른다.

> TripBora 2.0 로드맵 Phase 00만 진행한다. 현재는 읽기 전용 감사 단계다. AGENTS.md, CLAUDE.md, README.md, .claude/, .agents/, .codex/, docs/ 및 참조 관계를 조사하고, 실제 설정과 충돌하는 지침, 중복, 이전/유지/삭제 후보 및 안전장치 이관 방법을 보고하라. 기존 여행지 JSON 생성 계약과 DB·Git·보안 제한을 누락하지 말고 AGENTS.md 축약 초안과 기존 기능·CSS·JS·SEO·데이터 보존 P0 규칙을 제안하라. 파일 수정·삭제, Git commit/push, DB 접속·SQL 실행, 운영 접속/배포, 코드 리팩토링은 하지 마라. 다음 Phase로 자동 진행하지 마라.

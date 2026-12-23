# TripBora Claude Code 지침

@AGENTS.md

공통 규칙은 위에서 가져온 `AGENTS.md`가 기준이다. 아래에는 Claude Code에서만 필요한 내용을 적는다.

## 작업 순서

1. **영향 범위 분석.** 구현 전에 호출자, Service·Mapper·XML, 템플릿·JS, Security, 테스트 중 연결된 범위를 확인한다. 여러 계층을 바꾸거나 위험도가 높으면 대상 파일, 유지할 동작, 검증 방법을 먼저 짧게 알린다.
2. **구현.** 승인된 범위만 수정한다. 소스는 Edit·Write로 직접 편집하고 `sed -i` 같은 일괄 치환은 피한다. 사용자가 작업 중인 변경을 되돌리거나 덮어쓰지 않는다.
3. **검증.** 변경 위험도에 맞는 검증을 실행하고 diff에서 의도하지 않은 수정을 확인한다.
4. **보고.** 변경 파일, 핵심 동작, 실행한 명령과 결과, 미검증 항목을 한국어로 알리고 멈춘다. 다음 단계는 사용자 승인 후 시작한다.

## 스킬

- `tripbora-verify`: 인증·인가·개인정보·관리자 권한, 삭제, 파일, 트랜잭션, DB 매핑, 모듈 경계, 공통 UI·모바일을 변경하면 완료 보고 전에 사용한다. 리팩터링 기준선 비교와 리뷰에도 사용한다. 단순 문구·문서 수정에는 필요 없다.
- `tripbora-destination-import`: 여행지 JSON 생성과 제외 항목 재생성에 사용한다. master 파일이 없으면 중단한다.

## 안전장치

- `.claude/settings.json`의 permissions와 `.claude/hooks/guard.mjs`가 DB 접속, Git 반영·폐기, 비밀 파일, 운영 명령을 차단한다. `bootRun`, Docker Compose, DEV 통합 검증, 외부 쓰기는 사용자 확인을 거친다.
- 차단된 명령을 다른 셸, 스크립트, 별칭, MCP로 우회하지 않는다. 필요한 명령은 텍스트로 제시해 사용자가 실행하게 한다. 정상 명령이 잘못 차단되면 우회하지 말고 알린다.
- Hook을 수정하면 `node --test .claude/hooks/guard.test.mjs`를 실행한다. 테스트는 모의 입력만 사용한다.
- `idea` MCP는 비활성 상태를 유지하고 임의로 켜지 않는다.
- 개인 설정은 Git에서 제외되는 `.claude/settings.local.json`에만 둔다.

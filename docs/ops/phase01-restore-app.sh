#!/bin/bash
# Mac 운영자가 검증된 복원본에서만 실행하는 Phase 01 기동 점검.
set +x
set -euo pipefail
umask 077
export LC_ALL=C

app_image='sha256:43fd28c921e2216a116f62e51944622c1f0645ea3828961e4497b893640ea7af'
mysql_image='sha256:0596fa224cdf3b3355ce3ddbfd7ce77be27ec9e51841dfc5d2e1c8b81eea69d2'
expected_jar='03f872493640a069edee27a7fbecea5970364a072ef6806f028204f35f2c4707'
db_name='tripbora-phase01-restore-mysql'
db_volume='tripbora-phase01-restore-mysql-data'
backup_id='phase01-20261212T181520Z-1JUSVd'
base="$HOME/tripbora-backups"
backup="$base/$backup_id"
restored="$base/phase01-file-restore-rwnIt2"
runs="$base/phase01-runs"
app_port=18080
base_url="http://127.0.0.1:$app_port"
platform='linux/arm64'
expected_migrations=21
expected_version='20261106.001'
expected_tables=127
file_stores=(uploads diary-private cover-library-private)

fail() { printf 'FAIL %s\n' "$1" >&2; exit 1; }
sha256() { shasum -a 256 | awk '{print $1}'; }
is_sha256() { [[ "$1" =~ ^[a-f0-9]{64}$ ]]; }

check_file_hash() {
  local actual
  [[ -f "$1" && ! -L "$1" ]] || fail "백업 입력 파일이 없습니다: ${1##*/}"
  actual="$(sha256 < "$1")" || fail "백업 SHA-256 계산 실패: ${1##*/}"
  [[ "$actual" == "$2" ]] || fail "백업 SHA-256 불일치: ${1##*/}"
}

read_evidence() {
  local path="$1" trusted="$2" line key value seen=' '
  is_sha256 "$trusted" || fail '독립적으로 보관한 증거 파일의 SHA-256이 필요합니다.'
  [[ -f "$path" && ! -L "$path" && -O "$path" ]] || fail '사용자 소유의 증거 파일이 필요합니다.'
  # 바이트 해시를 검사한 동일 내용만 Bash에 전달한다.
  evidence="$(perl -MDigest::SHA=sha256_hex -e '
    open my $file, "<:raw", $ARGV[0] or exit 1;
    my $length = read $file, my $data, 8193;
    exit 1 unless defined($length) && $length <= 8192 && eof($file)
      && $data =~ /\A[\x20-\x7e\n]*\n\z/ && sha256_hex($data) eq $ARGV[1];
    print $data;
  ' "$path" "$trusted")" || fail '복원 증거의 SHA-256 또는 ASCII/LF 형식 불일치'
  while IFS= read -r line; do
    [[ -z "$line" ]] && continue
    [[ "$line" == *=* ]] || fail '복원 증거는 key=value 형식이어야 합니다.'
    key="${line%%=*}"
    value="${line#*=}"
    case "$key" in
      backup_id|archive_engine_id|restore_engine_id|restore_db_id|restore_volume_created_at|restore_schema|docker_images_sha256|dump_sha256|uploads_sha256|diary_private_sha256|cover_private_sha256|restored_tree_sha256) ;;
      *) fail '알 수 없는 복원 증거 항목입니다.' ;;
    esac
    [[ "$seen" != *" $key "* && "$value" =~ ^[A-Za-z0-9._:+-]+$ ]] || fail '복원 증거가 중복되거나 형식이 잘못되었습니다.'
    seen="$seen$key "
  done <<< "$evidence"
}

evidence_value() {
  local value
  value="$(printf '%s' "$evidence" | awk -F= -v key="$1" '$1 == key {print $2}')"
  [[ -n "$value" ]] || fail "필수 복원 증거가 없습니다: $1"
  printf '%s\n' "$value"
}

evidence_hash() {
  local value
  value="$(evidence_value "$1")" || return 1
  is_sha256 "$value" || fail "복원 증거 SHA-256 형식 오류: $1"
  printf '%s\n' "$value"
}

private_dir() {
  [[ -d "$1" && ! -L "$1" && -O "$1" ]] &&
    [[ "$(cd -P -- "$1" && pwd -P)" == "$1" && "$(stat -f '%Lp' "$1")" == 700 ]]
}

engine() { docker --host "$endpoint" "$@"; }
check_engine() {
  local actual
  actual="$(engine info --format '{{.ID}}')" || return 1
  [[ "$actual" == "$target_engine_id" ]] || fail '기록된 전용 Docker 엔진과 다릅니다.'
}

check_db_target() {
  local actual volume
  actual="$(engine container inspect --format '{{.Id}} {{.Name}} {{.Image}} {{.State.Running}} {{.State.StartedAt}} {{.HostConfig.NetworkMode}} {{if .HostConfig.PortBindings}}{{len .HostConfig.PortBindings}}{{else}}0{{end}} {{.HostConfig.PublishAllPorts}} {{.HostConfig.Privileged}} {{len .Mounts}}{{range .Mounts}}{{if eq .Destination "/var/lib/mysql"}} {{.Type}} {{.Name}}{{end}}{{end}}' "$db_id")" || return 1
  [[ "$actual" == "$db_id /$db_name $mysql_image true $db_started none 0 false false 1 volume $db_volume" ]] ||
    fail '복원 DB ID·이미지·볼륨·시작 상태·네트워크가 다릅니다.'
  volume="$(engine volume inspect --format '{{.Name}} {{.Driver}} {{.Scope}} {{.CreatedAt}} {{if .Options}}{{len .Options}}{{else}}0{{end}} {{index .Labels "io.tripbora.phase01.backup"}} {{index .Labels "io.tripbora.phase01.dump-sha256"}}' "$db_volume")" || return 1
  [[ "$volume" == "$db_volume local local $volume_created 0 $backup_id $dump_hash" ]] || fail '복원 볼륨의 출처 증거가 다릅니다.'
  engine exec "$db_id" sh -ec 'set -- /sys/class/net/*; [ "$#" -eq 1 ] && [ "$1" = /sys/class/net/lo ]' ||
    fail '복원 DB 네트워크에 loopback 이외의 인터페이스가 있습니다.'
}

check_images() {
  local image actual
  for image in "$app_image" "$mysql_image"; do
    actual="$(engine image inspect --format '{{.Id}} {{.Os}}/{{.Architecture}}' "$image")" || return 1
    [[ "$actual" == "$image $platform" ]] || fail '이미지 ID 또는 플랫폼 불일치'
  done
}

# 정렬은 경로의 원래 바이트 기준이다. 링크·장치·소켓은 검증 대상에 포함할 수 없다.
tree_hash() {
  perl -MFile::Find -MDigest::SHA -e '
    use warnings FATAL => "all";
    my $root = shift;
    chdir $root or die;
    my @paths;
    find({ no_chdir => 1, wanted => sub { push @paths, $File::Find::name } }, @ARGV);
    my $tree = Digest::SHA->new(256);
    for my $path (sort @paths) {
      lstat($path) or die;
      if (-d _) {
        $tree->add("D\0", $path, "\0");
      } elsif (-f _) {
        open my $file, "<:raw", $path or die;
        my $digest = Digest::SHA->new(256)->addfile($file)->hexdigest;
        close $file or die;
        $tree->add("F\0", $path, "\0", $digest, "\0");
      } else { die; }
    }
    print $tree->hexdigest, "\n";
  ' "$1" "${file_stores[@]}"
}

# root 비밀번호는 기존 복원 DB 컨테이너 안에서만 읽는다. 호스트나 앱으로 꺼내지 않는다.
db_root() {
  engine exec -i "$db_id" sh -ec '
    export MYSQL_PWD="${MYSQL_ROOT_PASSWORD:?restore root password unavailable}"
    exec mysql --no-defaults --no-login-paths --protocol=SOCKET --user=root --batch --skip-column-names "$@"
  ' sh "$@"
}

report() { printf '%s\n' "$1" | tee -a "$work/result.txt"; }

set_run_paths() {
  work="$runs/$run_id"
  private="$work/private"
  app_name="tripbora-phase01-$run_id-app"
  probe_name="tripbora-phase01-$run_id-probe"
  run_label="io.tripbora.phase01.run=$run_id"
  db_user="phase01_$run_id"
}

owned_container() {
  local name="$1" id actual
  id="$(engine container ls -aq --no-trunc --filter "name=^/$name$" --filter "label=$run_label")" || return 1
  [[ -n "$id" ]] || return 0
  [[ "$id" =~ ^[a-f0-9]{64}$ ]] || return 1
  actual="$(engine container inspect --format '{{.Name}} {{index .Config.Labels "io.tripbora.phase01.run"}}' "$id")" || return 1
  [[ "$actual" == "/$name $run_id" ]] || return 1
  printf '%s\n' "$id"
}

remove_owned_container() {
  local id
  id="$(owned_container "$1")" || return 1
  [[ -z "$id" ]] || engine container rm -f "$id" >/dev/null
}

drop_owned_account() (
  local owner
  db_started="$(engine container inspect --format '{{.State.StartedAt}}' "$db_id")" || return 1
  check_db_target || return 1
  owner="$(db_root -e "SELECT COALESCE(JSON_UNQUOTE(JSON_EXTRACT(ATTRIBUTE,'$.tripbora_phase01_run')), 'unowned') FROM information_schema.USER_ATTRIBUTES WHERE USER='$db_user' AND HOST='127.0.0.1'")" || return 1
  [[ -n "$owner" ]] || return 0
  [[ "$owner" == "$run_id" ]] || return 1
  printf "DROP USER IF EXISTS '%s'@'127.0.0.1';\n" "$db_user" | db_root >/dev/null
)

remove_private_files() {
  private_dir "$base" && private_dir "$runs" && private_dir "$work" || return 1
  [[ ! -L "$private" ]] || return 1
  [[ -e "$private" ]] || return 0
  private_dir "$private" || return 1
  # 고정된 실행별 임시 경로만 지운다. 하위 링크와 다른 파일시스템을 따라가지 않는다.
  find -P "$private" -xdev -depth -delete
}

clean_engine_resources() {
  local rc=0
  if [[ ! -f "$work/app.intent" && ! -f "$work/probe.intent" && ! -f "$work/account.intent" ]]; then return 0; fi
  if [[ "$endpoint" != unix:///* ]] || ! (check_engine) >/dev/null 2>&1; then
    report 'cleanup_engine_verification=failed'
    return 1
  fi
  if [[ -f "$work/app.intent" ]] && ! remove_owned_container "$app_name" 2>/dev/null; then
    report 'test_container_cleanup=failed'; rc=1
  fi
  if [[ -f "$work/probe.intent" ]] && ! remove_owned_container "$probe_name" 2>/dev/null; then
    report 'probe_container_cleanup=failed'; rc=1
  fi
  if [[ -f "$work/account.intent" ]] && ! drop_owned_account 2>/dev/null; then
    report 'restore_test_account_cleanup=failed'; rc=1
  fi
  return "$rc"
}

clean_run() {
  local rc=0
  clean_engine_resources || rc=1
  if ! remove_private_files 2>/dev/null; then report 'private_files_cleanup=failed'; rc=1; fi
  return "$rc"
}

finish_run() {
  local rc="$1" result=incomplete
  trap - EXIT
  trap '' INT TERM HUP
  if clean_run; then report 'cleanup=checked' || rc=1; else rc=1; fi
  if [[ "$rc" == 0 ]]; then result=passed; fi
  report "${mode}_result=$result" || rc=1
  exit "$rc"
}

usage() { fail '사용법: bash phase01-restore-app.sh --restore|--verify-archive CONTEXT EVIDENCE_FILE TRUSTED_SHA256 또는 --cleanup RUN_ID CONTEXT EVIDENCE_FILE TRUSTED_SHA256'; }

operation="${1:-}"
case "$operation" in
  --cleanup)
    [[ "$#" -eq 5 && "$2" =~ ^[a-f0-9]{20}$ ]] || usage
    run_id="$2"
    context="$3"
    evidence_path="$4"
    trusted_digest="$5"
    ;;
  --restore|--verify-archive)
    [[ "$#" -eq 4 ]] || usage
    context="$2"
    evidence_path="$3"
    trusted_digest="$4"
    ;;
  *) usage ;;
esac
[[ "$context" =~ ^[A-Za-z0-9][A-Za-z0-9_.-]*$ ]] || fail '명시적인 Docker context 이름이 필요합니다.'

read_evidence "$evidence_path" "$trusted_digest"
[[ "$(evidence_value backup_id)" == "$backup_id" ]] || fail '복원 증거의 백업 ID가 다릅니다.'
restore_engine_id="$(evidence_value restore_engine_id)"
[[ "$restore_engine_id" =~ ^[A-Za-z0-9:_-]{8,128}$ ]] || fail '복원 Docker 엔진 ID 형식 오류'
private_dir "$base" || fail '백업 상위 폴더는 실제 경로의 사용자 소유 0700 디렉터리여야 합니다.'

if [[ "$operation" == --cleanup ]]; then
  set_run_paths
  private_dir "$runs" && private_dir "$work" || fail '사용자 소유 실행 디렉터리 확인 실패'
  for state_file in binding owner.pid result.txt; do
    [[ -f "$work/$state_file" && ! -L "$work/$state_file" && -O "$work/$state_file" ]] || fail '실행 기록 확인 실패'
  done
  IFS=' ' read -r mode bound_digest < "$work/binding" || fail '실행 기록 읽기 실패'
  [[ "$bound_digest" == "$trusted_digest" ]] || fail '이 실행에 사용한 복원 증거가 필요합니다.'
  IFS= read -r owner_pid < "$work/owner.pid" || fail '실행 프로세스 기록을 읽을 수 없습니다.'
  [[ "$owner_pid" =~ ^[1-9][0-9]*$ ]] || fail '실행 프로세스 기록 오류'
  if kill -0 "$owner_pid" 2>/dev/null; then fail '기록된 실행 프로세스가 아직 살아 있습니다.'; fi
else
  mode="${operation#--}"
fi

case "$mode" in
  restore)
    target_engine_id="$restore_engine_id"
    db_id="$(evidence_value restore_db_id)"
    volume_created="$(evidence_value restore_volume_created_at)"
    schema="$(evidence_value restore_schema)"
    dump_hash="$(evidence_hash dump_sha256)"
    [[ "$db_id" =~ ^[a-f0-9]{64}$ && "$schema" =~ ^[A-Za-z0-9_]+$ &&
       "$volume_created" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}([.][0-9]+)?(Z|[+-][0-9]{2}:[0-9]{2})$ ]] ||
      fail '복원 DB ID·스키마·볼륨 생성 시각 형식 오류'
    ;;
  verify-archive)
    target_engine_id="$(evidence_value archive_engine_id)"
    [[ "$target_engine_id" =~ ^[A-Za-z0-9:_-]{8,128}$ && "$target_engine_id" != "$restore_engine_id" ]] ||
      fail '복원 엔진과 다른 전용 아카이브 엔진 증거가 필요합니다.'
    ;;
  *) fail '실행 모드 기록 오류' ;;
esac

if [[ "$operation" != --cleanup ]]; then
  archive_hash="$(evidence_hash docker_images_sha256)"
  [[ -d "$backup" && ! -L "$backup" ]] || fail '백업 디렉터리 확인 실패'
  [[ -f "$backup/docker-images.tar" && ! -L "$backup/docker-images.tar" ]] || fail '이미지 아카이브가 없습니다.'
  if [[ "$mode" == restore ]]; then
    tree_digest="$(evidence_hash restored_tree_sha256)"
    uploads_hash="$(evidence_hash uploads_sha256)"
    diary_private_hash="$(evidence_hash diary_private_sha256)"
    cover_private_hash="$(evidence_hash cover_private_sha256)"
    check_file_hash "$backup/tripbora_prod.sql" "$dump_hash"
    check_file_hash "$backup/uploads.tar" "$uploads_hash"
    check_file_hash "$backup/diary-private.tar" "$diary_private_hash"
    check_file_hash "$backup/cover-library-private.tar" "$cover_private_hash"
    check_file_hash "$backup/app.jar" "$expected_jar"
    check_file_hash "$backup/docker-images.tar" "$archive_hash"
  fi
fi

unset DOCKER_CONTEXT DOCKER_HOST
if [[ "$operation" == --cleanup ]]; then
  endpoint="$(docker context inspect --format '{{.Endpoints.docker.Host}}' "$context" 2>/dev/null)" || endpoint=''
  if clean_run; then report 'cleanup=checked'; exit 0; fi
  exit 1
fi
endpoint="$(docker context inspect --format '{{.Endpoints.docker.Host}}' "$context")"
[[ "$endpoint" == unix:///* ]] || fail '로컬 Docker 소켓의 절대 경로가 필요합니다.'
check_engine || fail '전용 Docker 엔진을 확인할 수 없습니다.'

if [[ ! -e "$runs" && ! -L "$runs" ]]; then mkdir -m 700 -- "$runs"; fi
private_dir "$runs" || fail '사용자 소유의 0700 실행 상위 디렉터리가 필요합니다.'
run_id="$(openssl rand -hex 10)"
[[ "$run_id" =~ ^[a-f0-9]{20}$ ]] || fail '실행 ID 생성 실패'
set_run_paths
mkdir -m 700 -- "$work"
printf '%s %s\n' "$mode" "$trusted_digest" > "$work/binding"
printf '%s\n' "$$" > "$work/owner.pid"
: > "$work/result.txt"
trap 'finish_run "$?"' EXIT
trap 'exit 130' INT
trap 'exit 143' TERM HUP
report "run=$run_id mode=$mode"
mkdir -m 700 -- "$private"

if [[ "$mode" == verify-archive ]]; then
  cp -- "$backup/docker-images.tar" "$private/docker-images.tar"
  check_file_hash "$private/docker-images.tar" "$archive_hash"
  report 'archive_sha256=match'
  existing_images="$(engine image ls -aq)"
  existing_containers="$(engine container ls -aq)"
  existing_volumes="$(engine volume ls -q)"
  [[ -z "$existing_images" && -z "$existing_containers" && -z "$existing_volumes" ]] || fail '빈 아카이브 검증 전용 엔진을 선택하세요.'
  engine image load --input "$private/docker-images.tar" >/dev/null
  report 'archive_load=completed'
else
  db_started="$(engine container inspect --format '{{.State.StartedAt}}' "$db_id")"
  check_db_target
  [[ -d "$restored" && ! -L "$restored" ]] || fail '파일 복원 경로를 확인하세요.'
  for kind in "${file_stores[@]}"; do
    [[ -d "$restored/$kind" && ! -L "$restored/$kind" ]] || fail "복원 하위 디렉터리 확인 필요: $kind"
    mkdir -- "$private/$kind"
    rsync -rltxp --chmod=Du=rwx,Fu=rw,go= -- "$restored/$kind/" "$private/$kind/" >/dev/null 2>&1 ||
      fail "테스트용 파일 복제 실패: $kind"
  done
  copied_tree="$(tree_hash "$private" 2>/dev/null)" || fail '파일 복제본의 경로·유형·SHA-256 확인 실패'
  [[ "$copied_tree" == "$tree_digest" ]] || fail '파일 복제본이 백업과 대조한 증거와 다릅니다.'
  report 'restore_provenance=match file_tree_sha256=match'
fi

check_images
# 생성 응답이 끊겨도 이름과 레이블로 이 실행의 검사 컨테이너를 다시 찾을 수 있다.
: > "$work/probe.intent"
jar="$(engine run --rm --name "$probe_name" --label "$run_label" --pull=never --network none \
  --read-only --cap-drop ALL --security-opt no-new-privileges=true --entrypoint sh "$app_image" \
  -ec 'if [ "$1" = restore ]; then command -v curl >/dev/null; fi; sha256sum /app/app.jar' sh "$mode")" ||
  fail '앱 이미지에서 JAR 또는 HTTP 검사 도구를 확인할 수 없습니다.'
[[ "$jar" == "$expected_jar  /app/app.jar" ]] || fail '앱 JAR SHA-256 불일치'
report "expected_images=match platform=$platform jar_sha256=match"
if [[ "$mode" == verify-archive ]]; then exit 0; fi

check_db_target
actual_schema="$(db_root -e "SELECT TABLE_SCHEMA FROM information_schema.TABLES WHERE TABLE_NAME='flyway_schema_history' AND TABLE_SCHEMA NOT IN ('sys','mysql','performance_schema','information_schema')")"
[[ "$actual_schema" == "$schema" ]] || fail '복원 업무 스키마가 증거와 다릅니다.'
server="$(db_root -e "SELECT IF(VERSION() LIKE '9.2.0%' AND @@port=3306 AND @@skip_networking=0,1,0)")"
[[ "$server" == 1 ]] || fail '복원 MySQL 9.2.0의 TCP 3306 사용 여부를 확인하세요.'
events="$(db_root -e "SELECT IF(@@GLOBAL.event_scheduler='ON',COUNT(*),0) FROM information_schema.EVENTS WHERE STATUS='ENABLED'")"
[[ "$events" == 0 ]] || fail '복원 DB에서 실행 가능한 이벤트가 있어 점검을 중단합니다.'

history_sql='SELECT COUNT(*), (SELECT version FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1), COALESCE(SUM(success=0),0) FROM flyway_schema_history'
expected_history="$(printf '%s\t%s\t0' "$expected_migrations" "$expected_version")"
history="$(db_root --database="$schema" -e "$history_sql")"
[[ "$history" == "$expected_history" ]] || fail '복원 DB의 Flyway 이력이 사용자 확인 결과와 다릅니다.'

# 단일 복원 스키마의 읽기 계정. 서버가 권한 패턴을 해석할 때는 '_'를 이스케이프한다.
grant_schema="$schema"
partial_revokes="$(db_root -e 'SELECT @@GLOBAL.partial_revokes')"
[[ "$partial_revokes" == 0 || "$partial_revokes" == 1 ]] || fail 'MySQL 스키마 권한 해석 방식 확인 실패'
if [[ "$partial_revokes" == 0 ]]; then grant_schema="${schema//_/\\_}"; fi
db_password="$(openssl rand -hex 24)"
db_password="Tb9!$db_password"
check_db_target
: > "$work/account.intent"
printf "CREATE USER '%s'@'127.0.0.1' IDENTIFIED BY '%s' ATTRIBUTE '{\"tripbora_phase01_run\":\"%s\"}';\n" "$db_user" "$db_password" "$run_id" |
  db_root >/dev/null 2>&1 || fail '복원 DB 임시 계정 생성 실패'
db_root >/dev/null <<SQL
GRANT SELECT ON \`$grant_schema\`.* TO '$db_user'@'127.0.0.1';
SQL

# 호스트 argv에 비밀번호를 싣지 않고 복원 앱과 같은 TCP 경로·계정으로 조회한다.
db_read() {
  printf '%s\n' "$db_password" | engine exec -i "$db_id" sh -ec '
    IFS= read -r MYSQL_PWD
    export MYSQL_PWD
    exec mysql --no-defaults --no-login-paths --protocol=TCP -h 127.0.0.1 -P 3306 \
      --user="$1" --database="$2" --batch --skip-column-names --execute="$3"
  ' sh "$db_user" "$schema" "$1"
}
[[ "$(db_read 'SELECT CURRENT_USER()')" == "$db_user@127.0.0.1" ]] || fail '복원 읽기 계정 확인 실패'
[[ "$(db_read 'SELECT CURRENT_ROLE()')" == NONE ]] || fail '복원 계정에 별도 역할이 활성화되어 있습니다.'
[[ "$(db_read "$history_sql")" == "$expected_history" ]] || fail '테스트 계정의 Flyway 이력 조회 실패'
tables="$(db_read "SELECT COUNT(*), SUM(ENGINE='InnoDB') FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_TYPE='BASE TABLE'")"
[[ "$tables" == "$(printf '%s\t%s' "$expected_tables" "$expected_tables")" ]] || fail '복원 InnoDB 테이블 수 불일치'
[[ "$(db_read 'SELECT EXISTS(SELECT 1 FROM country_categories)')" == 1 ]] || fail '카테고리 조회 실패'
report "db_read=ok innodb_tables=$expected_tables flyway_rows=$expected_migrations latest=$expected_version failed=0"

cat > "$private/restore.properties" <<'PROPERTIES'
spring.security.oauth2.client.registration.google.provider=offline
spring.security.oauth2.client.registration.google.authorization-grant-type=authorization_code
spring.security.oauth2.client.registration.google.redirect-uri={baseUrl}/login/oauth2/code/{registrationId}
spring.security.oauth2.client.registration.kakao.provider=offline
spring.security.oauth2.client.registration.naver.provider=offline
spring.security.oauth2.client.provider.offline.authorization-uri=http://127.0.0.1:1/authorize
spring.security.oauth2.client.provider.offline.token-uri=http://127.0.0.1:1/token
spring.security.oauth2.client.provider.offline.user-info-uri=http://127.0.0.1:1/userinfo
spring.security.oauth2.client.provider.offline.jwk-set-uri=http://127.0.0.1:1/jwks
spring.security.oauth2.client.provider.offline.user-name-attribute=sub
spring.mail.host=127.0.0.1
spring.mail.port=1
spring.mail.test-connection=false
spring.mail.properties.mail.smtp.auth=false
spring.mail.properties.mail.smtp.starttls.enable=false
spring.flyway.enabled=true
spring.flyway.validate-on-migrate=true
spring.flyway.clean-disabled=true
spring.flyway.create-schemas=false
logging.level.org.flywaydb=INFO
review-photo.analysis.enabled=false
PROPERTIES

cat > "$private/app.env" <<ENV
SPRING_CONFIG_ADDITIONAL_LOCATION=file:/phase01.properties
SPRING_PROFILES_ACTIVE=prod
SERVER_ADDRESS=127.0.0.1
SERVER_PORT=$app_port
APP_BASE_URL=$base_url
SEO_SITE_BASE_URL=$base_url
CLIENT_IP_MODE=DIRECT
CLIENT_IP_TRUSTED_PROXIES=
DB_URL=jdbc:mysql://127.0.0.1:3306/$schema?connectionTimeZone=LOCAL&characterEncoding=UTF-8&allowPublicKeyRetrieval=true
DB_USERNAME=$db_user
DB_PASSWORD=$db_password
FLYWAY_BASELINE_ON_MIGRATE=false
UPLOAD_PATH=/data/uploads
DIARY_PRIVATE_PATH=/data/diary-private
COVER_LIBRARY_PRIVATE_PATH=/data/cover-library-private
MAIL_USERNAME=phase01@example.invalid
CONTACT_EMAIL=phase01@example.invalid
OPERATOR_NAME=Phase01
GOOGLE_TRANSLATION_ENABLED=false
THUMBNAIL_PREWARM_ON_STARTUP=false
GOOGLE_MAPS_API_KEY=
KAKAO_ADMIN_KEY=
KTO_TOUR_API_KEY=
KTO_PHOTO_API_KEY=
PIXABAY_API_KEY=
HOLIDAY_API_KEY=
HTTP_PROXY=
HTTPS_PROXY=
ALL_PROXY=
http_proxy=
https_proxy=
all_proxy=
NO_PROXY=*
no_proxy=*
ENV

random_env() {
  local value
  value="$(openssl rand "-$2" "$3")" || fail '복원 전용 임시 인증정보 생성 실패'
  [[ -n "$value" ]] || fail '복원 전용 임시 인증정보가 비었습니다.'
  printf '%s=%s%s%s\n' "$1" "${4:-}" "$value" "${5:-}"
}
{
  random_env EMAIL_HASH_SECRET hex 32
  random_env GOOGLE_TRANSLATION_DAILY_IP_HMAC_SECRET hex 32
  random_env TRAVEL_PLAN_INVITE_ENCRYPTION_KEY base64 32
  random_env MAIL_PASSWORD hex 20
  random_env GOOGLE_OAUTH_CLIENT_ID hex 16 100000000000- .apps.googleusercontent.com
  random_env GOOGLE_OAUTH_CLIENT_SECRET hex 24
  random_env KAKAO_OAUTH_CLIENT_ID hex 16
  random_env KAKAO_OAUTH_CLIENT_SECRET hex 16
  random_env NAVER_OAUTH_CLIENT_ID hex 10
  random_env NAVER_OAUTH_CLIENT_SECRET hex 16
} >> "$private/app.env"

check_db_target
: > "$work/app.intent"
app_id="$(engine container create --name "$app_name" --label "$run_label" --pull=never --restart=no \
  --network "container:$db_id" --read-only --tmpfs /tmp:rw,nosuid,nodev,mode=1777 \
  --log-driver local --cap-drop NET_RAW --security-opt no-new-privileges=true \
  --env-file "$private/app.env" \
  --mount "type=bind,src=$private/restore.properties,dst=/phase01.properties,readonly" \
  --mount "type=bind,src=$private/uploads,dst=/data/uploads,readonly" \
  --mount "type=bind,src=$private/diary-private,dst=/data/diary-private,readonly" \
  --mount "type=bind,src=$private/cover-library-private,dst=/data/cover-library-private,readonly" \
  "$app_image")"
rm -f -- "$private/app.env"
[[ "$app_id" =~ ^[a-f0-9]{64}$ && "$(owned_container "$app_name")" == "$app_id" ]] || fail '앱 컨테이너 소유권 확인 실패'
actual="$(engine container inspect --format '{{.Image}} {{.Config.WorkingDir}} {{.Path}} {{json .Args}} {{.HostConfig.NetworkMode}} {{if .HostConfig.PortBindings}}{{len .HostConfig.PortBindings}}{{else}}0{{end}} {{.HostConfig.PublishAllPorts}} {{.HostConfig.ReadonlyRootfs}} {{.HostConfig.Privileged}}' "$app_id")"
[[ "$actual" == "$app_image /app java [\"-jar\",\"app.jar\"] container:$db_id 0 false true false" ]] || fail '앱 실행 설정 불일치'
mounts="$(engine container inspect --format '{{range .Mounts}}{{if ne .Type "tmpfs"}}{{printf "%s|%s|%s|%t\n" .Type .Source .Destination .RW}}{{end}}{{end}}' "$app_id" | awk 'NF' | sort)"
expected_mounts="$({
  printf 'bind|%s/restore.properties|/phase01.properties|false\n' "$private"
  for kind in "${file_stores[@]}"; do printf 'bind|%s/%s|/data/%s|false\n' "$private" "$kind" "$kind"; done
} | sort)"
[[ "$mounts" == "$expected_mounts" ]] || fail '앱 파일 마운트 경로 또는 읽기 전용 설정이 다릅니다.'
check_db_target
engine container start "$app_id" >/dev/null

# 로그 원문, HTTP 본문, 파일 이름은 보고서로 보내지 않는다.
startup_evidence() {
  engine logs "$app_id" 2>&1 | awk -v expected="$expected_migrations" '
    /Started TripBoraApplication in/ {started=1}
    match($0, /Successfully validated [0-9]+ migrations?/) {
      split(substr($0, RSTART, RLENGTH), fields, " "); validated=fields[3]+0
    }
    /Schema .* is up to date/ {current=1}
    /Successfully applied [1-9]|FlywayValidateException|FlywayMigrateException|APPLICATION FAILED TO START/ {failed=1}
    /Access denied|command denied|Read-only file system|Unexpected error occurred in scheduled task/ {restricted=1}
    END {printf "spring_started=%d flyway_validated_count=%d up_to_date=%d migration_or_start_failure=%d restricted_operation_seen=%d\n",
      started,validated,current,failed,restricted; exit !(started && validated == expected && current && !failed && !restricted)}
  '
}
request() {
  engine exec "$app_id" curl -q --noproxy '*' --globoff --silent --connect-timeout 2 --max-time 12 "$@"
}
ready=0
for ((attempt=0; attempt<90; attempt++)); do
  [[ "$(engine container inspect --format '{{.State.Running}}' "$app_id")" == true ]] || break
  if [[ "$(request -o /dev/null -w '%{http_code}' "$base_url/login" 2>/dev/null)" == 200 ]] &&
     startup_evidence >/dev/null; then
    ready=1
    break
  fi
  sleep 2
done
if [[ "$ready" == 0 ]]; then
  metrics="$(startup_evidence)" || :
  report "$metrics"
  fail '앱·Flyway 기동 로그 또는 로그인 페이지 준비 상태를 확인하세요.'
fi
db_ns="$(engine exec "$db_id" readlink /proc/self/ns/net)"
app_ns="$(engine exec "$app_id" readlink /proc/self/ns/net)"
[[ -n "$db_ns" && "$db_ns" == "$app_ns" ]] || fail '앱·DB 네트워크 공간 불일치'
report 'network_namespace=shared_loopback_only'

for path in / /login '/destinations?size=1'; do
  meta="$(request -H 'Accept: text/html' -o /dev/null -w '%{http_code} %{content_type}' "$base_url$path")"
  [[ "$meta" == '200 text/html'* ]] || fail "HTML 응답 불일치: $path"
  report "GET $path = 200 text/html"
done

# 실제 복원 DB에 등록된 공개 여행지 이미지 한 장을 복제본·HTTP 양쪽에서 확인한다.
public_match=0
candidates="$(db_read "SELECT image_url FROM destination_images WHERE REGEXP_LIKE(image_url, '^/uploads/destinations/[a-zA-Z0-9][a-zA-Z0-9._-]*[.](jpe?g|png|webp|gif)$','i') ORDER BY id")"
while IFS= read -r url; do
  [[ "$url" =~ ^/uploads/destinations/[A-Za-z0-9][A-Za-z0-9._-]*$ ]] || continue
  file="$private$url"
  [[ -s "$file" && -f "$file" && ! -L "$file" ]] || continue
  meta="$(request -o /dev/null -w '%{http_code} %{content_type}' "$base_url$url")"
  [[ "$meta" == '200 image/'* ]] || fail 'DB에 등록된 공개 이미지의 상태 또는 Content-Type 불일치'
  served_hash="$(request --fail "$base_url$url" | shasum -a 256 | awk '{print $1}')"
  disk_hash="$(shasum -a 256 < "$file" | awk '{print $1}')"
  [[ "$served_hash" == "$disk_hash" ]] || fail '공개 이미지 HTTP 바이트와 테스트 복제본 불일치'
  public_match=1
  break
done <<< "$candidates"
unset candidates
if [[ "$public_match" == 1 ]]; then report 'public_image=200 image/* sha256_match'; else report 'public_image=unverified no_matching_sample'; fi

# 익명 요청은 경로 권한에서 차단된다. 계정 소유권·PIN 검사까지 통과했다고 판정하지 않는다.
diary_id="$(db_read 'SELECT COALESCE(MIN(id),1) FROM diaries')"
asset_id="$(db_read 'SELECT COALESCE(MIN(id),1) FROM diary_cover_library_photo_assets')"
[[ "$diary_id" =~ ^[0-9]+$ && "$asset_id" =~ ^[0-9]+$ ]] || fail '비공개 조회용 식별자 형식 오류'
for path in "/diaries/$diary_id/cover-image" "/diaries/cover-library/assets/$asset_id" \
            '/uploads/diary-pages/phase01-probe.png' '/cover-library-private/photos/phase01-probe.png'; do
  meta="$(request -H 'Accept: application/json' -o /dev/null -w '%{http_code} %{content_type}' "$base_url$path")"
  [[ "$meta" == '401 application/json'* ]] || fail '익명 비공개 경로에 401 JSON이 필요합니다.'
done
path="/diaries/$diary_id/cover-image"
redirect="$(request -H 'Accept: text/html' -o /dev/null -w '%{http_code} %{redirect_url}' "$base_url$path")"
[[ "$redirect" == "302 $base_url/login?redirect=$path" ]] || fail '비공개 HTML 로그인 리다이렉트 불일치'
report 'private_routes=401_json html_login_redirect=302'

check_db_target
[[ "$(db_read "$history_sql")" == "$expected_history" ]] || fail '기동 후 Flyway 이력 불일치'
report "flyway_after=$expected_migrations/$expected_version/0"
if metrics="$(startup_evidence)"; then report "$metrics"; else report "$metrics"; fail '기동·Flyway 최종 증거 확인 필요'; fi
[[ "$public_match" == 1 ]] || fail '복원 공개 이미지의 HTTP 검증이 남았습니다.'

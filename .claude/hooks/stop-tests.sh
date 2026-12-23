#!/usr/bin/env bash
# 턴이 끝날 때 도는 테스트(Stop 훅). 기기 메모리를 지키며 돌리고, 결과가 사용자 눈에 보이게 남긴다.
#
# 왜 이렇게 생겼나 (2026-10-04, 오너 결정: 1분 기다리고 건너뜀)
#
# 변경이 있는 worktree를 찾아 그 안에서 돌린다 (2026-12-24)
#   작업은 따로 만든 worktree에서 하는데 훅은 세션의 프로젝트 폴더만 테스트했다. 그 폴더는 develop보다
#   39커밋 뒤에 있어, 통과해도 고친 코드와는 상관이 없었다.
#   고르는 기준은 CI가 아직 보지 못한 변경이다: 커밋하지 않은 변경, 또는 원격 어디에도 없는 커밋.
#   push한 커밋은 PR의 CI가 본다(PR을 열기 전까지는 아무도 보지 않는다). 변경이 없으면 조용히 끝난다.
#   바뀐 쪽만 돌린다: SSA 모듈이 바뀌면 SSA 테스트, geekchat이 바뀌면 GeekChat 테스트.
#   geekchat은 루트 빌드에 묶여(includeBuild) 있어 루트 빌드 파일이 바뀌면 양쪽 다 돌린다.
#   프로젝트 폴더는 맨 나중에 돈다. 오래된 변경이 남아 있어도 작업 중인 worktree가 먼저다.
#   통과도 어느 폴더였는지 알린다. 조용히 통과하면 엉뚱한 폴더를 테스트해도 알 수 없다.
#   확인은 .claude/hooks/stop-tests.test.sh 가 한다(가짜 저장소에서 몇 초).
#
# memguard로 감싼다
#   기기 전체에서 무거운 작업을 한 번에 하나만 돌리고, 여유 메모리가 모자라면 기다린다.
#   다만 Gradle(JVM)의 힙과 워커는 정해 주지 못한다. jest가 아닌 명령에는 힙 상한을 NODE_OPTIONS로
#   주는데 JVM은 이 값을 읽지 않고, 워커 수 조절은 jest 전용이다. 그래서 Gradle 워커는
#   --max-workers=2로 따로 묶는다(이 기기 기본값은 8, --info의 worker leases로 실측).
#
# 절대 경로로 부른다
#   훅은 Claude Code의 환경을 물려받는다. 그 PATH에 ~/.local/bin이 없으면 command -v로는 못 찾고,
#   보호 없이 조용히 돌게 된다.
#
# 60초 기다리고, 넘기면 건너뛴다
#   memguard는 잠금이나 메모리를 기다리다 시간을 넘기면 명령을 실행하지 않고 75로 끝난다.
#   실패가 아니라 건너뜀이므로 systemMessage로 알리고 0으로 끝낸다.
#   한 번 건너뛰면 남은 worktree도 기다리지 않고 건너뛴다.
#
# 5분이 지나면 새 worktree를 시작하지 않는다
#   훅의 시간 제한(settings.json의 600초)에 걸려 죽으면 앞에서 찾은 실패까지 보고하지 못한다.
#
# 종료 코드와 출력 (공식 문서 hooks의 Exit code output)
#   0     stdout의 JSON을 읽는다. systemMessage는 사용자에게 보이고, stderr는 디버그 로그로만 간다.
#   2     Stop을 막아 Claude가 멈추지 못한다. 그래서 2는 내지 않는다.
#   그 밖 stdout에 JSON 객체가 있으면 종료 코드를 무시해 오류로 표시하지 않는다.
#         stdout이 비어 있으면 오류 알림과 함께 stderr 첫 줄만 보인다.
#   그래서 명령 출력은 파일에 모아 두고, 실패하면 stdout을 비운 채 stderr 첫 줄에 요약을 둔다.
#
# 출처: https://code.claude.com/docs/en/hooks , ~/.local/bin/memguard 24~25행(워커와 힙),
#       457~477행(75), 488~489행(NODE_OPTIONS)

set -u

MEMGUARD="${MEMGUARD_BIN:-$HOME/.local/bin/memguard}"
GRADLE=(./gradlew -q --max-workers=2 --continue)
BUDGET_SEC="${STOP_TESTS_BUDGET_SEC:-300}"

SSA_PATHS=(common course notification app buildSrc gradle gradlew build.gradle.kts settings.gradle.kts)
SSA_TESTS=(:common:test :course:test :notification:test :app:test)
CHAT_PATHS=(geekchat gradle/wrapper gradlew build.gradle.kts settings.gradle.kts)
CHAT_TESTS=(:geekchat:app:test :geekchat:websocket:test :geekchat:ai:test)

# 사용자에게 보이는 안내. 0으로 끝낼 때만 부른다.
notice() {
  local s=${1//\\/\\\\}
  s=${s//\"/\\\"}
  printf '{"systemMessage": "%s"}\n' "$s"
}

# 시작도 못 했을 때. stderr 첫 줄이 요약이 되도록 명령의 오류 문구는 숨긴다.
die() {
  echo "[테스트 훅] $1 테스트하지 않았다" >&2
  exit 1
}

# CI가 아직 보지 못한 변경이 있나. 0 있음, 1 없음, 2 확인하지 못함. 문서(.md)만 바뀐 것은 세지 않는다.
# --no-optional-locks: 다른 세션이 쓰는 worktree일 수 있어 index 잠금을 잡지 않는다.
changed() {
  local wt=$1 out
  shift
  out=$(git --no-optional-locks -C "$wt" status --porcelain --untracked-files=all -- "$@" ':(exclude)*.md') || return 2
  [ -n "$out" ] && return 0
  out=$(git -C "$wt" log --format=%h HEAD --not --remotes=origin -- "$@" ':(exclude)*.md') || return 2
  [ -n "$out" ]
}

# worktree 하나에서 테스트를 돌리고 이름을 passed, skipped, failed 가운데 하나에 더한다.
# 표준 입력을 막는다. 막지 않으면 Gradle이 아래 while의 worktree 목록을 읽어 버린다.
run_tests() {
  local wt=$1 name=${1##*/} rc what
  shift
  if [ -x "$MEMGUARD" ]; then
    (cd "$wt" && MEMGUARD_WAIT_SEC=60 "$MEMGUARD" -- "${GRADLE[@]}" "$@") >"$LOG" 2>&1 </dev/null
  else
    (cd "$wt" && "${GRADLE[@]}" "$@") >"$LOG" 2>&1 </dev/null
  fi
  rc=$?
  cat "$LOG" >>"$REPORT"
  if [ "$rc" -eq 0 ]; then
    passed="$passed $name"
  elif [ "$rc" -eq 75 ] && [ -x "$MEMGUARD" ]; then
    skipped="$skipped $name"
    skip_why=$(tail -n 1 "$LOG") # 기다리지 않고 75를 내는 경우도 있어 memguard가 말한 이유를 그대로 옮긴다
  else
    what=$(sed -n "s/.*Execution failed for task '\([^']*\)'.*/\1/p" "$LOG" | sort -u | tr '\n' ' ')
    failed="$failed $name(exit $rc${what:+, ${what% }})"
  fi
}

cd "${CLAUDE_PROJECT_DIR:-.}" 2>/dev/null || die "프로젝트 폴더에 들어가지 못해"
LIST=$(git worktree list --porcelain 2>/dev/null) || die "worktree 목록을 읽지 못해"
LIST=$(printf '%s\n' "$LIST" | sed -n 's/^worktree //p')
LOG=$(mktemp "${TMPDIR:-/tmp}/ssa-stop-tests.XXXXXX" 2>/dev/null) || die "임시 파일을 만들지 못해"
REPORT=$(mktemp "${TMPDIR:-/tmp}/ssa-stop-tests.XXXXXX" 2>/dev/null) || die "임시 파일을 만들지 못해"
trap 'rm -f "$LOG" "$REPORT"' EXIT

passed='' skipped='' failed='' unknown='' late='' skip_why=''
while IFS= read -r wt; do
  [ -d "$wt" ] || continue # 폴더를 손으로 지운 worktree는 목록에만 남는다

  changed "$wt" "${SSA_PATHS[@]}" 2>>"$REPORT"
  ssa=$?
  changed "$wt" "${CHAT_PATHS[@]}" 2>>"$REPORT"
  chat=$?
  if [ "$ssa" -eq 2 ] || [ "$chat" -eq 2 ]; then
    unknown="$unknown ${wt##*/}"
    continue
  fi
  tests=()
  [ "$ssa" -eq 0 ] && tests+=("${SSA_TESTS[@]}")
  [ "$chat" -eq 0 ] && tests+=("${CHAT_TESTS[@]}")
  [ "${#tests[@]}" -eq 0 ] && continue

  if [ -n "$skipped" ]; then
    skipped="$skipped ${wt##*/}"
  elif [ "$SECONDS" -ge "$BUDGET_SEC" ]; then
    late="$late ${wt##*/}"
  else
    run_tests "$wt" "${tests[@]}"
  fi
done <<EOF
$(printf '%s\n' "$LIST" | sed 1d)
$(printf '%s\n' "$LIST" | sed -n 1p)
EOF

# git은 프로젝트 폴더(주 worktree)를 목록 맨 앞에 준다. 위에서 그 줄만 맨 뒤로 옮겼다.
summary="${failed:+ 통과하지 못함:$failed.}${unknown:+ 변경을 확인하지 못함:$unknown.}${passed:+ 통과:$passed.}"
summary="$summary${skipped:+ 건너뜀:$skipped ($skip_why).}${late:+ 시간이 모자라 건너뜀:$late.}"
if [ -n "$passed$failed" ] && [ ! -x "$MEMGUARD" ]; then
  summary="$summary memguard가 없어($MEMGUARD) 메모리 보호 없이 워커 2개로만 제한해 돌렸다."
fi

if [ -n "$failed$unknown" ]; then
  echo "[테스트 훅]$summary" >&2
  cat "$REPORT" >&2
  exit 1
fi
cat "$REPORT" >&2
[ -z "$summary" ] || notice "[테스트 훅]$summary"
exit 0

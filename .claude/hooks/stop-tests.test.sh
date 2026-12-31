#!/usr/bin/env bash
# stop-tests.sh 확인. 가짜 저장소와 가짜 gradlew, memguard로 "어느 worktree에서 무엇을 돌리나"만 본다(Gradle은 돌지 않는다).
# 사용: bash .claude/hooks/stop-tests.test.sh   (종료 코드 0 통과, 1 실패)
set -u

HOOK="$(cd "$(dirname "$0")" && pwd)/stop-tests.sh"
ROOT=$(mktemp -d "${TMPDIR:-/tmp}/stop-tests-test.XXXXXX") || exit 1
trap 'rm -rf "$ROOT"' EXIT
export CALLS="$ROOT/calls" MEMGUARD_BIN="$ROOT/memguard"
export GIT_CONFIG_GLOBAL=/dev/null GIT_AUTHOR_NAME=t GIT_AUTHOR_EMAIL=t@example.invalid
export GIT_COMMITTER_NAME=t GIT_COMMITTER_EMAIL=t@example.invalid
bad=0

cat >"$MEMGUARD_BIN" <<'EOS'
#!/usr/bin/env bash
if [ "${MEMGUARD_WAIT_SEC:-}" != 60 ]; then echo "MEMGUARD_WAIT_SEC=${MEMGUARD_WAIT_SEC:-}" >>"$CALLS"; fi
if [ -n "${BUSY:-}" ]; then echo "busy ${PWD##*/}" >>"$CALLS"; echo "memguard: busy reason"; exit 75; fi
shift
exec "$@"
EOS
chmod +x "$MEMGUARD_BIN"

git init -q --bare "$ROOT/remote.git"
git init -q -b main "$ROOT/main"
cd "$ROOT/main" || exit 1
mkdir -p common course notification app geekchat docs gradle/wrapper buildSrc
echo a >gradle/wrapper/p.properties; echo a >gradle/libs.versions.toml; echo a >buildSrc/A.kts
for d in common course notification app geekchat docs; do echo a >"$d/A.java"; done
# 표준 입력을 읽는다. 훅이 입력을 막지 않으면 worktree 목록을 먹어 뒤 worktree가 빠진다
cat >gradlew <<'EOS'
#!/usr/bin/env bash
cat >/dev/null
echo "${PWD##*/} $*" >>"$CALLS"
echo "gradle output"
if [ -f course/BROKEN ]; then echo "Execution failed for task ':course:test'."; exit "$(cat course/BROKEN)"; fi
EOS
chmod +x gradlew
git add -A && git commit -qm init && git remote add origin "$ROOT/remote.git" && git push -q origin main
git worktree add -q -b one ../wt-one && git worktree add -q -b two ../wt-two

G="-q --max-workers=2 --continue"
SSA=":common:test :course:test :notification:test :app:test"
CHAT=":geekchat:app:test :geekchat:websocket:test :geekchat:ai:test"

# check <이름> <기대 종료 코드> <기대 호출> <요약 전문>
# 0이면 stdout이 요약 JSON 한 줄이거나(요약이 비면) 없어야 하고, 1이면 stdout은 비고 stderr 첫 줄이 요약이어야 한다.
check() {
  local out first rc calls want=''
  : >"$CALLS"
  out=$(CLAUDE_PROJECT_DIR="${DIR:-$ROOT/main}" "$BASH" "$HOOK" 2>"$ROOT/err" </dev/null)
  rc=$?
  calls=$(cat "$CALLS")
  first=$(head -n 1 "$ROOT/err")
  if [ "$2" = 0 ]; then
    [ -z "$4" ] || want="{\"systemMessage\": \"$4\"}"
    first=$4 # 성공 때 stderr는 디버그 로그라 첫 줄을 보지 않는다
  fi
  if [ "$rc" = "$2" ] && [ "$calls" = "$3" ] && [ "$out" = "$want" ] && [ "$first" = "$4" ]; then
    echo "PASS $1"
  else
    bad=1
    printf 'FAIL %s\n  rc=%s\n  calls=%s\n  stdout=%s\n  stderr 첫 줄=%s\n' "$1" "$rc" "$calls" "$out" "$(head -n 1 "$ROOT/err")"
  fi
}

reset() {
  local w
  for w in main wt-one wt-two; do
    git -C "$ROOT/$w" reset -q --hard origin/main && git -C "$ROOT/$w" clean -qfd
  done
}

check "변경이 없으면 돌리지 않고 조용하다" 0 "" ""

echo b >"$ROOT/wt-one/course/A.java"
check "커밋하지 않은 변경은 그 worktree에서 돈다(프로젝트 폴더가 아니다)" 0 "wt-one $G $SSA" "[테스트 훅] 통과: wt-one."

git -C "$ROOT/wt-one" commit -qam local
check "push하지 않은 커밋도 본다" 0 "wt-one $G $SSA" "[테스트 훅] 통과: wt-one."

git -C "$ROOT/wt-one" push -q origin one
check "push한 커밋은 CI 몫이라 돌리지 않는다" 0 "" ""

for f in common/A.java notification/A.java app/A.java buildSrc/A.kts gradle/libs.versions.toml; do
  reset
  echo b >"$ROOT/wt-one/$f"
  check "$f 변경은 SSA 테스트" 0 "wt-one $G $SSA" "[테스트 훅] 통과: wt-one."
done
for f in gradle/wrapper/p.properties build.gradle.kts settings.gradle.kts; do
  reset
  echo b >"$ROOT/wt-one/$f"
  check "$f 변경은 양쪽 테스트" 0 "wt-one $G $SSA $CHAT" "[테스트 훅] 통과: wt-one."
done

reset
echo b >"$ROOT/main/course/A.java"
echo new >"$ROOT/wt-one/notification/New.java"
echo b >"$ROOT/wt-two/geekchat/A.java"
ALL="wt-one $G $SSA
wt-two $G $CHAT
main $G $SSA"
check "변경이 있는 worktree는 모두, 각자 바뀐 쪽만, 프로젝트 폴더는 마지막" 0 "$ALL" "[테스트 훅] 통과: wt-one wt-two main."

export BUSY=1
check "바쁘면 한 번만 기다리고 나머지도 건너뜀으로 알린다" 0 "busy wt-one" \
  "[테스트 훅] 건너뜀: wt-one wt-two main (memguard: busy reason)."
unset BUSY

export STOP_TESTS_BUDGET_SEC=0
check "시간이 모자라면 시작하지 않고 알린다" 0 "" "[테스트 훅] 시간이 모자라 건너뜀: wt-one wt-two main."
unset STOP_TESTS_BUDGET_SEC

echo 2 >"$ROOT/wt-one/course/BROKEN"
check "실패는 1로 끝나고 폴더와 작업 이름이 나온다(2는 Stop을 막으므로 내지 않는다)" 1 "$ALL" \
  "[테스트 훅] 통과하지 못함: wt-one(exit 2, :course:test). 통과: wt-two main."
grep -q "gradle output" "$ROOT/err" || { bad=1; echo "FAIL 실패하면 Gradle 출력도 stderr에 남는다"; }

MEMGUARD_BIN="$ROOT/none" check "memguard가 없어도 돌리고, 실패에도 그 사실을 적는다" 1 "$ALL" \
  "[테스트 훅] 통과하지 못함: wt-one(exit 2, :course:test). 통과: wt-two main. memguard가 없어($ROOT/none) 메모리 보호 없이 워커 2개로만 제한해 돌렸다."

reset
echo x >"$ROOT/wt-one/docs/x.txt"
echo x >"$ROOT/wt-one/course/NOTE.md"
check "문서만 바뀌면 돌리지 않는다" 0 "" ""

reset
echo b >"$ROOT/wt-two/app/A.java"
mv "$ROOT/wt-one/.git" "$ROOT/wt-one.git.bak"
echo broken >"$ROOT/wt-one/.git"
check "변경을 확인하지 못하면 통과로 세지 않는다" 1 "wt-two $G $SSA" "[테스트 훅] 변경을 확인하지 못함: wt-one. 통과: wt-two."
mv "$ROOT/wt-one.git.bak" "$ROOT/wt-one/.git"

rm -rf "$ROOT/wt-one"
check "폴더를 지운 worktree는 건너뛴다" 0 "wt-two $G $SSA" "[테스트 훅] 통과: wt-two."

mkdir "$ROOT/plain"
DIR="$ROOT/plain" check "저장소가 아니면 첫 줄에 이유를 적는다" 1 "" "[테스트 훅] worktree 목록을 읽지 못해 테스트하지 않았다"
DIR="$ROOT/missing" check "프로젝트 폴더가 없으면 첫 줄에 이유를 적는다" 1 "" "[테스트 훅] 프로젝트 폴더에 들어가지 못해 테스트하지 않았다"

exit "$bad"

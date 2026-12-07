#!/bin/sh
# Validate fail-closed behavior without changing the machine's cgroups.
set -eu
root="$(cd "$(dirname "$0")/../.." && pwd)"
scratch="$(mktemp -d)"
trap 'rm -rf -- "$scratch"' EXIT
sed '/^BUILD_COMPONENTS=""/,$d' "$root/deploy/build-release-from-source.sh" > "$scratch/definitions"
. "$scratch/definitions"
if write_and_verify "$scratch/cpu.max" '75000 100000' 2>"$scratch/error"; then exit 1; fi
grep -F "$scratch/cpu.max" "$scratch/error" >/dev/null
printf 'max 100000\n' > "$scratch/cpu.max"
write_and_verify "$scratch/cpu.max" '75000 100000'
test "$(cat "$scratch/cpu.max")" = '75000 100000'
test "$(cpu_quota_percent 761)" = '76.1%'
# Cleanup of a failed isolation attempt must never release the paused payload.
sh -c 'kill -STOP "$$"; touch "$1"' stage "$scratch/unsafe" &
worker=$!
wait_for_stopped_process "$worker"
ACTIVE_HOST_PID="$worker"
cleanup_active_stage
wait "$worker" 2>/dev/null || :
test ! -e "$scratch/unsafe"
printf '%s\n' 'PASS host cgroup validation and pre-execution cleanup'

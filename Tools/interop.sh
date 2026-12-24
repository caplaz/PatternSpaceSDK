#!/bin/bash
# Runs the Swift client against the Kotlin server and the other way round. Needs Swift and JDK 17 or later.
set -euo pipefail
cd "$(dirname "$0")/.."

swift build --package-path Tools/ContractFixtures --product SDKInterop
swift=$(swift build --package-path Tools/ContractFixtures --show-bin-path)/SDKInterop
classpath=$(cd kotlin && ./gradlew -q :sdk-server:interopClasspath | tail -1)
kotlin=(java -cp "$classpath" com.patternspace.sdk.server.InteropMainKt)

work=$(mktemp -d)
host=
trap '[ -z "$host" ] || kill "$host" 2>/dev/null || true; rm -rf "$work"' EXIT

# run <port> <host command...> -- <client command...>
run() {
  local port=$1 server=() i
  shift
  while [ "$1" != -- ]; do server+=("$1"); shift; done
  shift
  mkfifo "$work/stdin"
  "${server[@]}" host "$port" <"$work/stdin" >"$work/log" 2>&1 &
  host=$!
  exec 3>"$work/stdin" # The host serves until this closes.
  for ((i = 0; i < 100; i++)); do grep -q '^ready' "$work/log" && break; sleep 0.1; done
  grep -q '^ready' "$work/log" || { echo "FAIL the host did not start:"; cat "$work/log"; exit 1; }
  "$@" client "$port" 3>&- | tee -a "$work/passed" || { cat "$work/log"; exit 1; }
  exec 3>&-
  wait "$host"
  host=
  rm "$work/stdin"
}

free_port() { python3 -c 'import socket; s = socket.socket(); s.bind(("", 0)); print(s.getsockname()[1])'; }

run "$(free_port)" "${kotlin[@]}" -- "$swift"
run "$(free_port)" "$swift" -- "${kotlin[@]}"
[ "$(grep -c '^PASS' "$work/passed")" = 20 ] || { echo "FAIL expected 20 cases"; exit 1; }

#!/bin/bash
# Prints which CI jobs a change needs, as "swift=true" lines. Without a usable base commit, all of them.
#   ci-changes.sh <base commit>
set -euo pipefail
swift=false kotlin=false both=false
if files=$(git diff --name-only --no-renames "$1" HEAD 2>/dev/null); then
  while IFS= read -r file; do
    case $file in
      .github/workflows/ci.yml | Tools/ci-changes.sh) swift=true kotlin=true both=true ;;
      swift/* | Package.swift) swift=true both=true ;;
      # The Kotlin tests read the fixtures.
      kotlin/* | contract-fixtures/*) kotlin=true both=true ;;
      Tools/kotlin-consumer/*) kotlin=true ;;
      Tools/ContractFixtures/* | Tools/interop.sh | Tools/test-parity*) both=true ;;
    esac
  done <<<"$files"
else
  swift=true kotlin=true both=true
fi
printf '%s\n' "swift=$swift" "kotlin=$kotlin" "both=$both"

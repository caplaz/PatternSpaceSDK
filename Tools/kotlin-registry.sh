#!/bin/bash
# Reads GitHub Packages. Needs GITHUB_ACTOR and GITHUB_TOKEN (read:packages).
#   kotlin-registry.sh list <version>            print each module and whether it is published
#   kotlin-registry.sh absent <version>          fail unless no module is published
#   kotlin-registry.sh verify <version> <dir>    compare published JARs with <dir>/<module>.jar
set -euo pipefail
command=$1 version=$2
modules=(sdk-core sdk-server sdk-client)
base=https://maven.pkg.github.com/caplaz/PatternSpaceSDK/com/caplaz/patternspace

get() { curl -sSL --retry 3 -u "$GITHUB_ACTOR:$GITHUB_TOKEN" -o "$2" -w '%{http_code}' "$base/$1"; }

for module in "${modules[@]}"; do
  case $command in
    list | absent)
      status=$(get "$module/$version/$module-$version.pom" /dev/null)
      case $status in
        200) echo "$module $version published"; [ "$command" = list ] || exit 1 ;;
        404) echo "$module $version not published" ;;
        *) echo "$module $version: unexpected answer $status" >&2; exit 1 ;;
      esac ;;
    verify)
      file=$(mktemp)
      status=$(get "$module/$version/$module-$version.jar" "$file")
      [ "$status" = 200 ] || { echo "$module $version: unexpected answer $status" >&2; exit 1; }
      cmp "$file" "$3/$module.jar"
      echo "$module $version matches the tested build" ;;
    *) echo "unknown command: $command" >&2; exit 2 ;;
  esac
done

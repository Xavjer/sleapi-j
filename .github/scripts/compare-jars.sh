#!/usr/bin/env bash
# Compares the entries and manifests of the Tycho jars (5.1.8 baseline) with the Gradle jars (P1.1).
# Every difference must be listed, with its reason, in jar-differences.txt next to this script:
#   <jar name> <+|-> <entry regex> # reason
# '+' only in the Gradle jar, '-' only in the Tycho jar. Unlisted differences fail the job.
set -euo pipefail
tycho="$1"
gradle="$2"
allow="$(dirname "$0")/jar-differences.txt"
work="$(mktemp -d)"
status=0

manifest() {
  unzip -p "$1" META-INF/MANIFEST.MF | tr -d '\r' | awk '/^ / { line = line substr($0, 2); next } { if (line != "") print line; line = $0 } END { if (line != "") print line }' | sort
}

for t in "$tycho"/*/target/*.jar; do
  name="$(basename "$t")"
  g="$(find "$gradle" -name "$name" | head -1)"
  echo "=== $name"
  if [ -z "$g" ]; then
    echo "missing in the Gradle build"
    status=1
    continue
  fi
  unzip -Z1 "$t" | grep -v '/$' | sort > "$work/t"
  unzip -Z1 "$g" | grep -v '/$' | sort > "$work/g"
  { comm -13 "$work/t" "$work/g" | sed 's/^/+ /'; comm -23 "$work/t" "$work/g" | sed 's/^/- /'; } > "$work/d"
  echo "entries: $(wc -l < "$work/t") Tycho, $(wc -l < "$work/g") Gradle, $(wc -l < "$work/d") different"
  while read -r sign entry; do
    if ! grep -v '^#' "$allow" | awk -v j="$name" -v s="$sign" '$1 == j && $2 == s { print $3 }' \
         | while read -r rx; do [[ "$entry" =~ ^$rx$ ]] && echo yes; done | grep -q yes; then
      echo "  unexplained: $sign $entry"
      status=1
    fi
  done < "$work/d"
  echo "manifest:"
  diff <(manifest "$t") <(manifest "$g") | grep '^[<>]' | sed 's/^</  Tycho: /; s/^>/  Gradle:/' || true
done
exit $status

#!/usr/bin/env bash
# Compares the entries and manifests of the Tycho jars (5.1.8 baseline) with the Gradle jars (P1.1).
# Every difference must be listed, with its reason, in jar-differences.txt next to this script:
#   <jar name> <+|-> <entry regex> # reason
#   <jar name> missing             # reason (no Gradle counterpart)
# '+' only in the Gradle jar, '-' only in the Tycho jar. Unlisted differences fail the job.
# Classes only javac emits for switches on enums (Outer$1 holding $SwitchMap$ arrays; the Eclipse
# compiler used by Tycho keeps that table in a synthetic method instead) are recognised with javap.
set -euo pipefail
tycho="$1"
gradle="$2"
allow="$(dirname "$0")/jar-differences.txt"
work="$(mktemp -d)"
status=0

manifest() {
  unzip -p "$1" META-INF/MANIFEST.MF | tr -d '\r' | awk '/^ / { line = line substr($0, 2); next } { if (line != "") print line; line = $0 } END { if (line != "") print line }' | sort
}

# true if the class only holds javac's enum switch tables
switch_map() {
  local fields
  fields="$(javap -p "$1" | grep -E '^\s+static final int\[\]' || true)"
  [ -n "$fields" ] && ! javap -p "$1" | grep -E '^\s+(static )?[a-zA-Z_.<>\[\], ]+ [A-Za-z_$][A-Za-z0-9_$]*;$' \
      | grep -v '\$SwitchMap\$' | grep -q .
}

for t in "$tycho"/*/target/*.jar; do
  name="$(basename "$t")"
  g="$(find "$gradle" -name "$name" | head -1)"
  echo "=== $name"
  if [ -z "$g" ]; then
    if grep -v '^#' "$allow" | awk -v j="$name" '$1 == j && $2 == "missing"' | grep -q .; then
      echo "no Gradle counterpart (listed)"
    else
      echo "  unexplained: missing in the Gradle build"
      status=1
    fi
    continue
  fi
  unzip -Z1 "$t" | grep -v '/$' | sort > "$work/t"
  unzip -Z1 "$g" | grep -v '/$' | sort > "$work/g"
  { comm -13 "$work/t" "$work/g" | sed 's/^/+ /'; comm -23 "$work/t" "$work/g" | sed 's/^/- /'; } > "$work/d"
  echo "entries: $(wc -l < "$work/t") Tycho, $(wc -l < "$work/g") Gradle, $(wc -l < "$work/d") different"
  rm -rf "$work/classes" && mkdir "$work/classes" && unzip -q "$g" -d "$work/classes"
  while read -r sign entry; do
    if [ "$sign" = "+" ] && [[ "$entry" =~ \$[0-9]+\.class$ ]] && switch_map "$work/classes/$entry"; then
      continue
    fi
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

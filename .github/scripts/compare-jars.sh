#!/usr/bin/env bash
# Compares the entries and manifests of the Tycho jars (5.1.8 baseline) with the Gradle jars (P1.1).
# Every difference must be listed, with its reason, in jar-differences.txt next to this script:
#   <jar name> <+|-> <entry regex> # reason
#   <jar name> missing             # reason (no Gradle counterpart)
#   <jar name> merged <Gradle jar> # reason (the Tycho jar's content is part of that Gradle jar, P1.1b)
# '+' only in the Gradle jar, '-' only in the Tycho jar(s); entries are matched per Gradle jar.
# Unlisted differences fail the job. Helper classes only javac emits (see javac_synthetic) are
# recognised with javap.
set -euo pipefail
tycho="$1"
gradle="$2"
here="$(dirname "$0")"
allow="$here/jar-differences.txt"
work="$(mktemp -d)"
status=0

manifest() {
  unzip -p "$1" META-INF/MANIFEST.MF | tr -d '\r' | awk '/^ / { line = line substr($0, 2); next } { if (line != "") print line; line = $0 } END { if (line != "") print line }' | sort
}

# true for helper classes only javac emits: the switch table of a switch on an enum (Outer$1 with
# $SwitchMap$ arrays) and the empty tag class of a private constructor called from the outer class
# (before nest mates, Java 11). The Eclipse compiler used by Tycho emits neither.
javac_synthetic() {
  local body
  body="$(javap -p "$1" 2>/dev/null | sed '1,/{$/d; /^}$/d')"
  [ -z "$body" ] && return 0
  ! grep -vE '^\s+static final int\[\] \$SwitchMap\$[A-Za-z0-9_$]+;$|^\s+static \{\};$' <<< "$body" | grep -q .
}

# true if jar-differences.txt lists the difference: listed <jar> <sign> <entry>
listed() {
  local rx
  while read -r rx; do
    [[ "$3" =~ ^$rx$ ]] && return 0
  done < <(grep -v '^#' "$allow" | awk -v j="$1" -v s="$2" '$1 == j && $2 == s { print $3 }')
  return 1
}

# Gradle jar that holds the content of a Tycho jar: its own name unless listed as merged
target_of() {
  local merged
  merged="$(grep -v '^#' "$allow" | awk -v j="$1" '$1 == j && $2 == "merged" { print $3 }')"
  echo "${merged:-$1}"
}

# Tycho jars grouped by the Gradle jar that holds their content
declare -A sources
for t in "$tycho"/*/target/*.jar; do
  target="$(target_of "$(basename "$t")")"
  sources[$target]="${sources[$target]:-} $t"
done

for name in $(printf '%s\n' "${!sources[@]}" | sort); do
  read -r -a group <<< "${sources[$name]}"
  echo "=== $name"
  if [ "${#group[@]}" -gt 1 ]; then
    echo "holds:$(for t in "${group[@]}"; do printf ' %s' "$(basename "$t")"; done)"
  fi
  g="$(find "$gradle" -name "$name" | head -1)"
  if [ -z "$g" ]; then
    if listed "$name" missing ".*"; then
      echo "no Gradle counterpart (listed)"
    else
      echo "  unexplained: missing in the Gradle build"
      status=1
    fi
    continue
  fi
  for t in "${group[@]}"; do unzip -Z1 "$t"; done | grep -v '/$' | sort -u > "$work/t"
  unzip -Z1 "$g" | grep -v '/$' | sort > "$work/g"
  { comm -13 "$work/t" "$work/g" | sed 's/^/+ /'; comm -23 "$work/t" "$work/g" | sed 's/^/- /'; } > "$work/d"
  echo "entries: $(wc -l < "$work/t") Tycho, $(wc -l < "$work/g") Gradle, $(wc -l < "$work/d") different"
  rm -rf "$work/classes" && mkdir "$work/classes" && unzip -q "$g" -d "$work/classes"
  while read -r sign entry; do
    if [ "$sign" = "+" ] && [[ "$entry" =~ \$[0-9]+\.class$ ]] && javac_synthetic "$work/classes/$entry"; then
      continue
    fi
    if ! listed "$name" "$sign" "$entry"; then
      echo "  unexplained: $sign $entry"
      status=1
    fi
  done < "$work/d"
  # P1.3: bnd computes the manifest; the exported packages must be those of 5.1.8
  exports="$(diff <(for t in "${group[@]}"; do "$here/manifest-header.py" "$t" Export-Package; done | sort -u) \
                  <("$here/manifest-header.py" "$g" Export-Package | sort -u) || true)"
  if [ -n "$exports" ]; then
    echo "  unexplained: Export-Package differs"
    echo "$exports" | sed 's/^/    /'
    status=1
  fi
  echo "manifest (informative):"
  if [ "${#group[@]}" -gt 1 ]; then
    manifest "$g" | sed 's/^/  Gradle: /'
  else
    diff <(manifest "${group[0]}") <(manifest "$g") | grep '^[<>]' | sed 's/^</  Tycho: /; s/^>/  Gradle:/' || true
  fi
done
exit $status

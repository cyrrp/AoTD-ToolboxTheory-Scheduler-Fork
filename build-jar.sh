#!/usr/bin/env bash
set -euo pipefail
shopt -s nullglob
repo=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
root=${STARSECTOR_ROOT:-"$repo/../.."}
core="$root/starsector-core"
[[ -d $core ]] || core=$root
mods=${MODS_ROOT:-"$root/mods"}

fail() { printf '%s\n' "$*" >&2; exit 1; }
version=$(javac -version)
[[ $version == 'javac 17' || $version == 'javac 17.'* ]] || fail "JDK 17 required, found $version"
core=$(cd -- "$core" && pwd)
[[ ! -d $mods ]] || mods=$(cd -- "$mods" && pwd)
classpath=()
for name in starfarer.api starfarer_obf fs.common_obf lwjgl lwjgl_util log4j-1.2.9 json xstream-1.4.10; do
    [[ -f $core/$name.jar ]] || fail "Missing $core/$name.jar"
    classpath+=("$core/$name.jar")
done
[[ -z ${DEPS_DIR:-} || -d $DEPS_DIR ]] || fail "Missing DEPS_DIR: $DEPS_DIR"
if [[ -n ${DEPS_DIR:-} ]]; then DEPS_DIR=$(cd -- "$DEPS_DIR" && pwd); fi
for name in LazyLib ashlib bmo Vok AodCapitals ExerelinCore HMI; do
    matches=()
    if [[ -n ${DEPS_DIR:-} ]]; then
        [[ ! -f $DEPS_DIR/$name.jar ]] || matches+=("$DEPS_DIR/$name.jar")
        matches+=("$DEPS_DIR"/*-"$name.jar")
    fi
    if (( ${#matches[@]} == 0 )); then matches=("$mods"/*/jars/"$name.jar"); fi
    (( ${#matches[@]} == 1 )) || fail "Expected one $name.jar in DEPS_DIR or installed mods, found ${#matches[@]}."
    classpath+=("${matches[0]}")
done
classpath_arg=$(IFS=:; printf '%s' "${classpath[*]}")

if command -v cygpath >/dev/null 2>&1; then classpath_arg=$(cygpath -wp "$classpath_arg"); fi

cd "$repo"
mkdir -p .build
build=$(mktemp -d .build/jar-XXXXXXXX)
trap 'rm -rf -- "$build"' EXIT
mkdir "$build/classes"
find src -type f -name '*.java' | LC_ALL=C sort | sed 's/.*/"&"/' > "$build/sources.args"
javac -J-Dfile.encoding=UTF-8 -encoding UTF-8 --release 17 -proc:none -sourcepath "$build/classes" \
    -classpath "$classpath_arg" -d "$build/classes" "@$build/sources.args"
jar --create --file "$build/AoTDToolboxTheory.jar" --no-manifest \
    --date=2000-01-01T00:00:00Z -C "$build/classes" .
mv -f -- "$build/AoTDToolboxTheory.jar" jars/AoTDToolboxTheory.jar
printf 'Compiled %d sources with %s into jars/AoTDToolboxTheory.jar\n' "$(wc -l < "$build/sources.args")" "$version"

#!/bin/sh
# Compiles Corbelwork with a plain JDK 21 (javac and jar); no other tools and no downloads.
#   ./build.sh               build out/corbelwork.jar
#   ./build.sh test [name]   build, then run the test suite (optionally only tests whose name contains <name>)
#   ./build.sh planted       build, then check that the test suite catches every planted bug
#   ./build.sh clean
set -eu
cd "$(dirname "$0")"
BIN="${JAVA_HOME:+$JAVA_HOME/bin/}"
OUT=out
if [ "${1:-}" = clean ]; then rm -rf "$OUT"; exit 0; fi
rm -rf "$OUT/classes" "$OUT/tests"
mkdir -p "$OUT/classes"
find src -name '*.java' | sort > "$OUT/sources"
"${BIN}javac" --release 21 -Xlint:all,-serial -Werror -d "$OUT/classes" @"$OUT/sources"
printf 'Main-Class: corbelwork.cli.Main\n' > "$OUT/manifest"
"${BIN}jar" cfm "$OUT/corbelwork.jar" "$OUT/manifest" -C "$OUT/classes" .
case "${1:-}" in
  test|planted)
    mkdir -p "$OUT/tests"
    find test -name '*.java' | sort > "$OUT/test-sources"
    "${BIN}javac" --release 21 -Xlint:all,-serial -Werror -cp "$OUT/classes" -d "$OUT/tests" @"$OUT/test-sources"
    MAIN=Tests; [ "$1" = planted ] && MAIN=Planted
    shift
    exec "${BIN}java" -XX:+UseSerialGC -Xss16m -ea -cp "$OUT/classes:$OUT/tests" "corbelwork.test.$MAIN" "$@" ;;
  ""|build) echo "built $OUT/corbelwork.jar" ;;
  *) echo "unknown command: $1" >&2; exit 2 ;;
esac

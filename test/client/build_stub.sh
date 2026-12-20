#!/bin/sh
# Compiles the mod's client against small Minecraft stubs (test/stubs, no game needed) plus the layout
# tests in test/client. Uses a stand-in Icons (test/client/stubicons) because the stubs have no item registry.
# Needs Brigadier's source in $BRIGADIER (default /home/claude/mojang/brigadier). Run a test with:
#   java -cp /tmp/cb262:gson.jar dev.sbflipper.client.UiTest
set -e
S=$(cd "$(dirname "$0")/../.." && pwd)
OUT=${OUT:-/tmp/cb262}
BRIGADIER=${BRIGADIER:-/home/claude/mojang/brigadier}
GSON=${GSON:-/opt/gradle/lib/gson-2.10.jar}
rm -rf "$OUT" && mkdir -p "$OUT"
SRC=$(find "$S/src/main/java" "$S/src/compat/v26_2/java" -name '*.java' ! -name Icons.java)
STUBS=$(find "$S/test/stubs" -name '*.java')
BRIG=$(find "$BRIGADIER/src/main/java" -name '*.java')
TESTS=$(find "$S/test/client" -name '*.java')
javac -nowarn -encoding UTF-8 -proc:none -cp "$GSON" -d "$OUT" $SRC $STUBS $BRIG $TESTS
cp -r "$S/src/main/resources/assets" "$OUT/"

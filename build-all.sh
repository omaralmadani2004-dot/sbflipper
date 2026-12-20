#!/usr/bin/env sh
# Builds the mod for every Minecraft version in versions/. Jars land in dist/.
set -e
cd "$(dirname "$0")"
for f in versions/*.properties; do
  v=$(basename "$f" .properties)
  echo "=== Building for Minecraft $v"
  ./gradlew build -Pmc="$v"
done
ls -1 dist

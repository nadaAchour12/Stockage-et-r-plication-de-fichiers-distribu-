#!/usr/bin/env bash
# Compilation SANS Maven (JDK 17+ requis) : produit les JAR exécutables dans ./dist
set -euo pipefail
cd "$(dirname "$0")/.."
rm -rf build dist && mkdir -p build/classes dist
javac -encoding UTF-8 -d build/classes $(find common metadata storage client -path '*/src/main/java/*' -name '*.java')
for spec in "metadata-server:dfs.metadata.MetadataServer" "storage-node:dfs.storage.StorageNode" "dfs-client:dfs.client.DfsCli"; do
  jar_name="${spec%%:*}"; main="${spec##*:}"
  jar --create --file "dist/${jar_name}.jar" --main-class "$main" -C build/classes .
done
echo "JAR générés dans $(pwd)/dist :"; ls -1 dist

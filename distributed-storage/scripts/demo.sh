#!/usr/bin/env bash
# Démo complète : envoi, état, panne d'un nœud, auto-guérison, téléchargement et vérification d'intégrité.
set -euo pipefail
cd "$(dirname "$0")/.."
CLI="java -jar dist/dfs-client.jar --user alice"
head -c 20000000 /dev/urandom > run/demo.bin        # 20 Mo => 5 blocs de 4 Mio
$CLI mkdir /demo
$CLI put run/demo.bin /demo/demo.bin
$CLI stat /demo/demo.bin
echo "--- Panne brutale de node2 ---"
scripts/kill-node.sh node2
sleep 16                                            # timeout 10 s + cycle de réplication
$CLI status
$CLI get /demo/demo.bin run/demo.out
cmp run/demo.bin run/demo.out && echo "OK : fichier identique après panne"

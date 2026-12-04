#!/usr/bin/env bash
# Démarre en local : 1 serveur de métadonnées + 3 nœuds de stockage (ports TCP 9001-9003).
# Les journaux sont écrits dans ./run/logs ; arrêt avec scripts/stop-cluster.sh
set -euo pipefail
cd "$(dirname "$0")/.."
[ -f dist/metadata-server.jar ] || scripts/build.sh
mkdir -p run/logs run/data
echo "Démarrage du serveur de métadonnées…"
nohup java -jar dist/metadata-server.jar --port 1099 --data run/metadata --replication 2 \
      --block-size 4194304 --timeout 10000 > run/logs/metadata.log 2>&1 &
echo $! > run/metadata.pid
sleep 2
for i in 1 2 3; do
  nohup java -jar dist/storage-node.jar --id node$i --port 900$i --data run/data/node$i \
        --meta localhost:1099 > run/logs/node$i.log 2>&1 &
  echo $! > run/node$i.pid
done
sleep 2
echo "Cluster démarré. Exemple :  java -jar dist/dfs-client.jar --user alice status"

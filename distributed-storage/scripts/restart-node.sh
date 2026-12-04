#!/usr/bin/env bash
# Relance un nœud après panne (mêmes données) : ./scripts/restart-node.sh 2   (→ node2, port 9002)
cd "$(dirname "$0")/.."
i=$1
nohup java -jar dist/storage-node.jar --id node$i --port 900$i --data run/data/node$i \
      --meta localhost:1099 >> run/logs/node$i.log 2>&1 &
echo $! > run/node$i.pid && echo "node$i relancé"

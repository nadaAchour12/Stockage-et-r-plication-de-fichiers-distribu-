#!/usr/bin/env bash
# Simule une panne brutale : ./scripts/kill-node.sh node2
cd "$(dirname "$0")/.."
kill -9 "$(cat run/$1.pid)" && echo "$1 tué (kill -9) ; regardez run/logs/metadata.log"

#!/usr/bin/env bash
set -euo pipefail
JAR=backend/target/crossnet-transfer-1.0.0.jar
SSH_OPTS="-o StrictHostKeyChecking=accept-new -o ConnectTimeout=10"
for BE in "${BE1:-192.168.113.105}" "${BE2:-192.168.113.106}"; do
  echo "==> deploy backend to $BE"
  scp $SSH_OPTS "$JAR" "root@$BE:/opt/crossnet/app.jar"
  ssh $SSH_OPTS "root@$BE" 'systemctl enable crossnet-backend >/dev/null 2>&1; systemctl restart crossnet-backend'
done
echo "backend deployed"
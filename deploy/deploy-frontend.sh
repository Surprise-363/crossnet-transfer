#!/usr/bin/env bash
set -euo pipefail
SSH_OPTS="-o StrictHostKeyChecking=accept-new -o ConnectTimeout=10"
for FE in "${FE1:-192.168.113.103}" "${FE2:-192.168.113.104}"; do
  echo "==> deploy frontend to $FE"
  ssh $SSH_OPTS "root@$FE" 'mkdir -p /opt/crossnet/web && rm -rf /opt/crossnet/web/assets'
  scp $SSH_OPTS -r frontend/dist/. "root@$FE:/opt/crossnet/web/"
  ssh $SSH_OPTS "root@$FE" 'setsebool -P httpd_can_network_connect 1 >/dev/null 2>&1 || true; nginx -t && systemctl reload nginx'
done
echo "frontend deployed"
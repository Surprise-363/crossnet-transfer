#!/usr/bin/env bash
set -euo pipefail
fail=0
for FE in "${FE1:-192.168.113.103}" "${FE2:-192.168.113.104}"; do
  code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "http://$FE/" || true)
  echo "FE $FE / -> $code"
  [ "$code" = "200" ] || fail=1
  api=$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "http://$FE/api/auth/me" || true)
  echo "FE $FE /api/auth/me -> $api (expect 401)"
  [ "$api" = "401" ] || fail=1
done
for BE in "${BE1:-192.168.113.105}" "${BE2:-192.168.113.106}"; do
  code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "http://$BE:8080/api/auth/me" || true)
  echo "BE $BE:8080 /api/auth/me -> $code (expect 401)"
  [ "$code" = "401" ] || fail=1
done
exit $fail
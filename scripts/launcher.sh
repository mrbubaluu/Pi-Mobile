#!/usr/bin/env bash
# Called by the per-user launcher from the deployed server directory.
set -euo pipefail
case "${1:-}" in
  pair|profile|devices) exec node main.mjs "$1" ;;
  revoke)
    if [[ $# != 2 ]]; then echo 'Uso: pi-mobile revoke <id> | pi-mobile revoke --all' >&2; exit 1; fi
    node main.mjs revoke "$2"
    systemctl --user kill --kill-whom=main -s USR1 pi-mobile.service
    ;;
  *) echo 'pi-mobile profile | pair | devices | revoke <id> | revoke --all' >&2; exit 1 ;;
esac

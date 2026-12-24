#!/usr/bin/env bash
set -euo pipefail
umask 077
dir="${PI_MOBILE_HOME:-$HOME/.config/pi-mobile}"
mkdir -p "$dir"
cd "$dir"
if [[ ! -f config.json ]]; then
  ip=$(tailscale ip -4 | head -1)
  [[ $ip =~ ^100\.[0-9]+\.[0-9]+\.[0-9]+$ ]]
  if [[ $# -eq 0 ]]; then
    mkdir -p "$HOME/workbench"
    set -- "$HOME/workbench"
  fi
  node --input-type=module - "$ip" "$(command -v pi)" "$@" <<'JS'
import {realpathSync, writeFileSync} from 'node:fs';
import {basename} from 'node:path';
const [host,pi,...paths] = process.argv.slice(2);
const projects = Object.fromEntries(paths.map(path=>[basename(path),realpathSync(path)]));
const dir = process.cwd();
const config = {host,port:8787,pi,projects,agentDir:process.env.HOME+'/.pi/agent',python:dir+'/voice/bin/python'};
writeFileSync('config.json',JSON.stringify(config,null,2));
JS
fi
ip=$(node -p "require('./config.json').host")
port=$(node -p "require('./config.json').port")
if [[ ! -e private.key ]]; then
  openssl req -new -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes \
    -keyout private.key -out cert.pem -days 3650 -subj '/CN=Pi Mobile' -addext "subjectAltName=IP:$ip"
fi
openssl x509 -in cert.pem -checkip "$ip" -noout | grep -q 'does match'
printf 'host=%s:%s\ncert=%s\n' "$ip" "$port" "$(openssl x509 -in cert.pem -outform DER | base64 -w0)" >client.properties
if [[ "${PI_SERVER_ONLY:-0}" != 1 && ! -e signing.p12 ]]; then
  openssl rand -hex 32 >signing-password
  keytool -genkeypair -keystore signing.p12 -storetype PKCS12 -alias mobile -keyalg RSA -keysize 3072 \
    -validity 12000 -dname 'CN=Pi Mobile Personal' -storepass:file signing-password
fi


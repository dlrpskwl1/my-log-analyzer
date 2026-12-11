#!/usr/bin/env bash
set -euo pipefail

printf 'Runner user: %s\n' "$(id -un)"
if id myla-service >/dev/null 2>&1; then
  echo 'myla-service exists on source host'
else
  echo 'myla-service is unavailable on source host'
fi
fluent=$(command -v fluent-bit || true)
if [[ -z "$fluent" && -x /opt/fluent-bit/bin/fluent-bit ]]; then
  fluent=/opt/fluent-bit/bin/fluent-bit
fi
if [[ -n "$fluent" ]]; then
  "$fluent" --version
else
  echo 'Fluent Bit not found in PATH or standard RPM path'
fi
for source in /var/log/gitlab/nginx/gitlab_access.log /var/log/gitlab/gitlab-rails/production_json.log; do
  if [[ -r "$source" ]]; then
    printf 'Readable by Runner: %s\n' "$source"
  else
    printf 'Unavailable to Runner: %s\n' "$source"
  fi
done
if [[ -v MLA_CA_CERT && -v MLA_SMOKE_RESOLVE && -v MLA_SMOKE_URL ]]; then
  curl --fail --silent --show-error --connect-timeout 5 --max-time 10 --proto '=https' \
    --cacert "$MLA_CA_CERT" --resolve "$MLA_SMOKE_RESOLVE" "$MLA_SMOKE_URL"
fi

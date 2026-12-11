#!/usr/bin/env bash
set -euo pipefail

action=${1:?Specify deploy or rollback}
: "${MLA_SSH_HOST:?Set the app server host}"
: "${MLA_SSH_PORT:?Set the SSH port}"
: "${MLA_SSH_KEY_B64:?Set the protected encoded deployment SSH key}"
: "${MLA_SSH_KNOWN_HOSTS:?Set the deployment SSH known_hosts file}"
: "${MLA_WEBAPPS_DIR:?Set the Tomcat Host appBase}"
: "${MLA_RELEASE_DIR:?Set the release store}"

[[ "$action" == deploy || "$action" == rollback ]]
[[ "$MLA_SSH_HOST" =~ ^[A-Za-z0-9.:-]+$ && "$MLA_SSH_PORT" =~ ^[0-9]+$ ]]
[[ "$MLA_WEBAPPS_DIR" =~ ^/[A-Za-z0-9_./-]+$ && "$MLA_RELEASE_DIR" =~ ^/[A-Za-z0-9_./-]+$ ]]
local_stage=$(mktemp -d)
trap 'rm -rf -- "$local_stage"' EXIT
umask 077
printf '%s' "$MLA_SSH_KEY_B64" | base64 --decode > "$local_stage/key"
ssh_opts=(-i "$local_stage/key" -p "$MLA_SSH_PORT" -o BatchMode=yes -o IdentitiesOnly=yes
  -o ConnectTimeout=8 -o ServerAliveInterval=10 -o ServerAliveCountMax=3
  -o StrictHostKeyChecking=yes -o "UserKnownHostsFile=$MLA_SSH_KNOWN_HOSTS")

if [[ "$action" == rollback ]]; then
  ssh "${ssh_opts[@]}" "myla-service@$MLA_SSH_HOST" \
    "MLA_WEBAPPS_DIR='$MLA_WEBAPPS_DIR' MLA_RELEASE_DIR='$MLA_RELEASE_DIR' bash -s -- rollback" \
    < "$(dirname "$0")/release.sh"
else
  candidate=${2:?Specify the verified WAR}
  cp -- "$candidate" "$local_stage/candidate.war"
  cp -- "$(dirname "$0")/release.sh" "$local_stage/release.sh"
  (cd "$local_stage" && sha256sum candidate.war > candidate.sha256)
  tar -C "$local_stage" -czf - release.sh candidate.war candidate.sha256 |
    ssh "${ssh_opts[@]}" "myla-service@$MLA_SSH_HOST" \
      "set -eu; stage=\$(mktemp -d); trap 'rm -rf -- \"\$stage\"' EXIT; cd \"\$stage\";
       tar -xzf -; sha256sum -c candidate.sha256;
       MLA_WEBAPPS_DIR='$MLA_WEBAPPS_DIR' MLA_RELEASE_DIR='$MLA_RELEASE_DIR' bash release.sh deploy candidate.war"
fi

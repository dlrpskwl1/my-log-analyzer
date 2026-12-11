#!/usr/bin/env bash
set -euo pipefail
umask 027

action=${1:?Specify deploy or rollback}
: "${MLA_WEBAPPS_DIR:?Set the Tomcat Host appBase}"
: "${MLA_RELEASE_DIR:?Set a persistent release directory outside webapps}"
webapps="$MLA_WEBAPPS_DIR"
live="$webapps/myla.war"
previous="$MLA_RELEASE_DIR/previous.war"
[[ -d "$webapps" ]]
mkdir -p -- "$MLA_RELEASE_DIR"
exec 9>"$MLA_RELEASE_DIR/release.lock"
flock -x 9

case "$action" in
  deploy)
    candidate=${2:?Specify the verified WAR}
    [[ -s "$candidate" ]]
    if [[ -f "$live" ]]; then
      install -m 0640 -- "$live" "$previous.tmp"
      mv -fT -- "$previous.tmp" "$previous"
    fi
    ;;
  rollback)
    candidate=$previous
    [[ -s "$candidate" ]]
    ;;
  *) printf 'Unknown release action\n' >&2; exit 2 ;;
esac

stage=$(mktemp "$webapps/.mla.XXXXXXXX")
trap 'rm -f -- "$stage"' EXIT
install -m 0640 -- "$candidate" "$stage"
mv -fT -- "$stage" "$live"

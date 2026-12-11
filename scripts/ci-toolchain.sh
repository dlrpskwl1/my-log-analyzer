#!/usr/bin/env bash
# Source from the GitLab job so the Java and Maven paths remain job-local.
set -euo pipefail

tools_dir="$CI_PROJECT_DIR/.ci-tools"
java_dir="$tools_dir/temurin-25.0.5.1"
maven_dir="$tools_dir/maven-3.9.11"

install_tool() {
  local target=$1 url=$2 checksum_url=$3 algorithm=$4 work hash
  [[ -d "$target/bin" ]] && return 0
  work=$(mktemp -d "$tools_dir/download.XXXXXXXX")
  curl --fail --silent --show-error --location --retry 3 "$url" -o "$work/archive"
  hash=$(curl --fail --silent --show-error --location --retry 3 "$checksum_url" | awk 'NR == 1 {print $1}')
  printf '%s  %s\n' "$hash" "$work/archive" | "$algorithm" -c -
  mkdir "$work/extracted"
  tar --strip-components=1 -xzf "$work/archive" -C "$work/extracted"
  mv -T "$work/extracted" "$target"
  rm -rf -- "$work"
}

mkdir -p "$tools_dir"
jdk_url='https://github.com/adoptium/temurin25-binaries/releases/download/jdk-25.0.5.1%2B2/OpenJDK25U-jdk_x64_linux_hotspot_25.0.5.1_2.tar.gz'
install_tool "$java_dir" "$jdk_url" "$jdk_url.sha256.txt" sha256sum
export JAVA_HOME="$java_dir"
export PATH="$JAVA_HOME/bin:$PATH"
if ! command -v mvn >/dev/null; then
  maven_url='https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.11/apache-maven-3.9.11-bin.tar.gz'
  install_tool "$maven_dir" "$maven_url" "$maven_url.sha512" sha512sum
  export PATH="$maven_dir/bin:$PATH"
fi

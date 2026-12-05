#!/usr/bin/env bash
set -euo pipefail

workspace=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
tools="$workspace/.ecommerce"
mkdir -p "$tools"

install_archive() (
    local destination=$1 url=$2 checksum=$3 digest=$4
    [[ -x "$tools/$destination/bin/$5" ]] && exit 0

    local temp archive
    temp=$(mktemp -d "$tools/install.XXXXXX")
    trap 'rm -rf -- "$temp"' EXIT
    archive="$temp/${url##*/}"
    curl --fail --silent --show-error --location --retry 2 "$url" --output "$archive"
    printf '%s  %s\n' "$checksum" "$archive" | "$digest" --check
    tar -xzf "$archive" -C "$temp"
    mv -T "$temp/$destination" "$tools/$destination"
)

install_archive jdk-21.0.13+9 \
    https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13%2B9/OpenJDK21U-jdk_x64_linux_hotspot_21.0.13_9.tar.gz \
    d7f5d5cf865a2902b70ff549b97586a7d3f234e016f041ab447ea740c7d66d1c sha256sum javac

install_archive apache-maven-3.9.12 \
    https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.12/apache-maven-3.9.12-bin.tar.gz \
    0a1be79f02466533fc1a80abbef8796e4f737c46c6574ede5658b110899942a94db634477dfd3745501c80aef9aac0d4f841d38574373f7e2d24cce89d694f70 \
    sha512sum mvn

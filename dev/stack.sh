#!/usr/bin/env bash
set -euo pipefail

script_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
workspace=$(cd -- "$script_dir/../.." && pwd)
state="$workspace/.ecommerce"
services=(usermanagement productmanagement inventorymanagement cartService paymentService ordermangement)
ports=(9001 9002 9003 9004 9005 9006)
probe_id=00000000-0000-0000-0000-000000000000
paths=(/users /products "/inventory/$probe_id" "/carts/$probe_id" "/payments/$probe_id" "/orders?userId=$probe_id")
codes=(200 200 200 404 404 200)

jar_for() {
    local service=$1
    local artifact=$service
    [[ $service != ordermangement ]] || artifact=ordermanagement
    printf '%s/%s/target/%s-0.0.1-SNAPSHOT.jar\n' "$workspace" "$service" "$artifact"
}

load_pid() {
    local service=$1
    local pid_file="$state/$service.pid"
    [[ -r $pid_file ]] && read -r pid < "$pid_file" && [[ $pid =~ ^[0-9]+$ ]] &&
        [[ -r /proc/$pid/cmdline ]] && rg --text --null-data --fixed-strings --line-regexp --quiet \
            -- "$(jar_for "$service")" "/proc/$pid/cmdline"
}

responding() {
    local index=$1
    local code
    code=$(curl --noproxy 127.0.0.1 -sS --max-time 4 -o /dev/null -w '%{http_code}' \
        "http://127.0.0.1:${ports[index]}${paths[index]}" 2>/dev/null)
    [[ $code == "${codes[index]}" ]]
}

build() (
    bash "$script_dir/install-toolchain.sh"
    export JAVA_HOME="$state/jdk-21.0.13+9"
    local settings service
    settings=$(mktemp "$state/maven-settings.XXXXXX")
    trap 'rm -f -- "$settings"' EXIT
    python3 - "$settings" <<'PY'
import os
import sys
from urllib.parse import urlparse
import xml.etree.ElementTree as ET

settings = ET.Element("settings")
url = os.environ.get("https_proxy") or os.environ.get("HTTPS_PROXY")
if url:
    proxy_url = urlparse(url)
    if proxy_url.scheme != "http" or not proxy_url.hostname or proxy_url.username or proxy_url.password:
        sys.exit("This build expects the cloud's unauthenticated HTTP CONNECT proxy.")
    proxy = ET.SubElement(ET.SubElement(settings, "proxies"), "proxy")
    for name, value in (
        ("id", "cloud"), ("active", "true"), ("protocol", "http"),
        ("host", proxy_url.hostname), ("port", str(proxy_url.port or 80)),
    ):
        ET.SubElement(proxy, name).text = value
ET.ElementTree(settings).write(sys.argv[1], encoding="UTF-8", xml_declaration=True)
PY
    local args=(-B -ntp -C -s "$settings" "-Dmaven.repo.local=$state/m2")
    local trust_store=/etc/ssl/certs/java/cacerts
    if [[ -r "$trust_store" ]]; then
        args+=("-Djavax.net.ssl.trustStore=$trust_store")
    fi
    for service in "${services[@]}"; do
        "$state/apache-maven-3.9.12/bin/mvn" "${args[@]}" -f "$workspace/$service/pom.xml" clean verify
    done
)


start() {
    mkdir -p "$state"
    local index service jar port
    local data_dir=${ECOMMERCE_DATA_DIR:-"$state/data"}
    mkdir -p -- "$data_dir"
    data_dir=$(cd -- "$data_dir" && pwd)
    for service in "${services[@]}"; do
        jar=$(jar_for "$service")
        [[ -f $jar ]] || { echo "Missing $jar. Run stack.sh build first." >&2; return 1; }
    done
    for index in "${!services[@]}"; do
        service=${services[index]}
        port=${ports[index]}
        if ! load_pid "$service"; then
            if ss -H -ltn "sport = :$port" | rg -q .; then
                echo "Port $port is already in use." >&2
                return 1
            fi
            (
                cd "$workspace/$service"
                PORT="$port" SERVER_ADDRESS=127.0.0.1 \
                    DATABASE_URL="jdbc:h2:file:$data_dir/$service" DATABASE_USERNAME=sa DATABASE_PASSWORD= \
                    nohup java -Xmx256m -jar "$(jar_for "$service")" \
                    >"$state/$service.log" 2>&1 < /dev/null &
                echo "$!" > "$state/$service.pid"
            )
        fi
        local attempts=0
        until load_pid "$service" && responding "$index"; do
            if (( ++attempts >= 60 )); then
                tail -50 "$state/$service.log" >&2
                echo "$service failed its readiness check on $port." >&2
                return 1
            fi
            sleep 1
        done
        echo "$service ready on $port"
    done
}

stop() {
    local service attempts
    for service in "${services[@]}"; do
        if load_pid "$service"; then
            kill "$pid"
            attempts=0
            while load_pid "$service"; do
                if (( ++attempts >= 60 )); then
                    echo "$service is still stopping." >&2
                    return 1
                fi
                sleep 1
            done
        fi
        rm -f -- "$state/$service.pid"
    done
}

status() {
    local index result=0
    for index in "${!services[@]}"; do
        if load_pid "${services[index]}" && responding "$index"; then
            echo "${services[index]} ready on ${ports[index]}"
        else
            echo "${services[index]} unavailable on ${ports[index]}"
            result=1
        fi
    done
    return "$result"
}

case ${1:-} in
    build) build ;;
    start) start ;;
    stop) stop ;;
    status) status ;;
    *) echo "Usage: $0 {build|start|stop|status}" >&2; exit 2 ;;
esac

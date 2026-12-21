#!/usr/bin/env bash
set -euo pipefail

project="hotel-compose-$(cat /proc/sys/kernel/random/uuid)"
compose=(docker compose --project-name "$project" --env-file .env.example -f compose.yaml -f compose.apps.yaml -f compose.discovery.yaml)
export ACTIVEMQ_CONNECTION_PASSWORD="$(cat /proc/sys/kernel/random/uuid)"
export ACTIVEMQ_WEB_PASSWORD="$(cat /proc/sys/kernel/random/uuid)"
export ATTENDANCE_ADMIN_TOKEN="$(cat /proc/sys/kernel/random/uuid)"
export ATTENDANCE_EMPLOYEE_API_TOKEN="$(cat /proc/sys/kernel/random/uuid)"
export ATTENDANCE_BUILDING_API_TOKEN="$(cat /proc/sys/kernel/random/uuid)"
export ATTENDANCE_ADMIN_WEB_PASSWORD="$(cat /proc/sys/kernel/random/uuid)"
export TRACKING_SUBMISSION_TOKEN="$(cat /proc/sys/kernel/random/uuid)"
export ACTIVEMQ_HOST_PORT=0 ATTENDANCE_WEB_PORT=0 EMPLOYEE_ADMIN_PORT=0 BUILDING_ADMIN_PORT=0
export ATTENDANCE_PROXY_PORT=0

cleanup() {
    local status=$?
    if (( status != 0 )); then
        "${compose[@]}" ps --all
        "${compose[@]}" logs --tail 60
    fi
    "${compose[@]}" down --volumes
    return "$status"
}
trap cleanup EXIT

request() {
    local options=(--silent --show-error --fail --max-time 6 --noproxy '*')
    curl "${options[@]}" "${resolve[@]}" --user "admin:$ATTENDANCE_ADMIN_WEB_PASSWORD" "$@"
}

await_response() {
    local body
    for ((attempt = 0; attempt < 45; attempt++)); do
        if body=$(request "$1" 2>/dev/null) && [[ "$body" == *"$2"* ]]; then
            printf '%s' "$body"
            return
        fi
        sleep 1
    done
    printf 'Timed out waiting for %s\n' "$1" >&2
    return 1
}

register() {
    local page token
    page=$(await_response "$1/" 'name="formToken"')
    token=$(sed -n 's/.*name="formToken" value="\([^"]*\)".*/\1/p' <<< "$page" | head -n 1)
    test -n "$token"
    request -L --data-urlencode "formToken=$token" --data-urlencode "id=$3" --data-urlencode "name=$4" "$1/$2/register" >/dev/null
    await_response "$1/" "$4" >/dev/null
}

lookup() {
    "${compose[@]}" exec -T nginx nslookup -type=A -port=8600 -retry=1 -timeout=2 "$1.service.consul" consul
}

app_address() {
    docker inspect --format '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$("${compose[@]}" ps -q "$1")"
}

await_dns_address() {
    local address answer
    address=$(app_address "$1")
    for ((attempt = 0; attempt < 15; attempt++)); do
        answer=$(lookup "$1" 2>&1 || :)
        if grep -Fwq "$address" <<< "$answer"; then
            return
        fi
        sleep 1
    done
    printf 'DNS did not advertise %s at %s. Last answer: %s\n' "$1" "$address" "$answer" >&2
    return 1
}

"${compose[@]}" config --quiet
"${compose[@]}" build employee-service
"${compose[@]}" up -d --no-build --wait --wait-timeout 90
proxy=$("${compose[@]}" port nginx 80)
proxy_port=${proxy##*:}
resolve=(--resolve "attendance.localhost:$proxy_port:127.0.0.1"
         --resolve "employees.localhost:$proxy_port:127.0.0.1"
         --resolve "buildings.localhost:$proxy_port:127.0.0.1")
web="http://attendance.localhost:$proxy_port"
employees="http://employees.localhost:$proxy_port"
buildings="http://buildings.localhost:$proxy_port"
direct_web="http://$("${compose[@]}" port attendance-web 8087)"
await_response "$direct_web/schedules" 'Weekly schedules' >/dev/null
await_response "$web/schedules" 'Weekly schedules' >/dev/null
await_response "$web/history" 'Attendance history' >/dev/null
await_response "$web/clock" 'Clock In/Out' >/dev/null
request "$web/styles.css" >/dev/null
test "$(curl --silent --noproxy '*' "${resolve[@]}" --output /dev/null --write-out '%{http_code}' "$web/clock")" = 401
register "$employees" employees employee-compose 'Compose Employee'
register "$buildings" buildings hotel-001 'Compose Hotel'
await_response "$web/api/employees" 'employee-compose' >/dev/null
await_response "$web/api/punches/configuration" 'hotel-001' >/dev/null
schedule='{"name":"Compose schedule","zone":"UTC","workingDays":["MONDAY"],"periods":[{"start":"08:00","end":"16:00","endDayOffset":0}]}'
headers=(-H 'X-Attendance-Request: schedules' -H 'Content-Type: application/json')
request "${headers[@]}" --data "$schedule" "$web/api/schedules" | grep -q 'Compose schedule'

"${compose[@]}" up -d --no-build --no-deps --force-recreate employee-service building-service attendance-service
await_response "$employees/" 'Compose Employee' >/dev/null
await_response "$buildings/" 'Compose Hotel' >/dev/null
await_response "$web/api/schedules" 'Compose schedule' >/dev/null
catalog=$("${compose[@]}" exec -T consul consul catalog services)
for service in attendance-web employee-admin building-admin; do
    grep -Fxq "$service" <<< "$catalog"
    await_dns_address "$service"
done

"${compose[@]}" stop attendance-web
for ((attempt = 0; attempt < 15; attempt++)); do
    answer=$(lookup attendance-web 2>&1 || :)
    if [[ "$answer" == *NXDOMAIN* || "$answer" == *'No answer'* ]]; then
        break
    fi
    sleep 1
done
if [[ "$answer" != *NXDOMAIN* && "$answer" != *'No answer'* ]]; then
    printf 'DNS still advertised a stopped service: %s\n' "$answer" >&2
    exit 1
fi
gateway_status=$(curl --silent --noproxy '*' "${resolve[@]}" --output /dev/null --max-time 6 --write-out '%{http_code}' "$web/schedules")
if [[ "$gateway_status" != 502 && "$gateway_status" != 504 ]]; then
    printf 'Expected the proxy to report that the upstream is unavailable, got %s\n' "$gateway_status" >&2
    exit 1
fi
"${compose[@]}" up -d --no-build --no-deps --force-recreate attendance-web
await_dns_address attendance-web
await_response "$web/schedules" 'Weekly schedules' >/dev/null
await_response "$web/api/schedules" 'Compose schedule' >/dev/null
printf 'Nginx routed the three web applications and recovered after attendance-web was recreated.\n'

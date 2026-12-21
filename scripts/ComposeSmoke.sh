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
    curl --silent --show-error --fail --max-time 6 --user "admin:$ATTENDANCE_ADMIN_WEB_PASSWORD" "$@"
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

"${compose[@]}" config --quiet
"${compose[@]}" build employee-service
"${compose[@]}" up -d --no-build --wait --wait-timeout 90
web="http://$("${compose[@]}" port attendance-web 8087)"
employees="http://$("${compose[@]}" port employee-admin 8082)"
buildings="http://$("${compose[@]}" port building-admin 8084)"
await_response "$web/schedules" 'Weekly schedules' >/dev/null
register "$employees" employees employee-compose 'Compose Employee'
register "$buildings" buildings hotel-001 'Compose Hotel'
await_response "$web/api/employees" 'employee-compose' >/dev/null
await_response "$web/api/punches/configuration" 'hotel-001' >/dev/null
request -H 'X-Attendance-Request: schedules' -H 'Content-Type: application/json' +    --data '{"name":"Compose schedule","zone":"UTC","workingDays":["MONDAY"],"periods":[{"start":"08:00","end":"16:00","endDayOffset":0}]}' +    "$web/api/schedules" | grep -q 'Compose schedule'

"${compose[@]}" up -d --no-build --no-deps --force-recreate employee-service building-service attendance-service
await_response "$employees/" 'Compose Employee' >/dev/null
await_response "$buildings/" 'Compose Hotel' >/dev/null
await_response "$web/api/schedules" 'Compose schedule' >/dev/null
catalog=$("${compose[@]}" exec -T consul consul catalog services)
for service in attendance-web employee-admin building-admin; do
    grep -Fxq "$service" <<< "$catalog"
done
printf 'Compose started the applications and preserved directory records and schedules after recreation.\n'

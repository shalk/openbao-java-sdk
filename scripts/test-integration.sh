#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
project="openbao-sdk-it-$$"
log=$(mktemp "${TMPDIR:-/tmp}/openbao-sdk-it.XXXXXX")
compose() { docker compose -f compose.integration.yaml -p "$project" "$@"; }
# Invoked by the EXIT trap below.
# shellcheck disable=SC2329
cleanup() {
    result=$1
    trap - EXIT
    if ! compose down --volumes --remove-orphans >"$log" 2>&1; then
        printf '%s\n' 'Docker Compose cleanup failed:' >&2
        cat "$log" >&2
        if [ "$result" -eq 0 ]; then
            result=1
        fi
    fi
    unlink "$log"
    if [ "$result" -eq 0 ]; then
        printf '%s\n' 'Integration tests passed (OpenBao and Vault).'
    fi
    exit "$result"
}
trap 'cleanup "$?"' EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
if ! compose up -d >"$log" 2>&1; then
    printf '%s\n' 'Docker Compose startup failed:' >&2
    cat "$log" >&2
    exit 1
fi
for service in openbao vault; do
    case "$service" in
        openbao) name=OpenBao ;;
        vault) name=Vault ;;
    esac
    if ! address=$(compose port "$service" 8200 2>"$log"); then
        printf '%s: could not resolve the published port\n' "$name" >&2
        cat "$log" >&2
        compose ps -a >&2
        exit 1
    fi
    endpoint="http://$address"
    remaining=30
    until curl --fail --silent --max-time 2 "$endpoint/v1/sys/health" >/dev/null; do
        remaining=$((remaining - 1))
        if [ "$remaining" -eq 0 ]; then
            printf '%s did not become healthy at %s\n' "$name" "$endpoint" >&2
            compose ps -a >&2
            exit 1
        fi
        sleep 1
    done
    printf '%s ready: %s\n' "$name" "$endpoint"
    case "$service" in
        openbao) OPENBAO_IT_URL=$endpoint; export OPENBAO_IT_URL ;;
        vault) VAULT_IT_URL=$endpoint; export VAULT_IT_URL ;;
    esac
done
if mvn -q -B -ntp -Pintegration "$@" verify >"$log" 2>&1; then
    exit 0
else
    result=$?
    printf '%s\n' 'Integration tests failed:' >&2
    cat "$log" >&2
    exit "$result"
fi

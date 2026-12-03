#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

if [ ! -f .tools/halo/halo.jar ]; then
  echo "Missing .tools/halo/halo.jar. Copy a Halo 2.27.x jar there first." >&2
  exit 1
fi

# Halo 2.27 needs Java 21+. Prefer HALO_JAVA_HOME, then JAVA_HOME, then the
# local JDK used by this project's maintainer.
java_major() {
  "$1" -version 2>&1 | awk -F'"' '/version/ { print $2 }' | cut -d. -f1
}

JAVA_BIN=""
for candidate_home in "${HALO_JAVA_HOME:-}" "${JAVA_HOME:-}" "D:/Develop/jdk/jdk-21"; do
  [ -n "$candidate_home" ] || continue
  candidate="${candidate_home%/}/bin/java"
  if [ -x "$candidate.exe" ]; then
    candidate="$candidate.exe"
  fi
  [ -x "$candidate" ] || continue
  candidate_major="$(java_major "$candidate")"
  if [ "${candidate_major:-0}" -ge 21 ]; then
    JAVA_BIN="$candidate"
    JAVA_HOME="$candidate_home"
    break
  fi
done
if [ -z "$JAVA_BIN" ]; then
  echo "Halo 2.27 requires JDK 21+." >&2
  exit 1
fi

HALO_URL="${HALO_URL:-http://localhost:8096}"
HALO_ADMIN_USER="${HALO_ADMIN_USER:-admin}"
HALO_ADMIN_PASSWORD="${HALO_ADMIN_PASSWORD:-admin123}"
PLUGIN_NAME="show-data"
export JAVA_HOME

"$JAVA_BIN" -Dfile.encoding=UTF-8 \
  -jar .tools/halo/halo.jar \
  --spring.config.additional-location=optional:file:.tools/halo/ &
HALO_PID=$!
trap 'kill "$HALO_PID" 2>/dev/null || true' INT TERM EXIT

if ! command -v curl >/dev/null 2>&1; then
  echo "curl not found; Halo is running but the plugin will not be auto-enabled." >&2
  wait "$HALO_PID"
  exit $?
fi

ready=""
for _ in $(seq 1 180); do
  if curl -sf -m 2 "$HALO_URL/actuator/health" >/dev/null 2>&1; then
    ready="yes"
    break
  fi
  if ! kill -0 "$HALO_PID" 2>/dev/null; then
    wait "$HALO_PID"
    exit $?
  fi
  sleep 1
done

if [ -z "$ready" ]; then
  echo "Halo did not become ready at $HALO_URL." >&2
else
  plugin_url="$HALO_URL/apis/plugin.halo.run/v1alpha1/plugins/$PLUGIN_NAME"
  auth="$HALO_ADMIN_USER:$HALO_ADMIN_PASSWORD"
  patch_enabled() {
    curl -sf -u "$auth" \
      -X PATCH \
      -H "Content-Type: application/json-patch+json" \
      --data "[{\"op\":\"add\",\"path\":\"/spec/enabled\",\"value\":$1}]" \
      "$plugin_url" >/dev/null 2>&1 || true
  }

  plugin_json="$(curl -sf -u "$auth" "$plugin_url" 2>/dev/null || true)"
  phase="$(printf '%s' "$plugin_json" | grep -o '"phase":"[A-Z_]*"' | head -1 | cut -d'"' -f4)"
  enabled="$(printf '%s' "$plugin_json" | grep -o '"enabled":[a-z]*' | head -1 | cut -d: -f2)"

  started=""
  retries=0
  # Only enable once when needed. Repeated PATCHes cancel a plugin that is still
  # STARTING (Halo's reconciler cancels the in-flight start task).
  if [ "$enabled" != "true" ]; then
    patch_enabled true
  fi
  for _ in $(seq 1 60); do
    sleep 2
    plugin_json="$(curl -sf -u "$auth" "$plugin_url" 2>/dev/null || true)"
    phase="$(printf '%s' "$plugin_json" | grep -o '"phase":"[A-Z_]*"' | head -1 | cut -d'"' -f4)"
    if [ "$phase" = "STARTED" ]; then
      started="yes"
      break
    fi
    # A failed/disabled plugin gets one clean toggle; never touch STARTING.
    if [ "$phase" = "FAILED" ] || [ "$phase" = "DISABLED" ]; then
      if [ "$retries" -lt 1 ]; then
        retries=$((retries + 1))
        patch_enabled false
        sleep 1
        patch_enabled true
      fi
    fi
  done
  if [ -n "$started" ]; then
    echo "Show Data plugin is running at $HALO_URL"
  else
    echo "Could not start the show-data plugin (phase=${phase:-unknown})." >&2
    echo "Check .tools/halo-data/logs/halo.log for the plugin start error." >&2
  fi
fi

wait "$HALO_PID"
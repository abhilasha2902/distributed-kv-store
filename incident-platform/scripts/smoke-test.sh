#!/usr/bin/env bash
# End-to-end check against the running docker compose stack.
# Sends the same alert twice through alert-ingest-service and checks that
# incident-service grouped them into one incident with occurrenceCount=2.
set -euo pipefail

ALERT_URL=${ALERT_URL:-http://localhost:8082}
INCIDENT_URL=${INCIDENT_URL:-http://localhost:8081}
ALERT_KEY=${ALERT_API_KEY:-dev-alert-key}
INCIDENT_KEY=${INCIDENT_API_KEY:-dev-incident-key}

echo "Waiting for services to be healthy..."
for url in "$INCIDENT_URL" "$ALERT_URL"; do
  for _ in $(seq 1 60); do
    curl -fs "$url/actuator/health" >/dev/null && break
    sleep 2
  done
  curl -fs "$url/actuator/health" >/dev/null || { echo "FAIL: $url is not healthy"; exit 1; }
done

RULE="smoke-$(date +%s)"
alert() {
  curl -fs -X POST "$ALERT_URL/api/alerts" \
    -H "X-API-Key: $ALERT_KEY" -H "Content-Type: application/json" \
    -d "{\"ruleName\":\"$RULE\",\"service\":\"checkout\",\"severity\":\"HIGH\",\"message\":\"5xx above 2%\",\"firedAt\":\"2026-01-15T10:00:00Z\"}"
}

first=$(alert);  echo "first alert:  $first"
second=$(alert); echo "second alert: $second"

id=$(echo "$first" | sed -E 's/.*"incidentId":([0-9]+).*/\1/')
echo "$first"  | grep -q '"newIncident":true'  || { echo "FAIL: first alert should open a new incident"; exit 1; }
echo "$second" | grep -q "\"incidentId\":$id"   || { echo "FAIL: second alert should reuse incident $id"; exit 1; }
echo "$second" | grep -q '"occurrenceCount":2'  || { echo "FAIL: occurrenceCount should be 2"; exit 1; }

incident=$(curl -fs "$INCIDENT_URL/api/incidents/$id" -H "X-API-Key: $INCIDENT_KEY")
echo "incident:     $incident"
echo "$incident" | grep -q '"status":"OPEN"' || { echo "FAIL: incident should be OPEN"; exit 1; }

code=$(curl -s -o /dev/null -w '%{http_code}' "$INCIDENT_URL/api/incidents/$id")
[ "$code" = 401 ] || { echo "FAIL: request without API key returned $code, expected 401"; exit 1; }

echo "PASS: alert -> incident flow works across both services"

#!/usr/bin/env bash
set -euo pipefail

# End-to-end test of the chat-driven data actions against real
# infrastructure: plan a readings change, confirm it, read it back.
#
# Nothing real is committed: the connection settings come from a
# gitignored config file (default kbadm-config.local.json in the repo
# root) selected via KBADM_CONFIG_PATH, and the temporary chat user is
# passed as runtime arguments only. The test writes one row to the
# configured test table and prints the cleanup command at the end.
#
# Required infrastructure (all reachable from this host):
#   - the PostgreSQL datasource of the config file
#   - the llama.cpp endpoint serving the KB's chat and embedding models
#
# Environment overrides:
#   KBADM_E2E_CONFIG, KBADM_E2E_PORT, KBADM_E2E_KB, KBADM_E2E_DOCUMENT,
#   KBADM_E2E_USER, KBADM_E2E_PASSWORD, KBADM_E2E_ORGANIZATION,
#   KBADM_E2E_METER, KBADM_E2E_READ_TIME, KBADM_E2E_KWH,
#   KBADM_E2E_MODEL_TIMEOUT

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

CONFIG_FILE="${KBADM_E2E_CONFIG:-$SCRIPT_DIR/kbadm-config.local.json}"
PORT="${KBADM_E2E_PORT:-18080}"
KB="${KBADM_E2E_KB:-kbzero}"
DOC="${KBADM_E2E_DOCUMENT:-f649a1bd-1b80-4094-a5cc-ac14dcfb7948}"
E2E_USER="${KBADM_E2E_USER:-e2e-tester}"
# Throwaway local test credential; the configured value uses Spring's
# {noop} form while Basic auth sends the raw value. Override with
# KBADM_E2E_PASSWORD for anything that is not disposable.
E2E_PASS="${KBADM_E2E_PASSWORD:-e2e-not-a-real-secret}"
E2E_ORGANIZATION="${KBADM_E2E_ORGANIZATION:-e2e-organization}"
METER="${KBADM_E2E_METER:-2}"
READ_TIME="${KBADM_E2E_READ_TIME:-2026-12-26T10:00:00}"
KWH="${KBADM_E2E_KWH:-15.5}"
MODEL_TIMEOUT="${KBADM_E2E_MODEL_TIMEOUT:-300}"

WORK_DIR="$(mktemp -d /tmp/opencode/kbadm-e2e-XXXXXX)"
LOG="$WORK_DIR/app.log"
PLAN_OUT="$WORK_DIR/plan.sse"
CONFIRM_OUT="$WORK_DIR/confirm.sse"
READ_OUT="$WORK_DIR/read.sse"
PLAN_EVENTS="$WORK_DIR/plan.events"
CONFIRM_EVENTS="$WORK_DIR/confirm.events"
READ_EVENTS="$WORK_DIR/read.events"
APP_PID=""

fail() {
	echo "E2E FAIL: $*" >&2
	exit 1
}

cleanup() {
	if [[ -n "$APP_PID" ]] && kill -0 "$APP_PID" 2>/dev/null; then
		kill "$APP_PID" 2>/dev/null || true
		wait "$APP_PID" 2>/dev/null || true
	fi
}
# Report the failing command when the script dies under set -e; the
# exit status alone is never enough to diagnose a silent stop.
trap 'status=$?; if [[ $status -ne 0 ]]; then
	echo "E2E script exited: status=$status command=[$BASH_COMMAND]" >&2
fi; cleanup' EXIT

[[ -f "$CONFIG_FILE" ]] || fail "config file not found: $CONFIG_FILE (set KBADM_E2E_CONFIG)"

echo "== building =="
(cd "$SCRIPT_DIR/kbadmlib" && mvn -q clean install -DskipTests)
(cd "$SCRIPT_DIR/kbadmapp" && mvn -q clean package -DskipTests)
WAR="$(ls "$SCRIPT_DIR"/kbadmapp/target/*.war 2>/dev/null | head -1)"
[[ -n "$WAR" ]] || fail "no war found under kbadmapp/target"

echo "== starting app on port $PORT (log: $LOG) =="
KBADM_CONFIG_PATH="file:$CONFIG_FILE" java -jar "$WAR" \
	--server.port="$PORT" \
	--kbadm.security.users[0].username="$E2E_USER" \
	--kbadm.security.users[0].password="{noop}$E2E_PASS" \
	--kbadm.security.users[0].organization="$E2E_ORGANIZATION" \
	--kbadm.security.users[0].roles[0]=data_writer \
	--kbadm.security.users[0].kbs[0]="$KB" \
	--kbadm.security.users[0].actions[0]=kwh-readings.read \
	--kbadm.security.users[0].actions[1]=kwh-readings.apply \
	> "$LOG" 2>&1 &
APP_PID=$!

# The app is up when the protected API answers 401 to an anonymous
# request; a dead process fails fast instead of waiting out the loop.
code=""
for _ in $(seq 1 90); do
	code="$(curl -s -o /dev/null -w "%{http_code}" -m 3 \
		-X POST -H 'Content-Type: application/json' -d '{}' \
		"http://localhost:$PORT/api/chat/stream" || true)"
	if [[ "$code" == "401" ]]; then
		break
	fi
	if ! kill -0 "$APP_PID" 2>/dev/null; then
		fail "app died during startup; log tail:"
		tail -40 "$LOG"
	fi
	sleep 2
done
[[ "$code" == "401" ]] || { fail "app did not become ready; log tail:"; tail -40 "$LOG"; }
echo "app is up"

# chat <json-body> <output-file>: one streaming request. A failed or
# truncated request must name itself; a silent non-zero curl exit
# would otherwise kill the script under set -e without a message.
chat() {
	curl -sS -N --max-time "$MODEL_TIMEOUT" \
		-u "$E2E_USER:$E2E_PASS" \
		-H 'Content-Type: application/json' \
		-d "$1" \
		"http://localhost:$PORT/api/chat/stream" > "$2" \
		|| fail "chat request failed (curl exit $?), stream: $2"
}

# parse_events <sse-file> <events-file>: one "type<TAB>content" line
# per event into the events file. The stream can contain garbled
# excerpts from badly extracted documents, so undecodable bytes are
# replaced instead of failing. Events live in a file, never in a shell
# variable: the sources event alone can be a megabyte, and piping it
# into an early-exiting awk would trip SIGPIPE under pipefail.
parse_events() {
	python3 - "$1" "$2" <<'PYEOF'
import json, sys
event = None
with open(sys.argv[1], encoding='utf-8', errors='replace') as stream, \
	open(sys.argv[2], 'w', encoding='utf-8', errors='replace') as out:
	for line in stream:
		line = line.rstrip("\n")
		if line.startswith("event:"):
			event = line[len("event:"):].strip()
		elif line.startswith("data:") and event:
			payload = line[len("data:"):].strip()
			try:
				obj = json.loads(payload)
				print(f"{obj.get('type', '')}\t{obj.get('content', '')}",
					file=out)
			except Exception:
				print(f"{event}\t{payload}", file=out)
			event = None
PYEOF
}

# event_field <events-file> <type> <awk-expression-on-$2>
event_field() {
	awk -F'\t' -v t="$2" '$1 == t { print '"$3"'; exit }' "$1"
}

# json_field <json> <key>: the top-level value of one key; numbers
# print bare, other non-strings as JSON. Empty on unparseable input —
# the caller checks for emptiness.
json_field() {
	python3 -c 'import json, sys
try:
	obj = json.loads(sys.argv[1])
except Exception:
	sys.exit(0)
if not isinstance(obj, dict):
	sys.exit(0)
value = obj.get(sys.argv[2])
if isinstance(value, str):
	print(value)
elif value is not None:
	print(json.dumps(value))' "$1" "$2"
}

echo "== step 1: plan (the model must invoke kwh_readings_plan) =="
chat "{\"kb\":\"$KB\",\"prompt\":\"Use the kwh_readings_plan tool to plan this kWh reading for source document $DOC: meterId $METER, readTime $READ_TIME, kwh $KWH. Do not write anything yet.\"}" "$PLAN_OUT"
parse_events "$PLAN_OUT" "$PLAN_EVENTS"
CHAT_ID="$(event_field "$PLAN_EVENTS" "chat-id" '$2')"
if [[ -z "$CHAT_ID" ]]; then
	head -c 2000 "$PLAN_OUT" >&2
	fail "no chat-id event; stream head above"
fi
# The data-plan event carries the whole plan JSON; the confirmation
# request needs only its planId.
PLAN_JSON="$(event_field "$PLAN_EVENTS" "data-plan" '$2')"
if [[ -z "$PLAN_JSON" ]]; then
	cut -f1 "$PLAN_EVENTS" | sort | uniq -c >&2
	fail "no data-plan event; the model did not invoke the plan tool. Event types above."
fi
PLAN_ID="$(json_field "$PLAN_JSON" "planId")"
[[ -n "$PLAN_ID" ]] || fail "the data-plan event carries no planId: $PLAN_JSON"
echo "chatId=$CHAT_ID planId=$PLAN_ID"

echo "== step 2: confirm (no model call; applies the plan) =="
chat "{\"kb\":\"$KB\",\"chatId\":\"$CHAT_ID\",\"confirmPlanId\":\"$PLAN_ID\"}" "$CONFIRM_OUT"
parse_events "$CONFIRM_OUT" "$CONFIRM_EVENTS"
CONFIRM_JSON="$(event_field "$CONFIRM_EVENTS" "data-confirm" '$2')"
if [[ -z "$CONFIRM_JSON" ]]; then
	head -c 2000 "$CONFIRM_OUT" >&2
	fail "no data-confirm event; stream head above"
fi
CONFIRM_APPLIED="$(json_field "$CONFIRM_JSON" "applied")"
[[ "$CONFIRM_APPLIED" == "1" ]] \
	|| fail "the confirmation did not apply exactly one row: $CONFIRM_JSON"
echo "confirm: $CONFIRM_JSON"

echo "== step 3: read back (the model must invoke kwh_readings_read) =="
chat "{\"kb\":\"$KB\",\"prompt\":\"Use the kwh_readings_read tool to read the kWh readings linked to source document $DOC.\"}" "$READ_OUT"
parse_events "$READ_OUT" "$READ_EVENTS"
READ_PAYLOAD="$(event_field "$READ_EVENTS" "data-read" '$2')"
if [[ -z "$READ_PAYLOAD" ]]; then
	cut -f1 "$READ_EVENTS" | sort | uniq -c >&2
	fail "no data-read event; the model did not invoke the read tool. Event types above."
fi
echo "read: $READ_PAYLOAD"

# The read-back must contain the row the plan confirmed.
grep -q "\"meterId\":$METER" <<<"$READ_PAYLOAD" \
	|| fail "the read-back does not contain the confirmed meter $METER"
grep -q "\"kwh\":$KWH" <<<"$READ_PAYLOAD" \
	|| fail "the read-back does not contain the confirmed kwh $KWH"

echo "== E2E PASS =="
# The cleanup hint is derived from the config actually used, so this
# script holds no real hostname, database, or table name; the username
# stays a placeholder for the operator to fill in.
CLEANUP_HINT="$(python3 - "$CONFIG_FILE" "$KB" <<'PYEOF' || true
import json, sys
cfg = json.load(open(sys.argv[1]))
kb = next(k for k in cfg["knowledgebases"]
	if k["name"].strip().lower() == sys.argv[2].strip().lower())
vs = next(v for v in cfg["vectorstores"]
	if v["name"] == kb["vectorstore"])
ds = next(d for d in cfg["datasources"] if d["name"] == vs["datasource"])
tail = ds["config"]["url"].split("//", 1)[1]
host = tail.split("/", 1)[0].split(":")[0]
db = tail.split("/", 1)[1] if "/" in tail else ""
table = next(a for a in cfg.get("dataActions", [])
	if a.get("operation") == "upsert")["table"]
name = table.get("schema", "public") + "." + table["name"]
print(f"{host}|{db}|{name}")
PYEOF
)"
if [[ -n "$CLEANUP_HINT" ]]; then
	CLEAN_DB="${CLEANUP_HINT%%|*}"
	REST="${CLEANUP_HINT#*|}"
	CLEAN_DBNAME="${REST%%|*}"
	CLEAN_TABLE="${REST#*|}"
	cat <<EOF

One row was written to $CLEAN_TABLE. Remove it with:
  psql -h $CLEAN_DB -U <user> -d $CLEAN_DBNAME -c "DELETE FROM $CLEAN_TABLE WHERE source_document_id='$DOC' AND meter_id=$METER AND read_time='$READ_TIME';"
EOF
else
	cat <<EOF

One row was written to the configured test table; remove the row for
source document $DOC, meter $METER, read time $READ_TIME.
EOF
fi
echo "Artifacts (app log, SSE captures): $WORK_DIR"
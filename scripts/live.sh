#!/bin/bash
# Живой запуск: wardrobe-api (настоящий Telegram), wardrobe-memory и ядро с настоящей моделью.
#   scripts/live.sh run --task-id <id> "<текст>" | resume | answer <id> sent|retry|skip
# Секреты читаются из ~/.hermes/.env при запуске: в лог, журнал и вывод не попадают, каждый процесс получает только свои.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
L6_HOME="${L6_HOME:-$ROOT/../mcp_hermes}"
SECRETS="$HOME/.hermes/.env"
DATA="$ROOT/data/live"
API_PORT="${LIVE_API_PORT:-18090}"
MEMORY_PORT="${LIVE_MEMORY_PORT:-18091}"
CORE_JAR="$ROOT/core-adapter/target/core.jar"
API_JAR="$L6_HOME/wardrobe-api/target/wardrobe-api-1.0-SNAPSHOT.jar"
MCP_JAR="$L6_HOME/wardrobe-mcp/target/wardrobe-mcp.jar"
MEMORY_JAR="$L6_HOME/wardrobe-memory/target/wardrobe-memory-1.0-SNAPSHOT.jar"
EXTRACTION_WAIT=60

fail() { echo "live.sh: $1" >&2; exit 6; }

# Значение переменной из файла секретов. Вызывать только внутри $(...): иначе секрет попадёт в вывод.
secret() {
  local line value=''
  while IFS= read -r line || [ -n "$line" ]; do
    case "$line" in "$1="*) value="${line#*=}" ;; esac
  done < "$SECRETS"
  value="${value%$'\r'}"
  case "$value" in
    \"*\") value="${value#\"}"; value="${value%\"}" ;;
    \'*\') value="${value#\'}"; value="${value%\'}" ;;
  esac
  [ -n "$value" ] || fail "в $SECRETS нет $1"
  printf '%s' "$value"
}

for jar in "$CORE_JAR" "$API_JAR" "$MCP_JAR" "$MEMORY_JAR"; do
  [ -f "$jar" ] || fail "нет $jar: соберите его (mvn package)"
done
mkdir -p "$DATA"

set -a
. "$ROOT/scripts/live.env"
CORE_JOURNAL_PATH="$DATA/journal.db"
CORE_EVENTS_LOG="$DATA/events.log"
CORE_MEMORY_URL="http://127.0.0.1:$MEMORY_PORT"
CORE_MCP_COMMAND="java -jar \"$MCP_JAR\""
API_URL="http://127.0.0.1:$API_PORT"
set +a

# Ответу нужен только журнал.
if [ "${1:-}" = answer ]; then
  exec java -jar "$CORE_JAR" "$@"
fi

[ -r "$SECRETS" ] || fail "нет файла $SECRETS"
for name in OPENROUTER_API_KEY TELEGRAM_BOT_TOKEN TELEGRAM_HOME_CHANNEL; do
  found="$(secret "$name")"
done
unset found
for port in "$API_PORT" "$MEMORY_PORT"; do
  ! (exec 3<>"/dev/tcp/127.0.0.1/$port") 2>/dev/null || fail "порт $port занят"
done

api_pid='' memory_pid='' stuck=0

# Л8 разбирает закрытые ходы в фоне, а после рестарта к неразобранным не возвращается: до остановки ждём разбора.
# Ходы, которые зависли в прошлых запусках (stuck), не ждём.
pending_turns() {
  sqlite3 -readonly "$DATA/memory.db" "SELECT count(*) FROM turn WHERE status = 'pending'" 2>/dev/null || echo 0
}

wait_extraction() {
  local i
  for ((i = 0; i < EXTRACTION_WAIT; i++)); do
    [ "$(pending_turns)" -gt "$stuck" ] || return 0
    sleep 1 || true
  done
  echo "live.sh: память не успела разобрать ходы, факты из них не сохранятся" >&2
}

stop_services() {
  trap - EXIT
  trap 'EXTRACTION_WAIT=0' INT TERM
  [ -z "$memory_pid" ] || ! kill -0 "$memory_pid" 2>/dev/null || wait_extraction
  [ -z "$api_pid" ] || kill "$api_pid" 2>/dev/null || true
  [ -z "$memory_pid" ] || kill "$memory_pid" 2>/dev/null || true
  wait 2>/dev/null || true
}
trap stop_services EXIT
trap 'exit 130' INT TERM

# wait_ready <pid> <адрес> <лог>: любой HTTP-ответ — сервис поднялся
wait_ready() {
  local i
  for ((i = 0; i < 180; i++)); do
    kill -0 "$1" 2>/dev/null || fail "сервис не поднялся, лог: $3"
    ! curl -s -o /dev/null --max-time 2 "$2" || return 0
    sleep 0.5
  done
  fail "сервис не ответил за 90 с, лог: $3"
}

(
  WARDROBE_TELEGRAM_TOKEN="$(secret TELEGRAM_BOT_TOKEN)"
  WARDROBE_TELEGRAM_CHAT_ID="$(secret TELEGRAM_HOME_CHANNEL)"
  WARDROBE_DB_PATH="$DATA/wardrobe"
  export WARDROBE_TELEGRAM_TOKEN WARDROBE_TELEGRAM_CHAT_ID WARDROBE_DB_PATH
  exec java -jar "$API_JAR" --server.address=127.0.0.1 --server.port="$API_PORT" --wardrobe.sender=telegram
) </dev/null >>"$DATA/wardrobe-api.log" 2>&1 &
api_pid=$!

(
  EXTRACTOR_API_KEY="$(secret OPENROUTER_API_KEY)"
  MEMORY_DB_PATH="$DATA/memory.db"
  export EXTRACTOR_API_KEY MEMORY_DB_PATH
  exec java -jar "$MEMORY_JAR" --server.address=127.0.0.1 --server.port="$MEMORY_PORT"
) </dev/null >>"$DATA/wardrobe-memory.log" 2>&1 &
memory_pid=$!

wait_ready "$api_pid" "$API_URL/api/stats" "$DATA/wardrobe-api.log"
wait_ready "$memory_pid" "$CORE_MEMORY_URL/" "$DATA/wardrobe-memory.log"
stuck="$(pending_turns)"

code=0
(
  OPENROUTER_API_KEY="$(secret OPENROUTER_API_KEY)"
  export OPENROUTER_API_KEY
  exec java -jar "$CORE_JAR" "$@"
) || code=$?

echo "live.sh: /api/stats $(curl -s --max-time 5 "$API_URL/api/stats" || true)" >&2
exit "$code"

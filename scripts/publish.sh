#!/usr/bin/env bash
# Makes the replay of docs/replay: the cockpit page with the records of some flights.
#   scripts/publish.sh [FLIGHT...]      default: nominal sensor-loss
# Needs the classes of this project (./mvnw -q compile) and the J73-jvm tool, as scripts/fly.sh does.
set -eu
here="$(cd "$(dirname "$0")/.." && { pwd -W 2>/dev/null || pwd; })"
if [ -n "${JAVA_HOME:-}" ]; then java="$JAVA_HOME/bin/java"; else java=java; fi
cd "$here"
[ $# -gt 0 ] || set -- nominal sensor-loss
"$java" -cp target/classes mc.sim.Sources ofp web/sources.js
mkdir -p docs/replay/flights
cp web/index.html web/style.css web/cockpit.js web/sources.js web/live.js docs/replay/
list=""
for flight in "$@"; do
  bash scripts/fly.sh "$flight" "-Dmc.log=docs/replay/flights/$flight.js" > /dev/null
  list="$list${list:+, }\"$flight\""
  echo "docs/replay/flights/$flight.js"
done
printf 'const FLIGHTS = [%s];\n' "$list" > docs/replay/flights/index.js

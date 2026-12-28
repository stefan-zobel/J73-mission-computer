#!/usr/bin/env bash
# Flies a flight:  scripts/fly.sh nominal [--live] [--interp] [JVM options, such as -Dmc.truth=truth.csv]
# With --live the flight runs in real time and the cockpit is on http://localhost:8073/ meanwhile.
# Needs the classes of this project (./mvnw -q compile) and the J73-jvm tool: the jar in J73_JAR,
# or ../J73-jvm/target/j73-jvm.jar.
set -u
here="$(cd "$(dirname "$0")/.." && { pwd -W 2>/dev/null || pwd; })"
jar="${J73_JAR:-$here/../J73-jvm/target/j73-jvm.jar}"
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) sep=';' ;; *) sep=':' ;; esac
if [ -n "${JAVA_HOME:-}" ]; then java="$JAVA_HOME/bin/java"; else java=java; fi
flight="${1:-nominal}"
[ $# -gt 0 ] && shift
backend=()
jvm=()
for a in "$@"; do
  case "$a" in
    --interp) backend=(--backend interp) ;;
    --live) jvm+=(-Dmc.http=8073) ;;
    *) jvm+=("$a") ;;
  esac
done
cd "$here" || exit 2
exec "$java" "${jvm[@]}" -cp "$jar$sep$here/target/classes" org.j73.cli.J73 run \
  --profile profiles/mil1750a.properties "${backend[@]}" \
  ofp/mc.jov ofp/busdef.jov ofp/icd.jov ofp/state.jov ofp/plan.jov ofp/procs.jov \
  ofp/util.jov ofp/recorder.jov ofp/busio.jov ofp/nav.jov ofp/guide.jov ofp/modes.jov \
  ofp/fuel.jov ofp/display.jov -- "$flight"

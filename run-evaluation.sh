#!/usr/bin/env bash
set -e

echo "1/3 Μεταγλώττιση του project..."
mvn -q compile

echo "2/3 Εκκίνηση του RestServer στο παρασκήνιο..."
mkdir -p target
mvn -q exec:java -Dexec.mainClass="gr.aueb.dmst.central.RestServer" > target/server.log 2>&1 &
SERVER_PID=$!

# Κλείνει αυτόματα τον server μόλις τελειώσει το EvaluationSystem (ή με Ctrl+C)
trap 'kill "$SERVER_PID" 2>/dev/null || true' EXIT

# Περιμένει μέχρι να απαντήσει με επιτυχία το /api/elevators (έως 15 δευτερόλεπτα)
READY=0
for i in {1..30}; do
    if curl -sf http://localhost:8080/api/elevators > /dev/null 2>&1; then
        READY=1
        break
    fi
    sleep 0.5
done

if [ "$READY" -ne 1 ]; then
    echo "Σφάλμα: Ο RestServer δεν ξεκίνησε μέσα σε 15 δευτερόλεπτα. Δες το target/server.log:"
    cat target/server.log || true
    exit 1
fi

echo "3/3 Εκτέλεση του EvaluationSystem..."
if [ "$#" -gt 0 ]; then
    mvn -q exec:java -Dexec.mainClass="gr.aueb.dmst.evaluation.EvaluationSystem" -Dexec.args="$*"
else
    mvn -q exec:java -Dexec.mainClass="gr.aueb.dmst.evaluation.EvaluationSystem"
fi

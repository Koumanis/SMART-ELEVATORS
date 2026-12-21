# Smart Elevators

Σύστημα διαχείρισης και αξιολόγησης απόδοσης ανελκυστήρων (AUEB DMST), υλοποιημένο σε Java 17 και Maven.

## Δομή Έργου

* `gr.aueb.dmst.central` — `RestServer`, `Dispatcher`, `CallRequest` (REST API στο `http://localhost:8080/api`)
* `gr.aueb.dmst.elevator` — `ElevatorModel` (μοντέλο και κίνηση ανελκυστήρων)
* `gr.aueb.dmst.evaluation` — `EvaluationSystem` (αυτόματη αποστολή κλήσεων & μετρήσεις) και `EvaluationReportGenerator` (ασφαλής εξαγωγή CSV & HTML dashboard)
* `gr.aueb.dmst.ui` — `TerminalUI` (διεπαφή τερματικού)
* `src/main/resources/web/index.html` — Web monitor (`Vertical Transit Controller`)

## Απαιτήσεις

* Java 17+ (το `pom.xml` χρησιμοποιεί `source`/`target` 17)
* Apache Maven 3.x

## Γρήγορη Εκτέλεση Αξιολόγησης (1 εντολή)

Το script `run-evaluation.sh` μεταγλωττίζει το έργο, ξεκινά τον `RestServer` στο παρασκήνιο (με logs στο `target/server.log`), περιμένει να ανοίξει το port `8080`, εκτελεί το `EvaluationSystem` και τερματίζει αυτόματα τον server μόλις ολοκληρωθεί η διαδικασία:

```bash
bash run-evaluation.sh
```

## Χειροκίνητη Εκτέλεση

1. **Εκκίνηση του REST Server** (port `8080`):
   ```bash
   mvn -q exec:java -Dexec.mainClass="gr.aueb.dmst.central.RestServer"
   ```

2. **Εκτέλεση του `EvaluationSystem`** (σε δεύτερο τερματικό):
   ```bash
   mvn -q exec:java -Dexec.mainClass="gr.aueb.dmst.evaluation.EvaluationSystem"
   ```
   Προαιρετικά ορίσματα με τη σειρά `[numCalls] [maxFloor] [delayMs] [mode] [serverUrl]` (προεπιλογές: `10`, `199`, `200`, `SUITE`, `http://localhost:8080/api`):
   ```bash
   mvn -q exec:java -Dexec.mainClass="gr.aueb.dmst.evaluation.EvaluationSystem" -Dexec.args="10 199 200 SUITE http://localhost:8080/api"
   ```
   Διαθέσιμα modes: `SUITE` (`MORNING_RUSH`, `INTERFLOOR`, `EVENING_RUSH`), `MORNING_RUSH`, `INTERFLOOR`, `EVENING_RUSH`, `RANDOM`.

## Αναφορές Αξιολόγησης

Μετά την ολοκλήρωση μιας εκτέλεσης παράγονται τα παρακάτω αρχεία:

* `target/evaluation-report.csv` — αναλυτικές μετρήσεις ανά κλήση (UTF-8, quote-aware escaping)
* `target/evaluation-report.html` — διαδραστικό Analytics Dashboard με KPIs, πίνακες και γραφήματα (με HTML/JS escaping)

## Έλεγχοι (Unit Tests)

```bash
mvn test
```

Η σουίτα περιλαμβάνει ελέγχους για `CallRequestTest`, `DispatcherTest`, `ElevatorModelTest`, `EvaluationSystemTest`, `EvaluationReportGeneratorTest` και `TerminalUITest`. Το `EvaluationSystemTest` χρησιμοποιεί προσωρινό mock HTTP server και `@TempDir`, οπότε δεν απαιτεί να τρέχει ο `RestServer` και δεν αντικαθιστά τις αναφορές στον φάκελο `target/`.

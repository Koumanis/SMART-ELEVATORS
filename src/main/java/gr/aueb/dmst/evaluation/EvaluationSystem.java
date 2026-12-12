package gr.aueb.dmst.evaluation;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Σύστημα αυτόματης αξιολόγησης (benchmarking) για τους ανελκυστήρες.
 * Λειτουργεί ως εξωτερικός client που στέλνει μαζικές κλήσεις στον REST Server,
 * παρακολουθεί τον στόλο μέχρι να εξυπηρετηθούν όλοι οι επιβάτες (IDLE)
 * και καταγράφει χρόνους απόκρισης, συνολικό χρόνο αποσυμφόρησης και κατανομή φόρτου.
 */
public class EvaluationSystem {

    // Προεπιλεγμένες ρυθμίσεις προσομοίωσης
    private static final String DEFAULT_SERVER_URL = "http://localhost:8080/api";
    private static final int DEFAULT_CALLS_PER_SCENARIO = 10;
    private static final int DEFAULT_MAX_FLOOR = 199;
    private static final int DEFAULT_DELAY_MS = 200;
    private static final String DEFAULT_MODE = "SUITE";

    // Ρυθμίσεις παρακολούθησης (polling) μέχρι να ολοκληρώσουν όλοι οι ανελκυστήρες
    private static final long POLL_INTERVAL_MS = 500;
    private static final long MAX_WAIT_TIMEOUT_MS = 90_000;

    private final String serverUrl;
    private final int numCalls;
    private final int maxFloor;
    private final int delayMs;
    private final String mode;
    private final HttpClient httpClient;
    private final ObjectMapper mapper;
    private final List<String[]> csvRecords;

    public EvaluationSystem(String serverUrl, int numCalls, int maxFloor, int delayMs, String mode) {
        this.serverUrl = serverUrl;
        this.numCalls = numCalls;
        this.maxFloor = maxFloor;
        this.delayMs = delayMs;
        this.mode = mode.toUpperCase(Locale.ROOT);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        this.mapper = new ObjectMapper();
        this.csvRecords = new ArrayList<>();
    }

    /**
     * Κύρια ροή εκτέλεσης:
     * 1. Ελέγχει τη σύνδεση με τον server και καταγράφει πού βρίσκεται αρχικά κάθε ασανσέρ.
     * 2. Τρέχει τα επιλεγμένα σενάρια, περιμένοντας σε κάθε ένα να αδειάσουν όλοι οι ανελκυστήρες.
     * 3. Τυπώνει τον συγκεντρωτικό πίνακα και εξάγει τα αρχεία CSV και HTML.
     */
    public void execute() {
        printHeader();

        // Ανάκτηση αρχικής εικόνας του στόλου πριν ξεκινήσουν οι κλήσεις
        List<ElevatorSnapshot> initialFleet = fetchElevators();
        if (initialFleet == null) {
            System.err.println("[ΣΦΑΛΜΑ] Αδυναμία σύνδεσης στον REST Server (" + serverUrl + ").");
            System.err.println("Βεβαιωθείτε ότι τρέχει πρώτα ο RestServer.");
            return;
        }

        // Αποθηκεύουμε τον αρχικό όροφο κάθε ανελκυστήρα για να υπολογίσουμε στο τέλος τη μετατόπισή του
        Map<String, Integer> initialFloors = new LinkedHashMap<>();
        System.out.println("Σύνδεση επιτυχής! Αρχική κατάσταση στόλου (" + initialFleet.size() + " ανελκυστήρες):");
        for (ElevatorSnapshot elev : initialFleet) {
            String id = elev.safeId();
            int floor = elev.currentFloor();
            initialFloors.put(id, floor);
            System.out.printf("   • Μονάδα %-2s | Αρχικός Όροφος: %3d | Κατεύθυνση: %s%n",
                    id, floor, elev.safeDirection());
        }

        // Αν το mode είναι SUITE, τρέχουμε διαδοχικά και τα 3 σενάρια αιχμής
        List<String> scenariosToRun = new ArrayList<>();
        if ("SUITE".equals(mode)) {
            scenariosToRun.add("MORNING_RUSH");
            scenariosToRun.add("INTERFLOOR");
            scenariosToRun.add("EVENING_RUSH");
        } else {
            scenariosToRun.add(mode);
        }

        List<ScenarioResult> results = new ArrayList<>();
        for (String scenario : scenariosToRun) {
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
            results.add(runScenario(scenario));
        }

        // Ανάκτηση τελικής θέσης στόλου (εφόσον έχουν ολοκληρωθεί όλες οι κλήσεις)
        List<ElevatorSnapshot> finalFleet = fetchElevators();

        printExecutiveSummary(results, initialFloors, finalFleet);
        exportCsvReport();
    }

    /**
     * Εκτελεί ένα σενάριο: στέλνει τις κλήσεις, μετράει το API latency κάθε αιτήματος
     * και στη συνέχεια περιμένει μέχρι όλοι οι ανελκυστήρες να επιστρέψουν σε IDLE,
     * υπολογίζοντας τον συνολικό χρόνο αποσυμφόρησης (Clearance Time).
     */
    private ScenarioResult runScenario(String scenario) {
        System.out.println("\n-------------------------------------------------------------------------");
        System.out.printf("ΕΚΤΕΛΕΣΗ ΣΕΝΑΡΙΟΥ: %-14s (%d κλήσεις | Όροφοι 0-%d | Delay %dms)%n",
                scenario, numCalls, maxFloor, delayMs);
        System.out.println("-------------------------------------------------------------------------");

        Random random = new Random();
        int successCount = 0;
        int failCount = 0;
        long totalLatencyMs = 0;
        long minLatencyMs = Long.MAX_VALUE;
        long maxLatencyMs = 0;
        int totalDistanceFloors = 0;

        // Εκκίνηση χρονομέτρου για ολόκληρο το σενάριο
        long scenarioStartNs = System.nanoTime();

        for (int i = 1; i <= numCalls; i++) {
            int[] pair = generateTrip(scenario, random);
            int source = pair[0];
            int dest = pair[1];
            int distance = Math.abs(dest - source);
            totalDistanceFloors += distance;

            // Χρονομέτρηση του HTTP POST αιτήματος στον Dispatcher
            long reqStartNs = System.nanoTime();
            DispatchOutcome outcome = sendCall(source, dest);
            long latencyMs = (System.nanoTime() - reqStartNs) / 1_000_000;

            if (outcome.success) {
                successCount++;
                totalLatencyMs += latencyMs;
                if (latencyMs < minLatencyMs) minLatencyMs = latencyMs;
                if (latencyMs > maxLatencyMs) maxLatencyMs = latencyMs;

                String assignedInfo = outcome.assignedElevator != null
                        ? " -> Ανελκυστήρας " + outcome.assignedElevator
                        : "";
                System.out.printf("  [%02d/%02d] Όροφος %3d -> %3d (Απόσταση: %3d όρ.) | 200 OK (%2d ms)%s%n",
                        i, numCalls, source, dest, distance, latencyMs, assignedInfo);
            } else {
                failCount++;
                System.out.printf("  [%02d/%02d] Όροφος %3d -> %3d | ΑΠΟΤΥΧΙΑ%n", i, numCalls, source, dest);
            }

            // Καταγραφή της μέτρησης για την εξαγωγή του CSV
            csvRecords.add(new String[]{
                    scenario,
                    String.valueOf(i),
                    String.valueOf(source),
                    String.valueOf(dest),
                    String.valueOf(distance),
                    outcome.success ? "SUCCESS" : "FAILED",
                    String.valueOf(latencyMs),
                    outcome.assignedElevator != null ? outcome.assignedElevator : "N/A"
            });

            if (i < numCalls && delayMs > 0 && !sleepQuietly(delayMs)) {
                System.out.println("  [!] Η αποστολή κλήσεων διακόπηκε (interrupted).");
                break;
            }
        }

        // Χρόνος που χρειάστηκε μόνο για να σταλούν όλες οι κλήσεις στον server
        long dispatchDurationMs = (System.nanoTime() - scenarioStartNs) / 1_000_000;
        if (minLatencyMs == Long.MAX_VALUE) minLatencyMs = 0;

        // Αναμονή μέχρι να εξυπηρετηθούν όλες οι κλήσεις και να γίνουν όλοι οι ανελκυστήρες IDLE
        WaitOutcome waitOutcome = waitForFleetIdle(scenarioStartNs);

        return new ScenarioResult(
                scenario, numCalls, successCount, failCount,
                totalDistanceFloors, totalLatencyMs, minLatencyMs, maxLatencyMs,
                dispatchDurationMs, waitOutcome.totalCompletionMs, waitOutcome.timedOut
        );
    }

    /**
     * Ρωτάει περιοδικά τον server (κάθε 500ms) για την κατάσταση των ανελκυστήρων.
     * Σταματάει όταν όλοι οι ανελκυστήρες έχουν direction="IDLE" και moving=false,
     * επιστρέφοντας τον συνολικό χρόνο που πέρασε από την αρχή του σεναρίου.
     */
    private WaitOutcome waitForFleetIdle(long scenarioStartNs) {
        System.out.println("  >> Όλες οι κλήσεις εστάλησαν. Αναμονή ολοκλήρωσης διαδρομών στόλου...");
        if (!sleepQuietly(300)) {
            long elapsedMs = (System.nanoTime() - scenarioStartNs) / 1_000_000;
            System.out.println("  [!] Η αναμονή στόλου διακόπηκε (interrupted).");
            return new WaitOutcome(elapsedMs, true);
        }

        int pollCount = 0;
        while (!Thread.currentThread().isInterrupted()) {
            long elapsedMs = (System.nanoTime() - scenarioStartNs) / 1_000_000;
            if (elapsedMs >= MAX_WAIT_TIMEOUT_MS) {
                System.out.printf("  [!] Όριο αναμονής (%d δευτ.) — κάποιοι ανελκυστήρες κινούνται ακόμα.%n",
                        MAX_WAIT_TIMEOUT_MS / 1000);
                return new WaitOutcome(elapsedMs, true);
            }

            List<ElevatorSnapshot> fleet = fetchElevators();
            if (fleet != null && !fleet.isEmpty()) {
                boolean allIdle = true;
                StringBuilder statusLine = new StringBuilder();

                for (int i = 0; i < fleet.size(); i++) {
                    ElevatorSnapshot elev = fleet.get(i);
                    String id = elev.safeId();
                    int floor = elev.currentFloor();
                    String dir = elev.safeDirection();

                    // Αν έστω και ένας ανελκυστήρας κινείται ή δεν είναι IDLE, συνεχίζουμε την αναμονή
                    if (!"IDLE".equalsIgnoreCase(dir) || elev.moving()) {
                        allIdle = false;
                    }

                    if (i > 0) statusLine.append(" | ");
                    statusLine.append(String.format("%s: όρ.%3d (%-4s)", id, floor, dir));
                }

                if (allIdle) {
                    long totalCompletionMs = (System.nanoTime() - scenarioStartNs) / 1_000_000;
                    System.out.printf("  [OK] Όλος ο στόλος επέστρεψε σε IDLE! Συνολικός χρόνος: %.2f δευτ.%n",
                            totalCompletionMs / 1000.0);
                    return new WaitOutcome(totalCompletionMs, false);
                }

                // Εμφανίζουμε ζωντανή πρόοδο κάθε 2 δευτερόλεπτα (4 έλεγχοι * 500ms)
                pollCount++;
                if (pollCount % 4 == 0) {
                    System.out.printf("     [%5.1fs] %s%n", elapsedMs / 1000.0, statusLine);
                }
            }

            if (!sleepQuietly(POLL_INTERVAL_MS)) {
                long interruptedElapsedMs = (System.nanoTime() - scenarioStartNs) / 1_000_000;
                System.out.println("  [!] Η αναμονή στόλου διακόπηκε (interrupted).");
                return new WaitOutcome(interruptedElapsedMs, true);
            }
        }

        long interruptedElapsedMs = (System.nanoTime() - scenarioStartNs) / 1_000_000;
        return new WaitOutcome(interruptedElapsedMs, true);
    }

    /**
     * Δημιουργεί μια τυχαία διαδρομή επιβάτη ανάλογα με το σενάριο αιχμής:
     * - MORNING_RUSH: 80% πιθανότητα αναχώρησης από το ισόγειο (0) προς πάνω ορόφους.
     * - EVENING_RUSH: 80% πιθανότητα επιστροφής από πάνω ορόφους προς το ισόγειο (0).
     * - INTERFLOOR:   Μετακινήσεις μεταξύ ενδιάμεσων ορόφων.
     */
    private int[] generateTrip(String scenario, Random random) {
        if (maxFloor <= 0) {
            return new int[]{0, 1};
        }
        int source;
        int dest;

        switch (scenario) {
            case "MORNING_RUSH":
                source = (random.nextDouble() < 0.80) ? 0 : random.nextInt(maxFloor + 1);
                dest = random.nextInt(maxFloor) + 1;
                break;
            case "EVENING_RUSH":
                source = random.nextInt(maxFloor) + 1;
                dest = (random.nextDouble() < 0.80) ? 0 : random.nextInt(maxFloor + 1);
                break;
            case "INTERFLOOR":
                source = random.nextInt(maxFloor) + 1;
                dest = random.nextInt(maxFloor) + 1;
                break;
            case "RANDOM":
            default:
                source = random.nextInt(maxFloor + 1);
                dest = random.nextInt(maxFloor + 1);
                break;
        }

        while (dest == source) {
            dest = random.nextInt(maxFloor + 1);
        }
        return new int[]{source, dest};
    }

    // Ζητάει από το GET /api/elevators την τρέχουσα κατάσταση όλων των ανελκυστήρων
    private List<ElevatorSnapshot> fetchElevators() {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(serverUrl + "/elevators"))
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200 && response.body() != null) {
                return mapper.readValue(response.body(), new TypeReference<List<ElevatorSnapshot>>() {});
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
        }
        return null;
    }

    // Στέλνει μια νέα κλήση επιβάτη σε μορφή JSON στο POST /api/calls
    private DispatchOutcome sendCall(int sourceFloor, int destinationFloor) {
        try {
            String payload = String.format("{\"sourceFloor\":%d,\"destinationFloor\":%d}",
                    sourceFloor, destinationFloor);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(serverUrl + "/calls"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            boolean ok = response.statusCode() >= 200 && response.statusCode() < 300;
            String assigned = null;
            String bodyText = response.body() != null ? response.body() : "";

            if (ok && !bodyText.isBlank()) {
                try {
                    CallDispatchResponse dispatchResponse = mapper.readValue(bodyText, CallDispatchResponse.class);
                    assigned = dispatchResponse.resolvedElevatorId();
                } catch (Exception ignored) {
                }
            }
            return new DispatchOutcome(ok, assigned);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new DispatchOutcome(false, null);
        } catch (Exception e) {
            return new DispatchOutcome(false, null);
        }
    }

    private void printHeader() {
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        System.out.println("=========================================================================");
        System.out.println("            SMART ELEVATORS — PERFORMANCE EVALUATION SYSTEM              ");
        System.out.println("=========================================================================");
        System.out.println("Ημερομηνία: " + timestamp + " | Endpoint: " + serverUrl + " | Mode: " + mode);
    }

    // Τυπώνει τον συγκεντρωτικό πίνακα συμπεριλαμβάνοντας τον συνολικό χρόνο ολοκλήρωσης ανά σενάριο
    private void printExecutiveSummary(List<ScenarioResult> results,
                                       Map<String, Integer> initialFloors,
                                       List<ElevatorSnapshot> finalFleet) {
        System.out.println("\n==================================================================================");
        System.out.println("                       ΣΥΓΚΕΝΤΡΩΤΙΚΑ ΑΠΟΤΕΛΕΣΜΑΤΑ ΑΞΙΟΛΟΓΗΣΗΣ                      ");
        System.out.println("==================================================================================");
        System.out.printf("%-14s | %-8s | %-10s | %-11s | %-12s | %-13s%n",
                "Σενάριο", "Επιτυχία", "Μ.Ο. Απόστ.", "Avg Latency", "Throughput", "Χρόνος Ολοκλ.");
        System.out.println("----------------------------------------------------------------------------------");

        int grandTotalCalls = 0;
        int grandTotalSuccess = 0;
        long grandTotalLatency = 0;
        int grandTotalFloors = 0;
        long grandTotalCompletionMs = 0;

        for (ScenarioResult r : results) {
            double successPct = r.totalCalls > 0 ? (r.successCount * 100.0 / r.totalCalls) : 0.0;
            double avgDist = r.totalCalls > 0 ? (double) r.totalDistanceFloors / r.totalCalls : 0.0;
            double avgLat = r.successCount > 0 ? (double) r.totalLatencyMs / r.successCount : 0.0;
            double throughput = r.dispatchDurationMs > 0 ? (r.successCount * 1000.0) / r.dispatchDurationMs : 0.0;
            double completionSec = r.totalCompletionMs / 1000.0;
            String timeoutMark = r.timedOut ? "*" : "";

            System.out.printf("%-14s | %5.1f%%   | %6.1f όρ. | %8.2f ms | %6.2f req/s | %7.2f s%s%n",
                    r.scenario, successPct, avgDist, avgLat, throughput, completionSec, timeoutMark);

            grandTotalCalls += r.totalCalls;
            grandTotalSuccess += r.successCount;
            grandTotalLatency += r.totalLatencyMs;
            grandTotalFloors += r.totalDistanceFloors;
            grandTotalCompletionMs += r.totalCompletionMs;
        }

        System.out.println("----------------------------------------------------------------------------------");
        double overallSuccess = grandTotalCalls > 0 ? (grandTotalSuccess * 100.0 / grandTotalCalls) : 0.0;
        double overallAvgDist = grandTotalCalls > 0 ? (double) grandTotalFloors / grandTotalCalls : 0.0;
        double overallAvgLat = grandTotalSuccess > 0 ? (double) grandTotalLatency / grandTotalSuccess : 0.0;
        double grandTotalSec = grandTotalCompletionMs / 1000.0;

        System.out.printf("ΣΥΝΟΛΟ (%2d κλ.) | %5.1f%%   | %6.1f όρ. | %8.2f ms | -            | %7.2f s%n",
                grandTotalCalls, overallSuccess, overallAvgDist, overallAvgLat, grandTotalSec);

        if (finalFleet != null) {
            System.out.println("\nΤελική Κατάσταση & Μετατόπιση Στόλου Ανελκυστήρων:");
            for (ElevatorSnapshot elev : finalFleet) {
                String id = elev.safeId();
                int finalFloor = elev.currentFloor();
                int startFloor = initialFloors.getOrDefault(id, 0);
                int netDisplacement = Math.abs(finalFloor - startFloor);

                System.out.printf("   • Μονάδα %-2s | Όροφος: %3d -> %3d (Μετατόπιση: %3d όρ.) | Κατεύθυνση: %-4s | Κίνηση: %s%n",
                        id, startFloor, finalFloor, netDisplacement, elev.safeDirection(), elev.moving());
            }
        }
        System.out.println("==================================================================================");
    }

    // Αποθηκεύει αναλυτικά κάθε κλήση σε αρχείο CSV και στη συνέχεια παράγει το HTML dashboard
    private void exportCsvReport() {
        try {
            File targetDir = new File("target");
            if (!targetDir.exists()) {
                targetDir.mkdirs();
            }
            File csvFile = new File(targetDir, "evaluation-report.csv");
            try (PrintWriter writer = new PrintWriter(new FileWriter(csvFile, StandardCharsets.UTF_8))) {
                writer.println("Scenario,CallIndex,SourceFloor,DestinationFloor,TripDistance,Status,ApiLatencyMs,AssignedElevator");
                for (String[] row : csvRecords) {
                    writer.println(String.join(",", row));
                }
            }
            System.out.println("Αναλυτικό αρχείο μετρήσεων εξήχθη στο: " + csvFile.getPath());
            generateHtmlReport(csvFile.getPath(), "target/evaluation-report.html");
        } catch (Exception e) {
            System.err.println("Προειδοποίηση: Αδυναμία εγγραφής CSV (" + e.getMessage() + ")");
        }
    }

    private boolean sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    // DTO αναπαράστασης της JSON απόκρισης του GET /api/elevators
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ElevatorSnapshot(String id, int currentFloor, String direction, boolean moving) {
        String safeId() {
            return id != null ? id : "N/A";
        }

        String safeDirection() {
            return direction != null ? direction : "IDLE";
        }
    }

    // DTO αναπαράστασης της JSON απόκρισης του POST /api/calls
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record CallDispatchResponse(String assignedElevatorId, String elevatorId, String id) {
        String resolvedElevatorId() {
            if (assignedElevatorId != null) {
                return assignedElevatorId;
            }
            if (elevatorId != null) {
                return elevatorId;
            }
            return id;
        }
    }

    // Βοηθητική κλάση με τα συγκεντρωτικά στατιστικά κάθε σεναρίου
    private static class ScenarioResult {
        final String scenario;
        final int totalCalls;
        final int successCount;
        final int failCount;
        final int totalDistanceFloors;
        final long totalLatencyMs;
        final long minLatencyMs;
        final long maxLatencyMs;
        final long dispatchDurationMs;
        final long totalCompletionMs;
        final boolean timedOut;

        ScenarioResult(String scenario, int totalCalls, int successCount, int failCount,
                       int totalDistanceFloors, long totalLatencyMs, long minLatencyMs,
                       long maxLatencyMs, long dispatchDurationMs, long totalCompletionMs,
                       boolean timedOut) {
            this.scenario = scenario;
            this.totalCalls = totalCalls;
            this.successCount = successCount;
            this.failCount = failCount;
            this.totalDistanceFloors = totalDistanceFloors;
            this.totalLatencyMs = totalLatencyMs;
            this.minLatencyMs = minLatencyMs;
            this.maxLatencyMs = maxLatencyMs;
            this.dispatchDurationMs = dispatchDurationMs;
            this.totalCompletionMs = totalCompletionMs;
            this.timedOut = timedOut;
        }
    }

    // Βοηθητική κλάση για το αποτέλεσμα αναμονής του στόλου
    private static class WaitOutcome {
        final long totalCompletionMs;
        final boolean timedOut;

        WaitOutcome(long totalCompletionMs, boolean timedOut) {
            this.totalCompletionMs = totalCompletionMs;
            this.timedOut = timedOut;
        }
    }

    // Βοηθητική κλάση για την απάντηση του server σε μία μεμονωμένη κλήση
    private static class DispatchOutcome {
        final boolean success;
        final String assignedElevator;

        DispatchOutcome(boolean success, String assignedElevator) {
            this.success = success;
            this.assignedElevator = assignedElevator;
        }
    }

    public static void main(String[] args) {
        int numCalls = DEFAULT_CALLS_PER_SCENARIO;
        int maxFloor = DEFAULT_MAX_FLOOR;
        int delayMs = DEFAULT_DELAY_MS;
        String mode = DEFAULT_MODE;
        String serverUrl = DEFAULT_SERVER_URL;

        try {
            if (args.length >= 1) numCalls = Integer.parseInt(args[0]);
            if (args.length >= 2) maxFloor = Integer.parseInt(args[1]);
            if (args.length >= 3) delayMs = Integer.parseInt(args[2]);
            if (args.length >= 4) mode = args[3];
            if (args.length >= 5) serverUrl = args[4];
        } catch (NumberFormatException e) {
            System.err.println("Μη έγκυρες αριθμητικές παράμετροι. Χρήση προεπιλεγμένων τιμών.");
        }

        new EvaluationSystem(serverUrl, numCalls, maxFloor, delayMs, mode).execute();
    }

    /**
     * Ομαδοποιεί τις μετρήσεις του CSV ανά σενάριο και δημιουργεί διαδραστικό
     * HTML Analytics Dashboard με KPI cards, γραφήματα Chart.js και πίνακες.
     */
    private static void generateHtmlReport(String csvPath, String htmlPath) {
        try {
            Path source = Path.of(csvPath);
            if (!Files.exists(source)) {
                System.err.println("⚠️ Δεν βρέθηκε το αρχείο CSV: " + csvPath);
                return;
            }

            List<String> lines = Files.readAllLines(source, StandardCharsets.UTF_8);
            if (lines.size() < 2) {
                return;
            }

            String[] headers = lines.get(0).split(",");
            int distanceCol = -1;
            int latencyCol = -1;
            int statusCol = -1;

            for (int c = 0; c < headers.length; c++) {
                String h = headers[c].trim().toLowerCase(Locale.ROOT);
                if (h.contains("distance")) distanceCol = c;
                else if (h.contains("latency") || h.contains("ms") || h.contains("response")) latencyCol = c;
                else if (h.contains("status") || h.contains("success")) statusCol = c;
            }

            // Ομαδοποίηση των εγγραφών ανά σενάριο
            Map<String, List<String[]>> groupedByScenario = new LinkedHashMap<>();
            List<String[]> allRows = new ArrayList<>();

            for (int i = 1; i < lines.size(); i++) {
                String line = lines.get(i).trim();
                if (line.isEmpty()) continue;
                String[] cols = line.split(",");
                allRows.add(cols);
                String scenarioName = cols[0].trim();
                groupedByScenario.computeIfAbsent(scenarioName, k -> new ArrayList<>()).add(cols);
            }

            int totalCalls = allRows.size();
            double totalDistance = 0;
            double totalLatency = 0;
            int latencyCount = 0;
            int totalSuccess = 0;

            List<String> chartLabels = new ArrayList<>();
            List<String> chartTotalDist = new ArrayList<>();
            List<String> chartAvgDist = new ArrayList<>();
            List<String> chartAvgLat = new ArrayList<>();
            List<String> chartSuccess = new ArrayList<>();

            StringBuilder scenarioRowsHtml = new StringBuilder();
            for (Map.Entry<String, List<String[]>> entry : groupedByScenario.entrySet()) {
                String scenario = entry.getKey();
                List<String[]> sRows = entry.getValue();

                double sDist = 0;
                double sLat = 0;
                int sLatCount = 0;
                int sSuccess = 0;

                for (String[] r : sRows) {
                    if (distanceCol >= 0 && distanceCol < r.length) {
                        sDist += parseSafeDouble(r[distanceCol]);
                    }
                    if (latencyCol >= 0 && latencyCol < r.length) {
                        sLat += parseSafeDouble(r[latencyCol]);
                        sLatCount++;
                    }
                    if (statusCol >= 0 && statusCol < r.length) {
                        String st = r[statusCol].trim().toLowerCase(Locale.ROOT);
                        if (st.equals("200") || st.equals("ok") || st.equals("success") || st.equals("true")) {
                            sSuccess++;
                        }
                    } else {
                        sSuccess++;
                    }
                }

                totalDistance += sDist;
                totalLatency += sLat;
                latencyCount += sLatCount;
                totalSuccess += sSuccess;

                double avgDist = sRows.isEmpty() ? 0 : sDist / sRows.size();
                double avgLat = sLatCount > 0 ? sLat / sLatCount : 0;
                String latText = sLatCount > 0 ? String.format("%.2f ms", avgLat) : "—";
                double successPct = sRows.isEmpty() ? 0 : (sSuccess * 100.0) / sRows.size();

                chartLabels.add("\"" + scenario.replace("\"", "\\\"") + "\"");
                chartTotalDist.add(String.format(Locale.US, "%.1f", sDist));
                chartAvgDist.add(String.format(Locale.US, "%.2f", avgDist));
                chartAvgLat.add(String.format(Locale.US, "%.2f", avgLat));
                chartSuccess.add(String.format(Locale.US, "%.1f", successPct));

                scenarioRowsHtml.append(String.format(
                    "<tr><td><span class=\"badge\">%s</span></td><td>%d</td><td>%.0f όροφοι</td><td>%.1f όροφοι</td><td>%s</td><td>%.1f%%</td></tr>\n",
                    scenario, sRows.size(), sDist, avgDist, latText, successPct
                ));
            }

            double overallAvgDistance = totalCalls > 0 ? totalDistance / totalCalls : 0;
            boolean hasLatency = latencyCount > 0;
            String fourthKpiLabel = hasLatency ? "Μέσο API Latency" : "Ποσοστό Επιτυχίας";
            String fourthKpiValue = hasLatency
                ? String.format("%.2f ms", totalLatency / latencyCount)
                : String.format("%.1f%%", totalCalls > 0 ? (totalSuccess * 100.0) / totalCalls : 0);

            String secondMetricLabel = hasLatency ? "Μέσο Latency (ms)" : "Ποσοστό Επιτυχίας";
            String secondMetricData = String.join(", ", hasLatency ? chartAvgLat : chartSuccess);

            StringBuilder detailHeaderHtml = new StringBuilder("<tr>");
            for (String h : headers) {
                detailHeaderHtml.append("<th>").append(h.trim()).append("</th>");
            }
            detailHeaderHtml.append("</tr>");

            StringBuilder detailRowsHtml = new StringBuilder();
            for (String[] r : allRows) {
                detailRowsHtml.append("<tr>");
                for (int c = 0; c < r.length; c++) {
                    if (c == 0) {
                        detailRowsHtml.append("<td><span class=\"badge\">").append(r[c].trim()).append("</span></td>");
                    } else {
                        detailRowsHtml.append("<td>").append(r[c].trim()).append("</td>");
                    }
                }
                detailRowsHtml.append("</tr>\n");
            }

            String html = """
                <!DOCTYPE html>
                <html lang="el">
                <head>
                    <meta charset="UTF-8">
                    <title>Smart Elevators - Analytics Dashboard</title>
                    <script src="https://cdn.jsdelivr.net/npm/chart.js"></script>
                    <style>
                        body { background: #0f172a; color: #f8fafc; font-family: 'Segoe UI', system-ui, sans-serif; margin: 0; padding: 32px; }
                        .container { max-width: 1140px; margin: 0 auto; }
                        h1 { color: #38bdf8; margin-bottom: 6px; font-size: 1.75rem; }
                        h2 { color: #e2e8f0; font-size: 1.05rem; margin-top: 0; margin-bottom: 14px; }
                        .subtitle { color: #94a3b8; margin-bottom: 26px; }
                        .kpi-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(220px, 1fr)); gap: 16px; margin-bottom: 24px; }
                        .kpi-card { background: #1e293b; border: 1px solid #334155; border-radius: 12px; padding: 20px; }
                        .kpi-label { color: #94a3b8; font-size: 0.82rem; text-transform: uppercase; letter-spacing: 0.05em; }
                        .kpi-value { font-size: 1.75rem; font-weight: 700; margin-top: 8px; color: #38bdf8; }
                        .charts-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(440px, 1fr)); gap: 20px; margin-bottom: 24px; }
                        .card { background: #1e293b; border: 1px solid #334155; border-radius: 12px; padding: 22px; margin-bottom: 24px; overflow-x: auto; }
                        .charts-grid .card { margin-bottom: 0; }
                        .chart-box { position: relative; height: 270px; }
                        table { width: 100%%; border-collapse: collapse; }
                        th, td { padding: 11px 14px; border-bottom: 1px solid #334155; text-align: left; font-size: 0.92rem; }
                        th { color: #94a3b8; font-weight: 600; }
                        .badge { background: rgba(56, 189, 248, 0.15); color: #38bdf8; padding: 4px 10px; border-radius: 6px; font-weight: 600; font-size: 0.84rem; }
                    </style>
                </head>
                <body>
                    <div class="container">
                        <h1>🏢 Smart Elevators — Analytics Dashboard</h1>
                        <div class="subtitle">Αξιολόγηση απόδοσης στόλου, σύγκριση σεναρίων &amp; διαδραστικά γραφήματα</div>

                        <div class="kpi-grid">
                            <div class="kpi-card"><div class="kpi-label">Συνολικές Κλήσεις</div><div class="kpi-value">%d</div></div>
                            <div class="kpi-card"><div class="kpi-label">Συνολική Μετατόπιση</div><div class="kpi-value" style="color:#a78bfa;">%.0f όροφοι</div></div>
                            <div class="kpi-card"><div class="kpi-label">Μέση Διαδρομή Κλήσης</div><div class="kpi-value" style="color:#34d399;">%.1f όροφοι</div></div>
                            <div class="kpi-card"><div class="kpi-label">%s</div><div class="kpi-value" style="color:#fbbf24;">%s</div></div>
                        </div>

                        <div class="charts-grid">
                            <div class="card">
                                <h2>Συνολική Μετατόπιση ανά Σενάριο (όροφοι)</h2>
                                <div class="chart-box"><canvas id="totalDistChart"></canvas></div>
                            </div>
                            <div class="card">
                                <h2>Μέση Διαδρομή &amp; Απόκριση ανά Σενάριο</h2>
                                <div class="chart-box"><canvas id="avgMetricsChart"></canvas></div>
                            </div>
                        </div>

                        <div class="card">
                            <h2>Σύνοψη Αποτελεσμάτων ανά Σενάριο</h2>
                            <table>
                                <thead>
                                    <tr>
                                        <th>Σενάριο</th>
                                        <th>Κλήσεις</th>
                                        <th>Συνολική Μετατόπιση</th>
                                        <th>Μέση Απόσταση</th>
                                        <th>Μέσο Latency</th>
                                        <th>Επιτυχία</th>
                                    </tr>
                                </thead>
                                <tbody>%s</tbody>
                            </table>
                        </div>

                        <div class="card">
                            <h2>Αναλυτικό Αρχείο Κλήσεων</h2>
                            <table><thead>%s</thead><tbody>%s</tbody></table>
                        </div>
                    </div>

                    <script>
                        const labels = [%s];
                        const totalDistData = [%s];
                        const avgDistData = [%s];
                        const secondMetricData = [%s];
                        const secondMetricLabel = "%s";

                        Chart.defaults.color = '#94a3b8';
                        Chart.defaults.borderColor = '#334155';

                        new Chart(document.getElementById('totalDistChart'), {
                            type: 'bar',
                            data: {
                                labels: labels,
                                datasets: [{
                                    label: 'Συνολικοί Όροφοι',
                                    data: totalDistData,
                                    backgroundColor: ['rgba(56, 189, 248, 0.75)', 'rgba(167, 139, 250, 0.75)', 'rgba(52, 211, 153, 0.75)'],
                                    borderColor: ['#38bdf8', '#a78bfa', '#34d399'],
                                    borderWidth: 1.5,
                                    borderRadius: 6
                                }]
                            },
                            options: {
                                responsive: true,
                                maintainAspectRatio: false,
                                plugins: { legend: { display: false } },
                                scales: { y: { beginAtZero: true } }
                            }
                        });

                        new Chart(document.getElementById('avgMetricsChart'), {
                            type: 'bar',
                            data: {
                                labels: labels,
                                datasets: [
                                    {
                                        label: 'Μέση Διαδρομή (όροφοι)',
                                        data: avgDistData,
                                        backgroundColor: 'rgba(52, 211, 153, 0.75)',
                                        borderColor: '#34d399',
                                        borderWidth: 1.5,
                                        borderRadius: 6,
                                        yAxisID: 'y'
                                    },
                                    {
                                        label: secondMetricLabel,
                                        data: secondMetricData,
                                        backgroundColor: 'rgba(251, 191, 36, 0.75)',
                                        borderColor: '#fbbf24',
                                        borderWidth: 1.5,
                                        borderRadius: 6,
                                        yAxisID: 'y1'
                                    }
                                ]
                            },
                            options: {
                                responsive: true,
                                maintainAspectRatio: false,
                                scales: {
                                    y: { type: 'linear', position: 'left', beginAtZero: true, title: { display: true, text: 'Όροφοι' } },
                                    y1: { type: 'linear', position: 'right', beginAtZero: true, grid: { drawOnChartArea: false }, title: { display: true, text: secondMetricLabel } }
                                }
                            }
                        });
                    </script>
                </body>
                </html>
                """.formatted(
                    totalCalls,
                    totalDistance,
                    overallAvgDistance,
                    fourthKpiLabel,
                    fourthKpiValue,
                    scenarioRowsHtml.toString(),
                    detailHeaderHtml.toString(),
                    detailRowsHtml.toString(),
                    String.join(", ", chartLabels),
                    String.join(", ", chartTotalDist),
                    String.join(", ", chartAvgDist),
                    secondMetricData,
                    secondMetricLabel
                );

            Path target = Path.of(htmlPath);
            if (target.getParent() != null) {
                Files.createDirectories(target.getParent());
            }
            Files.writeString(target, html, StandardCharsets.UTF_8);
            System.out.println("📊 Δημιουργήθηκε το διαδραστικό Analytics Dashboard: " + target.toAbsolutePath());

        } catch (IOException e) {
            System.err.println("❌ Σφάλμα κατά τη δημιουργία HTML: " + e.getMessage());
        }
    }

    private static double parseSafeDouble(String raw) {
        try {
            return Double.parseDouble(raw.trim().replace("%", ""));
        } catch (NumberFormatException e) {
            return 0.0;
        }
    }
}
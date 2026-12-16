package gr.aueb.dmst.evaluation;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Υπεύθυνη κλάση για την εξαγωγή των μετρήσεων αξιολόγησης σε CSV
 * και τη δημιουργία του διαδραστικού HTML Analytics Dashboard.
 */
public class EvaluationReportGenerator {

    static final String CSV_HEADER =
            "Scenario,CallIndex,SourceFloor,DestinationFloor,TripDistance,Status,ApiLatencyMs,AssignedElevator";

    /**
     * Εξάγει πρώτα το αρχείο CSV και στη συνέχεια παράγει το HTML dashboard από αυτό.
     */
    public void exportReports(List<String[]> csvRecords, String csvPath, String htmlPath) {
        try {
            Path csvFile = Path.of(csvPath);
            writeCsvReport(csvRecords, csvFile);
            System.out.println("Αναλυτικό αρχείο μετρήσεων εξήχθη στο: " + csvFile);
            generateHtmlReport(csvPath, htmlPath);
        } catch (IOException e) {
            System.err.println("Προειδοποίηση: Αδυναμία εγγραφής CSV (" + e.getMessage() + ")");
        }
    }

    /**
     * Γράφει τις εγγραφές σε αρχείο CSV με UTF-8 και σωστό escaping πεδίων.
     */
    public void writeCsvReport(List<String[]> csvRecords, Path csvFile) throws IOException {
        if (csvFile.getParent() != null) {
            Files.createDirectories(csvFile.getParent());
        }
        List<String> lines = new ArrayList<>();
        lines.add(CSV_HEADER);
        for (String[] row : csvRecords) {
            lines.add(formatCsvRow(row));
        }
        Files.write(csvFile, lines, StandardCharsets.UTF_8);
    }

    /**
     * Διαβάζει το CSV, υπολογίζει τα στατιστικά ανά σενάριο και παράγει το HTML report.
     */
    public void generateHtmlReport(String csvPath, String htmlPath) {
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

            List<String> headers = parseCsvLine(lines.get(0));
            ColumnMapping mapping = detectColumns(headers);
            List<List<String>> allRows = parseDataRows(lines);
            Map<String, List<List<String>>> groupedByScenario = groupRowsByScenario(allRows);

            ReportSummary summary = aggregateMetrics(groupedByScenario, mapping, allRows.size());
            String html = renderHtmlDashboard(headers, allRows, summary);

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

    private ColumnMapping detectColumns(List<String> headers) {
        int distanceCol = -1;
        int latencyCol = -1;
        int statusCol = -1;

        for (int c = 0; c < headers.size(); c++) {
            String h = headers.get(c).trim().toLowerCase(Locale.ROOT);
            if (h.contains("distance")) {
                distanceCol = c;
            } else if (h.contains("latency") || h.contains("ms") || h.contains("response")) {
                latencyCol = c;
            } else if (h.contains("status") || h.contains("success")) {
                statusCol = c;
            }
        }
        return new ColumnMapping(distanceCol, latencyCol, statusCol);
    }

    private List<List<String>> parseDataRows(List<String> lines) {
        List<List<String>> rows = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i).trim();
            if (!line.isEmpty()) {
                rows.add(parseCsvLine(line));
            }
        }
        return rows;
    }

    private Map<String, List<List<String>>> groupRowsByScenario(List<List<String>> allRows) {
        Map<String, List<List<String>>> grouped = new LinkedHashMap<>();
        for (List<String> cols : allRows) {
            if (!cols.isEmpty()) {
                String scenarioName = cols.get(0).trim();
                grouped.computeIfAbsent(scenarioName, k -> new ArrayList<>()).add(cols);
            }
        }
        return grouped;
    }

    private ReportSummary aggregateMetrics(Map<String, List<List<String>>> groupedByScenario,
                                           ColumnMapping mapping,
                                           int totalCalls) {
        double totalDistance = 0;
        double totalLatency = 0;
        int latencyCount = 0;
        int totalSuccess = 0;
        List<ScenarioMetrics> scenarioMetricsList = new ArrayList<>();

        for (Map.Entry<String, List<List<String>>> entry : groupedByScenario.entrySet()) {
            String scenario = entry.getKey();
            List<List<String>> sRows = entry.getValue();

            double sDist = 0;
            double sLat = 0;
            int sLatCount = 0;
            int sSuccess = 0;

            for (List<String> r : sRows) {
                if (mapping.distanceCol() >= 0 && mapping.distanceCol() < r.size()) {
                    sDist += parseSafeDouble(r.get(mapping.distanceCol()));
                }
                if (mapping.latencyCol() >= 0 && mapping.latencyCol() < r.size()) {
                    sLat += parseSafeDouble(r.get(mapping.latencyCol()));
                    sLatCount++;
                }
                if (mapping.statusCol() >= 0 && mapping.statusCol() < r.size()) {
                    String st = r.get(mapping.statusCol()).trim().toLowerCase(Locale.ROOT);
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
            boolean hasScenarioLatency = sLatCount > 0;
            double successPct = sRows.isEmpty() ? 0 : (sSuccess * 100.0) / sRows.size();

            scenarioMetricsList.add(new ScenarioMetrics(
                    scenario, sRows.size(), sDist, avgDist, avgLat, hasScenarioLatency, successPct
            ));
        }

        double overallAvgDistance = totalCalls > 0 ? totalDistance / totalCalls : 0;
        boolean hasLatency = latencyCount > 0;
        double overallAvgLatency = hasLatency ? totalLatency / latencyCount : 0;
        double overallSuccessPct = totalCalls > 0 ? (totalSuccess * 100.0) / totalCalls : 0;

        return new ReportSummary(
                totalCalls, totalDistance, overallAvgDistance,
                hasLatency, overallAvgLatency, overallSuccessPct,
                scenarioMetricsList
        );
    }

    private String renderHtmlDashboard(List<String> headers,
                                       List<List<String>> allRows,
                                       ReportSummary summary) {
        List<String> chartLabels = new ArrayList<>();
        List<String> chartTotalDist = new ArrayList<>();
        List<String> chartAvgDist = new ArrayList<>();
        List<String> chartAvgLat = new ArrayList<>();
        List<String> chartSuccess = new ArrayList<>();

        StringBuilder scenarioRowsHtml = new StringBuilder();
        for (ScenarioMetrics sm : summary.scenarios()) {
            String latText = sm.hasLatency() ? String.format("%.2f ms", sm.avgLatency()) : "—";
            chartLabels.add("\"" + escapeJsString(sm.scenario()) + "\"");
            chartTotalDist.add(String.format(Locale.US, "%.1f", sm.totalDistance()));
            chartAvgDist.add(String.format(Locale.US, "%.2f", sm.avgDistance()));
            chartAvgLat.add(String.format(Locale.US, "%.2f", sm.avgLatency()));
            chartSuccess.add(String.format(Locale.US, "%.1f", sm.successPct()));

            scenarioRowsHtml.append(String.format(
                    "<tr><td><span class=\"badge\">%s</span></td><td>%d</td><td>%.0f όροφοι</td><td>%.1f όροφοι</td><td>%s</td><td>%.1f%%</td></tr>\n",
                    escapeHtml(sm.scenario()),
                    sm.callCount(),
                    sm.totalDistance(),
                    sm.avgDistance(),
                    escapeHtml(latText),
                    sm.successPct()
            ));
        }

        String fourthKpiLabel = summary.hasLatency() ? "Μέσο API Latency" : "Ποσοστό Επιτυχίας";
        String fourthKpiValue = summary.hasLatency()
                ? String.format("%.2f ms", summary.overallAvgLatency())
                : String.format("%.1f%%", summary.overallSuccessPct());

        String secondMetricLabel = summary.hasLatency() ? "Μέσο Latency (ms)" : "Ποσοστό Επιτυχίας";
        String secondMetricData = String.join(", ", summary.hasLatency() ? chartAvgLat : chartSuccess);

        StringBuilder detailHeaderHtml = new StringBuilder("<tr>");
        for (String h : headers) {
            detailHeaderHtml.append("<th>").append(escapeHtml(h.trim())).append("</th>");
        }
        detailHeaderHtml.append("</tr>");

        StringBuilder detailRowsHtml = new StringBuilder();
        for (List<String> r : allRows) {
            detailRowsHtml.append("<tr>");
            for (int c = 0; c < r.size(); c++) {
                String cell = escapeHtml(r.get(c).trim());
                if (c == 0) {
                    detailRowsHtml.append("<td><span class=\"badge\">").append(cell).append("</span></td>");
                } else {
                    detailRowsHtml.append("<td>").append(cell).append("</td>");
                }
            }
            detailRowsHtml.append("</tr>\n");
        }

        return """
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
                summary.totalCalls(),
                summary.totalDistance(),
                summary.overallAvgDistance(),
                escapeHtml(fourthKpiLabel),
                escapeHtml(fourthKpiValue),
                scenarioRowsHtml,
                detailHeaderHtml,
                detailRowsHtml,
                String.join(", ", chartLabels),
                String.join(", ", chartTotalDist),
                String.join(", ", chartAvgDist),
                secondMetricData,
                escapeJsString(secondMetricLabel)
        );
    }

    static String formatCsvRow(String[] row) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < row.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(escapeCsvField(row[i]));
        }
        return sb.toString();
    }

    static String escapeCsvField(String value) {
        if (value == null) {
            return "";
        }
        boolean mustQuote = value.contains(",") || value.contains("\"")
                || value.contains("\n") || value.contains("\r");
        if (!mustQuote) {
            return value;
        }
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    static List<String> parseCsvLine(String line) {
        List<String> fields = new ArrayList<>();
        if (line == null) {
            return fields;
        }
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        current.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    current.append(ch);
                }
            } else if (ch == '"') {
                inQuotes = true;
            } else if (ch == ',') {
                fields.add(current.toString());
                current.setLength(0);
            } else {
                current.append(ch);
            }
        }
        fields.add(current.toString());
        return fields;
    }

    static String escapeHtml(String value) {
        if (value == null) {
            return "";
        }
        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    static String escapeJsString(String value) {
        if (value == null) {
            return "";
        }
        return value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("<", "\\u003C")
                .replace(">", "\\u003E");
    }

    private static double parseSafeDouble(String raw) {
        try {
            return Double.parseDouble(raw.trim().replace("%", ""));
        } catch (NumberFormatException e) {
            return 0.0;
        }
    }

    private record ColumnMapping(int distanceCol, int latencyCol, int statusCol) {
    }

    private record ScenarioMetrics(String scenario, int callCount, double totalDistance,
                                   double avgDistance, double avgLatency, boolean hasLatency,
                                   double successPct) {
    }

    private record ReportSummary(int totalCalls, double totalDistance, double overallAvgDistance,
                                 boolean hasLatency, double overallAvgLatency, double overallSuccessPct,
                                 List<ScenarioMetrics> scenarios) {
    }
}
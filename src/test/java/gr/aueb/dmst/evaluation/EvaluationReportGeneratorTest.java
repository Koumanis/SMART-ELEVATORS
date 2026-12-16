package gr.aueb.dmst.evaluation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvaluationReportGeneratorTest {

    @TempDir
    Path tempDir;

    @Test
    void csvRoundTripHandlesCommasAndQuotesSafely() throws IOException {
        EvaluationReportGenerator generator = new EvaluationReportGenerator();
        Path csvPath = tempDir.resolve("nested/report.csv");

        List<String[]> records = List.<String[]>of(
                new String[]{"MORNING, RUSH", "1", "0", "12", "12", "SUCCESS", "15", "E\"1\""}
        );

        generator.writeCsvReport(records, csvPath);
        List<String> lines = Files.readAllLines(csvPath, StandardCharsets.UTF_8);

        assertEquals(2, lines.size());
        assertEquals(EvaluationReportGenerator.CSV_HEADER, lines.get(0));

        List<String> parsed = EvaluationReportGenerator.parseCsvLine(lines.get(1));
        assertEquals(8, parsed.size());
        assertEquals("MORNING, RUSH", parsed.get(0));
        assertEquals("E\"1\"", parsed.get(7));
    }

    @Test
    void generateHtmlReportCreatesDashboardAndEscapesSpecialCharacters() throws IOException {
        EvaluationReportGenerator generator = new EvaluationReportGenerator();
        Path csvPath = tempDir.resolve("metrics.csv");
        Path htmlPath = tempDir.resolve("out/dashboard.html");

        List<String[]> records = List.<String[]>of(
                new String[]{"MORNING_RUSH", "1", "0", "10", "10", "SUCCESS", "20", "E1"},
                new String[]{"<script>alert('xss')</script>", "2", "15", "0", "15", "FAILED", "45", "E2"}
        );
        generator.writeCsvReport(records, csvPath);

        generator.generateHtmlReport(csvPath.toString(), htmlPath.toString());

        assertTrue(Files.exists(htmlPath));
        String html = Files.readString(htmlPath, StandardCharsets.UTF_8);

        assertTrue(html.contains("Smart Elevators"));
        assertTrue(html.contains("totalDistChart"));
        assertTrue(html.contains("avgMetricsChart"));
        assertTrue(html.contains("MORNING_RUSH"));
        assertFalse(html.contains("<script>alert('xss')</script>"));
        assertTrue(html.contains("&lt;script&gt;alert(&#39;xss&#39;)&lt;/script&gt;"));
    }

    @Test
    void generateHtmlReportHandlesMissingOrEmptyCsvGracefully() throws IOException {
        EvaluationReportGenerator generator = new EvaluationReportGenerator();
        Path missingCsv = tempDir.resolve("does-not-exist.csv");
        Path htmlOutput = tempDir.resolve("ignored.html");

        assertDoesNotThrow(() -> generator.generateHtmlReport(missingCsv.toString(), htmlOutput.toString()));
        assertFalse(Files.exists(htmlOutput));

        Path headerOnlyCsv = tempDir.resolve("empty.csv");
        Files.writeString(headerOnlyCsv, EvaluationReportGenerator.CSV_HEADER + System.lineSeparator(), StandardCharsets.UTF_8);

        assertDoesNotThrow(() -> generator.generateHtmlReport(headerOnlyCsv.toString(), htmlOutput.toString()));
        assertFalse(Files.exists(htmlOutput));
    }
}

package gr.aueb.dmst.evaluation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class EvaluationSystemTest {

    @Test
    void generateTripProducesValidDistinctFloorsWithinBounds() throws Exception {
        EvaluationSystem system = new EvaluationSystem("http://localhost:8080/api", 5, 10, 0, "SUITE");
        Method generateTrip = EvaluationSystem.class.getDeclaredMethod("generateTrip", String.class, Random.class);
        generateTrip.setAccessible(true);

        Random random = new Random(42);
        for (String scenario : List.of("MORNING_RUSH", "EVENING_RUSH", "INTERFLOOR", "RANDOM")) {
            for (int i = 0; i < 30; i++) {
                int[] trip = (int[]) generateTrip.invoke(system, scenario, random);
                assertEquals(2, trip.length);
                assertTrue(trip[0] >= 0 && trip[0] <= 10, "Source floor out of bounds");
                assertTrue(trip[1] >= 0 && trip[1] <= 10, "Destination floor out of bounds");
                assertNotEquals(trip[0], trip[1], "Source and destination floors must differ");
            }
        }
    }

    @Test
    void generateTripHandlesZeroMaxFloorGracefully() throws Exception {
        EvaluationSystem system = new EvaluationSystem("http://localhost:8080/api", 1, 0, 0, "RANDOM");
        Method generateTrip = EvaluationSystem.class.getDeclaredMethod("generateTrip", String.class, Random.class);
        generateTrip.setAccessible(true);

        int[] trip = (int[]) generateTrip.invoke(system, "MORNING_RUSH", new Random(1));
        assertArrayEquals(new int[]{0, 1}, trip);
    }

    @Test
    void generateHtmlReportCreatesDashboardFromValidCsv(@TempDir Path tempDir) throws Exception {
        Path csvFile = tempDir.resolve("sample-eval.csv");
        Path htmlFile = tempDir.resolve("dashboard.html");

        String csvContent = String.join("\n",
                "Scenario,CallIndex,SourceFloor,DestinationFloor,TripDistance,Status,ApiLatencyMs,AssignedElevator",
                "MORNING_RUSH,1,0,10,10,SUCCESS,12,E1",
                "MORNING_RUSH,2,0,20,20,SUCCESS,18,E2",
                "EVENING_RUSH,1,15,0,15,SUCCESS,15,E1"
        );
        Files.writeString(csvFile, csvContent, StandardCharsets.UTF_8);

        Method generateHtmlReport = EvaluationSystem.class.getDeclaredMethod("generateHtmlReport", String.class, String.class);
        generateHtmlReport.setAccessible(true);
        generateHtmlReport.invoke(null, csvFile.toString(), htmlFile.toString());

        assertTrue(Files.exists(htmlFile));
        String html = Files.readString(htmlFile, StandardCharsets.UTF_8);
        assertTrue(html.contains("Smart Elevators — Analytics Dashboard"));
        assertTrue(html.contains("MORNING_RUSH"));
        assertTrue(html.contains("EVENING_RUSH"));
        assertTrue(html.contains("45 όροφοι"));   // Συνολική μετατόπιση: 10 + 20 + 15 = 45
        assertTrue(html.contains("15.00 ms"));    // Μέσο latency: (12 + 18 + 15) / 3 = 15.00 ms
    }

    @Test
    void executeHandlesUnreachableServerGracefully() {
        EvaluationSystem system = new EvaluationSystem("http://127.0.0.1:59999/api", 1, 5, 0, "RANDOM");
        assertDoesNotThrow(system::execute);
    }
}

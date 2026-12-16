package gr.aueb.dmst.evaluation;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvaluationSystemTest {

    @TempDir
    Path tempDir;

    @Test
    void executeRunsScenarioAgainstMockServerAndExportsReports() throws IOException {
        Path csvFile = tempDir.resolve("evaluation-report.csv");
        Path htmlFile = tempDir.resolve("evaluation-report.html");

        AtomicInteger receivedCalls = new AtomicInteger(0);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);

        server.createContext("/api/elevators", exchange -> {
            byte[] payload = """
                    [
                      {"id":"E1","currentFloor":0,"direction":"IDLE","moving":false},
                      {"id":"E2","currentFloor":5,"direction":"IDLE","moving":false}
                    ]
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(payload);
            }
        });

        server.createContext("/api/calls", exchange -> {
            receivedCalls.incrementAndGet();
            byte[] payload = "{\"assignedElevatorId\":\"E1\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(payload);
            }
        });

        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/api";
            EvaluationSystem system = new EvaluationSystem(baseUrl, 3, 20, 0, "MORNING_RUSH", tempDir);
            system.execute();

            assertEquals(3, receivedCalls.get());
            assertTrue(Files.exists(csvFile));
            assertTrue(Files.exists(htmlFile));

            List<String> csvLines = Files.readAllLines(csvFile, StandardCharsets.UTF_8);
            assertEquals(4, csvLines.size());
            assertTrue(csvLines.get(1).startsWith("MORNING_RUSH,1,"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void executeHandlesUnreachableServerWithoutThrowing() throws IOException {
        int unusedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            unusedPort = socket.getLocalPort();
        }

        EvaluationSystem system = new EvaluationSystem(
                "http://127.0.0.1:" + unusedPort + "/api",
                2,
                10,
                0,
                "RANDOM",
                tempDir
        );

        assertDoesNotThrow(system::execute);
    }
}

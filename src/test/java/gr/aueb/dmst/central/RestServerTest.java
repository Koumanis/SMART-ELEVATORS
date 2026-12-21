package gr.aueb.dmst.central;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RestServerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static HttpClient client;
    private static String baseUrl;

    @BeforeAll
    static void startServer() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            socket.setReuseAddress(true);
            port = socket.getLocalPort();
        }
        RestServer server = new RestServer(port);
        server.start();
        baseUrl = "http://127.0.0.1:" + port;
        client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    @Test
    void getElevatorsReturnsThreeUnitsWithCorsHeaders() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/elevators"))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").contains("application/json"));
        assertEquals("*", response.headers().firstValue("Access-Control-Allow-Origin").orElse(""));

        JsonNode root = MAPPER.readTree(response.body());
        assertTrue(root.isArray());
        assertEquals(3, root.size());
        assertEquals("E1", root.get(0).get("id").asText());
        assertEquals("E2", root.get(1).get("id").asText());
        assertEquals("E3", root.get(2).get("id").asText());
    }

    @Test
    void optionsElevatorsReturnsNoContentWithCorsHeaders() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/elevators"))
                .timeout(Duration.ofSeconds(5))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(204, response.statusCode());
        assertEquals("*", response.headers().firstValue("Access-Control-Allow-Origin").orElse(""));
        assertEquals("GET, POST, OPTIONS", response.headers().firstValue("Access-Control-Allow-Methods").orElse(""));
        assertEquals("Content-Type", response.headers().firstValue("Access-Control-Allow-Headers").orElse(""));
    }

    @Test
    void postElevatorsReturnsMethodNotAllowed() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/elevators"))
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(405, response.statusCode());
    }

    @Test
    void optionsCallsReturnsNoContentWithCorsHeaders() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/calls"))
                .timeout(Duration.ofSeconds(5))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(204, response.statusCode());
        assertEquals("*", response.headers().firstValue("Access-Control-Allow-Origin").orElse(""));
        assertEquals("POST, OPTIONS", response.headers().firstValue("Access-Control-Allow-Methods").orElse(""));
        assertEquals("Content-Type", response.headers().firstValue("Access-Control-Allow-Headers").orElse(""));
    }

    @Test
    void getCallsReturnsMethodNotAllowed() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/calls"))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(405, response.statusCode());
    }

    @Test
    void postCallsAcceptsValidRequest() throws Exception {
        String payload = "{\"sourceFloor\":0,\"destinationFloor\":1}";
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/calls"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").contains("application/json"));
        assertEquals("*", response.headers().firstValue("Access-Control-Allow-Origin").orElse(""));

        JsonNode body = MAPPER.readTree(response.body());
        assertEquals("ACCEPTED", body.get("status").asText());
        assertEquals("Call registered successfully", body.get("message").asText());
    }

    @Test
    void postCallsWithInvalidJsonDropsConnection() {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/calls"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{invalid json"))
                .build();

        // RestServer does not currently catch JsonProcessingException, so the HTTP exchange closes abruptly.
        assertThrows(IOException.class, () -> client.send(request, HttpResponse.BodyHandlers.ofString()));
    }

    @Test
    void unknownStatusEndpointReturnsNotFound() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/status"))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(404, response.statusCode());
    }
}

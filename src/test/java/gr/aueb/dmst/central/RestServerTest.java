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
import static org.junit.jupiter.api.Assertions.assertTrue;

// Tests για τα endpoints του RestServer
class RestServerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static HttpClient client;
    private static String baseUrl;

    // Ξεκινάει τον server μία φορά πριν τα tests σε ελεύθερη θύρα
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

    // Ελέγχει ότι το GET /api/elevators επιστρέφει 3 ανελκυστήρες σε JSON με CORS headers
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

    // Ελέγχει το preflight OPTIONS αίτημα στο /api/elevators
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

    // Ελέγχει ότι δεν επιτρέπεται POST στο /api/elevators (405)
    @Test
    void postElevatorsReturnsMethodNotAllowed() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/elevators"))
                .timeout(Duration.ofSeconds(5))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(405, response.statusCode());
    }

    // Ελέγχει το preflight OPTIONS αίτημα στο /api/calls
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

    // Ελέγχει ότι δεν επιτρέπεται GET στο /api/calls (405)
    @Test
    void getCallsReturnsMethodNotAllowed() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/calls"))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(405, response.statusCode());
    }

    // Ελέγχει ότι έγκυρη κλήση στο POST /api/calls επιστρέφει 202 Accepted
    @Test
    void postCallsAcceptsValidRequest() throws Exception {
        String payload = "{\"sourceFloor\":0,\"destinationFloor\":1}";
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/calls"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(202, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").contains("application/json"));
        assertEquals("*", response.headers().firstValue("Access-Control-Allow-Origin").orElse(""));

        JsonNode body = MAPPER.readTree(response.body());
        assertEquals("ACCEPTED", body.get("status").asText());
        assertEquals("Call registered successfully", body.get("message").asText());
    }

    // Ελέγχει ότι άκυρο JSON στο POST /api/calls επιστρέφει καθαρά 400 Bad Request
    @Test
    void postCallsWithInvalidJsonReturnsBadRequest() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/calls"))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{invalid json"))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(400, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").contains("application/json"));
        assertTrue(response.body().contains("error"));
    }

    // Ελέγχει ότι άγνωστο endpoint επιστρέφει 404 Not Found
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
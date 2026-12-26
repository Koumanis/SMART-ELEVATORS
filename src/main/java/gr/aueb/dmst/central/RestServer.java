package gr.aueb.dmst.central;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import gr.aueb.dmst.elevator.ElevatorModel;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// HTTP server για τα endpoints /api/elevators και /api/calls.
public class RestServer {
    private static final int MAX_REQUEST_BODY_BYTES = 4096; // Μέγιστο μέγεθος JSON αιτήματος (4 KB)
    private static final int MIN_FLOOR = 0;                 // Κατώτατος όροφος
    private static final int MAX_FLOOR = 200;               // Ανώτατος όροφος (άλλαξέ το αν χρειάζεται)

    private final int port;
    private final ObjectMapper mapper;
    private final List<ElevatorModel> elevators;
    private final Dispatcher dispatcher;
    private final ExecutorService tripExecutor; // Threads για να τρέχουν οι διαδρομές στο παρασκήνιο

    public RestServer(int port) {
        this.port = port;
        this.mapper = new ObjectMapper();
        this.elevators = new ArrayList<>();

        // Αρχικοί ανελκυστήρες
        this.elevators.add(new ElevatorModel("E1", 0));
        this.elevators.add(new ElevatorModel("E2", 60));
        this.elevators.add(new ElevatorModel("E3", 130));

        this.dispatcher = new Dispatcher(this.elevators);
        this.tripExecutor = Executors.newFixedThreadPool(4); // Μέχρι 4 διαδρομές ταυτόχρονα
    }

    public void start() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);

        server.createContext("/api/elevators", new ElevatorsHandler());
        server.createContext("/api/calls", new CallsHandler());

        server.setExecutor(Executors.newCachedThreadPool()); // Παράλληλη εξυπηρέτηση αιτημάτων
        server.start();
        System.out.println("REST Server running on http://localhost:" + port);
        System.out.println("Web UI Dashboard: http://localhost:8080/");
    }

    // Headers για να μπορεί να καλεί το API ο browser
    private void applyCorsHeaders(HttpExchange exchange, String allowedMethods) {
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().set("Access-Control-Allow-Methods", allowedMethods);
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
    }

    // Στέλνει JSON σε UTF-8 και κλείνει αυτόματα το stream
    private void sendJson(HttpExchange exchange, int statusCode, String json) throws IOException {
        byte[] responseBytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(statusCode, responseBytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(responseBytes);
        }
    }

    // Στέλνει σφάλμα σε μορφή {"error":"..."}
    private void sendError(HttpExchange exchange, int statusCode, String message) throws IOException {
        String safeMessage = mapper.writeValueAsString(message);
        sendJson(exchange, statusCode, "{\"error\":" + safeMessage + "}");
    }

    // Επιστρέφει την κατάσταση των ανελκυστήρων (GET /api/elevators)
    private class ElevatorsHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            applyCorsHeaders(exchange, "GET, POST, OPTIONS");

            if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(204, -1);
                return;
            }

            if ("GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                try {
                    String jsonResponse = mapper.writeValueAsString(elevators);
                    sendJson(exchange, 200, jsonResponse);
                } catch (Exception e) {
                    sendError(exchange, 500, "Failed to serialize elevators state");
                }
            } else {
                exchange.sendResponseHeaders(405, -1);
            }
        }
    }

    // Δέχεται νέα κλήση, την ελέγχει και τη στέλνει σε ανελκυστήρα (POST /api/calls)
    private class CallsHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            applyCorsHeaders(exchange, "POST, OPTIONS");

            if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(204, -1);
                return;
            }

            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }

            // Έλεγχος ότι το αίτημα είναι JSON
            String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
            if (contentType == null || !contentType.toLowerCase(Locale.ROOT).contains("application/json")) {
                sendError(exchange, 415, "Content-Type must be application/json");
                return;
            }

            // Διάβασμα body με όριο μεγέθους
            byte[] requestBytes;
            try (InputStream is = exchange.getRequestBody()) {
                requestBytes = is.readNBytes(MAX_REQUEST_BODY_BYTES + 1);
            }

            if (requestBytes.length > MAX_REQUEST_BODY_BYTES) {
                sendError(exchange, 413, "Request body exceeds maximum allowed size");
                return;
            }

            // Μετατροπή JSON σε CallRequest
            CallRequest call;
            try {
                call = mapper.readValue(requestBytes, CallRequest.class);
            } catch (JsonProcessingException e) {
                sendError(exchange, 400, "Malformed JSON request body");
                return;
            }

            if (call == null) {
                sendError(exchange, 400, "Missing call payload");
                return;
            }

            // Έλεγχος ορόφων
            int source = call.getSourceFloor();
            int destination = call.getDestinationFloor();
            if (source < MIN_FLOOR || source > MAX_FLOOR || destination < MIN_FLOOR || destination > MAX_FLOOR) {
                sendError(exchange, 400, "Floor out of allowed range");
                return;
            }
            if (source == destination) {
                sendError(exchange, 400, "Source and destination floors must be different");
                return;
            }

            // Επιλογή ανελκυστήρα
            ElevatorModel assigned;
            try {
                assigned = dispatcher.assignElevator(call);
            } catch (Exception e) {
                sendError(exchange, 500, "Failed to assign elevator");
                return;
            }

            if (assigned == null) {
                sendError(exchange, 503, "No elevator available");
                return;
            }

            System.out.printf("[Dispatcher] Ανάθεση κλήσης [%d -> %d] στον ανελκυστήρα %s%n",
                    source, destination, assigned.getId());

            // Εκτέλεση διαδρομής στο παρασκήνιο για να απαντήσει αμέσως ο server
            tripExecutor.submit(() -> {
                try {
                    assigned.processTrip(source, destination);
                } catch (Exception e) {
                    System.err.printf("[TripExecutor] Σφάλμα στη διαδρομή [%d -> %d] για %s: %s%n",
                            source, destination, assigned.getId(), e.getMessage());
                }
            });

            sendJson(exchange, 202, "{\"status\":\"ACCEPTED\",\"message\":\"Call registered successfully\"}");
        }
    }

    public static void main(String[] args) throws IOException {
        RestServer server = new RestServer(8080);
        server.start();
    }
}

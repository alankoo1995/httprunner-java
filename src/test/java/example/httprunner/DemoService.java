package example.httprunner;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

final class DemoService implements AutoCloseable {
    private static final String TOKEN = "demo-token";
    private final HttpServer server;
    private final Map<String, String> orders = new HashMap<>();

    private final Set<String> cancelledOrders = new HashSet<>();

    DemoService() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/health", exchange -> respond(exchange, 200, "{\"status\":\"UP\"}"));
        server.createContext("/sessions", exchange -> respond(exchange, 200, "{\"token\":\"" + TOKEN + "\"}"));
        server.createContext("/orders/", this::handleOrder);
        server.start();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private void handleOrder(HttpExchange exchange) throws IOException {
        if (!("Bearer " + TOKEN).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
            respond(exchange, 401, "{}");
            return;
        }

        String key = exchange.getRequestURI().getPath().substring("/orders/".length()).replaceFirst("/$", "");
        if ("POST".equals(exchange.getRequestMethod()) && ("stock".equals(key) || "preorder".equals(key))) {
            String id = "order-" + key;
            orders.put(id, key);
            cancelledOrders.remove(id);
            respond(exchange, 201, "{\"id\":\"" + id + "\"}");
            return;
        }

        String sku = orders.get(key);
        if ("DELETE".equals(exchange.getRequestMethod()) && sku != null) {
            cancelledOrders.add(key);
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
            return;
        }
        if ("GET".equals(exchange.getRequestMethod()) && sku != null) {
            String status = "stock".equals(sku) ? "CREATED" : "PENDING";
            if (cancelledOrders.contains(key)) {
                status = "CANCELLED";
            }
            respond(exchange, 200, "{\"id\":\"" + key + "\",\"sku\":\"" + sku + "\",\"status\":\"" + status + "\"}");
            return;
        }

        respond(exchange, 404, "{}");
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        try {
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
        } finally {
            exchange.close();
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}

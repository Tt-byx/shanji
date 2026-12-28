import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/** Isolated integration fixture. No requests leave this process. No content is logged. */
public class LocalModel {
    public static void main(String[] args) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 18081), 8);
        server.createContext("/v4/chat/completions", exchange -> {
            try (exchange) {
                if (!"Bearer local-fixture-only".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                boolean streaming = request.contains("\"stream\":true");
                if (request.contains("simulate-provider-error")) {
                    exchange.sendResponseHeaders(503, -1);
                    return;
                }
                var reply = streaming ?
                    "data: {\"choices\":[{\"delta\":{\"content\":\"local-test-result\"}}]}\n\ndata: [DONE]\n\n" :
                    "{\"choices\":[{\"message\":{\"content\":\"{\\\"amount\\\":18.0,\\\"type\\\":\\\"expense\\\",\\\"category\\\":\\\"dining\\\"}\"}}]}";
                exchange.getResponseHeaders().set("Content-Type",
                    streaming ? "text/event-stream;charset=UTF-8" : "application/json;charset=UTF-8");
                var response = reply.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        System.out.println("Loopback AI fixture ready");
    }
}

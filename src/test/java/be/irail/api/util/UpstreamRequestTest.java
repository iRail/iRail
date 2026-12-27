package be.irail.api.util;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UpstreamRequestTest {
    @Test
    void sendsUserAgent() throws Exception {
        List<String> userAgents = Collections.synchronizedList(new ArrayList<>());
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            userAgents.add(exchange.getRequestHeaders().getFirst("User-Agent"));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            String url = new URI("http", null, server.getAddress().getHostString(), port, "/", null, null).toString();

            HttpClient client = HttpClient.newHttpClient();
            HttpRequest request = UpstreamRequest.newBuilder(url).build();
            HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
            assertEquals(200, response.statusCode());

            try (InputStream in = UpstreamRequest.openStream(url)) {
                in.readAllBytes();
            }

            assertEquals(2, userAgents.size());
            assertEquals(UpstreamRequest.USER_AGENT, userAgents.get(0));
            assertEquals(UpstreamRequest.USER_AGENT, userAgents.get(1));
        } finally {
            server.stop(0);
        }
    }
}

package be.irail.api.util;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpRequest;

/**
 * Creates outgoing upstream requests with the application User-Agent.
 */
public final class UpstreamRequest {
    static final String USER_AGENT = "iRail/0.0.1 (+https://irail.be)";

    private UpstreamRequest() {
    }

    public static HttpRequest.Builder newBuilder(String url) {
        return HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", USER_AGENT);
    }

    public static InputStream openStream(String url) throws IOException {
        var connection = URI.create(url).toURL().openConnection();
        connection.setRequestProperty("User-Agent", USER_AGENT);
        return connection.getInputStream();
    }
}

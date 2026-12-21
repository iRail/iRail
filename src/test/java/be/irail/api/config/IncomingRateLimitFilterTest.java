package be.irail.api.config;

import com.google.common.base.Ticker;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.web.server.servlet.context.AnnotationConfigServletWebServerApplicationContext;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockServletContext;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class IncomingRateLimitFilterTest {
    private static final String CLIENT_IP = "198.51.100.10";
    private static final String CLOUDFLARE_WORKERS_IP = "2a06:98c0:3600::103";
    private static final String FORWARDED_FOR_HEADER = "X-Forwarded-For";
    private static final String LIMIT_ENV = "IRAIL_HTTP_LIMIT_RPM_PER_IP";
    private static final String ALLOWLIST_ENV = "IRAIL_HTTP_RATE_LIMIT_ALLOWLIST";

    @Test
    void sharesTheQuotaAcrossRoutesAndReopensAtTheEndOfTheWindow() throws Exception {
        var ticker = new ManualTicker();
        var filter = new IncomingRateLimitFilter(2, "", FORWARDED_FOR_HEADER, ticker, new IncomingRateLimitUsage());

        assertEquals(204, send(filter, CLIENT_IP, "/v1/liveboard").getStatus());
        assertEquals(204, send(filter, CLIENT_IP, "/metrics/").getStatus());
        assertEquals(204, send(filter, "198.51.100.11", "/healthcheck/").getStatus());

        var rejected = send(filter, CLIENT_IP, "/healthcheck/");
        assertEquals(429, rejected.getStatus());
        assertEquals("application/json", rejected.getContentType());
        assertEquals("60", rejected.getHeader("Retry-After"));
        assertEquals("{\"message\":\"Too many requests\"}", rejected.getContentAsString());

        ticker.now = TimeUnit.MINUTES.toNanos(1) - 1;
        assertEquals("1", send(filter, CLIENT_IP, "/").getHeader("Retry-After"));
        ticker.now++;
        assertEquals(204, send(filter, CLIENT_IP, "/").getStatus());
    }

    @Test
    void enforcesSixtyRequestsDuringConcurrentTraffic() {
        var usage = new IncomingRateLimitUsage();
        var filter = new IncomingRateLimitFilter(60, "", FORWARDED_FOR_HEADER, new ManualTicker(), usage);

        long accepted = IntStream.range(0, 100).parallel()
                .filter(i -> send(filter, CLIENT_IP, "/").getStatus() == 204)
                .count();

        assertEquals(60, accepted);
        assertEquals(429, send(filter, CLIENT_IP, "/").getStatus());
        assertEquals(Map.of(CLIENT_IP, 60L), usage.drainAcceptedRequestsByIp());
    }

    @Test
    void readsEnvironmentVariablesAndExemptsExactNormalizedAddresses() {
        try (var context = configuration(Map.of(LIMIT_ENV, "1",
                ALLOWLIST_ENV, "192.0.2.10, 2001:0db8:0:0:0:0:0:10"))) {
            context.refresh();
            var registration = assertInstanceOf(FilterRegistrationBean.class,
                    context.getBean("incomingRateLimit"));
            assertEquals(1, registration.getUrlPatterns().size());
            assertEquals("/*", registration.getUrlPatterns().iterator().next());
            var filter = assertInstanceOf(IncomingRateLimitFilter.class, registration.getFilter());

            for (String allowed : new String[]{"192.0.2.10", "2001:db8::10"}) {
                assertEquals(204, send(filter, allowed, "/metrics/").getStatus());
                assertEquals(204, send(filter, allowed, "/healthcheck/").getStatus());
            }
            assertEquals(204, send(filter, CLIENT_IP, "/").getStatus());
            assertEquals(429, send(filter, CLIENT_IP, "/").getStatus());
            assertEquals(204, send(filter, "2001:db8::11", "/").getStatus());
            assertEquals(429, send(filter, "2001:0db8::11", "/").getStatus());

            var usage = context.getBean(IncomingRateLimitUsage.class);
            assertEquals(Map.of("192.0.2.10", 2L, "2001:db8::10", 2L, CLIENT_IP, 1L, "2001:db8::11", 1L),
                    usage.drainAcceptedRequestsByIp());
            assertEquals(204, send(filter, "192.0.2.10", "/").getStatus());
            usage.logAcceptedRequests();
            assertEquals(Map.of(), usage.drainAcceptedRequestsByIp());
        }
    }

    @Test
    void usesTheResolvedAddressEvenWhenTheForwardingHeaderClaimsAnExemption() {
        var filter = new IncomingRateLimitFilter(1, "192.0.2.10", FORWARDED_FOR_HEADER, new ManualTicker(),
                new IncomingRateLimitUsage());
        assertEquals(204, send(filter, CLIENT_IP, "/").getStatus());

        var request = new MockHttpServletRequest("GET", "/");
        request.setRemoteAddr(CLIENT_IP);
        request.addHeader(FORWARDED_FOR_HEADER, "192.0.2.10");

        assertEquals(429, send(filter, request).getStatus());
    }

    @Test
    void usesTheFirstForwardedAddressForQuotaAndAllowlistAfterTomcatProcessesTheChain() throws Exception {
        try (var context = new AnnotationConfigServletWebServerApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                    LIMIT_ENV, "1",
                    ALLOWLIST_ENV, "192.0.2.10",
                    "server.port", "0",
                    "server.address", "127.0.0.1",
                    "server.tomcat.remoteip.remote-ip-header", FORWARDED_FOR_HEADER)));
            context.register(IncomingRateLimitConfiguration.class, PropertyPlaceholderAutoConfiguration.class,
                    TomcatServletWebServerAutoConfiguration.class);
            context.registerBean("testRoutes", ServletRegistrationBean.class,
                    () -> new ServletRegistrationBean<>(new HttpServlet() {
                        @Override
                        protected void doGet(HttpServletRequest request, HttpServletResponse response) {
                            response.setStatus(204);
                        }
                    }, "/api", "/metrics", "/healthcheck"));
            context.refresh();

            var origin = URI.create("http://127.0.0.1:" + context.getWebServer().getPort());
            try (var http = HttpClient.newHttpClient()) {
                assertEquals(204, sendThroughProxy(http, origin.resolve("/api"), CLIENT_IP));
                assertEquals(429, sendThroughProxy(http, origin.resolve("/metrics"), CLIENT_IP));
                assertEquals(204, sendThroughProxy(http, origin.resolve("/api"), "198.51.100.11"));
                assertEquals(204, sendThroughProxy(http, origin.resolve("/healthcheck"), "192.0.2.10"));
                assertEquals(204, sendThroughProxy(http, origin.resolve("/healthcheck"), "192.0.2.10"));
                assertEquals(204, sendThroughProxy(http, origin.resolve("/api"), "192.0.2.10,104.23.241.6"));
                assertEquals(429, sendThroughProxy(http, origin.resolve("/api"), CLIENT_IP + ",104.23.241.6"));
                assertEquals(204, sendThroughProxy(http, origin.resolve("/api"), "2001:db8::10,104.23.241.6"));
                assertEquals(429, sendThroughProxy(http, origin.resolve("/metrics"),
                        "2001:0db8::10, 162.158.233.58"));
                assertEquals(429, sendThroughProxy(http, origin.resolve("/api"), "invalid, " + CLIENT_IP));

                var workers = CLOUDFLARE_WORKERS_IP + ",104.23.241.6";
                assertEquals(204, sendThroughProxy(http, origin.resolve("/api"), workers, "first-app/1.0"));
                assertEquals(429, sendThroughProxy(http, origin.resolve("/api"), workers, "first-app/1.0"));
                assertEquals(204, sendThroughProxy(http, origin.resolve("/api"), workers, "second-app/1.0"));

                var usage = context.getBean(IncomingRateLimitUsage.class);
                assertEquals(Map.of(CLIENT_IP, 1L, "198.51.100.11", 1L, "192.0.2.10", 3L, "2001:db8::10", 1L,
                        CLOUDFLARE_WORKERS_IP, 2L), usage.drainAcceptedRequestsByIp());
            }
        }
    }

    @Test
    void givesEachApplicationOnCloudflareWorkersItsOwnQuota() {
        var usage = new IncomingRateLimitUsage();
        var filter = new IncomingRateLimitFilter(1, "", FORWARDED_FOR_HEADER, new ManualTicker(), usage);

        assertEquals(204, sendAs(filter, CLOUDFLARE_WORKERS_IP, "first-app/1.0 (first.example)").getStatus());
        assertEquals(204, sendAs(filter, CLOUDFLARE_WORKERS_IP, "second-app/1.0 (second.example)").getStatus());
        assertEquals(429, sendAs(filter, CLOUDFLARE_WORKERS_IP, "first-app/1.1 (first.example)").getStatus());

        // Requests without an application name share the quota of the address.
        assertEquals(204, send(filter, CLOUDFLARE_WORKERS_IP, "/").getStatus());
        assertEquals(429, sendAs(filter, CLOUDFLARE_WORKERS_IP, "").getStatus());

        // Only the first 64 characters of the name count.
        assertEquals(204, sendAs(filter, CLOUDFLARE_WORKERS_IP, "a".repeat(64) + "b").getStatus());
        assertEquals(429, sendAs(filter, CLOUDFLARE_WORKERS_IP, "a".repeat(64) + "c").getStatus());

        assertEquals(Map.of(CLOUDFLARE_WORKERS_IP, 4L), usage.drainAcceptedRequestsByIp());
    }

    @Test
    void ignoresTheUserAgentFromOtherAddresses() {
        var filter = new IncomingRateLimitFilter(1, "", FORWARDED_FOR_HEADER, new ManualTicker(),
                new IncomingRateLimitUsage());

        assertEquals(204, sendAs(filter, CLIENT_IP, "first-app/1.0").getStatus());
        assertEquals(429, sendAs(filter, CLIENT_IP, "second-app/1.0").getStatus());
    }

    @Test
    void doesNotRegisterAFilterWhenTheLimitIsUnsetOrNonPositive() throws ServletException {
        for (var variables : List.<Map<String, Object>>of(Map.of(), Map.of(LIMIT_ENV, "0"), Map.of(LIMIT_ENV, "-1"))) {
            try (var context = configuration(variables)) {
                context.refresh();
                var servletContext = new MockServletContext();
                context.getBean("incomingRateLimit", ServletContextInitializer.class).onStartup(servletContext);
                assertEquals(Map.of(), servletContext.getFilterRegistrations());
            }
        }
    }

    @Test
    void rejectsInvalidLimitsAndAllowlistEntries() {
        for (var variables : List.<Map<String, Object>>of(
                Map.of(LIMIT_ENV, "1.5"),
                Map.of(LIMIT_ENV, "60", ALLOWLIST_ENV, "localhost"),
                Map.of(LIMIT_ENV, "60", ALLOWLIST_ENV, "192.0.2.0/24"))) {
            try (var context = configuration(variables)) {
                assertThrows(BeanCreationException.class, context::refresh);
            }
        }
    }

    private static AnnotationConfigApplicationContext configuration(Map<String, Object> variables) {
        var context = new AnnotationConfigApplicationContext();
        var name = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
        context.getEnvironment().getPropertySources().replace(name,
                new SystemEnvironmentPropertySource(name, variables));
        context.register(IncomingRateLimitConfiguration.class);
        return context;
    }

    private static MockHttpServletResponse send(IncomingRateLimitFilter filter, String ip, String path) {
        var request = new MockHttpServletRequest("GET", path);
        request.setRemoteAddr(ip);
        return send(filter, request);
    }

    private static MockHttpServletResponse sendAs(IncomingRateLimitFilter filter, String ip, String userAgent) {
        var request = new MockHttpServletRequest("GET", "/");
        request.setRemoteAddr(ip);
        request.addHeader("User-Agent", userAgent);
        return send(filter, request);
    }

    private static MockHttpServletResponse send(IncomingRateLimitFilter filter, MockHttpServletRequest request) {
        var response = new MockHttpServletResponse();
        try {
            filter.doFilter(request, response, (req, res) -> response.setStatus(204));
            return response;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (ServletException e) {
            throw new AssertionError(e);
        }
    }

    private static int sendThroughProxy(HttpClient http, URI uri, String forwardedFor)
            throws IOException, InterruptedException {
        return sendThroughProxy(http, uri, forwardedFor, "iRail rate-limit test");
    }

    private static int sendThroughProxy(HttpClient http, URI uri, String forwardedFor, String userAgent)
            throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(uri)
                .header(FORWARDED_FOR_HEADER, forwardedFor)
                .header("User-Agent", userAgent)
                .timeout(Duration.ofSeconds(5))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private static final class ManualTicker extends Ticker {
        private long now;

        @Override
        public long read() {
            return now;
        }
    }
}

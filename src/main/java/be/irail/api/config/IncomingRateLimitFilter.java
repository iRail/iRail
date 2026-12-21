package be.irail.api.config;

import com.google.common.base.Ticker;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.google.common.net.InetAddresses;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.catalina.Globals;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class IncomingRateLimitFilter extends HttpFilter {
    private static final Logger log = LogManager.getLogger(IncomingRateLimitFilter.class);
    private static final long WINDOW_NANOS = TimeUnit.MINUTES.toNanos(1);
    /**
     * Behind Cloudflare, the Workers of all other zones share this client address.
     *
     * @see <a href="https://developers.cloudflare.com/fundamentals/reference/http-headers/">Cloudflare HTTP headers</a>
     */
    private static final String CLOUDFLARE_WORKERS_IP = "2a06:98c0:3600::103";
    /**
     * The name in "name/version (website; mail)". The length limit keeps the quota keys small.
     */
    private static final Pattern APPLICATION_NAME = Pattern.compile("[^/]{1,64}");

    private final int limit;
    private final Set<String> allowlist;
    private final String remoteIpHeader;
    private final Ticker ticker;
    private final IncomingRateLimitUsage usage;
    private final LoadingCache<String, RequestWindow> rateLimitWindowsByIp;

    IncomingRateLimitFilter(int limit, String allowlist, String remoteIpHeader, Ticker ticker,
                            IncomingRateLimitUsage usage) {
        this.limit = limit;
        this.allowlist = parseAllowlist(allowlist);
        this.remoteIpHeader = remoteIpHeader;
        this.ticker = ticker;
        this.usage = usage;
        rateLimitWindowsByIp = CacheBuilder.newBuilder()
                .maximumSize(100_000)
                .expireAfterAccess(Duration.ofMinutes(2))
                .ticker(ticker)
                .build(CacheLoader.from(ip -> new RequestWindow()));
    }

    @Override
    protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String remoteAddress = request.getRemoteAddr();
        String ip = forwardedClientIp(request);
        if (ip == null) {
            ip = normalizeIp(remoteAddress);
        }
        String clientIp = ip != null ? ip : remoteAddress;
        long retryAfter = ip != null && allowlist.contains(ip) ? 0
                : rateLimitWindowsByIp.getUnchecked(quotaKey(request, clientIp))
                        .getWaitTimeUntilNextRequest(limit, ticker);
        if (retryAfter == 0) {
            usage.recordAcceptedRequest(clientIp);
            chain.doFilter(request, response);
            return;
        }

        String userAgent = request.getHeader("User-Agent");
        log.error("Incoming rate limit blocked request: clientIp={} userAgent=\"{}\" retryAfterSeconds={}",
                clientIp, userAgent == null ? "-" : userAgent.replace('\r', ' ').replace('\n', ' '), retryAfter);

        response.setStatus(429);
        response.setContentType("application/json");
        response.setHeader("Retry-After", Long.toString(retryAfter));
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().write("{\"message\":\"Too many requests\"}");
    }

    private String forwardedClientIp(HttpServletRequest request) {
        if (!Boolean.TRUE.equals(request.getAttribute(Globals.REQUEST_FORWARDED_ATTRIBUTE))) {
            return null;
        }

        // Tomcat processes the list from the right, leaving any earlier entries in the header.
        String forwardedFor = request.getHeader(remoteIpHeader);
        if (forwardedFor == null) {
            return null;
        }
        int comma = forwardedFor.indexOf(',');
        String firstAddress = comma < 0 ? forwardedFor : forwardedFor.substring(0, comma);
        return normalizeIp(firstAddress.strip());
    }

    /**
     * Cloudflare Workers all share one address, so each application calling from it gets its own quota.
     */
    private static String quotaKey(HttpServletRequest request, String clientIp) {
        String userAgent = request.getHeader("User-Agent");
        if (userAgent == null || !CLOUDFLARE_WORKERS_IP.equals(clientIp)) {
            return clientIp;
        }
        Matcher name = APPLICATION_NAME.matcher(userAgent);
        return name.lookingAt() ? clientIp + " " + name.group() : clientIp;
    }

    private static Set<String> parseAllowlist(String configuredAddresses) {
        if (configuredAddresses.isBlank()) {
            return Set.of();
        }

        Set<String> addresses = new HashSet<>();
        for (String entry : configuredAddresses.split(",", -1)) {
            String normalized = normalizeIp(entry.strip());
            if (normalized == null) {
                throw new IllegalArgumentException("IRAIL_HTTP_RATE_LIMIT_ALLOWLIST requires comma-separated IP addresses"
                        + " (invalid entry: '" + entry + "')");
            }
            addresses.add(normalized);
        }
        return Set.copyOf(addresses);
    }

    private static String normalizeIp(String address) {
        if (address.indexOf('%') >= 0) {
            return null;
        }
        try {
            return InetAddresses.toAddrString(InetAddresses.forString(address));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static final class RequestWindow {
        private long startedAt;
        private int requests;

        /**
         * Records the request if allowed and returns zero, or returns the retry delay in seconds.
         */
        synchronized long getWaitTimeUntilNextRequest(int limit, Ticker ticker) {
            long now = ticker.read();
            if (requests == 0 || now - startedAt >= WINDOW_NANOS) {
                startedAt = now;
                requests = 0;
            }
            if (requests < limit) {
                requests++;
                return 0;
            }

            long remainingNanos = WINDOW_NANOS - (now - startedAt);
            return TimeUnit.NANOSECONDS.toSeconds(remainingNanos - 1) + 1;
        }
    }
}

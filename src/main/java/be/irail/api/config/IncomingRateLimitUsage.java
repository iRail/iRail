package be.irail.api.config;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

final class IncomingRateLimitUsage {
    private static final Logger log = LogManager.getLogger(IncomingRateLimitUsage.class);
    private static final long REPORT_INTERVAL_MINUTES = 1;

    private Map<String, Long> acceptedRequestsByIp = new HashMap<>();

    synchronized void recordAcceptedRequest(String clientIp) {
        acceptedRequestsByIp.merge(clientIp, 1L, Long::sum);
    }

    @Scheduled(fixedRate = REPORT_INTERVAL_MINUTES, initialDelay = REPORT_INTERVAL_MINUTES, timeUnit = TimeUnit.MINUTES)
    void logAcceptedRequests() {
        var counts = drainAcceptedRequestsByIp();
        if (!counts.isEmpty()) {
            log.info("Incoming rate limit usage: intervalMinutes={} acceptedRequestsByIp={}",
                    REPORT_INTERVAL_MINUTES, counts);
        }
    }

    synchronized Map<String, Long> drainAcceptedRequestsByIp() {
        var counts = acceptedRequestsByIp;
        acceptedRequestsByIp = new HashMap<>();
        return counts;
    }
}

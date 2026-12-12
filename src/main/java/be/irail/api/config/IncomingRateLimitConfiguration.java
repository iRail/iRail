package be.irail.api.config;

import com.google.common.base.Ticker;
import jakarta.servlet.DispatcherType;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

@Configuration(proxyBeanMethods = false)
class IncomingRateLimitConfiguration {
    private static final Logger log = LogManager.getLogger(IncomingRateLimitConfiguration.class);

    @Bean
    IncomingRateLimitUsage incomingRateLimitUsage() {
        return new IncomingRateLimitUsage();
    }

    @Bean
    ServletContextInitializer incomingRateLimit(
            @Value("${irail.http.limit-rpm-per-ip:${IRAIL_HTTP_LIMIT_RPM_PER_IP:0}}") int limit,
            @Value("${irail.http.rate-limit-allowlist:${IRAIL_HTTP_RATE_LIMIT_ALLOWLIST:}}") String allowlist,
            @Value("${server.tomcat.remoteip.remote-ip-header:X-Forwarded-For}") String remoteIpHeader,
            IncomingRateLimitUsage usage) {
        if (limit < 0) {
            log.error("Invalid IRAIL_HTTP_LIMIT_RPM_PER_IP={}. Incoming rate limiting is disabled.", limit);
        }
        if (limit <= 0) {
            return servletContext -> {
            };
        }

        var registration = new FilterRegistrationBean<>(
                new IncomingRateLimitFilter(limit, allowlist, remoteIpHeader, Ticker.systemTicker(), usage));
        registration.setName("incomingRateLimit");
        registration.addUrlPatterns("/*");
        registration.setDispatcherTypes(DispatcherType.REQUEST);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}

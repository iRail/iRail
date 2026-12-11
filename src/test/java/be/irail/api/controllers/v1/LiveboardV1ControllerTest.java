package be.irail.api.controllers.v1;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LiveboardV1ControllerTest {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 11, 12, 0);

    @Test
    void usesHtmlOnlyOutsideTheRivWindow() {
        assertTrue(LiveboardV1Controller.usesWebsiteAsSource(NOW.minusMinutes(31), NOW));
        assertFalse(LiveboardV1Controller.usesWebsiteAsSource(NOW.minusMinutes(30), NOW));
        assertFalse(LiveboardV1Controller.usesWebsiteAsSource(NOW, NOW));
        assertFalse(LiveboardV1Controller.usesWebsiteAsSource(NOW.plusDays(3), NOW));
        assertTrue(LiveboardV1Controller.usesWebsiteAsSource(NOW.plusDays(3).plusMinutes(1), NOW));
    }
}

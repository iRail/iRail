package be.irail.api.dto.result.v2;

import be.irail.api.dto.DepartureArrivalState;
import be.irail.api.dto.PlatformInfo;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDateTime;

import static be.irail.api.util.TimeZoneConfig.BRUSSELS;
import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;

/**
 * The scheduled departure or arrival of a service at a stop and its latest known status.
 *
 * @param scheduledDateTime the timetable date and time in ISO 8601 format with a UTC offset, if available
 * @param delay             the difference from the scheduled time in seconds, with positive values indicating lateness
 * @param platform          the platform designation, if available
 * @param platformChanged   true when the assigned platform differs from the scheduled one, otherwise omitted
 * @param canceled          whether this departure or arrival has been canceled
 * @param extra             whether this is an additional call outside the original timetable
 * @param status            the vehicle's progress relative to the stop, if known
 * @param occupancy         the reported level of crowding aboard the vehicle at this stop, if available
 */
@JsonInclude(NON_NULL)
public record DepartureOrArrival(String scheduledDateTime, int delay, String platform, Boolean platformChanged,
                                 boolean canceled, boolean extra, DepartureArrivalState status,
                                 Occupancy occupancy) {

    public static DepartureOrArrival from(be.irail.api.dto.DepartureOrArrival event) {
        if (event == null) {
            return null;
        }

        PlatformInfo platform = event.getPlatform();
        return new DepartureOrArrival(timestamp(event.getScheduledDateTime()), event.getDelay(),
                platform == null ? null : platform.getDesignation(),
                platform == null || !platform.hasChanged() ? null : true,
                event.isCancelled(), event.isExtra(), event.getStatus(), Occupancy.from(event.getOccupancy()));
    }

    private static String timestamp(LocalDateTime dateTime) {
        return dateTime == null ? null : dateTime.atZone(BRUSSELS).toOffsetDateTime().toString();
    }
}

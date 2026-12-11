package be.irail.api.dto.result.v2;

import be.irail.api.dto.StationDto;
import com.fasterxml.jackson.annotation.JsonInclude;

import static be.irail.api.util.V2Identifiers.stationIdOrNull;
import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;

/**
 * A named place on the transport network where passengers can board or leave a service.
 *
 * @param id        the nine-digit stop identifier, including leading zeroes, if available
 * @param name      the stop name in the requested language
 * @param latitude  the stop's latitude in decimal degrees, if available
 * @param longitude the stop's longitude in decimal degrees, if available
 */
@JsonInclude(NON_NULL)
public record Stop(String id, String name, Double latitude, Double longitude) {

    public static Stop from(StationDto station) {
        if (station == null) {
            return null;
        }

        return new Stop(stationIdOrNull(station.getId()), station.getLocalizedStationName(),
                station.getLatitude(), station.getLongitude());
    }
}

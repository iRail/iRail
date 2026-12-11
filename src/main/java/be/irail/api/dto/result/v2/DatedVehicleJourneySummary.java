package be.irail.api.dto.result.v2;

import be.irail.api.dto.StationDto;
import be.irail.api.dto.Vehicle;
import be.irail.api.dto.VehicleDirection;
import com.fasterxml.jackson.annotation.JsonInclude;

import static be.irail.api.util.V2Identifiers.stationIdOrNull;
import static be.irail.api.util.V2Identifiers.vehicleId;
import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;

/**
 * The identity and direction of a train or replacement bus running on a particular service date.
 *
 * @param id                 the canonical vehicle service identifier, such as {@code IC537} or {@code BUS537}
 * @param journeyStartDate   the service date on which this run starts, even if it continues past midnight
 * @param direction          the destination name shown to passengers, if available
 * @param directionStationId the identifier of the destination station, if available
 */
@JsonInclude(NON_NULL)
public record DatedVehicleJourneySummary(String id, String journeyStartDate, String direction,
                                         String directionStationId) {

    public static DatedVehicleJourneySummary from(Vehicle vehicle) {
        if (vehicle == null) {
            return null;
        }

        VehicleDirection direction = vehicle.getDirection();
        StationDto station = direction == null ? null : direction.getStation();
        return new DatedVehicleJourneySummary(vehicleId(vehicle), vehicle.getJourneyStartDate().toString(),
                direction == null ? null : direction.getName(), station == null ? null : stationIdOrNull(station.getId()));
    }
}

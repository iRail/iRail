package be.irail.api.dto.result.v2;

import com.fasterxml.jackson.annotation.JsonInclude;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;

/**
 * A single service listed on a station's departure or arrival board.
 *
 * @param datedVehicleJourney the service making this station call, if available
 * @param event               the departure or arrival shown on the board
 * @param composition         formation data or historical statistics for the incoming or outgoing segment, if available
 */
@JsonInclude(NON_NULL)
public record StationBoardCall(DatedVehicleJourneySummary datedVehicleJourney, DepartureOrArrival event,
                               Composition composition) {
}

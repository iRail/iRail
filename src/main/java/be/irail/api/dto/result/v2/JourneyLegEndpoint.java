package be.irail.api.dto.result.v2;

import com.fasterxml.jackson.annotation.JsonInclude;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;

/**
 * The place and time at which one leg of a passenger journey begins or ends.
 *
 * @param station the stop where the leg begins or ends
 * @param event   the departure or arrival at that stop
 */
@JsonInclude(NON_NULL)
public record JourneyLegEndpoint(Stop station, DepartureOrArrival event) {

    public static JourneyLegEndpoint from(be.irail.api.dto.DepartureOrArrival event) {
        return new JourneyLegEndpoint(Stop.from(event.getStation()), DepartureOrArrival.from(event));
    }
}

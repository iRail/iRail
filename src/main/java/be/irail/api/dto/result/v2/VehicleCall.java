package be.irail.api.dto.result.v2;

import be.irail.api.dto.DepartureAndArrival;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;

/**
 * One visit to a stop in the course of a vehicle journey.
 *
 * @param station   the stop visited by the vehicle
 * @param arrival   the vehicle's arrival at the stop, if applicable
 * @param departure the vehicle's departure from the stop, if applicable
 */
@JsonInclude(NON_NULL)
public record VehicleCall(Stop station, DepartureOrArrival arrival, DepartureOrArrival departure) {

    private static VehicleCall from(DepartureAndArrival call) {
        return new VehicleCall(Stop.from(call.getStation()), DepartureOrArrival.from(call.getArrival()),
                DepartureOrArrival.from(call.getDeparture()));
    }

    public static List<VehicleCall> fromCallsWithEvents(List<DepartureAndArrival> calls) {
        return calls.stream().filter(call -> call.hasArrival() || call.hasDeparture()).map(VehicleCall::from).toList();
    }
}

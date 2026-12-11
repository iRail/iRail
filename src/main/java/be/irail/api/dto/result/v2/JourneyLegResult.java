package be.irail.api.dto.result.v2;

import be.irail.api.dto.JourneyLegType;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;

/**
 * One stage of a passenger itinerary, such as a train ride or a walk between platforms.
 *
 * @param type                the kind of journey leg, such as a vehicle ride or a walk
 * @param departure           where and when this leg starts
 * @param arrival             where and when this leg ends
 * @param stops               the intermediate calls between departure and arrival
 * @param reachable           whether the passenger can reach this leg before it departs
 * @param datedVehicleJourney the dated vehicle journey used for this leg, if it involves a vehicle
 * @param alerts              passenger notices that apply to this leg
 * @param composition         formation data or historical statistics for the portion ridden, if available
 */
@JsonInclude(NON_NULL)
public record JourneyLegResult(JourneyLegType type, JourneyLegEndpoint departure, JourneyLegEndpoint arrival,
                               List<VehicleCall> stops, boolean reachable,
                               DatedVehicleJourneySummary datedVehicleJourney, List<Alert> alerts,
                               Composition composition) {
}

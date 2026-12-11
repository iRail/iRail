package be.irail.api.dto.result.v2;

import java.util.List;

/**
 * The travel options found between an origin and a destination for the requested time.
 *
 * @param journeys the itineraries found for the requested stops and time
 */
public record JourneyPlanningResponse(List<JourneyPlan> journeys) {
}

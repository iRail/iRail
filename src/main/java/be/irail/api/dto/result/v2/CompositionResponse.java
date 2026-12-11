package be.irail.api.dto.result.v2;

/**
 * The formation of a particular train service on its operating date.
 *
 * @param datedVehicleJourney the train service to which the composition applies
 * @param composition         the train formation data or historical statistics for that service
 */
public record CompositionResponse(DatedVehicleJourneySummary datedVehicleJourney, Composition composition) {
}

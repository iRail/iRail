package be.irail.api.dto.result.v2;

/**
 * A reference to the specific service run matched by a vehicle lookup.
 *
 * @param vehicleId        the canonical identifier of the matched vehicle service
 * @param journeyStartDate the service date on which the matched run starts
 * @param url              the API path of the matched dated vehicle journey
 */
public record DatedVehicleJourneyReference(String vehicleId, String journeyStartDate, String url) {
}

package be.irail.api.dto.result.v2;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;

/**
 * The stop-by-stop journey of a train or replacement bus on its service date.
 *
 * @param summary     the identity and direction of the dated vehicle journey
 * @param stops       the vehicle's calls in journey order
 * @param alerts      passenger notices that apply to the vehicle journey
 * @param composition formation data or historical statistics along the journey, if available
 */
@JsonInclude(NON_NULL)
public record DatedVehicleJourneyResponse(DatedVehicleJourneySummary summary, List<VehicleCall> stops,
                                          List<Alert> alerts, Composition composition) {
}

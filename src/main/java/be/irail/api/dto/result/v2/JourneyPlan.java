package be.irail.api.dto.result.v2;

import java.util.List;

/**
 * One possible itinerary for a passenger travelling between two stops.
 *
 * @param legs   the stages of the itinerary in travel order
 * @param notes  additional travel information for the itinerary
 * @param alerts passenger notices that apply to the itinerary
 */
public record JourneyPlan(List<JourneyLegResult> legs, List<String> notes, List<Alert> alerts) {
}

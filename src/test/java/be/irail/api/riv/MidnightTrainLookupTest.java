package be.irail.api.riv;

import be.irail.api.dto.CachedData;
import be.irail.api.dto.Vehicle;
import be.irail.api.gtfs.dao.GtfsInMemoryDao;
import be.irail.api.gtfs.dao.MidnightTrainFixture;
import be.irail.api.riv.requests.VehicleJourneyRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Lookups for a train which runs past midnight on two consecutive days, without calling the NMBS.
 */
class MidnightTrainLookupTest {
    private final LocalDate today = LocalDate.now();
    private final RecordingRepository repository = new RecordingRepository();
    private GtfsInMemoryDao previousDao;

    @BeforeEach
    void loadGtfs() {
        previousDao = GtfsInMemoryDao.getInstance();
        GtfsInMemoryDao.setInstance(MidnightTrainFixture.daoWithTrain538(today));
    }

    @AfterEach
    void restoreGtfs() {
        GtfsInMemoryDao.setInstance(previousDao);
    }

    @Test
    void vehicleLookupUsesTheJourneyReferenceOfTheRunAtThatTime() throws Exception {
        repository.cacheDiscoveredJourneyReference(538, today.minusDays(1), "ref-yesterday");
        repository.cacheDiscoveredJourneyReference(538, today, "ref-today");

        repository.getVehicleJourneyData(new VehicleJourneyRequest("IC538", today.atTime(0, 30), null));
        repository.getVehicleJourneyData(new VehicleJourneyRequest("IC538", today.atTime(10, 0), null));

        assertEquals(List.of("ref-yesterday", "ref-today"), repository.requestedJourneyRefs);
    }

    @Test
    void compositionLookupUsesTheRunOfTheVehicleStartDate() throws Exception {
        new NmbsRivCompositionClient(null, repository).getComposition(Vehicle.fromTypeAndNumber("IC", 538, today));

        assertEquals(List.of(MidnightTrainFixture.DESTINATION_TODAY), repository.requestedCompositionDestinations);
    }

    private static class RecordingRepository extends NmbsRivRawDataRepository {
        private final ObjectMapper objectMapper = new ObjectMapper();
        private final List<String> requestedJourneyRefs = new ArrayList<>();
        private final List<String> requestedCompositionDestinations = new ArrayList<>();

        RecordingRepository() {
            super(10, "");
        }

        @Override
        CachedData<JsonNode> getJourneyDetailResponse(String journeyDetailRef, String language) {
            requestedJourneyRefs.add(journeyDetailRef);
            return new CachedData<>(objectMapper.createObjectNode(), 60);
        }

        @Override
        public CachedData<JsonNode> getVehicleCompositionData(String trainNumber, String fromUic, String toUic, LocalDate date) {
            requestedCompositionDestinations.add(toUic);
            JsonNode noSegments = objectMapper.createObjectNode().set("lastPlanned", objectMapper.createArrayNode());
            return new CachedData<>(noSegments, 60);
        }
    }
}

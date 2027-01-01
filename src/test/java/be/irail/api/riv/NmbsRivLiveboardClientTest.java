package be.irail.api.riv;

import be.irail.api.db.OccupancyDao;
import be.irail.api.db.Station;
import be.irail.api.db.StationsDao;
import be.irail.api.dto.CachedData;
import be.irail.api.dto.Language;
import be.irail.api.dto.TimeSelection;
import be.irail.api.dto.result.LiveboardSearchResult;
import be.irail.api.gtfs.dao.GtfsInMemoryDao;
import be.irail.api.gtfs.dao.MidnightTrainFixture;
import be.irail.api.riv.requests.LiveboardRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.collect.ArrayListMultimap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NmbsRivLiveboardClientTest {
    private final LocalDate today = LocalDate.now();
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
    void departureWithoutDestinationCodeGetsTheDestinationOfTheRun() {
        assertEquals(
                List.of(MidnightTrainFixture.DESTINATION_TODAY),
                directions(TimeSelection.DEPARTURE, today.atTime(23, 50))
        );
    }

    @Test
    void arrivalWithoutOriginCodeGetsTheOriginOfTheRun() {
        assertEquals(
                List.of(MidnightTrainFixture.ORIGIN),
                directions(TimeSelection.ARRIVAL, today.atTime(0, 40))
        );
    }

    @Test
    void departureAfterMidnightTomorrowGetsTheDestinationOfTodaysRun() {
        assertEquals(
                List.of(MidnightTrainFixture.DESTINATION_TODAY),
                directions(TimeSelection.DEPARTURE, today.plusDays(1).atTime(0, 30))
        );
    }

    @Test
    void departureAfterMidnightTodayGetsTheDestinationOfYesterdaysRun() {
        assertEquals(
                List.of(MidnightTrainFixture.DESTINATION_YESTERDAY),
                directions(TimeSelection.DEPARTURE, today.atTime(0, 30))
        );
    }

    private List<String> directions(TimeSelection timeSelection, LocalDateTime plannedTime) {
        NmbsRivRawDataRepository repository = mock(NmbsRivRawDataRepository.class);
        StationsDao stationsDao = mock(StationsDao.class);
        OccupancyDao occupancyDao = mock(OccupancyDao.class);

        ObjectMapper objectMapper = new ObjectMapper();
        ObjectNode entry = objectMapper.createObjectNode();
        String timeKey = timeSelection == TimeSelection.ARRIVAL ? "PlannedArrival" : "PlannedDeparture";
        entry.put(timeKey, plannedTime.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        entry.put("TrainNumber", 538);
        entry.put("CommercialType", "IC");
        if (timeSelection == TimeSelection.ARRIVAL) {
            entry.putNull("Origin1UicCode"); // A null code counts as missing too
        }
        ObjectNode json = objectMapper.createObjectNode();
        json.set("entries", objectMapper.createArrayNode().add(entry));

        when(repository.getLiveboardData(any())).thenReturn(new CachedData<>(json, 60));
        when(stationsDao.getStationFromId(any())).thenAnswer(invocation -> {
            String id = invocation.getArgument(0);
            return id != null && id.matches("\\d{7}") ? station(id) : null;
        });
        when(occupancyDao.getOccupancy(anyString(), any())).thenReturn(ArrayListMultimap.create());

        NmbsRivLiveboardClient client = new NmbsRivLiveboardClient(repository, stationsDao, occupancyDao);
        LiveboardSearchResult result = client.getLiveboard(
                new LiveboardRequest(station("8813003"), plannedTime, timeSelection, Language.EN)
        );
        return result.getStops().stream()
                .map(stop -> stop.getVehicle().getDirection().getStation().getId().substring(2))
                .toList();
    }

    private Station station(String hafasId) {
        return new Station("http://irail.be/stations/NMBS/00" + hafasId, hafasId, 4.0, 50.0);
    }
}

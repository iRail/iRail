package be.irail.api.controllers.v1;

import be.irail.api.db.CompositionDao;
import be.irail.api.db.Station;
import be.irail.api.dto.Vehicle;
import be.irail.api.dto.vehiclecomposition.TrainComposition;
import be.irail.api.gtfs.dao.GtfsInMemoryDao;
import be.irail.api.riv.NmbsRivCompositionClient;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CompositionV1ControllerTest {
    private final LocalDate today = LocalDate.now();
    private final String requestedDate = today.format(DateTimeFormatter.ofPattern("ddMMyy"));
    private GtfsInMemoryDao previousDao;
    private GtfsInMemoryDao gtfsDao;
    private CompositionDao compositionDao;
    private NmbsRivCompositionClient compositionClient;
    private CompositionV1Controller controller;

    @BeforeEach
    void setUp() {
        previousDao = GtfsInMemoryDao.getInstance();
        gtfsDao = mock(GtfsInMemoryDao.class);
        GtfsInMemoryDao.setInstance(gtfsDao);
        compositionDao = mock(CompositionDao.class);
        compositionClient = mock(NmbsRivCompositionClient.class);
        controller = new CompositionV1Controller(compositionDao, compositionClient);
    }

    @AfterEach
    void restoreGtfs() {
        GtfsInMemoryDao.setInstance(previousDao);
    }

    @Test
    void nightRequestReadsTheStoredCompositionOfYesterdaysRun() throws Exception {
        Vehicle yesterdayRun = Vehicle.fromTypeAndNumber("IC", 538, today.minusDays(1));
        when(gtfsDao.getVehicle(538, today)).thenReturn(yesterdayRun);
        when(compositionDao.getComposition(yesterdayRun, today.minusDays(1)))
                .thenReturn(List.of(composition(yesterdayRun, "source-yesterday")));

        Response response = controller.getComposition("IC538", requestedDate, "en", "json");

        assertTrue(((String) response.getEntity()).contains("source-yesterday"));
        verify(compositionClient, never()).getComposition(any());
    }

    @Test
    void requestAfterTheNightIsNotAnsweredWithTheCachedCompositionOfYesterdaysRun() throws Exception {
        Vehicle yesterdayRun = Vehicle.fromTypeAndNumber("IC", 538, today.minusDays(1));
        Vehicle todayRun = Vehicle.fromTypeAndNumber("IC", 538, today);
        when(gtfsDao.getVehicle(538, today)).thenReturn(yesterdayRun, todayRun);
        when(compositionDao.getComposition(yesterdayRun, today.minusDays(1)))
                .thenReturn(List.of(composition(yesterdayRun, "source-yesterday")));
        when(compositionDao.getComposition(todayRun, today))
                .thenReturn(List.of(composition(todayRun, "source-today")));

        Response first = controller.getComposition("IC538", requestedDate, "en", "json");
        Response second = controller.getComposition("IC538", requestedDate, "en", "json");

        assertTrue(((String) first.getEntity()).contains("source-yesterday"));
        assertTrue(((String) second.getEntity()).contains("source-today"));
    }

    private static TrainComposition composition(Vehicle vehicle, String source) {
        Station origin = new Station("http://irail.be/stations/NMBS/008814001", "Brussels", 4.0, 50.0);
        Station destination = new Station("http://irail.be/stations/NMBS/008892007", "Antwerp", 4.0, 51.0);
        return new TrainComposition(vehicle, origin, destination, source, List.of());
    }
}

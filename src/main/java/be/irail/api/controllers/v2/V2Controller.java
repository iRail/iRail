package be.irail.api.controllers.v2;

import be.irail.api.db.Station;
import be.irail.api.db.StationsDao;
import be.irail.api.exception.InternalProcessingException;
import be.irail.api.exception.IrailHttpException;
import be.irail.api.exception.request.BadRequestException;
import be.irail.api.exception.request.RequestedStopNotFoundException;
import com.google.common.util.concurrent.UncheckedExecutionException;
import jakarta.ws.rs.NotFoundException;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.concurrent.ExecutionException;

import static be.irail.api.util.TimeZoneConfig.BRUSSELS;
import static be.irail.api.util.V2Identifiers.stationIdOrNull;

abstract class V2Controller {
    protected static Station stop(StationsDao stations, String id) {
        var station = findStation(stations, id, "id");
        if (station == null) {
            throw new NotFoundException("Stop '" + id + "' not found");
        }

        return station;
    }

    protected static Station station(StationsDao stations, String id, String parameter) {
        var station = findStation(stations, id, parameter);
        if (station == null) {
            throw new RequestedStopNotFoundException(parameter, id);
        }

        return station;
    }

    private static Station findStation(StationsDao stations, String id, String parameter) {
        if (stationIdOrNull(id) == null) {
            throw new BadRequestException("Expected a nine-digit station ID", parameter, id);
        }
        return stations.getStationFromId(id);
    }

    protected static LocalDate parseDate(String date) {
        try {
            if (date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
                return LocalDate.parse(date);
            }
        } catch (DateTimeParseException ignored) {
        }
        throw new BadRequestException("Expected YYYY-MM-DD", "date", date);
    }

    protected static LocalDateTime parseDateTime(String parameter, String datetime) {
        if (datetime == null) {
            throw new BadRequestException("Expected an ISO 8601 date-time", parameter);
        }

        try {
            var parsed = DateTimeFormatter.ISO_DATE_TIME.parseBest(datetime, OffsetDateTime::from, LocalDateTime::from);
            return parsed instanceof OffsetDateTime offset
                    ? offset.atZoneSameInstant(BRUSSELS).toLocalDateTime() : (LocalDateTime) parsed;
        } catch (DateTimeParseException e) {
            throw new BadRequestException("Expected an ISO 8601 date-time", parameter, datetime);
        }
    }

    protected interface Search<T> {
        T get() throws ExecutionException;
    }

    protected static <T> T read(Search<T> search) {
        try {
            return search.get();
        } catch (ExecutionException | UncheckedExecutionException e) {
            if (e.getCause() instanceof IrailHttpException exception) {
                throw exception;
            }

            throw new InternalProcessingException(e.getCause());
        }
    }
}

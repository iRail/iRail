package be.irail.api.controllers.v2;

import be.irail.api.exception.InternalProcessingException;
import be.irail.api.exception.request.BadRequestException;
import be.irail.api.gtfs.dao.GtfsInMemoryDao;
import be.irail.api.riv.JourneyWithOriginAndDestination;
import be.irail.api.util.VehicleIdTools;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Optional;

record VehicleReference(int number, String type) {
    static VehicleReference canonical(String id) {
        if (!id.matches("(?:[A-Za-z][A-Za-z0-9]*)?[0-9]+")) {
            throw new BadRequestException("Expected a vehicle ID such as IC537 or BUS537", "id", id);
        }
        var reference = parse("id", id);
        return reference.type == null ? new VehicleReference(reference.number, "") : reference;
    }

    static VehicleReference parse(String parameter, String value) {
        if (value != null) {
            var normalized = value.strip().toUpperCase(Locale.ROOT);
            if (normalized.matches("(?:[A-Z][A-Z0-9]*\\s*)?[0-9]+")) {
                var parts = normalized.split("\\s+", 2);
                var compact = String.join("", parts);
                try {
                    int number = VehicleIdTools.extractTrainNumber(compact);
                    var type = VehicleIdTools.extractTrainType(compact);
                    if (number > 0 && (parts.length == 1 || parts[0].equals(type))) {
                        return new VehicleReference(number, type.isEmpty() ? null : type);
                    }
                } catch (InternalProcessingException ignored) {
                    // Unrepresentable numbers are invalid request input.
                }
            }
        }
        throw new BadRequestException("Expected a vehicle reference such as IC537, 537 or BUS537", parameter, value);
    }

    Optional<JourneyWithOriginAndDestination> on(LocalDate date) {
        var gtfs = GtfsInMemoryDao.getInstance();
        return gtfs == null ? Optional.empty() : gtfs.getVehicleOnServiceDate(number, date, type);
    }
}

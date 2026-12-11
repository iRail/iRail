package be.irail.api.util;

import be.irail.api.dto.Vehicle;

import java.util.regex.Pattern;

public final class V2Identifiers {
    private static final Pattern STATION_ID = Pattern.compile("[0-9]{9}");

    private V2Identifiers() {
    }

    public static String stationIdOrNull(String id) {
        return id != null && STATION_ID.matcher(id).matches() ? id : null;
    }

    public static String vehicleId(Vehicle vehicle) {
        return vehicle.getId().replaceFirst("(?i)^BE\\.NMBS\\.", "").replace(" ", "");
    }
}

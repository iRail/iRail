package be.irail.api.dto.result.v2;

import be.irail.api.dto.vehiclecomposition.RollingMaterialType;
import be.irail.api.dto.vehiclecomposition.TrainCompositionUnit;
import be.irail.api.dto.vehiclecomposition.TrainCompositionUnitWithId;
import com.fasterxml.jackson.annotation.JsonInclude;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;

/**
 * One rolling stock unit in a train formation, such as a carriage or locomotive.
 *
 * @param type             the rolling stock family
 * @param subtype          the specific variant of the rolling stock
 * @param seatsFirstClass  the number of first-class seats in this unit
 * @param seatsSecondClass the number of second-class seats in this unit
 * @param orientation      the orientation of the unit within the formation, if included
 * @param uicCode          the unit's UIC vehicle number as a string, if available
 * @param materialNumber   the unit number displayed to passengers, if available
 * @param hasBikeSection   whether the unit has a dedicated bicycle area, if included
 * @param hasPrmSection    whether the unit has a dedicated area for passengers with reduced mobility, if included
 * @param hasToilet        whether the unit has a toilet, if included
 * @param hasPrmToilet     whether the unit has an accessible toilet, if included
 */
@JsonInclude(NON_NULL)
public record CompositionUnit(String type, String subtype, int seatsFirstClass, int seatsSecondClass,
                              String orientation, String uicCode, Integer materialNumber, Boolean hasBikeSection,
                              Boolean hasPrmSection, Boolean hasToilet, Boolean hasPrmToilet) {

    public static CompositionUnit from(TrainCompositionUnit unit, boolean detailed) {
        var material = unit.getMaterialType();
        var identified = detailed && unit instanceof TrainCompositionUnitWithId withId ? withId : null;
        return new CompositionUnit(material.getParentType(), material.getSubType(), unit.getSeatsFirstClass(),
                unit.getSeatsSecondClass(), detailed ? orientation(material) : null,
                uicCode(identified), materialNumber(identified),
                detailed ? unit.hasBikeSection() : null, detailed ? unit.hasPrmSection() : null,
                detailed ? unit.hasToilet() : null, detailed ? unit.hasPrmToilet() : null);
    }

    private static String orientation(RollingMaterialType material) {
        return material.getOrientation() == null ? null : material.getOrientation().name();
    }

    private static String uicCode(TrainCompositionUnitWithId unit) {
        return unit == null || unit.getUicCode() <= 0 ? null : Long.toString(unit.getUicCode());
    }

    private static Integer materialNumber(TrainCompositionUnitWithId unit) {
        return unit == null || unit.getMaterialNumber() <= 0 ? null : unit.getMaterialNumber();
    }
}

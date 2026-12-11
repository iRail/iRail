package be.irail.api.dto.result.v2;

import be.irail.api.dto.Message;
import be.irail.api.dto.MessageLink;
import be.irail.api.dto.MessageType;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;

/**
 * A passenger notice about conditions affecting a service or journey.
 *
 * @param id        the notice identifier
 * @param type      the category of the notice
 * @param header    the notice headline
 * @param lead      the short introduction to the notice
 * @param text      the full notice text as plain text
 * @param validFrom when the notice becomes active
 * @param validUpTo when the notice expires
 * @param links     links to related information
 */
@JsonInclude(NON_NULL)
public record Alert(String id, MessageType type, String header, String lead, String text,
                    String validFrom, String validUpTo, List<MessageLink> links) {

    private static Alert from(Message alert) {
        return new Alert(alert.getId(), alert.getType(), alert.getHeader(), alert.getLeadText(),
                alert.getStrippedMessage(), stringify(alert.getValidFrom()), stringify(alert.getValidUpTo()),
                alert.getLinks());
    }

    public static List<Alert> fromAll(List<Message> alerts) {
        return alerts.stream().map(Alert::from).toList();
    }

    private static String stringify(Object value) {
        return value == null ? null : value.toString();
    }
}

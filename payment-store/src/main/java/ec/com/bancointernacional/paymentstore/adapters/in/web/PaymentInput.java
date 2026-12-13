package ec.com.bancointernacional.paymentstore.adapters.in.web;

import ec.com.bancointernacional.paymentstore.domain.AttemptResult;
import ec.com.bancointernacional.paymentstore.domain.TransferData;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

final class PaymentInput {
    private static final Set<String> TRANSFER_FIELDS = Set.of(
            "sourceAccount", "destinationAccount", "destinationBankCode", "amount", "currency");
    private static final Set<String> RESULT_FIELDS = Set.of(
            "outcome", "reasonCode", "coreCode", "coreReference", "retryAt");
    private static final Pattern AMOUNT = Pattern.compile("0*[0-9]{1,17}([.][0-9]{1,2})?");
    private static final Pattern DATE_TIME = Pattern.compile(
            "[0-9]{4}-[0-9]{2}-[0-9]{2}[Tt][0-9]{2}:[0-9]{2}:[0-9]{2}([.][0-9]{1,9})?([Zz]|[+-][0-9]{2}:[0-9]{2})");

    private PaymentInput() {
    }

    static UUID identifier(String value) {
        try {
            var id = UUID.fromString(value);
            if (id.toString().equalsIgnoreCase(value)) {
                return id;
            }
        } catch (IllegalArgumentException invalid) {
            throw new InvalidRequest();
        }
        throw new InvalidRequest();
    }

    static TransferData transfer(JsonNode body) {
        requireFields(body, TRANSFER_FIELDS);
        String amount = text(body, "amount");
        if (!AMOUNT.matcher(amount).matches()) {
            throw new InvalidRequest();
        }
        try {
            return new TransferData(text(body, "sourceAccount"), text(body, "destinationAccount"),
                    optionalText(body, "destinationBankCode"), new BigDecimal(amount), text(body, "currency"));
        } catch (IllegalArgumentException invalid) {
            throw new InvalidRequest();
        }
    }

    static AttemptResult result(JsonNode body) {
        requireFields(body, RESULT_FIELDS);
        try {
            var outcome = AttemptResult.Outcome.valueOf(text(body, "outcome"));
            return new AttemptResult(outcome, optionalText(body, "reasonCode"), optionalText(body, "coreCode"),
                    optionalText(body, "coreReference"), dateTime(optionalText(body, "retryAt")));
        } catch (IllegalArgumentException | DateTimeParseException invalid) {
            throw new InvalidRequest();
        }
    }

    private static void requireFields(JsonNode body, Set<String> fields) {
        if (!body.isObject() || !fields.containsAll(body.propertyNames())) {
            throw new InvalidRequest();
        }
    }

    private static String text(JsonNode body, String name) {
        var value = body.path(name);
        if (!value.isString()) {
            throw new InvalidRequest();
        }
        return value.stringValue();
    }

    private static String optionalText(JsonNode body, String name) {
        return body.has(name) ? text(body, name) : null;
    }

    private static OffsetDateTime dateTime(String date) {
        if (date == null) {
            return null;
        }
        if (!DATE_TIME.matcher(date).matches()) {
            throw new InvalidRequest();
        }
        return OffsetDateTime.parse(date);
    }

    static final class InvalidRequest extends RuntimeException {
    }
}

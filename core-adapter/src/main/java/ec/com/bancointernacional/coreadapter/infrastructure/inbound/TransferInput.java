package ec.com.bancointernacional.coreadapter.infrastructure.inbound;

import ec.com.bancointernacional.coreadapter.domain.AccountNumber;
import ec.com.bancointernacional.coreadapter.domain.BankCode;
import ec.com.bancointernacional.coreadapter.domain.TransferInstruction;
import ec.com.bancointernacional.coreadapter.domain.TransferQuery;
import ec.com.bancointernacional.coreadapter.domain.UsdAmount;
import org.springframework.util.MultiValueMap;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.regex.Pattern;

final class TransferInput {
    private static final Pattern DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

    private TransferInput() {
    }

    static TransferInstruction instruction(JsonNode body) {
        if (!body.isObject() || !UsdAmount.CURRENCY.equals(text(body, "currency"))) {
            throw new InvalidRequest();
        }
        try {
            var source = new AccountNumber(text(body, "sourceAccount"));
            var destination = new AccountNumber(text(body, "destinationAccount"));
            Optional<BankCode> bank = body.has("destinationBankCode")
                    ? Optional.of(bankCode(text(body, "destinationBankCode"))) : Optional.empty();
            return new TransferInstruction(source, destination, bank, UsdAmount.fromText(text(body, "amount")));
        } catch (IllegalArgumentException invalid) {
            throw new InvalidRequest();
        }
    }

    static TransferQuery query(MultiValueMap<String, String> parameters) {
        return query(requiredParameter(parameters, "sourceAccount"), requiredParameter(parameters, "date"));
    }

    static TransferQuery query(String sourceAccount, String date) {
        if (!DATE.matcher(date).matches()) {
            throw new InvalidRequest();
        }
        try {
            return new TransferQuery(new AccountNumber(sourceAccount), LocalDate.parse(date));
        } catch (IllegalArgumentException | DateTimeParseException invalid) {
            throw new InvalidRequest();
        }
    }

    private static String requiredParameter(MultiValueMap<String, String> parameters, String name) {
        var values = parameters.get(name);
        if (values == null || values.size() != 1) {
            throw new InvalidRequest();
        }
        return values.getFirst();
    }

    private static String text(JsonNode body, String name) {
        JsonNode value = body.path(name);
        if (!value.isString()) {
            throw new InvalidRequest();
        }
        return value.stringValue();
    }

    private static BankCode bankCode(String value) {
        if (!value.codePoints().allMatch(TransferInput::isXmlCharacter)) {
            throw new InvalidRequest();
        }
        return new BankCode(value);
    }

    private static boolean isXmlCharacter(int point) {
        return point == '\t' || point == '\n' || point == '\r'
                || point >= 0x20 && point <= 0xD7FF
                || point >= 0xE000 && point <= 0xFFFD
                || point >= 0x10000 && point <= 0x10FFFF;
    }

    static final class InvalidRequest extends RuntimeException {
    }
}

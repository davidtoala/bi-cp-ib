package ec.com.bancointernacional.transferexecutor.adapters;

import java.util.UUID;

public final class ContractValues {
    public static final String CORRELATION_HEADER = "X-Correlation-Id";

    private ContractValues() {
    }

    public static UUID uuid(String value) {
        var uuid = UUID.fromString(value);
        if (!uuid.toString().equalsIgnoreCase(value)) {
            throw new IllegalArgumentException("Formato UUID inválido");
        }
        return uuid;
    }
}

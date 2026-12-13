package ec.com.bancointernacional.coreadapter.domain;

import java.util.Optional;

public record ExecutionEvidence(Code code, Optional<String> coreReference) {
    public enum Code {
        CONFIRMED("00"), GENERAL_ERROR("99");

        private final String value;

        Code(String value) {
            this.value = value;
        }

        public String value() {
            return value;
        }

        public static Code fromValue(String value) {
            for (Code code : values()) {
                if (code.value.equals(value)) {
                    return code;
                }
            }
            throw new IllegalArgumentException("Código de respuesta del core desconocido");
        }
    }
}

package ec.com.bancointernacional.coreadapter.domain;

import java.util.regex.Pattern;

public record BankCode(String value) {
    private static final Pattern NON_WHITESPACE = Pattern.compile("[^\\s\\p{Z}\\uFEFF]");

    public BankCode {
        if (value == null || !NON_WHITESPACE.matcher(value).find()) {
            throw new IllegalArgumentException("El código bancario debe contener texto");
        }
    }
}

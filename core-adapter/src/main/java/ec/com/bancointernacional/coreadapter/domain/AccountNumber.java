package ec.com.bancointernacional.coreadapter.domain;

import java.util.regex.Pattern;

public record AccountNumber(String value) {
    private static final Pattern DIGITS = Pattern.compile("[0-9]+");

    public AccountNumber {
        if (value == null || !DIGITS.matcher(value).matches()) {
            throw new IllegalArgumentException("La cuenta debe contener dígitos ASCII");
        }
    }
}

package ec.com.bancointernacional.transferexecutor.domain;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.regex.Pattern;

public record RetryAt(String value) {
    private static final Pattern DATE_TIME = Pattern.compile(
            "[0-9]{4}-[0-9]{2}-[0-9]{2}[Tt][0-9]{2}:[0-9]{2}:[0-9]{2}([.][0-9]{1,9})?([Zz]|[+-][0-9]{2}:[0-9]{2})");

    public RetryAt {
        parse(value);
    }

    public Instant instant() {
        return parse(value);
    }

    public static Instant parse(String value) {
        if (!DATE_TIME.matcher(value).matches()) {
            throw new IllegalArgumentException("Fecha sin formato ISO 8601 con desplazamiento");
        }
        return OffsetDateTime.parse(value).toInstant();
    }
}

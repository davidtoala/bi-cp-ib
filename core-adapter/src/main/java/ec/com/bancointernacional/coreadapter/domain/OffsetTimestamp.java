package ec.com.bancointernacional.coreadapter.domain;

import java.time.OffsetDateTime;
import java.util.regex.Pattern;

public record OffsetTimestamp(String text) {
    private static final Pattern DATE_TIME = Pattern.compile(
            "([0-9]{4}-[0-9]{2}-[0-9]{2}[Tt][0-9]{2}:[0-9]{2}:[0-9]{2})(?:\\.[0-9]+)?([Zz]|[+-][0-9]{2}:[0-9]{2})");

    public OffsetTimestamp {
        var parts = DATE_TIME.matcher(text);
        if (!parts.matches()) {
            throw new IllegalArgumentException("Se requiere una fecha y hora con desplazamiento");
        }
        // La fracción se valida como texto para conservar su precisión y el desplazamiento original.
        OffsetDateTime.parse(parts.group(1) + parts.group(2));
    }
}

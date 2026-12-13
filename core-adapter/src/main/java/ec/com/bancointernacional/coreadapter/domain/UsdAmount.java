package ec.com.bancointernacional.coreadapter.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.regex.Pattern;

public record UsdAmount(BigDecimal value) {
    public static final String CURRENCY = "USD";
    private static final int MAX_SCALE = 2;
    private static final Pattern DECIMAL_TEXT = Pattern.compile("[0-9]+(?:\\.[0-9]{1,2})?");

    public UsdAmount {
        if (value == null || value.signum() <= 0 || value.stripTrailingZeros().scale() > MAX_SCALE) {
            throw new IllegalArgumentException("Se requiere un importe positivo con hasta dos decimales");
        }
        value = value.setScale(Math.clamp(value.scale(), 0, MAX_SCALE), RoundingMode.UNNECESSARY);
    }

    public static UsdAmount fromText(String text) {
        if (text == null || !DECIMAL_TEXT.matcher(text).matches()) {
            throw new IllegalArgumentException("El importe debe ser un texto decimal");
        }
        return new UsdAmount(new BigDecimal(text));
    }

    public String toPlainString() {
        return value.toPlainString();
    }
}

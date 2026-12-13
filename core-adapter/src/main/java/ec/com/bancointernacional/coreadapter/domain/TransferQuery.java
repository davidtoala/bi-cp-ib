package ec.com.bancointernacional.coreadapter.domain;

import java.time.LocalDate;

public record TransferQuery(AccountNumber sourceAccount, LocalDate date) {
    public TransferQuery {
        if (date == null || date.getYear() < 1 || date.getYear() > 9999) {
            throw new IllegalArgumentException("Se requiere un día del calendario con año de cuatro dígitos");
        }
    }
}

package ec.com.bancointernacional.coremock;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

final class CoreLedger {
    static final String CURRENCY = "USD";
    private static final ZoneId GUAYAQUIL = ZoneId.of("America/Guayaquil");

    private final Clock clock;
    private final Map<AccountDay, List<Debit>> debits = new HashMap<>();
    private long lastReference;

    CoreLedger(Clock clock) {
        this.clock = clock.withZone(GUAYAQUIL);
    }

    synchronized String register(Transfer transfer) {
        OffsetDateTime executionTime = OffsetDateTime.now(clock);
        var key = new AccountDay(transfer.sourceAccount(), executionTime.toLocalDate());
        String reference = String.format(Locale.ROOT, "CORE-%06d", ++lastReference);
        debits.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new Debit(reference, transfer, executionTime));
        return reference;
    }

    synchronized List<Debit> find(String sourceAccount, LocalDate executionDay) {
        return List.copyOf(debits.getOrDefault(new AccountDay(sourceAccount, executionDay), List.of()));
    }

    record Transfer(String sourceAccount, String destinationAccount, Optional<String> bankCode, BigDecimal amount) {
    }

    record Debit(String reference, Transfer transfer, OffsetDateTime executionTime) {
    }

    private record AccountDay(String sourceAccount, LocalDate executionDay) {
    }
}

package ec.com.bancointernacional.coreconnector.domain;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Queue;

public final class B2bQuota {

    private final int limit;
    private final Clock clock;
    private final Queue<Instant> expirations = new PriorityQueue<>();

    public B2bQuota(int limit, Clock clock) {
        if (limit < 1 || limit > 50) {
            throw new IllegalArgumentException("connector.quota.requests-per-second debe estar entre 1 y 50");
        }
        this.limit = limit;
        this.clock = clock;
    }

    public synchronized Optional<OffsetDateTime> tryAcquire() {
        Instant now = clock.instant();
        while (!expirations.isEmpty() && !expirations.element().isAfter(now)) {
            expirations.remove();
        }
        if (expirations.size() == limit) {
            return Optional.of(OffsetDateTime.ofInstant(expirations.element(), clock.getZone()));
        }

        expirations.add(now.plusSeconds(1));
        return Optional.empty();
    }
}

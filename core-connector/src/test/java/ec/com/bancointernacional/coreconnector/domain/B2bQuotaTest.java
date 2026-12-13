package ec.com.bancointernacional.coreconnector.domain;

import ec.com.bancointernacional.coreconnector.application.CoreRequest;
import ec.com.bancointernacional.coreconnector.application.CoreResponse;
import ec.com.bancointernacional.coreconnector.application.ForwardSoapRequest;
import ec.com.bancointernacional.coreconnector.application.ForwardingResult;
import ec.com.bancointernacional.coreconnector.domain.ConnectorFault.Code;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static ec.com.bancointernacional.coreconnector.TestFixtures.GUAYAQUIL;
import static ec.com.bancointernacional.coreconnector.TestFixtures.clockAt;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

class B2bQuotaTest {

    @Test
    void liberaCupoAlVencerUnSegundo() {
        // Arrange
        Instant start = OffsetDateTime.parse("2026-12-13T10:15:00-05:00").toInstant();
        AdjustableClock clock = new AdjustableClock(start);
        B2bQuota quota = new B2bQuota(1, clock);
        Optional<OffsetDateTime> initial = quota.tryAcquire();

        // Act
        clock.now.set(start.plusMillis(999));
        Optional<OffsetDateTime> rejected = quota.tryAcquire();
        clock.now.set(start.plusSeconds(1));
        Optional<OffsetDateTime> admitted = quota.tryAcquire();

        // Assert
        assertThat(initial).isEmpty();
        assertThat(rejected).contains(OffsetDateTime.parse("2026-12-13T10:15:01-05:00"));
        assertThat(admitted).isEmpty();
    }

    @Test
    void respetaCupoB2bConSolicitudesConcurrentes() throws Exception {
        // Arrange
        Clock clock = clockAt("2026-12-13T10:15:00-05:00");
        B2bQuota quota = new B2bQuota(2, clock);
        AtomicInteger dispatches = new AtomicInteger();
        ForwardSoapRequest forward = new ForwardSoapRequest(new NightWindow(clock), quota, request -> {
            dispatches.incrementAndGet();
            return new CoreResponse(200, new byte[0], "text/xml");
        });
        CoreRequest transfer = new CoreRequest(CoreOperation.TRANSFER, "/soap/WS_Transferencia",
                new byte[0], "text/xml", "transfer", "transfer");
        CoreRequest query = new CoreRequest(CoreOperation.QUERY, "/soap/WS_ConsultaTransferencia",
                new byte[0], "text/xml", "query", "query");
        CyclicBarrier simultaneous = new CyclicBarrier(4);

        // Act
        List<ForwardingResult> results;
        try (ExecutorService workers = Executors.newFixedThreadPool(4)) {
            Future<ForwardingResult> firstTransfer = submit(workers, simultaneous, forward, transfer);
            Future<ForwardingResult> firstQuery = submit(workers, simultaneous, forward, query);
            Future<ForwardingResult> secondTransfer = submit(workers, simultaneous, forward, transfer);
            Future<ForwardingResult> secondQuery = submit(workers, simultaneous, forward, query);

            results = List.of(firstTransfer.get(2, SECONDS), firstQuery.get(2, SECONDS),
                    secondTransfer.get(2, SECONDS), secondQuery.get(2, SECONDS));
        }

        // Assert
        assertThat(results.stream().filter(CoreResponse.class::isInstance)).hasSize(2);
        assertThat(results.stream()
                .filter(ForwardingResult.Fault.class::isInstance)
                .map(ForwardingResult.Fault.class::cast)
                .map(fault -> fault.value().code()))
                .containsExactly(Code.CORE_TPS_QUOTA_EXCEEDED, Code.CORE_TPS_QUOTA_EXCEEDED);
        assertThat(dispatches.get()).isEqualTo(2);
    }

    private static Future<ForwardingResult> submit(ExecutorService workers, CyclicBarrier simultaneous,
                                                    ForwardSoapRequest forward, CoreRequest request) {
        return workers.submit(() -> {
            simultaneous.await(2, SECONDS);
            return forward.execute(request);
        });
    }

    private static final class AdjustableClock extends Clock {

        private final AtomicReference<Instant> now;
        private final ZoneId zone;

        private AdjustableClock(Instant now) {
            this(new AtomicReference<>(now), GUAYAQUIL);
        }

        private AdjustableClock(AtomicReference<Instant> now, ZoneId zone) {
            this.now = now;
            this.zone = zone;
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new AdjustableClock(now, zone);
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }
}

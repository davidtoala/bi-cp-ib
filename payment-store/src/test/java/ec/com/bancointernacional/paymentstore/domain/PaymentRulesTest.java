package ec.com.bancointernacional.paymentstore.domain;

import ec.com.bancointernacional.paymentstore.domain.AttemptResult.Outcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentRulesTest {
    private static final OffsetDateTime OPENING = OffsetDateTime.parse("2026-12-14T01:30:00-05:00");

    @Test
    void comparaDatosDeAltaPorValorDecimal() {
        // Arrange
        var first = new TransferData("00001234", "00102030", "002", new BigDecimal("125.5"), "USD");
        var second = new TransferData("00001234", "00102030", "002", new BigDecimal("125.50"), "USD");

        // Act
        boolean equivalent = first.equivalentTo(second);

        // Assert
        assertThat(equivalent).isTrue();
        assertThat(first.sourceAccount()).isEqualTo("00001234");
        assertThat(first.destinationAccount()).isEqualTo("00102030");
        assertThat(first.destinationBankCode()).isEqualTo("002");
    }

    @Test
    void admiteDiferidaEnRetryAt() {
        // Arrange
        var clock = Clock.fixed(OPENING.toInstant(), ZoneOffset.UTC);
        var status = PaymentStatus.DEFERRED;

        // Act
        boolean eligible = status.reservableAt(OPENING, OffsetDateTime.now(clock));

        // Assert
        assertThat(eligible).isTrue();
    }

    @Test
    void rechazaDiferidaAntesDeRetryAt() {
        // Arrange
        var clock = Clock.fixed(OPENING.toInstant().minusNanos(1), ZoneOffset.UTC);
        var deferred = new AttemptResult(Outcome.NOT_SENT, "CORE_NIGHT_WINDOW", null, null, OPENING);

        // Act
        boolean eligible = deferred.resultingStatus().reservableAt(deferred.retryAt(), OffsetDateTime.now(clock));

        // Assert
        assertThat(eligible).isFalse();
        assertThat(deferred.resultingStatus()).isEqualTo(PaymentStatus.DEFERRED);
        assertThat(deferred.retryAt()).isEqualTo(OPENING);
    }

    @Test
    void confirmaEjecucion() {
        // Arrange
        var confirmed = new AttemptResult(Outcome.EXECUTION_CONFIRMED, null, "00", "CORE-000001", null);

        // Act
        var status = confirmed.resultingStatus();

        // Assert
        assertThat(status).isEqualTo(PaymentStatus.EXECUTED);
        assertThat(confirmed.coreReference()).isEqualTo("CORE-000001");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CORE_NIGHT_WINDOW", "CORE_TPS_QUOTA_EXCEEDED"})
    void difiereRechazoTemporal(String reasonCode) {
        // Arrange
        var deferred = new AttemptResult(Outcome.NOT_SENT, reasonCode, null, null, OPENING);

        // Act
        var status = deferred.resultingStatus();

        // Assert
        assertThat(status).isEqualTo(PaymentStatus.DEFERRED);
        assertThat(deferred.retryAt()).isEqualTo(OPENING);
    }

    @Test
    void registraFalloPorOperacionInvalida() {
        // Arrange
        var rejected = new AttemptResult(Outcome.NOT_SENT, "INVALID_SOAP_OPERATION", null, null, null);

        // Act
        var status = rejected.resultingStatus();

        // Assert
        assertThat(status).isEqualTo(PaymentStatus.FAILED);
        assertThat(rejected.retryAt()).isNull();
    }

    @ParameterizedTest
    @CsvSource({"CORE_RESPONSE_TIMEOUT,", "CORE_GENERAL_ERROR, 99"})
    void clasificaResultadoIncierto(String reasonCode, String coreCode) {
        // Arrange
        var uncertain = new AttemptResult(Outcome.UNKNOWN, reasonCode, coreCode, null, null);

        // Act
        var status = uncertain.resultingStatus();

        // Assert
        assertThat(status).isEqualTo(PaymentStatus.PENDING_RECONCILIATION);
        assertThat(uncertain.reasonCode()).isEqualTo(reasonCode);
        assertThat(uncertain.coreCode()).isEqualTo(coreCode);
    }

    @Test
    void comparaRetryAtPorInstante() {
        // Arrange
        var persisted = new AttemptResult(Outcome.NOT_SENT, "CORE_NIGHT_WINDOW", null, null, OPENING);
        var repeated = new AttemptResult(Outcome.NOT_SENT, "CORE_NIGHT_WINDOW", null, null,
                OPENING.withOffsetSameInstant(ZoneOffset.UTC));

        // Act
        boolean equivalent = persisted.equivalentTo(repeated);

        // Assert
        assertThat(equivalent).isTrue();
    }
}

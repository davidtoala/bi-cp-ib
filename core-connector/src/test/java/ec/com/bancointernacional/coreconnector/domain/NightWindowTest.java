package ec.com.bancointernacional.coreconnector.domain;

import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.Optional;

import static ec.com.bancointernacional.coreconnector.TestFixtures.clockAt;
import static org.assertj.core.api.Assertions.assertThat;

class NightWindowTest {

    @Test
    void bloqueaTransferenciaDesdeLas2300() {
        // Arrange
        NightWindow window = new NightWindow(clockAt("2026-12-12T23:00:00-05:00"));

        // Act
        Optional<OffsetDateTime> opening = window.nextOpening(CoreOperation.TRANSFER);

        // Assert
        assertThat(opening).contains(OffsetDateTime.parse("2026-12-13T01:30:00-05:00"));
    }

    @Test
    void calculaReaperturaDelMismoDiaTrasMedianoche() {
        // Arrange
        NightWindow window = new NightWindow(clockAt("2026-12-13T00:45:00-05:00"));

        // Act
        Optional<OffsetDateTime> opening = window.nextOpening(CoreOperation.TRANSFER);

        // Assert
        assertThat(opening).contains(OffsetDateTime.parse("2026-12-13T01:30:00-05:00"));
    }

    @Test
    void admiteTransferenciaALas0130() {
        // Arrange
        NightWindow window = new NightWindow(clockAt("2026-12-13T01:30:00-05:00"));

        // Act
        Optional<OffsetDateTime> opening = window.nextOpening(CoreOperation.TRANSFER);

        // Assert
        assertThat(opening).isEmpty();
    }
}

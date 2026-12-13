package ec.com.bancointernacional.coreconnector.application;

import ec.com.bancointernacional.coreconnector.domain.B2bQuota;
import ec.com.bancointernacional.coreconnector.domain.ConnectorFault;
import ec.com.bancointernacional.coreconnector.domain.ConnectorFault.DispatchStatus;
import ec.com.bancointernacional.coreconnector.domain.CoreOperation;
import ec.com.bancointernacional.coreconnector.domain.NightWindow;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static ec.com.bancointernacional.coreconnector.TestFixtures.clockAt;
import static ec.com.bancointernacional.coreconnector.domain.ConnectorFault.Code.CORE_TRANSPORT_ERROR;
import static org.assertj.core.api.Assertions.assertThat;

class ForwardSoapRequestTest {

    @Test
    void conservaUnknownAnteUnFalloDeTransporteSinCerteza() {
        // Arrange
        Clock clock = clockAt("2026-12-13T10:15:00-05:00");
        B2bQuota quota = new B2bQuota(1, clock);
        CoreRequest transfer = new CoreRequest(CoreOperation.TRANSFER, "/soap/WS_Transferencia",
                new byte[0], "text/xml", "transfer", "demo-t06");
        List<CoreRequest> dispatches = new ArrayList<>();
        ForwardSoapRequest forward = new ForwardSoapRequest(new NightWindow(clock), quota, request -> {
            dispatches.add(request);
            throw new IOException("Fallo de E/S simulado");
        });

        // Act
        ForwardingResult result = forward.execute(transfer);
        Optional<OffsetDateTime> nextAdmission = quota.tryAcquire();

        // Assert
        assertThat(result).isInstanceOfSatisfying(ForwardingResult.Fault.class, rejected -> {
            ConnectorFault fault = rejected.value();
            assertThat(fault.code()).isEqualTo(CORE_TRANSPORT_ERROR);
            assertThat(fault.dispatchStatus()).isEqualTo(DispatchStatus.UNKNOWN);
            assertThat(fault.retryAt()).isEmpty();
        });
        assertThat(dispatches).containsExactly(transfer);
        assertThat(nextAdmission).contains(OffsetDateTime.parse("2026-12-13T10:15:01-05:00"));
    }
}

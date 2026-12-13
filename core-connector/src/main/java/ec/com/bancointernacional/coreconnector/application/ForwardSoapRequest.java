package ec.com.bancointernacional.coreconnector.application;

import ec.com.bancointernacional.coreconnector.domain.B2bQuota;
import ec.com.bancointernacional.coreconnector.domain.ConnectorFault;
import ec.com.bancointernacional.coreconnector.domain.ConnectorFault.Code;
import ec.com.bancointernacional.coreconnector.domain.NightWindow;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.Optional;

public final class ForwardSoapRequest {

    private final NightWindow nightWindow;
    private final B2bQuota quota;
    private final CoreTransport transport;

    public ForwardSoapRequest(NightWindow nightWindow, B2bQuota quota, CoreTransport transport) {
        this.nightWindow = nightWindow;
        this.quota = quota;
        this.transport = transport;
    }

    public ForwardingResult execute(CoreRequest request) {
        Optional<OffsetDateTime> opening = nightWindow.nextOpening(request.operation());
        if (opening.isPresent()) {
            return new ForwardingResult.Fault(new ConnectorFault(Code.CORE_NIGHT_WINDOW, opening));
        }

        Optional<OffsetDateTime> nextAdmission = quota.tryAcquire();
        if (nextAdmission.isPresent()) {
            return new ForwardingResult.Fault(new ConnectorFault(Code.CORE_TPS_QUOTA_EXCEEDED, nextAdmission));
        }

        try {
            return transport.send(request);
        } catch (CoreTransport.ResponseTimeout timeout) {
            return new ForwardingResult.Fault(ConnectorFault.withoutRetryAt(Code.CORE_RESPONSE_TIMEOUT));
        } catch (IOException failure) {
            return new ForwardingResult.Fault(ConnectorFault.withoutRetryAt(Code.CORE_TRANSPORT_ERROR));
        }
    }
}

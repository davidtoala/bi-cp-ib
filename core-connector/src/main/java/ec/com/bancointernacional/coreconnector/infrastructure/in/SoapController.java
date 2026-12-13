package ec.com.bancointernacional.coreconnector.infrastructure.in;

import ec.com.bancointernacional.coreconnector.application.CoreRequest;
import ec.com.bancointernacional.coreconnector.application.CoreResponse;
import ec.com.bancointernacional.coreconnector.application.ForwardSoapRequest;
import ec.com.bancointernacional.coreconnector.application.ForwardingResult;
import ec.com.bancointernacional.coreconnector.domain.ConnectorFault;
import ec.com.bancointernacional.coreconnector.infrastructure.in.SoapIngressFilter.SoapHttpRequest;
import ec.com.bancointernacional.coreconnector.infrastructure.soap.SoapContract;
import ec.com.bancointernacional.coreconnector.infrastructure.soap.SoapXml;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.xml.sax.SAXException;

import java.io.IOException;
import java.util.Optional;

import static ec.com.bancointernacional.coreconnector.infrastructure.soap.SoapContract.SOAP_ACTION;
import static ec.com.bancointernacional.coreconnector.infrastructure.soap.SoapContract.SOAP_CONTENT_TYPE;
import static jakarta.servlet.http.HttpServletResponse.SC_BAD_REQUEST;
import static jakarta.servlet.http.HttpServletResponse.SC_INTERNAL_SERVER_ERROR;

@RestController
public final class SoapController {

    private final ForwardSoapRequest forward;

    public SoapController(ForwardSoapRequest forward) {
        this.forward = forward;
    }

    @PostMapping("/soap/{operation}")
    public void exchange(HttpServletRequest request, HttpServletResponse response) throws IOException {
        SoapHttpRequest incoming = SoapIngressFilter.validatedRequest(request);
        SoapContract contract = incoming.contract();
        String soapAction = SoapRequestHeaders.singleValue(request, SOAP_ACTION);
        byte[] body;
        Optional<ConnectorFault> identityFault;
        try {
            body = request.getInputStream().readAllBytes();
            identityFault = SoapXml.validate(contract, soapAction, body);
        } catch (SAXException | IOException invalidXml) {
            response.setStatus(SC_BAD_REQUEST);
            return;
        }
        if (identityFault.isPresent()) {
            writeFault(request, response, identityFault.orElseThrow());
            return;
        }

        CoreRequest outbound = new CoreRequest(contract.operation(), contract.path(), body, incoming.contentType(),
                soapAction, incoming.correlationId());
        switch (forward.execute(outbound)) {
            case CoreResponse core -> {
                SoapIngressFilter.recordCoreResponse(request);
                write(response, core.status(), core.contentType(), core.body());
            }
            case ForwardingResult.Fault(ConnectorFault fault) -> writeFault(request, response, fault);
        }
    }

    private static void writeFault(HttpServletRequest request, HttpServletResponse response, ConnectorFault fault)
            throws IOException {
        SoapIngressFilter.recordFault(request, fault);
        write(response, SC_INTERNAL_SERVER_ERROR, SOAP_CONTENT_TYPE, SoapFaultXml.render(fault));
    }

    private static void write(HttpServletResponse response, int status, String contentType, byte[] body)
            throws IOException {
        response.setStatus(status);
        if (contentType != null) {
            response.setHeader(HttpHeaders.CONTENT_TYPE, contentType);
        }
        response.getOutputStream().write(body);
    }
}

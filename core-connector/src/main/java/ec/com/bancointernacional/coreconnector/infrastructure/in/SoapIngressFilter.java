package ec.com.bancointernacional.coreconnector.infrastructure.in;

import ec.com.bancointernacional.coreconnector.domain.ConnectorFault;
import ec.com.bancointernacional.coreconnector.domain.ConnectorFault.DispatchStatus;
import ec.com.bancointernacional.coreconnector.infrastructure.soap.SoapContract;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static ec.com.bancointernacional.coreconnector.infrastructure.soap.SoapContract.CORRELATION_ID;
import static jakarta.servlet.http.HttpServletResponse.SC_METHOD_NOT_ALLOWED;
import static jakarta.servlet.http.HttpServletResponse.SC_NOT_FOUND;
import static jakarta.servlet.http.HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class SoapIngressFilter extends OncePerRequestFilter {

    private static final Logger LOG = LoggerFactory.getLogger(SoapIngressFilter.class);
    private static final Pattern VALID_ID = Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    private static final String VALIDATED_REQUEST = SoapIngressFilter.class.getName() + ".validatedRequest";
    private static final String OUTCOME = SoapIngressFilter.class.getName() + ".outcome";
    private static final String POST = "POST";
    private static final Outcome HTTP_REJECTED = new Outcome("RECHAZO_HTTP", DispatchStatus.NOT_SENT);
    private static final Outcome CORE_RESPONSE = new Outcome("RESPUESTA_CORE", null);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long started = System.nanoTime();
        String correlationId = resolveCorrelationId(request);
        response.setHeader(CORRELATION_ID, correlationId);
        String path = request.getRequestURI().substring(request.getContextPath().length());
        SoapContract contract = SoapContract.forPath(path);

        try (MDC.MDCCloseable ignored = MDC.putCloseable("correlationId", correlationId)) {
            try {
                if (contract == null) {
                    response.setStatus(SC_NOT_FOUND);
                    return;
                }
                if (!POST.equals(request.getMethod())) {
                    response.setStatus(SC_METHOD_NOT_ALLOWED);
                    response.setHeader(HttpHeaders.ALLOW, POST);
                    return;
                }
                String contentType = SoapRequestHeaders.singleValue(request, HttpHeaders.CONTENT_TYPE);
                if (!SoapRequestHeaders.isSoapContentType(contentType)) {
                    response.setStatus(SC_UNSUPPORTED_MEDIA_TYPE);
                    return;
                }

                request.setAttribute(VALIDATED_REQUEST, new SoapHttpRequest(contract, contentType, correlationId));
                chain.doFilter(request, response);
            } finally {
                logOutcome(request, response, contract, started);
                request.removeAttribute(VALIDATED_REQUEST);
                request.removeAttribute(OUTCOME);
            }
        }
    }

    static SoapHttpRequest validatedRequest(HttpServletRequest request) {
        return (SoapHttpRequest) request.getAttribute(VALIDATED_REQUEST);
    }

    static void recordFault(HttpServletRequest request, ConnectorFault fault) {
        request.setAttribute(OUTCOME, new Outcome(fault.code().name(), fault.dispatchStatus()));
    }

    static void recordCoreResponse(HttpServletRequest request) {
        request.setAttribute(OUTCOME, CORE_RESPONSE);
    }

    private static String resolveCorrelationId(HttpServletRequest request) {
        String incoming = SoapRequestHeaders.singleValue(request, CORRELATION_ID);
        return incoming != null && VALID_ID.matcher(incoming).matches() ? incoming : UUID.randomUUID().toString();
    }

    private static void logOutcome(HttpServletRequest request, HttpServletResponse response, SoapContract contract,
                                   long started) {
        Outcome outcome = (Outcome) request.getAttribute(OUTCOME);
        if (outcome == null) {
            outcome = HTTP_REJECTED;
        }
        String operation = contract == null ? "-" : contract.requestElement().getLocalPart();
        long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        LOG.info("operacion={} duracionMs={} estadoHttp={} resultado={} despacho={}",
                operation, durationMs, response.getStatus(), outcome.result(), outcome.dispatchStatus());
    }

    record SoapHttpRequest(SoapContract contract, String contentType, String correlationId) {
    }

    private record Outcome(String result, DispatchStatus dispatchStatus) {
    }
}

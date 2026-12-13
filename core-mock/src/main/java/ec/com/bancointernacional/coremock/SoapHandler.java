package ec.com.bancointernacional.coremock;

import org.mockserver.integration.ClientAndServer;
import org.mockserver.model.HttpRequest;
import org.mockserver.model.HttpResponse;
import org.mockserver.model.MediaType;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

final class SoapHandler {
    private static final String CORRELATION_ID = "X-Correlation-Id";
    private static final Pattern LOG_CONTROL_CHARACTERS = Pattern.compile("[\\p{Cc}\\p{Zl}\\p{Zp}]");

    private final SoapContract contract;
    private final Operation operation;
    private final AtomicLong requests = new AtomicLong();

    SoapHandler(SoapContract contract, Operation operation) {
        this.contract = contract;
        this.operation = operation;
    }

    void register(ClientAndServer server) {
        server.when(HttpRequest.request().withPath(contract.path())).respond(this::handle);
    }

    private HttpResponse handle(HttpRequest request) {
        boolean post = "POST".equals(request.getMethod().getValue());
        long count = post ? requests.incrementAndGet() : requests.get();
        Result result = post ? handlePost(request) : new Result(
                soapResponse(405, SoapXml.fault("Client", "El método admitido es POST.")).withHeader("Allow", "POST"),
                "METODO_INVALIDO");

        List<String> correlationIds = request.getHeader(CORRELATION_ID);
        String loggedId = "-";
        if (!correlationIds.isEmpty()) {
            String correlationId = correlationIds.getFirst();
            result.response().withHeader(CORRELATION_ID, correlationId);
            loggedId = LOG_CONTROL_CHARACTERS.matcher(correlationId).replaceAll("_");
        }
        System.out.printf(Locale.ROOT, "operacion=%s contador=%d resultado=%s correlacion=%s%n",
                contract.operation().getLocalPart(), count, result.outcome(), loggedId);
        return result.response();
    }

    private Result handlePost(HttpRequest request) {
        if (!isSoapContentType(singleHeader(request, "Content-Type"))) {
            return new Result(soapResponse(415, SoapXml.fault("Client", "Se requiere text/xml en UTF-8.")),
                    "TIPO_INVALIDO");
        }
        if (!contract.matchesAction(singleHeader(request, "SOAPAction"))) {
            return new Result(soapResponse(500, SoapXml.fault("Client", "SOAPAction incompatible con la ruta.")),
                    "ACCION_INVALIDA");
        }

        try {
            Element payload = SoapXml.payload(request.getBodyAsRawBytes());
            contract.validate(payload);
            return operation.respond(payload);
        } catch (SAXException | IOException invalid) {
            return new Result(soapResponse(500, SoapXml.fault("Client", "Solicitud SOAP inválida.")),
                    "SOAP_INVALIDO");
        } catch (RuntimeException failure) {
            return new Result(soapResponse(500, SoapXml.fault("Server", "Error técnico del simulador.")),
                    "ERROR_INTERNO");
        }
    }

    private static String singleHeader(HttpRequest request, String name) {
        List<String> values = request.getHeader(name);
        return values.size() == 1 ? values.getFirst() : "";
    }

    private static boolean isSoapContentType(String header) {
        if (header.isBlank()) {
            return false;
        }
        try {
            MediaType type = MediaType.parse(header);
            return "text".equalsIgnoreCase(type.getType()) && "xml".equalsIgnoreCase(type.getSubtype())
                    && (!type.getParameters().containsKey("charset") || StandardCharsets.UTF_8.equals(type.getCharset()));
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    static HttpResponse soapResponse(int status, String xml) {
        return HttpResponse.response().withStatusCode(status).withHeader("Content-Type", "text/xml; charset=UTF-8")
                .withBody(xml.getBytes(StandardCharsets.UTF_8));
    }

    @FunctionalInterface
    interface Operation {
        Result respond(Element payload) throws SAXException;
    }

    record Result(HttpResponse response, String outcome) {
    }
}

package ec.com.bancointernacional.transferexecutor.adapters.out.http;

import org.springframework.http.MediaType;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.Set;

public final class ContractJson {
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private ContractJson() {
    }

    static byte[] encode(Object value) {
        return MAPPER.writeValueAsBytes(value);
    }

    public static JsonNode payload(RestExchange.Response response, MediaType expectedType, String correlationId) {
        require(correlationId.equals(response.correlationId()) && response.contentType() != null);
        var contentType = MediaType.parseMediaType(response.contentType());
        require(expectedType.equalsTypeAndSubtype(contentType));
        try {
            var body = MAPPER.readTree(response.body());
            require(body.isObject());
            return body;
        } catch (JacksonException invalidJson) {
            throw new IllegalArgumentException("JSON de respuesta inválido");
        }
    }

    public static JsonNode problem(RestExchange.Response response, String correlationId) {
        var body = payload(response, MediaType.APPLICATION_PROBLEM_JSON, correlationId);
        require(body.path("status").isIntegralNumber() && body.path("status").canConvertToInt()
                && body.path("status").intValue() == response.status());
        require(correlationId.equals(text(body, "correlationId")) && URI.create(text(body, "type")).isAbsolute());
        require(!text(body, "title").isEmpty() && !text(body, "detail").isEmpty());
        if (body.has("instance")) {
            URI.create(text(body, "instance"));
        }
        return body;
    }

    public static String text(JsonNode body, String field) {
        var value = body.path(field);
        require(value.isString());
        return value.stringValue();
    }

    public static String optionalText(JsonNode body, String field) {
        return body.has(field) ? text(body, field) : null;
    }

    public static void onlyFields(JsonNode body, Set<String> fields) {
        require(body.isObject() && fields.containsAll(body.propertyNames()));
    }

    public static void require(boolean condition) {
        if (!condition) {
            throw new IllegalArgumentException("Respuesta fuera de contrato");
        }
    }
}

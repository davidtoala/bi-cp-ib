package ec.com.bancointernacional.coreconnector.infrastructure.in;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;

import java.nio.charset.StandardCharsets;
import java.util.Enumeration;

final class SoapRequestHeaders {

    private SoapRequestHeaders() {
    }

    static String singleValue(HttpServletRequest request, String name) {
        Enumeration<String> values = request.getHeaders(name);
        if (!values.hasMoreElements()) {
            return null;
        }
        String value = values.nextElement();
        return values.hasMoreElements() ? null : value;
    }

    static boolean isSoapContentType(String header) {
        if (header == null) {
            return false;
        }

        try {
            MediaType type = MediaType.parseMediaType(header);
            return "text".equalsIgnoreCase(type.getType())
                    && "xml".equalsIgnoreCase(type.getSubtype())
                    && (type.getCharset() == null || StandardCharsets.UTF_8.equals(type.getCharset()));
        } catch (IllegalArgumentException invalidMediaType) {
            return false;
        }
    }
}

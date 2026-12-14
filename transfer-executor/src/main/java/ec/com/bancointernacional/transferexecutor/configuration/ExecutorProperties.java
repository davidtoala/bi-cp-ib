package ec.com.bancointernacional.transferexecutor.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;

@ConfigurationProperties("executor")
record ExecutorProperties(Endpoint paymentStore, Endpoint coreAdapter) {
    record Endpoint(URI baseUrl, Duration connectTimeout, Duration responseTimeout) {
        Endpoint {
            if (!("http".equalsIgnoreCase(baseUrl.getScheme()) || "https".equalsIgnoreCase(baseUrl.getScheme()))
                    || baseUrl.getHost() == null || baseUrl.getUserInfo() != null || baseUrl.getQuery() != null
                    || baseUrl.getFragment() != null || !(baseUrl.getPath().isEmpty() || "/".equals(baseUrl.getPath()))) {
                throw new IllegalArgumentException("La URL base debe ser un origen HTTP o HTTPS");
            }
            if (connectTimeout.isNegative() || connectTimeout.isZero() || responseTimeout.isNegative() || responseTimeout.isZero()) {
                throw new IllegalArgumentException("Los tiempos de conexión y respuesta deben ser positivos");
            }
        }
    }
}

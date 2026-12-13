package ec.com.bancointernacional.coreadapter.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;

@ConfigurationProperties("adapter.connector")
public record ConnectorProperties(URI baseUrl, Duration connectTimeout, Duration responseTimeout) {
    public ConnectorProperties {
        if (baseUrl == null || !"http".equalsIgnoreCase(baseUrl.getScheme()) || baseUrl.getHost() == null
                || baseUrl.getUserInfo() != null || baseUrl.getQuery() != null || baseUrl.getFragment() != null
                || baseUrl.getPort() == 0 || baseUrl.getPort() > 65535
                || !(baseUrl.getPath().isEmpty() || baseUrl.getPath().equals("/"))) {
            throw new IllegalArgumentException("adapter.connector.base-url debe ser un origen HTTP");
        }
        if (connectTimeout == null || !connectTimeout.isPositive()) {
            throw new IllegalArgumentException("adapter.connector.connect-timeout debe ser positivo");
        }
        if (responseTimeout == null || !responseTimeout.isPositive()) {
            throw new IllegalArgumentException("adapter.connector.response-timeout debe ser positivo");
        }
    }
}

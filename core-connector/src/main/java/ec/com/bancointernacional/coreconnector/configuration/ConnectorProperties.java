package ec.com.bancointernacional.coreconnector.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

@ConfigurationProperties("connector")
public record ConnectorProperties(
        @DefaultValue Core core,
        @DefaultValue Quota quota,
        @DefaultValue Window window,
        @DefaultValue Demo demo
) {

    public record Core(
            @DefaultValue("http://127.0.0.1:1080") URI baseUrl,
            @DefaultValue("1s") Duration connectTimeout,
            @DefaultValue("500ms") Duration poolAcquireTimeout,
            @DefaultValue("8s") Duration responseTimeout,
            @DefaultValue Pool transfer,
            @DefaultValue Pool query
    ) {
        public Core {
            if (!"http".equalsIgnoreCase(baseUrl.getScheme()) || baseUrl.getHost() == null
                    || baseUrl.getRawUserInfo() != null || baseUrl.getRawQuery() != null
                    || baseUrl.getRawFragment() != null
                    || (!baseUrl.getRawPath().isEmpty() && !"/".equals(baseUrl.getRawPath()))
                    || baseUrl.getPort() == 0 || baseUrl.getPort() > 65535) {
                throw new IllegalArgumentException("connector.core.base-url debe ser un origen HTTP válido");
            }
            requirePositive(connectTimeout, "connect-timeout");
            requirePositive(poolAcquireTimeout, "pool-acquire-timeout");
            requirePositive(responseTimeout, "response-timeout");
        }

        private static void requirePositive(Duration duration, String property) {
            if (!duration.isPositive()) {
                throw new IllegalArgumentException("connector.core." + property + " debe ser una duración positiva");
            }
        }
    }

    public record Pool(@DefaultValue("4") int maxConnections) {
        public Pool {
            if (maxConnections < 1) {
                throw new IllegalArgumentException("max-connections debe ser positivo");
            }
        }
    }

    public record Quota(@DefaultValue("10") int requestsPerSecond) {
    }

    public record Window(@DefaultValue("America/Guayaquil") ZoneId zone) {
    }

    public record Demo(Instant fixedInstant) {
    }
}

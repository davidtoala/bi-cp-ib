package ec.com.bancointernacional.coreconnector.configuration;

import ec.com.bancointernacional.coreconnector.application.CoreTransport;
import ec.com.bancointernacional.coreconnector.application.ForwardSoapRequest;
import ec.com.bancointernacional.coreconnector.configuration.ConnectorProperties.Core;
import ec.com.bancointernacional.coreconnector.domain.B2bQuota;
import ec.com.bancointernacional.coreconnector.domain.NightWindow;
import ec.com.bancointernacional.coreconnector.infrastructure.out.HttpCoreTransport;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ConnectorProperties.class)
public class ConnectorConfiguration {

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> soapHttpMethods() {
        // Delega el rechazo de TRACE al filtro de entrada para aplicar el contrato HTTP.
        return factory -> factory.addConnectorCustomizers(connector -> connector.setAllowTrace(true));
    }

    @Bean
    Clock connectorClock(ConnectorProperties properties, Environment environment) {
        ZoneId zone = properties.window().zone();
        Instant fixedInstant = properties.demo().fixedInstant();
        if (fixedInstant != null && environment.matchesProfiles("local")) {
            return Clock.fixed(fixedInstant, zone);
        }
        return Clock.system(zone);
    }

    @Bean
    ForwardSoapRequest forwardSoapRequest(ConnectorProperties properties, Clock clock, CoreTransport transport) {
        return new ForwardSoapRequest(new NightWindow(clock),
                new B2bQuota(properties.quota().requestsPerSecond(), clock), transport);
    }

    @Bean(destroyMethod = "close")
    CloseableHttpClient transferClient(ConnectorProperties properties) {
        Core core = properties.core();
        return HttpCoreTransport.createClient(core.transfer().maxConnections(), core.connectTimeout(),
                core.poolAcquireTimeout(), core.responseTimeout());
    }

    @Bean(destroyMethod = "close")
    CloseableHttpClient queryClient(ConnectorProperties properties) {
        Core core = properties.core();
        return HttpCoreTransport.createClient(core.query().maxConnections(), core.connectTimeout(),
                core.poolAcquireTimeout(), core.responseTimeout());
    }

    @Bean
    CoreTransport coreTransport(ConnectorProperties properties,
                                @Qualifier("transferClient") CloseableHttpClient transferClient,
                                @Qualifier("queryClient") CloseableHttpClient queryClient) {
        return new HttpCoreTransport(properties.core().baseUrl(), transferClient, queryClient);
    }
}

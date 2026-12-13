package ec.com.bancointernacional.coreadapter.configuration;

import ec.com.bancointernacional.coreadapter.application.CoreConnector;
import ec.com.bancointernacional.coreadapter.application.ExecuteTransfer;
import ec.com.bancointernacional.coreadapter.application.QueryTransfers;
import ec.com.bancointernacional.coreadapter.infrastructure.inbound.CorrelationFilter;
import ec.com.bancointernacional.coreadapter.infrastructure.outbound.ConnectorTransport;
import ec.com.bancointernacional.coreadapter.infrastructure.outbound.HttpConnectorTransport;
import ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapCoreConnector;
import ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapOperation;
import ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapRequestMapper;
import ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapResponseMapper;
import ec.com.bancointernacional.coreadapter.infrastructure.outbound.SoapSchemas;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.xml.sax.SAXException;

import java.io.IOException;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ConnectorProperties.class)
public class AdapterConfiguration {
    @Bean
    CorrelationFilter correlationFilter() {
        return new CorrelationFilter();
    }

    @Bean(destroyMethod = "close")
    CloseableHttpClient connectorClient(ConnectorProperties properties) {
        return HttpConnectorTransport.createClient(properties.connectTimeout(), properties.responseTimeout());
    }

    @Bean
    ConnectorTransport connectorTransport(ConnectorProperties properties, CloseableHttpClient connectorClient) {
        return new HttpConnectorTransport(properties.baseUrl(), connectorClient);
    }

    @Bean
    SoapSchemas soapSchemas() throws IOException, SAXException {
        var transfer = new ClassPathResource("soap-contracts/" + SoapOperation.TRANSFER.wsdlFile());
        var query = new ClassPathResource("soap-contracts/" + SoapOperation.QUERY.wsdlFile());
        try (var transferWsdl = transfer.getInputStream(); var queryWsdl = query.getInputStream()) {
            return new SoapSchemas(transferWsdl, queryWsdl);
        }
    }

    @Bean
    CoreConnector coreConnector(ConnectorTransport transport, SoapSchemas schemas) {
        return new SoapCoreConnector(transport, new SoapRequestMapper(), new SoapResponseMapper(schemas));
    }

    @Bean
    ExecuteTransfer executeTransfer(CoreConnector connector) {
        return new ExecuteTransfer(connector);
    }

    @Bean
    QueryTransfers queryTransfers(CoreConnector connector) {
        return new QueryTransfers(connector);
    }
}

package ec.com.bancointernacional.transferexecutor.configuration;

import ec.com.bancointernacional.transferexecutor.adapters.out.coreadapter.CoreAdapterHttp;
import ec.com.bancointernacional.transferexecutor.adapters.out.http.ApacheRestExchange;
import ec.com.bancointernacional.transferexecutor.adapters.out.paymentstore.PaymentStoreHttp;
import ec.com.bancointernacional.transferexecutor.application.CoreAdapter;
import ec.com.bancointernacional.transferexecutor.application.ExecutePayment;
import ec.com.bancointernacional.transferexecutor.application.PaymentStore;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ExecutorProperties.class)
class ExecutorClients {
    @Bean
    ExecutePayment executePayment(PaymentStore paymentStore, CoreAdapter coreAdapter) {
        return new ExecutePayment(paymentStore, coreAdapter);
    }

    @Bean
    PaymentStore paymentStore(ExecutorProperties properties, @Qualifier("paymentStoreClient") CloseableHttpClient client) {
        return new PaymentStoreHttp(new ApacheRestExchange(properties.paymentStore().baseUrl(), client));
    }

    @Bean
    CoreAdapter coreAdapter(ExecutorProperties properties, @Qualifier("coreAdapterClient") CloseableHttpClient client) {
        return new CoreAdapterHttp(new ApacheRestExchange(properties.coreAdapter().baseUrl(), client));
    }

    @Bean(destroyMethod = "close")
    CloseableHttpClient paymentStoreClient(ExecutorProperties properties) {
        return client(properties.paymentStore());
    }

    @Bean(destroyMethod = "close")
    CloseableHttpClient coreAdapterClient(ExecutorProperties properties) {
        return client(properties.coreAdapter());
    }

    private static CloseableHttpClient client(ExecutorProperties.Endpoint endpoint) {
        var connect = Timeout.ofMilliseconds(Math.max(1, endpoint.connectTimeout().toMillis()));
        var response = Timeout.ofMilliseconds(Math.max(1, endpoint.responseTimeout().toMillis()));
        var connection = ConnectionConfig.custom().setConnectTimeout(connect).build();
        var pool = PoolingHttpClientConnectionManagerBuilder.create().setDefaultConnectionConfig(connection).build();
        var request = RequestConfig.custom().setConnectionRequestTimeout(connect).setResponseTimeout(response)
                .setAuthenticationEnabled(false).build();

        return HttpClients.custom().setConnectionManager(pool).setDefaultRequestConfig(request)
                .disableAutomaticRetries().disableRedirectHandling().disableCookieManagement().build();
    }
}

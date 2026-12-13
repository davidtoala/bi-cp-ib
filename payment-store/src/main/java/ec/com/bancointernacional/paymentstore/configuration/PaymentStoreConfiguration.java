package ec.com.bancointernacional.paymentstore.configuration;

import ec.com.bancointernacional.paymentstore.adapters.out.persistence.JdbcPaymentStore;
import ec.com.bancointernacional.paymentstore.application.PaymentService;
import ec.com.bancointernacional.paymentstore.application.PaymentStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
class PaymentStoreConfiguration {
    @Bean
    PaymentStore paymentStore(JdbcClient jdbc, PlatformTransactionManager transactions) {
        return new JdbcPaymentStore(jdbc, transactions);
    }

    @Bean
    Clock paymentClock() {
        return Clock.systemUTC();
    }

    @Bean
    PaymentService paymentService(PaymentStore store, Clock clock) {
        return new PaymentService(store, clock);
    }
}

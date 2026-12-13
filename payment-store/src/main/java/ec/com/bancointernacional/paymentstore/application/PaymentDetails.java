package ec.com.bancointernacional.paymentstore.application;

import ec.com.bancointernacional.paymentstore.domain.PaymentAttempt;
import ec.com.bancointernacional.paymentstore.domain.PaymentOrder;

public record PaymentDetails(PaymentOrder order, PaymentAttempt lastAttempt) {
}

package ec.com.bancointernacional.paymentstore.adapters.in.web;

import ec.com.bancointernacional.paymentstore.application.PaymentService;
import ec.com.bancointernacional.paymentstore.domain.AttemptResult;
import ec.com.bancointernacional.paymentstore.domain.PaymentAttempt;
import ec.com.bancointernacional.paymentstore.domain.PaymentOrder;
import ec.com.bancointernacional.paymentstore.domain.PaymentStatus;
import ec.com.bancointernacional.paymentstore.domain.PaymentStatusChanged;
import ec.com.bancointernacional.paymentstore.domain.TransferData;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static ec.com.bancointernacional.paymentstore.adapters.in.web.CorrelationFilter.HEADER;
import static ec.com.bancointernacional.paymentstore.domain.PaymentStatus.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PaymentsIT {
    private static final UUID ID = UUID.fromString("9a682c35-52df-4ad5-93c8-54ce39230ec4");
    private static final UUID ATTEMPT_ID = UUID.fromString("27834d36-6e30-46c3-91a7-82b775a8a9b1");
    private static final UUID SECOND_ATTEMPT_ID = UUID.fromString("8d48c9e2-e2c6-45c1-ae79-d4186aa4a8eb");
    private static final UUID EVENT_ID = UUID.fromString("79c54ba6-739b-4f71-bcd1-5d6753642779");
    private static final String PAYMENT = PaymentController.BASE + "/" + ID;
    private static final String ATTEMPT = PAYMENT + "/attempts/" + ATTEMPT_ID;
    private static final String RESERVATION_CID = "demo-e03-001";
    private static final String REQUEST_CID = "demo-e03-002";
    private static final OffsetDateTime CREATED = OffsetDateTime.parse("2026-12-13T15:14:50Z");
    private static final OffsetDateTime RESERVED = CREATED.plusSeconds(10);
    private static final OffsetDateTime MARKED = RESERVED.plusNanos(120);
    private static final OffsetDateTime CLOSED = RESERVED.plusSeconds(8);
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-14T07:00:00Z");
    private static final TransferData TRANSFER =
            new TransferData("00001234", "00102030", "002", new BigDecimal("125.50"), "USD");
    private static final AttemptResult TIMEOUT =
            new AttemptResult(AttemptResult.Outcome.UNKNOWN, "CORE_RESPONSE_TIMEOUT", null, null, null);

    private final MemoryPaymentStore store = new MemoryPaymentStore();
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
                    new PaymentController(new PaymentService(store, Clock.fixed(NOW.toInstant(), ZoneOffset.UTC))))
            .setControllerAdvice(new PaymentErrorHandler()).addFilters(new CorrelationFilter()).build();

    @Test
    void registraOrdenConLocationYCorrelacionIT() throws Exception {
        // Arrange
        byte[] transfer = request("registerPayment/alta_orden_req.json");

        // Act
        var response = mvc.perform(put(PAYMENT).header(HEADER, REQUEST_CID)
                .contentType(MediaType.APPLICATION_JSON).content(transfer));

        // Assert
        response.andExpect(status().isCreated()).andExpect(header().string(HttpHeaders.LOCATION, PAYMENT))
                .andExpect(header().string(HEADER, REQUEST_CID))
                .andExpect(jsonPath("$.paymentId").value(ID.toString()))
                .andExpect(jsonPath("$.status").value(APPROVED.name())).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.transfer.sourceAccount").value("00001234"))
                .andExpect(jsonPath("$.transfer.destinationAccount").value("00102030"))
                .andExpect(jsonPath("$.transfer.destinationBankCode").value("002"))
                .andExpect(jsonPath("$.transfer.amount").value("125.50"))
                .andExpect(jsonPath("$.transfer.currency").value("USD"))
                .andExpect(jsonPath("$.lastAttempt").doesNotExist()).andExpect(jsonPath("$.retryAt").doesNotExist());
        assertThat(store.find(ID).orElseThrow().order().transfer()).isEqualTo(TRANSFER);
        assertThat(MDC.get("correlationId")).isNull();
    }

    @Test
    void rechazaReservaDePagoInciertoIT() throws Exception {
        // Arrange
        var attempt = marked().complete(TIMEOUT, CLOSED);
        var initial = order(PENDING_RECONCILIATION, 3, CLOSED);
        store.seed(initial, attempt);

        // Act
        var response = mvc.perform(post(PAYMENT + "/attempts").header(HEADER, REQUEST_CID));

        // Assert
        response.andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(HEADER, REQUEST_CID))
                .andExpect(jsonPath("$.type").value("urn:bancointernacional:arquetipo:payment-store:problem:payment-not-reservable"))
                .andExpect(jsonPath("$.title").value("Orden no reservable"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.detail").isNotEmpty())
                .andExpect(jsonPath("$.reasonCode").value("PAYMENT_NOT_RESERVABLE"))
                .andExpect(jsonPath("$.correlationId").value(REQUEST_CID))
                .andExpect(jsonPath("$.retryAt").doesNotExist());
        assertThat(store.attempts(ID)).containsExactly(attempt);
        assertThat(store.find(ID).orElseThrow().order()).isEqualTo(initial);
    }

    @Test
    void recuperaMarcaExistenteIT() throws Exception {
        // Arrange
        var attempt = marked().complete(TIMEOUT, CLOSED);
        store.seed(order(PENDING_RECONCILIATION, 3, CLOSED), attempt);

        // Act
        var response = mvc.perform(put(ATTEMPT + "/dispatch-marker").header(HEADER, REQUEST_CID));

        // Assert
        response.andExpect(status().isOk()).andExpect(header().string(HEADER, REQUEST_CID))
                .andExpect(jsonPath("$.attemptId").value(ATTEMPT_ID.toString()))
                .andExpect(jsonPath("$.possibleSendAt").value("2026-12-13T15:15:00.00000012Z"));
        assertThat(store.attempts(ID)).containsExactly(attempt);
        assertThat(store.events()).isEmpty();
    }

    @Test
    void registraTimeoutYExponeEstadoEnConsultaIT() throws Exception {
        // Arrange
        store.seed(order(PROCESSING, 2, RESERVED), marked());
        byte[] timeout = request("recordAttemptResult/cierre_timeout_req.json");

        // Act
        var completed = mvc.perform(put(ATTEMPT + "/result").header(HEADER, REQUEST_CID)
                .contentType(MediaType.APPLICATION_JSON).content(timeout));
        var consulted = mvc.perform(get(PAYMENT));

        // Assert
        completed.andExpect(status().isCreated()).andExpect(header().string(HEADER, REQUEST_CID))
                .andExpect(jsonPath("$.resultingStatus").value(PENDING_RECONCILIATION.name()))
                .andExpect(jsonPath("$.result.outcome").value("UNKNOWN"))
                .andExpect(jsonPath("$.correlationId").value(RESERVATION_CID));
        consulted.andExpect(status().isOk())
                .andExpect(header().string(HEADER, org.hamcrest.Matchers.matchesPattern("[0-9a-f-]{36}")))
                .andExpect(jsonPath("$.status").value(PENDING_RECONCILIATION.name())).andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.lastAttempt.result.reasonCode").value("CORE_RESPONSE_TIMEOUT"))
                .andExpect(jsonPath("$.retryAt").doesNotExist());
        assertThat(store.events()).singleElement().satisfies(event -> {
            assertThat(event.paymentId()).isEqualTo(ID);
            assertThat(event.paymentVersion()).isEqualTo(3);
            assertThat(event.status()).isEqualTo(PENDING_RECONCILIATION);
            assertThat(event.reasonCode()).isEqualTo("CORE_RESPONSE_TIMEOUT");
            assertThat(event.correlationId()).isEqualTo(RESERVATION_CID);
            assertThat(event.occurredAt()).isEqualTo(NOW);
        });
    }

    @Test
    void devuelveCierreRepetidoSinOtroEventoIT() throws Exception {
        // Arrange
        var retryAt = OffsetDateTime.parse("2026-12-14T06:30:00Z");
        var deferred = new AttemptResult(AttemptResult.Outcome.NOT_SENT, "CORE_NIGHT_WINDOW", null, null, retryAt);
        var prior = marked().complete(deferred, CLOSED);
        var latest = PaymentAttempt.reserve(SECOND_ATTEMPT_ID, 2, REQUEST_CID, NOW);
        var event = new PaymentStatusChanged(EVENT_ID, ID, 3, DEFERRED, deferred.reasonCode(), retryAt, RESERVATION_CID, CLOSED);
        var currentOrder = order(PROCESSING, 4, NOW);
        store.seed(currentOrder, prior, latest);
        store.seedEvent(event);
        byte[] repetition = request("recordAttemptResult/cierre_diferido_ventana_req.json");

        // Act
        var response = mvc.perform(put(ATTEMPT + "/result").header(HEADER, REQUEST_CID)
                .contentType(MediaType.APPLICATION_JSON).content(repetition));

        // Assert
        response.andExpect(status().isOk()).andExpect(header().string(HEADER, REQUEST_CID))
                .andExpect(jsonPath("$.attemptId").value(ATTEMPT_ID.toString()))
                .andExpect(jsonPath("$.resultingStatus").value(DEFERRED.name()))
                .andExpect(jsonPath("$.result.retryAt").value("2026-12-14T06:30:00Z"));
        assertThat(store.events()).containsExactly(event);
        assertThat(store.attempts(ID)).containsExactly(prior, latest);
        assertThat(store.find(ID).orElseThrow().order()).isEqualTo(currentOrder);
    }

    private static PaymentAttempt marked() {
        return PaymentAttempt.reserve(ATTEMPT_ID, 1, RESERVATION_CID, RESERVED).mark(MARKED);
    }

    private static PaymentOrder order(PaymentStatus status, long version, OffsetDateTime updated) {
        return new PaymentOrder(ID, status, version, CREATED, updated, null, TRANSFER);
    }

    private static byte[] request(String examplePath) throws IOException {
        return new ClassPathResource("examples/" + examplePath).getContentAsByteArray();
    }
}

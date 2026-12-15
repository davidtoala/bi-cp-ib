package ec.com.bancointernacional.transferexecutor.adapters.in.web;

import ec.com.bancointernacional.transferexecutor.adapters.out.http.ResultJson;
import ec.com.bancointernacional.transferexecutor.application.CoreAdapter;
import ec.com.bancointernacional.transferexecutor.application.ExecutionFailure;
import ec.com.bancointernacional.transferexecutor.application.ExecutePayment;
import ec.com.bancointernacional.transferexecutor.application.PaymentStore;
import ec.com.bancointernacional.transferexecutor.domain.Attempt;
import ec.com.bancointernacional.transferexecutor.domain.ExecutionResult;
import ec.com.bancointernacional.transferexecutor.domain.RetryAt;
import ec.com.bancointernacional.transferexecutor.domain.TransferInstruction;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static ec.com.bancointernacional.transferexecutor.adapters.ContractValues.CORRELATION_HEADER;
import static ec.com.bancointernacional.transferexecutor.application.ExecutionFailure.Reason.PAYMENT_NOT_RESERVABLE;
import static ec.com.bancointernacional.transferexecutor.domain.ExecutionResult.Kind.*;
import static ec.com.bancointernacional.transferexecutor.domain.ExecutionResult.PaymentStatus.PENDING_RECONCILIATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class ExecutePaymentIT {
    private static final JsonMapper JSON = new JsonMapper();
    private static final UUID PAYMENT_ID = UUID.fromString("9a682c35-52df-4ad5-93c8-54ce39230ec4");
    private static final Attempt ATTEMPT = new Attempt(PAYMENT_ID, UUID.fromString("27834d36-6e30-46c3-91a7-82b775a8a9b1"));
    private static final String URI = "/internal/v1/payments/" + PAYMENT_ID + "/executions";
    private static final ExecutionResult CONFIRMATION = new ExecutionResult(CONFIRMED, "CORE-000001", null);
    private static final TransferInstruction TRANSFER = new TransferInstruction("00001234", "00102030", "002", "125.50", "USD");

    @Test
    void ejecutaOrdenHastaCierreConfirmadoIT() throws Exception {
        // Arrange
        var ports = new InMemoryPorts(CONFIRMATION, 0);
        String cid = "demo-e03-001";

        // Act
        var response = postExecution(mvc(ports), cid);

        // Assert
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentType()).isEqualTo(MediaType.APPLICATION_JSON_VALUE);
        assertThat(response.getHeader(CORRELATION_HEADER)).isEqualTo(cid);
        assertThat(body(response)).isEqualTo(responseExample("ejecucion_confirmada"));
        assertThat(ports.calls).containsExactly(new Call("reserve", cid), new Call("mark", cid),
                new Call("adapter.execute", cid), new Call("result", cid));
        assertThat(MDC.get("correlationId")).isNull();
    }

    @Test
    void difiereOrdenPorVentanaNocturnaIT() throws Exception {
        // Arrange
        var deferred = new ExecutionResult(CORE_NIGHT_WINDOW, null, new RetryAt("2026-12-14T01:30:00-05:00"));
        var ports = new InMemoryPorts(deferred, 0);
        String cid = "demo-ventana-001";

        // Act
        var response = postExecution(mvc(ports), cid);

        // Assert
        assertProblem(response, 503, cid, "ventana_nocturna");
        assertThat(ports.storedResult).isEqualTo(deferred);
        assertThat(ports.calls).containsExactly(new Call("reserve", cid), new Call("mark", cid),
                new Call("adapter.execute", cid), new Call("result", cid));
    }

    @Test
    void difiereOrdenPorCupoAgotadoIT() throws Exception {
        // Arrange
        var deferred = new ExecutionResult(CORE_TPS_QUOTA_EXCEEDED, null, new RetryAt("2026-12-13T10:15:01-05:00"));
        var ports = new InMemoryPorts(deferred, 0);
        String cid = "demo-cupo-001";

        // Act
        var response = postExecution(mvc(ports), cid);

        // Assert
        assertProblem(response, 429, cid, "cupo_agotado");
        assertThat(ports.storedResult).isEqualTo(deferred);
        assertThat(ports.calls).containsExactly(new Call("reserve", cid), new Call("mark", cid),
                new Call("adapter.execute", cid), new Call("result", cid));
    }

    @Test
    void registraTimeoutAmbiguoYRechazaRepeticionIT() throws Exception {
        // Arrange
        var timeout = new ExecutionResult(CORE_RESPONSE_TIMEOUT, null, null);
        var ports = new InMemoryPorts(timeout, 0);
        var mvc = mvc(ports);
        String cid = "demo-e03-001";
        String repeatedCid = "demo-e03-002";

        // Act
        var response = postExecution(mvc, cid);
        var repeatedResponse = postExecution(mvc, repeatedCid);

        // Assert
        assertProblem(response, 504, cid, "timeout_del_core");
        assertProblem(repeatedResponse, 409, repeatedCid, "orden_no_reservable");
        assertThat(ports.storedResult).isEqualTo(timeout);
        assertThat(ports.calls).containsExactly(new Call("reserve", cid), new Call("mark", cid),
                new Call("adapter.execute", cid), new Call("result", cid), new Call("reserve", repeatedCid));
    }

    @Test
    void reintentaCierreSinReenviarTransferenciaIT() throws Exception {
        // Arrange
        var ports = new InMemoryPorts(CONFIRMATION, 1);
        String cid = "demo-cierre-recuperado";

        // Act
        var response = postExecution(mvc(ports), cid);

        // Assert
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(body(response)).isEqualTo(responseExample("ejecucion_confirmada"));
        assertThat(ports.calls).containsExactly(new Call("reserve", cid), new Call("mark", cid),
                new Call("adapter.execute", cid), new Call("result", cid), new Call("result", cid));
        var expectedWrite = new ResultWrite(ATTEMPT, ResultJson.from(CONFIRMATION));
        assertThat(ports.writes).containsExactly(expectedWrite, expectedWrite);
        assertThat(ports.storedResult).isEqualTo(CONFIRMATION);
    }

    private static MockMvc mvc(InMemoryPorts ports) {
        return MockMvcBuilders.standaloneSetup(new ExecutionController(new ExecutePayment(ports, ports)))
                .addFilters(new CorrelationFilter()).setControllerAdvice(new ExecutionErrors()).build();
    }

    private static MockHttpServletResponse postExecution(MockMvc mvc, String cid) throws Exception {
        return mvc.perform(post(URI).header(CORRELATION_HEADER, cid)).andReturn().getResponse();
    }

    private static void assertProblem(MockHttpServletResponse response, int status, String cid, String exampleName)
            throws IOException {
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(response.getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(response.getHeader(CORRELATION_HEADER)).isEqualTo(cid);
        assertThat(body(response)).isEqualTo(responseExample(exampleName));
    }

    private static ObjectNode body(MockHttpServletResponse response) {
        return (ObjectNode) JSON.readTree(response.getContentAsByteArray());
    }

    private static ObjectNode responseExample(String scenario) throws IOException {
        String resource = "/examples/executePayment/" + scenario + "_res.json";
        try (var stream = ExecutePaymentIT.class.getResourceAsStream(resource)) {
            return (ObjectNode) JSON.readTree(stream);
        }
    }

    private record Call(String operation, String correlationId) {
    }

    private record ResultWrite(Attempt attempt, ResultJson body) {
    }

    private static final class InMemoryPorts implements PaymentStore, CoreAdapter {
        private final ExecutionResult coreResult;
        private final List<Call> calls = new ArrayList<>();
        private final List<ResultWrite> writes = new ArrayList<>();
        private int lostConfirmations;
        private ExecutionResult storedResult;

        private InMemoryPorts(ExecutionResult coreResult, int lostConfirmations) {
            this.coreResult = coreResult;
            this.lostConfirmations = lostConfirmations;
        }

        @Override
        public Reservation reserve(UUID paymentId, String correlationId) {
            calls.add(new Call("reserve", correlationId));
            if (storedResult != null && storedResult.kind().paymentStatus() == PENDING_RECONCILIATION) {
                throw new ExecutionFailure(PAYMENT_NOT_RESERVABLE, paymentId);
            }
            return new Reservation(new Attempt(paymentId, ATTEMPT.attemptId()), TRANSFER);
        }

        @Override
        public DispatchMarker mark(Attempt attempt, String correlationId) {
            calls.add(new Call("mark", correlationId));
            return ATTEMPT.equals(attempt) ? DispatchMarker.CREATED : DispatchMarker.EXISTING;
        }

        @Override
        public ExecutionResult execute(TransferInstruction transfer, String correlationId) {
            calls.add(new Call("adapter.execute", correlationId));
            return coreResult;
        }

        @Override
        public Closure recordResult(Attempt attempt, ExecutionResult result, String correlationId) {
            calls.add(new Call("result", correlationId));
            writes.add(new ResultWrite(attempt, ResultJson.from(result)));
            if (storedResult == null) {
                storedResult = result;
            } else if (!storedResult.equivalentTo(result)) {
                return Unconfirmed.REJECTED;
            }
            if (lostConfirmations > 0) {
                lostConfirmations--;
                return Unconfirmed.AMBIGUOUS;
            }
            return new ClosedAttempt(attempt.attemptId(), storedResult.kind().paymentStatus(), storedResult);
        }
    }
}

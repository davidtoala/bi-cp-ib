package ec.com.bancointernacional.transferexecutor.adapters.in.web;

import ec.com.bancointernacional.transferexecutor.adapters.out.http.ResultJson;
import ec.com.bancointernacional.transferexecutor.application.CoreAdapter;
import ec.com.bancointernacional.transferexecutor.application.ExecutePayment;
import ec.com.bancointernacional.transferexecutor.application.PaymentStore;
import ec.com.bancointernacional.transferexecutor.domain.Attempt;
import ec.com.bancointernacional.transferexecutor.domain.ExecutionResult;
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
import static ec.com.bancointernacional.transferexecutor.domain.ExecutionResult.Kind.*;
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
        var mvc = mvc(ports);
        String cid = "demo-e03-001";

        // Act
        var response = mvc.perform(post(URI).header(CORRELATION_HEADER, cid)).andReturn().getResponse();

        // Assert
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentType()).isEqualTo(MediaType.APPLICATION_JSON_VALUE);
        assertThat(response.getHeader(CORRELATION_HEADER)).isEqualTo(cid);
        assertThat(body(response)).isEqualTo(example("ejecucion-confirmada"));
        assertThat(ports.calls).containsExactly(new Call("reserve", cid), new Call("mark", cid),
                new Call("transfer", cid), new Call("result", cid));
        assertThat(MDC.get("correlationId")).isNull();
    }

    @Test
    void rechazaSolicitudConCuerpoIT() throws Exception {
        // Arrange
        var ports = new InMemoryPorts(CONFIRMATION, 0);
        var mvc = mvc(ports);
        String cid = "demo-entrada-001";

        // Act
        var response = mvc.perform(post(URI).header(CORRELATION_HEADER, cid)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse();

        // Assert
        var problem = assertProblem(response, 400, cid);
        assertThat(problem.get("reasonCode").stringValue()).isEqualTo("INVALID_REQUEST");
        assertThat(problem.get("type")).isEqualTo(example("solicitud-invalida").get("type"));
        assertThat(problem.has("attemptId")).isFalse();
        assertThat(ports.calls).isEmpty();
    }

    @Test
    void exponeTimeoutTrasGuardarResultadoInciertoIT() throws Exception {
        // Arrange
        var timeout = new ExecutionResult(CORE_RESPONSE_TIMEOUT, null, null);
        var ports = new InMemoryPorts(timeout, 0);
        var mvc = mvc(ports);
        String cid = "demo-e03-001";

        // Act
        var response = mvc.perform(post(URI).header(CORRELATION_HEADER, cid)).andReturn().getResponse();

        // Assert
        var problem = assertProblem(response, 504, cid);
        assertThat(problem.remove("instance").stringValue()).isEqualTo(URI);
        assertThat(problem).isEqualTo(example("timeout"));
        assertThat(ports.storedResult).isEqualTo(timeout);
        assertThat(ports.calls).containsExactly(new Call("reserve", cid), new Call("mark", cid),
                new Call("transfer", cid), new Call("result", cid));
    }

    @Test
    void reintentaCierreSinReenviarTransferenciaIT() throws Exception {
        // Arrange
        var ports = new InMemoryPorts(CONFIRMATION, 1);
        var mvc = mvc(ports);
        String cid = "demo-cierre-recuperado";

        // Act
        var response = mvc.perform(post(URI).header(CORRELATION_HEADER, cid)).andReturn().getResponse();

        // Assert
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(body(response)).isEqualTo(example("ejecucion-confirmada"));
        assertThat(ports.calls).containsExactly(new Call("reserve", cid), new Call("mark", cid),
                new Call("transfer", cid), new Call("result", cid), new Call("result", cid));
        var expectedWrite = new ResultWrite(ATTEMPT, ResultJson.from(CONFIRMATION));
        assertThat(ports.writes).containsExactly(expectedWrite, expectedWrite);
        assertThat(ports.storedResult).isEqualTo(CONFIRMATION);
    }

    @Test
    void devuelve503CuandoElCierreSigueInciertoIT() throws Exception {
        // Arrange
        var ports = new InMemoryPorts(CONFIRMATION, 2);
        var mvc = mvc(ports);
        String cid = "demo-cierre-001";

        // Act
        var response = mvc.perform(post(URI).header(CORRELATION_HEADER, cid)).andReturn().getResponse();

        // Assert
        var problem = assertProblem(response, 503, cid);
        assertThat(problem.remove("instance").stringValue()).isEqualTo(URI);
        assertThat(problem).isEqualTo(example("cierre-sin-confirmar"));
        assertThat(problem.has("paymentStatus")).isFalse();
        assertThat(ports.calls).containsExactly(new Call("reserve", cid), new Call("mark", cid),
                new Call("transfer", cid), new Call("result", cid), new Call("result", cid));
        var expectedWrite = new ResultWrite(ATTEMPT, ResultJson.from(CONFIRMATION));
        assertThat(ports.writes).containsExactly(expectedWrite, expectedWrite);
    }

    private static MockMvc mvc(InMemoryPorts ports) {
        return MockMvcBuilders.standaloneSetup(new ExecutionController(new ExecutePayment(ports, ports)))
                .addFilters(new CorrelationFilter()).setControllerAdvice(new ExecutionErrors()).build();
    }

    private static ObjectNode assertProblem(MockHttpServletResponse response, int status, String cid) {
        assertThat(response.getStatus()).isEqualTo(status);
        assertThat(response.getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(response.getHeader(CORRELATION_HEADER)).isEqualTo(cid);
        var problem = body(response);
        assertThat(problem.get("status").intValue()).isEqualTo(status);
        assertThat(problem.get("correlationId").stringValue()).isEqualTo(cid);
        return problem;
    }

    private static ObjectNode body(MockHttpServletResponse response) {
        return (ObjectNode) JSON.readTree(response.getContentAsByteArray());
    }

    private static ObjectNode example(String name) throws IOException {
        try (var stream = ExecutePaymentIT.class.getResourceAsStream("/examples/responses/" + name + ".json")) {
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
            return new Reservation(new Attempt(paymentId, ATTEMPT.attemptId()), TRANSFER);
        }

        @Override
        public DispatchMarker mark(Attempt attempt, String correlationId) {
            calls.add(new Call("mark", correlationId));
            return ATTEMPT.equals(attempt) ? DispatchMarker.CREATED : DispatchMarker.EXISTING;
        }

        @Override
        public ExecutionResult execute(TransferInstruction transfer, String correlationId) {
            calls.add(new Call("transfer", correlationId));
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

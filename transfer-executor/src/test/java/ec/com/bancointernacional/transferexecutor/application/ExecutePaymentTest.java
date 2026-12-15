package ec.com.bancointernacional.transferexecutor.application;

import ec.com.bancointernacional.transferexecutor.adapters.out.coreadapter.CoreAdapterHttp;
import ec.com.bancointernacional.transferexecutor.adapters.out.http.RestExchange;
import ec.com.bancointernacional.transferexecutor.adapters.out.paymentstore.PaymentStoreHttp;
import ec.com.bancointernacional.transferexecutor.domain.ExecutionResult;
import ec.com.bancointernacional.transferexecutor.domain.RetryAt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static ec.com.bancointernacional.transferexecutor.application.ExecutionFailure.Reason.*;
import static ec.com.bancointernacional.transferexecutor.domain.ExecutionResult.Kind.*;
import static ec.com.bancointernacional.transferexecutor.domain.ExecutionResult.PaymentStatus.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExecutePaymentTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final UUID PAYMENT_ID = UUID.fromString("9a682c35-52df-4ad5-93c8-54ce39230ec4");
    private static final UUID ATTEMPT_ID = UUID.fromString("27834d36-6e30-46c3-91a7-82b775a8a9b1");
    private static final String CID = "test-ejecucion";
    private static final String PAYMENT = "/internal/v1/payments/" + PAYMENT_ID;
    private static final String RESERVE = PAYMENT + "/attempts";
    private static final String MARK = RESERVE + "/" + ATTEMPT_ID + "/dispatch-marker";
    private static final String CLOSE = RESERVE + "/" + ATTEMPT_ID + "/result";
    private static final String NOW = "2026-12-13T10:15:00-05:00";

    @Test
    void detieneEjecucionCuandoLaReservaEsRechazada() {
        // Arrange
        var scenario = new Scenario();
        scenario.store.reply(problem(409, "PAYMENT_NOT_RESERVABLE", null));

        // Act
        var failure = assertThrows(ExecutionFailure.class, scenario::execute);

        // Assert
        assertThat(failure.reason()).isEqualTo(PAYMENT_NOT_RESERVABLE);
        assertThat(failure.paymentId()).isEqualTo(PAYMENT_ID);
        assertThat(scenario.store.calls).containsExactly(new Call(RestExchange.Method.POST, RESERVE, CID, null));
        assertThat(scenario.core.calls).isEmpty();
    }

    @Test
    void detieneEjecucionConMarcaExistente() {
        // Arrange
        var scenario = new Scenario();
        scenario.store.reply(reserved());
        scenario.store.reply(json(200, attempt().put("possibleSendAt", NOW)));

        // Act
        var failure = assertThrows(ExecutionFailure.class, scenario::execute);

        // Assert
        assertThat(failure.reason()).isEqualTo(PAYMENT_DISPATCH_ALREADY_MARKED);
        assertThat(failure.attemptId()).isEqualTo(ATTEMPT_ID);
        assertThat(scenario.store.calls).extracting(Call::path).containsExactly(RESERVE, MARK);
        assertThat(scenario.core.calls).isEmpty();
    }

    @Test
    void detieneEjecucionConMarcaIncierta() {
        // Arrange
        var scenario = new Scenario();
        scenario.store.reply(reserved());
        scenario.store.fail(new RestExchange.ResponseTimeout(new SocketTimeoutException()));

        // Act
        var failure = assertThrows(ExecutionFailure.class, scenario::execute);

        // Assert
        assertThat(failure.reason()).isEqualTo(PAYMENT_STORE_UNAVAILABLE);
        assertThat(failure.attemptId()).isEqualTo(ATTEMPT_ID);
        assertThat(scenario.store.calls).extracting(Call::path).containsExactly(RESERVE, MARK);
        assertThat(scenario.core.calls).isEmpty();
    }

    @Test
    void proyectaDatosDeTransferenciaDesdeLaReserva() {
        // Arrange
        var scenario = new Scenario();
        scenario.reserveAndMark();
        var confirmation = resultFixture("resultado-confirmado");
        scenario.core.reply(json(200, confirmation));
        scenario.store.reply(closed("EXECUTED", confirmation));

        // Act
        var recorded = scenario.execute();

        // Assert
        assertThat(recorded.paymentStatus()).isEqualTo(EXECUTED);
        assertThat(scenario.core.calls).containsExactly(new Call(RestExchange.Method.POST, "/internal/v1/transfers", CID,
                JSON.readTree("""
                        {"sourceAccount":"00001234","destinationAccount":"00102030","amount":"000125.50","currency":"USD"}
                        """)));
        assertThat(scenario.store.calls.getLast().body()).isEqualTo(confirmation);
    }

    @ParameterizedTest
    @CsvSource({"503, CORE_NIGHT_WINDOW, resultado-ventana", "429, CORE_TPS_QUOTA_EXCEEDED, resultado-cupo"})
    void difiereRechazoTemporalProbado(int status, ExecutionResult.Kind kind, String fixture) {
        // Arrange
        var scenario = new Scenario();
        scenario.reserveAndMark();
        var original = resultFixture(fixture);
        String retryAt = original.get("retryAt").stringValue();
        var normalized = original.deepCopy().put("retryAt", new RetryAt(retryAt).instant().toString());
        scenario.core.reply(problem(status, kind.name(), original));
        scenario.store.reply(closed("DEFERRED", normalized));

        // Act
        var recorded = scenario.execute();

        // Assert
        assertThat(recorded.paymentStatus()).isEqualTo(DEFERRED);
        assertThat(recorded.result()).isEqualTo(new ExecutionResult(kind, null, new RetryAt(retryAt)));
        assertThat(scenario.store.calls).extracting(Call::path).containsExactly(RESERVE, MARK, CLOSE);
        assertThat(scenario.store.calls.getLast().body()).isEqualTo(original);
        assertThat(scenario.core.calls).hasSize(1);
    }

    @Test
    void registraRechazoSOAPDefinitivo() {
        // Arrange
        var scenario = new Scenario();
        scenario.reserveAndMark();
        var rejection = resultFixture("resultado-rechazo-soap");
        scenario.core.reply(problem(500, "INVALID_SOAP_OPERATION", rejection));
        scenario.store.reply(closed("FAILED", rejection));

        // Act
        var recorded = scenario.execute();

        // Assert
        assertThat(scenario.store.calls.getLast().body()).isEqualTo(rejection);
        assertThat(recorded.result().kind()).isEqualTo(INVALID_SOAP_OPERATION);
        assertThat(recorded.paymentStatus()).isEqualTo(FAILED);
        assertThat(scenario.core.calls).hasSize(1);
    }

    @Test
    void conservaCodigo99ComoIncierto() {
        // Arrange
        var scenario = new Scenario();
        scenario.reserveAndMark();
        var uncertainty = resultFixture("resultado-codigo-99");
        scenario.core.reply(problem(500, "CORE_GENERAL_ERROR", uncertainty));
        scenario.store.reply(closed("PENDING_RECONCILIATION", uncertainty));

        // Act
        var recorded = scenario.execute();

        // Assert
        assertThat(scenario.store.calls.getLast().body()).isEqualTo(uncertainty);
        assertThat(recorded.result().kind()).isEqualTo(CORE_GENERAL_ERROR);
        assertThat(recorded.paymentStatus()).isEqualTo(PENDING_RECONCILIATION);
        assertThat(scenario.core.calls).hasSize(1);
    }

    @Test
    void clasificaTimeoutLocalDelAdaptador() {
        // Arrange
        var scenario = new Scenario();
        scenario.reserveAndMark();
        var uncertainty = JSON.createObjectNode().put("outcome", "UNKNOWN").put("reasonCode", "CORE_ADAPTER_RESPONSE_TIMEOUT");
        scenario.core.fail(new RestExchange.ResponseTimeout(new SocketTimeoutException()));
        scenario.store.reply(closed("PENDING_RECONCILIATION", uncertainty));

        // Act
        var recorded = scenario.execute();

        // Assert
        assertThat(scenario.store.calls.getLast().body()).isEqualTo(uncertainty);
        assertThat(recorded.result().kind()).isEqualTo(CORE_ADAPTER_RESPONSE_TIMEOUT);
        assertThat(recorded.paymentStatus()).isEqualTo(PENDING_RECONCILIATION);
        assertThat(scenario.core.calls).hasSize(1);
    }

    @Test
    void conservaIntentoAnteRechazoDeEntradaDelAdaptador() {
        // Arrange
        var scenario = new Scenario();
        scenario.reserveAndMark();
        scenario.core.reply(problem(400, "INVALID_REQUEST", null));

        // Act
        var failure = assertThrows(ExecutionFailure.class, scenario::execute);

        // Assert
        assertThat(failure.reason()).isEqualTo(CORE_ADAPTER_REQUEST_REJECTED);
        assertThat(failure.paymentId()).isEqualTo(PAYMENT_ID);
        assertThat(failure.attemptId()).isEqualTo(ATTEMPT_ID);
        assertThat(scenario.store.calls).extracting(Call::path).containsExactly(RESERVE, MARK);
        assertThat(scenario.core.calls).hasSize(1);
    }

    private static ObjectNode resultFixture(String name) {
        try (var stream = ExecutePaymentTest.class.getResourceAsStream("/fixtures/payment-store/" + name + ".json")) {
            return (ObjectNode) JSON.readTree(stream);
        } catch (IOException failure) {
            throw new AssertionError(failure);
        }
    }

    private static RestExchange.Response reserved() {
        var order = JSON.createObjectNode().put("paymentId", PAYMENT_ID.toString()).put("status", "PROCESSING")
                .put("version", 2).put("createdAt", NOW).put("updatedAt", NOW);
        order.set("lastAttempt", attempt());
        order.putObject("transfer").put("sourceAccount", "00001234").put("destinationAccount", "00102030")
                .put("amount", "000125.50").put("currency", "USD");
        return new RestExchange.Response(201, "application/json", CID, RESERVE + "/" + ATTEMPT_ID,
                JSON.writeValueAsBytes(order));
    }

    private static ObjectNode attempt() {
        return JSON.createObjectNode().put("attemptId", ATTEMPT_ID.toString()).put("attemptNumber", 1)
                .put("correlationId", CID).put("reservedAt", NOW);
    }

    private static RestExchange.Response closed(String status, JsonNode result) {
        var attempt = attempt().put("possibleSendAt", NOW).put("completedAt", NOW).put("resultingStatus", status);
        attempt.set("result", result);
        return json(201, attempt);
    }

    private static RestExchange.Response json(int status, JsonNode body) {
        return new RestExchange.Response(status, "application/json", CID, null, JSON.writeValueAsBytes(body));
    }

    private static RestExchange.Response problem(int status, String reason, ObjectNode evidence) {
        var body = JSON.createObjectNode().put("type", "urn:test:problem:" + reason).put("title", "Problema")
                .put("status", status).put("detail", "Respuesta del doble")
                .put("reasonCode", reason).put("correlationId", CID);
        if (evidence != null) {
            body.setAll(evidence);
        }
        return new RestExchange.Response(status, "application/problem+json", CID, null, JSON.writeValueAsBytes(body));
    }

    private static final class Scenario {
        private final ScriptedExchange store = new ScriptedExchange();
        private final ScriptedExchange core = new ScriptedExchange();
        private final ExecutePayment useCase = new ExecutePayment(new PaymentStoreHttp(store), new CoreAdapterHttp(core));

        void reserveAndMark() {
            store.reply(reserved());
            store.reply(json(201, attempt().put("possibleSendAt", NOW)));
        }

        ExecutePayment.Recorded execute() {
            return useCase.execute(PAYMENT_ID, CID);
        }
    }

    private record Call(RestExchange.Method method, String path, String correlationId, JsonNode body) {
    }

    @FunctionalInterface
    private interface Step {
        RestExchange.Response complete() throws IOException;
    }

    private static final class ScriptedExchange implements RestExchange {
        private final ArrayDeque<Step> steps = new ArrayDeque<>();
        private final List<Call> calls = new ArrayList<>();

        void reply(Response response) {
            steps.add(() -> response);
        }

        void fail(IOException failure) {
            steps.add(() -> {
                throw failure;
            });
        }

        @Override
        public Response send(Method method, String path, String correlationId, Object body) throws IOException {
            calls.add(new Call(method, path, correlationId, body == null ? null : JSON.valueToTree(body)));
            var step = steps.poll();
            if (step == null) {
                throw new AssertionError("Llamada inesperada a " + path);
            }
            return step.complete();
        }
    }
}

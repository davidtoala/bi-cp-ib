package ec.com.bancointernacional.coremock;

import org.mockserver.configuration.Configuration;
import org.mockserver.integration.ClientAndServer;
import org.xml.sax.SAXException;

import java.io.IOException;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

public final class CoreMockMain {
    private static final String HOST = "127.0.0.1";

    private CoreMockMain() {
    }

    public static void main(String[] args) throws InterruptedException {
        Options options;
        try {
            options = Options.parse(args);
        } catch (IllegalArgumentException invalid) {
            System.err.println(invalid.getMessage());
            System.exit(2);
            return;
        }

        try {
            run(options);
        } catch (IOException | SAXException invalidContract) {
            System.err.println("No se pudieron cargar los contratos SOAP del JAR.");
            System.exit(1);
        } catch (RuntimeException startupFailure) {
            System.err.println("No se pudo iniciar core-mock en " + HOST + ":" + options.port());
            System.exit(1);
        }
    }

    private static void run(Options options) throws IOException, SAXException, InterruptedException {
        var transfer = SoapContract.load("WS_Transferencia");
        var query = SoapContract.load("WS_ConsultaTransferencia");
        var ledger = new CoreLedger(options.clock());

        var configuration = Configuration.configuration()
                .localBoundIP(HOST)
                .assumeAllRequestsAreHttp(true)
                .attemptToProxyIfNoMatchingExpectation(false)
                .dnsEnabled(false)
                .mcpEnabled(false)
                .disableLogging(true)
                .maxLogEntries(0)
                .persistRecordedRequestsToDisk(false)
                .persistExpectations(false);
        var server = ClientAndServer.startClientAndServer(configuration, options.port());
        try {
            new SoapHandler(transfer, new TransferHandler(transfer, ledger, options.scenario(), options.delayMs()))
                    .register(server);
            new SoapHandler(query, new QueryHandler(query, ledger, options.queryError())).register(server);
            Runtime.getRuntime().addShutdownHook(new Thread(server::stop, "core-mock-shutdown"));
            System.out.printf(Locale.ROOT, "core-mock listo en http://%s:%d escenario=%s transferencias=0 consultas=0%n",
                    HOST, options.port(), options.scenario());
            new CountDownLatch(1).await();
        } finally {
            server.stop();
        }
    }

    private record Options(int port, TransferHandler.Scenario scenario, long delayMs, Clock clock, boolean queryError) {
        private static final Set<String> NAMES = Set.of("port", "scenario", "delay-ms", "fixed-instant", "query-error");

        static Options parse(String[] args) {
            Map<String, String> values = new HashMap<>();
            for (String arg : args) {
                int separator = arg.indexOf('=');
                if (!arg.startsWith("--") || separator < 3 || separator == arg.length() - 1) {
                    throw new IllegalArgumentException("Usa argumentos con el formato --opcion=valor.");
                }
                String name = arg.substring(2, separator);
                if (!NAMES.contains(name)) {
                    throw new IllegalArgumentException("Opciones válidas: --port, --scenario, --delay-ms, "
                            + "--fixed-instant y --query-error.");
                }
                if (values.putIfAbsent(name, arg.substring(separator + 1)) != null) {
                    throw new IllegalArgumentException("Opción repetida: --" + name);
                }
            }

            long port = positiveLong(values.getOrDefault("port", "1080"), "port");
            if (port > 65535) {
                throw new IllegalArgumentException("--port debe estar entre 1 y 65535.");
            }
            return new Options((int) port, scenario(values.getOrDefault("scenario", "SUCCESS")),
                    positiveLong(values.getOrDefault("delay-ms", "15000"), "delay-ms"),
                    clock(values.get("fixed-instant")), queryError(values.getOrDefault("query-error", "false")));
        }

        private static long positiveLong(String value, String option) {
            try {
                long number = Long.parseLong(value);
                if (number > 0) {
                    return number;
                }
            } catch (NumberFormatException invalid) {
                // El mismo mensaje cubre valores fuera del rango de long.
            }
            throw new IllegalArgumentException("--" + option + " debe ser un entero positivo.");
        }

        private static TransferHandler.Scenario scenario(String value) {
            try {
                return TransferHandler.Scenario.valueOf(value);
            } catch (IllegalArgumentException invalid) {
                throw new IllegalArgumentException("--scenario admite SUCCESS, GENERAL_ERROR o AMBIGUOUS_TIMEOUT.");
            }
        }

        private static Clock clock(String value) {
            if (value == null) {
                return Clock.systemUTC();
            }
            try {
                var time = OffsetDateTime.parse(value);
                if (time.getOffset().equals(ZoneOffset.UTC)) {
                    return Clock.fixed(time.toInstant(), ZoneOffset.UTC);
                }
            } catch (DateTimeException invalid) {
                // Un valor ilegible o con desplazamiento distinto de UTC usa el mismo mensaje.
            }
            throw new IllegalArgumentException("--fixed-instant debe ser un instante ISO 8601 en UTC.");
        }

        private static boolean queryError(String value) {
            return switch (value) {
                case "true" -> true;
                case "false" -> false;
                default -> throw new IllegalArgumentException("--query-error admite true o false.");
            };
        }
    }
}

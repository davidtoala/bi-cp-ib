package ec.com.bancointernacional.coreconnector;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneId;

public final class TestFixtures {

    public static final ZoneId GUAYAQUIL = ZoneId.of("America/Guayaquil");

    private TestFixtures() {
    }

    public static Clock clockAt(String localTimestamp) {
        return Clock.fixed(OffsetDateTime.parse(localTimestamp).toInstant(), GUAYAQUIL);
    }

    public static byte[] example(String filename) throws IOException {
        return read("/examples/soap/" + filename);
    }

    public static byte[] wsdl(String filename) throws IOException {
        return read("/contracts/core/" + filename);
    }

    public static byte[] connectorFault(String filename) throws IOException {
        return read("/contracts/connector/" + filename);
    }

    public static byte[] soapFixture(String filename) throws IOException {
        return read("/soap/" + filename);
    }

    private static byte[] read(String resource) throws IOException {
        try (InputStream input = TestFixtures.class.getResourceAsStream(resource)) {
            if (input == null) {
                throw new IOException("Recurso de prueba ausente: " + resource);
            }
            return input.readAllBytes();
        }
    }
}

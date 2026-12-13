package ec.com.bancointernacional.coreconnector.application;

public record CoreResponse(int status, byte[] body, String contentType) implements ForwardingResult {
}

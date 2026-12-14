package ec.com.bancointernacional.transferexecutor.adapters.out.http;

import org.apache.hc.client5.http.ConnectTimeoutException;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpHeaders;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.http.io.entity.EntityUtils;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;

import static ec.com.bancointernacional.transferexecutor.adapters.ContractValues.CORRELATION_HEADER;

public final class ApacheRestExchange implements RestExchange {
    private final URI baseUrl;
    private final CloseableHttpClient client;

    public ApacheRestExchange(URI baseUrl, CloseableHttpClient client) {
        this.baseUrl = baseUrl;
        this.client = client;
    }

    @Override
    public Response send(Method method, String path, String correlationId, Object body) throws IOException {
        var request = new HttpUriRequestBase(method.name(), baseUrl.resolve(path));
        request.setHeader(CORRELATION_HEADER, correlationId);
        request.setHeader(HttpHeaders.ACCEPT, "application/json, application/problem+json");
        if (body != null) {
            request.setEntity(new ByteArrayEntity(ContractJson.encode(body), ContentType.APPLICATION_JSON));
        }

        try {
            return client.execute(request, ApacheRestExchange::readResponse);
        } catch (ConnectTimeoutException timeout) {
            throw timeout;
        } catch (SocketTimeoutException timeout) {
            throw new ResponseTimeout(timeout);
        }
    }

    private static Response readResponse(ClassicHttpResponse response) throws IOException {
        var entity = response.getEntity();
        return new Response(response.getCode(), singleHeader(response, HttpHeaders.CONTENT_TYPE),
                singleHeader(response, CORRELATION_HEADER), singleHeader(response, HttpHeaders.LOCATION),
                entity == null ? new byte[0] : EntityUtils.toByteArray(entity));
    }

    private static String singleHeader(ClassicHttpResponse response, String name) {
        var headers = response.getHeaders(name);
        return headers.length == 1 ? headers[0].getValue() : null;
    }
}

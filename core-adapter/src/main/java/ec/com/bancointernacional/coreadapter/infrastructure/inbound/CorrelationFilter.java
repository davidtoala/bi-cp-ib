package ec.com.bancointernacional.coreadapter.infrastructure.inbound;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public final class CorrelationFilter extends OncePerRequestFilter {
    private static final Logger LOG = LoggerFactory.getLogger(CorrelationFilter.class);
    private static final String HEADER = "X-Correlation-Id";
    private static final String MDC_KEY = "correlationId";
    private static final String CONTEXT = CorrelationFilter.class.getName() + ".context";
    private static final String RESULT = CorrelationFilter.class.getName() + ".result";
    private static final Pattern LOG_CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long start = System.nanoTime();
        Correlation correlation = identify(Collections.list(request.getHeaders(HEADER)));
        request.setAttribute(CONTEXT, correlation);
        response.setHeader(HEADER, correlation.id());
        MDC.put(MDC_KEY, LOG_CONTROL.matcher(correlation.id()).replaceAll("_"));
        try {
            chain.doFilter(request, response);
        } finally {
            try {
                if (request.getAttribute(RESULT) instanceof String result) {
                    LOG.info("operation={} durationMs={} status={} result={}", operation(request.getMethod()),
                            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), response.getStatus(), result);
                }
            } finally {
                MDC.remove(MDC_KEY);
            }
        }
    }

    static Correlation correlation(HttpServletRequest request) {
        return (Correlation) request.getAttribute(CONTEXT);
    }

    static void result(HttpServletRequest request, String result) {
        request.setAttribute(RESULT, result);
    }

    private static Correlation identify(List<String> values) {
        if (values.size() == 1) {
            String value = values.getFirst();
            if (!value.isEmpty() && value.chars().allMatch(c -> c == '\t' || c >= 0x20 && c != 0x7F)) {
                return new Correlation(value, true);
            }
        }
        return new Correlation(UUID.randomUUID().toString(), values.isEmpty());
    }

    private static String operation(String method) {
        return switch (method) {
            case "POST" -> "executeTransfer";
            case "GET", "HEAD" -> "queryTransfers";
            default -> "transfers";
        };
    }

    record Correlation(String id, boolean valid) {
        String validatedId() {
            if (!valid) {
                throw new TransferInput.InvalidRequest();
            }
            return id;
        }
    }
}

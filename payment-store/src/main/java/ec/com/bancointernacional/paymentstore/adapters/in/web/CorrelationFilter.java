package ec.com.bancointernacional.paymentstore.adapters.in.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

import java.io.IOException;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
final class CorrelationFilter extends OncePerRequestFilter {
    static final String HEADER = "X-Correlation-Id";

    private static final Logger LOG = LoggerFactory.getLogger(CorrelationFilter.class);
    private static final String CONTEXT = CorrelationFilter.class.getName() + ".context";
    private static final String RESULT = CorrelationFilter.class.getName() + ".result";
    private static final Pattern NON_WHITESPACE = Pattern.compile("\\S");
    private static final Pattern LOG_CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long started = System.nanoTime();
        var context = identify(request);
        request.setAttribute(CONTEXT, context);
        response.setHeader(HEADER, context.id());
        try (var ignored = MDC.putCloseable("correlationId", LOG_CONTROL.matcher(context.id()).replaceAll("_"))) {
            try {
                chain.doFilter(request, response);
            } finally {
                Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
                Object result = request.getAttribute(RESULT);
                LOG.info("operation={} {} durationMs={} status={} result={}",
                        request.getMethod(), route == null ? "payment-store" : route,
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), response.getStatus(),
                        result == null ? response.getStatus() : result);
            }
        }
    }

    static Context context(HttpServletRequest request) {
        return (Context) request.getAttribute(CONTEXT);
    }

    static void recordProblem(HttpServletRequest request, String reasonCode) {
        request.setAttribute(RESULT, reasonCode);
    }

    private static Context identify(HttpServletRequest request) {
        var values = Collections.list(request.getHeaders(HEADER));
        if (values.size() == 1) {
            String value = values.getFirst();
            if (NON_WHITESPACE.matcher(value).find() && value.chars().allMatch(c -> c == '\t' || c >= 0x20 && c != 0x7f)) {
                return new Context(value, true);
            }
        }
        return new Context(UUID.randomUUID().toString(), values.isEmpty());
    }

    record Context(String id, boolean valid) {
        void validate() {
            if (!valid) {
                throw new PaymentInput.InvalidRequest();
            }
        }
    }
}

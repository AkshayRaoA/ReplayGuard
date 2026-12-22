package io.replayguard.engine;

import java.io.IOException;
import java.util.Collections;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public final class ControlKeyFilter extends OncePerRequestFilter {
    static final String HEADER = "X-ReplayGuard-Key";
    private final ControlKey key;

    public ControlKeyFilter(@Value("${rg.api-key:}") String configuredKey) {
        key = new ControlKey(configuredKey);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (key.enabled()) {
            response.setHeader("Cache-Control", "no-store");
            var values = Collections.list(request.getHeaders(HEADER));
            if (values.size() != 1 || !key.accepts(values.getFirst())) {
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.setContentType("application/json");
                response.getWriter().write("{\"error\":\"UNAUTHORIZED\"}");
                return;
            }
        }
        chain.doFilter(request, response);
    }
}

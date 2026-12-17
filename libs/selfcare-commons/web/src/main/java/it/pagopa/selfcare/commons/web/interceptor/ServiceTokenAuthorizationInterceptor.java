package it.pagopa.selfcare.commons.web.interceptor;

import it.pagopa.selfcare.commons.web.security.JwtAuthenticationToken;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/** Registered by BaseWebConfig alongside the other HandlerInterceptors. */
@Slf4j
@Component
public class ServiceTokenAuthorizationInterceptor implements HandlerInterceptor {

    private final Set<String> allowedOperations;
    private final boolean enforce;

    public ServiceTokenAuthorizationInterceptor(
            @Value("${selfcare.security.service-token.allowed-operations:}") Set<String> allowedOperations,
            @Value("${selfcare.security.service-token.enforce:false}") boolean enforce) {
        this.allowedOperations = allowedOperations;
        this.enforce = enforce;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if (allowedOperations.isEmpty() && !enforce) {
            return true;
        }
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwt)
                || !jwt.isAuthenticated() || !jwt.isServiceToken()) {
            return true;
        }
        String operation = handler instanceof HandlerMethod method ? method.getMethod().getName() : null;
        if (operation != null && allowedOperations.contains(operation)) {
            return true;
        }
        log.warn("Service token used on operation '{}' outside the allowlist (enforce={})",
                operation, enforce);
        if (!enforce) {
            return true;
        }
        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write(
                "{\"title\":\"Forbidden\",\"status\":403,\"detail\":\"Operation not allowed for service tokens\"}");
        return false;
    }
}

package it.pagopa.selfcare.commons.web.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import it.pagopa.selfcare.commons.web.interceptor.ServiceTokenAuthorizationInterceptor;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

class ServiceTokenAuthorizationInterceptorTest {

    @AfterEach
    void clearIdentity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void serviceIdentityCanOnlyInvokeAllowlistedHandler() throws Exception {
        authenticate(true);
        MockMvc mvc = mvc(true, Set.of("read"));
        mvc.perform(get("/read")).andExpect(status().isOk());
        mvc.perform(get("/support")).andExpect(status().isForbidden());
    }

    @Test
    void oldTechnicalTokensAndUserTokensAreNotRestricted() throws Exception {
        authenticate(false);
        mvc(true, Set.of("read")).perform(get("/support")).andExpect(status().isOk());
    }

    @Test
    void rolloutModeLogsButDoesNotBlockServiceCalls() throws Exception {
        authenticate(true);
        mvc(false, Set.of("read")).perform(get("/support")).andExpect(status().isOk());
    }

    @Test
    void enforcedEmptyAllowlistDeniesAllServiceCalls() throws Exception {
        authenticate(true);
        mvc(true, Set.of()).perform(get("/read")).andExpect(status().isForbidden());
    }

    private static void authenticate(boolean service) {
        JwtAuthenticationToken token =
                new JwtAuthenticationToken("verified", () -> "uid", List.of(), "AR");
        token.setServiceToken(service);
        SecurityContextHolder.getContext().setAuthentication(token);
    }

    private static MockMvc mvc(boolean enforce, Set<String> allowed) {
        return MockMvcBuilders.standaloneSetup(new Controller())
                .addInterceptors(new ServiceTokenAuthorizationInterceptor(allowed, enforce)).build();
    }

    @RestController
    static class Controller {
        @GetMapping("/read")
        public String read() {
            return "ok";
        }

        @GetMapping("/support")
        public String support() {
            return "ok";
        }
    }
}

package it.pagopa.selfcare.document.integrationTest;

import io.cucumber.java.en.Given;
import it.pagopa.selfcare.cucumber.utils.SharedStepData;
import it.pagopa.selfcare.cucumber.utils.TestDataProvider;
import it.pagopa.selfcare.cucumber.utils.TestJwtGenerator;
import it.pagopa.selfcare.cucumber.utils.model.JwtData;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.HashMap;

@ApplicationScoped
public class TenantSteps {

    private static final String NONE = "none";

    private final SharedStepData sharedStepData;
    private final TestDataProvider testDataProvider;
    private final TestJwtGenerator testJwtGenerator;

    public TenantSteps(SharedStepData sharedStepData, TestDataProvider testDataProvider, TestJwtGenerator testJwtGenerator) {
        this.sharedStepData = sharedStepData;
        this.testDataProvider = testDataProvider;
        this.testJwtGenerator = testJwtGenerator;
    }

    /** Use "none" to omit the tenant_id claim or the X-Tenant-Id header. */
    @Given("User {string} logs in with token tenant {string} and X-Tenant-Id header {string}")
    public void loginWithTenant(String username, String tokenTenant, String headerTenant) {
        JwtData template = testDataProvider.getTestData().getJwtData().stream()
                .filter(data -> data.getUsername().equals(username))
                .findFirst()
                .orElseThrow();
        JwtData jwtData = new JwtData();
        jwtData.setUsername(template.getUsername());
        jwtData.setJwtHeader(new HashMap<>(template.getJwtHeader()));
        jwtData.setJwtPayload(new HashMap<>(template.getJwtPayload()));
        if (NONE.equals(tokenTenant)) {
            jwtData.getJwtPayload().remove("tenant_id");
        } else {
            jwtData.getJwtPayload().put("tenant_id", tokenTenant);
        }
        sharedStepData.clear();
        sharedStepData.setToken(testJwtGenerator.generateToken(jwtData));
        sharedStepData.setTenantId(NONE.equals(headerTenant) ? null : headerTenant);
    }

    @Given("User {string} logs in for tenant {string}")
    public void loginForTenant(String username, String tenant) {
        loginWithTenant(username, tenant, tenant);
    }
}

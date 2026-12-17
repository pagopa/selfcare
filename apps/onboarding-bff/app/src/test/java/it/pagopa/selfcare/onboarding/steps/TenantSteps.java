package it.pagopa.selfcare.onboarding.steps;

import io.cucumber.java.en.Given;
import it.pagopa.selfcare.cucumber.utils.SharedStepData;
import it.pagopa.selfcare.cucumber.utils.TestDataProvider;
import it.pagopa.selfcare.cucumber.utils.TestJwtGenerator;
import it.pagopa.selfcare.cucumber.utils.model.JwtData;
import java.util.HashMap;
import java.util.Map;

public class TenantSteps {

  private final SharedStepData sharedStepData;
  private final TestDataProvider testDataProvider;
  private final TestJwtGenerator testJwtGenerator;

  public TenantSteps(
      SharedStepData sharedStepData,
      TestDataProvider testDataProvider,
      TestJwtGenerator testJwtGenerator) {
    this.sharedStepData = sharedStepData;
    this.testDataProvider = testDataProvider;
    this.testJwtGenerator = testJwtGenerator;
  }

  @Given("User login with username {string} and password {string} on tenant {string}")
  public void loginOnTenant(String username, String password, String tenant) {
    sharedStepData.clear();
    JwtData base =
        testDataProvider.getTestData().getJwtData().stream()
            .filter(d -> d.getUsername().equals(username) && d.getPassword().equals(password))
            .findFirst()
            .orElseThrow();
    Map<String, Object> payload = new HashMap<>(base.getJwtPayload());
    payload.put("tenant_id", tenant);
    JwtData data = new JwtData();
    data.setUsername(base.getUsername());
    data.setPassword(base.getPassword());
    data.setJwtHeader(base.getJwtHeader());
    data.setJwtPayload(payload);
    sharedStepData.setToken(testJwtGenerator.generateToken(data));
    sharedStepData.setTenantId(tenant);
  }

  @Given("The X-Tenant-Id header is {string}")
  public void overrideTenantHeader(String tenant) {
    sharedStepData.setTenantId(tenant);
  }
}

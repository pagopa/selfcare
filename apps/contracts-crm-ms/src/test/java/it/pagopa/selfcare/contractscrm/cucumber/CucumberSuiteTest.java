package it.pagopa.selfcare.contractscrm.cucumber;

import io.quarkiverse.cucumber.CucumberOptions;
import io.quarkiverse.cucumber.CucumberQuarkusTest;
import io.quarkus.test.common.QuarkusTestResource;

@QuarkusTestResource(value = DelegationTestResource.class, restrictToAnnotatedClass = true)
@CucumberOptions(
    features = "src/test/resources/features",
    glue = "it.pagopa.selfcare.contractscrm.cucumber.steps",
    plugin = {"pretty", "html:target/cucumber-report/cucumber.html", "json:target/cucumber-report/cucumber.json"})
public class CucumberSuiteTest extends CucumberQuarkusTest {}

package it.pagopa.selfcare.onboarding.worker.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.common.WorkflowType;
import it.pagopa.selfcare.onboarding.dto.UserMail;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.entity.UserRequester;
import it.pagopa.selfcare.onboarding.service.ContractService;
import it.pagopa.selfcare.onboarding.worker.execution.PinnedPlan;
import it.pagopa.selfcare.onboarding.worker.support.WorkerTest;
import it.pagopa.selfcare.workflow.definition.StepCode;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinitionJson;
import it.pagopa.selfcare.workflow.definition.WorkflowFamily;
import it.pagopa.selfcare.workflow.execution.CommandEvent;
import it.pagopa.selfcare.workflow.execution.WorkflowIds;
import it.pagopa.selfcare.workflow.plan.BundledDefinitions;
import it.pagopa.selfcare.workflow.plan.JavaWorkflowPlans;
import it.pagopa.selfcare.workflow.plan.PlanSource;
import jakarta.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.invocation.Invocation;
import org.openapi.quarkus.core_json.model.DelegationResponse;
import org.openapi.quarkus.document_json.model.DocumentResponse;
import org.openapi.quarkus.product_json.model.ContractTemplateConfig;
import org.openapi.quarkus.product_json.model.ContractType;
import org.openapi.quarkus.product_json.model.InstitutionType;
import org.openapi.quarkus.product_json.model.ManagingInstitution;
import org.openapi.quarkus.product_json.model.OnboardingType;
import org.openapi.quarkus.product_json.model.ProductResponse;
import org.openapi.quarkus.product_json.model.SigningConfiguration;

/**
 * Every family goes from its first command to {@code COMPLETED}. The order of the steps is compared
 * with the Function in its own tests: here each step has to call what the Function activity calls.
 */
@QuarkusTest
class WorkflowFamiliesTest extends WorkerTest {

  private static final Set<String> READS = Set.of("getDocumentByOnboardingId");

  @InjectMock ContractService contractService;

  private final DocumentResponse document = new DocumentResponse();

  @BeforeEach
  void answers() {
    document.setProductId(PRODUCT);
    when(documentService.getDocumentByOnboardingId(ID)).thenReturn(document);
    when(documentService.uploadAggregatesCsv(any())).thenReturn(Response.ok().build());
    when(productService.getValidProduct(PRODUCT)).thenReturn(product());
    when(userService.findEmailByInstitutionAndProducts("managing", List.of(PRODUCT)))
        .thenReturn(List.of(new UserMail("user-3", "mail-3")));
    when(completionService.createInstitutionAndPersistInstitutionId(any()))
        .thenReturn("institution");
    when(completionService.createDelegation(any())).thenReturn("delegation");
    when(completionService.retrieveAggregates(any()))
        .thenReturn(List.of(new DelegationResponse()));
  }

  static Stream<Arguments> everyFamilyWithBothPlans() {
    return Stream.of(WorkflowFamily.values())
        .flatMap(
            family -> Stream.of(PlanSource.values()).map(source -> Arguments.of(family, source)));
  }

  @ParameterizedTest
  @MethodSource("everyFamilyWithBothPlans")
  void everyStepCallsTheServicesOfTheFunctionActivity(WorkflowFamily family, PlanSource source) {
    String definitionId = JavaWorkflowPlans.definitionId(family);
    when(definitionApi.getWorkflowDefinition(definitionId, JavaWorkflowPlans.VERSION))
        .thenReturn(WorkflowDefinitionJson.write(BundledDefinitions.load(TENANT, family)));
    accept(
        onboarding(family),
        new PinnedPlan(source.name(), definitionId, JavaWorkflowPlans.VERSION),
        family.requiresProcessingRequested()
            ? CommandEvent.PROCESSING_REQUESTED
            : CommandEvent.REQUEST_SUBMITTED);
    runAll();
    int signatures = 0;
    while (isWaiting() && signatures < 3) {
      if ("TOBEVALIDATED".equals(status())) {
        collections
            .onboardings()
            .updateOne(Filters.eq("_id", ID), Updates.set("processedByUserUid", "operator"));
        acceptNext(
            WorkflowIds.commandId(ID, CommandEvent.APPROVAL_RECORDED),
            CommandEvent.APPROVAL_RECORDED);
      } else {
        signatures++;
        document.setSigningStep(signatures);
        acceptNext(
            WorkflowIds.signatureCommandId(ID, signatures), CommandEvent.SIGNATURE_RECORDED);
      }
      runAll();
    }

    assertEquals("COMPLETED", status());
    assertEquals(
        executedSteps().stream().flatMap(WorkflowFamiliesTest::callsOfTheActivity).toList(),
        calls());
  }

  private static Stream<String> callsOfTheActivity(StepCode step) {
    return switch (step) {
      case CREATE_AGGREGATES_CSV ->
          Stream.of("requestUploadAggregatesCsv", "uploadAggregatesCsv");
      case BUILD_ATTACHMENTS -> Stream.of("createAttachment", "saveTokenWithAttachment");
      case BUILD_CONTRACT -> Stream.of("createContract");
      case SAVE_TOKEN_WITH_CONTRACT -> Stream.of("saveTokenWithContract");
      case SEND_CONTRACT_MAIL -> Stream.of("sendMailRegistrationForContract");
      case SEND_APPROVED_REGISTRATION_MAIL ->
          Stream.of("sendMailRegistrationForContractWhenApprove");
      case SEND_REGISTRATION_RECEIPT -> Stream.of("sendMailRegistration");
      case SEND_APPROVAL_REQUEST -> Stream.of("sendMailOnboardingApprove");
      case SEND_PT_APPROVAL_REQUEST -> Stream.of("sendMailRegistrationApprove");
      case NOTIFY_USERS ->
          Stream.of("sendMailRegistrationForUser", "sendMailRegistrationForUser");
      case NOTIFY_REQUESTER_IF_PRESENT -> Stream.of("sendMailRegistrationForUserRequester");
      case NOTIFY_MANAGING_INSTITUTION -> Stream.of("sendMailManagingInstitution");
      case SEND_COMPLETION_MAIL -> Stream.of("sendCompletedEmail");
      case CREATE_INSTITUTION -> Stream.of("createInstitutionAndPersistInstitutionId");
      case RESOLVE_AGGREGATOR_INSTITUTION -> Stream.of("resolveAggregatorInstitutionId");
      case CREATE_ONBOARDING -> Stream.of("persistOnboarding");
      case CREATE_DELEGATION -> Stream.of("createDelegation");
      case CREATE_USERS -> Stream.of("persistUsers");
      case CREATE_AGGREGATE_USERS -> Stream.of("retrieveAggregates", "persistUsers");
      case SYNC_PRODUCT_USERS -> Stream.of("syncProductUsers");
      // The onboardings of this test have no aggregates: see AggregateActivitiesTest
      case PROCESS_AGGREGATES -> Stream.empty();
      case CREATE_TEST_PRODUCT_ONBOARDINGS -> Stream.of("persistOnboarding", "persistUsers");
      case STORE_ACTIVATED_AT -> Stream.of("persistActivatedAt");
      case UPDATE_EXPIRY -> Stream.of("updateOnboardingExpiringDate");
      case ACTIVATE_CONTRACT -> Stream.of("activateContract");
      case CLEAR_CONTRACT_UPDATE_FLAG -> Stream.of("clearContractUpdateRequired");
      case OVERRIDE_PENDING_ONBOARDINGS -> Stream.of("overridePendingOnboardings");
      case SEND_REJECTION_MAIL -> throw new IllegalArgumentException("Not allowed in a plan");
    };
  }

  private List<StepCode> executedSteps() {
    List<StepCode> steps = new ArrayList<>();
    collections
        .executions()
        .find(Filters.eq("onboardingId", ID))
        .sort(Sorts.ascending("createdAt"))
        .forEach(
            execution ->
                execution
                    .get("transition", Document.class)
                    .getList("steps", Document.class)
                    .forEach(step -> steps.add(StepCode.valueOf(step.getString("step")))));
    return steps;
  }

  private List<String> calls() {
    return Stream.of(completionService, onboardingService, contractService, documentService)
        .flatMap(service -> mockingDetails(service).getInvocations().stream())
        .sorted(Comparator.comparing(Invocation::getSequenceNumber))
        .map(invocation -> invocation.getMethod().getName())
        .filter(method -> !READS.contains(method))
        .toList();
  }

  private boolean isWaiting() {
    return List.of("TOBEVALIDATED", "PENDING", "PENDING_IN_REVIEW").contains(status());
  }

  private String status() {
    return storedOnboarding(ID).getString("status");
  }

  private static Onboarding onboarding(WorkflowFamily family) {
    Onboarding onboarding =
        onboarding(
            ID,
            WorkflowType.valueOf(family.name()),
            family.requiresProcessingRequested()
                ? OnboardingStatus.PENDING
                : OnboardingStatus.REQUEST);
    onboarding.getInstitution().setId("institution");
    onboarding.setUserRequester(new UserRequester());
    onboarding.getUserRequester().setUserMailUuid("mail");
    onboarding.setTestEnvProductIds(List.of("prod-coll"));
    onboarding.setSendMailForImport(true);
    return onboarding;
  }

  /** Three signatures, the last one from a managing institution, and one attachment. */
  private static ProductResponse product() {
    ManagingInstitution managingInstitution = new ManagingInstitution();
    managingInstitution.setInstitutionId("managing");
    managingInstitution.setSigningStep(3);
    SigningConfiguration signing = new SigningConfiguration();
    signing.setRequiredSignatures(3);
    ContractTemplateConfig attachment = new ContractTemplateConfig();
    attachment.setOnboardingType(OnboardingType.INSTITUTION);
    attachment.setContractType(ContractType.ATTACHMENT);
    attachment.setInstitutionType(InstitutionType.PA);
    attachment.setPath("attachment.html");
    attachment.setWorkflowType(
        List.of(org.openapi.quarkus.product_json.model.WorkflowType.FOR_APPROVE_GPU));
    attachment.setWorkflowState("REQUEST");
    ProductResponse product = new ProductResponse();
    product.setManagingInstitutions(List.of(managingInstitution));
    product.setSigningConfiguration(signing);
    product.setContracts(List.of(attachment));
    return product;
  }
}

package it.pagopa.selfcare.onboarding.worker.support;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import io.quarkus.test.InjectMock;
import io.quarkus.test.common.QuarkusTestResource;
import it.pagopa.selfcare.onboarding.common.InstitutionType;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.common.PartyRole;
import it.pagopa.selfcare.onboarding.common.WorkflowType;
import it.pagopa.selfcare.onboarding.context.TenantContext;
import it.pagopa.selfcare.onboarding.entity.Institution;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.entity.User;
import it.pagopa.selfcare.onboarding.service.CompletionService;
import it.pagopa.selfcare.onboarding.service.DocumentService;
import it.pagopa.selfcare.onboarding.service.OnboardingService;
import it.pagopa.selfcare.onboarding.service.ProductService;
import it.pagopa.selfcare.onboarding.service.UserService;
import it.pagopa.selfcare.onboarding.worker.client.WorkflowDefinitionApi;
import it.pagopa.selfcare.onboarding.worker.engine.ExecutionRunner;
import it.pagopa.selfcare.onboarding.worker.execution.Command;
import it.pagopa.selfcare.onboarding.worker.execution.Execution;
import it.pagopa.selfcare.onboarding.worker.execution.ExecutionStore;
import it.pagopa.selfcare.onboarding.worker.execution.OnboardingStore;
import it.pagopa.selfcare.onboarding.worker.execution.PinnedPlan;
import it.pagopa.selfcare.onboarding.worker.execution.TenantCollections;
import it.pagopa.selfcare.workflow.definition.WorkflowFamily;
import it.pagopa.selfcare.workflow.execution.CommandEvent;
import it.pagopa.selfcare.workflow.execution.CommandState;
import it.pagopa.selfcare.workflow.execution.WorkflowIds;
import it.pagopa.selfcare.workflow.plan.JavaWorkflowPlans;
import it.pagopa.selfcare.workflow.plan.PlanSource;
import jakarta.inject.Inject;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.bson.Document;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/**
 * Worker on a real MongoDB. Only the calls to other services are replaced. The polling is paused:
 * the tests claim and run one execution at a time.
 */
@QuarkusTestResource(MongoTestResource.class)
public abstract class WorkerTest {

  protected static final String TENANT = "PNPG";
  protected static final String ID = "onboarding-1";
  protected static final String PRODUCT = "prod-pn-pg";
  protected static final Duration LEASE = Duration.ofSeconds(60);

  @Inject protected ExecutionStore executions;
  @Inject protected OnboardingStore onboardings;
  @Inject protected ExecutionRunner runner;
  @Inject protected TenantCollections collections;

  @InjectMock protected CompletionService completionService;
  @InjectMock protected OnboardingService onboardingService;
  @InjectMock protected DocumentService documentService;
  @InjectMock protected ProductService productService;
  @InjectMock protected UserService userService;
  @InjectMock @RestClient protected WorkflowDefinitionApi definitionApi;

  private TenantContext.Scope tenant;

  @BeforeEach
  void cleanDatabases() {
    for (String tenantId : List.of("AR", "PNPG")) {
      try (TenantContext.Scope ignored = TenantContext.open(tenantId)) {
        collections.executions().deleteMany(new Document());
        collections.onboardings().deleteMany(new Document());
      }
    }
    tenant = TenantContext.open(TENANT);
    when(onboardingService.sendMailRegistrationForUser(any())).thenReturn(true);
    when(onboardingService.sendMailRegistrationForUserRequester(any())).thenReturn(true);
    when(onboardingService.sendMailManagingInstitution(any())).thenReturn(true);
  }

  @AfterEach
  void closeTenant() {
    tenant.close();
  }

  protected static Onboarding onboarding(String id, WorkflowType type, OnboardingStatus status) {
    Institution institution = new Institution();
    institution.setInstitutionType(InstitutionType.PA);
    institution.setDescription("Institution");
    institution.setTaxCode("tax-code");
    Onboarding onboarding = new Onboarding();
    onboarding.setId(id);
    onboarding.setTenantId(TENANT);
    onboarding.setProductId(PRODUCT);
    onboarding.setWorkflowType(type);
    onboarding.setStatus(status);
    onboarding.setInstitution(institution);
    onboarding.setUsers(List.of(user("user-1"), user("user-2")));
    return onboarding;
  }

  protected static User user(String id) {
    User user = new User();
    user.setId(id);
    user.setRole(PartyRole.MANAGER);
    return user;
  }

  protected static PinnedPlan javaPlan(WorkflowType type) {
    return new PinnedPlan(
        PlanSource.JAVA.name(),
        JavaWorkflowPlans.definitionId(WorkflowFamily.valueOf(type.name())),
        JavaWorkflowPlans.VERSION);
  }

  protected static Command command(Onboarding onboarding, CommandEvent event) {
    return command(onboarding, event, CommandState.READY, Instant.now());
  }

  protected static Command command(
      Onboarding onboarding, CommandEvent event, CommandState state, Instant recordedAt) {
    String commandId =
        event == CommandEvent.SIGNATURE_RECORDED
            ? WorkflowIds.signatureCommandId(onboarding.getId(), 1)
            : WorkflowIds.commandId(onboarding.getId(), event);
    return new Command(
        commandId,
        event.name(),
        state.name(),
        0,
        onboarding.getStatus().name(),
        "correlation",
        recordedAt.truncatedTo(ChronoUnit.MILLIS));
  }

  /** Same documents that onboarding-ms writes when it accepts a command. */
  protected Command accept(Onboarding onboarding, CommandEvent event) {
    return accept(onboarding, javaPlan(onboarding.getWorkflowType()), event);
  }

  protected Command accept(Onboarding onboarding, PinnedPlan plan, CommandEvent event) {
    Command command = command(onboarding, event);
    onboardings.insertAssigned(onboarding, plan, command);
    executions.enqueue(onboarding.getId(), command, Instant.now());
    return command;
  }

  /** Same change that onboarding-ms makes when a stored onboarding receives its next command. */
  protected Command acceptNext(String commandId, CommandEvent event) {
    Document onboarding = storedOnboarding(ID);
    Command command =
        new Command(
            commandId,
            event.name(),
            CommandState.READY.name(),
            onboarding.getLong("revision"),
            onboarding.getString("status"),
            "correlation",
            Instant.now().truncatedTo(ChronoUnit.MILLIS));
    collections
        .onboardings()
        .updateOne(
            Filters.eq("_id", ID),
            Updates.set(
                "pendingCommand",
                new Document("schemaVersion", 1)
                    .append("commandId", command.id())
                    .append("event", command.event())
                    .append("state", command.state())
                    .append("expectedRevision", command.expectedRevision())
                    .append("recordedStatus", command.recordedStatus())
                    .append("correlationId", command.correlationId())
                    .append("recordedAt", command.recordedAt())));
    executions.enqueue(ID, command, Instant.now());
    return command;
  }

  protected Optional<Execution> claim() {
    return executions.claim("worker", Instant.now(), LEASE);
  }

  /** Claimed by a worker that stopped without giving it back. */
  protected Execution claimByStoppedWorker() {
    return executions
        .claim("stopped-worker", Instant.now(), Duration.ofSeconds(-1))
        .orElseThrow();
  }

  /** The current run can no longer write, as if its process had ended. */
  protected void stopWorkerOf(Execution execution) {
    collections
        .executions()
        .updateOne(
            Filters.eq("_id", execution.id()),
            Updates.combine(
                Updates.set("leaseOwner", "nobody"),
                Updates.set("nextAttemptAt", Instant.now().minusSeconds(1))));
  }

  protected void runOnce() {
    runner.run(claim().orElseThrow(), () -> false);
  }

  /** Runs what is due until nothing is left. */
  protected void runAll() {
    for (int count = 0; count < 500; count++) {
      Optional<Execution> execution = claim();
      if (execution.isEmpty()) {
        return;
      }
      runner.run(execution.get(), () -> false);
    }
    throw new AssertionError("The queue never ends");
  }

  protected Document storedOnboarding(String id) {
    return collections.onboardings().find(Filters.eq("_id", id)).first();
  }

  protected Document storedExecution(Command command) {
    return storedExecution(ID, command.id());
  }

  protected Document storedExecution(String onboardingId, String commandId) {
    return collections
        .executions()
        .find(Filters.eq("_id", WorkflowIds.executionId(TENANT, onboardingId, commandId)))
        .first();
  }

  protected static <T> T inTenant(String tenantId, Supplier<T> action) {
    try (TenantContext.Scope ignored = TenantContext.open(tenantId)) {
      return action.get();
    }
  }
}

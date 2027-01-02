package it.pagopa.selfcare.onboarding.worker.activity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import io.quarkus.test.junit.QuarkusTest;
import it.pagopa.selfcare.onboarding.common.OnboardingStatus;
import it.pagopa.selfcare.onboarding.common.WorkflowType;
import it.pagopa.selfcare.onboarding.entity.AggregateInstitution;
import it.pagopa.selfcare.onboarding.entity.Onboarding;
import it.pagopa.selfcare.onboarding.exception.GenericOnboardingException;
import it.pagopa.selfcare.onboarding.exception.NonRetryableRestClientException;
import it.pagopa.selfcare.onboarding.worker.client.WorkflowBinding;
import it.pagopa.selfcare.onboarding.worker.execution.Command;
import it.pagopa.selfcare.onboarding.worker.execution.Execution;
import it.pagopa.selfcare.onboarding.worker.support.WorkerTest;
import it.pagopa.selfcare.workflow.definition.StepCode;
import it.pagopa.selfcare.workflow.definition.WorkflowDefinitionJson;
import it.pagopa.selfcare.workflow.definition.WorkflowFamily;
import it.pagopa.selfcare.workflow.execution.CommandEvent;
import it.pagopa.selfcare.workflow.execution.WorkflowIds;
import it.pagopa.selfcare.workflow.plan.BundledDefinitions;
import jakarta.ws.rs.InternalServerErrorException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.core.Response;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatcher;
import org.mockito.Mockito;

@QuarkusTest
class AggregateActivitiesTest extends WorkerTest {

  @BeforeEach
  void answers() {
    Mockito.doAnswer(
            invocation -> {
              invocation.<Onboarding>getArgument(0).getInstitution().setId("aggregator");
              return null;
            })
        .when(completionService)
        .resolveAggregatorInstitutionId(any());
    when(completionService.createInstitutionAndPersistInstitutionId(any()))
        .thenReturn("institution");
    when(completionService.createDelegation(any())).thenReturn("delegation");
    when(completionService.existsDelegation(any())).thenReturn("false");
    when(definitionApi.getWorkflowBinding(anyString(), anyString()))
        .thenThrow(new NotFoundException());
  }

  @Test
  void processAggregates_startsTheChildrenInBatchesAndWaitsForThem() {
    Command command = acceptAggregator(7);

    runOnce();

    assertEquals(5, children().size());
    assertEquals("WAITING_CHILDREN", storedExecution(command).getString("status"));
    assertEquals("PENDING", storedOnboarding(ID).getString("status"));
    runAll();

    assertEquals("COMPLETED", storedOnboarding(ID).getString("status"));
    assertEquals(7, children().size());
    for (Document child : children()) {
      assertEquals("COMPLETED", child.getString("status"));
      assertEquals("WORKER", child.getString("engine"));
      assertEquals(TENANT, child.getString("tenantId"));
      assertEquals(ID, child.getString("referenceOnboardingId"));
    }
    assertProgress(command, 7, 0, 0);
    verify(completionService, times(7)).createDelegation(any());
  }

  @Test
  void processAggregates_doesNotCreateAChildAgainAfterAStop() {
    Command command = acceptAggregator(1);
    Execution first = claimByStoppedWorker();
    // The child is stored, then the process ends before it can write it in the progress.
    when(completionService.existsDelegation(any()))
        .thenAnswer(
            invocation -> {
              stopWorkerOf(first);
              return "false";
            });

    runner.run(first, () -> false);
    assertEquals(1, children().size());
    assertEquals("RUNNING", storedExecution(command).getString("status"));
    runAll();

    verify(completionService, times(1)).existsDelegation(any());
    assertEquals(1, children().size());
    assertEquals("COMPLETED", storedOnboarding(ID).getString("status"));
    assertProgress(command, 1, 0, 0);
  }

  @Test
  void processAggregates_addsTheExecutionMissingAfterAStop() {
    Command command = acceptAggregator(1);
    Onboarding child =
        onboarding(childId(0), WorkflowType.CONFIRMATION_AGGREGATE, OnboardingStatus.PENDING);
    onboardings.insertAssigned(
        child,
        javaPlan(WorkflowType.CONFIRMATION_AGGREGATE),
        command(child, CommandEvent.PROCESSING_REQUESTED));

    runAll();

    assertEquals("COMPLETED", storedOnboarding(childId(0)).getString("status"));
    assertEquals("COMPLETED", storedOnboarding(ID).getString("status"));
    assertProgress(command, 1, 0, 0);
  }

  @Test
  void processAggregates_skipsWhatIsAlreadyDelegated() {
    Command command = acceptAggregator(2);
    doReturn("true").when(completionService).existsDelegation(any());

    runAll();

    assertTrue(children().isEmpty());
    assertEquals("COMPLETED", storedOnboarding(ID).getString("status"));
    assertProgress(command, 0, 0, 2);
  }

  @Test
  void processAggregates_skipsAnAggregateWhoseDelegationCannotBeChecked() {
    Command command = acceptAggregator(1);
    doThrow(new GenericOnboardingException("not available"))
        .when(completionService)
        .existsDelegation(any());

    runAll();

    verify(completionService, times(5)).existsDelegation(any());
    assertTrue(children().isEmpty());
    assertEquals("COMPLETED", storedOnboarding(ID).getString("status"));
    assertProgress(command, 0, 0, 1);
  }

  @Test
  void processAggregates_completesAlsoWhenAnAggregateFails() {
    Command command = acceptAggregator(3);
    doThrow(new NonRetryableRestClientException("refused", Response.status(400).build()))
        .when(completionService)
        .createInstitutionAndPersistInstitutionId(Mockito.argThat(hasTaxCode(taxCode(1))));

    runAll();

    assertEquals("FAILED", storedOnboarding(childId(1)).getString("status"));
    assertEquals("COMPLETED", storedOnboarding(ID).getString("status"));
    assertProgress(command, 2, 1, 0);
    assertEquals(List.of(1), progress(command).getList("failures", Integer.class));
  }

  @Test
  void processAggregates_givesUpOnAnAggregateThatCannotBeStarted() {
    Command command = acceptAggregator(1);
    doThrow(new InternalServerErrorException())
        .when(definitionApi)
        .getWorkflowBinding(anyString(), anyString());

    runAll();

    verify(definitionApi, times(5)).getWorkflowBinding(PRODUCT, "CONFIRMATION_AGGREGATE");
    assertTrue(children().isEmpty());
    assertEquals("COMPLETED", storedOnboarding(ID).getString("status"));
    assertProgress(command, 0, 1, 0);
  }

  @Test
  void processAggregates_doesNotWaitForeverForAChild() {
    Command command = acceptAggregator(1);
    runOnce();
    collections.executions().deleteOne(Filters.eq("onboardingId", childId(0)));
    collections
        .executions()
        .updateOne(
            Filters.eq("onboardingId", ID),
            Updates.set(
                "steps.PROCESS_AGGREGATES.progress.batchStartedAt",
                Instant.now().minus(Duration.ofHours(25))));

    runAll();

    assertEquals("COMPLETED", storedOnboarding(ID).getString("status"));
    assertProgress(command, 0, 1, 0);
  }

  @Test
  void processAggregates_usesTheActiveDefinitionOfTheProductForTheChildren() {
    acceptAggregator(1);
    doReturn(new WorkflowBinding("confirmation-aggregate", 1))
        .when(definitionApi)
        .getWorkflowBinding(PRODUCT, "CONFIRMATION_AGGREGATE");
    when(definitionApi.getWorkflowDefinition("confirmation-aggregate", 1))
        .thenReturn(
            WorkflowDefinitionJson.write(
                BundledDefinitions.load(TENANT, WorkflowFamily.CONFIRMATION_AGGREGATE)));

    runAll();

    Document child = storedOnboarding(childId(0));
    assertEquals("DECLARATIVE", child.getString("planSource"));
    assertEquals("COMPLETED", child.getString("status"));
  }

  @Test
  void processAggregates_stopsWhenTheAggregatorIsClosed() {
    Command command = acceptAggregator(7);
    runOnce();
    collections
        .onboardings()
        .updateOne(
            Filters.eq("_id", ID),
            Updates.combine(
                Updates.set("status", "DELETED"),
                Updates.inc("revision", 1L),
                Updates.unset("pendingCommand")));

    runAll();

    assertEquals("DELETED", storedOnboarding(ID).getString("status"));
    assertEquals("SUPERSEDED", storedExecution(command).getString("status"));
    assertEquals(5, children().size());
  }

  private Command acceptAggregator(int aggregates) {
    Onboarding onboarding =
        onboarding(
            ID, WorkflowType.INCREMENT_REGISTRATION_AGGREGATOR, OnboardingStatus.PENDING);
    onboarding.setAggregates(
        IntStream.range(0, aggregates).mapToObj(AggregateActivitiesTest::aggregate).toList());
    return accept(onboarding, CommandEvent.PROCESSING_REQUESTED);
  }

  private static AggregateInstitution aggregate(int index) {
    AggregateInstitution aggregate = new AggregateInstitution();
    aggregate.setTaxCode(taxCode(index));
    aggregate.setDescription("Aggregate " + index);
    aggregate.setUsers(List.of(user("user-3")));
    return aggregate;
  }

  private static String taxCode(int index) {
    return "aggregate-" + index;
  }

  private static String childId(int index) {
    return WorkflowIds.childOnboardingId(ID, taxCode(index), null);
  }

  private static ArgumentMatcher<Onboarding> hasTaxCode(String taxCode) {
    return onboarding ->
        onboarding != null && taxCode.equals(onboarding.getInstitution().getTaxCode());
  }

  private List<Document> children() {
    return collections
        .onboardings()
        .find(Filters.eq("workflowType", "CONFIRMATION_AGGREGATE"))
        .into(new ArrayList<>());
  }

  private Document progress(Command command) {
    return storedExecution(command)
        .get("steps", Document.class)
        .get(StepCode.PROCESS_AGGREGATES.name(), Document.class)
        .get("progress", Document.class);
  }

  private void assertProgress(Command command, int succeeded, int failed, int skipped) {
    Document progress = progress(command);
    assertEquals(succeeded, progress.getInteger("succeeded", 0));
    assertEquals(failed, progress.getInteger("failed", 0));
    assertEquals(skipped, progress.getInteger("skipped", 0));
    assertTrue(progress.getList("batch", Document.class).isEmpty());
    assertFalse(progress.containsKey("batchStartedAt"));
  }
}

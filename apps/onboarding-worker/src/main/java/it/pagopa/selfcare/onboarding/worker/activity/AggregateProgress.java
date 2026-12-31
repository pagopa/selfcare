package it.pagopa.selfcare.onboarding.worker.activity;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.bson.Document;

/**
 * Progress of an aggregator: the position in its list and the batch being processed. It only holds
 * positions, generated IDs and counters, so its size does not depend on the number of aggregates.
 */
final class AggregateProgress {

  enum State {
    NEW,
    STARTED,
    SUCCEEDED,
    FAILED,
    SKIPPED;

    boolean isOpen() {
      return this == NEW || this == STARTED;
    }
  }

  private static final String CURSOR = "cursor";
  private static final String BATCH = "batch";
  private static final String BATCH_STARTED_AT = "batchStartedAt";
  private static final String NEXT_BATCH_AT = "nextBatchAt";
  private static final String FAILURES = "failures";
  private static final int MAX_FAILURES = 100;

  private final Document document;

  AggregateProgress(Document document) {
    this.document = document;
    List<Document> batch = new ArrayList<>();
    document
        .getList(BATCH, Document.class, List.of())
        .forEach(entry -> batch.add(new Document(entry)));
    document.put(BATCH, batch);
  }

  Document document() {
    return document;
  }

  /** Aggregates already put in a batch. */
  int cursor() {
    return document.getInteger(CURSOR, 0);
  }

  int count(State state) {
    return document.getInteger(counter(state), 0);
  }

  List<Entry> batch() {
    return document.getList(BATCH, Document.class).stream().map(Entry::new).toList();
  }

  Stream<Entry> open() {
    return batch().stream().filter(entry -> entry.state().isOpen());
  }

  Instant batchStartedAt() {
    return instant(document, BATCH_STARTED_AT);
  }

  boolean mustWaitForNextBatch(Instant now) {
    Instant nextBatchAt = nextBatchAt();
    return nextBatchAt != null && nextBatchAt.isAfter(now);
  }

  Instant nextBatchAt() {
    return instant(document, NEXT_BATCH_AT);
  }

  void openBatch(int size, Instant now) {
    List<Document> batch = document.getList(BATCH, Document.class);
    int cursor = cursor();
    for (int index = cursor; index < cursor + size; index++) {
      batch.add(new Entry(new Document(Entry.INDEX, index)).state(State.NEW).document);
    }
    document.append(CURSOR, cursor + size).append(BATCH_STARTED_AT, now);
    document.remove(NEXT_BATCH_AT);
  }

  void closeBatch(Instant nextBatchAt) {
    List<Integer> failures = new ArrayList<>(document.getList(FAILURES, Integer.class, List.of()));
    for (Entry entry : batch()) {
      String counter = counter(entry.state());
      document.append(counter, document.getInteger(counter, 0) + 1);
      if (entry.state() == State.FAILED && failures.size() < MAX_FAILURES) {
        failures.add(entry.index());
      }
    }
    document
        .append(FAILURES, failures)
        .append(BATCH, new ArrayList<>())
        .append(NEXT_BATCH_AT, nextBatchAt);
    document.remove(BATCH_STARTED_AT);
  }

  private static String counter(State state) {
    return state.name().toLowerCase(Locale.ROOT);
  }

  /** The value is a Date when it comes from the database, an Instant when it was just set. */
  private static Instant instant(Document document, String field) {
    Object value = document.get(field);
    return value instanceof Date date ? date.toInstant() : (Instant) value;
  }

  /** One aggregate of the current batch. */
  static final class Entry {

    private static final String INDEX = "index";
    private static final String STATE = "state";
    private static final String CHILD_ID = "childId";
    private static final String ATTEMPTS = "attempts";
    private static final String RETRY_AT = "retryAt";

    private final Document document;

    private Entry(Document document) {
      this.document = document;
    }

    int index() {
      return document.getInteger(INDEX);
    }

    State state() {
      return State.valueOf(document.getString(STATE));
    }

    Entry state(State state) {
      document.append(STATE, state.name());
      return this;
    }

    String childId() {
      return document.getString(CHILD_ID);
    }

    Entry childId(String childId) {
      document.append(CHILD_ID, childId);
      return this;
    }

    int attempts() {
      return document.getInteger(ATTEMPTS, 0);
    }

    boolean isDue(Instant now) {
      Instant retryAt = instant(document, RETRY_AT);
      return retryAt == null || !retryAt.isAfter(now);
    }

    void retryAt(Instant retryAt) {
      document.append(ATTEMPTS, attempts() + 1).append(RETRY_AT, retryAt);
    }
  }
}

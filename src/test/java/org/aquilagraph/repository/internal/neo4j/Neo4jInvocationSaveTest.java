package org.aquilagraph.repository.internal.neo4j;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.aquilagraph.application.CommitKnowledge;
import org.aquilagraph.application.RepositoryOperationContext;
import org.aquilagraph.repository.neo4j.Neo4jConnectionSettings;
import org.aquilagraph.repository.neo4j.Neo4jRepositoryOperationException;
import org.aquilagraph.repository.neo4j.Neo4jRepositoryPhase;
import org.aquilagraph.source.api.AstCompletion;
import org.aquilagraph.source.api.AstOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Neo4jInvocationSaveTest {
  @TempDir Path directory;

  @Test
  void givenPartialOrForeignInvocationAst_whenSavingThroughFreshOperations_thenValidationPrecedesMappingAndStorage() throws IOException {
    // Arrange
    var incomplete = produceInvocation("this.()");
    var complete = produceInvocation("this.use()");
    var requested = RepositoryOperationContext.saveAst(incomplete.result().orElseThrow().identity());
    assertEquals(AstCompletion.INCOMPLETE, incomplete.completion());
    assertEquals(AstCompletion.COMPLETE, complete.completion());
    assertNotEquals(requested, RepositoryOperationContext.saveAst(complete.result().orElseThrow().identity()));
    for (var supplied : List.of(incomplete, complete)) {
      var backend = new AstRepositoryDriverStub();
      var mapped = new ArrayList<AstOutcome>();

      // Act
      Neo4jRepositoryOperationException failure;
      try (var repository = openObservedSave(requested, backend, mapped)) {
        failure = assertThrows(Neo4jRepositoryOperationException.class, () -> repository.saveComplete(supplied));
      }

      // Assert
      assertEquals(requested, failure.context());
      assertEquals(Neo4jRepositoryPhase.VALIDATION, failure.phase());
      assertEquals(Optional.of(CommitKnowledge.NOT_STARTED), failure.knowledge());
      assertInstanceOf(IllegalArgumentException.class, failure.effectivePrimary());
      assertTrue(mapped.isEmpty());
      assertEquals(List.of("driver.close"), backend.events);
      assertTrue(backend.queries.isEmpty());
    }
  }

  @Test
  void givenTheMatchingCompleteInvocation_whenSaving_thenItsMappingAndReplacementAreAcknowledged() throws IOException {
    // Arrange
    var ast = produceInvocation("this.use()");
    var backend = new AstRepositoryDriverStub();
    var mapped = new ArrayList<AstOutcome>();
    var requested = RepositoryOperationContext.saveAst(ast.result().orElseThrow().identity());

    // Act
    try (var repository = openObservedSave(requested, backend, mapped)) {
      repository.saveComplete(ast);
    }

    // Assert
    assertEquals(List.of(ast), mapped);
    assertEquals(List.of("session.open:0", "session.close:0", "session.open:1", "write.begin", "callback.return",
        "write.acknowledged", "session.close:1", "driver.close"), backend.events);
    assertTrue(backend.queries.stream().anyMatch(query -> query.contains("MATCH (entity:AstEntity")));
    assertTrue(backend.queries.stream().noneMatch(query -> query.contains("AnalysisEntity")));
  }

  private AstOutcome produceInvocation(String call) throws IOException {
    return DeclarationAstRetentionFixture.produce(directory, "Stored.java", "class Stored { void use() { " + call + "; } }");
  }

  private static Neo4jAstResultRepository openObservedSave(RepositoryOperationContext requested, AstRepositoryDriverStub backend,
      List<AstOutcome> mapped) {
    var settings = new Neo4jConnectionSettings(URI.create("bolt://localhost:7687"), "neo4j", "test-only", "neo4j");
    var acquisition = new Neo4jRepositoryAcquisition(() -> settings, (uri, auth) -> backend.driver());
    var codec = new Neo4jAstResultCodec();
    return acquisition.open(requested, (driver, config) -> new Neo4jAstResultRepository(driver, config, requested, codec, outcome -> {
      mapped.add(outcome);
      return codec.map(outcome);
    }));
  }
}

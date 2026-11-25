package org.aquilagraph.repository.internal.neo4j;

import static org.aquilagraph.testsupport.TestLocations.capturedAbsolute;
import static org.aquilagraph.testsupport.TestLocations.capturedPath;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.StringWriter;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.aquilagraph.CliPublicationReporting;
import org.aquilagraph.application.AnalysisCapabilities;
import org.aquilagraph.application.AnalysisCompletion;
import org.aquilagraph.application.AnalysisComputationRequest;
import org.aquilagraph.application.AnalysisDerivationException;
import org.aquilagraph.application.AnalysisOperation;
import org.aquilagraph.application.AnalysisPublicationException;
import org.aquilagraph.application.AnalysisRequest;
import org.aquilagraph.application.AnalysisRun;
import org.aquilagraph.application.AnalysisRequestIdentity.AvailableSource;
import org.aquilagraph.application.AnalysisRequestIdentity.ExistingSelection;
import org.aquilagraph.application.AnalysisRequestIdentity.NotRequested;
import org.aquilagraph.application.AnalysisRequestIdentity.ProductionSelection;
import org.aquilagraph.application.AnalysisRequestIdentity.UnavailableSource;
import org.aquilagraph.application.AstLookup;
import org.aquilagraph.application.AstLookupStatus;
import org.aquilagraph.application.AstPublicationRequest;
import org.aquilagraph.application.CfgSelection;
import org.aquilagraph.application.CommitKnowledge;
import org.aquilagraph.application.ComputedPublicationSubject.Coordinated;
import org.aquilagraph.application.MethodCoverage;
import org.aquilagraph.application.MethodCoverageState;
import org.aquilagraph.application.PublicationEligibility.Impediment;
import org.aquilagraph.application.PublicationIntent;
import org.aquilagraph.application.PublicationOutcome;
import org.aquilagraph.application.PublicationStatus;
import org.aquilagraph.application.PublicationSubjectIdentity;
import org.aquilagraph.application.PublicationSubjectIdentity.Ast;
import org.aquilagraph.application.PublicationSubjectIdentity.CompletedRun;
import org.aquilagraph.application.RepositoryOperationContext;
import org.aquilagraph.application.RequestQualificationReason;
import org.aquilagraph.application.port.AnalysisRunRepositoryFactory;
import org.aquilagraph.application.port.AnalysisUseCase;
import org.aquilagraph.application.port.AstRetentionRepositoryFactory;
import org.aquilagraph.application.port.RepositoryException;
import org.aquilagraph.cfg.CfgDerivers;
import org.aquilagraph.cfg.api.CfgDerivationException;
import org.aquilagraph.cfg.api.CfgProfile;
import org.aquilagraph.cfg.api.CfgRequest;
import org.aquilagraph.cfg.api.ControlFlowGraph;
import org.aquilagraph.cfg.api.MethodCfgState;
import org.aquilagraph.cfg.api.OperationKind;
import org.aquilagraph.cfg.internal.RecoverableCfgFailures;
import org.aquilagraph.cli.AnalyzeCommandOutcome;
import org.aquilagraph.cli.ChannelEmission;
import org.aquilagraph.cli.CommandDestination;
import org.aquilagraph.cli.CommandExitPolicy;
import org.aquilagraph.cli.CommandInvocation;
import org.aquilagraph.cli.CommandRunner;
import org.aquilagraph.frontend.JavaFrontends;
import org.aquilagraph.library.AquilaGraph;
import org.aquilagraph.library.ObservabilityConfiguration;
import org.aquilagraph.source.api.InvocationSelection;
import org.aquilagraph.identity.api.AstIdentity;
import org.aquilagraph.identity.api.CapturedLocation;
import org.aquilagraph.identity.api.CapturedLocation.RootKind;
import org.aquilagraph.identity.api.CapturedLocation.Syntax;
import org.aquilagraph.identity.api.CompilerConfiguration;
import org.aquilagraph.identity.api.DependencySemantics;
import org.aquilagraph.identity.api.GraphIdentity;
import org.aquilagraph.identity.api.InputSnapshot;
import org.aquilagraph.identity.api.JavaRelease;
import org.aquilagraph.identity.api.SourceFile;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.repository.internal.neo4j.AstRepositoryDriverStub.Statement;
import org.aquilagraph.repository.neo4j.Neo4jConnectionSettings;
import org.aquilagraph.repository.neo4j.Neo4jRepositoryOperationException;
import org.aquilagraph.repository.neo4j.Neo4jRepositoryPhase;
import org.aquilagraph.retention.consumer.PublicAstObservation;
import org.aquilagraph.source.api.AstCompletion;
import org.aquilagraph.source.api.AstOutcome;
import org.aquilagraph.source.api.AstProductionRequest;
import org.aquilagraph.source.api.AstProfile;
import org.aquilagraph.source.api.AstResult;
import org.aquilagraph.source.api.ExecutionScope;
import org.aquilagraph.source.api.InvocationApplicabilityMode;
import org.aquilagraph.source.api.InvocationForm;
import org.aquilagraph.source.api.JavaMethod;
import org.aquilagraph.source.api.JavaTypeDeclarationIdentity;
import org.aquilagraph.source.api.ReferenceKind;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxValue;
import org.aquilagraph.source.retention.AstCodec;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import org.neo4j.driver.Values;
import org.neo4j.driver.exceptions.Neo4jException;

class PublicAnalysisCompositionTest {
  @Test
  void givenIntrinsicArrayClone_whenLibraryAnalysisIsRetainedAndProjected_thenExplicitSelectionAndExactTypesSurvive() {
    // Arrange
    var write = new AstRepositoryDriverStub();
    var read = new AstRepositoryDriverStub();
    var request = source("interface Sample<T> { default T[][] copy(T[][] value) { return value.clone(); } }");
    try (var library = AquilaGraph.open(ObservabilityConfiguration.disabled(), NO_AST_STORAGE, NO_RUN_STORAGE)) {
      // Act
      var run = library.analyze(new AnalysisComputationRequest(request, Optional.of(CfgSelection.allBodies(CFG))));
      var outcome = run.representation().ast();
      var original = outcome.result().orElseThrow();
      write.lockedAstSubject = original.identity().astResultKey();
      var publication = AnalysisCapabilities.astRetention(astFactory(write)::openRetention)
          .retainAst(new AstPublicationRequest(outcome, PublicationIntent.SAVE_COMPLETE_AST));
      read.stored = write.writtenAst(original.identity());
      var lookup = AnalysisCapabilities.astQuery(astFactory(read)::openQuery).findAst(original.identity());
      var retained = lookup.outcome().orElseThrow().result().orElseThrow();
      var projection = new Neo4jAnalysisRunMapper().map(run);

      // Assert
      assertEquals(AnalysisCompletion.COMPLETE, run.completion(), run.diagnostics().values().toString());
      assertPublication(publication, PublicationIntent.SAVE_COMPLETE_AST, Optional.of(new Ast(original.identity())),
          PublicationStatus.SAVED, CommitKnowledge.KNOWN_COMMIT);
      assertEquals(AstLookupStatus.FOUND, lookup.status());
      assertArrayEquals(AstCodec.encode(original), AstCodec.encode(retained));
      var clone = retained.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION)
          .findFirst().orElseThrow();
      assertEquals(InvocationSelection.ARRAY_CLONE, clone.value(SyntaxValue.Invocation.class).semantics().orElseThrow().selection());
      assertTrue(clone.semanticReference().isEmpty());
      assertEquals("T[][]", clone.resolvedType().orElseThrow().displayName());
      assertEquals("java.lang.Object[][]", clone.resolvedType().orElseThrow().erasedName());
      var mapped = projection.nodes().stream().filter(node -> node.label().equals("OperationNode"))
          .filter(node -> "INVOKE".equals(node.properties().get("kind"))).findFirst().orElseThrow();
      assertEquals("ARRAY_CLONE", mapped.properties().get("invocationSelection"));
      assertEquals("VIRTUAL", mapped.properties().get("invocationMode"));
      assertEquals("INSTANCE_EXPRESSION", mapped.properties().get("invocationForm"));
      assertEquals("ARRAY", mapped.properties().get("qualifyingTypeCategory"));
      assertEquals("T[][]", mapped.properties().get("qualifyingType"));
      assertEquals("java.lang.Object[][]", mapped.properties().get("qualifyingTypeErasure"));
      assertFalse(mapped.properties().containsKey("qualifyingTypeDeclarationKey"));
      assertFalse(projection.relationships().stream().anyMatch(link -> link.sourceKey().equals(mapped.key())
          && link.type().equals("HAS_REFERENCE")));
    }
  }

  private static final String BRANCHING = """
      interface Sample {
        static int choose(boolean positive) {
          if (positive) { return 7; }
          return 11;
        }
        static int fallback() { return 13; }
      }
      """;
  private static final CompilerConfiguration CONFIGURATION = CompilerConfiguration.forRelease(JavaRelease.JAVA_25);
  private static final String COMPOSED_SOURCE = ("""
      class Box { <T> Box(T value) {} ESCAPED_CLOSE
      class Numbers { static long selected(long first, long... rest) { return first; } }
      class Sample extends Numbers {
        static String field = "field:" + Sample.selected(Integer.valueOf(3), 4, 5);
        static { String text = "block:" + selected(Integer.valueOf(3), 4, 5); }
        Sample() { String text = "constructor:" + Sample.selected(Integer.valueOf(3), 4, 5); }
        static String subject() { return "method:" + selected(Integer.valueOf(3), 4, 5); }
        static Object make() { return new Box(7); }
        static boolean literal() { return ESCAPED_TRUE; }
      }
      enum Label {
        VALUE("enum:" + Numbers.selected(Integer.valueOf(3), 4, 5));
        Label(String text) {}
      }
      enum Empty { PLAIN, ESCAPED_EMPTY /* supplementary: 😀 */ ESCAPED_OPEN ESCAPED_PAREN_CLOSE }
      """)
      .replace("ESCAPED_CLOSE", "\\" + "u007d")
      .replace("ESCAPED_TRUE", "tr" + "\\" + "u0000ue")
      .replace("ESCAPED_EMPTY", "EM" + "\\" + "u0050TY")
      .replace("ESCAPED_OPEN", "\\" + "u0028")
      .replace("ESCAPED_PAREN_CLOSE", "\\" + "u0029")
      .replace("\n", "\r\n");
  private static final AstProfile PROFILE = AstProfile.JAVA_SOURCE_MODULE_SERVICES;
  private static final CfgProfile CFG = CfgProfile.JAVA_BOUNDED;
  private static final AstRetentionRepositoryFactory NO_AST_STORAGE = context -> {
    throw new AssertionError("Unexpected AST repository acquisition: " + context);
  };
  private static final AnalysisRunRepositoryFactory NO_RUN_STORAGE = context -> {
    throw new AssertionError("Unexpected completed-run repository acquisition: " + context);
  };
  private static final String AST_RESULT_LOOKUP =
      "MATCH (result:AstEntity:AstResult {astResultKey: $scope}) RETURN result { .formatVersion, .astProfileVersion } AS properties LIMIT 2";
  private static final String AST_ENTITY_SCOPE = "MATCH (entity:AstEntity {astResultKey: $scope}) RETURN ";
  private static final String AST_RELATIONSHIP_SCOPE = "MATCH (source)-[relation]->(target) "
      + "WHERE (source:AstEntity AND source.astResultKey = $scope) OR relation.astResultKey = $scope "
      + "OR (target:AstEntity AND target.astResultKey = $scope) RETURN ";
  private static final String AST_NODE_LOOKUP =
      AST_ENTITY_SCOPE + "entity.key AS key, labels(entity) AS labels, properties(entity) AS properties";
  private static final String AST_RELATIONSHIP_LOOKUP = AST_RELATIONSHIP_SCOPE
      + "relation.key AS key, type(relation) AS type, source.key AS sourceKey, target.key AS targetKey, "
      + "labels(source) AS sourceLabels, source.astResultKey AS sourceAstResultKey, "
      + "labels(target) AS targetLabels, target.astResultKey AS targetAstResultKey, properties(relation) AS properties";
  private static final String RUN_NODE_CREATE = "CREATE (entity:AnalysisEntity:`";
  private static final String RUN_RELATIONSHIP_SCOPE = "MATCH (source:AnalysisEntity {runId: $runId, key: $sourceKey}), "
      + "(target:AnalysisEntity {runId: $runId, key: $targetKey}) CREATE (source)-[relation:";

  @TempDir Path directory;

  @Test
  void givenUnacknowledgedArrayClonePublication_whenTheSessionPublishesANamedClone_thenEachCommandReportsItsOwnOutcome()
      throws IOException {
    // Arrange
    var sourceFile = directory.resolve("Sample.java");
    Files.writeString(sourceFile, "interface Sample { static int[] copy(int[] value) { return value.clone(); } }");
    var failedDriver = AstRepositoryDriverStub.completedRuns();
    var failure = new Neo4jException("Missing acknowledgement for array copy");
    failedDriver.writeFailure = failure;
    var recoveredDriver = AstRepositoryDriverStub.completedRuns();
    var drivers = List.of(failedDriver, recoveredDriver).iterator();
    var repositories = Neo4jAnalysisRunRepository.factory(PublicAnalysisCompositionTest::settings, (uri, auth) -> drivers.next().driver());
    var failedOutput = new StringWriter();
    var failedError = new StringWriter();
    var recoveredOutput = new StringWriter();
    var recoveredError = new StringWriter();

    try (var library = AquilaGraph.open(ObservabilityConfiguration.disabled(), NO_AST_STORAGE, repositories)) {
      var runner = CliPublicationReporting.runner(library::execute);

      // Act
      var failed = runPersistingCommand(runner, failedOutput, failedError);
      Files.writeString(sourceFile, """
          interface Sample {
            static int[] copy(int[] value) { return Sample.clone(value); }
            static int[] clone(int[] value) { return value; }
          }
          """);
      var recovered = runPersistingCommand(runner, recoveredOutput, recoveredError);

      // Assert
      var first = assertInstanceOf(AnalyzeCommandOutcome.Executed.class, failed.outcome()).execution();
      assertEquals(CommandExitPolicy.EXIT_REPOSITORY_FAILED, failed.exitCode(), failedError.toString());
      assertEquals(AnalysisCompletion.COMPLETE, first.run().completion());
      assertEquals(PublicationStatus.FAILED, first.publication().status());
      assertEquals(CommitKnowledge.UNKNOWN, first.publication().knowledge());
      var carrier = assertInstanceOf(Neo4jRepositoryOperationException.class, first.publication().failure().orElseThrow().carrier());
      assertEquals(Neo4jRepositoryPhase.REPLACEMENT, carrier.phase());
      assertSame(failure, assertInstanceOf(RepositoryException.class, carrier.effectivePrimary()).getCause());
      assertTrue(failedError.toString().contains(failure.getMessage()), failedError.toString());
      assertTrue(failedOutput.toString().lines().toList().containsAll(List.of("AST: COMPLETE", "Repository: FAILED", "Commit knowledge: UNKNOWN")),
          failedOutput.toString());
      assertFalse(failedDriver.events.contains("write.acknowledged"));
      assertEquals("driver.close", failedDriver.events.getLast());
      assertEquals(List.of("ARRAY_CLONE"), writtenInvocationSelections(failedDriver));

      var second = assertInstanceOf(AnalyzeCommandOutcome.Executed.class, recovered.outcome()).execution();
      assertEquals(CommandExitPolicy.EXIT_COMPLETED, recovered.exitCode(), recoveredError.toString());
      assertNotEquals(first.run().identity(), second.run().identity());
      assertPublication(second.publication(), PublicationIntent.SAVE_COMPLETED, Optional.of(new CompletedRun(second.run().identity().key())),
          PublicationStatus.SAVED, CommitKnowledge.KNOWN_COMMIT);
      assertEquals("", recoveredError.toString());
      assertTrue(recoveredOutput.toString().lines().toList().containsAll(List.of("AST: COMPLETE", "Repository: SAVED",
          "Commit knowledge: KNOWN_COMMIT")), recoveredOutput.toString());
      assertEquals(List.of("NAMED_EXECUTABLE"), writtenInvocationSelections(recoveredDriver));
      assertTrue(recoveredDriver.events.contains("write.acknowledged"));
      assertEquals("driver.close", recoveredDriver.events.getLast());
    }
  }

  private static List<String> writtenInvocationSelections(AstRepositoryDriverStub driver) {
    return driver.statements.stream().filter(statement -> statement.query().startsWith(RUN_NODE_CREATE + "OperationNode`)"))
        .map(statement -> statement.parameters().get("properties")).filter(properties -> "INVOKE".equals(properties.get("kind").asString()))
        .map(properties -> properties.get("invocationSelection").asString()).toList();
  }

  @Test
  void givenBranchingSource_whenRetainedAndQueried_thenConsumerTraversesTheActualWrittenValuesAndDerivesTheSameGraph() {
    // Arrange
    var computation = AnalysisCapabilities.computation(JavaFrontends.standard(), CfgDerivers.standard());
    var source = source(BRANCHING);
    var selection = CfgSelection.allBodies(CFG);
    var write = new AstRepositoryDriverStub();
    var read = new AstRepositoryDriverStub();

    // Act
    var run = computation.analyze(new AnalysisComputationRequest(source, Optional.of(selection)));
    var outcome = run.representation().ast();
    var original = outcome.result().orElseThrow();
    var identity = original.identity();
    write.lockedAstSubject = identity.astResultKey();
    var publication = AnalysisCapabilities.astRetention(astFactory(write)::openRetention)
        .retainAst(new AstPublicationRequest(outcome, PublicationIntent.SAVE_COMPLETE_AST));
    read.stored = write.writtenAst(identity);
    var lookup = AnalysisCapabilities.astQuery(astFactory(read)::openQuery).findAst(identity);
    var retainedOutcome = lookup.outcome().orElseThrow();
    var retained = retainedOutcome.result().orElseThrow();
    var method = methodKey(outcome, "choose");
    var requested = new CfgRequest(identity, List.of(method), CFG);
    var derived = AnalysisCapabilities.existingSourceDerivation(CfgDerivers.standard()).deriveExisting(retainedOutcome, requested);

    // Assert
    assertEquals(AnalysisCompletion.COMPLETE, run.completion());
    assertEquals(AnalysisOperation.PRODUCTION_WITH_CFG, run.identity().operation());
    assertEquals(new AvailableSource(identity), run.identity().source());
    var bound = assertInstanceOf(ProductionSelection.class, run.identity().selection());
    assertSame(selection, bound.selection());
    assertEquals(Optional.of(identity), bound.boundIdentity());
    assertEquals(List.of(method, methodKey(outcome, "fallback")).stream().sorted().toList(), bound.methodKeys());
    assertPublication(publication, PublicationIntent.SAVE_COMPLETE_AST, Optional.of(new Ast(identity)), PublicationStatus.SAVED,
        CommitKnowledge.KNOWN_COMMIT);
    assertEquals(List.of("session.open:0", "session.close:0", "session.open:1", "write.begin", "callback.return",
        "write.acknowledged", "session.close:1", "driver.close"), write.events);
    assertEquals(Map.of("scope", identity.astResultKey()), write.statements.getFirst().parameters().asMap());
    assertEquals("MERGE (subject:AstEntity {astResultKey: $scope, key: $scope}) SET subject.key = subject.key",
        write.statements.getFirst().query());
    assertTrue(write.queries.stream().noneMatch(query -> query.contains(":AnalysisEntity")));
    var reconciliation = write.statements.stream().filter(statement -> statement.query().contains("RETURN elementId(entity) AS address")
        || statement.query().contains("RETURN elementId(relation) AS address")).toList();
    assertAstStatements(identity, reconciliation,
        AST_ENTITY_SCOPE + "elementId(entity) AS address, labels(entity) AS labels, properties(entity) AS properties, "
            + "CASE WHEN entity.key IS :: STRING NOT NULL THEN entity.key ELSE null END AS key",
        AST_RELATIONSHIP_SCOPE + "elementId(relation) AS address, type(relation) AS type, properties(relation) AS properties, "
            + "elementId(source) AS source, elementId(target) AS target, "
            + "CASE WHEN relation.key IS :: STRING NOT NULL THEN relation.key ELSE null END AS key");
    assertEquals(AstLookupStatus.FOUND, lookup.status());
    assertEquals(identity, lookup.requestedIdentity());
    assertEquals(identity, retained.identity());
    assertEquals("java-source/27", retained.identity().sourceModelVersion());
    assertEquals(original.qualification(), retained.qualification());
    assertArrayEquals(AstCodec.encode(original), AstCodec.encode(retained));
    assertEquals(PublicAstObservation.describe(original), PublicAstObservation.describe(retained));
    var body = retained.body(method).orElseThrow();
    assertTrue(body.root().descendantsAndSelf().stream().anyMatch(node -> node.syntaxKind() == SyntaxKind.IF));
    assertEquals(AnalysisCompletion.COMPLETE, derived.completion());
    assertEquals(AnalysisOperation.DERIVE_EXISTING, derived.identity().operation());
    assertEquals(new AvailableSource(identity), derived.identity().source());
    assertSame(requested, assertInstanceOf(ExistingSelection.class, derived.identity().selection()).request());
    assertSame(retainedOutcome, derived.representation().ast());
    var selected = derived.representation().cfg().orElseThrow();
    assertSame(requested, selected.request());
    assertEquals(List.of(method), selected.methods().stream().map(result -> result.methodKey()).toList());
    var graph = selected.methods().getFirst().graph().orElseThrow();
    var productionGraph = run.representation().cfg().orElseThrow().methods().stream()
        .filter(result -> result.methodKey().equals(method)).findFirst().orElseThrow().graph().orElseThrow();
    assertEquals(productionGraph.identity(), graph.identity());
    assertEquals(identity, graph.identity().astIdentity());
    assertEquals(retained.bodyRef(method).orElseThrow(), graph.body());
    assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), read.events);
    assertAstStatements(identity, read.statements, AST_RESULT_LOOKUP, AST_NODE_LOOKUP, AST_RELATIONSHIP_LOOKUP);
  }

  @Test
  void givenBranchingSource_whenCliPublishesAndRetainedSourceIsRepublished_thenAllGraphsKeepTheirExactSourceIdentity()
      throws IOException {
    // Arrange
    Files.writeString(Files.createDirectory(directory.resolve("src")).resolve("Sample.java"), BRANCHING);
    var computation = AnalysisCapabilities.computation(JavaFrontends.standard(), CfgDerivers.standard());
    var cliSource = new AstProductionRequest(directory, CONFIGURATION, AstProfile.JAVA_SOURCE_BOUNDED);
    var request = new AnalysisComputationRequest(cliSource, Optional.of(CfgSelection.allBodies(CFG)));
    var noStorage = AnalysisCapabilities.execution(computation, NO_AST_STORAGE, NO_RUN_STORAGE);
    var driver = AstRepositoryDriverStub.completedRuns();
    var runner = CliPublicationReporting.runner(NO_AST_STORAGE, runRepository(driver));
    var astWrite = new AstRepositoryDriverStub();
    var astRead = new AstRepositoryDriverStub();
    var derivedWrite = AstRepositoryDriverStub.completedRuns();
    var output = new StringWriter();
    var error = new StringWriter();

    // Act
    var unsaved = noStorage.execute(new AnalysisRequest(request, PublicationIntent.DO_NOT_SAVE));
    var invocation = runPersistingCommand(runner, output, error);
    var saved = assertInstanceOf(AnalyzeCommandOutcome.Executed.class, invocation.outcome()).execution();
    var ast = saved.run().representation().ast();
    var identity = ast.result().orElseThrow().identity();
    astWrite.lockedAstSubject = identity.astResultKey();
    var retained = AnalysisCapabilities.astRetention(astFactory(astWrite)::openRetention)
        .retainAst(new AstPublicationRequest(ast, PublicationIntent.SAVE_COMPLETE_AST));
    astRead.stored = astWrite.writtenAst(identity);
    var lookup = AnalysisCapabilities.astQuery(astFactory(astRead)::openQuery).findAst(identity);
    var retainedAst = lookup.outcome().orElseThrow();
    var rederived = deriveAndSaveAllBodies(retainedAst, derivedWrite);

    // Assert
    assertEquals(CommandExitPolicy.EXIT_COMPLETED, invocation.exitCode());
    assertEquals(ChannelEmission.Status.COMPLETED, invocation.emission().output());
    assertEquals("", error.toString());
    assertEquals(AnalysisCompletion.COMPLETE, saved.run().completion());
    assertTrue(saved.run().publicationEligibility().eligible());
    assertTrue(saved.run().qualification().reasons().isEmpty());
    assertEquals(unsaved.run().identity(), saved.run().identity());
    assertEquals(unsaved.run().diagnostics().values(), saved.run().diagnostics().values());
    var runKey = saved.run().identity().key();
    var astKey = identity.astResultKey();
    assertNotEquals(astKey, runKey);
    assertPublication(unsaved.publication(), PublicationIntent.DO_NOT_SAVE,
        Optional.of(new Ast(identity)), PublicationStatus.NOT_REQUESTED,
        CommitKnowledge.NOT_STARTED);
    assertPublication(saved.publication(), PublicationIntent.SAVE_COMPLETED, Optional.of(new CompletedRun(runKey)), PublicationStatus.SAVED,
        CommitKnowledge.KNOWN_COMMIT);
    assertCompletedRunWrites(new Neo4jAnalysisRunMapper().map(saved.run()), driver.statements);
    assertTrue(driver.queries.stream().noneMatch(query -> query.contains(":AstEntity")));
    assertCompletedRunGraphWrites(saved.run(), driver);
    assertEquals(List.of("session.open:0", "session.close:0", "session.open:1", "write.begin", "callback.return",
        "write.acknowledged", "session.close:1", "driver.close"), driver.events);
    assertPublication(retained, PublicationIntent.SAVE_COMPLETE_AST, Optional.of(new Ast(identity)), PublicationStatus.SAVED,
        CommitKnowledge.KNOWN_COMMIT);
    assertEquals(AstLookupStatus.FOUND, lookup.status());
    assertEquals(identity, lookup.requestedIdentity());
    var original = ast.result().orElseThrow();
    var restored = retainedAst.result().orElseThrow();
    assertEquals(identity, restored.identity());
    assertEquals(PublicAstObservation.describe(original), PublicAstObservation.describe(restored));
    assertAstStatements(identity, astRead.statements, AST_RESULT_LOOKUP, AST_NODE_LOOKUP, AST_RELATIONSHIP_LOOKUP);
    assertEquals("driver.close", astWrite.events.getLast());
    assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), astRead.events);
    assertEquals(AnalysisCompletion.COMPLETE, rederived.completion());
    assertSame(retainedAst, rederived.representation().ast());
    assertEquals(AnalysisOperation.DERIVE_EXISTING, rederived.identity().operation());
    assertEquals(new AvailableSource(identity), rederived.identity().source());
    assertNotEquals(runKey, rederived.identity().key());
    var restoredFile = restored.snapshot().sourceFiles().getFirst();
    assertRestoredSourceWrites(derivedWrite, rederived.identity().key(), identity, restoredFile, restored.snapshot());
    assertCompletedRunGraphWrites(rederived, derivedWrite);

    var choose = methodKey(ast, "choose");
    var fallback = methodKey(ast, "fallback");
    var productionGraphs = graphIdentitiesByMethod(saved.run());
    assertEquals(2, productionGraphs.size());
    assertTrue(productionGraphs.keySet().containsAll(List.of(choose, fallback)));
    assertEquals(productionGraphs, graphIdentitiesByMethod(rederived));
    assertTrue(output.toString().lines().toList().containsAll(List.of(
        "Completion: COMPLETE", "Method CFG: \"" + choose + "\" AVAILABLE", "Method CFG: \"" + fallback + "\" AVAILABLE",
        "Repository: SAVED", "Publication subject: COMPLETED_RUN \"" + runKey + "\"",
        "Commit knowledge: KNOWN_COMMIT")), output.toString());
  }

  @Test
  void givenComposedFrontendEvidence_whenWrittenQueriedAndDerived_thenExactDetachedFactsReachTheSelectedGraph() {
    // Arrange
    var computation = AnalysisCapabilities.computation(JavaFrontends.standard(), CfgDerivers.standard());
    var write = new AstRepositoryDriverStub();
    var read = new AstRepositoryDriverStub();
    var execution = AnalysisCapabilities.execution(computation, NO_AST_STORAGE, NO_RUN_STORAGE);

    // Act
    var unsaved = execution.execute(new AnalysisRequest(new AnalysisComputationRequest(source(COMPOSED_SOURCE), Optional.empty()),
        PublicationIntent.DO_NOT_SAVE));
    var outcome = unsaved.run().representation().ast();
    var original = outcome.result().orElseThrow();
    var identity = original.identity();
    write.lockedAstSubject = identity.astResultKey();
    var publication = AnalysisCapabilities.astRetention(astFactory(write)::openRetention)
        .retainAst(new AstPublicationRequest(outcome, PublicationIntent.SAVE_COMPLETE_AST));
    read.stored = write.writtenAst(identity);
    var lookup = AnalysisCapabilities.astQuery(astFactory(read)::openQuery).findAst(identity);
    var retainedOutcome = lookup.outcome().orElseThrow();
    var retained = retainedOutcome.result().orElseThrow();
    var request = new CfgRequest(identity, List.of(moduleTypeKey("Sample") + "#subject()", moduleTypeKey("Sample") + "#make()"), CFG);
    var derived = AnalysisCapabilities.existingSourceDerivation(CfgDerivers.standard()).deriveExisting(retainedOutcome, request);

    // Assert
    assertEquals(AnalysisCompletion.COMPLETE, unsaved.run().completion(), unsaved.run().diagnostics().values().toString());
    assertEquals(List.of(Impediment.CFG_NOT_COMPLETE), unsaved.run().publicationEligibility().impediments());
    assertPublication(unsaved.publication(), PublicationIntent.DO_NOT_SAVE, Optional.of(new Ast(identity)),
        PublicationStatus.NOT_REQUESTED, CommitKnowledge.NOT_STARTED);
    assertPublication(publication, PublicationIntent.SAVE_COMPLETE_AST, Optional.of(new Ast(identity)),
        PublicationStatus.SAVED, CommitKnowledge.KNOWN_COMMIT);
    assertEquals(AstLookupStatus.FOUND, lookup.status());
    assertEquals(identity, lookup.requestedIdentity());
    assertEquals(identity, retained.identity());
    assertEquals("java-source/27", identity.sourceModelVersion());
    assertEquals("javac-public/20", identity.semanticProductionRevision());
    var bytes = AstCodec.encode(original);
    assertArrayEquals(bytes, AstCodec.encode(retained));
    var decoded = AstCodec.decode(bytes, identity);
    for (var result : List.of(original, retained, decoded)) {
      assertComposedFacts(result);
    }
    assertSame(retainedOutcome, derived.representation().ast());
    assertSame(retained, derived.representation().ast().result().orElseThrow());
    assertEquals(AnalysisCompletion.COMPLETE, derived.completion());
    var methods = derived.representation().cfg().orElseThrow().methods();
    assertEquals(request.methodKeys(), methods.stream().map(method -> method.methodKey()).toList());
    for (var method : methods) {
      assertEquals(MethodCfgState.AVAILABLE, method.state());
      assertEquals(retained.bodyRef(method.methodKey()).orElseThrow(), method.graph().orElseThrow().body());
      assertEquals(identity, method.graph().orElseThrow().identity().astIdentity());
    }
    var subject = methods.stream().filter(method -> method.methodKey().equals(moduleTypeKey("Sample") + "#subject()")).findFirst().orElseThrow();
    var relevant = List.of(OperationKind.INVOKE, OperationKind.UNBOX, OperationKind.VARARGS_ARRAY,
        OperationKind.STRING_CONVERSION, OperationKind.STRING_CONCAT);
    assertEquals(List.of(OperationKind.INVOKE, OperationKind.UNBOX, OperationKind.VARARGS_ARRAY, OperationKind.INVOKE,
        OperationKind.STRING_CONVERSION, OperationKind.STRING_CONCAT), subject.graph().orElseThrow().operationNodes().stream()
            .map(node -> node.kind()).filter(relevant::contains).toList());
    var make = methods.stream().filter(method -> method.methodKey().equals(moduleTypeKey("Sample") + "#make()")).findFirst().orElseThrow();
    var creation = retained.body(make.methodKey()).orElseThrow().root().descendantsAndSelf().stream()
        .filter(node -> node.syntaxKind() == SyntaxKind.OBJECT_CREATION).findFirst().orElseThrow();
    var allocation = make.graph().orElseThrow().operationNodes().stream().filter(node -> node.kind() == OperationKind.NEW_OBJECT)
        .findFirst().orElseThrow();
    assertEquals(retained.occurrence(creation), allocation.sourceRef().occurrence());
    assertEquals("driver.close", write.events.getLast());
    assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), read.events);
  }

  @Test
  void givenConfiguredCapturedJavaUnits_whenReportedRetainedAndQueried_thenDetachedSourceAndSelectedGraphKeepTheirExactOwners()
      throws IOException {
    // Arrange
    var moduleName = "sample.consumer";
    var sample = """
        package sample;
        import java.util.function.IntSupplier;
        @Label(7) public class Sample {
          static IntSupplier capture(int seed) {
            int captured = seed;
            class Local { IntSupplier supplier() { return () -> captured; } }
            return new Local().supplier();
          }
          static int classify(int key) {
            return switch (key) { case 1, 2 -> 7; default -> 9; };
          }
          static int choose(boolean flag) {
            if (flag) return 7;
            return 9;
          }
        }
        """;
    var sampleFile = SourceFile.fromContent(capturedPath(Path.of("sample", "Sample.java")), sample);
    var labelFile = SourceFile.fromContent(capturedPath(Path.of("sample", "Label.java")),
        "package sample; @interface Label { int value(); }");
    var moduleFile = SourceFile.fromContent(capturedPath(Path.of("module-info.java")),
        "module sample.consumer { requires sample.dependency; }");
    var root = capturedAbsolute(directory.resolve("sources"));
    var snapshot = InputSnapshot.fromSources(root, List.of(sampleFile, moduleFile, labelFile));
    var classPath = capturedAbsolute(Files.createDirectory(directory.resolve("classes")));
    var modulePath = capturedAbsolute(automaticModule());
    var configuration = new CompilerConfiguration(JavaRelease.JAVA_25, List.of(classPath), List.of(modulePath), List.of());
    var source = new AstProductionRequest(snapshot, configuration, PROFILE);
    var owner = new JavaTypeDeclarationIdentity(Optional.of(moduleName), "sample.Sample").declarationKey();
    var method = owner + "#choose(boolean)";
    var selection = new CfgSelection(List.of(method), CFG);
    var computation = AnalysisCapabilities.computation(JavaFrontends.standard(), CfgDerivers.standard());
    var application = AnalysisCapabilities.execution(computation, NO_AST_STORAGE, NO_RUN_STORAGE);
    // The CLI supplies the intent. The application request supplies the compiler options and explicit graph selection.
    var runner = CliPublicationReporting.runner(command -> application.execute(
        new AnalysisRequest(new AnalysisComputationRequest(source, Optional.of(selection)), command.publicationIntent())));
    var output = new StringWriter();
    var error = new StringWriter();
    var write = new AstRepositoryDriverStub();
    var read = new AstRepositoryDriverStub();

    // Act
    var invocation = runner.run(new String[] {directory.toString()}, CommandDestination.throwingWriter(output),
        CommandDestination.throwingWriter(error));
    var execution = assertInstanceOf(AnalyzeCommandOutcome.Executed.class, invocation.outcome()).execution();
    var run = execution.run();
    var outcome = run.representation().ast();
    var original = outcome.result().orElseThrow(() -> new AssertionError(run.diagnostics().values()));
    var identity = original.identity();
    write.lockedAstSubject = identity.astResultKey();
    var publication = AnalysisCapabilities.astRetention(astFactory(write)::openRetention)
        .retainAst(new AstPublicationRequest(outcome, PublicationIntent.SAVE_COMPLETE_AST));
    read.stored = write.writtenAst(identity);
    var lookup = AnalysisCapabilities.astQuery(astFactory(read)::openQuery).findAst(identity);
    var restored = lookup.outcome().orElseThrow();
    var requested = new CfgRequest(identity, List.of(method), CFG);
    var derived = AnalysisCapabilities.existingSourceDerivation(CfgDerivers.standard()).deriveExisting(restored, requested);

    // Assert
    assertEquals(AnalysisCompletion.COMPLETE, run.completion(), run.diagnostics().values().toString());
    assertEquals(List.of(), run.qualification().reasons());
    assertEquals(List.of(), run.diagnostics().values());
    assertEquals(List.of(Impediment.BODY_COVERAGE_INCOMPLETE), run.publicationEligibility().impediments());
    assertEquals(new AvailableSource(identity), run.identity().source());
    var binding = assertInstanceOf(ProductionSelection.class, run.identity().selection());
    assertEquals(Optional.of(identity), binding.boundIdentity());
    assertEquals(List.of(method), binding.methodKeys());
    assertPublication(execution.publication(), PublicationIntent.DO_NOT_SAVE, Optional.of(new Ast(identity)),
        PublicationStatus.NOT_REQUESTED, CommitKnowledge.NOT_STARTED);
    assertEquals(CommandExitPolicy.EXIT_COMPLETED, invocation.exitCode(), error.toString());
    assertEquals("", error.toString());
    assertTrue(output.toString().lines().toList().containsAll(List.of("Run: \"" + run.identity().key() + "\"",
        "Completion: COMPLETE", "Java source files: 3", "AST: COMPLETE", "CFG: COMPLETE", "Analyzed method bodies: 1",
        "Method CFG: \"" + method + "\" AVAILABLE", "Repository: NOT_REQUESTED")), output.toString());

    assertPublication(publication, PublicationIntent.SAVE_COMPLETE_AST, Optional.of(new Ast(identity)), PublicationStatus.SAVED,
        CommitKnowledge.KNOWN_COMMIT);
    assertEquals(AstLookupStatus.FOUND, lookup.status());
    assertEquals(identity, lookup.requestedIdentity());
    var retained = restored.result().orElseThrow();
    assertEquals(identity, retained.identity());
    assertEquals("java-source/27", identity.sourceModelVersion());
    assertEquals("javac-public/20", identity.semanticProductionRevision());
    for (var result : List.of(original, retained)) {
      assertEquals(root, result.snapshot().sourceRoot());
      assertEquals(List.of(moduleFile, labelFile, sampleFile), result.snapshot().sourceFiles());
      var classDependency = result.environment().classPath().getFirst();
      assertEquals(classPath, classDependency.location());
      assertEquals(DependencySemantics.State.CLASS_PATH, classDependency.semantics().state());
      var moduleDependency = result.environment().modulePath().getFirst();
      assertEquals(modulePath, moduleDependency.location());
      assertEquals(List.of("sample.dependency"),
          moduleDependency.semantics().modules().stream().map(module -> module.lookupName()).toList());
      assertCapturedSample(result, sampleFile, owner);
    }
    assertEquals(AnalysisCompletion.COMPLETE, derived.completion());
    assertEquals(new AvailableSource(identity), derived.identity().source());
    assertNotEquals(run.identity().key(), derived.identity().key());
    assertEquals(requested, assertInstanceOf(ExistingSelection.class, derived.identity().selection()).request());
    var graph = derived.representation().cfg().orElseThrow().methods().getFirst().graph().orElseThrow();
    assertEquals(Map.of(method, graph.identity()), graphIdentitiesByMethod(run));
    assertEquals(identity, graph.identity().astIdentity());
    assertEquals(retained.bodyRef(method).orElseThrow(), graph.body());
    var branch = retained.body(method).orElseThrow().root().descendantsAndSelf().stream()
        .filter(node -> node.syntaxKind() == SyntaxKind.IF).findFirst().orElseThrow();
    var flag = branch.requiredChild(SyntaxRole.CONDITION).descendantsAndSelf().stream()
        .filter(node -> node.syntaxKind() == SyntaxKind.VARIABLE_ACCESS).findFirst().orElseThrow();
    assertEquals(List.of(retained.occurrence(flag)), graph.operationNodes().stream()
        .filter(operation -> operation.kind() == OperationKind.READ).map(operation -> operation.sourceRef().occurrence()).toList());
    assertEquals("driver.close", write.events.getLast());
    assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), read.events);
    assertAstStatements(identity, read.statements, AST_RESULT_LOOKUP, AST_NODE_LOOKUP, AST_RELATIONSHIP_LOOKUP);
  }

  private Path automaticModule() throws IOException {
    var manifest = new Manifest();
    manifest.getMainAttributes().putValue("Manifest-Version", "1.0");
    manifest.getMainAttributes().putValue("Automatic-Module-Name", "sample.dependency");
    var jar = directory.resolve("dependency.jar");
    try (var archive = new JarOutputStream(Files.newOutputStream(jar), manifest)) {
      archive.finish();
    }
    return jar;
  }

  private static void assertCapturedSample(AstResult result, SourceFile sample, String owner) {
    var nodes = result.aggregate().nodes();
    var declaration = nodes.stream().filter(node -> node.syntaxKind() == SyntaxKind.LOCAL_DECLARATION
        && node.value(SyntaxValue.LocalDeclaration.class).name().equals("captured")).findFirst().orElseThrow();
    var lambda = nodes.stream().filter(node -> node.syntaxKind() == SyntaxKind.LAMBDA_EXPRESSION).findFirst().orElseThrow();
    var access = lambda.requiredChild(SyntaxRole.BODY);
    assertEquals(SyntaxKind.VARIABLE_ACCESS, access.syntaxKind());
    assertEquals(ReferenceKind.LOCAL, access.requiredReference().referenceKind());
    assertEquals(declaration.requiredReference().symbolKey(), access.requiredReference().symbolKey());
    assertEquals(sample.sourceFileKey(), declaration.sourceFileKey());
    var offset = sample.content().indexOf("-> captured") + "-> ".length();
    assertEquals(Optional.of(new SourceSpan(sample.sourceFileKey(), offset, offset + "captured".length())), access.origin());
    assertSame(access, result.node(result.occurrence(access).orElseThrow()).orElseThrow());

    var annotation = nodes.stream().filter(node -> node.syntaxKind() == SyntaxKind.ANNOTATION).findFirst().orElseThrow();
    var argument = annotation.requiredChild(SyntaxRole.ANNOTATION_ARGUMENT).value(SyntaxValue.AnnotationArgument.class);
    var labelKey = new JavaTypeDeclarationIdentity(Optional.of("sample.consumer"), "sample.Label").declarationKey();
    assertEquals(Optional.of(labelKey), annotation.requiredReference().symbolKey());
    assertEquals(labelKey + "#value()", argument.selectedElementKey());
    assertEquals(sample.sourceFileKey(), annotation.sourceFileKey());
    var cases = result.body(owner + "#classify(int)").orElseThrow().root().descendantsAndSelf().stream()
        .filter(node -> node.syntaxKind() == SyntaxKind.CASE).toList();
    assertEquals(2, cases.size());
    assertEquals(List.of("1", "2"), cases.getFirst().children(SyntaxRole.LABEL).stream()
        .map(node -> node.value(SyntaxValue.Literal.class).text()).toList());
    assertEquals(List.of(SyntaxValue.SwitchLabel.Default.INSTANCE), cases.getLast().value(SyntaxValue.SwitchCase.class).labels());
    assertTrue(cases.stream().allMatch(node -> node.sourceFileKey().equals(sample.sourceFileKey())));
  }

  @Test
  void givenComposedMethodEvidence_whenBootstrapCliComputesAndPublishes_thenNoSaveAndWrittenResultsKeepTheSameFacts()
      throws IOException {
    // Arrange
    var cliSource = COMPOSED_SOURCE.substring(0, COMPOSED_SOURCE.indexOf("enum Label"))
        .replace("  static String field = \"field:\" + Sample.selected(Integer.valueOf(3), 4, 5);\r\n", "")
        .replace("  static { String text = \"block:\" + selected(Integer.valueOf(3), 4, 5); }\r\n", "");
    Files.writeString(Files.createDirectory(directory.resolve("src")).resolve("Sample.java"), cliSource);
    var noSave = CliPublicationReporting.runner(NO_AST_STORAGE, NO_RUN_STORAGE);
    var driver = AstRepositoryDriverStub.completedRuns();
    var saving = CliPublicationReporting.runner(NO_AST_STORAGE, runRepository(driver));
    var output = new StringWriter();
    var error = new StringWriter();
    var noSaveOutput = new StringWriter();
    var noSaveError = new StringWriter();

    // Act
    var unsaved = noSave.run(new String[] {directory.toString()}, CommandDestination.throwingWriter(noSaveOutput),
        CommandDestination.throwingWriter(noSaveError));
    var saved = runPersistingCommand(saving, output, error);

    // Assert
    assertEquals(CommandExitPolicy.EXIT_COMPLETED, unsaved.exitCode(), noSaveError.toString());
    assertEquals(CommandExitPolicy.EXIT_COMPLETED, saved.exitCode(), error.toString());
    var before = assertInstanceOf(AnalyzeCommandOutcome.Executed.class, unsaved.outcome()).execution();
    var after = assertInstanceOf(AnalyzeCommandOutcome.Executed.class, saved.outcome()).execution();
    assertEquals(before.run().identity(), after.run().identity());
    assertEquals(PublicationStatus.NOT_REQUESTED, before.publication().status());
    assertEquals(CommitKnowledge.NOT_STARTED, before.publication().knowledge());
    assertPublication(after.publication(), PublicationIntent.SAVE_COMPLETED,
        Optional.of(new CompletedRun(after.run().identity().key())), PublicationStatus.SAVED, CommitKnowledge.KNOWN_COMMIT);
    for (var run : List.of(before.run(), after.run())) {
      assertEquals(AnalysisCompletion.COMPLETE, run.completion());
      assertTrue(run.publicationEligibility().eligible());
      assertTrue(run.diagnostics().values().isEmpty());
      var ast = run.representation().ast().result().orElseThrow();
      assertEquals(cliSource, ast.snapshot().sourceFiles().getFirst().content());
      assertSemanticScopes(ast, 2, "type:Numbers", "type:Sample");
      assertMethodFacts(ast, cliSource, "type:Sample", "type:Box");
    }
    assertArrayEquals(AstCodec.encode(before.run().representation().ast().result().orElseThrow()),
        AstCodec.encode(after.run().representation().ast().result().orElseThrow()));
    assertCompletedRunWrites(new Neo4jAnalysisRunMapper().map(after.run()), driver.statements);
    var writtenSource = driver.statements.stream().filter(statement -> statement.query().startsWith(RUN_NODE_CREATE + "SourceFile`)"))
        .map(statement -> statement.parameters().get("properties")).findFirst().orElseThrow();
    assertEquals(cliSource, writtenSource.get("content").asString());
    assertEquals("", noSaveError.toString());
    assertEquals("", error.toString());
    assertTrue(noSaveOutput.toString().lines().toList().contains("Repository: NOT_REQUESTED"), noSaveOutput.toString());
    assertTrue(output.toString().lines().toList().containsAll(List.of("Completion: COMPLETE", "Repository: SAVED",
        "Publication subject: COMPLETED_RUN \"" + after.run().identity().key() + "\"", "Commit knowledge: KNOWN_COMMIT")), output.toString());
    assertEquals("driver.close", driver.events.getLast());
  }

  @Test
  void givenInitializationEvidenceOutsideTheCliProfile_whenBootstrapRequestsPublication_thenExactRefusalKeepsStorageUnopened()
      throws IOException {
    // Arrange
    Files.writeString(directory.resolve("Sample.java"), COMPOSED_SOURCE);
    var runner = CliPublicationReporting.runner(NO_AST_STORAGE, NO_RUN_STORAGE);
    var output = new StringWriter();
    var error = new StringWriter();

    // Act
    var invocation = runPersistingCommand(runner, output, error);

    // Assert
    var execution = assertInstanceOf(AnalyzeCommandOutcome.Executed.class, invocation.outcome()).execution();
    var run = execution.run();
    assertEquals(CommandExitPolicy.EXIT_INCOMPLETE, invocation.exitCode());
    assertEquals(AnalysisCompletion.PARTIAL, run.completion());
    assertEquals(AstCompletion.INCOMPLETE, run.representation().ast().completion());
    assertPublication(execution.publication(), PublicationIntent.SAVE_COMPLETED,
        Optional.of(new CompletedRun(run.identity().key())), PublicationStatus.NOT_ELIGIBLE, CommitKnowledge.NOT_STARTED);
    assertEquals(List.of("frontend.unsupported-field-initializer", "frontend.unsupported-initializer",
        "frontend.unsupported-enum-constant-initialization", "frontend.unsupported-enum-constant-initialization",
        "frontend.unsupported-enum-constant-initialization"),
        run.representation().ast().diagnostics().stream().map(diagnostic -> diagnostic.code()).toList());
    assertEquals(List.of(Impediment.RUN_NOT_COMPLETE, Impediment.ERROR_DIAGNOSTICS), run.publicationEligibility().impediments());
    assertMethodFacts(run.representation().ast().result().orElseThrow(), COMPOSED_SOURCE, "type:Sample", "type:Box");
    assertTrue(output.toString().lines().toList().containsAll(List.of("Completion: PARTIAL", "Repository: NOT_ELIGIBLE")), output.toString());
    assertTrue(error.toString().contains("frontend.unsupported-field-initializer"), error.toString());
    assertTrue(error.toString().contains("frontend.unsupported-enum-constant-initialization"), error.toString());
  }

  private static void assertComposedFacts(AstResult result) {
    assertEquals(AstCompletion.COMPLETE, result.completion(), result.diagnostics().toString());
    assertTrue(result.diagnostics().isEmpty());
    assertEquals(COMPOSED_SOURCE, result.snapshot().sourceFiles().getFirst().content());
    assertSemanticScopes(result, 5, moduleTypeKey("Numbers"), moduleTypeKey("Sample"));
    assertMethodFacts(result, COMPOSED_SOURCE, moduleTypeKey("Sample"), moduleTypeKey("Box"));
    var constants = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.ENUM_CONSTANT_DECLARATION
        && node.value(SyntaxValue.VariableDeclaration.class).declarationKey().startsWith(moduleTypeKey("Empty") + "#")).toList();
    assertEquals(List.of("PLAIN", "EMPTY"), constants.stream().map(node -> node.value(SyntaxValue.VariableDeclaration.class).name()).toList());
    assertEquals(List.of(false, true), constants.stream().map(node -> node.value(SyntaxValue.VariableDeclaration.class).argumentList()).toList());
    var empty = constants.getLast();
    var rawEmpty = "EM" + "\\" + "u0050TY /* supplementary: 😀 */ " + "\\" + "u0028 " + "\\" + "u0029";
    assertEquals(rawEmpty, COMPOSED_SOURCE.substring(Math.toIntExact(empty.origin().orElseThrow().startOffset()),
        Math.toIntExact(empty.origin().orElseThrow().endOffsetExclusive())));
    assertSame(empty, result.aggregate().executionSyntax(empty.value(SyntaxValue.VariableDeclaration.class).declarationKey()).orElseThrow().root());
  }

  private static void assertSemanticScopes(AstResult result, int expectedScopes, String numbersKey, String sampleKey) {
    var scopes = result.aggregate().executionScopes().stream().map(scope -> result.aggregate().executionSyntax(scope.key()).orElseThrow())
        .filter(scope -> scope.root().descendantsAndSelf().stream().anyMatch(node -> node.syntaxKind() == SyntaxKind.INVOCATION
            && node.invocationName().knownSpelling().equals(Optional.of("selected")))).toList();
    assertEquals(expectedScopes, scopes.size());
    assertEquals(2, scopes.stream().filter(scope -> scope.scope() instanceof ExecutionScope.Method).count());
    if (expectedScopes == 5) {
      assertEquals(1, scopes.stream().filter(scope -> scope.scope() instanceof ExecutionScope.Field).count());
      assertEquals(1, scopes.stream().filter(scope -> scope.scope() instanceof ExecutionScope.Initializer).count());
      assertEquals(1, scopes.stream().filter(scope -> scope.scope() instanceof ExecutionScope.EnumConstant).count());
    }
    for (var scope : scopes) {
      var invocation = scope.root().descendantsAndSelf().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION
          && node.invocationName().knownSpelling().equals(Optional.of("selected"))).findFirst().orElseThrow();
      assertSame(invocation, result.aggregate().node(invocation.nodeId()).orElseThrow());
      assertEquals(Optional.of(numbersKey + "#selected(long,long[])"), invocation.requiredReference().symbolKey());
      var form = scope.scope() instanceof ExecutionScope.Initializer || scope.scopeKey().equals(sampleKey + "#subject()")
          ? InvocationForm.STATIC_UNQUALIFIED : InvocationForm.STATIC_TYPE;
      assertEquals(form, invocation.value(SyntaxValue.Invocation.class).form());
      assertEquals(InvocationApplicabilityMode.VARIABLE, scope.invocationArity(invocation.nodeId()).orElseThrow().mode());
      assertEquals("long[]", scope.invocationArity(invocation.nodeId()).orElseThrow().varargArrayType().orElseThrow().erasedName());
      assertEquals(numbersKey + "#selected(long,long[])", scope.staticAccess(invocation.nodeId()).orElseThrow().selectedMemberKey());
      var conversion = scope.useDecision(invocation.nodeId(), SyntaxRole.ARGUMENT, 0).orElseThrow();
      assertEquals("java.lang.Integer", conversion.sourceType().erasedName());
      assertEquals("long", conversion.selectedTarget().erasedName());
      assertEquals("int", conversion.unboxedType().orElseThrow().erasedName());
      var plus = scope.root().descendantsAndSelf().stream().filter(node -> node.syntaxKind() == SyntaxKind.BINARY).findFirst().orElseThrow();
      var concatenation = scope.stringConcatenation(plus.nodeId()).orElseThrow();
      assertEquals(Optional.of(true), concatenation.leftIsString().knownValue());
      assertEquals(Optional.of(false), concatenation.rightIsString().knownValue());
      assertEquals(Optional.of(false), concatenation.compileTimeConstant().knownValue());
    }
  }

  private static void assertMethodFacts(AstResult result, String source, String sampleKey, String boxKey) {
    var make = result.body(sampleKey + "#make()").orElseThrow();
    var creation = make.root().descendantsAndSelf().stream().filter(node -> node.syntaxKind() == SyntaxKind.OBJECT_CREATION)
        .findFirst().orElseThrow();
    assertSame(creation, result.aggregate().node(creation.nodeId()).orElseThrow());
    assertEquals(Optional.of(boxKey + "#<init>(java.lang.Object)"), creation.requiredReference().symbolKey());
    assertEquals("java.lang.Integer", make.useDecision(creation.nodeId(), SyntaxRole.ARGUMENT, 0).orElseThrow().selectedTarget().erasedName());
    assertEquals(InvocationApplicabilityMode.FIXED, make.invocationArity(creation.nodeId()).orElseThrow().mode());
    var literal = result.body(sampleKey + "#literal()").orElseThrow().root().descendantsAndSelf().stream()
        .filter(node -> node.syntaxKind() == SyntaxKind.LITERAL).findFirst().orElseThrow();
    var rawLiteral = "tr" + "\\" + "u0000ue";
    assertEquals("true", literal.value(SyntaxValue.Literal.class).text());
    assertEquals(source.indexOf(rawLiteral), literal.origin().orElseThrow().startOffset());
    assertEquals(source.indexOf(rawLiteral) + rawLiteral.length(), literal.origin().orElseThrow().endOffsetExclusive());
    assertFalse(result.program().methods().stream().anyMatch(method -> method.name().startsWith("constructorSelection")));
  }

  private static String moduleTypeKey(String name) {
    return new JavaTypeDeclarationIdentity(Optional.empty(), name).declarationKey();
  }

  private static Map<String, GraphIdentity> graphIdentitiesByMethod(AnalysisRun run) {
    return run.representation().cfg().orElseThrow().methods().stream().map(method -> method.graph().orElseThrow())
        .collect(Collectors.toMap(ControlFlowGraph::methodKey, ControlFlowGraph::identity));
  }

  private static void assertCompletedRunGraphWrites(AnalysisRun run, AstRepositoryDriverStub driver) {
    var runKey = run.identity().key();
    var astKey = run.representation().ast().result().orElseThrow().identity().astResultKey();
    var graphs = run.representation().cfg().orElseThrow().methods().stream().map(outcome -> outcome.graph().orElseThrow()).toList();
    var expectedGraphs = graphs.stream().map(graph -> graph.graphId()).sorted().toList();
    assertEquals(2, expectedGraphs.size());
    var writtenGraphs = driver.statements.stream().filter(statement -> statement.query()
        .startsWith(RUN_NODE_CREATE + "ControlFlowGraph`)")).map(statement -> statement.parameters().get("properties")).toList();
    assertEquals(expectedGraphs, writtenGraphs.stream().map(row -> row.get("key").asString()).sorted().toList());
    for (var row : writtenGraphs) {
      var graph = graphs.stream().filter(candidate -> candidate.graphId().equals(row.get("key").asString())).findFirst().orElseThrow();
      var graphIdentity = graph.identity();
      assertEquals(Map.of("key", graph.graphId(), "runId", runKey, "astResultKey", graphIdentity.astIdentity().astResultKey(),
          "methodKey", graph.methodKey(), "cfgProfileVersion", graphIdentity.cfgProfileVersion(), "graphModelVersion",
          graphIdentity.graphModelVersion(), "canonicalContentDigest", graphIdentity.canonicalContentDigest(),
          "sourceOccurrenceKey", graph.body().sourceOccurrenceKey().orElseThrow()),
          row.asMap());
      assertEquals(astKey, graphIdentity.astIdentity().astResultKey());
    }
    var methodKeysByAnalysis = driver.statements.stream()
        .filter(statement -> statement.query().startsWith(RUN_NODE_CREATE + "MethodAnalysis`)"))
        .map(statement -> statement.parameters().get("properties"))
        .collect(Collectors.toMap(row -> row.get("key").asString(), row -> row.get("methodKey").asString()));
    var graphLinks = driver.statements.stream().filter(statement -> statement.query().startsWith(RUN_RELATIONSHIP_SCOPE + "`HAS_CFG`]"))
        .collect(Collectors.toMap(statement -> statement.parameters().get("targetKey").asString(),
            statement -> methodKeysByAnalysis.get(statement.parameters().get("sourceKey").asString())));
    assertEquals(graphs.stream().collect(Collectors.toMap(graph -> graph.graphId(), graph -> graph.methodKey())), graphLinks);
  }

  @TestFactory
  Stream<DynamicTest> givenCapturedPathSyntax_whenRetainedSourceIsRepublished_thenCanonicalSourceLinkIsWritten() {
    // Arrange
    var sharedRoot = "//server/share/captured";
    var windows = DynamicTest.dynamicTest("givenCapturedWindowsPaths_whenRetainedSourceIsRepublished_thenCanonicalSourceLinkIsWritten",
        () -> assertRestoredSourcePublication(Syntax.WINDOWS, sharedRoot, "src/Sample.java", RootKind.WINDOWS_UNC));
    var posix = DynamicTest.dynamicTest("givenCapturedPosixPaths_whenRetainedSourceIsRepublished_thenCanonicalSourceLinkIsWritten",
        () -> assertRestoredSourcePublication(Syntax.POSIX, sharedRoot, "src/Sample.java", RootKind.POSIX_ABSOLUTE));

    // Act and assert in each case.
    return Stream.of(windows, posix);
  }

  private static void assertRestoredSourcePublication(Syntax syntax, String rootText, String relativeText, RootKind rootKind) {
    // Arrange
    var root = CapturedLocation.parse(syntax, rootText);
    var relative = CapturedLocation.parse(syntax, relativeText);
    var snapshot = InputSnapshot.fromSources(root, List.of(SourceFile.fromContent(relative, BRANCHING)));
    var production = new AstProductionRequest(snapshot, CONFIGURATION, PROFILE);
    var astWrite = new AstRepositoryDriverStub();
    var astRead = new AstRepositoryDriverStub();
    var runWrite = AstRepositoryDriverStub.completedRuns();

    // Act
    var produced = JavaFrontends.standard().produce(production);
    var original = produced.result().orElseThrow();
    var identity = original.identity();
    astWrite.lockedAstSubject = identity.astResultKey();
    var retention = AnalysisCapabilities.astRetention(astFactory(astWrite)::openRetention)
        .retainAst(new AstPublicationRequest(produced, PublicationIntent.SAVE_COMPLETE_AST));
    astRead.stored = astWrite.writtenAst(identity);
    var lookup = AnalysisCapabilities.astQuery(astFactory(astRead)::openQuery).findAst(identity);
    var restoredOutcome = lookup.outcome().orElseThrow();
    var restored = restoredOutcome.result().orElseThrow();
    var derived = deriveAndSaveAllBodies(restoredOutcome, runWrite);
    var runKey = derived.identity().key();

    // Assert
    assertPublication(retention, PublicationIntent.SAVE_COMPLETE_AST, Optional.of(new Ast(identity)), PublicationStatus.SAVED,
        CommitKnowledge.KNOWN_COMMIT);
    assertEquals("driver.close", astWrite.events.getLast());
    assertEquals(AstLookupStatus.FOUND, lookup.status());
    assertEquals(identity, lookup.requestedIdentity());
    assertEquals(identity, restored.identity());
    assertArrayEquals(AstCodec.encode(original), AstCodec.encode(restored));
    assertAstStatements(identity, astRead.statements, AST_RESULT_LOOKUP, AST_NODE_LOOKUP, AST_RELATIONSHIP_LOOKUP);
    assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), astRead.events);
    var restoredRoot = restored.snapshot().sourceRoot();
    var restoredFile = restored.snapshot().sourceFiles().getFirst();
    assertEquals(root, restoredRoot);
    assertEquals(rootKind, restoredRoot.rootKind());
    assertEquals(syntax, restoredRoot.syntax());
    assertEquals(relative, restoredFile.relativePath());
    assertEquals("src/Sample.java", restoredFile.canonicalRelativePath());
    assertEquals(AnalysisOperation.DERIVE_EXISTING, derived.identity().operation());
    assertEquals(new AvailableSource(identity), derived.identity().source());
    assertSame(restoredOutcome, derived.representation().ast());
    var methodKeys = List.of(methodKey(produced, "choose"), methodKey(produced, "fallback"));
    var selection = assertInstanceOf(ExistingSelection.class, derived.identity().selection());
    assertEquals(identity, selection.request().astIdentity());
    assertEquals(CFG, selection.request().profile());
    assertEquals(methodKeys.stream().sorted().toList(), selection.request().methodKeys().stream().sorted().toList());
    var graphs = derived.representation().cfg().orElseThrow().methods().stream().map(method -> method.graph().orElseThrow()).toList();
    assertEquals(selection.request().methodKeys(), graphs.stream().map(graph -> graph.methodKey()).toList());
    assertTrue(graphs.stream().allMatch(graph -> identity.equals(graph.identity().astIdentity())));
    assertEquals(AnalysisCompletion.COMPLETE, derived.completion());
    assertTrue(derived.publicationEligibility().eligible(), () -> derived.publicationEligibility().toString());
    assertEquals(List.of(), derived.publicationEligibility().impediments());
    assertRestoredSourceWrites(runWrite, runKey, identity, restoredFile, restored.snapshot());
    assertCompletedRunGraphWrites(derived, runWrite);
  }

  private static AnalysisRun deriveAndSaveAllBodies(AstOutcome outcome, AstRepositoryDriverStub write) {
    var source = outcome.result().orElseThrow();
    var methodKeys = source.program().methods().stream().filter(JavaMethod::hasBody).map(JavaMethod::methodKey).toList();
    var request = new CfgRequest(source.identity(), methodKeys, CFG);
    var derived = AnalysisCapabilities.existingSourceDerivation(CfgDerivers.standard()).deriveExisting(outcome, request);
    try (var repository = runRepository(write).open(RepositoryOperationContext.saveCompletedRun(derived.identity().key()))) {
      repository.save(derived);
    }
    return derived;
  }

  private static void assertRestoredSourceWrites(AstRepositoryDriverStub write, String runKey, AstIdentity identity, SourceFile restoredFile,
      InputSnapshot restoredSnapshot) {
    var sourceKey = "source:aeb17382db57c703c3a1eb653d92ba2288ed4a4b8680c22d250b6a1654be25a5";
    var snapshotDigest = "snapshot:f91ae7257014414eceb72643c2412969aa7df86a3dbd2a463b469e7d61477e1d";
    var snapshotKey = "input-snapshot:2b1a60735541a303bead7c54753a6c6836c5c7a73a0ca344bdd9318305305a0e";
    var relationshipKey = "relationship:63b062c4e164fdc371158d2d392d1c846e9f3a2c74da55a2ebd710014420bca4";
    assertNotEquals(identity.astResultKey(), runKey);
    assertEquals(sourceKey, restoredFile.sourceFileKey());
    assertEquals(snapshotDigest, restoredSnapshot.snapshotDigest());
    var replacement = write.statements.getFirst();
    assertEquals("MATCH (entity:AnalysisEntity {runId: $runId}) DETACH DELETE entity", replacement.query());
    assertEquals(Map.of("runId", runKey), replacement.parameters().asMap());
    var runRows = writtenRunNodes(write, "AnalysisRun");
    assertEquals(List.of(Map.of("runId", runKey, "key", runKey, "completion", "COMPLETE", "astResultKey", identity.astResultKey(),
        "operation", "DERIVE_EXISTING")), runRows);
    var sourceRows = writtenRunNodes(write, "SourceFile");
    assertEquals(List.of(Map.of("runId", runKey, "key", sourceKey, "relativePath", "src/Sample.java", "content", BRANCHING,
        "contentDigest", "3aecd0e71434b7e56c6c3d716232bbfaac13617bab606c410857c771987bce57")), sourceRows);
    var links = write.statements.stream().filter(statement -> statement.query().startsWith(RUN_RELATIONSHIP_SCOPE + "`HAS_SOURCE`]"))
        .map(statement -> statement.parameters().asMap()).toList();
    assertEquals(List.of(Map.of("runId", runKey, "sourceKey", snapshotKey, "targetKey", sourceKey,
        "properties", Map.of("runId", runKey, "key", relationshipKey))), links);
    assertEquals(List.of("session.open:0", "session.close:0", "session.open:1", "write.begin", "callback.return",
        "write.acknowledged", "session.close:1", "driver.close"), write.events);
  }

  private static List<Map<String, Object>> writtenRunNodes(AstRepositoryDriverStub write, String label) {
    return write.statements.stream().filter(statement -> statement.query().equals(RUN_NODE_CREATE + label + "`) SET entity = $properties"))
        .map(statement -> statement.parameters().get("properties").asMap()).toList();
  }

  @Test
  void givenCompleteSourceWithRefusedCfg_whenCliRequestsPublication_thenRefusalKeepsItsQualificationAndAcquiresNothing()
      throws IOException {
    // Arrange
    Files.writeString(directory.resolve("Sample.java"),
        "interface Sample { static int run(int value) { (value) = 1; return value; } }");
    var runner = CliPublicationReporting.runner(NO_AST_STORAGE, NO_RUN_STORAGE);
    var output = new StringWriter();
    var error = new StringWriter();

    // Act
    var invocation = runPersistingCommand(runner, output, error);

    // Assert
    var observed = assertInstanceOf(AnalyzeCommandOutcome.Executed.class, invocation.outcome()).execution();
    var run = observed.run();
    var ast = run.representation().ast();
    assertEquals(AstCompletion.COMPLETE, ast.completion());
    assertEquals(AnalysisCompletion.PARTIAL, run.completion());
    assertFalse(run.isPublishable());
    assertEquals(List.of(Impediment.RUN_NOT_COMPLETE, Impediment.CFG_NOT_COMPLETE, Impediment.ERROR_DIAGNOSTICS),
        run.publicationEligibility().impediments());
    var reason = assertInstanceOf(RequestQualificationReason.Method.class, run.qualification().reasons().getFirst());
    assertSame(run.representation().cfg().orElseThrow().methods().getFirst(), reason.outcome());
    assertEquals(List.of(MethodCoverageState.UNSUPPORTED), run.methodCoverages().stream().map(MethodCoverage::state).toList());
    assertPublication(observed.publication(), PublicationIntent.SAVE_COMPLETED, Optional.of(new CompletedRun(run.identity().key())),
        PublicationStatus.NOT_ELIGIBLE, CommitKnowledge.NOT_STARTED);
    assertEquals(CommandExitPolicy.EXIT_INCOMPLETE, invocation.exitCode());
    assertTrue(output.toString().lines().toList().containsAll(List.of(
        "Completion: PARTIAL", "Method CFG: \"" + methodKey(ast, "run") + "\" UNSUPPORTED",
        "Repository: NOT_ELIGIBLE", "Publication impediments: RUN_NOT_COMPLETE, CFG_NOT_COMPLETE, ERROR_DIAGNOSTICS")),
        output.toString());
    assertTrue(error.toString().lines().anyMatch("  Severity: ERROR"::equals), error.toString());
  }

  @Test
  void givenUnmatchedAdapterWriteAndCleanupFailures_whenCliPublishes_thenTheAbruptExitReportsExactOrderedEvidence()
      throws IOException {
    // Arrange
    Files.writeString(directory.resolve("Sample.java"), BRANCHING);
    var driver = AstRepositoryDriverStub.completedRuns();
    var primary = new IllegalStateException("Unmatched \"write\"\nobservation");
    var sessionCleanup = new IllegalStateException("Session cleanup observation");
    var driverCleanup = new IllegalStateException("Driver cleanup observation");
    driver.writeFailure = primary;
    driver.failingClose = 1;
    driver.closeFailure = sessionCleanup;
    driver.driverCloseFailure = driverCleanup;
    var computation = AnalysisCapabilities.computation(JavaFrontends.standard(), CfgDerivers.standard());
    var execution = AnalysisCapabilities.execution(computation, NO_AST_STORAGE, runRepository(driver));
    var original = new AtomicReference<AnalysisPublicationException>();
    AnalysisUseCase observedExecution = request -> {
      try {
        return execution.execute(request);
      } catch (AnalysisPublicationException failure) {
        original.set(failure);
        throw failure;
      }
    };
    var output = new StringWriter();
    var error = new StringWriter();

    // Act
    var failure = assertThrows(AnalysisPublicationException.class,
        () -> runPersistingCommand(CliPublicationReporting.runner(observedExecution), output, error));

    // Assert
    assertSame(original.get(), failure);
    assertSame(primary, failure.getCause());
    var run = assertInstanceOf(Coordinated.class, failure.subject()).run();
    assertTrue(run.publicationEligibility().eligible());
    var context = RepositoryOperationContext.saveCompletedRun(run.identity().key());
    assertEquals(context, failure.context());
    assertEquals(run.identity().key(), driver.statements.getFirst().parameters().get("runId").asString());
    var carrier = assertInstanceOf(Neo4jRepositoryOperationException.class, failure.failure());
    assertEquals(Neo4jRepositoryPhase.REPLACEMENT, carrier.phase());
    assertEquals(Optional.of(CommitKnowledge.UNKNOWN), carrier.knowledge());
    var cleanup = List.of(carrier.getSuppressed());
    assertEquals(2, cleanup.size());
    assertSame(sessionCleanup, assertInstanceOf(Neo4jRepositoryOperationException.class, cleanup.getFirst()).effectivePrimary());
    assertSame(driverCleanup, assertInstanceOf(Neo4jRepositoryOperationException.class, cleanup.getLast()).effectivePrimary());
    assertEquals(List.of("session.open:0", "session.close:0", "session.open:1", "write.begin", "callback.return",
        "session.close:1", "driver.close"), driver.events);
    assertEquals("", output.toString());
    var diagnostic = error.toString();
    assertTrue(diagnostic.startsWith("Publication aborted: "), diagnostic);
    assertTrue(diagnostic.contains("  Message: \"Unmatched \\\"write\\\"\\nobservation\""), diagnostic);
    assertTrue(diagnostic.contains("  Operation subject: COMPLETED_RUN \"" + run.identity().key() + "\""), diagnostic);
    assertTrue(diagnostic.lines().anyMatch("  Commit knowledge: UNKNOWN"::equals), diagnostic);
    assertEquals(List.of("  Adapter phase: \"REPLACEMENT\"", "  Adapter phase: \"PUBLICATION_SESSION_CLOSE\"",
        "  Adapter phase: \"REPOSITORY_CLOSE\""), diagnostic.lines().filter(line -> line.startsWith("  Adapter phase:")).toList());
  }

  @Test
  void givenAstOnlyAndUnavailableSource_whenCoordinated_thenQualificationAndIneligibilityStayIndependentOfStorage() {
    // Arrange
    var computation = AnalysisCapabilities.computation(JavaFrontends.standard(), (source, request) -> {
      throw new AssertionError("Unselected or unavailable source must not invoke CFG derivation");
    });
    var execution = AnalysisCapabilities.execution(computation, NO_AST_STORAGE, NO_RUN_STORAGE);
    var emptySource = new AstProductionRequest(InputSnapshot.fromSources(capturedAbsolute(directory), List.of()), CONFIGURATION, PROFILE);
    var selection = new CfgSelection(List.of("missing"), CFG);

    // Act
    var astOnly = execution.execute(new AnalysisRequest(new AnalysisComputationRequest(source(BRANCHING), Optional.empty()),
        PublicationIntent.SAVE_COMPLETED));
    var unavailable = execution.execute(new AnalysisRequest(new AnalysisComputationRequest(emptySource, Optional.of(selection)),
        PublicationIntent.SAVE_COMPLETE_AST));

    // Assert
    assertEquals(AnalysisCompletion.COMPLETE, astOnly.run().completion());
    assertEquals(AnalysisOperation.AST_ONLY, astOnly.run().identity().operation());
    assertSame(NotRequested.INSTANCE, astOnly.run().identity().selection());
    assertTrue(astOnly.run().representation().cfg().isEmpty());
    assertPublication(astOnly.publication(), PublicationIntent.SAVE_COMPLETED, Optional.of(new CompletedRun(astOnly.run().identity().key())),
        PublicationStatus.NOT_ELIGIBLE, CommitKnowledge.NOT_STARTED);
    assertEquals(AnalysisCompletion.REJECTED, unavailable.run().completion());
    var ast = unavailable.run().representation().ast();
    assertTrue(ast.result().isEmpty());
    assertTrue(unavailable.run().representation().cfg().isEmpty());
    assertEquals(new UnavailableSource(PROFILE.version(), ast.sourceSubjectDigest()), unavailable.run().identity().source());
    assertEquals(new ProductionSelection(Optional.empty(), selection), unavailable.run().identity().selection());
    assertEquals(List.of(new RequestQualificationReason.Source(ast)), unavailable.run().qualification().reasons());
    assertEquals(ast.diagnostics(), unavailable.run().diagnostics().values());
    assertPublication(unavailable.publication(), PublicationIntent.SAVE_COMPLETE_AST, Optional.empty(), PublicationStatus.NOT_ELIGIBLE,
        CommitKnowledge.NOT_STARTED);
  }

  @Test
  void givenNativeCfgRefusal_whenCompleteAstIsPublished_thenTheSourceIsSavedWithoutRewritingTheRun() {
    // Arrange
    var computation = AnalysisCapabilities.computation(JavaFrontends.standard(), CfgDerivers.standard());
    var source = source("""
        interface Sample {
          static int refused() {
            java.util.function.IntSupplier next = () -> 1;
            return next.getAsInt();
          }
        }
        """);
    var driver = new AstRepositoryDriverStub();
    var execution = AnalysisCapabilities.execution(computation, astFactory(driver)::openRetention, NO_RUN_STORAGE);
    var request = new AnalysisComputationRequest(source, Optional.of(CfgSelection.allBodies(CFG)));

    // Act
    var saved = execution.execute(new AnalysisRequest(request, PublicationIntent.SAVE_COMPLETE_AST));

    // Assert
    var run = saved.run();
    var ast = run.representation().ast();
    var original = ast.result().orElseThrow();
    assertEquals(AstCompletion.COMPLETE, ast.completion());
    assertEquals(AnalysisCompletion.PARTIAL, run.completion());
    var cfg = run.representation().cfg().orElseThrow();
    assertEquals(List.of(methodKey(ast, "refused")), cfg.request().methodKeys());
    var refusal = cfg.methods().getFirst();
    assertEquals(MethodCfgState.UNSUPPORTED, refusal.state());
    assertTrue(refusal.graph().isEmpty());
    var reason = assertInstanceOf(RequestQualificationReason.Method.class, run.qualification().reasons().getFirst());
    assertSame(refusal, reason.outcome());
    var blocker = refusal.blockers().getFirst();
    assertEquals(SyntaxKind.LAMBDA_EXPRESSION, original.node(blocker.occurrence().orElseThrow()).orElseThrow().syntaxKind());
    assertSame(blocker.diagnostic(), cfg.diagnostics().getFirst());
    assertSame(blocker.diagnostic(), run.diagnostics().values().getFirst());
    assertEquals(List.of(run.diagnostics().occurrences().getFirst()), run.diagnostics().relatedTo(reason));
    assertPublication(saved.publication(), PublicationIntent.SAVE_COMPLETE_AST, Optional.of(new Ast(original.identity())),
        PublicationStatus.SAVED, CommitKnowledge.KNOWN_COMMIT);
    assertEquals(Map.of("scope", original.identity().astResultKey()), driver.statements.getFirst().parameters().asMap());
    assertEquals("driver.close", driver.events.getLast());
  }

  @Test
  void givenRecoverableCfgFailure_whenCoordinatingCompleteAstRetention_thenAdapterWritesSourceAndRunKeepsFailedCoverage() {
    // Arrange
    var cause = new IllegalStateException("Controlled CFG construction failure");
    var driver = new AstRepositoryDriverStub();
    var reader = new AstRepositoryDriverStub();
    var computation = AnalysisCapabilities.computation(JavaFrontends.standard(), (ast, selection) -> {
      driver.lockedAstSubject = ast.identity().astResultKey();
      return RecoverableCfgFailures.atMethod(selection.methodKeys().getFirst(), cause).derive(ast, selection);
    });
    var execution = AnalysisCapabilities.execution(computation, astFactory(driver)::openRetention, NO_RUN_STORAGE);
    var request = new AnalysisComputationRequest(source("interface Sample { static int value() { return 1; } }"),
        Optional.of(CfgSelection.allBodies(CFG)));

    // Act
    var saved = execution.execute(new AnalysisRequest(request, PublicationIntent.SAVE_COMPLETE_AST));
    var run = saved.run();
    var coverage = run.methodCoverages();
    var ast = run.representation().ast();
    var result = ast.result().orElseThrow();
    reader.stored = driver.writtenAst(result.identity());
    var lookup = AnalysisCapabilities.astQuery(astFactory(reader)::openQuery).findAst(result.identity());

    // Assert
    assertEquals(AstCompletion.COMPLETE, ast.completion());
    assertEquals(AnalysisCompletion.FAILED, run.completion());
    assertEquals(List.of(MethodCoverageState.FAILED), coverage.stream().map(MethodCoverage::state).toList());
    var method = result.program().methods().getFirst();
    var failed = run.representation().cfg().orElseThrow().methods().getFirst();
    assertSame(method, coverage.getFirst().declaration());
    assertEquals(coverage.getFirst(), run.methodCoverage(method.methodKey()).orElseThrow());
    assertSame(failed, coverage.getFirst().cfg().orElseThrow());
    assertSame(cause, failed.failure().orElseThrow());
    var reason = assertInstanceOf(RequestQualificationReason.Method.class, run.qualification().reasons().getFirst());
    assertSame(failed, reason.outcome());
    assertSame(failed.diagnostics().getFirst(), run.diagnostics().values().getFirst());
    assertEquals(List.of(run.diagnostics().occurrences().getFirst()), run.diagnostics().relatedTo(reason));
    assertPublication(saved.publication(), PublicationIntent.SAVE_COMPLETE_AST, Optional.of(new Ast(result.identity())),
        PublicationStatus.SAVED, CommitKnowledge.KNOWN_COMMIT);
    assertEquals(Map.of("scope", result.identity().astResultKey()), driver.statements.getFirst().parameters().asMap());
    assertTrue(driver.events.contains("write.acknowledged"));
    assertEquals("driver.close", driver.events.getLast());
    assertTrue(driver.queries.stream().noneMatch(query -> query.contains(":AnalysisEntity")));
    assertEquals(AstLookupStatus.FOUND, lookup.status());
    assertEquals(result.identity(), lookup.requestedIdentity());
    var retained = lookup.outcome().orElseThrow().result().orElseThrow();
    assertEquals(result.identity(), retained.identity());
    assertArrayEquals(AstCodec.encode(result), AstCodec.encode(retained));
    assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), reader.events);
  }

  @Test
  void givenDeclaredCfgConstructionConditions_whenDerivingEstablishedSource_thenReturnedFailureAndAbruptProgressKeepNativeOwners() {
    // Arrange
    var ast = JavaFrontends.standard().produce(source(BRANCHING));
    var result = ast.result().orElseThrow();
    var first = methodKey(ast, "choose");
    var second = methodKey(ast, "fallback");
    var request = new CfgRequest(result.identity(), List.of(first, second), CFG);
    var expectedProgress = CfgDerivers.standard().derive(result, new CfgRequest(result.identity(), List.of(first), CFG)).methods();
    var cause = new IllegalStateException("Controlled CFG construction failure");
    var carrier = new CfgDerivationException(request, expectedProgress, cause);
    var recoverable = AnalysisCapabilities.existingSourceDerivation(RecoverableCfgFailures.atMethod(second, cause));
    var abrupt = AnalysisCapabilities.existingSourceDerivation((source, cfgRequest) -> {
      assertSame(result, source);
      assertSame(request, cfgRequest);
      throw carrier;
    });

    // Act
    var run = recoverable.deriveExisting(ast, request);
    var interrupted = assertThrows(AnalysisDerivationException.class, () -> abrupt.deriveExisting(ast, request));

    // Assert
    assertEquals(AstCompletion.COMPLETE, ast.completion());
    assertEquals(AnalysisCompletion.FAILED, run.completion());
    assertSame(ast, run.representation().ast());
    assertSame(request, assertInstanceOf(ExistingSelection.class, run.identity().selection()).request());
    var cfg = run.representation().cfg().orElseThrow();
    assertSame(request, cfg.request());
    assertEquals(List.of(MethodCfgState.AVAILABLE, MethodCfgState.FAILED), cfg.methods().stream().map(method -> method.state()).toList());
    var progress = cfg.methods().getFirst().graph().orElseThrow();
    assertEquals(expectedProgress.getFirst().graph().orElseThrow().identity(), progress.identity());
    assertEquals(result.bodyRef(first).orElseThrow(), progress.body());
    var failed = cfg.methods().getLast();
    assertEquals(result.bodyRef(second), failed.body());
    assertTrue(failed.graph().isEmpty());
    assertSame(cause, failed.failure().orElseThrow());
    var reason = assertInstanceOf(RequestQualificationReason.Method.class, run.qualification().reasons().getFirst());
    assertSame(failed, reason.outcome());
    assertEquals(List.of("control-flow.construction-failed"), run.diagnostics().values().stream().map(diagnostic -> diagnostic.code()).toList());
    assertSame(cfg.diagnostics().getFirst(), run.diagnostics().values().getFirst());
    assertEquals(List.of(run.diagnostics().occurrences().getFirst()), run.diagnostics().relatedTo(reason));
    assertSame(ast, interrupted.ast());
    assertSame(carrier, interrupted.derivationFailure());
    assertSame(request, interrupted.derivationFailure().request());
    assertSame(cause, interrupted.derivationFailure().getCause());
    assertEquals(expectedProgress, interrupted.derivationFailure().completedMethods());
  }

  @Test
  void givenAbruptDerivationWithCompleteAst_whenCoordinatingAstRetention_thenExactFailureEscapesBeforePublication() {
    // Arrange
    var produced = new AtomicReference<AstOutcome>();
    var carrier = new AtomicReference<CfgDerivationException>();
    var cause = new IllegalStateException("Controlled abrupt CFG construction failure");
    var computation = AnalysisCapabilities.computation(input -> {
      var ast = JavaFrontends.standard().produce(input);
      produced.set(ast);
      return ast;
    }, (ast, selection) -> {
      var prefix = new CfgRequest(ast.identity(), List.of(selection.methodKeys().getFirst()), selection.profile());
      var progress = CfgDerivers.standard().derive(ast, prefix).methods();
      var failure = new CfgDerivationException(selection, progress, cause);
      carrier.set(failure);
      throw failure;
    });
    var execution = AnalysisCapabilities.execution(computation, NO_AST_STORAGE, NO_RUN_STORAGE);
    var request = new AnalysisRequest(new AnalysisComputationRequest(source(BRANCHING), Optional.of(CfgSelection.allBodies(CFG))),
        PublicationIntent.SAVE_COMPLETE_AST);

    // Act
    var interrupted = assertThrows(AnalysisDerivationException.class, () -> execution.execute(request));

    // Assert
    var ast = produced.get();
    assertSame(ast, interrupted.ast());
    assertEquals(AstCompletion.COMPLETE, ast.completion());
    assertSame(carrier.get(), interrupted.derivationFailure());
    assertSame(cause, interrupted.derivationFailure().getCause());
    var result = ast.result().orElseThrow();
    var first = methodKey(ast, "choose");
    assertEquals(new CfgRequest(result.identity(), List.of(first, methodKey(ast, "fallback")), CFG), carrier.get().request());
    var progress = carrier.get().completedMethods();
    assertEquals(1, progress.size());
    assertEquals(first, progress.getFirst().methodKey());
    assertEquals(MethodCfgState.AVAILABLE, progress.getFirst().state());
    assertEquals(result.bodyRef(first).orElseThrow(), progress.getFirst().graph().orElseThrow().body());
  }

  @Test
  void givenUnacknowledgedWriteAndUnmatchedPostCommitClosure_whenPublishing_thenBothExitsKeepTheirOwnComputedRunAndKnowledge() {
    // Arrange
    var computation = AnalysisCapabilities.computation(JavaFrontends.standard(), CfgDerivers.standard());
    var observed = new AtomicReference<AnalysisRun>();
    var request = new AnalysisRequest(new AnalysisComputationRequest(source(BRANCHING), Optional.of(CfgSelection.allBodies(CFG))),
        PublicationIntent.SAVE_COMPLETED);
    var unacknowledged = AstRepositoryDriverStub.completedRuns();
    var writeFailure = new Neo4jException("Controlled managed-write acknowledgement failure");
    unacknowledged.writeFailure = writeFailure;
    var committed = AstRepositoryDriverStub.completedRuns();
    var closeFailure = new IllegalStateException("Controlled failure after managed-write acknowledgement");
    committed.driverCloseFailure = closeFailure;
    var normal = AnalysisCapabilities.execution(computation, NO_AST_STORAGE, runRepository(unacknowledged));
    var abrupt = AnalysisCapabilities.execution(input -> {
      var run = computation.analyze(input);
      observed.set(run);
      return run;
    }, NO_AST_STORAGE, runRepository(committed));

    // Act
    var returned = normal.execute(request);
    var interrupted = assertThrows(AnalysisPublicationException.class, () -> abrupt.execute(request));

    // Assert
    var context = RepositoryOperationContext.saveCompletedRun(returned.run().identity().key());
    var publication = returned.publication();
    assertEquals(PublicationIntent.SAVE_COMPLETED, publication.intent());
    assertEquals(PublicationStatus.FAILED, publication.status());
    assertEquals(Optional.of(context.subject()), publication.subjectIdentity());
    assertEquals(CommitKnowledge.UNKNOWN, publication.knowledge());
    var replacement = assertInstanceOf(Neo4jRepositoryOperationException.class, publication.failure().orElseThrow().carrier());
    assertEquals(context, replacement.context());
    assertEquals(Neo4jRepositoryPhase.REPLACEMENT, replacement.phase());
    assertSame(writeFailure, assertInstanceOf(RepositoryException.class, replacement.effectivePrimary()).getCause());
    assertEquals(AnalysisCompletion.COMPLETE, returned.run().completion());
    assertTrue(unacknowledged.events.contains("callback.return"));
    assertFalse(unacknowledged.events.contains("write.acknowledged"));
    assertEquals("driver.close", unacknowledged.events.getLast());
    assertEquals(context, interrupted.context());
    assertSame(observed.get(), assertInstanceOf(Coordinated.class, interrupted.subject()).run());
    assertEquals(returned.run().identity(), observed.get().identity());
    assertEquals(AnalysisCompletion.COMPLETE, observed.get().completion());
    var close = assertInstanceOf(Neo4jRepositoryOperationException.class, interrupted.failure());
    assertEquals(Neo4jRepositoryPhase.REPOSITORY_CLOSE, close.phase());
    assertEquals(Optional.of(CommitKnowledge.KNOWN_COMMIT), close.knowledge());
    assertSame(closeFailure, interrupted.getCause());
    assertEquals(List.of("session.open:0", "session.close:0", "session.open:1", "write.begin", "callback.return",
        "write.acknowledged", "session.close:1", "driver.close"), committed.events);
  }

  @Test
  void givenAbsentAndUnsupportedRows_whenQueried_thenOnlyTheirExactNormalLookupStatesAreReturned() {
    // Arrange
    var identity = JavaFrontends.standard().produce(source(BRANCHING)).result().orElseThrow().identity();
    var absent = new AstRepositoryDriverStub();
    var incompatible = new AstRepositoryDriverStub();
    incompatible.version = "java-source/unsupported";

    // Act
    var missing = AnalysisCapabilities.astQuery(astFactory(absent)::openQuery).findAst(identity);
    var unsupported = AnalysisCapabilities.astQuery(astFactory(incompatible)::openQuery).findAst(identity);

    // Assert
    assertEquals(new AstLookup(identity, AstLookupStatus.NOT_FOUND, Optional.empty(), Optional.empty()), missing);
    assertEquals(new AstLookup(identity, AstLookupStatus.INCOMPATIBLE, Optional.empty(), Optional.of("java-source/unsupported")), unsupported);
    assertAstStatements(identity, absent.statements, AST_RESULT_LOOKUP, AST_ENTITY_SCOPE + "count(entity) AS count");
    assertAstStatements(identity, incompatible.statements, AST_RESULT_LOOKUP);
    for (var driver : List.of(absent, incompatible)) {
      assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), driver.events);
    }
  }

  @Test
  void givenRetiredRootWithMalformedPayload_whenQueried_thenMetadataRefusesItAndSessionCloseFailureTakesPrecedence()
      throws IOException {
    // Arrange
    var fixture = HistoricalAstFixtures.read(21);
    var identity = fixture.identity();
    var root = HistoricalAstFixtures.storedRoot(fixture).root();
    var properties = new HashMap<>(root.properties());
    properties.put("payload", "not base64!");
    var stored = new Neo4jAstProjection(identity, List.of(new Neo4jNode(root.key(), root.label(), properties)), List.of());
    var refused = new AstRepositoryDriverStub();
    refused.stored = stored;
    var unclosed = new AstRepositoryDriverStub();
    unclosed.stored = stored;
    unclosed.failingClose = 0;
    var closeFailure = new Neo4jException("Controlled retired-result read-session close failure");
    unclosed.closeFailure = closeFailure;

    // Act
    var lookup = AnalysisCapabilities.astQuery(astFactory(refused)::openQuery).findAst(identity);
    var failure = assertThrows(Neo4jRepositoryOperationException.class,
        () -> AnalysisCapabilities.astQuery(astFactory(unclosed)::openQuery).findAst(identity));

    // Assert
    assertEquals(new AstLookup(identity, AstLookupStatus.INCOMPATIBLE, Optional.empty(), Optional.of("java-source/21")), lookup);
    assertEquals(Neo4jRepositoryPhase.READ_SESSION_CLOSE, failure.phase());
    assertEquals(RepositoryOperationContext.queryAst(identity), failure.context());
    assertEquals(Optional.of(CommitKnowledge.NOT_STARTED), failure.knowledge());
    assertSame(closeFailure, assertInstanceOf(RepositoryException.class, failure.effectivePrimary()).getCause());
    for (var driver : List.of(refused, unclosed)) {
      assertAstStatements(identity, driver.statements, AST_RESULT_LOOKUP);
      assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), driver.events);
    }
  }

  @Test
  void givenMalformedForeignAndUnclosedRows_whenQueried_thenNoneCanBecomeANormalLookup() {
    // Arrange
    var frontend = JavaFrontends.standard();
    var ast = frontend.produce(source(BRANCHING));
    var identity = ast.result().orElseThrow().identity();
    var codec = new Neo4jAstResultCodec();
    var projection = codec.map(ast);
    var malformed = new AstRepositoryDriverStub();
    malformed.stored = projection;
    malformed.malformedNodeRecords = true;
    var foreign = new AstRepositoryDriverStub();
    foreign.stored = codec.map(frontend.produce(source(BRANCHING.replace("13", "17"))));
    var unclosed = new AstRepositoryDriverStub();
    unclosed.stored = projection;
    unclosed.failingClose = 0;
    var closeFailure = new Neo4jException("Controlled read-session close failure");
    unclosed.closeFailure = closeFailure;

    // Act
    var invalidRows = assertThrows(Neo4jRepositoryOperationException.class,
        () -> AnalysisCapabilities.astQuery(astFactory(malformed)::openQuery).findAst(identity));
    var invalidIdentity = assertThrows(Neo4jRepositoryOperationException.class,
        () -> AnalysisCapabilities.astQuery(astFactory(foreign)::openQuery).findAst(identity));
    var failedClose = assertThrows(Neo4jRepositoryOperationException.class,
        () -> AnalysisCapabilities.astQuery(astFactory(unclosed)::openQuery).findAst(identity));

    // Assert
    assertNotEquals(identity, foreign.stored.identity());
    for (var invalid : List.of(invalidRows, invalidIdentity)) {
      assertEquals(Neo4jRepositoryPhase.DECODE, invalid.phase());
      assertInstanceOf(IllegalArgumentException.class, invalid.effectivePrimary());
    }
    assertEquals(Neo4jRepositoryPhase.READ_SESSION_CLOSE, failedClose.phase());
    assertSame(closeFailure, assertInstanceOf(RepositoryException.class, failedClose.effectivePrimary()).getCause());
    for (var failure : List.of(invalidRows, invalidIdentity, failedClose)) {
      assertEquals(RepositoryOperationContext.queryAst(identity), failure.context());
      assertEquals(Optional.of(CommitKnowledge.NOT_STARTED), failure.knowledge());
    }
    for (var driver : List.of(malformed, foreign, unclosed)) {
      assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), driver.events);
    }
  }

  @TestFactory
  Stream<DynamicTest> givenOriginalHistoricalFixtures_whenQueried_thenTheirStoredRootsAreRefusedAfterClosure() {
    // Arrange
    var formats = List.of(2, 19, 21);

    // Act
    var observations = formats.stream().map(format -> DynamicTest.dynamicTest(
        "givenOriginalSourceFormat" + format + "_whenQueried_thenItsStoredRootIsRefusedAfterClosure",
        () -> assertHistoricalLookup(format)));

    // Assert
    return observations;
  }

  private static void assertHistoricalLookup(int format) throws IOException {
    // Arrange
    var original = HistoricalAstFixtures.read(format);
    var identity = original.identity();
    var driver = new AstRepositoryDriverStub();
    driver.stored = HistoricalAstFixtures.storedRoot(original);
    driver.malformedNodeRecords = true;

    // Act
    var lookup = AnalysisCapabilities.astQuery(astFactory(driver)::openQuery).findAst(identity);

    // Assert
    assertEquals(AstLookupStatus.INCOMPATIBLE, lookup.status());
    assertEquals(identity, lookup.requestedIdentity());
    assertEquals(Optional.empty(), lookup.outcome());
    assertAstStatements(identity, driver.statements, AST_RESULT_LOOKUP);
    assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), driver.events);
  }

  private AstProductionRequest source(String content) {
    return new AstProductionRequest(InputSnapshot.fromSources(capturedAbsolute(directory),
        List.of(SourceFile.fromContent(capturedPath(Path.of("Sample.java")), content))), CONFIGURATION, PROFILE);
  }

  private CommandInvocation runPersistingCommand(CommandRunner runner, StringWriter output, StringWriter error) {
    return runner.run(new String[] {directory.toString(), "--persist"},
        CommandDestination.throwingWriter(output), CommandDestination.throwingWriter(error));
  }

  private static Neo4jAstResultRepositoryFactory astFactory(AstRepositoryDriverStub driver) {
    return new Neo4jAstResultRepositoryFactory(PublicAnalysisCompositionTest::settings, (uri, auth) -> driver.driver());
  }

  private static AnalysisRunRepositoryFactory runRepository(AstRepositoryDriverStub driver) {
    return Neo4jAnalysisRunRepository.factory(PublicAnalysisCompositionTest::settings, (uri, auth) -> driver.driver());
  }

  private static Neo4jConnectionSettings settings() {
    return new Neo4jConnectionSettings(URI.create("bolt://localhost:7687"), "neo4j", "test", "neo4j");
  }

  private static String methodKey(AstOutcome outcome, String name) {
    return outcome.result().orElseThrow().program().methods().stream().filter(method -> method.name().equals(name))
        .findFirst().orElseThrow().methodKey();
  }

  private static void assertPublication(PublicationOutcome outcome, PublicationIntent intent,
      Optional<PublicationSubjectIdentity> subject, PublicationStatus status, CommitKnowledge knowledge) {
    assertEquals(new PublicationOutcome(intent, subject, status, knowledge, Optional.empty()), outcome);
  }

  private static void assertAstStatements(AstIdentity identity, List<Statement> statements, String... queries) {
    assertEquals(queries.length, statements.size());
    for (var index = 0; index < queries.length; index++) {
      var statement = statements.get(index);
      assertEquals(queries[index], statement.query());
      assertEquals(Map.of("scope", identity.astResultKey()), statement.parameters().asMap());
    }
  }

  private static void assertCompletedRunWrites(Neo4jGraphProjection projection, List<Statement> statements) {
    assertEquals(1 + projection.nodes().size() + projection.relationships().size(), statements.size());
    var writes = statements.iterator();
    var replacement = writes.next();
    assertEquals("MATCH (entity:AnalysisEntity {runId: $runId}) DETACH DELETE entity", replacement.query());
    assertEquals(Map.of("runId", projection.runId()), replacement.parameters().asMap());
    for (var node : projection.nodes()) {
      var write = writes.next();
      assertEquals(RUN_NODE_CREATE + node.label() + "`) SET entity = $properties", write.query());
      assertEquals(Values.parameters("properties", node.properties()).asMap(), write.parameters().asMap(), node.key());
    }
    for (var relationship : projection.relationships()) {
      var write = writes.next();
      assertEquals(RUN_RELATIONSHIP_SCOPE + "`" + relationship.type() + "`]->(target) SET relation = $properties", write.query());
      assertEquals(Values.parameters("runId", projection.runId(), "sourceKey", relationship.sourceKey(),
          "targetKey", relationship.targetKey(), "properties", relationship.properties()).asMap(), write.parameters().asMap(),
          relationship.key());
    }
  }

}

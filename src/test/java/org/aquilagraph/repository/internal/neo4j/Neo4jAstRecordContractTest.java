package org.aquilagraph.repository.internal.neo4j;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.aquilagraph.application.AnalysisCapabilities;
import org.aquilagraph.application.AstLookup;
import org.aquilagraph.application.AstLookupStatus;
import org.aquilagraph.application.CommitKnowledge;
import org.aquilagraph.application.RepositoryOperationContext;
import org.aquilagraph.frontend.JavaFrontends;
import org.aquilagraph.repository.neo4j.Neo4jRepositoryOperationException;
import org.aquilagraph.repository.neo4j.Neo4jRepositoryPhase;
import org.aquilagraph.identity.api.AstIdentity;
import org.aquilagraph.identity.api.CapturedLocation;
import org.aquilagraph.identity.api.CapturedLocation.RootKind;
import org.aquilagraph.identity.api.CapturedLocation.Syntax;
import org.aquilagraph.identity.api.CompilerConfiguration;
import org.aquilagraph.identity.api.InputSnapshot;
import org.aquilagraph.identity.api.JavaRelease;
import org.aquilagraph.identity.api.SourceFile;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.api.AstCompletion;
import org.aquilagraph.source.api.AstContractException;
import org.aquilagraph.source.api.AstOutcome;
import org.aquilagraph.source.api.AstProductionRequest;
import org.aquilagraph.source.api.AstProfile;
import org.aquilagraph.source.api.AstResult;
import org.aquilagraph.source.api.InvocationName;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxNodeKey;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxValue;
import org.aquilagraph.source.retention.AstCodec;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.exceptions.Neo4jException;
import org.neo4j.driver.exceptions.value.Uncoercible;
import org.aquilagraph.source.api.JavaDeclarationModifier;

class Neo4jAstRecordContractTest {
  @TempDir Path directory;

  @Test
  void givenAnEscapedMethodName_whenReadingMatchingRows_thenTheExactOccurrenceResolvesToItsCallAndTarget() throws IOException {
    // Arrange
    var outcome = invocationSource();
    var original = outcome.result().orElseThrow();
    var identity = original.identity();
    var projection = new Neo4jAstResultCodec().map(outcome);

    // Act
    var lookup = query(identity, supplied(projection));

    // Assert
    assertEquals(AstLookupStatus.FOUND, lookup.status());
    var retained = lookup.outcome().orElseThrow().result().orElseThrow();
    assertEquals(identity, retained.identity());
    assertEquals(AstCompletion.COMPLETE, retained.completion());
    assertEquals(original.qualification(), retained.qualification());
    assertEquals(original.diagnostics(), retained.diagnostics());
    var call = selectedCall(retained);
    var originalCall = selectedCall(original);
    var leaf = call.requiredChild(SyntaxRole.METHOD_NAME);
    assertEquals(originalCall.nodeId(), call.nodeId());
    assertEquals(originalCall.requiredChild(SyntaxRole.METHOD_NAME).nodeId(), leaf.nodeId());
    assertEquals(originalCall.invocationName(), call.invocationName());
    var file = retained.snapshot().sourceFiles().getFirst();
    var origin = leaf.origin().orElseThrow();
    assertEquals("r\\u0065ad", file.content().substring(Math.toIntExact(origin.startOffset()), Math.toIntExact(origin.endOffsetExclusive())));
    assertEquals(new InvocationName.Verified("read", origin), call.invocationName());
    var target = retained.program().methods().stream().filter(method -> method.name().equals("read")).findFirst().orElseThrow();
    assertEquals(target.methodKey(), call.requiredReference().symbolKey().orElseThrow());
  }

  @Test
  void givenAValidNameEnvelope_whenItsStoredChildLinkDisagrees_thenEachLookupRejectsTheMaterialization() throws IOException {
    // Arrange
    var outcome = invocationSource();
    var projection = new Neo4jAstResultCodec().map(outcome);
    var identity = projection.identity();
    var call = selectedCall(outcome.result().orElseThrow());
    var link = childLink(projection, call, SyntaxRole.METHOD_NAME);
    var qualifier = storedOccurrence(projection, call.requiredChild(SyntaxRole.QUALIFIER));
    var missing = supplied(projection);
    missing.relationshipRows = rows -> rows.stream().filter(row -> !link.key().equals(row.get("key"))).toList();
    var displaced = supplied(projection);
    displaced.relationshipRows = rows -> changeRow(rows, link.key(), row -> {
      var changed = properties(row);
      assertEquals(2L, changed.put("position", 1L));
      row.put("properties", Map.copyOf(changed));
      return row;
    });
    var redirected = supplied(projection);
    redirected.relationshipRows = rows -> changeRow(rows, link.key(), row -> {
      assertEquals(link.targetKey(), row.put("targetKey", qualifier.key()));
      return row;
    });

    for (var driver : List.of(missing, displaced, redirected)) {
      // Act
      var failure = assertThrows(Neo4jRepositoryOperationException.class, () -> query(identity, driver));

      // Assert
      assertEquals(RepositoryOperationContext.queryAst(identity), failure.context());
      assertEquals(Neo4jRepositoryPhase.DECODE, failure.phase());
      assertEquals(CommitKnowledge.NOT_STARTED, failure.knowledge().orElseThrow());
      assertTrue(assertInstanceOf(IllegalArgumentException.class, failure.effectivePrimary())
          .getMessage().contains("Materialized AST fields"));
    }
  }

  @Test
  void givenAnEncodedImport_whenItsStoredPrefixEdgeIsRedirected_thenLookupRejectsTheIndependentContradiction() throws IOException {
    // Arrange
    var outcome = DeclarationAstRetentionFixture.produce(directory, "Stored.java", "import java.util.List; class Stored {}");
    var original = outcome.result().orElseThrow();
    var projection = new Neo4jAstResultCodec().map(outcome);
    var target = original.aggregate().roots().getFirst().requiredChild(SyntaxRole.IMPORT_DECLARATION).requiredChild(SyntaxRole.IMPORT_TARGET);
    var edge = childLink(projection, target, SyntaxRole.IMPORT_PREFIX);
    var terminal = storedOccurrence(projection, target.requiredChild(SyntaxRole.IMPORT_COMPONENT));
    var redirected = supplied(projection);
    redirected.relationshipRows = rows -> changeRow(rows, edge.key(), row -> {
      assertEquals(edge.targetKey(), row.put("targetKey", terminal.key()));
      return row;
    });

    // Act
    var read = query(original.identity(), supplied(projection));
    var failed = assertThrows(Neo4jRepositoryOperationException.class, () -> query(original.identity(), redirected));

    // Assert
    var retained = read.outcome().orElseThrow().result().orElseThrow();
    assertEquals(original.aggregate().structuralEdges(), retained.aggregate().structuralEdges());
    assertEquals(original.coverage().validationEvidence().writtenInventory(), retained.coverage().validationEvidence().writtenInventory());
    assertEquals(Optional.of("java.util"), retained.aggregate().node(target.nodeId()).orElseThrow()
        .requiredChild(SyntaxRole.IMPORT_PREFIX).qualifiedImportName());
    assertEquals(Neo4jRepositoryPhase.DECODE, failed.phase());
    assertTrue(failed.effectivePrimary().getMessage().contains("Materialized AST fields"));
  }

  @Test
  void givenStoredSharedModifiers_whenAKeywordEdgeIsRedirected_thenTheEncodedTreeAndProjectionDisagree() throws IOException {
    // Arrange
    var outcome = DeclarationAstRetentionFixture.produce(directory, "Stored.java", "class Stored { private static int a, b; }");
    var original = outcome.result().orElseThrow();
    var projection = new Neo4jAstResultCodec().map(outcome);
    var fields = original.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_DECLARATION).toList();
    var keywords = fields.getFirst().children(SyntaxRole.MODIFIER_KEYWORD);
    var edge = childLink(projection, fields.getFirst(), keywords.getFirst());
    var second = storedOccurrence(projection, keywords.getLast());
    var changed = supplied(projection);
    changed.relationshipRows = rows -> changeRow(rows, edge.key(), row -> {
      assertEquals(edge.targetKey(), row.put("targetKey", second.key()));
      return row;
    });

    // Act
    var read = query(original.identity(), supplied(projection));
    var failed = assertThrows(Neo4jRepositoryOperationException.class, () -> query(original.identity(), changed));

    // Assert
    var retained = read.outcome().orElseThrow().result().orElseThrow();
    assertEquals(original.aggregate().structuralEdges(), retained.aggregate().structuralEdges());
    assertEquals(List.of(JavaDeclarationModifier.PRIVATE, JavaDeclarationModifier.STATIC),
        List.copyOf(retained.aggregate().modifierOwner(fields.getLast().nodeId()).orElseThrow().writtenModifiers().orElseThrow()));
    assertEquals(Neo4jRepositoryPhase.DECODE, failed.phase());
    assertTrue(failed.effectivePrimary().getMessage().contains("Materialized AST fields"));
  }

  private AstOutcome invocationSource() throws IOException {
    return DeclarationAstRetentionFixture.produce(directory, "Stored.java", """
        class Stored {
          int read() { return 17; }
          int value() { return this.r\\u0065ad(); }
        }
        """);
  }

  private static SyntaxNode selectedCall(AstResult result) {
    var file = result.snapshot().sourceFiles().getFirst();
    var start = file.content().indexOf("r\\u0065ad");
    var range = new SourceSpan(file.sourceFileKey(), start, start + "r\\u0065ad".length());
    var graph = result.aggregate();
    var candidates = graph.rangeTuples().stream().filter(tuple -> range.equals(tuple.range())).toList();
    assertEquals(1, candidates.size());
    var leafKey = candidates.getFirst().nodeKey();
    var edges = graph.structuralEdges().stream().filter(edge -> leafKey.equals(edge.childKey())).toList();
    assertEquals(1, edges.size());
    var edge = edges.getFirst();
    assertEquals(SyntaxRole.METHOD_NAME, edge.role());
    assertEquals(0, edge.position());
    var call = graph.node(edge.parentKey()).orElseThrow();
    assertEquals(SyntaxKind.INVOCATION, call.syntaxKind());
    assertEquals(new SourceSpan(file.sourceFileKey(), start - "this.".length(), range.endOffsetExclusive() + "()".length()),
        call.origin().orElseThrow());
    assertEquals(SyntaxNodeKey.from(file.sourceFileKey(), call.structuralPath().child(SyntaxRole.METHOD_NAME, 0),
        JavaSourceKind.IDENTIFIER).value(), leafKey);
    assertEquals(List.of(graph.node(leafKey).orElseThrow()), call.children(SyntaxRole.METHOD_NAME));
    return call;
  }

  private static Neo4jNode storedOccurrence(Neo4jAstProjection projection, SyntaxNode node) {
    var matches = projection.nodes().stream().filter(value -> node.nodeId().equals(value.properties().get("sourceNodeKey"))).toList();
    assertEquals(1, matches.size());
    return matches.getFirst();
  }

  private static Neo4jRelationship childLink(Neo4jAstProjection projection, SyntaxNode parent, SyntaxRole role) {
    return childLink(projection, parent, parent.requiredChild(role));
  }

  private static Neo4jRelationship childLink(Neo4jAstProjection projection, SyntaxNode parent, SyntaxNode child) {
    var owner = storedOccurrence(projection, parent);
    var leaf = storedOccurrence(projection, child);
    var links = projection.relationships();
    var children = links.stream().filter(link -> link.sourceKey().equals(owner.key())
        && "children".equals(link.properties().get("field"))).findFirst().orElseThrow();
    var childRecords = links.stream().filter(link -> link.sourceKey().equals(children.targetKey())
        && "item".equals(link.properties().get("field"))).map(Neo4jRelationship::targetKey).toList();
    var nameLinks = links.stream().filter(link -> childRecords.contains(link.sourceKey()) && leaf.key().equals(link.targetKey())
        && "node".equals(link.properties().get("field"))).toList();
    assertEquals(1, nameLinks.size());
    var nameLink = nameLinks.getFirst();
    assertTrue(projection.nodes().stream().anyMatch(node -> node.key().equals(nameLink.sourceKey())
        && "syntax-child".equals(node.properties().get("tag"))));
    assertEquals("AST_FIELD", nameLink.type());
    assertEquals(2L, nameLink.properties().get("position"));
    return nameLink;
  }

  @Test
  void givenSameSpellingCapturedRoots_whenOnlyStoredSyntaxChanges_thenLookupRejectsTheProjectedContradiction() {
    // Arrange
    var windows = projectWithRoot(Syntax.WINDOWS);
    var posix = projectWithRoot(Syntax.POSIX);
    var windowsRoot = capturedRootFields(windows);
    var posixRoot = capturedRootFields(posix);
    assertEquals(List.of("syntax", "rootKind", "rootComponents", "components", "spelling"),
        windowsRoot.stream().map(link -> link.properties().get("field")).toList());
    var windowsSyntax = targetNode(windows, windowsRoot.getFirst());
    var posixSyntax = targetNode(posix, posixRoot.getFirst());
    assertEquals("captured-location/syntax", windowsSyntax.properties().get("tag"));
    assertEquals(windowsSyntax.properties().get("tag"), posixSyntax.properties().get("tag"));
    var posixScalar = posixSyntax.properties().get("scalarEncoding");
    assertNotEquals(posixScalar, windowsSyntax.properties().get("scalarEncoding"));
    var controlDriver = supplied(windows);
    var contradictoryDriver = supplied(windows);
    contradictoryDriver.nodeRows = rows -> changeRow(rows, windowsSyntax.key(), row -> {
      var changed = properties(row);
      changed.put("scalarEncoding", posixScalar);
      row.put("properties", Map.copyOf(changed));
      return row;
    });

    // Act
    var lookup = query(windows.identity(), controlDriver);
    var contradiction = assertThrows(Neo4jRepositoryOperationException.class,
        () -> find(windows.identity(), contradictoryDriver));

    // Assert
    assertEquals(AstLookupStatus.FOUND, lookup.status());
    assertEquals(windows.identity(), lookup.requestedIdentity());
    var decoded = lookup.outcome().orElseThrow().result().orElseThrow();
    assertEquals(Syntax.WINDOWS, decoded.snapshot().sourceRoot().syntax());
    assertEquals(RootKind.WINDOWS_UNC, decoded.snapshot().sourceRoot().rootKind());
    assertEquals(List.of("server", "share"), decoded.snapshot().sourceRoot().rootComponents());
    assertEquals(List.of("sources"), decoded.snapshot().sourceRoot().components());
    assertEquals("//server/share/sources", decoded.snapshot().sourceRoot().spelling());
    assertEquals(RepositoryOperationContext.queryAst(windows.identity()), contradiction.context());
    assertEquals(Neo4jRepositoryPhase.DECODE, contradiction.phase());
    assertTrue(contradiction.effectivePrimary().getMessage().contains("Materialized AST fields"));
    assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), controlDriver.events);
    assertEquals(controlDriver.events, contradictoryDriver.events);
  }

  @Test
  void givenDistinctOrderedChildren_whenOneStoredPositionChanges_thenDecodeFailsWithTheRequestedIdentity() throws IOException {
    // Arrange
    var fixture = fixture();
    var binary = fixture.original().aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.BINARY)
        .findFirst().orElseThrow();
    var owner = fixture.projection().nodes().stream()
        .filter(node -> binary.nodeId().equals(node.properties().get("sourceNodeKey"))).findFirst().orElseThrow();
    var children = fixture.projection().relationships().stream()
        .filter(link -> link.sourceKey().equals(owner.key()) && link.type().equals("AST_CHILD")).findFirst().orElseThrow();
    var ordered = fixture.projection().relationships().stream().filter(link -> link.sourceKey().equals(children.targetKey())).toList();
    assertEquals(List.of(0L, 1L), ordered.stream().map(link -> link.properties().get("position")).toList());
    assertNotEquals(ordered.getFirst().targetKey(), ordered.getLast().targetKey());
    var target = ordered.getLast();
    var driver = supplied(fixture.projection());
    driver.relationshipRows = rows -> changeRow(rows, target.key(), row -> {
      var properties = properties(row);
      assertEquals(1L, properties.put("position", 0L));
      row.put("properties", Map.copyOf(properties));
      return row;
    });

    // Act
    var failure = reject(fixture, driver);

    // Assert
    assertFailure(fixture, driver, failure, IllegalArgumentException.class, "Materialized AST fields");
  }

  @Test
  void givenValidEnvelope_whenOnlyThePayloadIsTruncated_thenTheSourceContractFailureSurvivesTheAdapter() throws IOException {
    // Arrange
    var fixture = fixture();
    var truncated = Arrays.copyOf(fixture.bytes(), fixture.bytes().length - 1);
    var driver = supplied(StoredAstEnvelopeFixture.replaceBytes(fixture.projection(), truncated));
    assertArrayEquals(truncated, Neo4jAstEnvelope.read(driver.stored));

    // Act
    var failure = reject(fixture, driver);

    // Assert
    assertFailure(fixture, driver, failure, AstContractException.class, "Retained AST decoding failed");
    assertInstanceOf(IllegalArgumentException.class, failure.effectivePrimary().getCause());
  }

  @Test
  void givenValidEnvelope_whenOnlyItsStoredDigestDiffers_thenTheIdentityContradictionCannotReturnAnOutcome() throws IOException {
    // Arrange
    var fixture = fixture();
    var changed = withRootProperty(fixture.projection(), "canonicalContentDigest", "different-content");
    var driver = supplied(changed);
    assertEquals("different-content", changed.root().properties().get("canonicalContentDigest"));
    assertNotEquals(fixture.original().identity().canonicalContentDigest(), changed.root().properties().get("canonicalContentDigest"));

    // Act
    var failure = reject(fixture, driver);

    // Assert
    assertFailure(fixture, driver, failure, IllegalArgumentException.class, "Materialized AST fields");
  }

  @Test
  void givenCompleteEnvelope_whenOnlyStoredCompletionChanges_thenTheContradictionCannotBecomeAnIncompleteLookup() throws IOException {
    // Arrange
    var fixture = fixture();
    var driver = supplied(withRootProperty(fixture.projection(), "completion", "INCOMPLETE"));
    assertEquals("INCOMPLETE", driver.stored.root().properties().get("completion"));

    // Act
    var failure = reject(fixture, driver);

    // Assert
    assertFailure(fixture, driver, failure, IllegalArgumentException.class, "Materialized AST fields");
  }

  @TestFactory
  Stream<DynamicTest> givenValidRecords_whenOneTopologyFactChanges_thenEachFaultIsIndependentlyRejected() throws IOException {
    // Arrange: immutable compiler values are shared only within this factory invocation.
    var fixture = fixture();
    return Stream.of("ExtraLabel", "ExtraNode", "DuplicateLink", "MissingLink", "ForeignEndpoint", "FloatingOrdinal")
        .map(fault -> DynamicTest.dynamicTest("given" + fault + "_whenFindingSuppliedRecords_thenDecodeRejectsTheSingleFault", () -> {
          // Arrange
          var driver = supplied(fixture.projection());
          switch (fault) {
            case "ExtraLabel" -> driver.nodeRows = rows -> changeRow(rows, fixture.projection().root().key(), row -> {
              assertEquals(List.of("AstEntity", "AstResult"), row.get("labels"));
              row.put("labels", List.of("AstEntity", "AstResult", "Unexpected"));
              return row;
            });
            case "ExtraNode" -> driver.nodeRows = rows -> {
              var extra = new HashMap<>(rows.getLast());
              var key = extra.get("key") + ":extra";
              extra.put("key", key);
              var properties = properties(extra);
              properties.put("key", key);
              extra.put("properties", Map.copyOf(properties));
              var changed = new ArrayList<>(rows);
              changed.add(Map.copyOf(extra));
              assertEquals(rows.size() + 1, changed.size());
              return List.copyOf(changed);
            };
            case "DuplicateLink" -> driver.relationshipRows = rows -> {
              var changed = new ArrayList<>(rows);
              changed.add(rows.getLast());
              assertEquals(2L, changed.stream().filter(rows.getLast()::equals).count());
              return List.copyOf(changed);
            };
            case "MissingLink" -> driver.relationshipRows = rows -> {
              var changed = new ArrayList<>(rows);
              var removed = changed.removeLast();
              assertEquals(rows.size() - 1, changed.size());
              assertTrue(changed.stream().noneMatch(row -> row.get("key").equals(removed.get("key"))));
              return List.copyOf(changed);
            };
            case "ForeignEndpoint" -> driver.relationshipRows = rows -> changeRow(rows,
                fixture.projection().relationships().getLast().key(), row -> {
                  assertEquals(fixture.original().identity().astResultKey(), row.put("targetAstResultKey", "other-subject"));
                  return row;
                });
            case "FloatingOrdinal" -> driver.nodeRows = rows -> changeRow(rows, fixture.projection().nodes().stream()
                .filter(node -> node.properties().containsKey("ordinal")).findFirst().orElseThrow().key(), row -> {
              var properties = properties(row);
              var ordinal = assertInstanceOf(Long.class, properties.get("ordinal"));
              properties.put("ordinal", ordinal.doubleValue());
              row.put("properties", Map.copyOf(properties));
              return row;
            });
            default -> throw new AssertionError(fault);
          }

          // Act
          var failure = reject(fixture, driver);

          // Assert
          var message = switch (fault) {
            case "ExtraLabel" -> "exact namespace";
            case "DuplicateLink" -> "unique keys";
            case "ForeignEndpoint" -> "exact owned namespace";
            default -> "Materialized AST fields";
          };
          assertFailure(fixture, driver, failure, IllegalArgumentException.class, message);
        }));
  }

  @TestFactory
  Stream<DynamicTest> givenUnsupportedIdentityAndMalformedPayload_whenFinding_thenIncompatiblePrecedesPayloadDecoding() throws IOException {
    // Arrange
    var fixture = fixture();
    var original = fixture.original().identity();
    return Stream.of("retiredFormat", "unknownFormat", "profile").map(component -> DynamicTest.dynamicTest(
        "givenUnsupported" + component + "_whenFindingMalformedPayload_thenRequestedIdentityRemainsIncompatible", () -> {
          // Arrange
          var format = switch (component) {
            case "retiredFormat" -> "java-source/22";
            case "unknownFormat" -> "java-source/99";
            default -> original.sourceModelVersion();
          };
          var unknown = AstIdentity.fromContent(original.softwareSignature(), format,
              component.equals("profile") ? "java-source-expanded/99" : original.astProfileVersion(),
              original.semanticProductionRevision(), original.canonicalContentDigest());
          var properties = new HashMap<>(fixture.projection().root().properties());
          properties.put("key", unknown.astResultKey());
          properties.put("astResultKey", unknown.astResultKey());
          properties.put("astProfileVersion", unknown.astProfileVersion());
          properties.put("formatVersion", unknown.sourceModelVersion());
          properties.put("sourceModelVersion", unknown.sourceModelVersion());
          properties.put("payloadLength", -1L);
          var driver = supplied(new Neo4jAstProjection(unknown,
              List.of(new Neo4jNode(unknown.astResultKey(), "AstResult", properties)), List.of()));

          // Act
          var lookup = find(unknown, driver);

          // Assert
          assertEquals(unknown, lookup.requestedIdentity());
          assertEquals(AstLookupStatus.INCOMPATIBLE, lookup.status());
          assertEquals(component.equals("profile") ? unknown.astProfileVersion() : unknown.sourceModelVersion(),
              lookup.unsupportedFormat().orElseThrow());
          assertTrue(lookup.outcome().isEmpty());
          assertEquals(component.equals("profile") ? 3 : 1, driver.queries.size());
          assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), driver.events);
          assertOriginal(fixture);
        }));
  }

  @Test
  void givenUnsupportedFormatAndContradictoryProfileWithMalformedPayload_whenQuerying_thenFormatPrecedesInterpretation()
      throws IOException {
    // Arrange
    var fixture = fixture();
    var identity = fixture.original().identity();
    var unsupported = "java-source/99";
    var projection = withRootProperty(fixture.projection(), "formatVersion", unsupported);
    projection = withRootProperty(projection, "astProfileVersion", "java-source-expanded/99");
    projection = withRootProperty(projection, "payloadLength", -1L);
    var driver = supplied(projection);
    assertNotEquals(identity.astProfileVersion(), projection.root().properties().get("astProfileVersion"));

    // Act
    var lookup = query(identity, driver);

    // Assert
    assertEquals(identity, lookup.requestedIdentity());
    assertEquals(AstLookupStatus.INCOMPATIBLE, lookup.status());
    assertEquals(unsupported, lookup.unsupportedFormat().orElseThrow());
    assertTrue(lookup.outcome().isEmpty());
    assertEquals(1, driver.queries.size());
    assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), driver.events);
    assertOriginal(fixture);
  }

  @Test
  void givenMatchingUnsupportedProfileAndMalformedRows_whenQuerying_thenRequiredReadsPrecedeIncompatibleAdmission()
      throws IOException {
    // Arrange
    var fixture = fixture();
    var projection = unsupportedProfileRoot(fixture);
    var identity = projection.identity();
    var driver = supplied(projection);
    driver.malformedNodeRecords = true;
    assertEquals(identity.astProfileVersion(), projection.root().properties().get("astProfileVersion"));

    // Act
    var lookup = query(identity, driver);

    // Assert
    assertEquals(identity, lookup.requestedIdentity());
    assertEquals(AstLookupStatus.INCOMPATIBLE, lookup.status());
    assertEquals(identity.astProfileVersion(), lookup.unsupportedFormat().orElseThrow());
    assertTrue(lookup.outcome().isEmpty());
    assertTrue(driver.queries.stream().anyMatch(statement -> statement.contains("labels(entity)")));
    assertTrue(driver.queries.stream().anyMatch(statement -> statement.contains("type(relation)")));
    assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), driver.events);
    assertOriginal(fixture);
  }

  @Test
  void givenMatchingUnsupportedProfileAndLaterStreamFailure_whenQuerying_thenReadFailurePreventsIncompatibleAdmission()
      throws IOException {
    // Arrange
    var fixture = fixture();
    var projection = unsupportedProfileRoot(fixture);
    var identity = projection.identity();
    var driver = supplied(projection);
    driver.malformedNodeRecords = true;
    var primary = new Neo4jException("Read failed after malformed source rows");
    driver.nodeStreamFailure = primary;
    assertEquals(identity.astProfileVersion(), projection.root().properties().get("astProfileVersion"));

    // Act
    var failure = assertThrows(Neo4jRepositoryOperationException.class, () -> query(identity, driver));

    // Assert
    assertEquals(RepositoryOperationContext.queryAst(identity), failure.context());
    assertEquals(Neo4jRepositoryPhase.READ, failure.phase());
    assertEquals(CommitKnowledge.NOT_STARTED, failure.knowledge().orElseThrow());
    assertSame(primary, failure.effectivePrimary().getCause());
    assertEquals(0, failure.getSuppressed().length);
    assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), driver.events);
    assertOriginal(fixture);
  }

  @TestFactory
  Stream<DynamicTest> givenMissingOrMalformedFormatMetadata_whenQuerying_thenEachRequiredFormatFailurePreventsNormalLookup()
      throws IOException {
    // Arrange
    var fixture = fixture();
    var partitions = List.of("Missing", "Null", "Numeric", "Empty", "Whitespace");

    // Act
    var observations = partitions.stream().map(partition -> DynamicTest.dynamicTest(
        "given" + partition + "FormatMetadata_whenQuerying_thenRequiredFormatFailurePreventsNormalLookup", () -> {
          // Arrange
          var properties = new HashMap<>(fixture.projection().root().properties());
          switch (partition) {
            case "Missing" -> properties.remove("formatVersion");
            case "Null" -> properties.put("formatVersion", null);
            case "Numeric" -> properties.put("formatVersion", 22L);
            case "Empty" -> properties.put("formatVersion", "");
            case "Whitespace" -> properties.put("formatVersion", " \t\n");
            default -> throw new AssertionError(partition);
          }
          var driver = supplied(fixture.projection());
          driver.rootProperties = List.of(properties);

          // Act
          var failure = assertThrows(Neo4jRepositoryOperationException.class,
              () -> query(fixture.original().identity(), driver));

          // Assert
          assertFailure(fixture, driver, failure, IllegalArgumentException.class, "explicit format version");
          assertEquals(1, driver.queries.size());
        }));

    // Assert
    return observations;
  }

  @Test
  void givenUnsupportedProfileAndRelationshipStreamTailFailure_whenQuerying_thenExactReadFailurePreventsIncompatibility()
      throws IOException {
    // Arrange
    var fixture = fixture();
    var projection = unsupportedProfileWithRelationship(fixture);
    var identity = projection.identity();
    var driver = supplied(projection);
    driver.malformedNodeRecords = true;
    var primary = new Neo4jException("Read failed after a source relationship row");
    driver.relationshipStreamFailure = primary;
    assertEquals(identity.astProfileVersion(), projection.root().properties().get("astProfileVersion"));
    assertEquals(1, projection.relationships().size());

    // Act
    var failure = assertThrows(Neo4jRepositoryOperationException.class, () -> query(identity, driver));

    // Assert
    assertEquals(RepositoryOperationContext.queryAst(identity), failure.context());
    assertEquals(Neo4jRepositoryPhase.READ, failure.phase());
    assertEquals(CommitKnowledge.NOT_STARTED, failure.knowledge().orElseThrow());
    assertSame(primary, failure.effectivePrimary().getCause());
    assertEquals(0, failure.getSuppressed().length);
    assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), driver.events);
    assertOriginal(fixture);
  }

  @Test
  void givenRelationshipRowsWithoutScopedNodesOrRoot_whenQuerying_thenTheNodeOnlyProbeReturnsAbsence() throws IOException {
    // Arrange
    var fixture = fixture();
    var identity = fixture.original().identity();
    var driver = supplied(fixture.projection());
    driver.rootProperties = List.of();
    assertFalse(fixture.projection().relationships().isEmpty());

    // Act
    var lookup = query(identity, driver);

    // Assert
    assertEquals(new AstLookup(identity, AstLookupStatus.NOT_FOUND, Optional.empty(), Optional.empty()), lookup);
    assertEquals(2, driver.statements.size());
    var probe = driver.statements.getLast();
    assertEquals("MATCH (entity:AstEntity {astResultKey: $scope}) RETURN count(entity) AS count", probe.query());
    assertEquals(identity.astResultKey(), probe.parameters().get("scope").asString());
    assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), driver.events);
  }

  @Test
  void givenScopedNodesWithNoRoot_whenQuerying_thenTheInconsistencyFailsInDecode() throws IOException {
    // Arrange
    var fixture = fixture();
    var driver = new AstRepositoryDriverStub();
    driver.scopedNodeCount = 1;

    // Act
    var failure = assertThrows(Neo4jRepositoryOperationException.class, () -> query(fixture.original().identity(), driver));

    // Assert
    assertFailure(fixture, driver, failure, IllegalArgumentException.class, "no exact result root");
    assertEquals(2, driver.queries.size());
  }

  @Test
  void givenMultipleStoredRoots_whenQuerying_thenTheCardinalityFailureRemainsInRead() throws IOException {
    // Arrange
    var fixture = fixture();
    var identity = fixture.original().identity();
    var properties = fixture.projection().root().properties();
    var driver = supplied(fixture.projection());
    driver.rootProperties = List.of(properties, properties);

    // Act
    var failure = assertThrows(Neo4jRepositoryOperationException.class, () -> query(identity, driver));

    // Assert
    assertEquals(RepositoryOperationContext.queryAst(identity), failure.context());
    assertEquals(Neo4jRepositoryPhase.READ, failure.phase());
    assertEquals(CommitKnowledge.NOT_STARTED, failure.knowledge().orElseThrow());
    assertEquals("AST lookup requires one exact stored result root",
        assertInstanceOf(IllegalArgumentException.class, failure.effectivePrimary()).getMessage());
    assertEquals(1, driver.queries.size());
    assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), driver.events);
  }

  @Test
  void givenRelationshipTargetOutsideTheAstNamespace_whenQuerying_thenEndpointAdmissionFailsInDecode() throws IOException {
    // Arrange
    var fixture = fixture();
    var projection = fixture.projection();
    var relationship = projection.relationships().getLast();
    var targetLabel = projection.nodes().stream().filter(node -> node.key().equals(relationship.targetKey()))
        .findFirst().orElseThrow().label();
    var driver = supplied(projection);
    driver.relationshipRows = rows -> changeRow(rows, relationship.key(), row -> {
      assertEquals(List.of("AstEntity", targetLabel), row.put("targetLabels", List.of(targetLabel)));
      return row;
    });

    // Act
    var failure = assertThrows(Neo4jRepositoryOperationException.class, () -> query(projection.identity(), driver));

    // Assert
    assertFailure(fixture, driver, failure, IllegalArgumentException.class, "endpoints in their exact owned namespace");
  }

  @Test
  void givenNodeConversionAndRelationshipContentFailures_whenQuerying_thenTheOriginalNodeFailureWinsInDecode() throws IOException {
    // Arrange
    var fixture = fixture();
    var identity = fixture.original().identity();
    var driver = supplied(fixture.projection());
    var conversionFailure = new Uncoercible("INTEGER", "String");
    driver.nodeRows = rows -> changeRow(rows, fixture.projection().nodes().getLast().key(), row -> {
      row.put("key", AstRepositoryDriverStub.failingStringValue(conversionFailure));
      return row;
    });
    driver.relationshipRows = rows -> changeRow(rows, fixture.projection().relationships().getLast().key(), row -> {
      row.put("targetLabels", List.of("Unowned"));
      return row;
    });

    // Act
    var failure = assertThrows(Neo4jRepositoryOperationException.class, () -> query(identity, driver));

    // Assert
    assertEquals(RepositoryOperationContext.queryAst(identity), failure.context());
    assertEquals(Neo4jRepositoryPhase.DECODE, failure.phase());
    assertEquals(CommitKnowledge.NOT_STARTED, failure.knowledge().orElseThrow());
    assertSame(conversionFailure, failure.effectivePrimary());
    assertTrue(driver.queries.getLast().contains("type(relation)"));
    assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), driver.events);
  }

  @Test
  void givenNoStoredSubject_whenFinding_thenAbsenceRetainsTheRequestedIdentity() throws IOException {
    // Arrange
    var fixture = fixture();
    var driver = new AstRepositoryDriverStub();

    // Act
    var lookup = find(fixture.original().identity(), driver);

    // Assert
    assertEquals(fixture.original().identity(), lookup.requestedIdentity());
    assertEquals(AstLookupStatus.NOT_FOUND, lookup.status());
    assertTrue(lookup.outcome().isEmpty());
    assertTrue(lookup.unsupportedFormat().isEmpty());
    assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), driver.events);
    assertOriginal(fixture);
  }

  private Fixture fixture() throws IOException {
    var outcome = DeclarationAstRetentionFixture.produce(directory, "Stored.java", """
        class Stored {
          int first = 17;
          int second = 29;
          int sum() { return 41 + 53; }
        }
        """);
    var original = outcome.result().orElseThrow();
    assertEquals(AstCompletion.COMPLETE, original.completion(), original.diagnostics().toString());
    var projection = new Neo4jAstResultCodec().map(outcome);
    var driver = supplied(projection);
    var control = find(original.identity(), driver);
    assertEquals(original.identity(), control.requestedIdentity());
    assertEquals(AstLookupStatus.FOUND, control.status());
    var retained = control.outcome().orElseThrow().result().orElseThrow();
    DeclarationAstRetentionFixture.assertPreserved(original, retained);
    assertSourceValues(retained);
    assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), driver.events);
    return new Fixture(original, projection, AstCodec.encode(original));
  }

  private static Neo4jAstProjection projectWithRoot(Syntax syntax) {
    var source = SourceFile.fromContent(CapturedLocation.parse(syntax, "Example.java"), "class Example { int value() { return 7; } }");
    var snapshot = InputSnapshot.fromSources(CapturedLocation.parse(syntax, "//server/share/sources"), List.of(source));
    var request = new AstProductionRequest(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), AstProfile.JAVA_SOURCE_BOUNDED);
    return new Neo4jAstResultCodec().map(JavaFrontends.standard().produce(request));
  }

  private static List<Neo4jRelationship> capturedRootFields(Neo4jAstProjection projection) {
    var snapshot = projection.nodes().stream().filter(node -> node.label().equals("AstInput")).findFirst().orElseThrow();
    var sourceRoot = projection.relationships().stream().filter(link -> link.sourceKey().equals(snapshot.key())
        && "sourceRoot".equals(link.properties().get("field"))).findFirst().orElseThrow();
    assertEquals("captured-location", targetNode(projection, sourceRoot).properties().get("tag"));
    return projection.relationships().stream().filter(link -> link.sourceKey().equals(sourceRoot.targetKey()))
        .sorted(Comparator.comparingLong(link -> (long) link.properties().get("position"))).toList();
  }

  private static Neo4jNode targetNode(Neo4jAstProjection projection, Neo4jRelationship link) {
    return projection.nodes().stream().filter(node -> node.key().equals(link.targetKey())).findFirst().orElseThrow();
  }

  private static void assertSourceValues(AstResult result) {
    var owner = result.program().types().stream().filter(type -> type.qualifiedName().equals("Stored")).findFirst().orElseThrow();
    assertEquals(List.of("first", "second"), owner.fields().stream().map(field -> field.name()).toList());
    var method = result.program().methods().stream().filter(value -> value.name().equals("sum")).findFirst().orElseThrow();
    var binary = result.body(method.methodKey()).orElseThrow().root().descendantsAndSelf().stream()
        .filter(node -> node.syntaxKind() == SyntaxKind.BINARY).findFirst().orElseThrow();
    assertEquals(List.of(SyntaxRole.LEFT_OPERAND, SyntaxRole.RIGHT_OPERAND), binary.children().stream().map(child -> child.role()).toList());
    assertEquals("41", binary.requiredChild(SyntaxRole.LEFT_OPERAND).value(SyntaxValue.Literal.class).text());
    assertEquals("53", binary.requiredChild(SyntaxRole.RIGHT_OPERAND).value(SyntaxValue.Literal.class).text());
  }

  private static AstRepositoryDriverStub supplied(Neo4jAstProjection projection) {
    var driver = new AstRepositoryDriverStub();
    driver.stored = projection;
    return driver;
  }

  private static AstLookup find(AstIdentity identity, AstRepositoryDriverStub driver) {
    try (var repository = new Neo4jAstResultRepository(driver.driver(), SessionConfig.defaultConfig(),
        RepositoryOperationContext.queryAst(identity))) {
      return repository.find(identity);
    }
  }

  private static AstLookup query(AstIdentity identity, AstRepositoryDriverStub driver) {
    return AnalysisCapabilities.astQuery(context -> new Neo4jAstResultRepository(driver.driver(), SessionConfig.defaultConfig(), context))
        .findAst(identity);
  }

  private static Neo4jAstProjection unsupportedProfileRoot(Fixture fixture) {
    var original = fixture.original().identity();
    var identity = AstIdentity.fromContent(original.softwareSignature(), original.sourceModelVersion(), "java-source-expanded/99",
        original.semanticProductionRevision(), original.canonicalContentDigest());
    var properties = new HashMap<>(fixture.projection().root().properties());
    properties.put("key", identity.astResultKey());
    properties.put("astResultKey", identity.astResultKey());
    properties.put("astProfileVersion", identity.astProfileVersion());
    return new Neo4jAstProjection(identity, List.of(new Neo4jNode(identity.astResultKey(), "AstResult", properties)), List.of());
  }

  private static Neo4jAstProjection unsupportedProfileWithRelationship(Fixture fixture) {
    var unsupported = unsupportedProfileRoot(fixture);
    var identity = unsupported.identity();
    var original = fixture.projection();
    var rootKey = original.root().key();
    var relationship = original.relationships().stream()
        .filter(value -> !rootKey.equals(value.sourceKey()) && !rootKey.equals(value.targetKey())).findFirst().orElseThrow();
    var nodes = new ArrayList<>(unsupported.nodes());
    for (var node : original.nodes()) {
      if (node.key().equals(relationship.sourceKey()) || node.key().equals(relationship.targetKey())) {
        nodes.add(new Neo4jNode(node.key(), node.label(), scopedProperties(node.properties(), identity)));
      }
    }
    var link = new Neo4jRelationship(relationship.key(), relationship.type(), relationship.sourceKey(), relationship.targetKey(),
        scopedProperties(relationship.properties(), identity));
    return new Neo4jAstProjection(identity, nodes, List.of(link));
  }

  private static Map<String, Object> scopedProperties(Map<String, Object> original, AstIdentity identity) {
    var properties = new HashMap<>(original);
    properties.put("astResultKey", identity.astResultKey());
    return properties;
  }

  private static Neo4jRepositoryOperationException reject(Fixture fixture, AstRepositoryDriverStub driver) {
    return assertThrows(Neo4jRepositoryOperationException.class, () -> find(fixture.original().identity(), driver));
  }

  private static void assertFailure(Fixture fixture, AstRepositoryDriverStub driver, Neo4jRepositoryOperationException failure,
      Class<? extends IllegalArgumentException> primaryType, String message) {
    assertEquals(RepositoryOperationContext.queryAst(fixture.original().identity()), failure.context());
    assertEquals(Neo4jRepositoryPhase.DECODE, failure.phase());
    assertEquals(CommitKnowledge.NOT_STARTED, failure.knowledge().orElseThrow());
    assertInstanceOf(primaryType, failure.effectivePrimary());
    assertTrue(failure.effectivePrimary().getMessage().contains(message), failure.effectivePrimary().toString());
    assertEquals(0, failure.getSuppressed().length);
    assertEquals(List.of("session.open:0", "session.close:0", "driver.close"), driver.events);
    assertOriginal(fixture);
  }

  private static void assertOriginal(Fixture fixture) {
    assertArrayEquals(fixture.bytes(), AstCodec.encode(fixture.original()));
    assertSourceValues(fixture.original());
    DeclarationAstRetentionFixture.assertPreserved(fixture.original(),
        new Neo4jAstResultCodec().decode(fixture.projection(), fixture.original().identity()).result().orElseThrow());
  }

  private static Neo4jAstProjection withRootProperty(Neo4jAstProjection projection, String name, Object value) {
    var root = projection.root();
    var properties = new HashMap<>(root.properties());
    assertNotEquals(value, properties.put(name, value));
    var nodes = new ArrayList<>(projection.nodes());
    nodes.set(nodes.indexOf(root), new Neo4jNode(root.key(), root.label(), properties));
    return new Neo4jAstProjection(projection.identity(), nodes, projection.relationships());
  }

  private static List<Map<String, Object>> changeRow(List<Map<String, Object>> rows, String key,
      UnaryOperator<Map<String, Object>> change) {
    assertEquals(1L, rows.stream().filter(row -> key.equals(row.get("key"))).count());
    var changed = rows.stream().map(row -> key.equals(row.get("key")) ? Map.copyOf(change.apply(new HashMap<>(row))) : row).toList();
    assertEquals(rows.size(), changed.size());
    assertEquals(1L, IntStream.range(0, rows.size()).filter(index -> !rows.get(index).equals(changed.get(index))).count());
    return changed;
  }

  private static Map<String, Object> properties(Map<String, Object> row) {
    var result = new HashMap<String, Object>();
    ((Map<?, ?>) row.get("properties")).forEach((key, value) -> result.put((String) key, value));
    return result;
  }

  private record Fixture(AstResult original, Neo4jAstProjection projection, byte[] bytes) {}
}

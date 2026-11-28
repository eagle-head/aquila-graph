package org.aquilagraph.library;

import static org.aquilagraph.testsupport.TestLocations.capturedAbsolute;
import static org.aquilagraph.testsupport.TestLocations.capturedPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.aquilagraph.application.AnalysisCapabilities;
import org.aquilagraph.application.AstPublicationRequest;
import org.aquilagraph.application.CommitKnowledge;
import org.aquilagraph.application.PublicationIntent;
import org.aquilagraph.application.PublicationStatus;
import org.aquilagraph.application.RepositoryOperationContext;
import org.aquilagraph.application.port.AstRetentionRepository;
import org.aquilagraph.cfg.CfgDerivers;
import org.aquilagraph.cfg.api.CfgProfile;
import org.aquilagraph.cfg.api.CfgRequest;
import org.aquilagraph.cfg.api.MethodCfgState;
import org.aquilagraph.cfg.api.OperationKind;
import org.aquilagraph.identity.api.CompilerConfiguration;
import org.aquilagraph.identity.api.InputSnapshot;
import org.aquilagraph.identity.api.JavaRelease;
import org.aquilagraph.identity.api.SourceFile;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.api.AstCompletion;
import org.aquilagraph.source.api.AstOutcome;
import org.aquilagraph.source.api.AstProductionRequest;
import org.aquilagraph.source.api.AstProfile;
import org.aquilagraph.source.api.AstResult;
import org.aquilagraph.source.api.JavaTypeDeclarationIdentity;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxValue.ModifierKeyword;
import org.aquilagraph.source.api.SyntaxValue.WrittenIdentifier;
import org.aquilagraph.source.retention.AstCodec;
import org.aquilagraph.testsupport.MemberSelectorFixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WrittenSourceCompositionTest {
  private static final String SOURCE = """
      import java.util.List;
      @interface Mark {}
      class Subject {
        private @Mark static int first, second;
        private List<String> items;
        int read(int index) {
          final int a = index, b = 1;
          return this.items.get(a + b).length();
        }
      }
      """;

  @Test
  void givenMixedWrittenSource_whenRetainedAndReadBack_thenNavigationAndEvaluatedOperandsSurvive(@TempDir Path directory) {
    // Arrange
    var file = SourceFile.fromContent(capturedPath(Path.of("Subject.java")), SOURCE);
    var input = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
    var request = new AstProductionRequest(input, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), AstProfile.JAVA_SOURCE_MODULE_SERVICES);
    AstOutcome fresh;
    try (var library = AquilaGraph.open(ObservabilityConfiguration.disabled())) {
      fresh = library.produceAst(request);
    }
    var original = fresh.result().orElseThrow();
    var retained = new ArrayList<byte[]>();
    var acquisitions = new ArrayList<RepositoryOperationContext>();
    var closures = new AtomicInteger();
    var retention = AnalysisCapabilities.astRetention(context -> {
      acquisitions.add(context);
      return new AstRetentionRepository() {
        @Override
        public void saveComplete(AstOutcome value) {
          retained.add(AstCodec.encode(value.result().orElseThrow()));
        }

        @Override
        public void close() {
          closures.incrementAndGet();
        }
      };
    });

    // Act
    var publication = retention.retainAst(new AstPublicationRequest(fresh, PublicationIntent.SAVE_COMPLETE_AST));

    // Assert
    assertEquals(AstCompletion.COMPLETE, original.completion(), original.qualification()::toString);
    assertEquals(PublicationStatus.SAVED, publication.status());
    assertEquals(CommitKnowledge.KNOWN_COMMIT, publication.knowledge());
    assertEquals(List.of(RepositoryOperationContext.saveAst(original.identity())), acquisitions);
    assertEquals(1, retained.size());
    assertEquals(1, closures.get());
    var decoded = AstCodec.decode(retained.getFirst(), original.identity());
    assertEquals(original.aggregate().rangeTuples(), decoded.aggregate().rangeTuples());
    assertEquals(original.aggregate().structuralEdges(), decoded.aggregate().structuralEdges());
    for (var result : List.of(original, decoded)) {
      assertNavigation(result);
      assertOperandChain(result);
    }

    var selector = occurrence(decoded, "items.get", "items", SyntaxRole.MEMBER_NAME, 0, SyntaxKind.FIELD_ACCESS);
    var owner = decoded.aggregate().nodes().stream().filter(node -> node.optionalChild(SyntaxRole.MEMBER_NAME).orElse(null) == selector)
        .findFirst().orElseThrow();
    var omitted = MemberSelectorFixture.withoutProjectedName(decoded, owner, false).result().orElseThrow();
    var partial = AstCodec.decode(AstCodec.encode(omitted), omitted.identity());
    assertEquals(AstCompletion.INCOMPLETE, partial.completion());
    assertEquals(omitted.qualification(), partial.qualification());
    assertEquals(original.diagnostics(), partial.diagnostics());
    assertTrue(partial.aggregate().node(selector.nodeId()).isEmpty());
    assertEquals("get", occurrence(partial, "get(a", "get", SyntaxRole.METHOD_NAME, 0, SyntaxKind.INVOCATION).value(WrittenIdentifier.class).spelling());
    assertOperandChain(partial);
    var refused = retention.retainAst(new AstPublicationRequest(AstOutcome.available(partial), PublicationIntent.SAVE_COMPLETE_AST));
    assertEquals(PublicationStatus.NOT_ELIGIBLE, refused.status());
    assertEquals(CommitKnowledge.NOT_STARTED, refused.knowledge());
    assertEquals(1, acquisitions.size());
    assertEquals(1, retained.size());
  }

  private static void assertNavigation(AstResult result) {
    var prefix = occurrence(result, "java.util.List", "java.util", SyntaxRole.IMPORT_PREFIX, 0, SyntaxKind.QUALIFIED_IMPORT_NAME);
    assertEquals("java.util", prefix.qualifiedImportName().orElseThrow());
    assertEquals("read", occurrence(result, "read(int", "read", SyntaxRole.EXECUTABLE_NAME, 0, SyntaxKind.METHOD_DECLARATION)
        .value(WrittenIdentifier.class).spelling());
    assertEquals("index", occurrence(result, "index)", "index", SyntaxRole.PARAMETER_NAME, 0, SyntaxKind.PARAMETER_DECLARATION)
        .value(WrittenIdentifier.class).spelling());
    assertEquals("items", occurrence(result, "items.get", "items", SyntaxRole.MEMBER_NAME, 0, SyntaxKind.FIELD_ACCESS)
        .value(WrittenIdentifier.class).spelling());
    assertEquals("get", occurrence(result, "get(a", "get", SyntaxRole.METHOD_NAME, 0, SyntaxKind.INVOCATION)
        .value(WrittenIdentifier.class).spelling());
    assertEquals("private", occurrence(result, "private @Mark", "private", SyntaxRole.MODIFIER_KEYWORD, 0, SyntaxKind.FIELD_DECLARATION)
        .value(ModifierKeyword.class).keyword().spelling());
    assertEquals("static", occurrence(result, "static int", "static", SyntaxRole.MODIFIER_KEYWORD, 1, SyntaxKind.FIELD_DECLARATION)
        .value(ModifierKeyword.class).keyword().spelling());
    assertEquals("final", occurrence(result, "final int", "final", SyntaxRole.MODIFIER_KEYWORD, 0, SyntaxKind.LOCAL_DECLARATION)
        .value(ModifierKeyword.class).keyword().spelling());
  }

  private static SyntaxNode occurrence(AstResult result, String context, String token, SyntaxRole role, int position, SyntaxKind parentKind) {
    var tree = result.aggregate();
    int start = SOURCE.indexOf(context);
    assertTrue(start >= 0 && context.startsWith(token));
    var range = new SourceSpan(result.snapshot().sourceFiles().getFirst().sourceFileKey(), start, start + token.length());
    var edges = tree.rangeTuples().stream().filter(tuple -> tuple.range().equals(range))
        .flatMap(tuple -> tree.structuralEdges().stream().filter(edge -> edge.childKey().equals(tuple.nodeKey()) && edge.role() == role)).toList();
    assertEquals(1, edges.size(), context);
    var edge = edges.getFirst();
    var parent = tree.node(edge.parentKey()).orElseThrow();
    var child = tree.node(edge.childKey()).orElseThrow();
    assertEquals(parentKind, parent.syntaxKind());
    assertEquals(position, edge.position());
    assertSame(child, parent.children(role).get(position));
    assertEquals(parent.structuralPath().child(role, position), child.structuralPath());
    return child;
  }

  private static void assertOperandChain(AstResult result) {
    var key = new JavaTypeDeclarationIdentity(Optional.empty(), "Subject").declarationKey() + "#read(int)";
    var cfg = CfgDerivers.standard().derive(result, new CfgRequest(result.identity(), List.of(key), CfgProfile.JAVA_BOUNDED));
    var method = cfg.methods().getFirst();
    assertEquals(MethodCfgState.AVAILABLE, method.state(), cfg.diagnostics()::toString);
    var operations = method.graph().orElseThrow().operationNodes();
    var reads = operations.stream().filter(op -> op.kind() == OperationKind.MEMBER_ACCESS).toList();
    assertEquals(List.of("items"), reads.stream().map(op -> op.detail()).toList());
    var calls = operations.stream().filter(op -> op.kind() == OperationKind.INVOKE).toList();
    assertEquals(List.of("get", "length"), calls.stream().map(op -> op.detail()).toList());
    assertEquals(reads.getFirst().definedValue().orElseThrow(), calls.getFirst().operands().getFirst().value());
    assertEquals(calls.getFirst().definedValue().orElseThrow(), calls.getLast().operands().getFirst().value());
  }
}

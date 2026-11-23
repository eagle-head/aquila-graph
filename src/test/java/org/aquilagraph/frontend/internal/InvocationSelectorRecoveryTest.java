package org.aquilagraph.frontend.internal;

import static org.aquilagraph.testsupport.TestLocations.capturedAbsolute;
import static org.aquilagraph.testsupport.TestLocations.capturedPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.aquilagraph.cfg.CfgDerivers;
import org.aquilagraph.cfg.api.CfgProfile;
import org.aquilagraph.cfg.api.CfgRequest;
import org.aquilagraph.cfg.api.MethodCfgState;
import org.aquilagraph.frontend.JavaFrontends;
import org.aquilagraph.identity.api.CompilerConfiguration;
import org.aquilagraph.identity.api.InputSnapshot;
import org.aquilagraph.identity.api.JavaRelease;
import org.aquilagraph.identity.api.SourceFile;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.api.AnalysisOutcomeKind;
import org.aquilagraph.source.api.AstCompletion;
import org.aquilagraph.source.api.AstProductionRequest;
import org.aquilagraph.source.api.AstProfile;
import org.aquilagraph.source.api.AstResult;
import org.aquilagraph.source.api.InvocationForm;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.MethodBodyOrigin;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxValue;
import org.aquilagraph.source.retention.AstCodec;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;

class InvocationSelectorRecoveryTest {
  private static final String MALFORMED = "x.@A f()";
  private static final String VALID = "ok()";
  private static final String OTHER = " class Other { static <T> void accept() {} void healthy() { Other.<String>accept(); } }";

  @TempDir Path directory;

  @TestFactory
  Stream<DynamicTest> givenMalformedAndBoundCalls_whenProducedAndDecoded_thenOnlyTheMalformedOccurrenceBlocksControlFlow() {
    return Stream.of(AstProfile.JAVA_SOURCE_BOUNDED, AstProfile.JAVA_SOURCE_MODULE_SERVICES).flatMap(profile ->
        Stream.of(true, false).map(malformedFirst -> DynamicTest.dynamicTest(profile.version() + ", malformed first: " + malformedFirst,
            () -> {
              // Arrange
              var statements = malformedFirst ? "x.@A f(); ok();" : "ok(); x.@A f();";
              var source = "class Sample { void ok() {} void run() { " + statements + " } }" + (malformedFirst ? "" : OTHER);
              var file = SourceFile.fromContent(capturedPath(Path.of("Sample.java")), source);
              var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
              var request = new AstProductionRequest(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), profile);

              // Act
              var outcome = JavaFrontends.standard().produce(request);
              var original = outcome.result().orElseThrow();
              var decoded = AstCodec.decode(AstCodec.encode(original), original.identity());

              // Assert
              assertEquals(AstCompletion.INCOMPLETE, outcome.completion());
              assertEquals(original.identity(), decoded.identity());
              assertEquals(outcome.diagnostics(), decoded.diagnostics());
              for (var result : List.of(original, decoded)) {
                assertRecovery(result, file, malformedFirst);
                if (!malformedFirst) {
                  assertOtherType(result, file);
                }
              }
            })));
  }

  private static void assertRecovery(AstResult result, SourceFile file, boolean malformedFirst) {
    var run = methodKey(result, "run");
    var ok = methodKey(result, "ok");
    assertEquals(List.of(span(file, "void ok() {}")), result.method(ok).orElseThrow().origins());
    assertEquals(Optional.of(MethodBodyOrigin.SOURCE_AST), result.aggregate().methodBodyOrigin(ok));
    assertEquals(Optional.of(MethodBodyOrigin.SOURCE_AST), result.aggregate().methodBodyOrigin(run));
    var body = result.body(run).orElseThrow();
    var statements = body.root().children(SyntaxRole.STATEMENT);
    assertEquals(List.of(SyntaxKind.EXPRESSION_STATEMENT, SyntaxKind.EXPRESSION_STATEMENT),
        statements.stream().map(SyntaxNode::syntaxKind).toList());
    var gap = statements.get(malformedFirst ? 0 : 1).requiredChild(SyntaxRole.EXPRESSION);
    var call = statements.get(malformedFirst ? 1 : 0).requiredChild(SyntaxRole.EXPRESSION);
    var malformedSpan = span(file, MALFORMED);
    assertEquals(Optional.of(malformedSpan), gap.origin());
    assertEquals(JavaSourceKind.METHOD_INVOCATION, gap.sourceKind());
    assertEquals(SyntaxKind.UNSUPPORTED, gap.syntaxKind());
    assertEquals("METHOD_INVOCATION", gap.value(SyntaxValue.Unsupported.class).compilerKind());
    assertTrue(gap.children().isEmpty());
    assertTrue(gap.semanticReference().isEmpty());
    assertTrue(body.invocationEvidence(gap.nodeId()).isEmpty());
    assertEquals(Optional.of(span(file, VALID + ";", VALID.length())), call.origin());
    assertEquals(SyntaxKind.INVOCATION, call.syntaxKind());
    assertEquals("ok", call.invocationName().knownSpelling().orElseThrow());
    assertEquals(InvocationForm.INSTANCE_IMPLICIT, call.value(SyntaxValue.Invocation.class).form());
    assertEquals(Optional.of(ok), call.requiredReference().symbolKey());
    assertEquals(0, body.invocationArity(call.nodeId()).orElseThrow().formalCount());
    assertDiagnostics(result, file, malformedSpan);

    var graph = CfgDerivers.standard().derive(result, new CfgRequest(result.identity(), List.of(run, ok), CfgProfile.JAVA_BOUNDED));
    assertEquals(List.of(MethodCfgState.SOURCE_UNAVAILABLE, MethodCfgState.AVAILABLE),
        graph.methods().stream().map(method -> method.state()).toList(), graph.diagnostics().toString());
    var refused = graph.methods().getFirst();
    assertTrue(refused.graph().isEmpty());
    var blockers = refused.blockers().stream().filter(blocker -> blocker.slot().equals("source-form")).toList();
    assertEquals(1, blockers.size(), refused.blockers().toString());
    var blocker = blockers.getFirst();
    assertEquals(MethodCfgState.SOURCE_UNAVAILABLE, blocker.kind());
    assertEquals(run, blocker.methodKey());
    assertSame(gap, result.node(blocker.occurrence().orElseThrow()).orElseThrow());
    assertEquals(List.of(malformedSpan), blocker.diagnostic().origins());
    assertEquals("control-flow.source-unavailable", blocker.diagnostic().code());
    assertTrue(blocker.diagnostic().message().contains("method invocation has no represented executable form"),
        blocker.diagnostic().message());
    assertEquals(ok, graph.methods().getLast().methodKey());
    assertTrue(graph.methods().getLast().graph().isPresent());
  }

  private static void assertDiagnostics(AstResult result, SourceFile file, SourceSpan malformedSpan) {
    var diagnostics = result.diagnostics();
    var local = diagnostics.stream().filter(value -> value.code().equals("frontend.unsupported-syntax")).toList();
    assertEquals(1, local.size(), diagnostics.toString());
    assertEquals(List.of(malformedSpan), local.getFirst().origins());
    assertTrue(local.getFirst().message().contains("ANNOTATED_TYPE"), local.getFirst().message());
    assertEquals(AnalysisOutcomeKind.UNSUPPORTED_LANGUAGE_FEATURE, local.getFirst().outcomeKind());
    for (var expected : List.of(
        new DiagnosticLocation("compiler.err.cant.resolve.location", "A", AnalysisOutcomeKind.COMPILER_ERROR),
        new DiagnosticLocation("compiler.err.doesnt.exist", "x.@A f", AnalysisOutcomeKind.COMPILER_ERROR),
        new DiagnosticLocation("frontend.unrepresented-source-type-use", "x.@A f", AnalysisOutcomeKind.UNSUPPORTED_LANGUAGE_FEATURE),
        new DiagnosticLocation("frontend.unrepresented-source-annotation", "@A", AnalysisOutcomeKind.UNSUPPORTED_LANGUAGE_FEATURE))) {
      var matches = diagnostics.stream().filter(value -> value.code().equals(expected.code())).toList();
      assertEquals(1, matches.size(), diagnostics.toString());
      assertEquals(expected.cause(), matches.getFirst().outcomeKind());
      assertEquals(List.of(span(file, expected.text())), matches.getFirst().origins());
    }
  }

  private static void assertOtherType(AstResult result, SourceFile file) {
    var healthy = methodKey(result, "healthy");
    assertEquals(Optional.of(MethodBodyOrigin.SOURCE_AST), result.aggregate().methodBodyOrigin(healthy));
    var scope = result.body(healthy).orElseThrow();
    var call = scope.root().requiredChild(SyntaxRole.STATEMENT).requiredChild(SyntaxRole.EXPRESSION);
    assertEquals(InvocationForm.STATIC_TYPE, call.value(SyntaxValue.Invocation.class).form());
    assertEquals(Optional.of(methodKey(result, "accept")), call.requiredReference().symbolKey());
    assertEquals(Optional.of(span(file, "String")), call.requiredChild(SyntaxRole.TYPE_ARGUMENT).origin());
    assertEquals(Optional.of(span(file, "Other.<", "Other".length())), call.requiredChild(SyntaxRole.QUALIFIER).origin());
  }

  private static String methodKey(AstResult result, String name) {
    var matches = result.program().methods().stream().filter(method -> method.name().equals(name)).toList();
    assertEquals(1, matches.size(), name);
    return matches.getFirst().methodKey();
  }

  private static SourceSpan span(SourceFile file, String text) {
    return span(file, text, text.length());
  }

  private static SourceSpan span(SourceFile file, String text, int length) {
    var start = file.content().indexOf(text);
    assertTrue(start >= 0, text);
    return new SourceSpan(file.sourceFileKey(), start, start + length);
  }

  private record DiagnosticLocation(String code, String text, AnalysisOutcomeKind cause) {}
}

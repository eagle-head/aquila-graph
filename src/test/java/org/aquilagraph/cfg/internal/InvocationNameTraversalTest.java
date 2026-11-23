package org.aquilagraph.cfg.internal;

import static org.aquilagraph.testsupport.InvocationNameFixture.withSelectedInvocation;
import static org.aquilagraph.testsupport.InvocationNameFixture.withoutNameRange;
import static org.aquilagraph.testsupport.TestLocations.capturedAbsolute;
import static org.aquilagraph.testsupport.TestLocations.capturedPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.aquilagraph.cfg.CfgDerivers;
import org.aquilagraph.cfg.api.CfgProfile;
import org.aquilagraph.cfg.api.CfgRequest;
import org.aquilagraph.cfg.api.MethodCfgState;
import org.aquilagraph.cfg.api.OperationKind;
import org.aquilagraph.cfg.api.ValueKind;
import org.aquilagraph.frontend.JavaFrontends;
import org.aquilagraph.identity.api.CompilerConfiguration;
import org.aquilagraph.identity.api.InputSnapshot;
import org.aquilagraph.identity.api.JavaRelease;
import org.aquilagraph.identity.api.SourceFile;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.api.AstCompletion;
import org.aquilagraph.source.api.AstProductionRequest;
import org.aquilagraph.source.api.AstProfile;
import org.aquilagraph.source.api.AstResult;
import org.aquilagraph.source.api.InvocationName;
import org.aquilagraph.source.api.JavaTypeDeclarationIdentity;
import org.aquilagraph.source.api.ResolutionStatus;
import org.aquilagraph.source.api.SourceContext;
import org.aquilagraph.source.api.SourceOwnerPath;
import org.aquilagraph.source.api.SourceExecutionTraversal;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.retention.AstCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InvocationNameTraversalTest {
  @TempDir Path directory;

  @Test
  void givenAResolvedCallWithVerifiedUnlocatedOrUnknownName_whenLowered_thenItsLabelsTargetAndEvaluationStayIdentical() {
    // Arrange
    var members = "class Calls { int sum(int a, int b) { return a + b; } void use() { %s; } }";
    var verified = produce(members.formatted("this.sum(3, 5)"));
    var recovered = produce(members.formatted("this.   (3, 5)"));
    var callRange = span(verified, "this.sum(3, 5)");
    var nameRange = new SourceSpan(callRange.sourceFileKey(), callRange.startOffset() + "this.".length(), callRange.startOffset() + "this.sum".length());
    var missingRange = span(recovered, "this.   (3, 5)");
    var owner = new JavaTypeDeclarationIdentity(Optional.empty(), "Calls").declarationKey();
    var method = owner + "#use()";
    var selected = at(verified, callRange);
    var missing = at(recovered, missingRange);

    // Act
    var unlocated = withoutNameRange(verified, callRange);
    var unknown = withSelectedInvocation(recovered, method, missing, selected);
    var cases = List.of(new NameCase(verified, callRange, new InvocationName.Verified("sum", nameRange)),
        new NameCase(unlocated, callRange, new InvocationName.Unlocated("sum")), new NameCase(unknown, missingRange, InvocationName.Unknown.INSTANCE));

    // Assert
    assertEquals(AstCompletion.COMPLETE, verified.completion());
    assertEquals(AstCompletion.INCOMPLETE, unlocated.completion());
    assertEquals(AstCompletion.INCOMPLETE, recovered.completion());
    assertEquals(InvocationName.Unknown.INSTANCE, missing.invocationName());
    assertEquals(ResolutionStatus.UNRESOLVED, missing.requiredReference().status());
    assertEquals(MethodCfgState.ERRONEOUS_EVIDENCE,
        CfgDerivers.standard().derive(recovered, new CfgRequest(recovered.identity(), List.of(method), CfgProfile.JAVA_BOUNDED)).methods().getFirst().state());
    for (var nameCase : cases) {
      var supplied = nameCase.result();
      var decoded = AstCodec.decode(AstCodec.encode(supplied), supplied.identity());
      assertEquals(supplied.identity(), decoded.identity());
      assertEquals(supplied.qualification(), decoded.qualification());
      assertEquals(supplied.diagnostics(), decoded.diagnostics());
      for (var ast : List.of(supplied, decoded)) {
        assertLowering(ast, owner, nameCase.callRange(), nameCase.name());
      }
    }
  }

  @Test
  void givenAnAbsentIdentifierAfterThis_whenJavacRecoversAndSourceIsReadBack_thenTheOriginalUnknownAndDiagnosticsSurvive() {
    // Arrange
    var original = produce("class Calls { void use() { this.(); } }");
    var range = span(original, "this.()");
    // Act
    var retained = AstCodec.decode(AstCodec.encode(original), original.identity());
    // Assert
    for (var ast : List.of(original, retained)) {
      var call = at(ast, range);
      assertEquals(AstCompletion.INCOMPLETE, ast.completion());
      assertEquals(List.of("compiler.err.expected", "frontend.error-type", "frontend.unresolved-reference"),
          ast.diagnostics().stream().map(diagnostic -> diagnostic.code()).toList());
      assertEquals(InvocationName.Unknown.INSTANCE, call.invocationName());
      assertEquals(List.of(), call.children(SyntaxRole.METHOD_NAME));
      assertEquals(ResolutionStatus.UNRESOLVED, call.requiredReference().status());
      var selector = originalSelector(ast, call);
      assertTrue(selector.parsedMethodName().isEmpty());
      assertEquals(List.of(new SourceSpan(range.sourceFileKey(), range.startOffset(), range.startOffset() + "this.".length())), selector.origins());
    }
  }

  private static SyntaxNode at(AstResult result, SourceSpan range) {
    return result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION && node.origin().equals(Optional.of(range)))
        .findFirst().orElseThrow();
  }

  private static SourceContext originalSelector(AstResult ast, SyntaxNode call) {
    var path = ast.aggregate().writtenSourceAssociation(call.nodeId()).orElseThrow().ownerPath().child(SourceOwnerPath.Role.METHOD_SELECT, 0);
    return ast.coverage().validationEvidence().writtenInventory().contexts().stream().filter(context -> context.address().partition() == SourceContext.Partition.TREE
        && context.address().ownerPath().equals(path)).findFirst().orElseThrow();
  }

  private AstResult produce(String text) {
    var file = SourceFile.fromContent(capturedPath(Path.of("Calls.java")), text);
    var input = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
    var request = new AstProductionRequest(input, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), AstProfile.JAVA_SOURCE_MODULE_SERVICES);
    return JavaFrontends.standard().produce(request).result().orElseThrow();
  }

  private static SourceSpan span(AstResult ast, String text) {
    var file = ast.snapshot().sourceFiles().getFirst();
    var start = file.content().indexOf(text);
    return new SourceSpan(file.sourceFileKey(), start, start + text.length());
  }

  private static void assertLowering(AstResult ast, String owner, SourceSpan callRange, InvocationName expectedName) {
    var method = ast.aggregate().methodSyntax(owner + "#use()").orElseThrow();
    var written = SourceExecutionTraversal.nodes(method.root());
    var call = written.stream().filter(node -> node.origin().equals(Optional.of(callRange))).findFirst().orElseThrow();
    var names = written.stream().filter(node -> node.syntaxKind() == SyntaxKind.METHOD_NAME).toList();
    assertEquals(call.children(SyntaxRole.METHOD_NAME), names);
    assertEquals(expectedName, call.invocationName());
    assertEquals(expectedName.knownSpelling(), originalSelector(ast, call).parsedMethodName());
    if (expectedName instanceof InvocationName.Verified) {
      assertEquals(1, names.size());
      assertFalse(method.attributedOccurrences().stream().anyMatch(value -> value.nodeKey().equals(names.getFirst().nodeId())));
    } else {
      assertTrue(names.isEmpty());
    }
    assertTrue(method.useDecision(call.nodeId(), SyntaxRole.METHOD_NAME, 0).isEmpty());
    var executable = ExecutableSyntaxTraversal.nodes(method.root());
    assertTrue(executable.contains(call));
    assertFalse(executable.stream().anyMatch(node -> node.syntaxKind() == SyntaxKind.METHOD_NAME));
    var outcome = CfgDerivers.standard().derive(ast, new CfgRequest(ast.identity(), List.of(owner + "#use()"), CfgProfile.JAVA_BOUNDED));
    assertEquals(MethodCfgState.AVAILABLE, outcome.methods().getFirst().state(), outcome.diagnostics().toString());
    var operations = outcome.methods().getFirst().graph().orElseThrow().operationNodes();
    var invokes = operations.stream().filter(node -> node.kind() == OperationKind.INVOKE).toList();
    assertEquals(1, invokes.size());
    var invoke = invokes.getFirst();
    assertEquals(List.of(callRange), invoke.origins());
    assertEquals("sum", invoke.detail());
    assertEquals(Optional.of("sum"), invoke.definedValue().orElseThrow().displayName());
    assertEquals(ValueKind.RECEIVER, invoke.operands().getFirst().value().kind());
    assertEquals(Optional.of("this"), invoke.operands().getFirst().value().displayName());
    assertEquals(List.of(Optional.empty(), Optional.of("3"), Optional.of("5")), invoke.operands().stream().map(operand -> operand.value().literal()).toList());
    assertEquals(List.of(Optional.of(owner + "#sum(int,int)")), invoke.semanticReferences().stream().map(reference -> reference.symbolKey()).toList());
    assertEquals(List.of(Optional.of("3"), Optional.of("5")), operations.stream().flatMap(node -> node.definedValue().stream())
        .filter(value -> value.literal().isPresent()).map(value -> value.literal()).toList());
  }

  private record NameCase(AstResult result, SourceSpan callRange, InvocationName name) {}
}

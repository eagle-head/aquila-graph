package org.aquilagraph.frontend.internal;

import static org.aquilagraph.testsupport.InvocationNameFixture.withoutNameRange;
import static org.aquilagraph.testsupport.TestLocations.capturedAbsolute;
import static org.aquilagraph.testsupport.TestLocations.capturedPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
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
import org.aquilagraph.source.api.CoverageFactReference;
import org.aquilagraph.source.api.FeatureContextOutcome.Mode;
import org.aquilagraph.source.api.InvocationForm;
import org.aquilagraph.source.api.InvocationName;
import org.aquilagraph.source.api.MethodBodyOrigin;
import org.aquilagraph.source.api.ResolutionStatus;
import org.aquilagraph.source.api.SourceContext;
import org.aquilagraph.source.api.SourceOwnerPath;
import org.aquilagraph.source.api.SourceQualificationReason.Context;
import org.aquilagraph.source.api.SourceQualificationReason.EvidenceRole;
import org.aquilagraph.source.api.SourceQualificationReason.Node;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxValue;
import org.aquilagraph.source.retention.AstCodec;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;

class InvocationNameQualificationTest {
  @TempDir Path directory;

  @Test
  void givenACallInAnAuxiliaryConstructor_whenQualified_thenOnlyTheNamedInvocationHasAMissingNameReason() throws IOException {
    // Arrange
    var file = file("class Calls { Calls() { f(); } void f() {} }");
    var profile = AstProfile.JAVA_SOURCE_MODULE_SERVICES;
    var complete = produce(file, profile);
    var callRange = range(file, "f()");
    var token = range(file, "f");
    var constructor = complete.program().methods().stream().filter(method -> method.constructor()).findFirst().orElseThrow().methodKey();

    // Act
    var partial = JavaCoverageTestSupport.withUnavailableBody(complete.snapshot(), profile, "<init>");

    // Assert
    assertEquals(AstCompletion.COMPLETE, complete.completion(), complete.qualification()::toString);
    var written = assertName(complete, callRange, "f", true);
    for (var retained : readBack(partial)) {
      assertEquals(AstCompletion.INCOMPLETE, retained.completion());
      assertEquals(Optional.of(MethodBodyOrigin.UNAVAILABLE_SOURCE_POSITION), retained.aggregate().methodBodyOrigin(constructor));
      var calls = retained.body(constructor).orElseThrow().root().descendantsAndSelf().stream()
          .filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION).toList();
      assertEquals(List.of(InvocationName.Inapplicable.INSTANCE, new InvocationName.Unlocated("f")),
          calls.stream().map(SyntaxNode::invocationName).toList());
      var call = calls.getLast();
      assertEquals(callRange, call.origin().orElseThrow());
      assertEquals(written.requiredReference().symbolKey(), call.requiredReference().symbolKey());
      var evidence = retained.coverage().validationEvidence();
      var selector = evidence.writtenInventory().contexts().stream().filter(context -> context.origins().equals(List.of(token))
          && context.parsedMethodName().equals(Optional.of("f"))).findFirst().orElseThrow();
      var reasons = retained.qualification().reasons();
      assertEquals(List.of(new Node(call.nodeId(), file.sourceFileKey())), reasons.stream()
          .filter(reason -> reason.role() == EvidenceRole.SOURCE_FORM).map(reason -> reason.subject()).toList());
      assertTrue(reasons.stream().anyMatch(reason -> reason.role() == EvidenceRole.COVERAGE_SUPPORT
          && reason.subject().equals(new Context(selector.address()))));
    }
  }

  @TestFactory
  Stream<DynamicTest> givenAFieldInitializerOrLocalClassMethod_whenItsNameRangeIsWithheld_thenQualificationIdentifiesTheCall() {
    // Arrange
    record Scope(AstProfile profile, String source) {}
    var scopes = List.of(
        new Scope(AstProfile.JAVA_SOURCE_INITIALIZATION, "class Calls { int field = this.f(); int f() { return 1; } }"),
        new Scope(AstProfile.JAVA_SOURCE_NESTED, "class Calls { void outer() { class Local { int nested() { return this.f(); } "
            + "int f() { return 1; } } } }"));
    return scopes.stream().map(scope -> DynamicTest.dynamicTest(scope.profile().version(), () -> {
      // Arrange
      var file = file(scope.source());
      var callRange = range(file, "this.f()");
      var complete = produce(file, scope.profile());

      // Act
      var partial = withoutNameRange(complete, callRange);

      // Assert
      assertEquals(AstCompletion.COMPLETE, complete.completion(), complete.qualification()::toString);
      var call = assertName(complete, callRange, "f", true);
      var target = call.requiredReference().symbolKey().orElseThrow();
      for (var retained : readBack(partial)) {
        assertEquals(AstCompletion.INCOMPLETE, retained.completion());
        var unlocated = assertName(retained, callRange, "f", false);
        assertEquals(call.nodeId(), unlocated.nodeId());
        assertEquals(target, unlocated.requiredReference().symbolKey().orElseThrow());
      }
    }));
  }

  @TestFactory
  Stream<DynamicTest> givenTwoResolvedCalls_whenEitherWrittenNameIsWithheld_thenEachProfileQualifiesTheExactCall() {
    return Stream.of(AstProfile.JAVA_SOURCE_BOUNDED, AstProfile.JAVA_SOURCE_EXPANDED, AstProfile.JAVA_SOURCE_INITIALIZATION,
        AstProfile.JAVA_SOURCE_NESTED, AstProfile.JAVA_SOURCE_ENUM_INITIALIZATION, AstProfile.JAVA_SOURCE_DECLARATIONS,
        AstProfile.JAVA_SOURCE_UNITS, AstProfile.JAVA_SOURCE_FIDELITY, AstProfile.JAVA_SOURCE_MODULE_SERVICES)
        .map(profile -> DynamicTest.dynamicTest(profile.version(), () -> {
          // Arrange
          var file = file("class Calls { void use(Calls obj) { f(); obj.f(); } void f() {} }");
          var implicit = range(file, "f()");
          var explicit = range(file, "obj.f()");
          var complete = produce(file, profile);
          var target = Optional.of(declaredMethodKey(complete, "f"));

          // Act
          var withoutImplicit = withoutNameRange(complete, implicit);
          var withoutExplicit = withoutNameRange(complete, explicit);

          // Assert
          assertEquals(AstCompletion.COMPLETE, complete.completion(), complete.qualification()::toString);
          for (var actual : List.of(complete, withoutImplicit, withoutExplicit)) {
            var expectedCompletion = actual == complete ? AstCompletion.COMPLETE : AstCompletion.INCOMPLETE;
            for (var result : readBack(actual)) {
              assertEquals(expectedCompletion, result.completion());
              var first = assertName(result, implicit, "f", actual != withoutImplicit);
              var second = assertName(result, explicit, "f", actual != withoutExplicit);
              assertEquals(target, first.requiredReference().symbolKey());
              assertEquals(target, second.requiredReference().symbolKey());
              assertEquals(new SourceSpan(file.sourceFileKey(), explicit.startOffset(), explicit.startOffset() + "obj".length()),
                  second.requiredChild(SyntaxRole.RECEIVER).origin().orElseThrow());
            }
          }
        }));
  }

  @Test
  void givenAnUnresolvedMemberCall_whenOnlyItsSelectorEndIsWithheld_thenSpellingSurvivesWithoutBorrowingARange() {
    // Arrange
    var file = file("class Calls { void use() { this.lookup(); } }");
    var range = range(file, "this.lookup()");
    var selector = range(file, "this.lookup");
    var located = produce(file, AstProfile.JAVA_SOURCE_MODULE_SERVICES);

    // Act
    var unlocated = JavaCoverageTestSupport.withMissingMemberSelectorEndpoint(located, selector, true);

    // Assert
    for (var actual : List.of(located, unlocated)) {
      for (var result : readBack(actual)) {
        var call = assertName(result, range, "lookup", actual == located);
        assertEquals(ResolutionStatus.UNRESOLVED, call.requiredReference().status());
        assertEquals(Optional.empty(), call.requiredReference().symbolKey());
        assertEquals(AstCompletion.INCOMPLETE, result.completion());
        assertTrue(result.diagnostics().containsAll(located.diagnostics()));
      }
    }
  }

  @Test
  void givenUnknownUnresolvedAndHealthyCalls_whenProducedAndReadBack_thenEachNameRetainsItsOwnEvidence() {
    // Arrange
    var file = file("class Calls { void use() { this.(); missing(); known(); } void known() {} }");
    var unknown = range(file, "this.()");
    var missing = range(file, "missing()");
    var known = range(file, "known()");

    // Act
    var partial = produce(file, AstProfile.JAVA_SOURCE_MODULE_SERVICES);

    // Assert
    for (var result : readBack(partial)) {
      assertEquals(AstCompletion.INCOMPLETE, result.completion());
      var recovered = at(result, unknown);
      assertEquals(InvocationName.Unknown.INSTANCE, recovered.invocationName());
      assertEquals(List.of(), recovered.children(SyntaxRole.METHOD_NAME));
      assertEquals(InvocationForm.INSTANCE_THIS, recovered.value(SyntaxValue.Invocation.class).form());
      assertEquals(ResolutionStatus.UNRESOLVED, recovered.requiredReference().status());
      assertSelectorCoverage(result, recovered, Optional.empty(), false);
      assertEquals(ResolutionStatus.UNRESOLVED, assertName(result, missing, "missing", true).requiredReference().status());
      assertEquals(Optional.of(declaredMethodKey(result, "known")), assertName(result, known, "known", true).requiredReference().symbolKey());
    }
  }

  private static String declaredMethodKey(AstResult result, String name) {
    return result.program().methods().stream().filter(method -> method.name().equals(name)).findFirst().orElseThrow().methodKey();
  }

  private SourceFile file(String content) {
    return SourceFile.fromContent(capturedPath(Path.of("Calls.java")), content);
  }

  private AstResult produce(SourceFile file, AstProfile profile) {
    var input = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
    var request = new AstProductionRequest(input, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), profile);
    return JavaFrontends.standard().produce(request).result().orElseThrow();
  }

  private static List<AstResult> readBack(AstResult fresh) {
    var decoded = AstCodec.decode(AstCodec.encode(fresh), fresh.identity());
    assertEquals(fresh.identity(), decoded.identity());
    assertEquals(fresh.qualification(), decoded.qualification());
    assertEquals(fresh.diagnostics(), decoded.diagnostics());
    assertEquals(fresh.aggregate().rangeTuples(), decoded.aggregate().rangeTuples());
    assertEquals(fresh.aggregate().structuralEdges(), decoded.aggregate().structuralEdges());
    return List.of(fresh, decoded);
  }

  private static SyntaxNode assertName(AstResult result, SourceSpan range, String spelling, boolean located) {
    var call = at(result, range);
    var end = range.endOffsetExclusive() - "()".length();
    var token = new SourceSpan(range.sourceFileKey(), end - spelling.length(), end);
    var leaves = result.aggregate().rangeTuples().stream().filter(tuple -> tuple.range().equals(token))
        .flatMap(tuple -> result.aggregate().structuralEdges().stream()
            .filter(edge -> edge.childKey().equals(tuple.nodeKey()) && edge.role() == SyntaxRole.METHOD_NAME && edge.position() == 0))
        .toList();
    if (located) {
      assertEquals(new InvocationName.Verified(spelling, token), call.invocationName());
      assertEquals(1, leaves.size());
      var edge = leaves.getFirst();
      assertSame(call, result.aggregate().node(edge.parentKey()).orElseThrow());
      assertEquals(List.of(result.aggregate().node(edge.childKey()).orElseThrow()), call.children(SyntaxRole.METHOD_NAME));
    } else {
      assertEquals(new InvocationName.Unlocated(spelling), call.invocationName());
      assertEquals(List.of(), leaves);
      assertEquals(List.of(), call.children(SyntaxRole.METHOD_NAME));
    }
    assertSelectorCoverage(result, call, Optional.of(spelling), located);
    return call;
  }

  private static void assertSelectorCoverage(AstResult result, SyntaxNode call, Optional<String> spelling, boolean located) {
    var evidence = result.coverage().validationEvidence();
    var path = result.aggregate().writtenSourceAssociation(call.nodeId()).orElseThrow().ownerPath().child(SourceOwnerPath.Role.METHOD_SELECT, 0);
    var selector = evidence.writtenInventory().contexts().stream().filter(context -> context.address().partition() == SourceContext.Partition.TREE
        && context.address().ownerPath().equals(path) && context.address().sourceFileKey().equals(call.sourceFileKey())).findFirst().orElseThrow();
    assertEquals(spelling, selector.parsedMethodName());
    var disposition = evidence.outcomes().stream().filter(outcome -> outcome.address().equals(selector.address())).findFirst().orElseThrow().support();
    assertEquals(located ? Mode.FACTS : Mode.FAILED, disposition.mode());
    assertEquals(call.children(SyntaxRole.METHOD_NAME).stream().map(SyntaxNode::nodeId).toList(),
        disposition.facts().stream().map(CoverageFactReference::identity).toList());
    var reasons = result.qualification().reasons();
    assertEquals(!located, reasons.stream().anyMatch(reason -> reason.role() == EvidenceRole.SOURCE_FORM
        && reason.subject().equals(new Node(call.nodeId(), call.sourceFileKey()))));
    assertEquals(!located, reasons.stream().anyMatch(reason -> reason.role() == EvidenceRole.COVERAGE_SUPPORT
        && reason.subject().equals(new Context(selector.address()))));
  }

  private static SyntaxNode at(AstResult result, SourceSpan range) {
    var matches = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION
        && node.origin().equals(Optional.of(range))).toList();
    assertEquals(1, matches.size(), range.toString());
    return matches.getFirst();
  }

  private static SourceSpan range(SourceFile file, String text) {
    var start = file.content().indexOf(text);
    return new SourceSpan(file.sourceFileKey(), start, start + text.length());
  }
}

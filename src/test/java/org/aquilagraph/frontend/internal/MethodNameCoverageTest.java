package org.aquilagraph.frontend.internal;

import static org.aquilagraph.testsupport.InvocationNameFixture.withoutNameRange;
import static org.aquilagraph.testsupport.TestLocations.capturedAbsolute;
import static org.aquilagraph.testsupport.TestLocations.capturedPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
import org.aquilagraph.source.admission.CoverageActualFacts;
import org.aquilagraph.source.admission.CoverageAdmission;
import org.aquilagraph.source.admission.SyntaxAnalysisInput;
import org.aquilagraph.source.api.AstCompletion;
import org.aquilagraph.source.api.AstProductionRequest;
import org.aquilagraph.source.api.AstProfile;
import org.aquilagraph.source.api.CoverageFactReference;
import org.aquilagraph.source.api.FeatureContextOutcome;
import org.aquilagraph.source.api.FeatureContextOutcome.Mode;
import org.aquilagraph.source.api.FeatureContextOutcome.Support;
import org.aquilagraph.source.api.LanguageFeatureCoverageResult;
import org.aquilagraph.source.api.SourceContext.Partition;
import org.aquilagraph.source.api.SourceOwnerPath.Role;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.internal.SourceValueCapture;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;

class MethodNameCoverageTest {
  @TempDir Path directory;

  @TestFactory
  Stream<DynamicTest> givenMissingMethodName_whenCoverageClaimsTheCallOrAnotherIdentifier_thenSourceRejectsTheCopiedClaim() {
    return Stream.of("f()", "obj.f()").map(expression -> DynamicTest.dynamicTest(expression, () -> assertCopiedClaimRejected(expression)));
  }

  private void assertCopiedClaimRejected(String expression) {
    // Arrange
    var content = "class Sample { void f() {} void run(Sample obj) { " + expression + "; this.f(); } }";
    var source = SourceFile.fromContent(capturedPath(Path.of("Sample.java")), content);
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(source));
    var request = new AstProductionRequest(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), AstProfile.JAVA_SOURCE_BOUNDED);
    var complete = JavaFrontends.standard().produce(request).result().orElseThrow();
    int start = content.indexOf(expression + ";");
    var range = new SourceSpan(source.sourceFileKey(), start, start + expression.length());
    var result = withoutNameRange(complete, range);
    var input = SourceValueCapture.capture(result);
    var actual = CoverageActualFacts.capture(input.program(), input.aggregate());
    var call = result.aggregate().nodes().stream().filter(node -> node.origin().equals(Optional.of(range))).findFirst().orElseThrow();
    var path = result.aggregate().writtenSourceAssociation(call.nodeId()).orElseThrow().ownerPath().child(Role.METHOD_SELECT, 0);
    var owner = actual.withIdentity(source.sourceFileKey(), call.nodeId()).getFirst();
    var otherName = result.aggregate().nodes().stream().flatMap(node -> node.children(SyntaxRole.METHOD_NAME).stream()).findFirst().orElseThrow();
    var other = actual.withIdentity(source.sourceFileKey(), otherName.nodeId()).getFirst();
    var selector = result.coverage().validationEvidence().outcomes().stream()
        .filter(outcome -> outcome.address().partition() == Partition.TREE && outcome.address().ownerPath().equals(path)).findFirst().orElseThrow();

    // Act
    var failures = List.of(owner, other).stream().map(substitute -> {
      var claim = claim(input, selector, substitute);
      return assertThrows(IllegalArgumentException.class, () -> new SyntaxAnalysisInput(input.snapshot(), input.environmentSnapshot(),
          input.program(), input.aggregate(), List.of(), claim)).getMessage();
    }).toList();

    // Assert
    assertEquals(AstCompletion.COMPLETE, complete.completion());
    assertEquals(Mode.FAILED, selector.support().mode());
    assertEquals(List.of("frontend.missing-source-evidence"), result.diagnostics().stream().map(event -> event.code()).toList());
    var expected = "Method selector support must match its exact retained method name: " + selector.address();
    assertEquals(List.of(expected, expected), failures);
  }

  private static LanguageFeatureCoverageResult claim(SyntaxAnalysisInput input, FeatureContextOutcome selector, CoverageFactReference substitute) {
    var evidence = input.languageFeatureCoverageResult().validationEvidence();
    var support = new Support(Mode.FACTS, List.of(substitute), Optional.empty(), Optional.empty(), Optional.empty());
    var outcomes = evidence.outcomes().stream().map(outcome -> outcome.equals(selector)
        ? new FeatureContextOutcome(outcome.address(), outcome.occurrence(), outcome.observation(), outcome.encounteredValue(), support, List.of())
        : outcome).toList();
    return CoverageAdmission.fromEvidence(input.languageFeatureCoverage(), evidence.writtenInventory(), evidence.attributedExpectations(),
        outcomes, evidence.unmatchedFacts(), List.of());
  }
}

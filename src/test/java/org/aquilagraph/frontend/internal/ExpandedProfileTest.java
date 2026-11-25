package org.aquilagraph.frontend.internal;

import static org.aquilagraph.testsupport.TestLocations.capturedAbsolute;
import static org.aquilagraph.testsupport.TestLocations.capturedPath;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.aquilagraph.application.AnalysisCapabilities;
import org.aquilagraph.application.AnalysisCompletion;
import org.aquilagraph.application.AnalysisComputationRequest;
import org.aquilagraph.cfg.CfgDerivers;
import org.aquilagraph.cfg.api.CfgProfile;
import org.aquilagraph.cfg.api.CfgRequest;
import org.aquilagraph.cfg.api.CfgState;
import org.aquilagraph.cfg.api.GraphSourceRef;
import org.aquilagraph.cfg.api.MethodCfgState;
import org.aquilagraph.identity.api.CompilerConfiguration;
import org.aquilagraph.identity.api.InputSnapshot;
import org.aquilagraph.identity.api.JavaRelease;
import org.aquilagraph.identity.api.SourceFile;
import org.aquilagraph.identity.api.SourceOccurrence;
import org.aquilagraph.source.retention.AstCodec;
import org.aquilagraph.source.internal.AstResultAdmission;
import org.aquilagraph.source.api.AstCompletion;
import org.aquilagraph.source.api.AstContractException;
import org.aquilagraph.source.api.AstProducer;
import org.aquilagraph.source.api.AstProductionRequest;
import org.aquilagraph.source.api.AstProfile;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ExpandedProfileTest {
  @TempDir Path directory;

  @Test
  void givenNamedInvocationRequirements_whenSelectingAProfileTier_thenEachSuccessorHasADistinctRecognizedIdentity() {
    // Arrange
    var tiers = List.of(AstProfile.JAVA_SOURCE_BOUNDED, AstProfile.JAVA_SOURCE_EXPANDED, AstProfile.JAVA_SOURCE_INITIALIZATION,
        AstProfile.JAVA_SOURCE_NESTED, AstProfile.JAVA_SOURCE_ENUM_INITIALIZATION, AstProfile.JAVA_SOURCE_DECLARATIONS,
        AstProfile.JAVA_SOURCE_UNITS, AstProfile.JAVA_SOURCE_FIDELITY, AstProfile.JAVA_SOURCE_MODULE_SERVICES);

    // Act
    var versions = tiers.stream().map(AstProfile::version).toList();

    // Assert
    assertEquals(List.of("java-source-bounded/3", "java-source-expanded/17", "java-source-expanded/18", "java-source-expanded/19",
        "java-source-expanded/20", "java-source-expanded/21", "java-source-expanded/22", "java-source-expanded/23",
        "java-source-expanded/24"), versions);
    assertTrue(versions.stream().map(AstProfile::new).allMatch(AstProfile::isSupported));
  }

  @Test
  void givenSupportedSource_whenRequestingBothProfiles_thenClosedStructureMatchesAndProfileIdentitiesDiffer() {
    // Arrange
    AstProducer producer = new JavaFrontend(new JavaSourceLoader());
    var input = snapshot("class Stored { int value(int x) { return x + 7; } void empty() { return; } }");

    // Act
    var bounded = producer.produce(new AstProductionRequest(input, configuration(), AstProfile.JAVA_SOURCE_BOUNDED));
    var expanded = producer.produce(new AstProductionRequest(input, configuration(), AstProfile.JAVA_SOURCE_EXPANDED));
    var left = bounded.result().orElseThrow();
    var right = expanded.result().orElseThrow();
    var method = right.program().methods().stream().filter(value -> value.name().equals("value")).findFirst().orElseThrow();
    var returned = right.body(method.methodKey()).orElseThrow().root().requiredChild(SyntaxRole.STATEMENT);
    var sum = returned.requiredChild(SyntaxRole.EXPRESSION);
    var empty = right.program().methods().stream().filter(value -> value.name().equals("empty")).findFirst().orElseThrow();
    var decoded = AstCodec.decode(AstCodec.encode(right), right.identity());

    // Assert
    assertEquals("java-source-bounded/3", bounded.profile().version());
    assertEquals("java-source-expanded/17", expanded.profile().version());
    assertEquals(AstCompletion.COMPLETE, bounded.completion(), bounded.diagnostics().toString());
    assertEquals(AstCompletion.COMPLETE, expanded.completion(), expanded.diagnostics().toString());
    assertEquals(left.aggregate(), right.aggregate());
    assertEquals(left.program(), right.program());
    assertEquals(left.coverage(), right.coverage());
    assertEquals(left.diagnostics(), right.diagnostics());
    assertNotEquals(left.identity(), right.identity());
    assertNotEquals(left.identity().canonicalContentDigest(), right.identity().canonicalContentDigest());
    assertEquals(AstProfile.JAVA_SOURCE_EXPANDED.version(), right.identity().astProfileVersion());
    assertEquals(SyntaxKind.RETURN, returned.syntaxKind());
    assertEquals(JavaSourceKind.PLUS, sum.sourceKind());
    assertEquals(SyntaxKind.VARIABLE_ACCESS, sum.requiredChild(SyntaxRole.LEFT_OPERAND).syntaxKind());
    assertEquals(JavaSourceKind.INT_LITERAL, sum.requiredChild(SyntaxRole.RIGHT_OPERAND).sourceKind());
    assertTrue(sum.requiredChild(SyntaxRole.LEFT_OPERAND).semanticReference().orElseThrow().symbolKey().isPresent());
    assertTrue(right.body(empty.methodKey()).orElseThrow().root().requiredChild(SyntaxRole.STATEMENT)
        .optionalChild(SyntaxRole.EXPRESSION).isEmpty());
    assertEquals(right.identity(), decoded.identity());
    assertEquals(right.aggregate(), decoded.aggregate());
    assertEquals(right.coverage(), decoded.coverage());
    assertEquals(right.bodyRef(method.methodKey()), decoded.bodyRef(method.methodKey()));
    assertArrayEquals(AstCodec.encode(right), AstCodec.encode(decoded));
    assertThrows(AstContractException.class, () -> AstCodec.decode(AstCodec.encode(left), right.identity()));
  }

  @Test
  void givenSameLocalKeyUnderDifferentProfiles_whenResolvingOccurrences_thenExactOwnerIsRequired() {
    // Arrange
    AstProducer producer = new JavaFrontend(new JavaSourceLoader());
    var input = snapshot("class Stored { int value() { return 7; } }");
    var bounded = producer.produce(new AstProductionRequest(input, configuration(), AstProfile.JAVA_SOURCE_BOUNDED)).result()
        .orElseThrow();
    var expanded = producer.produce(new AstProductionRequest(input, configuration(), AstProfile.JAVA_SOURCE_EXPANDED)).result()
        .orElseThrow();
    var method = bounded.program().methods().stream().filter(value -> value.name().equals("value")).findFirst().orElseThrow();
    var node = bounded.body(method.methodKey()).orElseThrow().root().requiredChild(SyntaxRole.STATEMENT);
    var owned = new SourceOccurrence(bounded.identity(), node.nodeId());
    var foreign = new SourceOccurrence(expanded.identity(), node.nodeId());

    // Act and Assert
    assertEquals(node.nodeId(), expanded.body(method.methodKey()).orElseThrow().root().requiredChild(SyntaxRole.STATEMENT).nodeId());
    assertNotEquals(bounded.identity(), expanded.identity());
    assertSame(node, bounded.node(owned).orElseThrow());
    assertThrows(IllegalArgumentException.class, () -> bounded.node(foreign));
    assertTrue(bounded.node(new SourceOccurrence(bounded.identity(), "unknown-occurrence")).isEmpty());
  }

  @Test
  void givenMatchingLocalKeysWithForeignProfileIdentity_whenAssociatingGraphSource_thenForeignOccurrenceIsRejected() {
    // Arrange
    AstProducer producer = new JavaFrontend(new JavaSourceLoader());
    var input = snapshot("class Stored { int value() { return 7; } }");
    var bounded = producer.produce(new AstProductionRequest(input, configuration(), AstProfile.JAVA_SOURCE_BOUNDED)).result()
        .orElseThrow();
    var expanded = producer.produce(new AstProductionRequest(input, configuration(), AstProfile.JAVA_SOURCE_EXPANDED)).result()
        .orElseThrow();
    var method = bounded.program().methods().stream().filter(value -> value.name().equals("value")).findFirst().orElseThrow();
    var body = bounded.bodyRef(method.methodKey()).orElseThrow();
    var key = bounded.body(method.methodKey()).orElseThrow().root().requiredChild(SyntaxRole.STATEMENT).nodeId();
    var owned = new SourceOccurrence(bounded.identity(), key);
    var foreign = new SourceOccurrence(expanded.identity(), key);

    // Act and Assert
    assertEquals(key, expanded.body(method.methodKey()).orElseThrow().root().requiredChild(SyntaxRole.STATEMENT).nodeId());
    var association = new GraphSourceRef(body, Optional.of(owned), "operation/RETURN");
    assertEquals(body, association.body());
    assertEquals(Optional.of(owned), association.occurrence());
    assertThrows(IllegalArgumentException.class, () -> new GraphSourceRef(body, Optional.of(foreign), "operation/RETURN"));
  }

  @Test
  void givenEmptyCapture_whenRequestingExpanded_thenUnavailableProfileIsRetainedWithoutCompilerAcquisition() throws IOException {
    // Arrange
    var calls = new AtomicInteger();
    var frontend = new JavaFrontend(new JavaSourceLoader(), new JavaAnalysisPipeline(
        new AnalysisEnvironmentCapture(new CompilerDependencyCapture()), () -> {
          calls.incrementAndGet();
          throw new AssertionError("Empty capture must not acquire a compiler");
        }));
    var input = InputSnapshot.fromSources(capturedAbsolute(directory), List.of());

    // Act
    var bounded = frontend.produce(input, configuration(), AstProfile.JAVA_SOURCE_BOUNDED);
    var expanded = frontend.produce(input, configuration(), AstProfile.JAVA_SOURCE_EXPANDED);

    // Assert
    assertEquals(AstCompletion.UNAVAILABLE, expanded.completion());
    assertEquals(AstProfile.JAVA_SOURCE_EXPANDED, expanded.profile());
    assertEquals(input, expanded.capturedInput().orElseThrow());
    assertEquals(configuration(), expanded.requestedConfiguration().orElseThrow());
    assertEquals(bounded.coverageQualification(), expanded.coverageQualification());
    assertTrue(expanded.capturedEnvironment().isEmpty());
    assertTrue(expanded.result().isEmpty());
    assertNotEquals(bounded.sourceSubjectDigest(), expanded.sourceSubjectDigest());
    assertEquals(0, calls.get());
  }

  @Test
  void givenSupersededOrUnknownProfile_whenProducingOrAdmitting_thenUnsupportedVersionIsRejected() throws IOException {
    // Arrange
    var frontend = new JavaFrontend(new JavaSourceLoader());
    var input = snapshot("class Stored { int value() { return 1; } }");
    var facts = new JavaAnalysisPipeline(new AnalysisEnvironmentCapture(new CompilerDependencyCapture())).analyze(input, configuration(), JavaTranslationPolicy.legacyAnalysis());
    var versions = List.of("java-source-bounded/1", "java-source-expanded/1", "java-source-expanded/2", "java-source-expanded/3",
        "java-source-expanded/4", "java-source-expanded/5", "java-source-expanded/6", "java-source-expanded/7",
        "java-source-expanded/8", "java-source-expanded/99");
    for (var version : versions) {
      var unsupported = new AstProfile(version);

      // Act
      var production = assertThrows(IllegalArgumentException.class,
          () -> frontend.produce(new AstProductionRequest(input, configuration(), unsupported)));
      var admission = assertThrows(AstContractException.class, () -> AstResultAdmission.admit(facts, unsupported, "javac-public/1"));

      // Assert
      assertFalse(unsupported.isSupported());
      assertTrue(production.getMessage().contains(version));
      assertTrue(admission.getCause().getMessage().contains(version));
    }
  }

  @Test
  void givenUnsupportedLocalTypeOrCompilerError_whenRequestingExpanded_thenIncompleteSourcePreservesTheActualGap() {
    // Arrange
    AstProducer producer = new JavaFrontend(new JavaSourceLoader());
    var unsupported = snapshot("class Stored { int value(int x) { class Local {} return x; } }");
    var erroneous = snapshot("class Stored { int value() { return missing; } }");

    // Act
    var selection = producer.produce(new AstProductionRequest(unsupported, configuration(), AstProfile.JAVA_SOURCE_EXPANDED));
    var error = producer.produce(new AstProductionRequest(erroneous, configuration(), AstProfile.JAVA_SOURCE_EXPANDED));

    // Assert
    assertEquals(AstCompletion.INCOMPLETE, selection.completion());
    assertTrue(selection.result().orElseThrow().aggregate().nodes().stream()
        .anyMatch(node -> node.sourceKind() == JavaSourceKind.CLASS && node.syntaxKind() == SyntaxKind.UNSUPPORTED));
    assertTrue(selection.diagnostics().stream().anyMatch(value -> value.isError()));
    assertEquals(AstCompletion.INCOMPLETE, error.completion());
    assertTrue(error.diagnostics().stream().anyMatch(value -> value.code().contains("cant.resolve")), error.diagnostics().toString());
    var copied = AstCodec.decode(AstCodec.encode(selection.result().orElseThrow()), selection.result().orElseThrow().identity());
    assertEquals(selection.diagnostics(), copied.diagnostics());
    assertEquals(AstCompletion.INCOMPLETE, copied.completion());
  }

  @Test
  void givenExpandedApplicationRequest_whenDerivingExistingWithNativeRefusal_thenSourceQualificationAndContentStayUnchanged() {
    // Arrange
    var frontend = new JavaFrontend(new JavaSourceLoader());
    var runner = AnalysisCapabilities.computation(frontend, CfgDerivers.standard());
    var input = snapshot("class Stored { int choose(int x) { return switch (x) { default -> 7; }; } }");
    var request = new AnalysisComputationRequest(
        new AstProductionRequest(input, configuration(), AstProfile.JAVA_SOURCE_EXPANDED), Optional.empty());

    // Act
    var sourceOnly = runner.analyze(request);
    var ast = sourceOnly.representation().ast();
    var source = ast.result().orElseThrow();
    var method = source.program().methods().stream().filter(value -> value.name().equals("choose")).findFirst().orElseThrow();
    var originalBytes = AstCodec.encode(source);
    var supported = AnalysisCapabilities.existingSourceDerivation(CfgDerivers.standard()).deriveExisting(ast, new CfgRequest(source.identity(), List.of(method.methodKey()), CfgProfile.JAVA_BOUNDED));
    var refused = AnalysisCapabilities.existingSourceDerivation(CfgDerivers.standard()).deriveExisting(ast,
        new CfgRequest(source.identity(), List.of(method.methodKey()), CfgProfile.JAVA_WITHOUT_SWITCH_EXPRESSIONS));

    // Assert
    assertEquals(AnalysisCompletion.COMPLETE, sourceOnly.completion());
    assertTrue(sourceOnly.representation().cfg().isEmpty());
    assertEquals(CfgState.COMPLETE, supported.representation().cfg().orElseThrow().state());
    assertEquals(MethodCfgState.AVAILABLE, supported.representation().cfg().orElseThrow().methods().getFirst().state());
    assertFalse(supported.representation().cfg().orElseThrow().methods().getFirst().graph().orElseThrow().operationNodes().isEmpty());
    assertEquals(AnalysisCompletion.PARTIAL, refused.completion());
    assertEquals(MethodCfgState.UNSUPPORTED, refused.representation().cfg().orElseThrow().methods().getFirst().state());
    assertSame(ast, refused.representation().ast());
    assertEquals(AstCompletion.COMPLETE, ast.completion());
    assertTrue(ast.diagnostics().isEmpty());
    assertArrayEquals(originalBytes, AstCodec.encode(source));
  }

  private InputSnapshot snapshot(String source) {
    return InputSnapshot.fromSources(capturedAbsolute(directory), List.of(SourceFile.fromContent(capturedPath(Path.of("Stored.java")), source)));
  }

  private static CompilerConfiguration configuration() {
    return CompilerConfiguration.forRelease(JavaRelease.JAVA_25);
  }
}

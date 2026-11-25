package org.aquilagraph.library;

import static org.aquilagraph.testsupport.TestLocations.capturedAbsolute;
import static org.aquilagraph.testsupport.TestLocations.capturedPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.aquilagraph.identity.api.CompilerConfiguration;
import org.aquilagraph.identity.api.InputSnapshot;
import org.aquilagraph.identity.api.JavaRelease;
import org.aquilagraph.identity.api.SourceFile;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.api.AstCompletion;
import org.aquilagraph.source.api.AstProductionRequest;
import org.aquilagraph.source.api.AstProfile;
import org.aquilagraph.source.api.AstResult;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNodeKey;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.FeatureContextOutcome.Mode;
import org.aquilagraph.source.api.SourceContext;
import org.aquilagraph.source.api.SyntaxValue;
import org.aquilagraph.source.retention.AstCodec;
import org.aquilagraph.testsupport.DeclarationNameFixture;
import org.aquilagraph.testsupport.DeclarationNameFixture.SpellingEvidence;
import org.aquilagraph.source.api.SourceQualificationReason;
import org.aquilagraph.application.AnalysisCapabilities;
import org.aquilagraph.application.AstPublicationRequest;
import org.aquilagraph.application.PublicationIntent;
import org.aquilagraph.application.PublicationStatus;
import org.aquilagraph.application.CommitKnowledge;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WrittenDeclarationNavigationTest {
  @TempDir Path directory;

  @Test
  void givenRepeatedTypeAndParameterName_whenReadingClosedAst_thenEachNameSelectsItsOwnHeader() {
    // Arrange
    var source = SourceFile.fromContent(capturedPath(Path.of("T.java")), "class T { T T(T T) { return T; } }");
    var input = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(source));
    var request = new AstProductionRequest(input, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), AstProfile.JAVA_SOURCE_MODULE_SERVICES);

    // Act
    AstResult fresh;
    try (var graph = AquilaGraph.open(ObservabilityConfiguration.disabled())) {
      fresh = graph.produceAst(request).result().orElseThrow();
    }
    var retained = AstCodec.decode(AstCodec.encode(fresh), fresh.identity());

    // Assert
    assertEquals(AstCompletion.COMPLETE, fresh.completion(), fresh.diagnostics().toString());
    for (var result : List.of(fresh, retained)) {
      assertName(result, 12, 13, "T", SyntaxRole.EXECUTABLE_NAME, SyntaxKind.METHOD_DECLARATION);
      assertName(result, 16, 17, "T", SyntaxRole.PARAMETER_NAME, SyntaxKind.PARAMETER_DECLARATION);
    }
  }

  @TestFactory
  Stream<DynamicTest> givenCleanAndRecoveredHeaders_whenSelectingEachProfile_thenOnlyExplicitRetainedDeclarationsHaveNameLeaves() {
    var profiles = List.of(AstProfile.JAVA_SOURCE_BOUNDED, AstProfile.JAVA_SOURCE_EXPANDED, AstProfile.JAVA_SOURCE_INITIALIZATION,
        AstProfile.JAVA_SOURCE_NESTED, AstProfile.JAVA_SOURCE_ENUM_INITIALIZATION, AstProfile.JAVA_SOURCE_DECLARATIONS,
        AstProfile.JAVA_SOURCE_UNITS, AstProfile.JAVA_SOURCE_FIDELITY, AstProfile.JAVA_SOURCE_MODULE_SERVICES);
    return profiles.stream().map(profile -> DynamicTest.dynamicTest(profile.version(), () -> {
      // Arrange
      var prefix = "class T { T(T T) {} void run(T this) { ";
      for (var body : List.of("", "missing();")) {
        var source = prefix + body + "} }";

        // Act
        var fresh = produce(source, profile);
        var decoded = AstCodec.decode(AstCodec.encode(fresh), fresh.identity());

        // Assert
        assertEquals(body.isEmpty() ? AstCompletion.COMPLETE : AstCompletion.INCOMPLETE, decoded.completion(), decoded.qualification()::toString);
        assertEquals(fresh.diagnostics(), decoded.diagnostics());
        assertEquals(body.isEmpty(), decoded.diagnostics().stream().noneMatch(diagnostic -> diagnostic.code().startsWith("compiler.err.")));
        assertName(decoded, 10, 11, "T", SyntaxRole.EXECUTABLE_NAME, SyntaxKind.METHOD_DECLARATION);
        assertName(decoded, 14, 15, "T", SyntaxRole.PARAMETER_NAME, SyntaxKind.PARAMETER_DECLARATION);
        var receiver = decoded.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.RECEIVER_PARAMETER).findFirst().orElseThrow();
        assertTrue(receiver.declarationName().isEmpty());
        assertEquals(3, decoded.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.DECLARATION_NAME).count());
        var formal = fresh.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.PARAMETER_DECLARATION).findFirst().orElseThrow();
        var partial = DeclarationNameFixture.missingProjection(fresh, formal, SpellingEvidence.PARSED_SLOT).result().orElseThrow();
        var read = AstCodec.decode(AstCodec.encode(partial), partial.identity());
        assertEquals(AstCompletion.INCOMPLETE, read.completion());
        assertTrue(read.qualification().reasons().stream().anyMatch(reason -> reason.role() == SourceQualificationReason.EvidenceRole.SOURCE_FORM
            && reason.subject().equals(new SourceQualificationReason.Node(formal.nodeId(), formal.sourceFileKey()))));
        assertTrue(read.diagnostics().containsAll(fresh.diagnostics()));
        assertName(read, 10, 11, "T", SyntaxRole.EXECUTABLE_NAME, SyntaxKind.METHOD_DECLARATION);
      }
    }));
  }

  @TestFactory
  Stream<DynamicTest> givenALocalClassMethod_whenTheProfileRetainsItsOwner_thenTheWrittenNameHasTheSameBoundary() {
    // Arrange
    var text = "class T { void outer() { class Local { void inner() {} } } }";
    return Stream.of(AstProfile.JAVA_SOURCE_BOUNDED, AstProfile.JAVA_SOURCE_EXPANDED, AstProfile.JAVA_SOURCE_INITIALIZATION,
        AstProfile.JAVA_SOURCE_NESTED, AstProfile.JAVA_SOURCE_ENUM_INITIALIZATION, AstProfile.JAVA_SOURCE_DECLARATIONS,
        AstProfile.JAVA_SOURCE_UNITS, AstProfile.JAVA_SOURCE_FIDELITY, AstProfile.JAVA_SOURCE_MODULE_SERVICES).map(profile -> DynamicTest.dynamicTest(profile.version(), () -> {
      // Act
      var result = produce(text, profile);

      // Assert
      var start = text.indexOf("inner");
      if (profile.supportsNestedDeclarations()) {
        assertName(result, start, start + 5, "inner", SyntaxRole.EXECUTABLE_NAME, SyntaxKind.METHOD_DECLARATION);
      } else {
        assertTrue(result.aggregate().nodes().stream().noneMatch(node -> node.declarationSpelling().equals(Optional.of("inner"))));
      }
    }));
  }

  @TestFactory
  Stream<DynamicTest> givenEnumConstantBodyWithAnExplicitFormal_whenReadAcrossProfiles_thenUnsupportedHeadersPreserveTheirSibling() {
    var text = "enum Example { A { void select(int named) {} }; void healthy() {} }";
    return Stream.of(AstProfile.JAVA_SOURCE_BOUNDED, AstProfile.JAVA_SOURCE_EXPANDED, AstProfile.JAVA_SOURCE_INITIALIZATION,
        AstProfile.JAVA_SOURCE_NESTED, AstProfile.JAVA_SOURCE_ENUM_INITIALIZATION, AstProfile.JAVA_SOURCE_DECLARATIONS,
        AstProfile.JAVA_SOURCE_UNITS, AstProfile.JAVA_SOURCE_FIDELITY, AstProfile.JAVA_SOURCE_MODULE_SERVICES).map(profile -> DynamicTest.dynamicTest(profile.version(), () -> {
          // Act
          var fresh = produce(text, profile);
          var retained = AstCodec.decode(AstCodec.encode(fresh), fresh.identity());

          // Assert
          assertEquals(fresh.diagnostics(), retained.diagnostics());
          for (var result : List.of(fresh, retained)) {
            assertName(result, 53, 60, "healthy", SyntaxRole.EXECUTABLE_NAME, SyntaxKind.METHOD_DECLARATION);
            if (profile.supportsEnumInitialization()) {
              assertEquals(AstCompletion.COMPLETE, result.completion());
              assertName(result, 24, 30, "select", SyntaxRole.EXECUTABLE_NAME, SyntaxKind.METHOD_DECLARATION);
              assertName(result, 35, 40, "named", SyntaxRole.PARAMETER_NAME, SyntaxKind.PARAMETER_DECLARATION);
            } else {
              assertEquals(AstCompletion.INCOMPLETE, result.completion());
              assertTrue(result.aggregate().nodes().stream().flatMap(node -> node.declarationSpelling().stream()).noneMatch(List.of("select", "named")::contains));
              var evidence = result.coverage().validationEvidence();
              var formal = evidence.writtenInventory().contexts().stream().filter(context -> context.declarationName()
                  .filter(name -> name.role() == SyntaxRole.PARAMETER_NAME && name.spelling().equals(Optional.of("named"))).isPresent()).findFirst().orElseThrow();
              var properties = evidence.outcomes().stream().filter(outcome -> outcome.address().ownerPath().equals(formal.address().ownerPath())
                  && List.of("VariableTree::Tree#getKind()", "VariableTree::VariableTree#getModifiers()").contains(outcome.address().role())).toList();
              assertEquals(2, properties.size());
              assertTrue(properties.stream().allMatch(outcome -> outcome.support().mode() == Mode.FAILED && !outcome.emissions().isEmpty()));
            }
          }
        }));
  }

  @Test
  void givenAnnotatedConstructorsAndEscapedNames_whenReadmitted_thenOnlyGrammaticalTokensRetainOriginalUtf16Offsets() {
    // Arrange
    var raw = "\\" + "u0072un";
    var source = "@interface Mark { String value(); } record R(int x) { @Mark(\"R\") R {} } "
        + "class T { @Mark(\"T\") T() {} /* " + Character.toString(0x10400) + " */ @Mark(\"run\") void " + raw
        + "(@Mark(\"T\") T T[], T... rest) {} }";

    // Act
    var fresh = produce(source, AstProfile.JAVA_SOURCE_MODULE_SERVICES);
    var decoded = AstCodec.decode(AstCodec.encode(fresh), fresh.identity());

    // Assert
    assertEquals(AstCompletion.COMPLETE, decoded.completion(), decoded.qualification()::toString);
    for (var result : List.of(fresh, decoded)) {
      var compact = source.indexOf("R {}");
      assertName(result, compact, compact + 1, "R", SyntaxRole.EXECUTABLE_NAME, SyntaxKind.METHOD_DECLARATION);
      var ordinary = source.indexOf("T()");
      assertName(result, ordinary, ordinary + 1, "T", SyntaxRole.EXECUTABLE_NAME, SyntaxKind.METHOD_DECLARATION);
      var method = source.indexOf(raw);
      assertName(result, method, method + raw.length(), "run", SyntaxRole.EXECUTABLE_NAME, SyntaxKind.METHOD_DECLARATION);
      var parameter = source.indexOf("T[]");
      assertName(result, parameter, parameter + 1, "T", SyntaxRole.PARAMETER_NAME, SyntaxKind.PARAMETER_DECLARATION);
      var varargs = source.indexOf("rest");
      assertName(result, varargs, varargs + 4, "rest", SyntaxRole.PARAMETER_NAME, SyntaxKind.PARAMETER_DECLARATION);
      assertEquals(2, result.aggregate().structuralEdges().stream().filter(edge -> edge.role() == SyntaxRole.PARAMETER_NAME).count());
    }
  }

  @Test
  void givenWithheldParameterEvidence_whenAdmittedAndSaved_thenThePartialSlotAndItsSiblingSurviveWithoutRepositoryAcquisition() {
    // Arrange
    var complete = produce("class T { void run(T T, int sibling) {} }", AstProfile.JAVA_SOURCE_MODULE_SERVICES);
    var parameter = complete.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.PARAMETER_DECLARATION
        && node.declarationSpelling().equals(Optional.of("T"))).findFirst().orElseThrow();
    for (var remaining : SpellingEvidence.values()) {
      var acquisitions = new AtomicInteger();
      var retention = AnalysisCapabilities.astRetention(context -> {
        acquisitions.incrementAndGet();
        throw new AssertionError("Incomplete source acquired a repository");
      });

      // Act
      var partial = DeclarationNameFixture.missingProjection(complete, parameter, remaining);
      var fresh = partial.result().orElseThrow();
      var read = AstCodec.decode(AstCodec.encode(fresh), fresh.identity());
      var publication = retention.retainAst(new AstPublicationRequest(partial, PublicationIntent.SAVE_COMPLETE_AST));

      // Assert
      assertEquals(AstCompletion.INCOMPLETE, read.completion());
      assertEquals(fresh.qualification(), read.qualification());
      assertEquals(fresh.diagnostics(), read.diagnostics());
      assertEquals(fresh.coverage(), read.coverage());
      var owner = read.aggregate().node(parameter.nodeId()).orElseThrow();
      var slot = owner.declarationName().orElseThrow();
      assertEquals(remaining == SpellingEvidence.UNAVAILABLE ? Optional.empty() : Optional.of("T"), slot.spelling());
      assertTrue(slot.origin().isEmpty());
      assertTrue(read.qualification().reasons().stream().anyMatch(reason -> reason.role() == SourceQualificationReason.EvidenceRole.SOURCE_FORM
          && reason.subject().equals(new SourceQualificationReason.Node(owner.nodeId(), owner.sourceFileKey()))));
      assertName(read, 28, 35, "sibling", SyntaxRole.PARAMETER_NAME, SyntaxKind.PARAMETER_DECLARATION);
      assertEquals(PublicationStatus.NOT_ELIGIBLE, publication.status());
      assertEquals(CommitKnowledge.NOT_STARTED, publication.knowledge());
      assertEquals(0, acquisitions.get());
    }
  }

  @TestFactory
  Stream<DynamicTest> givenAConstructorWithNoProjectedName_whenReadmitted_thenOnlyCorroboratedSpellingSurvives() {
    return Stream.of("class T { T() {} void healthy() {} }", "record T(int x) { T {} void healthy() {} }")
        .map(text -> DynamicTest.dynamicTest(text, () -> {
          // Arrange
          var complete = produce(text, AstProfile.JAVA_SOURCE_MODULE_SERVICES);
          var constructor = complete.aggregate().nodes().stream().filter(node -> node.declarationSpelling().equals(Optional.of("T"))).findFirst().orElseThrow();
          for (var remaining : SpellingEvidence.values()) {
            // Act
            var partial = DeclarationNameFixture.missingProjection(complete, constructor, remaining).result().orElseThrow();
            var decoded = AstCodec.decode(AstCodec.encode(partial), partial.identity());

            // Assert
            assertEquals(partial.coverage(), decoded.coverage());
            assertEquals(partial.qualification(), decoded.qualification());
            for (var result : List.of(partial, decoded)) {
              var owner = result.aggregate().node(constructor.nodeId()).orElseThrow();
              var slot = owner.declarationName().orElseThrow();
              assertEquals(remaining == SpellingEvidence.UNAVAILABLE ? Optional.empty() : Optional.of("T"), slot.spelling());
              assertTrue(slot.origin().isEmpty());
              assertTrue(owner.children(SyntaxRole.EXECUTABLE_NAME).isEmpty());
              assertEquals(AstCompletion.INCOMPLETE, result.completion());
              assertTrue(result.qualification().reasons().stream().anyMatch(reason -> reason.role() == SourceQualificationReason.EvidenceRole.SOURCE_FORM
                  && reason.subject().equals(new SourceQualificationReason.Node(owner.nodeId(), owner.sourceFileKey()))));
              var sibling = text.indexOf("healthy");
              assertName(result, sibling, sibling + "healthy".length(), "healthy", SyntaxRole.EXECUTABLE_NAME, SyntaxKind.METHOD_DECLARATION);
            }
          }
        }));
  }

  @Test
  void givenAnIllegalAnnotationElementParameter_whenRecovered_thenItsTreeHasNoFormalNameSlot() {
    // Arrange
    var text = "@interface A { int value(int illegal); } class T { void healthy(int good) {} }";

    // Act
    var result = produce(text, AstProfile.JAVA_SOURCE_MODULE_SERVICES);
    var read = AstCodec.decode(AstCodec.encode(result), result.identity());

    // Assert
    for (var observed : List.of(result, read)) {
      assertEquals(AstCompletion.INCOMPLETE, observed.completion());
      assertTrue(observed.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("compiler.err.intf.annotation.members.cant.have.params")));
      var illegal = observed.coverage().validationEvidence().writtenInventory().contexts().stream()
          .filter(context -> context.address().partition() == SourceContext.Partition.TREE
              && context.feature().orElseThrow().identifier().equals(JavaSourceKind.VARIABLE.name())
              && context.origins().stream().anyMatch(range -> range.startOffset() == text.indexOf("int illegal"))).toList();
      assertEquals(1, illegal.size());
      assertTrue(illegal.getFirst().declarationName().isEmpty());
      assertName(observed, 56, 63, "healthy", SyntaxRole.EXECUTABLE_NAME, SyntaxKind.METHOD_DECLARATION);
      assertName(observed, 68, 72, "good", SyntaxRole.PARAMETER_NAME, SyntaxKind.PARAMETER_DECLARATION);
    }
    assertEquals(result.diagnostics(), read.diagnostics());
  }

  @Test
  void givenAMismatchedConstructorIdentifier_whenRecovered_thenTheEnclosingTypeCannotSupplyItsWrittenName() {
    // Arrange
    var source = "class T { Other() {} void healthy() {} }";

    // Act
    var result = produce(source, AstProfile.JAVA_SOURCE_MODULE_SERVICES);
    var read = AstCodec.decode(AstCodec.encode(result), result.identity());

    // Assert
    assertEquals(AstCompletion.INCOMPLETE, read.completion());
    assertEquals(result.diagnostics(), read.diagnostics());
    assertTrue(read.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("compiler.err.invalid.meth.decl.ret.type.req")));
    var inventory = read.coverage().validationEvidence().writtenInventory();
    var malformed = inventory.contexts().stream().filter(context -> context.origins().stream().anyMatch(range -> range.startOffset() == source.indexOf("Other")))
        .flatMap(context -> context.declarationName().stream()).findFirst().orElseThrow();
    assertTrue(malformed.spelling().isEmpty());
    assertTrue(malformed.origin().isEmpty());
    var retained = read.aggregate().nodes().stream().filter(node -> node.origin().stream().anyMatch(range -> range.startOffset() == source.indexOf("Other")))
        .flatMap(node -> node.declarationName().stream()).toList();
    assertEquals(List.of(malformed), retained);
    var healthy = source.indexOf("healthy");
    assertName(read, healthy, healthy + "healthy".length(), "healthy", SyntaxRole.EXECUTABLE_NAME, SyntaxKind.METHOD_DECLARATION);
  }

  @Test
  void givenOnlyAnExecutableNameLeafIsLost_whenReconciling_thenTheEncounterSuppliesAnUnlocatedSpelling() {
    // Arrange
    var complete = produce("class T { void run(T sibling) { missing(); } }", AstProfile.JAVA_SOURCE_MODULE_SERVICES);
    var method = complete.aggregate().nodes().stream().filter(node -> node.declarationSpelling().equals(Optional.of("run"))).findFirst().orElseThrow();

    // Act
    var partial = DeclarationNameFixture.missingProjection(complete, method, SpellingEvidence.PARSED_SLOT).result().orElseThrow();
    var read = AstCodec.decode(AstCodec.encode(partial), partial.identity());

    // Assert
    assertEquals(complete.coverage().validationEvidence().writtenInventory(), read.coverage().validationEvidence().writtenInventory());
    assertEquals(partial.diagnostics(), read.diagnostics());
    assertTrue(read.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().startsWith("compiler.err.")));
    assertEquals(AstCompletion.INCOMPLETE, read.completion());
    var name = read.aggregate().node(method.nodeId()).orElseThrow().declarationName().orElseThrow();
    assertEquals(Optional.of("run"), name.spelling());
    assertTrue(name.origin().isEmpty());
    assertName(read, 21, 28, "sibling", SyntaxRole.PARAMETER_NAME, SyntaxKind.PARAMETER_DECLARATION);
  }

  @Test
  void givenMalformedTopLevelInputWithoutAHeader_whenProducingTheBoundedProfile_thenRefusalKeepsTheCompilerDiagnostic() {
    // Arrange
    var source = SourceFile.fromContent(capturedPath(Path.of("T.java")), "}");
    var input = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(source));
    var request = new AstProductionRequest(input, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), AstProfile.JAVA_SOURCE_BOUNDED);

    // Act
    try (var graph = AquilaGraph.open(ObservabilityConfiguration.disabled())) {
      var outcome = graph.produceAst(request);

      // Assert
      assertEquals(AstCompletion.UNAVAILABLE, outcome.completion());
      assertTrue(outcome.result().isEmpty());
      assertTrue(outcome.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().startsWith("compiler.err.")
          && diagnostic.origins().stream().anyMatch(range -> range.sourceFileKey().equals(source.sourceFileKey()))));
    }
  }

  private AstResult produce(String text, AstProfile profile) {
    var source = SourceFile.fromContent(capturedPath(Path.of("T.java")), text);
    var input = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(source));
    try (var graph = AquilaGraph.open(ObservabilityConfiguration.disabled())) {
      return graph.produceAst(new AstProductionRequest(input, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), profile)).result().orElseThrow();
    }
  }

  private static void assertName(AstResult result, int start, int end, String spelling, SyntaxRole role, SyntaxKind kind) {
    var graph = result.aggregate();
    var span = new SourceSpan(result.snapshot().sourceFiles().getFirst().sourceFileKey(), start, end);
    var edges = graph.rangeTuples().stream().filter(tuple -> tuple.range().equals(span))
        .flatMap(tuple -> graph.structuralEdges().stream().filter(edge -> edge.childKey().equals(tuple.nodeKey()) && edge.role() == role)).toList();
    assertEquals(1, edges.size(), span.toString());
    var edge = edges.getFirst();
    assertEquals(0, edge.position());
    var leaf = graph.node(edge.childKey()).orElseThrow();
    var owner = graph.node(edge.parentKey()).orElseThrow();
    assertEquals(kind, owner.syntaxKind());
    assertSame(leaf, owner.requiredChild(role));
    var slot = owner.declarationName().orElseThrow();
    assertEquals(SyntaxNodeKey.from(span.sourceFileKey(), owner.structuralPath().child(role, 0), JavaSourceKind.IDENTIFIER).value(), leaf.nodeId());
    assertEquals(role, slot.role());
    assertEquals(Optional.of(span), slot.origin());
    assertEquals(Optional.of(spelling), slot.spelling());
    assertEquals(spelling, leaf.value(SyntaxValue.DeclarationName.class).spelling());
  }
}

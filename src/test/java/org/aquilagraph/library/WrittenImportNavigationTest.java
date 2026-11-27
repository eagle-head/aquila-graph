package org.aquilagraph.library;

import org.aquilagraph.source.api.SourceContext.Partition;
import org.aquilagraph.source.api.SourceOwnerPath.Role;
import org.aquilagraph.source.api.SourceQualificationReason.EvidenceRole;
import org.aquilagraph.source.api.SourceQualificationReason.Node;
import org.aquilagraph.source.api.SyntaxType.NotApplicable;
import org.aquilagraph.source.api.SyntaxValue.ImportDeclaration;
import org.aquilagraph.source.api.SyntaxValue.ImportIdentifier;
import org.aquilagraph.source.api.SyntaxValue.Invocation;

import static org.aquilagraph.testsupport.TestLocations.capturedAbsolute;
import static org.aquilagraph.testsupport.TestLocations.capturedPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.aquilagraph.application.AnalysisCapabilities;
import org.aquilagraph.application.AstPublicationRequest;
import org.aquilagraph.application.CommitKnowledge;
import org.aquilagraph.application.PublicationIntent;
import org.aquilagraph.application.PublicationStatus;
import org.aquilagraph.application.port.RepositoryException;
import org.aquilagraph.frontend.internal.JavaCoverageTestSupport;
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
import org.aquilagraph.source.admission.AstProductionAdmission;
import org.aquilagraph.source.api.AstCompletion;
import org.aquilagraph.source.api.AstOutcome;
import org.aquilagraph.source.api.AstProductionRequest;
import org.aquilagraph.source.api.AstProfile;
import org.aquilagraph.source.api.AstResult;
import org.aquilagraph.source.api.JavaTypeDeclarationIdentity;
import org.aquilagraph.source.api.SourceOwnerPath;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.internal.SourceValueCapture;
import org.aquilagraph.source.retention.AstCodec;
import org.aquilagraph.testsupport.CopiedSourceTree;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WrittenImportNavigationTest {
  private static final List<AstProfile> PROFILES = List.of(AstProfile.JAVA_SOURCE_BOUNDED, AstProfile.JAVA_SOURCE_EXPANDED,
      AstProfile.JAVA_SOURCE_INITIALIZATION, AstProfile.JAVA_SOURCE_NESTED, AstProfile.JAVA_SOURCE_ENUM_INITIALIZATION,
      AstProfile.JAVA_SOURCE_DECLARATIONS, AstProfile.JAVA_SOURCE_UNITS, AstProfile.JAVA_SOURCE_FIDELITY, AstProfile.JAVA_SOURCE_MODULE_SERVICES);
  @TempDir Path directory;

  @Test
  void givenQualifiedImports_whenReadingEveryProfileAfterCompilerClosure_thenEachPrefixHasItsOwnRangeAndParsedOrigin() {
    // Arrange
    var escaped = "ut" + "\\u0069" + "l";
    var prefix = "java /* separator */ .\n " + escaped;
    var target = prefix + ".Map";
    for (var recovery : List.of("", " int broken = ;")) {
      var text = "package p; import " + target + ".*; import static java.lang.Math.PI; import module java.base; import p.*; class T {" + recovery + "}";
      for (var profile : PROFILES) {
        // Act
        var fresh = produce(text, profile);
        // Assert
        for (var result : List.of(fresh, decode(fresh))) {
          assertEquals(recovery.isEmpty() ? AstCompletion.COMPLETE : AstCompletion.INCOMPLETE, result.completion(), result.qualification()::toString);
          var imports = result.aggregate().roots().getFirst().children(SyntaxRole.IMPORT_DECLARATION);
          assertEquals(List.of("java.util.Map", "java.lang.Math.PI", "java.base", "p"),
              imports.stream().map(node -> node.qualifiedImportName().orElseThrow()).toList());
          var singleton = assertChild(result, imports.getLast(), SyntaxRole.IMPORT_TARGET, text.indexOf("import p.*") + "import ".length(), "p");
          assertTrue(singleton.children().isEmpty());
          var declaration = imports.getFirst();
          assertEquals(new ImportDeclaration(false, false, true), declaration.value());
          var name = assertChild(result, declaration, SyntaxRole.IMPORT_TARGET, text.indexOf(target), target);
          var qualifier = assertChild(result, name, SyntaxRole.IMPORT_PREFIX, text.indexOf(prefix), prefix);
          assertEquals("java.util", qualifier.qualifiedImportName().orElseThrow());
          var first = assertChild(result, qualifier, SyntaxRole.IMPORT_PREFIX, text.indexOf("java"), "java");
          assertTrue(first.optionalChild(SyntaxRole.IMPORT_PREFIX).isEmpty());
          assertEquals("util", assertChild(result, qualifier, SyntaxRole.IMPORT_COMPONENT, text.indexOf(escaped), escaped)
              .value(ImportIdentifier.class).spelling());
          assertChild(result, name, SyntaxRole.IMPORT_COMPONENT, text.indexOf("Map"), "Map");
          var path = SourceOwnerPath.root().child(Role.IMPORT, 0).child(Role.IMPORT_NAME, 0)
              .child(Role.TYPE_QUALIFIER, 0).child(Role.TYPE_QUALIFIER, 0);
          var original = result.coverage().validationEvidence().writtenInventory().contexts().stream()
              .filter(context -> context.address().partition() == Partition.TREE && context.address().ownerPath().equals(path))
              .findFirst().orElseThrow();
          assertEquals(List.of(qualifier.origin().orElseThrow()), original.origins());
          assertEquals(Optional.of("util"), original.importComponent());
          assertEquals(path, result.aggregate().writtenSourceAssociation(qualifier.nodeId()).orElseThrow().ownerPath());
        }
      }
    }
  }

  @Test
  void givenAnImportWithoutAnAdmissibleName_whenReadingEachProfile_thenTheCompilerDiagnosticAndHealthySiblingRemain() {
    // Arrange
    var text = "import ; import java.util.List; class T {}";
    for (var profile : PROFILES) {
      // Act
      var fresh = produce(text, profile);
      // Assert
      for (var result : List.of(fresh, decode(fresh))) {
        assertEquals(AstCompletion.INCOMPLETE, result.completion());
        assertEquals(fresh.diagnostics(), result.diagnostics());
        assertTrue(result.diagnostics().stream().anyMatch(message -> message.code().startsWith("compiler.err.")));
        var imports = result.aggregate().roots().getFirst().children(SyntaxRole.IMPORT_DECLARATION);
        assertEquals(List.of("java.util.List"), imports.stream().map(node -> node.qualifiedImportName().orElseThrow()).toList());
        var parsed = result.aggregate().writtenSourceAssociation(imports.getFirst().nodeId()).orElseThrow();
        assertEquals(SourceOwnerPath.root().child(Role.IMPORT, 1), parsed.ownerPath());
      }
    }
  }

  @Test
  void givenAnIllegalIdentifierInARetainedImport_whenReadingEachProfile_thenTheOwnerAndProvenComponentsSurvive() {
    // Arrange
    for (var malformed : List.of("java.util._", "_.util.List", "java._.List")) {
      var text = "import " + malformed + "; import java.util.List; class T {}";
      for (var profile : PROFILES) {
        // Act
        var original = produce(text, profile);
        for (var result : List.of(original, decode(original))) {
          // Assert
          assertEquals(AstCompletion.INCOMPLETE, result.completion());
          assertEquals(original.diagnostics(), result.diagnostics());
          assertTrue(result.diagnostics().stream().anyMatch(message -> message.code().contains("underscore")));
          var imports = result.aggregate().roots().getFirst().children(SyntaxRole.IMPORT_DECLARATION);
          assertEquals(2, imports.size());
          var broken = imports.getFirst();
          var target = broken.requiredChild(SyntaxRole.IMPORT_TARGET);
          assertTrue(broken.qualifiedImportName().isEmpty());
          assertEquals(List.of(malformed.split("\\.")).stream().filter(part -> !"_".equals(part)).toList(),
              target.descendantsAndSelf().stream()
                  .filter(node -> node.value() instanceof ImportIdentifier)
                  .sorted(Comparator.comparingLong(node -> node.origin().orElseThrow().startOffset()))
                  .map(node -> node.value(ImportIdentifier.class).spelling()).toList());
          assertEquals(Optional.of("java.util.List"), imports.getLast().qualifiedImportName());
          assertTrue(result.qualification().reasons().stream().anyMatch(reason -> reason.role() == EvidenceRole.SOURCE_FORM
              && reason.subject().equals(new Node(broken.nodeId(), broken.sourceFileKey()))));
        }
      }
    }
  }

  @Test
  void givenDamagedRawImportComponents_whenReadingOrSaving_thenOtherSlotsAndTheNeighborSurvive() {
    // Arrange
    record Damaged(String target, String healthy, List<String> verified) {}
    var escape = "\\" + "u00";
    var cases = List.of(new Damaged("java./* *" + escape + "/ util. /* second */ Map", "java.util.List", List.of("java", "Map")),
        new Damaged("java./* *" + escape + "/ util. /* second */ Map.*", "java.util.List", List.of("java", "Map")),
        new Damaged("java." + escape + "util.Map", "java.util.List", List.of("java", "Map")),
        new Damaged("java.util." + escape + "x0List", "java.util.Map", List.of("java", "util")),
        new Damaged("java" + escape + ".util.Map", "java.util.List", List.of("util", "Map")),
        new Damaged("java.util" + escape + ".Map", "java.util.List", List.of("java", "Map")),
        new Damaged("java.util.Map" + escape, "java.util.List", List.of("java", "util")),
        new Damaged(escape + "java.util.Map", "java.util.List", List.of("util", "Map")));
    var acquisitions = new AtomicInteger();
    var retention = AnalysisCapabilities.astRetention(context -> {
      acquisitions.incrementAndGet();
      throw new AssertionError("An incomplete import must not acquire a repository");
    });
    for (var damaged : cases) {
      var text = "import " + damaged.target() + "; import " + damaged.healthy() + "; class T {}";
      for (var profile : PROFILES) {
        // Act
        var original = produce(text, profile);
        for (var result : List.of(original, decode(original))) {
          var publication = retention.retainAst(new AstPublicationRequest(AstOutcome.available(result), PublicationIntent.SAVE_COMPLETE_AST));
          // Assert
          var imports = result.aggregate().roots().getFirst().children(SyntaxRole.IMPORT_DECLARATION);
          assertEquals(2, imports.size(), () -> damaged.target() + " " + result.diagnostics());
          var affected = imports.getFirst();
          assertEquals(AstCompletion.INCOMPLETE, result.completion());
          assertEquals(original.diagnostics(), result.diagnostics());
          assertTrue(result.diagnostics().stream().anyMatch(message -> message.code().equals("compiler.err.illegal.unicode.esc")));
          assertEquals(original.coverage().validationEvidence().writtenInventory(), result.coverage().validationEvidence().writtenInventory());
          assertEquals(Optional.of(damaged.healthy()), imports.getLast().qualifiedImportName());
          assertTrue(affected.qualifiedImportName().isEmpty());
          var verified = affected.descendantsAndSelf().stream().filter(node -> node.value() instanceof ImportIdentifier)
              .sorted(Comparator.comparingLong(node -> node.origin().orElseThrow().startOffset())).toList();
          assertEquals(damaged.verified(), verified.stream().map(node -> node.value(ImportIdentifier.class).spelling()).toList());
          assertTrue(result.qualification().reasons().stream().anyMatch(reason -> reason.role() == EvidenceRole.SOURCE_FORM
              && reason.subject().equals(new Node(affected.nodeId(), affected.sourceFileKey()))));
          assertEquals(PublicationStatus.NOT_ELIGIBLE, publication.status());
          assertEquals(CommitKnowledge.NOT_STARTED, publication.knowledge());
          assertEquals(0, acquisitions.get());
        }
      }
    }
  }

  @Test
  void givenDamagedTriviaBeforeAnIntactImport_whenReadingEachProfile_thenItsNamesRetainTheirRawBounds() {
    // Arrange
    var escape = "\\" + "u00";
    for (var first : List.of("import java.util.Map; /* x *" + escape + "/\n",
        "/* x *" + escape + "/\nimport java.util.Map;\n")) {
      var source = first + "import java.util.List; class Example {}";
      for (var profile : PROFILES) {
        // Act
        var fresh = produce(source, profile);
        for (var result : List.of(fresh, decode(fresh))) {
          // Assert
          assertEquals(AstCompletion.INCOMPLETE, result.completion());
          assertTrue(result.diagnostics().stream().anyMatch(message -> message.code().equals("compiler.err.illegal.unicode.esc")));
          var imports = result.aggregate().roots().getFirst().children(SyntaxRole.IMPORT_DECLARATION);
          assertEquals(List.of("java.util.Map", "java.util.List"), imports.stream().map(node -> node.qualifiedImportName().orElseThrow()).toList());
          var start = source.lastIndexOf("java.util.List");
          var target = assertChild(result, imports.getLast(), SyntaxRole.IMPORT_TARGET, start, "java.util.List");
          var prefix = assertChild(result, target, SyntaxRole.IMPORT_PREFIX, start, "java.util");
          assertChild(result, prefix, SyntaxRole.IMPORT_PREFIX, start, "java");
          assertChild(result, prefix, SyntaxRole.IMPORT_COMPONENT, start + 5, "util");
          assertChild(result, target, SyntaxRole.IMPORT_COMPONENT, start + 10, "List");
          assertEquals(Optional.of("java.util"), prefix.qualifiedImportName());
        }
      }
    }
  }

  @Test
  void givenAStaticImportUsedInABody_whenDerivingTheDecodedGraph_thenOnlyTheCallAndItsArgumentsAreEvaluated() {
    // Arrange
    var text = "import static java.lang.Math.max; class T { int read(){return max(3, 5);} }";
    var original = produce(text, AstProfile.JAVA_SOURCE_MODULE_SERVICES);
    var method = original.program().methods().stream().filter(candidate -> candidate.name().equals("read")).findFirst().orElseThrow();
    for (var result : List.of(original, decode(original))) {
      // Act
      var outcome = CfgDerivers.standard().derive(result, new CfgRequest(result.identity(), List.of(method.methodKey()), CfgProfile.JAVA_BOUNDED));
      var derived = outcome.methods().getFirst();
      // Assert
      assertEquals(AstCompletion.COMPLETE, result.completion());
      assertEquals(MethodCfgState.AVAILABLE, derived.state());
      var operations = derived.graph().orElseThrow().operationNodes();
      var calls = operations.stream().filter(operation -> operation.kind() == OperationKind.INVOKE).toList();
      assertEquals(1, calls.size());
      assertEquals(2, calls.getFirst().operands().size());
      assertEquals("max", calls.getFirst().detail());
      var bodyCall = result.aggregate().nodes().stream().filter(node -> node.value() instanceof Invocation
          && node.invocationName().knownSpelling().equals(Optional.of("max"))).findFirst().orElseThrow();
      var expectedOwner = new JavaTypeDeclarationIdentity(Optional.of("java.base"), "java.lang.Math").declarationKey();
      assertEquals(Optional.of(expectedOwner + "#max(int,int)"), bodyCall.requiredReference().symbolKey());
    }
  }

  @Test
  void givenAnImportPrefixWithoutACompilerEndpoint_whenReadingItsChild_thenLexicalCorroborationSurvivesIndependently() {
    // Arrange
    var original = produce("import java.util.List; class T {}", AstProfile.JAVA_SOURCE_MODULE_SERVICES);
    var name = original.aggregate().roots().getFirst().requiredChild(SyntaxRole.IMPORT_DECLARATION).requiredChild(SyntaxRole.IMPORT_TARGET);
    var prefix = name.requiredChild(SyntaxRole.IMPORT_PREFIX);
    var path = original.aggregate().writtenSourceAssociation(prefix.nodeId()).orElseThrow().ownerPath();
    // Act
    var lackingOrigin = JavaCoverageTestSupport.withMissingMemberSelectorEndpoint(original, prefix.origin().orElseThrow(), true);
    // Assert
    for (var result : List.of(lackingOrigin, decode(lackingOrigin))) {
      var evidence = result.coverage().validationEvidence().writtenInventory().contexts().stream()
          .filter(context -> context.address().partition() == Partition.TREE && path.equals(context.address().ownerPath()))
          .findFirst().orElseThrow();
      assertTrue(evidence.origins().isEmpty());
      assertEquals(Optional.of("util"), evidence.importComponent());
      var admitted = result.aggregate().node(prefix.nodeId()).orElseThrow();
      assertEquals(prefix.origin(), admitted.origin());
      assertEquals(Optional.of("java.util"), admitted.qualifiedImportName());
    }
  }

  @Test
  void givenAnIntactImportSubtreeInsideADamagedDeclaration_whenAnEndpointIsUnavailable_thenItsWrittenChildrenSurvive() {
    // Arrange
    var escape = "\\" + "u00";
    record Example(String target, String neighbor, Optional<String> name) {}
    var sources = List.of(new Example("java.util.Map./* *" + escape + "/ *", "java.util.List", Optional.of("java.util.Map")),
        new Example("java.util." + escape + "x0List", "java.util.Map", Optional.empty()));
    for (var example : sources) {
      var text = "import " + example.target() + "; import " + example.neighbor() + "; class T {}";
      for (var profile : PROFILES) {
        var baseline = produce(text, profile);
        var owner = baseline.aggregate().roots().getFirst().children(SyntaxRole.IMPORT_DECLARATION).getFirst();
        var name = owner.requiredChild(SyntaxRole.IMPORT_TARGET);
        var prefix = name.requiredChild(SyntaxRole.IMPORT_PREFIX);
        var first = prefix.requiredChild(SyntaxRole.IMPORT_PREFIX);
        for (var hidden : List.of(first, prefix, name)) {
          var path = baseline.aggregate().writtenSourceAssociation(hidden.nodeId()).orElseThrow().ownerPath();
          // Act
          var interval = hidden.origin().orElseThrow();
          var fresh = hidden == first ? JavaCoverageTestSupport.withMissingIdentifierEndpoint(baseline, interval, true)
              : JavaCoverageTestSupport.withMissingMemberSelectorEndpoint(baseline, interval, true);
          for (var result : List.of(fresh, decode(fresh))) {
            // Assert
            assertEquals(AstCompletion.INCOMPLETE, result.completion());
            assertEquals(fresh.diagnostics(), result.diagnostics());
            assertTrue(result.diagnostics().stream().anyMatch(message -> message.code().equals("compiler.err.illegal.unicode.esc")));
            var original = result.coverage().validationEvidence().writtenInventory().contexts().stream()
                .filter(context -> context.address().partition() == Partition.TREE && path.equals(context.address().ownerPath()))
                .findFirst().orElseThrow();
            assertTrue(original.origins().isEmpty());
            var expected = baseline.coverage().validationEvidence().writtenInventory().contexts().stream()
                .filter(context -> context.address().equals(original.address())).findFirst().orElseThrow();
            assertEquals(expected.importComponent(), original.importComponent());
            var imports = result.aggregate().roots().getFirst().children(SyntaxRole.IMPORT_DECLARATION);
            assertEquals(Optional.of(example.neighbor()), imports.getLast().qualifiedImportName());
            assertEquals(example.name(), imports.getFirst().qualifiedImportName());
            var target = imports.getFirst().requiredChild(SyntaxRole.IMPORT_TARGET);
            var qualifier = assertChild(result, target, SyntaxRole.IMPORT_PREFIX, text.indexOf("java"), "java.util");
            assertEquals(Optional.of("java.util"), qualifier.qualifiedImportName());
            assertEquals("java", assertChild(result, qualifier, SyntaxRole.IMPORT_PREFIX, text.indexOf("java"), "java").value(ImportIdentifier.class).spelling());
            assertEquals("util", assertChild(result, qualifier, SyntaxRole.IMPORT_COMPONENT, text.indexOf("util"), "util").value(ImportIdentifier.class).spelling());
            if (example.name().isPresent()) {
              assertEquals("Map", assertChild(result, target, SyntaxRole.IMPORT_COMPONENT, text.indexOf("Map"), "Map").value(ImportIdentifier.class).spelling());
            } else {
              assertTrue(target.optionalChild(SyntaxRole.IMPORT_COMPONENT).isEmpty());
            }
          }
        }
      }
    }
  }

  @Test
  void givenMissingProjectedPrefix_whenRetainingTheResult_thenParsedOriginsDoNotSupplyTheChildOrPermitPublication() {
    // Arrange
    var source = "import java.util.List; class T {}";
    var acquisitions = new AtomicInteger();
    var failure = new RepositoryException("Cannot acquire repository", new IllegalStateException("Controlled acquisition"));
    var retention = AnalysisCapabilities.astRetention(context -> {
      acquisitions.incrementAndGet();
      throw failure;
    });
    for (var profile : PROFILES) {
      var complete = produce(source, profile);
      var owner = complete.aggregate().roots().getFirst().requiredChild(SyntaxRole.IMPORT_DECLARATION);
      var target = owner.requiredChild(SyntaxRole.IMPORT_TARGET);
      var missing = SyntaxNode.source(target.sourceFileKey(), target.structuralPath(), target.sourceKind(), target.syntaxKind(), target.type(),
          target.value(), target.children().stream().filter(child -> child.role() != SyntaxRole.IMPORT_PREFIX).toList(), target.semanticReference(), target.origin().orElseThrow());
      var aggregate = CopiedSourceTree.replacing(complete, target, missing);
      var captured = JavaCoverageTestSupport.capture(SourceValueCapture.capture(complete), profile);
      var input = captured.withInventoryFacts(captured.inventory(), complete.program(), Optional.of(aggregate));
      // Act
      var partial = AstProductionAdmission.outcome(input, profile, complete.identity().semanticProductionRevision());
      var publication = retention.retainAst(new AstPublicationRequest(partial, PublicationIntent.SAVE_COMPLETE_AST));
      // Assert
      assertEquals(0, acquisitions.get());
      assertEquals(PublicationStatus.NOT_ELIGIBLE, publication.status());
      assertEquals(CommitKnowledge.NOT_STARTED, publication.knowledge());
      var produced = partial.result().orElseThrow();
      for (var result : List.of(produced, decode(produced))) {
        assertEquals(AstCompletion.INCOMPLETE, result.completion());
        assertEquals(complete.diagnostics(), result.diagnostics());
        var retained = result.aggregate().node(target.nodeId()).orElseThrow();
        assertTrue(retained.qualifiedImportName().isEmpty());
        assertTrue(retained.optionalChild(SyntaxRole.IMPORT_PREFIX).isEmpty());
        assertEquals("List", retained.requiredChild(SyntaxRole.IMPORT_COMPONENT).qualifiedImportName().orElseThrow());
        assertTrue(result.qualification().reasons().stream().anyMatch(reason -> reason.role() == EvidenceRole.SOURCE_FORM
            && reason.subject().equals(new Node(owner.nodeId(), owner.sourceFileKey()))));
      }
      var completePublication = retention.retainAst(new AstPublicationRequest(AstOutcome.available(complete), PublicationIntent.SAVE_COMPLETE_AST));
      assertEquals(1, acquisitions.getAndSet(0));
      assertEquals(PublicationStatus.FAILED, completePublication.status());
      assertSame(failure, completePublication.failure().orElseThrow().effectivePrimary());
    }
  }

  private AstResult produce(String text, AstProfile profile) {
    var file = SourceFile.fromContent(capturedPath(Path.of("T.java")), text);
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
    try (var aquila = AquilaGraph.open(ObservabilityConfiguration.disabled())) {
      return aquila.produceAst(new AstProductionRequest(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), profile))
          .result().orElseThrow();
    }
  }

  private static AstResult decode(AstResult result) {
    return AstCodec.decode(AstCodec.encode(result), result.identity());
  }

  private static SyntaxNode assertChild(AstResult result, SyntaxNode owner, SyntaxRole role, int start, String raw) {
    var span = new SourceSpan(owner.sourceFileKey(), start, start + raw.length());
    var keys = result.aggregate().rangeTuples().stream().filter(tuple -> tuple.range().equals(span)).map(tuple -> tuple.nodeKey()).toList();
    var matches = result.aggregate().structuralEdges().stream().filter(edge -> keys.contains(edge.childKey()) && edge.parentKey().equals(owner.nodeId())
        && edge.role() == role && edge.position() == 0).toList();
    assertEquals(1, matches.size());
    var child = result.aggregate().node(matches.getFirst().childKey()).orElseThrow();
    assertEquals(owner.requiredChild(role), child);
    assertEquals(owner.structuralPath().child(role, 0), child.structuralPath());
    assertEquals(NotApplicable.INSTANCE, child.type());
    assertTrue(child.semanticReference().isEmpty());
    return child;
  }
}

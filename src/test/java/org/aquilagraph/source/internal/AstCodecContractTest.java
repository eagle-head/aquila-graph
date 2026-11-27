package org.aquilagraph.source.internal;

import org.aquilagraph.source.api.SourceContext.Address;

import org.aquilagraph.source.api.SourceContext.Partition;
import org.aquilagraph.source.api.SyntaxValue.ImportDeclaration;
import org.aquilagraph.source.api.SyntaxValue.ImportIdentifier;

import org.aquilagraph.source.api.SelectedKeyword;
import org.aquilagraph.testsupport.MemberSelectorFixture;
import org.aquilagraph.source.api.MemberNameEvidence;
import org.aquilagraph.source.admission.AstProductionAdmission;
import org.aquilagraph.source.api.WrittenSourceAssociation;
import org.aquilagraph.source.api.AttributedCoverageExpectations;
import org.aquilagraph.source.api.SourceContext;
import org.aquilagraph.source.api.DeclarationNameEvidence;
import org.aquilagraph.source.api.SourceCoverageInventory;
import org.aquilagraph.source.api.SourceOwnerPath;
import org.aquilagraph.source.admission.AstValueAdmission;
import org.aquilagraph.source.admission.CopiedAstValues;
import org.aquilagraph.source.admission.CoverageAdmission;

import org.aquilagraph.source.retention.AstCodec;
import org.aquilagraph.source.internal.AstValueSchema.Fields;
import org.aquilagraph.source.retention.AstValueProjection;

import static org.aquilagraph.testsupport.TestLocations.capturedAbsolute;
import static org.aquilagraph.testsupport.InvocationNameFixture.withoutNameRange;
import static org.aquilagraph.testsupport.InvocationNameFixture.withSelectedInvocation;
import static org.aquilagraph.testsupport.TestLocations.capturedPath;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.aquilagraph.source.internal.RetainedSourceFixture.payloadWithAggregate;
import static org.aquilagraph.source.internal.RetainedWireFixture.expandedFrame;
import static org.aquilagraph.source.internal.RetainedWireFixture.expandedPayload;
import static org.aquilagraph.source.internal.RetainedWireFixture.expandedValue;
import static org.aquilagraph.source.internal.RetainedSourceFixture.exactEnvelope;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.aquilagraph.source.api.SyntaxNodeKey;
import org.aquilagraph.source.api.SyntaxValue.Unsupported;
import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.nio.file.Path;
import java.util.List;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.HashMap;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.IntStream;
import org.aquilagraph.frontend.internal.JavaFrontend;
import org.aquilagraph.frontend.internal.JavaCoverageTestSupport;
import org.aquilagraph.frontend.internal.JavaSourceLoader;
import org.aquilagraph.identity.api.CanonicalValueWriter;
import org.aquilagraph.identity.api.CanonicalValueReader;
import org.aquilagraph.identity.api.CompilerConfiguration;
import org.aquilagraph.identity.api.InputSnapshot;
import org.aquilagraph.identity.api.JavaRelease;
import org.aquilagraph.identity.api.SourceFile;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.identity.api.AstIdentity;
import org.aquilagraph.cfg.CfgDerivers;
import org.aquilagraph.cfg.api.CfgProfile;
import org.aquilagraph.cfg.api.CfgRequest;
import org.aquilagraph.cfg.api.MethodCfgState;
import org.aquilagraph.source.api.AstProfile;
import org.aquilagraph.source.api.LocalBindingEvidence;
import org.aquilagraph.source.api.AstCompletion;
import org.aquilagraph.source.api.AstOutcome;
import org.aquilagraph.testsupport.StatementBranchFixture;
import org.aquilagraph.source.api.CoveragePropertyValue;
import org.aquilagraph.source.api.CoverageFactReference;
import org.aquilagraph.source.api.CoverageFactValue;
import org.aquilagraph.source.api.CoverageSourceFact;
import org.aquilagraph.source.api.CoverageEvidenceValue;
import org.aquilagraph.source.api.EvidenceOrigin;
import org.aquilagraph.source.api.EvidenceValue;
import org.aquilagraph.source.api.InvocationEvidence;
import org.aquilagraph.source.api.FeatureContextOutcome;
import org.aquilagraph.source.api.LanguageFeatureCoverageResult;
import org.aquilagraph.source.api.AstContractException;
import org.aquilagraph.source.api.AstResult;
import org.aquilagraph.source.api.JavaMethod;
import org.aquilagraph.source.api.JavaAstAggregate;
import org.aquilagraph.source.api.JavaProgram;
import org.aquilagraph.source.api.JavaType;
import org.aquilagraph.source.api.MethodBodyOrigin;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.InvocationForm;
import org.aquilagraph.source.api.InvocationName;
import org.aquilagraph.source.api.InvocationSelection;
import org.aquilagraph.source.api.SyntaxChild;
import org.aquilagraph.source.api.JavaTypeCategory;
import org.aquilagraph.source.api.JavaTypeIdentity;
import org.aquilagraph.source.api.JavaTypeStructure;
import org.aquilagraph.source.api.JavaExecutableErasure;
import org.aquilagraph.source.admission.SyntaxAnalysisInput;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxStructuralPath;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxType;
import org.aquilagraph.source.api.SyntaxValue;
import org.aquilagraph.source.api.SyntaxSemanticEdge;
import org.aquilagraph.source.api.SyntaxSemanticRelation;
import org.aquilagraph.source.api.SyntaxSemanticTarget;
import org.aquilagraph.source.api.SyntaxSourceContribution;
import org.aquilagraph.source.api.SemanticReference;
import org.aquilagraph.source.api.ReferenceKind;
import org.aquilagraph.source.api.ResolutionStatus;
import org.aquilagraph.testsupport.DeclarationNameFixture;
import org.aquilagraph.testsupport.DeclarationNameFixture.SpellingEvidence;
import org.aquilagraph.testsupport.CopiedSourceTree;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;
import org.aquilagraph.source.api.JavaDeclarationModifier;
import org.aquilagraph.source.api.ModifierEncounter;
import org.aquilagraph.source.api.SyntaxValue.ModifierKeyword;
import org.aquilagraph.source.api.SyntaxType.NotApplicable;
import org.aquilagraph.source.api.ModifierHeader;
import org.aquilagraph.source.api.SyntaxValue.LocalDeclaration;
import org.aquilagraph.source.api.ModifierHeader.Slot;
import org.aquilagraph.source.api.SourceOwnerPath.Role;
import org.aquilagraph.source.api.SyntaxValue.ExecutableDeclaration;
import org.aquilagraph.source.api.SyntaxValue.ParameterDeclaration;
import org.aquilagraph.source.api.SyntaxValue.VariableDeclaration;

class AstCodecContractTest {
  @Test
  void givenAnUnlocatedSoleModifier_whenItsCompletionIsChanged_thenTheCopiedAndBinaryValuesCannotClaimComplete() throws IOException {
    // Arrange
    var result = referenceResult("private int a, b;");
    var field = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_DECLARATION).findFirst().orElseThrow();
    var original = field.value(VariableDeclaration.class);
    var layout = new ModifierHeader(false, original.modifierHeader().extent(), List.of(new Slot(false, Optional.of(JavaDeclarationModifier.PRIVATE))));
    var value = new VariableDeclaration(original.name(), original.ownerKey(), original.declarationKey(), original.kind(), layout,
        original.effectiveModifiers(), original.declaredType(), original.annotations(), original.type(), original.initializer(), original.argumentList(),
        original.arguments(), original.constantBody(), original.sharedDeclaratorKeys());
    var edges = field.children().stream().filter(child -> child.role() != SyntaxRole.MODIFIER_KEYWORD).toList();
    var missing = SyntaxNode.source(field.sourceFileKey(), field.structuralPath(), field.sourceKind(), field.syntaxKind(), field.type(), value, edges,
        field.semanticReference(), field.origin().orElseThrow());
    var aggregate = CopiedSourceTree.replacing(result, field, missing);
    var capture = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile());
    var input = capture.withInventoryFacts(capture.inventory(), result.program(), Optional.of(aggregate));
    var partial = AstProductionAdmission.outcome(input, result.profile(), result.identity().semanticProductionRevision()).result().orElseThrow();
    var bytes = replaceExactFrame(AstCodec.encode(partial), completionHeader(partial, AstCompletion.INCOMPLETE), completionHeader(partial, AstCompletion.COMPLETE));

    // Act
    var failure = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, partial.identity()));
    var restored = AstCodec.decode(AstCodec.encode(partial), partial.identity());
    var copied = AstResultAdmission.admit(SourceValueCapture.capture(partial), partial.profile(), partial.identity().semanticProductionRevision());

    // Assert
    assertEquals(AstCompletion.INCOMPLETE, partial.completion());
    assertEquals(partial.qualification(), copied.qualification());
    assertEquals(partial.qualification(), restored.qualification());
    assertEquals(partial.diagnostics(), restored.diagnostics());
    var header = restored.aggregate().node(field.nodeId()).orElseThrow();
    assertTrue(header.writtenModifiers().isEmpty());
    assertEquals(layout, header.value(VariableDeclaration.class).modifierHeader());
    assertTrue(header.children(SyntaxRole.MODIFIER_KEYWORD).isEmpty());
    assertEquals("Retained AST content or source qualification differs from its admitted identity", deepestCause(failure).getMessage());
  }

  @Test
  void givenALocatedHeader_whenItsExtentIsWidenedOrOmitted_thenIndependentCopyAndBinaryReadmissionRefuse() throws IOException, NoSuchAlgorithmException {
    // Arrange
    var result = referenceResult("private int a, b;");
    var field = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_DECLARATION).findFirst().orElseThrow();
    var original = field.value(VariableDeclaration.class);
    var header = original.modifierHeader();
    var extent = header.extent().orElseThrow();
    var wider = new SourceSpan(field.sourceFileKey(), extent.startOffset(), extent.endOffsetExclusive() + 1);
    for (var changedExtent : List.of(Optional.of(wider), Optional.<SourceSpan>empty())) {
      var changed = new ModifierHeader(false, changedExtent, header.slots());
      var variable = new VariableDeclaration(original.name(), original.ownerKey(), original.declarationKey(), original.kind(), changed,
          original.effectiveModifiers(), original.declaredType(), original.annotations(), original.type(), original.initializer(), original.argumentList(),
          original.arguments(), original.constantBody(), original.sharedDeclaratorKeys());
      var node = copyNode(field, field.type(), variable, field.children(), field.semanticReference());
      var values = withReplacedNodes(result, new IdentityHashMap<>(Map.of(field, node)), Set.of());
      var envelope = exactEnvelope(result, values);

      // Act and assert
      var copied = assertThrows(IllegalArgumentException.class, () -> new SyntaxAnalysisInput(result.snapshot(), result.environment(),
          result.program(), Optional.of(AstValueAdmission.admit(values)), result.diagnostics(), result.coverage()));
      var decoded = assertThrows(AstContractException.class, envelope::decode);
      assertEquals("The physical modifier range contradicts its original parsed header", deepestCause(copied).getMessage());
      assertEquals(deepestCause(copied).getMessage(), deepestCause(decoded).getMessage());
    }
  }

  @TestFactory
  Stream<DynamicTest> givenTwoSharedHeaders_whenAnOriginalModifierEncounterChanges_thenCopyAndDecodeRejectTheIndependentContradiction() throws IOException {
    // Arrange
    var result = referenceResult("private static int a, b; private int c; int d;");
    var inventory = result.coverage().validationEvidence().writtenInventory();
    var physical = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_DECLARATION).toList();
    var header = physical.getFirst();
    var path = result.aggregate().writtenSourceAssociation(header.nodeId()).orElseThrow().ownerPath().child(Role.MODIFIERS, 0);
    var parsed = inventory.contexts().stream().filter(context -> context.address().partition() == Partition.TREE && context.address().ownerPath().equals(path)).findFirst().orElseThrow();
    var first = parsed.modifierEncounters().getFirst();
    var last = parsed.modifierEncounters().getLast();
    var range = first.origin().orElseThrow();
    var displaced = physical.get(2).children(SyntaxRole.MODIFIER_KEYWORD).getFirst().origin();
    var captured = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile());
    record Change(String description, List<ModifierEncounter> encounters) {}
    return Stream.of(new Change("omitted first slot", List.of(last)),
        new Change("reversed grammatical ordinals", List.of(last, first)), new Change("duplicated physical slot", List.of(first, first)),
        new Change("other declaration with the same keyword", List.of(new ModifierEncounter(first.keyword(), displaced), last)),
        new Change("forged endpoint", List.of(new ModifierEncounter(first.keyword(), Optional.of(new SourceSpan(range.sourceFileKey(), range.startOffset(), range.endOffsetExclusive() - 1))), last)),
        new Change("foreign source", List.of(new ModifierEncounter(first.keyword(), Optional.of(new SourceSpan("other", range.startOffset(), range.endOffsetExclusive()))), last)),
        new Change("unjustified spelling", List.of(new ModifierEncounter(Optional.empty(), Optional.empty()), last)))
        .map(change -> DynamicTest.dynamicTest(change.description(), () -> {
          var changed = new SourceContext(parsed.address(), parsed.feature(), parsed.origins(), parsed.writtenValue(), parsed.requiresAttribution(),
              parsed.declarationName(), parsed.memberName(), change.encounters());
          var supplied = replacingContext(inventory, parsed, changed);
          var bytes = replaceBothInventoryContexts(expandedPayload(result), parsed, changed);
          // Act
          var copying = assertThrows(IllegalArgumentException.class, () -> captured.withInventoryFacts(supplied, result.program(), Optional.of(result.aggregate())));
          var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, result.identity()));
          // Assert
          var reason = deepestCause(copying).getMessage();
          assertTrue(reason.contains("modifier") || reason.contains("Modifier"), reason);
          assertEquals(reason, deepestCause(decoding).getMessage());
        }));
  }

  @TestFactory
  Stream<DynamicTest> givenRecoveredSharedAndUnprojectedModifiers_whenTheirOriginalOriginsMove_thenCopyAndDecodeReject() {
    record Case(String label, String members, String missing, SyntaxKind kind, boolean shared) {}
    return Stream.of(new Case("shared field", "pri\\u00vate static int a,b; private int c;", "private", SyntaxKind.FIELD_DECLARATION, true),
        new Case("shared local", "void run(){ fi\\u00nal int a=1,b=2; final int c=3; }", "final", SyntaxKind.LOCAL_DECLARATION, true),
        new Case("unprojected field", "private NoSuchType f; private int ok;", "private", SyntaxKind.FIELD_DECLARATION, false)).map(example -> DynamicTest.dynamicTest(example.label(), () -> {
          // Arrange
          var result = referenceResult(example.members());
          var inventory = result.coverage().validationEvidence().writtenInventory();
          var contexts = inventory.contexts().stream().filter(context -> !context.modifierEncounters().isEmpty()).toList();
          assertEquals(example.shared() ? 3 : 2, contexts.size());
          var original = contexts.get(example.shared() ? 1 : 0);
          var nodes = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == example.kind()).toList();
          var captured = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile());
          var source = result.snapshot().sourceFiles().getFirst();
          var first = original.modifierEncounters().getFirst();
          assertEquals(example.missing(), first.keyword().orElseThrow().spelling());
          if (!example.shared()) {
            assertTrue(nodes.stream().noneMatch(node -> result.aggregate().writtenSourceAssociation(node.nodeId()).orElseThrow().ownerPath()
                .child(Role.MODIFIERS, 0).equals(original.address().ownerPath())));
          } else {
            assertEquals(contexts.getFirst().modifierEncounters(), original.modifierEncounters());
            assertTrue(first.origin().isEmpty());
          }
          var displaced = contexts.getLast().modifierEncounters().getFirst().origin().orElseThrow();
          var changes = new ArrayList<>(List.of(displaced, new SourceSpan("outside-the-snapshot", 500, 510),
              new SourceSpan(source.sourceFileKey(), source.content().length() + 1L, source.content().length() + 5L)));
          if (original.modifierEncounters().size() > 1) {
            changes.add(original.modifierEncounters().getLast().origin().orElseThrow());
          }
          for (var origin : changes) {
            var encounters = new ArrayList<>(original.modifierEncounters());
            encounters.set(0, new ModifierEncounter(first.keyword(), Optional.of(origin)));
            var changed = new SourceContext(original.address(), original.feature(), original.origins(), original.writtenValue(),
                original.requiresAttribution(), original.declarationName(), original.memberName(), encounters);
            var supplied = replacingContext(inventory, original, changed);
            var bytes = replaceBothInventoryContexts(expandedPayload(result), original, changed);
            // Act
            var copy = assertThrows(IllegalArgumentException.class, () -> captured.withInventoryFacts(supplied, result.program(), Optional.of(result.aggregate())));
            var decode = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, result.identity()));
            // Assert
            assertEquals("Modifier inventory contradicts the original physical header", deepestCause(copy).getMessage());
            assertEquals(deepestCause(copy).getMessage(), deepestCause(decode).getMessage());
          }
        }));
  }

  @TestFactory
  Stream<DynamicTest> givenAnOriginlessModifierTree_whenAnUnlocatedKeywordIsInvented_thenOriginalEvidenceRefusesIt() {
    record Case(String label, String members, List<ModifierEncounter> encounters) {}
    var invented = new ModifierEncounter(Optional.of(JavaDeclarationModifier.PRIVATE), Optional.empty());
    var unknown = new ModifierEncounter(Optional.empty(), Optional.empty());
    return Stream.of(new Case("unprojected field", "NoSuchType f;", List.of(invented)),
        new Case("implicit record field flags", "record R(int i) {}", List.of(unknown, unknown)),
        new Case("implicit enum constant flags", "enum E { C }", List.of(unknown, unknown, unknown))).map(example -> DynamicTest.dynamicTest(example.label(), () -> {
          // Arrange
          var result = referenceResult(example.members());
          var evidence = result.coverage().validationEvidence();
          var inventory = evidence.writtenInventory();
          var original = inventory.contexts().stream().filter(context -> context.address().partition() == Partition.TREE
              && context.feature().filter(kind -> "MODIFIERS".equals(kind.identifier())).isPresent()).toList().getLast();
          assertTrue(original.origins().isEmpty());
          assertTrue(original.modifierEncounters().isEmpty());
          var changed = new SourceContext(original.address(), original.feature(), original.origins(), original.writtenValue(),
              original.requiresAttribution(), original.declarationName(), original.memberName(), example.encounters());
          var supplied = replacingContext(inventory, original, changed);
          var payload = replaceBothInventoryContexts(expandedPayload(result), original, changed);

          // Act
          var copy = assertThrows(IllegalArgumentException.class, () -> CoverageAdmission.fromEvidence(result.coverage().coverage(), supplied,
              new AttributedCoverageExpectations(supplied, evidence.attributedExpectations().projections()), evidence.outcomes(), evidence.unmatchedFacts(), evidence.diagnosticEmissions()));
          var decode = assertThrows(AstContractException.class, () -> AstCodec.decode(payload, result.identity()));

          // Assert
          assertEquals("Modifier inventory contradicts the original physical header", deepestCause(copy).getMessage());
          assertEquals(deepestCause(copy).getMessage(), deepestCause(decode).getMessage());
        }));
  }

  @Test
  void givenAnEmptyHeaderAndASharedSibling_whenTheirIndependentEncountersChange_thenBothCopyAndReadmissionReject() throws IOException {
    // Arrange
    var result = referenceResult("private static int a, b; int plain;");
    var inventory = result.coverage().validationEvidence().writtenInventory();
    var fields = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_DECLARATION).toList();
    var contexts = fields.stream().map(field -> {
      var path = result.aggregate().writtenSourceAssociation(field.nodeId()).orElseThrow().ownerPath().child(Role.MODIFIERS, 0);
      return inventory.contexts().stream().filter(context -> context.address().partition() == Partition.TREE && context.address().ownerPath().equals(path))
          .findFirst().orElseThrow();
    }).toList();
    var captured = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile());
    for (var target : List.of(contexts.get(1), contexts.getLast())) {
      var words = target.equals(contexts.getLast()) ? List.of(contexts.getFirst().modifierEncounters().getFirst()) : List.<ModifierEncounter>of();
      var changed = new SourceContext(target.address(), target.feature(), target.origins(), target.writtenValue(), target.requiresAttribution(),
          target.declarationName(), target.memberName(), words);
      var supplied = replacingContext(inventory, target, changed);
      var bytes = replaceBothInventoryContexts(expandedPayload(result), target, changed);
      // Act
      var copy = assertThrows(IllegalArgumentException.class, () -> captured.withInventoryFacts(supplied, result.program(), Optional.of(result.aggregate())));
      var decode = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, result.identity()));
      // Assert
      assertEquals("Modifier inventory contradicts the original physical header", deepestCause(copy).getMessage());
      assertEquals(deepestCause(copy).getMessage(), deepestCause(decode).getMessage());
    }
  }

  @TestFactory
  Stream<DynamicTest> givenAnUnassociatedBareField_whenItsSpellingOrGrammaticalSlotChanges_thenCopyAndDecodeRefuse() throws IOException {
    // Arrange
    var result = referenceResult("Object field; static class field {} boolean read(){return field instanceof field;}");
    var bare = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_ACCESS).findFirst().orElseThrow();
    var captured = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile());
    var original = SourceValueCapture.capture(result.aggregate());
    var values = new CopiedAstValues(original.snapshot(), original.sources(), original.bodies(), original.memberOrders(),
        original.associations().stream().filter(association -> !association.nodeKey().equals(bare.nodeId())).toList(), original.declarationTypes(), original.scopes());
    var input = captured.withInventoryFacts(captured.inventory(), result.program(), Optional.of(AstValueAdmission.admit(values)));
    var partial = AstProductionAdmission.outcome(input, result.profile(), result.identity().semanticProductionRevision()).result().orElseThrow();
    for (var control : List.of(partial, AstCodec.decode(AstCodec.encode(partial), partial.identity()))) {
      assertEquals(AstCompletion.INCOMPLETE, control.completion());
      var node = control.aggregate().node(bare.nodeId()).orElseThrow();
      assertTrue(control.aggregate().writtenSourceAssociation(node.nodeId()).isEmpty());
      assertEquals(new MemberNameEvidence(Optional.of("field"), bare.origin()), node.memberName().orElseThrow());
      assertTrue(node.children(SyntaxRole.MEMBER_NAME).isEmpty());
    }
    var text = result.snapshot().sourceFiles().getFirst().content();
    record Change(String label, String spelling, long start, String rejection) {}
    return Stream.of(
        new Change("different spelling", "other", bare.origin().orElseThrow().startOffset(), "A bare field must identify its one written identifier"),
        new Change("same spelling on declaration", "field", text.indexOf("field"), "A bare field identifier must be inside its grammatical parent"),
        new Change("same spelling on type operand", "field", text.indexOf("instanceof field") + "instanceof ".length(),
            "An unassociated bare field must match its original identifier in its grammatical slot"))
        .map(change -> DynamicTest.dynamicTest(change.label(), () -> {
          var range = new SourceSpan(bare.sourceFileKey(), change.start(), change.start() + change.spelling().length());
          var value = new SyntaxValue.FieldAccess(Optional.of(change.spelling()), bare.value(SyntaxValue.FieldAccess.class).receiver());
          var replacement = SyntaxNode.source(bare.sourceFileKey(), bare.structuralPath(), bare.sourceKind(), bare.syntaxKind(), bare.type(),
              value, bare.children(), bare.semanticReference(), range);
          var changed = CopiedSourceTree.replacingValues(partial, bare, replacement);
          var bytes = payloadWithAggregate(partial, changed);

          // Act
          var copy = assertThrows(IllegalArgumentException.class, () -> captured.withInventoryFacts(captured.inventory(), partial.program(),
              Optional.of(AstValueAdmission.admit(changed))));
          var decode = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, partial.identity()));

          // Assert
          assertEquals(change.rejection(), deepestCause(copy).getMessage());
          assertEquals(change.rejection(), deepestCause(decode).getMessage());
        }));
  }

  @Test
  void givenABareFieldAndAnIdenticallySpelledTestedType_whenItsAssociationMovesWithItsRange_thenBothAdmissionsReject() throws IOException, NoSuchAlgorithmException {
    // Arrange
    var result = referenceResult("Object field; static class field {} boolean read(){return field instanceof field;}");
    var bare = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_ACCESS).findFirst().orElseThrow();
    var type = result.aggregate().nodes().stream().filter(node -> node.structuralPath().steps().getLast().role() == SyntaxRole.TYPE_OPERAND).findFirst().orElseThrow();
    var original = result.aggregate().writtenSourceAssociation(type.nodeId()).orElseThrow();
    var wrong = new WrittenSourceAssociation(bare.nodeId(), bare.sourceFileKey(), original.ownerPath(), bare.sourceKind(), type.origin());
    var displaced = SyntaxNode.source(bare.sourceFileKey(), bare.structuralPath(), bare.sourceKind(), bare.syntaxKind(), bare.type(),
        bare.value(), bare.children(), bare.semanticReference(), type.origin().orElseThrow());
    var values = CopiedSourceTree.replacingValues(result, bare, displaced);
    var supplied = new CopiedAstValues(values.snapshot(), values.sources(), values.bodies(), values.memberOrders(),
        values.associations().stream().map(association -> association.nodeKey().equals(bare.nodeId()) ? wrong : association).toList(),
        values.declarationTypes(), values.scopes());
    var captured = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile());
    var envelope = exactEnvelope(result, supplied);

    // Act
    var copied = assertThrows(IllegalArgumentException.class, () -> captured.withInventoryFacts(captured.inventory(), result.program(), Optional.of(AstValueAdmission.admit(supplied))));
    var read = assertThrows(AstContractException.class, envelope::decode);

    // Assert
    assertNotEquals(result.identity(), envelope.identity());
    assertEquals("A bare field must match its original parsed identifier", deepestCause(copied).getMessage());
    assertEquals(deepestCause(copied).getMessage(), deepestCause(read).getMessage());
  }

  @TestFactory
  Stream<DynamicTest> givenAMissingBareFieldEndpoint_whenProducedAndReadBack_thenTheOriginalUnlocatedSpellingIsRequired() {
    return Stream.of("field", "array.length").flatMap(expression -> Stream.of(true, false).map(missingEnd ->
        DynamicTest.dynamicTest(expression + (missingEnd ? " missing end" : " missing start"), () -> {
          // Arrange
          var complete = referenceResult("int field; int[] array; int read(){return " + expression + ";}");
          var file = complete.snapshot().sourceFiles().getFirst();
          var spelling = expression.equals("field") ? "field" : "array";
          var start = file.content().lastIndexOf(spelling);
          var range = new SourceSpan(file.sourceFileKey(), start, start + spelling.length());
          var key = complete.program().methods().stream().filter(method -> method.methodKey().endsWith("#read()")).findFirst().orElseThrow().methodKey();

          // Act
          var partial = JavaCoverageTestSupport.withMissingIdentifierEndpoint(complete, range, missingEnd);
          var decoded = AstCodec.decode(AstCodec.encode(partial), partial.identity());

          // Assert
          assertEquals(AstCompletion.COMPLETE, complete.completion());
          assertEquals(partial.diagnostics(), decoded.diagnostics());
          for (var value : List.of(partial, decoded)) {
            assertEquals(AstCompletion.INCOMPLETE, value.completion());
            assertTrue(value.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("frontend.missing-source-position")));
            assertEquals(MethodBodyOrigin.UNAVAILABLE_SOURCE_POSITION, value.aggregate().methodBodyOrigin(key).orElseThrow());
            var nodes = value.body(key).orElseThrow().root().descendantsAndSelf();
            var field = nodes.stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_ACCESS).findFirst().orElseThrow();
            assertEquals(new MemberNameEvidence(Optional.of(spelling), Optional.empty()), field.memberName().orElseThrow());
            assertTrue(field.children(SyntaxRole.MEMBER_NAME).isEmpty());
            assertEquals(List.of(spelling), value.coverage().validationEvidence().writtenInventory().contexts().stream()
                .flatMap(context -> context.unlocatedIdentifierSpelling().stream()).toList());
            if (expression.equals("array.length")) {
              var length = nodes.stream().filter(node -> node.syntaxKind() == SyntaxKind.ARRAY_LENGTH).findFirst().orElseThrow();
              assertEquals(field, length.requiredChild(SyntaxRole.QUALIFIER));
            }
          }
          var field = partial.body(key).orElseThrow().root().descendantsAndSelf().stream()
              .filter(node -> node.syntaxKind() == SyntaxKind.FIELD_ACCESS).findFirst().orElseThrow();
          var wrong = new SyntaxValue.FieldAccess(Optional.of("other"), field.value(SyntaxValue.FieldAccess.class).receiver());
          var renamed = copyNode(field, field.type(), wrong, field.children(), field.semanticReference());
          var located = SyntaxNode.source(field.sourceFileKey(), field.structuralPath(), field.sourceKind(), field.syntaxKind(),
              field.type(), field.value(), field.children(), field.semanticReference(), range);
          for (var replacement : List.of(renamed, located)) {
            var values = withReplacedNodes(partial, new IdentityHashMap<>(Map.of(field, replacement)), Set.of());
            var envelope = exactEnvelope(partial, values);
            var copied = assertThrows(IllegalArgumentException.class, () -> new SyntaxAnalysisInput(partial.snapshot(), partial.environment(),
                partial.program(), Optional.of(AstValueAdmission.admit(values)), partial.diagnostics(), partial.coverage()));
            var read = assertThrows(AstContractException.class, envelope::decode);
            assertNotEquals(partial.identity(), envelope.identity());
            assertEquals("An auxiliary bare field must match its original written identifier", deepestCause(copied).getMessage());
            assertEquals(deepestCause(copied).getMessage(), deepestCause(read).getMessage());
          }
        })));
  }

  @TestFactory
  Stream<DynamicTest> givenAnUnsupportedCompilerBoundary_whenACopyClaimsALexicalKeyword_thenTheFactoryAndExactReadmissionRefuse() {
    record Example(String body, String word, JavaSourceKind parentKind, JavaSourceKind controlKind, SyntaxRole role) {}
    var examples = List.of(new Example("Object o=new Object(){};", "new", JavaSourceKind.NEW_CLASS, JavaSourceKind.NEW_CLASS, SyntaxRole.OPERAND),
        new Example("class Local {}", "Local", JavaSourceKind.CLASS, JavaSourceKind.IDENTIFIER, SyntaxRole.ARGUMENT));
    return examples.stream().map(example -> DynamicTest.dynamicTest(example.word(), () -> {
      // Arrange
      var text = "class T { private int f; void run(){ " + example.body() + " } }";
      var file = SourceFile.fromContent(capturedPath(Path.of("T.java")), text);
      var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
      var original = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
          AstProfile.JAVA_SOURCE_BOUNDED).result().orElseThrow();
      var parent = original.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.UNSUPPORTED && node.sourceKind() == example.parentKind())
          .findFirst().orElseThrow();
      var offset = text.indexOf(example.word());
      var range = new SourceSpan(file.sourceFileKey(), offset, offset + example.word().length());
      var path = parent.structuralPath().child(example.role(), 0);
      var control = SyntaxNode.source(file.sourceFileKey(), path, example.controlKind(), SyntaxKind.UNSUPPORTED, NotApplicable.INSTANCE,
          new Unsupported(example.controlKind().name()), List.of(), Optional.empty(), range);
      var children = new ArrayList<>(parent.children());
      children.add(new SyntaxChild(example.role(), 0, control));
      var withChild = copyNode(parent, parent.type(), parent.value(), children, parent.semanticReference());
      var admitted = reconciledResult(original, CopiedSourceTree.replacing(original, parent, withChild));
      assertEquals(control.rangeTuple(), AstCodec.decode(AstCodec.encode(admitted), admitted.identity()).aggregate().node(control.nodeId()).orElseThrow().rangeTuple());
      var reserved = JavaSourceKind.MODIFIER_KEYWORD;
      var unsupported = new Unsupported(reserved.name());
      var frame = nodeFieldsThrough(control, control.type(), expandedFrame(control.value()));
      var changed = replaceValueFrame(replaceValueFrame(frame, example.controlKind(), reserved), control.value(), unsupported);
      var key = SyntaxNodeKey.from(file.sourceFileKey(), path, reserved).value();
      var envelope = exactEnvelope(admitted, bytes -> replaceOccurrenceKey(replaceExactFrame(bytes, frame, changed), control.nodeId(), key));
      var message = "UNSUPPORTED cannot represent Java source kind MODIFIER_KEYWORD";

      // Act and assert
      assertAll(
          () -> assertEquals(message, assertThrows(IllegalArgumentException.class, () -> {
            var lexical = SyntaxNode.source(file.sourceFileKey(), path, reserved, SyntaxKind.UNSUPPORTED, NotApplicable.INSTANCE,
                unsupported, List.of(), Optional.empty(), range);
            var copied = new ArrayList<>(parent.children());
            copied.add(new SyntaxChild(example.role(), 0, lexical));
            CopiedSourceTree.replacing(original, parent, copyNode(parent, parent.type(), parent.value(), copied, parent.semanticReference()));
          }).getMessage()),
          () -> assertEquals(message, deepestCause(assertThrows(AstContractException.class, envelope::decode)).getMessage()));
    }));
  }

  private static byte[] replaceOccurrenceKey(byte[] bytes, String original, String replacement) {
    var from = new CanonicalValueWriter(original).toByteArray();
    var to = new CanonicalValueWriter(replacement).toByteArray();
    assertEquals(from.length, to.length);
    for (int index = 0; index <= bytes.length - from.length; index++) {
      if (Arrays.equals(bytes, index, index + from.length, from, 0, from.length)) {
        System.arraycopy(to, 0, bytes, index, to.length);
        index += from.length - 1;
      }
    }
    return bytes;
  }

  @TestFactory
  Stream<DynamicTest> givenRetainedAuxiliaryLocals_whenTheirModifierEvidenceIsReplaced_thenCopyAndExactBinaryReadmissionRefuse() {
    return Stream.of(MethodBodyOrigin.COMPILER_ATTRIBUTED_BODY, MethodBodyOrigin.UNAVAILABLE_SOURCE_POSITION).map(origin -> DynamicTest.dynamicTest(origin.name(), () -> {
      // Arrange
      var method = "void read(){ final int a=1,b=2; int plain=3; }";
      var snapshot = referenceResult(method).snapshot();
      var result = origin == MethodBodyOrigin.COMPILER_ATTRIBUTED_BODY ? referenceResult("Missing field; " + method)
          : JavaCoverageTestSupport.withUnavailableBody(snapshot, AstProfile.JAVA_SOURCE_MODULE_SERVICES, "read");
      var key = result.program().methods().stream().filter(value -> value.name().equals("read")).findFirst().orElseThrow().methodKey();
      var locals = result.body(key).orElseThrow().root().descendantsAndSelf().stream().filter(node -> node.value() instanceof LocalDeclaration).toList();
      assertEquals(Optional.of(origin), result.aggregate().methodBodyOrigin(key));
      var first = locals.getFirst();
      var sibling = locals.get(1);
      var plain = locals.getLast();
      var expected = first.value(LocalDeclaration.class).modifierHeader();
      var other = new ModifierHeader(false, Optional.empty(), List.of(new Slot(false, Optional.of(JavaDeclarationModifier.STATIC))));
      var inventoryError = "An auxiliary local must preserve its original unlocated modifier slots";
      var groupError = "Auxiliary local sharing contradicts the original declaration intervals";
      record Change(SyntaxNode target, ModifierHeader header, String refusal) {}
      for (var change : List.of(new Change(first, ModifierHeader.EMPTY, inventoryError), new Change(first, other, inventoryError),
          new Change(first, new ModifierHeader(false, Optional.empty(), List.of(Slot.LOCATED)), inventoryError), new Change(plain, expected, inventoryError), new Change(sibling, expected, groupError), new Change(plain, ModifierHeader.SHARED, groupError))) {
        var target = change.target();
        var original = target.value(LocalDeclaration.class);
        var value = new LocalDeclaration(original.name(), original.writtenType(), change.header(), original.bindingEvidence());
        var children = new ArrayList<>(target.children());
        if (change.header().slots().contains(Slot.LOCATED)) {
          var originRange = result.coverage().validationEvidence().writtenInventory().contexts().stream()
              .flatMap(context -> context.modifierEncounters().stream()).filter(encounter -> encounter.keyword().equals(Optional.of(JavaDeclarationModifier.FINAL)))
              .flatMap(encounter -> encounter.origin().stream()).findFirst().orElseThrow();
          var leaf = SyntaxNode.source(target.sourceFileKey(), target.structuralPath().child(SyntaxRole.MODIFIER_KEYWORD, 0),
              JavaSourceKind.MODIFIER_KEYWORD, SyntaxKind.MODIFIER_KEYWORD, NotApplicable.INSTANCE, new ModifierKeyword(JavaDeclarationModifier.FINAL),
              List.of(), Optional.empty(), originRange);
          children.add(new SyntaxChild(SyntaxRole.MODIFIER_KEYWORD, 0, leaf));
        }
        var replacement = copyNode(target, target.type(), value, children, target.semanticReference());
        var values = withReplacedNodes(result, new IdentityHashMap<>(Map.of(target, replacement)), Set.of());
        var envelope = exactEnvelope(result, values);

        // Act
        var copy = assertThrows(IllegalArgumentException.class, () -> new SyntaxAnalysisInput(result.snapshot(), result.environment(),
            result.program(), Optional.of(AstValueAdmission.admit(values)), result.diagnostics(), result.coverage()));
        var decode = assertThrows(AstContractException.class, envelope::decode);

        // Assert
        assertEquals(change.refusal(), deepestCause(copy).getMessage());
        assertEquals(deepestCause(copy).getMessage(), deepestCause(decode).getMessage());
      }
    }));
  }

  @TestFactory
  Stream<DynamicTest> givenAnUnpublishedBody_whenItsMemberNameContradictsTheOriginal_thenCopiedAndExactBinaryAdmissionRefuse() {
    return Stream.of("this.field", "array.length", "field", "Example.Nested.VALUE").map(expression -> DynamicTest.dynamicTest(expression, () -> {
      // Arrange
      var file = SourceFile.fromContent(capturedPath(Path.of("Example.java")), "class Example { int field; int[] array; static class Nested { static int VALUE; } int read(){return " + expression + ";} }");
      var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
      var result = JavaCoverageTestSupport.withUnavailableBody(snapshot, AstProfile.JAVA_SOURCE_MODULE_SERVICES, "read");
      var key = result.program().methods().stream().filter(method -> method.methodKey().endsWith("#read()")).findFirst().orElseThrow().methodKey();
      var spelling = switch (expression) {
        case "array.length" -> "length";
        case "Example.Nested.VALUE" -> "VALUE";
        default -> "field";
      };
      var decoded = AstCodec.decode(AstCodec.encode(result), result.identity());
      for (var control : List.of(result, decoded)) {
        var member = control.body(key).orElseThrow().root().descendantsAndSelf().stream()
            .filter(node -> node.memberName().flatMap(MemberNameEvidence::spelling).equals(Optional.of(spelling))).findFirst().orElseThrow();
        assertEquals(AstCompletion.INCOMPLETE, control.completion());
        assertEquals(MethodBodyOrigin.UNAVAILABLE_SOURCE_POSITION, control.aggregate().methodBodyOrigin(key).orElseThrow());
        assertEquals(expression.equals("field"), member.memberName().orElseThrow().origin().isPresent());
      }
      var member = result.body(key).orElseThrow().root().descendantsAndSelf().stream()
          .filter(node -> node.memberName().flatMap(MemberNameEvidence::spelling).equals(Optional.of(spelling))).findFirst().orElseThrow();
      var wrong = switch (member.value()) {
        case SyntaxValue.FieldAccess field -> new SyntaxValue.FieldAccess(Optional.of("other"), field.receiver());
        case SyntaxValue.SelectedMember selected -> new SyntaxValue.SelectedMember(Optional.of("other"), selected.packageQualifier());
        default -> throw new AssertionError(member);
      };
      var replacement = copyNode(member, member.type(), wrong, member.children(), member.semanticReference());
      var values = withReplacedNodes(result, new IdentityHashMap<>(Map.of(member, replacement)), Set.of());
      var envelope = exactEnvelope(result, values);

      // Act
      var copied = assertThrows(IllegalArgumentException.class, () -> new SyntaxAnalysisInput(result.snapshot(), result.environment(),
          result.program(), Optional.of(AstValueAdmission.admit(values)), result.diagnostics(), result.coverage()));
      var read = assertThrows(AstContractException.class, envelope::decode);

      // Assert
      assertNotEquals(result.identity(), envelope.identity());
      assertEquals(expression.equals("field") ? "An auxiliary bare field must match its original written identifier"
          : "An auxiliary member must match its original parsed selection", deepestCause(copied).getMessage());
      assertEquals(deepestCause(copied).getMessage(), deepestCause(read).getMessage());
    }));
  }

  @TestFactory
  Stream<DynamicTest> givenRepeatedFieldReads_whenBothSubtreesTradeSourceOccurrences_thenBothAdmissionsReject() {
    return Stream.of(false, true).map(folded -> DynamicTest.dynamicTest(folded ? "written sum" : "direct sum", () -> {
      // Arrange
      var result = referenceResult(folded
          ? "int field; String read(){return \"a\" + \"b\" + this.field + \"c\" + \"d\" + this.field;}"
          : "int field; int read(){return this.field + this.field;}");
      var fields = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_ACCESS).toList();
      var supplied = exchangeSourceSubtrees(result, fields.getFirst(), fields.getLast());
      var captured = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile());
      var envelope = exactEnvelope(result, supplied);

      // Act
      var copied = assertThrows(IllegalArgumentException.class, () -> captured.withInventoryFacts(captured.inventory(), result.program(), Optional.of(AstValueAdmission.admit(supplied))));
      var read = assertThrows(AstContractException.class, envelope::decode);

      // Assert
      assertNotEquals(result.identity(), envelope.identity());
      assertEquals(folded ? "An intact written operand requires its exact observed compiler source and type" : "A selected member must occupy its original grammatical slot", deepestCause(copied).getMessage());
      assertEquals(deepestCause(copied).getMessage(), deepestCause(read).getMessage());
    }));
  }

  @TestFactory
  Stream<DynamicTest> givenRepeatedConstantsOnDimensionsAndPatternComponents_whenAnnotationsTradePositions_thenBothAdmissionsReject() {
    var declarations = "import java.lang.annotation.ElementType; import java.lang.annotation.Target; "
        + "@Target(ElementType.TYPE_USE) @interface A {int value();} @Target(ElementType.TYPE_USE) @interface B {int value();} "
        + "record Pair(String first,String second){} record Box(Pair pair){} class Example {";
    return Stream.of("int[][][] read(){return new int @A(Integer.MAX_VALUE) @B(7) [1][2] @A(Integer.MAX_VALUE) [3];}",
        "boolean read(Object value){return value instanceof Box(Pair(@A(Integer.MAX_VALUE) String first,@A(Integer.MAX_VALUE) String second));}")
        .map(method -> DynamicTest.dynamicTest(method, () -> {
          // Arrange
          var text = declarations + method + "}";
          var file = SourceFile.fromContent(capturedPath(Path.of("Example.java")), text);
          var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
          var result = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
              AstProfile.JAVA_SOURCE_MODULE_SERVICES).result().orElseThrow();
          var first = text.indexOf("MAX_VALUE");
          var last = text.lastIndexOf("MAX_VALUE");
          var expected = List.of(new SourceSpan(file.sourceFileKey(), first, first + "MAX_VALUE".length()),
              new SourceSpan(file.sourceFileKey(), last, last + "MAX_VALUE".length()));
          for (var control : List.of(result, AstCodec.decode(AstCodec.encode(result), result.identity()))) {
            var occurrences = control.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.ANNOTATION_NAME_REFERENCE)
                .filter(node -> node.memberName().flatMap(MemberNameEvidence::spelling).equals(Optional.of("MAX_VALUE")))
                .sorted(Comparator.comparingLong(node -> node.origin().orElseThrow().startOffset())).toList();
            assertEquals(AstCompletion.COMPLETE, control.completion());
            assertEquals(List.of(), control.diagnostics());
            assertEquals(expected, occurrences.stream().map(node -> node.requiredChild(SyntaxRole.MEMBER_NAME).origin().orElseThrow()).toList());
          }
          var annotations = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.ANNOTATION)
              .filter(node -> node.descendantsAndSelf().stream().anyMatch(child -> child.memberName().flatMap(MemberNameEvidence::spelling).equals(Optional.of("MAX_VALUE"))))
              .sorted(Comparator.comparingLong(node -> node.origin().orElseThrow().startOffset())).toList();
          assertEquals(2, annotations.size());
          var supplied = exchangeSourceSubtrees(result, annotations.getFirst(), annotations.getLast());
          var captured = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile());
          var envelope = exactEnvelope(result, supplied);

          // Act
          var copied = assertThrows(IllegalArgumentException.class, () -> captured.withInventoryFacts(captured.inventory(), result.program(), Optional.of(AstValueAdmission.admit(supplied))));
          var read = assertThrows(AstContractException.class, envelope::decode);

          // Assert
          assertNotEquals(result.identity(), envelope.identity());
          assertTrue(deepestCause(copied).getMessage().startsWith("AST annotation range must be nonempty, contained, and ordered:"),
              () -> deepestCause(copied).toString());
          assertEquals(deepestCause(copied).getMessage(), deepestCause(read).getMessage());
        }));
  }

  private static CopiedAstValues exchangeSourceSubtrees(AstResult result, SyntaxNode first, SyntaxNode second) {
    var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
    var partners = new HashMap<String, SyntaxNode>();
    exchangeMemberOrigins(first, second, replacements, partners);
    exchangeMemberOrigins(second, first, replacements, partners);
    var values = withReplacedNodes(result, replacements, Set.of());
    var associations = values.associations().stream().map(association -> {
      var partner = partners.get(association.nodeKey());
      if (partner == null) return association;
      var source = result.aggregate().writtenSourceAssociation(partner.nodeId()).orElseThrow();
      return new WrittenSourceAssociation(association.nodeKey(), association.sourceFileKey(), source.ownerPath(), association.sourceKind(), source.origin());
    }).toList();
    return new CopiedAstValues(values.snapshot(), values.sources(), values.bodies(), values.memberOrders(),
        associations, values.declarationTypes(), values.scopes());
  }

  private static SyntaxNode exchangeMemberOrigins(SyntaxNode node, SyntaxNode partner, Map<SyntaxNode, SyntaxNode> replacements, Map<String, SyntaxNode> partners) {
    partners.put(node.nodeId(), partner);
    var children = node.children().stream().map(child -> new SyntaxChild(child.role(), child.position(),
        exchangeMemberOrigins(child.node(), partner.children(child.role()).get(child.position()), replacements, partners))).toList();
    var moved = SyntaxNode.source(node.sourceFileKey(), node.structuralPath(), node.sourceKind(), node.syntaxKind(), node.type(),
        node.value(), children, node.semanticReference(), partner.origin().orElseThrow());
    replacements.put(node, moved);
    return moved;
  }

  @TestFactory
  Stream<DynamicTest> givenAnApplicableTypeQualifier_whenItsSelectionIsReportedInapplicable_thenCopyAndReadbackRefuse() {
    return Stream.of(true, false).map(keepAssociation -> DynamicTest.dynamicTest("supplied association " + keepAssociation, () -> {
      // Arrange
      var result = referenceResult("static class Nested {static int field;} int read(){return Example.Nested.field;}");
      var subject = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.TYPE_USE && node.memberName().isPresent()).findFirst().orElseThrow();
      var erased = SyntaxNode.source(subject.sourceFileKey(), subject.structuralPath(), subject.sourceKind(), subject.syntaxKind(), subject.type(),
          new SyntaxValue.SourceSymbol("Nested"), subject.children().stream().filter(child -> child.role() != SyntaxRole.MEMBER_NAME).toList(),
          subject.semanticReference(), subject.origin().orElseThrow());
      var values = CopiedSourceTree.replacingValues(result, subject, erased);
      var supplied = new CopiedAstValues(values.snapshot(), values.sources(), values.bodies(), values.memberOrders(),
          values.associations().stream().filter(association -> keepAssociation || !association.nodeKey().equals(subject.nodeId())).toList(), values.declarationTypes(), values.scopes());
      var captured = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile());
      var envelope = exactEnvelope(result, supplied);

      // Act
      var copied = assertThrows(IllegalArgumentException.class, () -> captured.withInventoryFacts(captured.inventory(), result.program(), Optional.of(AstValueAdmission.admit(supplied))));
      var read = assertThrows(AstContractException.class, envelope::decode);

      // Assert
      assertNotEquals(result.identity(), envelope.identity());
      assertEquals("A retained type qualifier must preserve its original member selection", deepestCause(copied).getMessage());
      assertEquals(deepestCause(copied).getMessage(), deepestCause(read).getMessage());
    }));
  }

  @Test
  void givenFieldReadsWithinFoldedStrings_whenProducedAndDecoded_thenEachIntactOperandRetainsItsWrittenMember() throws IOException {
    // Arrange
    var members = "int field; String read(){return \"a\" + \"b\" + Integer.toString(field) + \"c\" + \"d\" + this.field;}";
    var result = referenceResult(members);
    var text = result.snapshot().sourceFiles().getFirst().content();
    var first = text.indexOf("field)", text.indexOf("toString"));
    var last = text.lastIndexOf("field");
    var source = result.snapshot().sourceFiles().getFirst().sourceFileKey();
    var expected = List.of(new SourceSpan(source, first, first + "field".length()), new SourceSpan(source, last, last + "field".length()));

    // Act
    var decoded = AstCodec.decode(AstCodec.encode(result), result.identity());

    // Assert
    for (var control : List.of(result, decoded)) {
      var fields = control.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_ACCESS)
          .sorted(Comparator.comparingLong(node -> node.origin().orElseThrow().startOffset())).toList();
      assertEquals(AstCompletion.COMPLETE, control.completion());
      assertEquals(List.of(JavaSourceKind.IDENTIFIER, JavaSourceKind.MEMBER_SELECT), fields.stream().map(SyntaxNode::sourceKind).toList());
      assertEquals(expected, fields.stream().map(node -> node.memberName().orElseThrow().origin().orElseThrow()).toList());
      assertTrue(control.aggregate().nodes().stream().anyMatch(node -> control.aggregate().writtenSourceAssociation(node.nodeId())
          .flatMap(WrittenSourceAssociation::normalizedExpression).isPresent()));
    }
  }

  @TestFactory
  Stream<DynamicTest> givenANestedMethodInAnUnpublishedBody_whenItsLocatedMemberChanges_thenBothAdmissionsReject() {
    return Stream.of("nested", "this.nested", "record component", "folded sum").map(expression -> DynamicTest.dynamicTest(expression, () -> {
      // Arrange
      var text = switch (expression) {
        case "record component" -> "class Example {int read(){record Local(int nested){; int get(){return nested;}} return new Local(1).get();}}";
        case "folded sum" -> "class Example {String read(){class Local {int nested; String get(){return \"a\" + \"b\" + this.nested + \"c\";}} return new Local().get();}}";
        default -> "class Example {int read(){class Local {int nested; int get(){return " + expression + ";}} return new Local().get();}}";
      };
      var file = SourceFile.fromContent(capturedPath(Path.of("Example.java")), text);
      var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
      var result = JavaCoverageTestSupport.withUnavailableBody(snapshot, AstProfile.JAVA_SOURCE_MODULE_SERVICES, "read");
      var key = result.program().methods().stream().filter(method -> method.methodKey().endsWith("#read()")).findFirst().orElseThrow().methodKey();
      var start = text.lastIndexOf("nested");
      var expected = new MemberNameEvidence(Optional.of("nested"), Optional.of(new SourceSpan(file.sourceFileKey(), start, start + "nested".length())));
      for (var control : List.of(result, AstCodec.decode(AstCodec.encode(result), result.identity()))) {
        var field = control.body(key).orElseThrow().root().descendantsAndSelf().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_ACCESS).findFirst().orElseThrow();
        assertEquals(expected, field.memberName().orElseThrow());
        assertEquals(MethodBodyOrigin.UNAVAILABLE_SOURCE_POSITION, control.aggregate().methodBodyOrigin(key).orElseThrow());
        assertEquals(AstCompletion.INCOMPLETE, control.completion());
      }
      var owner = result.body(key).orElseThrow().root().descendantsAndSelf().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_ACCESS).findFirst().orElseThrow();
      var subject = owner.optionalChild(SyntaxRole.MEMBER_NAME).orElse(owner);
      var wrong = subject.syntaxKind() == SyntaxKind.MEMBER_NAME ? new SyntaxValue.MemberName("others")
          : new SyntaxValue.FieldAccess(Optional.of("others"), owner.value(SyntaxValue.FieldAccess.class).receiver());
      var replacement = copyNode(subject, subject.type(), wrong, subject.children(), subject.semanticReference());
      var values = withReplacedNodes(result, new IdentityHashMap<>(Map.of(subject, replacement)), Set.of());
      var envelope = exactEnvelope(result, values);

      // Act
      var copied = assertThrows(IllegalArgumentException.class, () -> new SyntaxAnalysisInput(snapshot, result.environment(), result.program(),
          Optional.of(AstValueAdmission.admit(values)), result.diagnostics(), result.coverage()));
      var binary = assertThrows(AstContractException.class, envelope::decode);

      // Assert
      assertNotEquals(result.identity(), envelope.identity());
      assertEquals(subject.syntaxKind() == SyntaxKind.FIELD_ACCESS ? "An auxiliary bare field must match its original written identifier" : "An auxiliary member must match its original parsed selection", deepestCause(copied).getMessage());
      assertEquals(deepestCause(copied).getMessage(), deepestCause(binary).getMessage());
    }));
  }

  @TestFactory
  Stream<DynamicTest> givenRepeatedImportComponents_whenOneCopiedFactChanges_thenCopiedAndBinaryAdmissionRejectIt() throws IOException {
    // Arrange
    var result = importedList();
    var imports = result.aggregate().roots().getFirst().children(SyntaxRole.IMPORT_DECLARATION);
    var target = imports.getFirst().requiredChild(SyntaxRole.IMPORT_TARGET);
    var other = imports.getLast().requiredChild(SyntaxRole.IMPORT_TARGET).requiredChild(SyntaxRole.IMPORT_COMPONENT);
    var leaf = target.requiredChild(SyntaxRole.IMPORT_COMPONENT);
    var span = leaf.origin().orElseThrow();
    record Change(String label, SyntaxStructuralPath path, SourceSpan span) {}
    return Stream.of(new Change("same spelling from a different import", leaf.structuralPath(), other.origin().orElseThrow()),
        new Change("duplicate owner path", other.structuralPath(), span),
        new Change("wrong role", target.structuralPath().child(SyntaxRole.IMPORT_PREFIX, 0), span),
        new Change("wrong ordinal", target.structuralPath().child(SyntaxRole.IMPORT_COMPONENT, 1), span),
        new Change("wrong file", leaf.structuralPath(), new SourceSpan("other.java", span.startOffset(), span.endOffsetExclusive())),
        new Change("forged endpoint", leaf.structuralPath(), new SourceSpan(span.sourceFileKey(), span.startOffset(), span.endOffsetExclusive() - 1)))
        .map(change -> DynamicTest.dynamicTest(change.label(), () -> {
          var original = leafNodeContent(leaf);
          var changed = change.path().equals(leaf.structuralPath()) ? replaceValueFrame(original, span, change.span())
              : replaceValueFrame(original, leaf.structuralPath(), change.path());
          var payload = replaceExactFrame(expandedPayload(result), original, changed);

          // Act
          var copied = assertThrows(IllegalArgumentException.class, () -> {
            var replacement = SyntaxNode.source(leaf.sourceFileKey(), change.path(), leaf.sourceKind(), leaf.syntaxKind(), leaf.type(), leaf.value(),
                leaf.children(), leaf.semanticReference(), change.span());
            CopiedSourceTree.replacing(result, leaf, replacement);
          });
          var decoded = assertThrows(AstContractException.class, () -> AstCodec.decode(payload, result.identity()));

          // Assert
          assertEquals(deepestCause(copied).getMessage(), deepestCause(decoded).getMessage());
        }));
  }

  @Test
  void givenAnImportWithMissingPrefix_whenChangingOnlyItsCompletion_thenDecodingRejectsTheFalseClaim() throws IOException {
    // Arrange
    var complete = importedList();
    var partial = withoutFirstImportPrefix(complete);
    var changed = replaceExactFrame(AstCodec.encode(partial), completionHeader(partial, AstCompletion.INCOMPLETE), completionHeader(partial, AstCompletion.COMPLETE));

    // Act
    var failure = assertThrows(AstContractException.class, () -> AstCodec.decode(changed, partial.identity()));

    // Assert
    assertEquals("Retained AST content or source qualification differs from its admitted identity", deepestCause(failure).getMessage());
  }

  private static AstResult withoutFirstImportPrefix(AstResult complete) {
    var target = complete.aggregate().roots().getFirst().children(SyntaxRole.IMPORT_DECLARATION).getFirst().requiredChild(SyntaxRole.IMPORT_TARGET);
    var missing = SyntaxNode.source(target.sourceFileKey(), target.structuralPath(), target.sourceKind(), target.syntaxKind(), target.type(),
        target.value(), target.children().stream().filter(child -> child.role() != SyntaxRole.IMPORT_PREFIX).toList(), target.semanticReference(), target.origin().orElseThrow());
    return reconciledResult(complete, CopiedSourceTree.replacing(complete, target, missing));
  }

  @Test
  void givenAnAbsentPublicPrefix_whenOriginalSpellingIsErased_thenCopyAndDecodeRefuseTheLoss() throws IOException {
    // Arrange
    var partial = withoutFirstImportPrefix(importedList());
    var original = partial.coverage().validationEvidence().writtenInventory();
    var slot = original.contexts().stream().filter(context -> context.importComponent().equals(Optional.of("util"))).findFirst().orElseThrow();
    var missing = new SourceContext(slot.address(), slot.feature(), slot.origins(), Optional.empty(),
        slot.requiresAttribution(), slot.declarationName(), slot.memberName());
    var capture = JavaCoverageTestSupport.capture(SourceValueCapture.capture(partial), partial.profile());
    var contradictory = replacingContext(original, slot, missing);
    var bytes = replaceBothInventoryContexts(expandedPayload(partial), slot, missing);
    // Act
    var retained = AstCodec.decode(AstCodec.encode(partial), partial.identity());
    var copying = assertThrows(IllegalArgumentException.class,
        () -> capture.withInventoryFacts(contradictory, partial.program(), Optional.of(partial.aggregate())));
    var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, partial.identity()));
    // Assert
    assertEquals(original, retained.coverage().validationEvidence().writtenInventory());
    assertTrue(retained.aggregate().roots().getFirst().children(SyntaxRole.IMPORT_DECLARATION).getFirst().requiredChild(SyntaxRole.IMPORT_TARGET)
        .optionalChild(SyntaxRole.IMPORT_PREFIX).isEmpty());
    assertEquals("The parsed import identifier contradicts the captured source", deepestCause(copying).getMessage());
    assertEquals(deepestCause(copying).getMessage(), deepestCause(decoding).getMessage());
  }

  @Test
  void givenVerifiedImportComponents_whenIndependentSpellingChanges_thenCopyAndDecodeRejectTheContradiction() throws IOException {
    // Arrange
    var result = importedList();
    var original = result.coverage().validationEvidence().writtenInventory();
    var slot = original.contexts().stream().filter(context -> context.importComponent().equals(Optional.of("util"))).findFirst().orElseThrow();
    var changed = new SourceContext(slot.address(), slot.feature(), slot.origins(), Optional.of(SourceContext.importComponentValue("other")),
        slot.requiresAttribution(), slot.declarationName(), slot.memberName());
    var contradictory = replacingContext(original, slot, changed);
    var bytes = replaceBothInventoryContexts(expandedPayload(result), slot, changed);
    var capture = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile());
    // Act
    var copying = assertThrows(IllegalArgumentException.class, () -> capture.withInventoryFacts(contradictory, result.program(), Optional.of(result.aggregate())));
    var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, result.identity()));
    // Assert
    assertEquals("The parsed import identifier contradicts the captured source", deepestCause(copying).getMessage());
    assertEquals(deepestCause(copying).getMessage(), deepestCause(decoding).getMessage());
  }

  @Test
  void givenDamagedImportText_whenCopiedFlagsContradictTheOriginalImport_thenAdmissionAndDecodingRejectIt() throws IOException {
    // Arrange
    var source = "import java.util." + "\\" + "u00x0List; import java.util.Map; class Example {}";
    var result = importResult(source);
    var inventory = result.coverage().validationEvidence().writtenInventory();
    var slot = inventory.contexts().stream().filter(context -> context.address().partition() == Partition.TREE
        && context.feature().filter(feature -> feature.identifier().equals("IMPORT")).isPresent()).findFirst().orElseThrow();
    var flags = new ImportDeclaration(true, false, false);
    var changed = new SourceContext(slot.address(), slot.feature(), slot.origins(), Optional.of(SourceContext.importFormValue(flags)),
        slot.requiresAttribution(), slot.declarationName(), slot.memberName());
    var contradictory = replacingContext(inventory, slot, changed);
    var bytes = replaceBothInventoryContexts(expandedPayload(result), slot, changed);
    var capture = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), AstProfile.JAVA_SOURCE_BOUNDED);
    // Act
    var copying = assertThrows(IllegalArgumentException.class,
        () -> capture.withInventoryFacts(contradictory, result.program(), Optional.of(result.aggregate())));
    var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, result.identity()));
    // Assert
    assertEquals("Import flags must match the original parsed declaration", deepestCause(copying).getMessage());
    assertEquals(deepestCause(copying).getMessage(), deepestCause(decoding).getMessage());
  }

  @Test
  void givenRecoveredImportNames_whenIndependentEvidenceChanges_thenCopyAndDecodeRejectContradictorySlots() throws IOException {
    // Arrange
    var result = importResult("import java.util." + "\\" + "u00x0List; import java.util.*; class Example {}");
    var inventory = result.coverage().validationEvidence().writtenInventory();
    var damaged = inventory.contexts().stream().filter(context -> context.importComponent().equals(Optional.of("x0List"))).findFirst().orElseThrow();
    var outer = inventory.contexts().stream().filter(SourceContext::isImportWildcard).findFirst().orElseThrow();
    var prefix = inventory.contexts().stream().filter(context -> context.importComponent().equals(Optional.of("util"))
        && context.address().ownerPath().parent().equals(Optional.of(outer.address().ownerPath()))).findFirst().orElseThrow();
    var wildcard = Optional.of(SourceContext.importWildcardValue());
    var named = Optional.of(SourceContext.importComponentValue("other"));
    record Change(SourceContext slot, Optional<CoveragePropertyValue> value) {}
    var changes = List.of(new Change(damaged, wildcard), new Change(prefix, wildcard), new Change(outer, named),
        new Change(outer, Optional.empty()), new Change(damaged, named), new Change(damaged, Optional.empty()));
    var capture = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile());
    var retained = AstCodec.decode(AstCodec.encode(result), result.identity());
    for (var change : changes) {
      var slot = change.slot();
      var originalFrame = expandedFrame(slot);
      var replacementFrame = replaceValueFrame(originalFrame, slot.writtenValue(), change.value());
      var bytes = replaceBothInventoryContextFrames(expandedPayload(result), originalFrame, replacementFrame);
      // Act
      var copying = assertThrows(IllegalArgumentException.class, () -> {
        var changed = new SourceContext(slot.address(), slot.feature(), slot.origins(), change.value(),
            slot.requiresAttribution(), slot.declarationName(), slot.memberName());
        var altered = replacingContext(inventory, slot, changed);
        capture.withInventoryFacts(altered, result.program(), Optional.of(result.aggregate()));
      });
      var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, result.identity()));
      // Assert
      assertEquals(AstCompletion.INCOMPLETE, retained.completion());
      assertEquals(inventory, retained.coverage().validationEvidence().writtenInventory());
      var imports = retained.aggregate().roots().getFirst().children(SyntaxRole.IMPORT_DECLARATION);
      assertTrue(imports.getFirst().qualifiedImportName().isEmpty());
      assertTrue(imports.getLast().value(ImportDeclaration.class).onDemand());
      assertEquals(Optional.of("java.util"), imports.getLast().qualifiedImportName());
      assertTrue(outer.importComponent().isEmpty());
      assertEquals(deepestCause(copying).getMessage(), deepestCause(decoding).getMessage());
    }
  }

  @Test
  void givenAnIllegalImportToken_whenAnotherSlotIsDamaged_thenCopyAndDecodeStillRejectAnInventedSpelling() throws IOException {
    // Arrange
    var invalidEscape = "\\" + "u00";
    for (var target : List.of("java._.List", "java._." + invalidEscape + "x0List", "_." + invalidEscape + "x0List",
        "java." + invalidEscape + "util._", "java._./* *" + invalidEscape + "/ util. /* second */ Map")) {
      var source = "import " + target + "; import java.util.List; class Example {}";
      var result = importResult(source);
      var snapshot = result.coverage().validationEvidence().writtenInventory();
      var slot = snapshot.contexts().stream().filter(context -> context.feature().isPresent() && context.address().ownerPath().isImportName()
          && context.origins().stream().anyMatch(span -> span.endOffsetExclusive() == source.indexOf('_') + 1)).findFirst().orElseThrow();
      var changed = new SourceContext(slot.address(), slot.feature(), slot.origins(), Optional.of(SourceContext.importComponentValue("bogus")),
          slot.requiresAttribution(), slot.declarationName(), slot.memberName());
      var altered = replacingContext(snapshot, slot, changed);
      var bytes = replaceBothInventoryContexts(expandedPayload(result), slot, changed);
      var capture = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile());
      // Act
      var copying = assertThrows(IllegalArgumentException.class,
          () -> capture.withInventoryFacts(altered, result.program(), Optional.of(result.aggregate())));
      var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, result.identity()));
      var retained = AstCodec.decode(AstCodec.encode(result), result.identity());
      // Assert
      assertTrue(slot.importComponent().isEmpty());
      assertEquals("The parsed import identifier contradicts the captured source", deepestCause(copying).getMessage());
      assertEquals(deepestCause(copying).getMessage(), deepestCause(decoding).getMessage());
      assertEquals(AstCompletion.INCOMPLETE, retained.completion());
      assertEquals(snapshot, retained.coverage().validationEvidence().writtenInventory());
      var imports = retained.aggregate().roots().getFirst().children(SyntaxRole.IMPORT_DECLARATION);
      assertEquals(Optional.of("java.util.List"), imports.getLast().qualifiedImportName());
    }
  }

  private AstResult importedList() throws IOException {
    return importResult("import java.util.List; import java.util.List; class Example {}");
  }

  private AstResult importResult(String source) throws IOException {
    var file = SourceFile.fromContent(capturedPath(Path.of("Example.java")), source);
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
    return new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
        AstProfile.JAVA_SOURCE_BOUNDED).result().orElseThrow();
  }

  @TestFactory
  Stream<DynamicTest> givenNestedSelectedNames_whenANameIsDisplacedOrMisowned_thenCopyAndDecodeRejectTheOccurrence() throws IOException {
    // Arrange
    var result = referenceResult("Example next; Example read(){return this.next.next;}");
    var names = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.MEMBER_NAME)
        .sorted(Comparator.comparingLong(node -> node.origin().orElseThrow().startOffset())).toList();
    assertEquals(2, names.size());
    var leaf = names.getLast();
    var inner = names.getFirst();
    var origin = leaf.origin().orElseThrow();
    var owner = leaf.structuralPath().steps();
    var base = new SyntaxStructuralPath(owner.subList(0, owner.size() - 1));
    record Change(String reason, SyntaxStructuralPath path, SourceSpan range, String cause) {}
    var placement = "A member name requires a source-only singleton identifier";
    var boundary = "Selected member does not follow its own qualifier";
    var duplicate = "A selected member requires a unique physical token on its grammatical parent";
    return Stream.of(new Change("same spelling at inner range", leaf.structuralPath(), inner.origin().orElseThrow(), boundary),
        new Change("second claim on inner owner", inner.structuralPath(), origin, "A member-name occurrence requires its original selection and singleton role"),
        new Change("foreign file", leaf.structuralPath(), new SourceSpan("other.java", origin.startOffset(), origin.endOffsetExclusive()), "Syntax source range must belong to the node's source file"),
        new Change("different grammatical role", base.child(SyntaxRole.METHOD_NAME, 0), origin, placement),
        new Change("wrong ordinal", base.child(SyntaxRole.MEMBER_NAME, 1), origin, placement),
        new Change("inexact token bounds", leaf.structuralPath(), new SourceSpan(origin.sourceFileKey(), origin.startOffset() + 1, origin.endOffsetExclusive()), boundary))
        .map(change -> DynamicTest.dynamicTest(change.reason(), () -> {
          var frame = leafNodeContent(leaf);
          var altered = change.path().equals(leaf.structuralPath()) ? replaceValueFrame(frame, origin, change.range())
              : replaceValueFrame(frame, leaf.structuralPath(), change.path());
          var bytes = replaceExactFrame(expandedPayload(result), frame, altered);

          // Act
          var copying = assertThrows(IllegalArgumentException.class, () -> {
            var replacement = SyntaxNode.source(leaf.sourceFileKey(), change.path(), leaf.sourceKind(), leaf.syntaxKind(), leaf.type(), leaf.value(),
                leaf.children(), leaf.semanticReference(), change.range());
            CopiedSourceTree.replacing(result, leaf, replacement);
          });
          var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, result.identity()));
          // Assert
          var causes = change.range().equals(inner.origin().orElseThrow()) ? List.of(boundary, duplicate) : List.of(change.cause());
          assertTrue(causes.contains(deepestCause(copying).getMessage()), copying::toString);
          assertTrue(causes.contains(deepestCause(decoding).getMessage()), () -> deepestCause(decoding).toString());
        }));
  }

  @Test
  void givenAnUnlocatedSelectedField_whenCompletionAloneChanges_thenReadmissionRefusesTheCompleteClaim() throws IOException {
    // Arrange
    var complete = referenceResult("int field; int read(){return this.field;}");
    var owner = complete.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_ACCESS).findFirst().orElseThrow();
    var partial = MemberSelectorFixture.withoutProjectedName(complete, owner, false).result().orElseThrow();
    assertEquals(AstCompletion.INCOMPLETE, partial.completion());
    var changed = replaceExactFrame(AstCodec.encode(partial), completionHeader(partial, AstCompletion.INCOMPLETE), completionHeader(partial, AstCompletion.COMPLETE));

    // Act
    var failure = assertThrows(AstContractException.class, () -> AstCodec.decode(changed, partial.identity()));

    // Assert
    assertEquals("Retained AST content or source qualification differs from its admitted identity", deepestCause(failure).getMessage());
  }

  @Test
  void givenRecoveredTerminalDot_whenInventingASpelling_thenBothAdmissionsPreserveTheUnknownBoundary() throws IOException {
    // Arrange
    var result = referenceResult("Object read(){return this.;}");
    var unknown = new MemberNameEvidence(Optional.empty(), Optional.empty());
    var inventory = result.coverage().validationEvidence().writtenInventory();
    var source = SourceValueCapture.capture(result);
    var owner = inventory.contexts().stream().filter(context -> context.memberName().equals(Optional.of(unknown))).findFirst().orElseThrow();
    for (var actual : List.of(result, AstCodec.decode(AstCodec.encode(result), result.identity()))) {
      assertEquals(AstCompletion.INCOMPLETE, actual.completion());
      assertEquals(result.diagnostics(), actual.diagnostics());
      var field = actual.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_ACCESS).findFirst().orElseThrow();
      assertEquals(Optional.of(unknown), field.memberName());
      assertTrue(field.optionalChild(SyntaxRole.MEMBER_NAME).isEmpty());
    }
    var changed = new SourceContext(owner.address(), owner.feature(), owner.origins(), owner.writtenValue(), owner.requiresAttribution(),
        owner.declarationName(), Optional.of(new MemberNameEvidence(Optional.of("invented"), Optional.empty())));
    var copied = replacingContext(inventory, owner, changed);
    var bytes = replaceBothInventoryContexts(expandedPayload(result), owner, changed);

    // Act
    var copying = assertThrows(IllegalArgumentException.class, () -> JavaCoverageTestSupport.capture(source, result.profile())
        .withInventoryFacts(copied, result.program(), Optional.of(result.aggregate())));
    var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, result.identity()));

    // Assert
    assertEquals("A parsed selection must retain its grammatical terminal spelling", copying.getMessage());
    assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
  }

  @TestFactory
  Stream<DynamicTest> givenAnIncompleteSelectionExtent_whenItsSpellingContradictsTheSurvivingTokens_thenBothAdmissionsRefuse() {
    return Stream.of("this.", "this /*a*/ . /*b*/ ", "this.field").flatMap(selection -> Stream.of("owner", "qualifier").flatMap(missing -> Stream.of(false, true)
        .map(end -> DynamicTest.dynamicTest(selection + " " + missing + (end ? " missing end" : " missing start"), () -> {
          // Arrange
          var result = referenceResult("int field; int read(){return " + selection + ";}");
          var file = result.snapshot().sourceFiles().getFirst();
          var start = file.content().indexOf(selection);
          var ownerRange = new SourceSpan(file.sourceFileKey(), start, start + selection.length());
          var qualifierRange = new SourceSpan(file.sourceFileKey(), start, start + "this".length());
          var partial = missing.equals("owner") ? JavaCoverageTestSupport.withMissingMemberSelectorEndpoint(result, ownerRange, end)
              : JavaCoverageTestSupport.withMissingIdentifierEndpoint(result, qualifierRange, end);
          var expected = new MemberNameEvidence(selection.endsWith("field") ? Optional.of("field") : Optional.empty(), Optional.empty());
          for (var actual : List.of(partial, AstCodec.decode(AstCodec.encode(partial), partial.identity()))) {
            assertEquals(AstCompletion.INCOMPLETE, actual.completion());
            assertEquals(partial.diagnostics(), actual.diagnostics());
            var field = actual.aggregate().methodBodyKeys().stream().flatMap(key -> actual.body(key).orElseThrow().root().descendantsAndSelf().stream())
                .filter(node -> node.syntaxKind() == SyntaxKind.FIELD_ACCESS).findFirst().orElseThrow();
            assertEquals(Optional.of(expected), field.memberName());
            assertTrue(field.optionalChild(SyntaxRole.MEMBER_NAME).isEmpty());
          }
          var evidence = partial.coverage().validationEvidence();
          var inventory = evidence.writtenInventory();
          var owner = inventory.contexts().stream().filter(context -> context.memberName().equals(Optional.of(expected))).findFirst().orElseThrow();
          var changed = new SourceContext(owner.address(), owner.feature(), owner.origins(), owner.writtenValue(), false,
              owner.declarationName(), Optional.of(new MemberNameEvidence(Optional.of("other"), Optional.empty())));
          var corrupted = replacingContext(inventory, owner, changed);
          var payload = replaceBothInventoryContexts(expandedPayload(partial), owner, changed);

          // Act
          var copied = assertThrows(IllegalArgumentException.class, () -> CoverageAdmission.fromEvidence(partial.coverage().coverage(), corrupted,
              new AttributedCoverageExpectations(corrupted, evidence.attributedExpectations().projections()), evidence.outcomes(),
              evidence.unmatchedFacts(), evidence.diagnosticEmissions()));
          var binary = assertThrows(AstContractException.class, () -> AstCodec.decode(payload, partial.identity()));

          // Assert
          assertEquals("A parsed selection must retain its grammatical terminal spelling", copied.getMessage());
          assertEquals(copied.getMessage(), deepestCause(binary).getMessage());
        }))));
  }

  @TestFactory
  Stream<DynamicTest> givenAnOrdinarySelectedWord_whenClaimedAsAKeyword_thenCopyAndDecodeRefuseTheContradiction() {
    return Stream.of("java.lang.String", "this.field").map(written -> DynamicTest.dynamicTest(written, () -> {
      // Arrange
      var result = referenceResult("java.lang.String field; Object read(){return this.field;}");
      var file = result.snapshot().sourceFiles().getFirst();
      var start = file.content().indexOf(written);
      var range = new SourceSpan(file.sourceFileKey(), start, start + written.length());
      var evidence = result.coverage().validationEvidence();
      var inventory = evidence.writtenInventory();
      var owner = inventory.contexts().stream().filter(context -> context.address().partition() == Partition.TREE
          && context.feature().orElseThrow().identifier().equals(JavaSourceKind.MEMBER_SELECT.name())
          && context.origins().equals(List.of(range))).findFirst().orElseThrow();
      assertTrue(owner.selectedKeyword().isEmpty());
      var changed = new SourceContext(owner.address(), owner.feature(), owner.origins(), Optional.of(SourceContext.selectedKeywordValue(SelectedKeyword.CLASS)), false);
      var corrupted = replacingContext(inventory, owner, changed);
      var payload = replaceBothInventoryContexts(expandedPayload(result), owner, changed);

      // Act
      var copied = assertThrows(IllegalArgumentException.class, () -> CoverageAdmission.fromEvidence(result.coverage().coverage(), corrupted,
          new AttributedCoverageExpectations(corrupted, evidence.attributedExpectations().projections()), evidence.outcomes(),
          evidence.unmatchedFacts(), evidence.diagnosticEmissions()));
      var binary = assertThrows(AstContractException.class, () -> AstCodec.decode(payload, result.identity()));

      // Assert
      assertEquals("An original selected keyword must agree with the written terminal", copied.getMessage());
      assertEquals(copied.getMessage(), deepestCause(binary).getMessage());
    }));
  }

  @TestFactory
  Stream<DynamicTest> givenAnEnclosingKeywordWithoutAnEndpoint_whenReadBack_thenItsQualifierRetainsItsParsedGrammar() {
    record Selection(String members, String owner, SelectedKeyword keyword, boolean typeOnly) {}
    return Stream.of(
        new Selection("Class<?> read(){return java.lang.String.class;}", "java.lang.String.class", SelectedKeyword.CLASS, true),
        new Selection("class Middle {class Inner {java.util.function.Supplier<String> read(){return Example.Middle.super::toString;}}}", "Example.Middle.super", SelectedKeyword.SUPER, true),
        new Selection("class Middle {class Inner {Object read(){return Example.Middle.this;}}}", "Example.Middle.this", SelectedKeyword.THIS, false),
        new Selection("class Middle {class Inner {String read(){return Example.Middle.super.toString();}}}", "Example.Middle.super", SelectedKeyword.SUPER, false))
        .flatMap(selection -> Stream.of(true, false).map(missingEnd -> DynamicTest.dynamicTest(selection.members() + (missingEnd ? " missing end" : " missing start"), () -> {
          // Arrange
          var text = "class Example {" + selection.members() + "}";
          var file = SourceFile.fromContent(capturedPath(Path.of("Example.java")), text);
          var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
          var complete = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
              AstProfile.JAVA_SOURCE_MODULE_SERVICES).result().orElseThrow();
          var start = text.indexOf(selection.owner());
          var range = new SourceSpan(file.sourceFileKey(), start, start + selection.owner().length());
          var prefixRange = new SourceSpan(file.sourceFileKey(), start, start + selection.owner().lastIndexOf('.'));

          // Act
          var partial = JavaCoverageTestSupport.withMissingMemberSelectorEndpoint(complete, range, missingEnd);
          var decoded = AstCodec.decode(AstCodec.encode(partial), partial.identity());

          // Assert
          assertEquals(AstCompletion.COMPLETE, complete.completion());
          assertEquals(partial.diagnostics(), decoded.diagnostics());
          for (var value : List.of(partial, decoded)) {
            assertEquals(AstCompletion.INCOMPLETE, value.completion());
            assertTrue(value.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("frontend.missing-source-position")));
            var contexts = value.coverage().validationEvidence().writtenInventory().contexts();
            var owner = contexts.stream().filter(context -> context.selectedKeyword().equals(Optional.of(selection.keyword()))).findFirst().orElseThrow();
            assertTrue(owner.origins().isEmpty());
            assertTrue(owner.memberName().isEmpty());
            var prefix = contexts.stream().filter(context -> context.address().partition() == Partition.TREE
                && context.address().ownerPath().equals(owner.address().ownerPath().child(SourceOwnerPath.Role.TYPE_QUALIFIER, 0))).findFirst().orElseThrow();
            assertEquals(List.of(prefixRange), prefix.origins());
            assertEquals(selection.typeOnly(), prefix.memberName().isEmpty());
          }
          var evidence = partial.coverage().validationEvidence();
          var owner = evidence.writtenInventory().contexts().stream().filter(context -> context.selectedKeyword().isPresent()).findFirst().orElseThrow();
          var wrong = selection.keyword() == SelectedKeyword.SUPER ? SelectedKeyword.THIS : SelectedKeyword.SUPER;
          var changed = new SourceContext(owner.address(), owner.feature(), owner.origins(), Optional.of(SourceContext.selectedKeywordValue(wrong)), false);
          var corrupted = replacingContext(evidence.writtenInventory(), owner, changed);
          var payload = replaceBothInventoryContexts(expandedPayload(partial), owner, changed);
          var copied = assertThrows(IllegalArgumentException.class, () -> CoverageAdmission.fromEvidence(partial.coverage().coverage(), corrupted,
              new AttributedCoverageExpectations(corrupted, evidence.attributedExpectations().projections()), evidence.outcomes(),
              evidence.unmatchedFacts(), evidence.diagnosticEmissions()));
          var binary = assertThrows(AstContractException.class, () -> AstCodec.decode(payload, partial.identity()));
          assertEquals("An original selected keyword must agree with the written terminal", copied.getMessage());
          assertEquals(copied.getMessage(), deepestCause(binary).getMessage());
        })));
  }

  @TestFactory
  Stream<DynamicTest> givenSelectedKeywords_whenInventingAnUnlocatedMember_thenCopyAndDecodeRefuseTheSlot() {
    record Selection(String keyword, String members) {}
    return Stream.of(new Selection("class", "Class<?> read(){return Example.class;}"),
        new Selection("this", "class Inner { Example read(){return Example.this;} }"),
        new Selection("super", "class Inner { String read(){return Example.super.toString();} }"))
        .map(selection -> DynamicTest.dynamicTest(selection.keyword(), () -> {
          // Arrange
          var result = referenceResult(selection.members());
          var source = result.snapshot().sourceFiles().getFirst().content();
          var spelling = "Example." + selection.keyword();
          var inventory = result.coverage().validationEvidence().writtenInventory();
          var owner = inventory.contexts().stream().filter(context -> context.address().partition() == Partition.TREE
              && context.feature().filter(feature -> feature.identifier().equals(JavaSourceKind.MEMBER_SELECT.name())).isPresent()
              && context.origins().stream().anyMatch(range -> range.startOffset() == source.indexOf(spelling)
                  && range.length() == spelling.length())).findFirst().orElseThrow();
          assertTrue(owner.memberName().isEmpty());
          var changed = new SourceContext(owner.address(), owner.feature(), owner.origins(), Optional.empty(), owner.requiresAttribution(),
              owner.declarationName(), Optional.of(new MemberNameEvidence(Optional.of("forged"), Optional.empty())));
          var copied = replacingContext(inventory, owner, changed);
          var bytes = replaceBothInventoryContexts(expandedPayload(result), owner, changed);

          // Act
          var copying = assertThrows(IllegalArgumentException.class, () -> JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile())
              .withInventoryFacts(copied, result.program(), Optional.of(result.aggregate())));
          var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, result.identity()));

          // Assert
          assertEquals("A selected keyword or type-only qualifier cannot claim an expression member name", copying.getMessage());
          assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
        }));
  }

  @Test
  void givenVerifiedSelectedMember_whenIndependentRangeIsWithheld_thenBothAdmissionsRejectTheUncorroboratedLeaf() throws IOException {
    // Arrange
    var result = referenceResult("int field; int read(){return this.field;}");
    var evidence = result.coverage().validationEvidence();
    var inventory = evidence.writtenInventory();
    var owner = inventory.contexts().stream().filter(context -> context.memberName().isPresent()).findFirst().orElseThrow();
    var slot = owner.memberName().orElseThrow();
    var changed = new SourceContext(owner.address(), owner.feature(), owner.origins(), owner.writtenValue(), owner.requiresAttribution(),
        owner.declarationName(), Optional.of(new MemberNameEvidence(slot.spelling(), Optional.empty())));
    var missingRange = replacingContext(inventory, owner, changed);
    var bytes = replaceBothInventoryContexts(expandedPayload(result), owner, changed);

    // Act
    var copy = assertThrows(IllegalArgumentException.class, () -> JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile())
        .withInventoryFacts(missingRange, result.program(), Optional.of(result.aggregate())));
    var decode = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, result.identity()));

    // Assert
    assertEquals("Member name contradicts the original parsed selection", copy.getMessage());
    assertEquals(copy.getMessage(), deepestCause(decode).getMessage());
  }

  @Test
  void givenFormalDeclarationWithRepeatedSpelling_whenTheParameterUsesItsTypeRange_thenCopiedAndBinaryAdmissionRefuseTheName() throws IOException {
    // Arrange
    var original = referenceResult("void run(Example Example) {}");
    var parameter = original.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.PARAMETER_DECLARATION).findFirst().orElseThrow();
    var leaf = parameter.requiredChild(SyntaxRole.PARAMETER_NAME);
    var typeRange = parameter.requiredChild(SyntaxRole.DECLARED_TYPE).origin().orElseThrow();
    var relocated = DeclarationNameFixture.relocated(leaf, typeRange);
    var changed = replaceExactFrame(expandedPayload(AstCodec.encode(original)), leafNodeContent(leaf), leafNodeContent(relocated));

    // Act
    var copyFailure = assertThrows(IllegalArgumentException.class, () -> {
      var aggregate = CopiedSourceTree.replacing(original, leaf, relocated);
      JavaCoverageTestSupport.capture(SourceValueCapture.capture(original), original.profile()).withFacts(original.program(), Optional.of(aggregate));
    });
    var decodeFailure = assertThrows(AstContractException.class, () -> AstCodec.decode(changed, original.identity()));

    // Assert
    assertEquals("Declaration name contradicts its grammatical identifier range", copyFailure.getMessage());
    assertEquals(copyFailure.getMessage(), deepestCause(decodeFailure).getMessage());
  }

  @TestFactory
  Stream<DynamicTest> givenIndependentFormalName_whenDisplacedOrOmitted_thenBothAdmissionBoundariesRejectIt() {
    record Header(AstProfile profile, String text, boolean projected, boolean compilerError) {}
    return Stream.of(
        new Header(AstProfile.JAVA_SOURCE_MODULE_SERVICES, "class T { void named(T T) {} void healthy() {} }", true, false),
        new Header(AstProfile.JAVA_SOURCE_MODULE_SERVICES, "class T { void broken(T T) throws Missing {} } class Healthy { void healthy() {} }", false, true),
        new Header(AstProfile.JAVA_SOURCE_BOUNDED, "class T { void healthy() { class Local { void nested(T T) {} } } }", false, false))
        .map(header -> DynamicTest.dynamicTest(header.text(), () -> {
          // Arrange
          var file = SourceFile.fromContent(capturedPath(Path.of("T.java")), header.text());
          var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
          var result = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), header.profile()).result().orElseThrow();
          var retained = AstCodec.decode(AstCodec.encode(result), result.identity());
          var captured = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile());
          var inventory = captured.inventory();
          var original = inventory.contexts().stream().filter(context -> context.declarationName().filter(name -> name.role() == SyntaxRole.PARAMETER_NAME).isPresent()).findFirst().orElseThrow();
          var slot = original.declarationName().orElseThrow();
          var typeStart = header.text().indexOf("T T");
          var typeRange = new SourceSpan(file.sourceFileKey(), typeStart, typeStart + 1);
          var nameRange = new SourceSpan(file.sourceFileKey(), typeStart + 2, typeStart + 3);
          var displaced = new DeclarationNameEvidence(slot.role(), slot.spelling(), Optional.of(typeRange));

          // Act
          assertIndependentSlotRefused(result, original, Optional.of(displaced), "Declaration name requires its unique grammatical identifier range");
          assertIndependentSlotRefused(result, original, Optional.empty(), "Missing parsed declaration name slot");

          // Assert
          assertEquals(Optional.of(nameRange), slot.origin());
          assertTrue(retained.coverage().validationEvidence().writtenInventory().contexts().contains(original));
          assertEquals(header.projected(), retained.aggregate().structuralEdges().stream().anyMatch(edge -> edge.role() == SyntaxRole.PARAMETER_NAME));
          assertTrue(retained.aggregate().nodes().stream().anyMatch(node -> node.declarationSpelling().equals(Optional.of("healthy"))));
          assertEquals(header.compilerError(), retained.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().startsWith("compiler.err.")));
          assertEquals(result.diagnostics(), retained.diagnostics());
          if (header.compilerError()) {
            assertEquals(AstCompletion.INCOMPLETE, retained.completion());
          }
        }));
  }

  @TestFactory
  Stream<DynamicTest> givenOmittedDeclarationHeaders_whenTheirUnlocatedSpellingIsSubmitted_thenOnlyCorroboratedNamesSurvive() {
    record Headers(AstProfile profile, String source, List<String> names) {}
    return Stream.of(
        new Headers(AstProfile.JAVA_SOURCE_BOUNDED, "class T { void healthy() { class Local { Local() {} void nested(T original) {} } } }", List.of("Local", "nested", "original")),
        new Headers(AstProfile.JAVA_SOURCE_MODULE_SERVICES, "class T { void nested(T original) throws Missing {} } class Healthy { void healthy() {} }", List.of("nested", "original")),
        new Headers(AstProfile.JAVA_SOURCE_BOUNDED, "class T { void healthy() { record Local(int x) { Local {} } } }", List.of("Local")))
        .map(header -> DynamicTest.dynamicTest(header.source(), () -> {
          // Arrange
          var file = SourceFile.fromContent(capturedPath(Path.of("T.java")), header.source());
          var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
          var result = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), header.profile()).result().orElseThrow();
          var captured = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile());
          var inventory = captured.inventory();
          for (var spelling : header.names()) {
            var original = inventory.contexts().stream().filter(context -> context.declarationName().flatMap(DeclarationNameEvidence::spelling).equals(Optional.of(spelling))).findFirst().orElseThrow();
            var slot = original.declarationName().orElseThrow();
            var justified = new DeclarationNameEvidence(slot.role(), Optional.of(spelling), Optional.empty());
            var substituted = new DeclarationNameEvidence(slot.role(), Optional.of("invented"), Optional.empty());
            var changed = withDeclarationSlot(original, Optional.of(justified));
            var copied = replacingContext(inventory, original, changed);
            var unknown = new DeclarationNameEvidence(slot.role(), Optional.empty(), Optional.empty());
            var erased = replacingContext(copied, changed, withDeclarationSlot(changed, Optional.of(unknown)));

            // Act
            var admitted = AstProductionAdmission.outcome(captured.withInventoryFacts(copied, result.program(), Optional.of(result.aggregate())), result.profile(), result.identity().semanticProductionRevision()).result().orElseThrow();
            var decoded = AstCodec.decode(AstCodec.encode(admitted), admitted.identity());
            assertIndependentSlotRefused(result, original, Optional.of(substituted), "Declaration name contradicts its independently captured spelling");
            var recovered = AstProductionAdmission.outcome(captured.withInventoryFacts(erased, result.program(), Optional.of(result.aggregate())), result.profile(), result.identity().semanticProductionRevision()).result().orElseThrow();
            assertIndependentSlotRefused(admitted, changed, Optional.of(unknown), "Parsed declaration name omits its independently captured spelling");

            // Assert
            assertEquals(admitted.identity(), recovered.identity());
            assertEquals(admitted.coverage(), recovered.coverage());
            assertTrue(decoded.coverage().validationEvidence().writtenInventory().contexts().contains(changed));
            assertTrue(decoded.aggregate().nodes().stream().noneMatch(node -> node.declarationSpelling().equals(Optional.of(spelling))));
            assertEquals(result.completion(), decoded.completion());
            assertEquals(result.diagnostics(), decoded.diagnostics());
          }
        }));
  }

  @TestFactory
  Stream<DynamicTest> givenOmittedConstructorHeaders_whenIndependentGettersAreUnavailable_thenOnlyTheEnclosingNameAndTokenCanJustifyASpelling() {
    record Header(String member, String declaration, boolean valid) {}
    var headers = List.of(new Header("class Local { Local() {} }", "Local()", true),
        new Header("record Local(int x) { Local {} }", "Local {}", true),
        new Header("class Local { Other() {} }", "Other()", false));
    var methodName = "MethodTree::MethodTree#getName()";
    var returnType = "MethodTree::MethodTree#getReturnType()";
    var typeName = "ClassTree::ClassTree#getSimpleName()";
    var omittedGetters = List.of(List.<String>of(), List.of(methodName), List.of(returnType), List.of(typeName),
        List.of(methodName, returnType), List.of(methodName, typeName), List.of(returnType, typeName), List.of(methodName, returnType, typeName));
    return headers.stream().flatMap(header -> omittedGetters.stream().map(omitted -> DynamicTest.dynamicTest(header.member() + " without " + omitted, () -> {
      // Arrange
      var source = "class T { void healthy() { " + header.member() + " } }";
      var file = SourceFile.fromContent(capturedPath(Path.of("T.java")), source);
      var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
      var result = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), AstProfile.JAVA_SOURCE_BOUNDED).result().orElseThrow();
      var captured = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile());
      var start = source.indexOf(header.declaration());
      var original = captured.inventory().contexts().stream().filter(context -> context.declarationName().isPresent()
          && context.origins().stream().anyMatch(origin -> origin.startOffset() == start)).findFirst().orElseThrow();
      var ownerPath = original.address().ownerPath();
      for (var getter : omitted) {
        var getterOwner = getter.equals(typeName) ? ownerPath.parent().orElseThrow() : ownerPath;
        captured = captured.withoutWrittenAccessor(new Address(file.sourceFileKey(), Partition.WRITTEN_PROPERTY, getterOwner, getter, 0));
      }
      var unknown = new DeclarationNameEvidence(SyntaxRole.EXECUTABLE_NAME, Optional.empty(), Optional.empty());
      var inventory = replacingContext(captured.inventory(), original, withDeclarationSlot(original, Optional.of(unknown)));
      var expectName = header.valid() && !omitted.contains(typeName) && !(omitted.contains(methodName) && omitted.contains(returnType));
      var expected = expectName ? Optional.of("Local") : Optional.<String>empty();

      // Act
      var supplied = captured.withInventoryFacts(inventory, result.program(), Optional.of(result.aggregate()));
      var admitted = AstProductionAdmission.outcome(supplied, result.profile(), result.identity().semanticProductionRevision()).result().orElseThrow();
      var decoded = AstCodec.decode(AstCodec.encode(admitted), admitted.identity());
      var context = decoded.coverage().validationEvidence().writtenInventory().contexts().stream()
          .filter(value -> value.address().equals(original.address())).findFirst().orElseThrow();
      var slot = context.declarationName().orElseThrow();

      // Assert
      assertEquals(expected, slot.spelling());
      assertTrue(slot.origin().isEmpty());
      assertEquals(admitted.coverage(), decoded.coverage());
      assertEquals(admitted.diagnostics(), decoded.diagnostics());
      assertTrue(decoded.aggregate().nodes().stream().anyMatch(node -> node.declarationSpelling().equals(Optional.of("healthy"))));
      assertTrue(decoded.aggregate().nodes().stream().noneMatch(node -> node.declarationSpelling().filter(List.of("Other", "Local")::contains).isPresent()));
      if (!header.valid()) {
        assertTrue(decoded.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("compiler.err.invalid.meth.decl.ret.type.req")));
      }
      for (var spelling : List.of("Local", "Other")) {
        if (expected.equals(Optional.of(spelling))) {
          assertIndependentSlotRefused(decoded, context, Optional.of(unknown), "Parsed declaration name omits its independently captured spelling");
          continue;
        }
        var range = new SourceSpan(file.sourceFileKey(), start, start + spelling.length());
        for (var location : List.of(Optional.<SourceSpan>empty(), Optional.of(range))) {
          var falseClaim = new DeclarationNameEvidence(slot.role(), Optional.of(spelling), location);
          assertIndependentSlotRefused(decoded, context, Optional.of(falseClaim), "Declaration name contradicts its independently captured spelling");
        }
      }
    })));
  }

  @Test
  void givenInvalidUnlocatedIdentifiers_whenConstructingExecutableAndFormalHeaders_thenTheValueFactoryRefusesThem() throws IOException {
    // Arrange
    var result = referenceResult("Example() {} void run(int original) {}");
    var headers = result.aggregate().nodes().stream().filter(node -> node.declarationName().isPresent()).toList();

    // Act
    var spellings = headers.stream().map(node -> node.value(SyntaxValue.NamedDeclaration.class).withUnlocatedSpelling("valid").unlocatedName()).toList();

    // Assert
    assertEquals(List.of(Optional.of("valid"), Optional.of("valid"), Optional.of("valid")), spellings);
    for (var node : headers) {
      var header = node.value(SyntaxValue.NamedDeclaration.class);
      for (var invalid : List.of("this", "bad name")) {
        assertThrows(IllegalArgumentException.class, () -> header.withUnlocatedSpelling(invalid));
        switch (header) {
          case SyntaxValue.ParameterDeclaration parameter -> assertThrows(IllegalArgumentException.class,
              () -> new ParameterDeclaration(parameter.declarationKey(), Optional.of(invalid), parameter.modifierHeader(),
                  parameter.effectiveModifiers(), parameter.annotations(), parameter.type(), parameter.varArgs()));
          case SyntaxValue.ExecutableDeclaration method -> assertThrows(IllegalArgumentException.class,
              () -> new SyntaxValue.ExecutableDeclaration(Optional.of(invalid), method.ownerKey(), method.declarationKey(), method.kind(),
                  method.modifierHeader(), method.effectiveModifiers(), method.shape(), method.attributedHeader()));
        }
      }
    }
  }

  @TestFactory
  Stream<DynamicTest> givenAFormalName_whenItsFileRoleOrdinalOrRawBoundsAreChanged_thenCopyAndDecodeRefuseTheSameConflict() throws IOException {
    // Arrange
    var result = referenceResult("void run(Example Example) {} void other(Example sibling) {}");
    var parameter = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.PARAMETER_DECLARATION && node.declarationSpelling().equals(Optional.of("Example"))).findFirst().orElseThrow();
    var leaf = parameter.requiredChild(SyntaxRole.PARAMETER_NAME);
    var origin = leaf.origin().orElseThrow();
    var other = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.PARAMETER_DECLARATION
        && node.declarationSpelling().equals(Optional.of("sibling"))).findFirst().orElseThrow();
    var envelope = expandedPayload(result);
    record Alteration(String label, SyntaxStructuralPath path, SourceSpan range) {}
    return Stream.of(
        new Alteration("file", leaf.structuralPath(), new SourceSpan("foreign-file", origin.startOffset(), origin.endOffsetExclusive())),
        new Alteration("role", parameter.structuralPath().child(SyntaxRole.METHOD_NAME, 0), origin),
        new Alteration("duplicate owner key", other.requiredChild(SyntaxRole.PARAMETER_NAME).structuralPath(), origin),
        new Alteration("ordinal", parameter.structuralPath().child(SyntaxRole.PARAMETER_NAME, 1), origin),
        new Alteration("raw bounds", leaf.structuralPath(), new SourceSpan(origin.sourceFileKey(), origin.startOffset() + 1, origin.endOffsetExclusive())))
        .map(change -> DynamicTest.dynamicTest(change.label(), () -> {
          var original = leafNodeContent(leaf);
          var changed = change.path().equals(leaf.structuralPath())
              ? replaceValueFrame(original, origin, change.range()) : replaceValueFrame(original, leaf.structuralPath(), change.path());
          var bytes = replaceExactFrame(envelope, original, changed);

          // Act
          var copying = assertThrows(IllegalArgumentException.class, () -> {
            var replacement = SyntaxNode.source(leaf.sourceFileKey(), change.path(), leaf.sourceKind(), leaf.syntaxKind(), leaf.type(), leaf.value(),
                leaf.children(), leaf.semanticReference(), change.range());
            var aggregate = CopiedSourceTree.replacing(result, leaf, replacement);
            JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile()).withFacts(result.program(), Optional.of(aggregate));
          });
          var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, result.identity()));

          // Assert
          if (change.label().equals("duplicate owner key")) {
            assertEquals("A syntax node may have only one parent: " + other.requiredChild(SyntaxRole.PARAMETER_NAME).nodeId(), copying.getMessage());
            assertEquals("Duplicate AST node key: " + other.requiredChild(SyntaxRole.PARAMETER_NAME).nodeId(), deepestCause(decoding).getMessage());
          } else {
            assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
          }
        }));
  }

  @Test
  void givenAUniqueFormalNameKeyUnderAnotherOwner_whenCopiedOrDecoded_thenTheStructuralOwnerConflictIsRejected() throws IOException {
    // Arrange
    var result = referenceResult("void run(Example a) {} void other() {}");
    var parameter = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.PARAMETER_DECLARATION).findFirst().orElseThrow();
    var leaf = parameter.requiredChild(SyntaxRole.PARAMETER_NAME);
    var other = result.aggregate().nodes().stream().filter(node -> node.declarationSpelling().equals(Optional.of("other"))).findFirst().orElseThrow();
    var path = other.structuralPath().child(SyntaxRole.PARAMETER_NAME, 0);
    var displaced = SyntaxNode.source(leaf.sourceFileKey(), path, leaf.sourceKind(), leaf.syntaxKind(), leaf.type(), leaf.value(),
        leaf.children(), leaf.semanticReference(), leaf.origin().orElseThrow());
    var values = CopiedSourceTree.replacingValues(result, leaf, displaced);
    var payload = payloadWithAggregate(result, values);

    // Act
    var copying = assertThrows(IllegalArgumentException.class, () -> AstValueAdmission.admit(values));
    var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(payload, result.identity()));

    // Assert
    assertTrue(result.aggregate().node(displaced.nodeId()).isEmpty());
    assertEquals("AST structural path disagrees with parent edge for node " + displaced.nodeId(), copying.getMessage());
    assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
  }

  @Test
  void givenAnAnnotationElement_whenItsOnlySpellingIsRemoved_thenValueConstructionAndReadmissionRejectIt() throws IOException {
    // Arrange
    var result = referenceResult("@interface A { int value(); }");
    var node = result.aggregate().nodes().stream().filter(owner -> owner.declarationSpelling().equals(Optional.of("value"))).findFirst().orElseThrow();
    var header = node.value(SyntaxValue.ExecutableDeclaration.class);
    var frame = replaceValueFrame(expandedFrame(header), Optional.of("value"), Optional.empty());
    var altered = replaceNodeValueFrame(expandedPayload(result), node, frame);

    // Act
    var construction = assertThrows(IllegalArgumentException.class, () -> new SyntaxValue.ExecutableDeclaration(Optional.empty(), header.ownerKey(),
        header.declarationKey(), header.kind(), header.modifierHeader(), header.effectiveModifiers(), header.shape(), header.attributedHeader()));
    var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(altered, result.identity()));

    // Assert
    assertEquals("An annotation element requires its declared name", construction.getMessage());
    assertEquals(construction.getMessage(), deepestCause(decoding).getMessage());
  }

  @TestFactory
  Stream<DynamicTest> givenInapplicableOwners_whenTheirParsedContextClaimsAName_thenBothAdmissionBoundariesRejectTheClaim() throws IOException {
    // Arrange
    var result = referenceResult("@interface A { int value(int illegal); } void run() { try { } catch (RuntimeException caught) { } }");
    var captured = JavaCoverageTestSupport.capture(SourceValueCapture.capture(result), result.profile());
    var inventory = captured.inventory();
    var source = result.snapshot().sourceFiles().getFirst().content();
    return Stream.of("int value", "RuntimeException caught", "int illegal").map(fragment -> DynamicTest.dynamicTest(fragment, () -> {
      var executable = fragment.equals("int value");
      var affectedKind = executable ? JavaSourceKind.METHOD : JavaSourceKind.VARIABLE;
      var original = inventory.contexts().stream().filter(context -> context.address().partition() == Partition.TREE
          && context.feature().orElseThrow().identifier().equals(affectedKind.name())
          && context.origins().stream().anyMatch(range -> range.startOffset() == source.indexOf(fragment))).findFirst().orElseThrow();
      var slot = new DeclarationNameEvidence(executable ? SyntaxRole.EXECUTABLE_NAME : SyntaxRole.PARAMETER_NAME,
          Optional.of(fragment.substring(fragment.indexOf(' ') + 1)), Optional.empty());
      var forged = new SourceContext(original.address(), original.feature(), original.origins(), original.writtenValue(), original.requiresAttribution(), Optional.of(slot));
      var contexts = inventory.contexts().stream().map(context -> context.equals(original) ? forged : context).toList();
      var altered = new SourceCoverageInventory(inventory.snapshot(), inventory.release(), inventory.contractIdentity(), contexts, inventory.writtenExpressions());
      var payload = replaceBothInventoryContexts(expandedPayload(result), original, forged);

      // Act
      var copying = assertThrows(IllegalArgumentException.class, () -> captured.withInventoryFacts(altered, result.program(), Optional.of(result.aggregate())));
      var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(payload, result.identity()));

      // Assert
      assertEquals("A declaration name cannot belong to this parsed parent", copying.getMessage());
      assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
    }));
  }

  @Test
  void givenAVerifiedFormalName_whenItsHeaderAlsoSuppliesAnUnlocatedSpelling_thenTheConflictingCopyAndPayloadAreRejected() throws IOException {
    // Arrange
    var result = referenceResult("void run(Example Example) {}");
    var parameter = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.PARAMETER_DECLARATION).findFirst().orElseThrow();
    var header = parameter.value(SyntaxValue.ParameterDeclaration.class);
    var competing = new ParameterDeclaration(header.declarationKey(), Optional.of("Other"), header.modifierHeader(), header.effectiveModifiers(),
        header.annotations(), header.type(), header.varArgs());
    var bytes = replaceNodeValueFrame(expandedPayload(result), parameter, competing);

    // Act
    var copying = assertThrows(IllegalArgumentException.class, () -> copyNode(parameter, parameter.type(), competing, parameter.children(), parameter.semanticReference()));
    var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, result.identity()));

    // Assert
    assertEquals("A verified declaration name cannot retain a second spelling", copying.getMessage());
    assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
  }

  @Test
  void givenAnUnlocatedFormalParameter_whenTheFramedCompletionIsChanged_thenTheCopiedCompleteClaimIsRejected() throws IOException {
    // Arrange
    var complete = referenceResult("void run(Example Example) {}");
    var parameter = complete.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.PARAMETER_DECLARATION).findFirst().orElseThrow();
    var partial = DeclarationNameFixture.missingProjection(complete, parameter, SpellingEvidence.PARSED_SLOT).result().orElseThrow();
    var payload = AstCodec.encode(partial);
    var changed = replaceExactFrame(payload, completionHeader(partial, AstCompletion.INCOMPLETE), completionHeader(partial, AstCompletion.COMPLETE));

    // Act
    var failure = assertThrows(AstContractException.class, () -> AstCodec.decode(changed, partial.identity()));

    // Assert
    assertEquals(AstCompletion.INCOMPLETE, partial.completion());
    assertEquals("Retained AST content or source qualification differs from its admitted identity", deepestCause(failure).getMessage());
  }


  @Test
  void givenAResolvedCallWithoutItsNameLocation_whenOnlyFramedCompletionChanges_thenReadmissionRejectsTheCompleteClaim()
      throws IOException {
    // Arrange
    var complete = referenceResult("void f() {} void run(Example obj) { obj.f(); }");
    var file = complete.snapshot().sourceFiles().getFirst();
    var start = file.content().indexOf("obj.f()");
    var partial = withoutNameRange(complete, new SourceSpan(file.sourceFileKey(), start, start + "obj.f()".length()));
    var payload = AstCodec.encode(partial);
    var inconsistent = replaceExactFrame(payload, completionHeader(partial, AstCompletion.INCOMPLETE),
        completionHeader(partial, AstCompletion.COMPLETE));

    // Act
    var read = AstCodec.decode(payload, partial.identity());
    var failure = assertThrows(AstContractException.class, () -> AstCodec.decode(inconsistent, partial.identity()));

    // Assert
    assertEquals(AstCompletion.COMPLETE, complete.completion());
    assertEquals(AstCompletion.INCOMPLETE, read.completion());
    assertEquals(partial.qualification(), read.qualification());
    assertEquals("Retained AST content or source qualification differs from its admitted identity", deepestCause(failure).getMessage());
  }

  private static byte[] completionHeader(AstResult result, AstCompletion completion) {
    var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
    writer.text(result.profile().version());
    writer.text(result.identity().semanticProductionRevision());
    writer.text(completion.name());
    return writer.toByteArray();
  }

  @Test
  void givenIgnorableCodePointsInInterpretedNames_whenPublicOrCopiedValuesAreConstructed_thenEveryNameOwnerRejectsThem() {
    // Arrange
    var span = new SourceSpan("source", 0, 2);
    var ignorable = Character.toString(0x200C);
    for (var spelling : List.of("f" + ignorable, "this" + ignorable)) {
      // Act
      var known = assertThrows(IllegalArgumentException.class, () -> new InvocationName.Unlocated(spelling));
      var verified = assertThrows(IllegalArgumentException.class, () -> new InvocationName.Verified(spelling, span));
      var leaf = assertThrows(IllegalArgumentException.class, () -> new SyntaxValue.MethodName(spelling));
      var importName = assertThrows(IllegalArgumentException.class, () -> new ImportIdentifier(spelling));
      var call = assertThrows(IllegalArgumentException.class,
          () -> new SyntaxValue.Invocation(Optional.of(spelling), InvocationForm.INSTANCE_IMPLICIT, Optional.empty()));
      // Assert
      assertEquals("Expected an interpreted Java identifier", known.getMessage());
      assertEquals(known.getMessage(), verified.getMessage());
      assertEquals(known.getMessage(), leaf.getMessage());
      assertEquals(known.getMessage(), importName.getMessage());
      assertEquals(known.getMessage(), call.getMessage());
    }
    assertThrows(IllegalArgumentException.class, () -> new InvocationName.Unlocated("this"));
    assertEquals(Optional.of("f"), new InvocationName.Unlocated("f").knownSpelling());
    assertEquals(Optional.of("F"), new InvocationName.Unlocated("F").knownSpelling());
  }

  @Test
  void givenIgnorableCharacterInCapturedSelector_whenRetainedNamesAreReadmitted_thenOnlyCanonicalSpellingIsAccepted()
      throws IOException, NoSuchAlgorithmException {
    // Arrange
    var raw = "f" + Character.toString(0x200C);
    var original = referenceResult("void f() {} void run() { " + raw + "(); }");
    var text = original.snapshot().sourceFiles().getFirst();
    var start = text.content().indexOf(raw + "()");
    var token = new SourceSpan(text.sourceFileKey(), start, start + raw.length());
    var callRange = new SourceSpan(text.sourceFileKey(), start, start + raw.length() + 2);
    var unlocated = withoutNameRange(original, callRange);
    var call = unlocated.aggregate().nodes().stream().filter(node -> node.origin().equals(Optional.of(callRange))).findFirst().orElseThrow();
    var current = unlocated.identity();
    var input = SourceValueCapture.capture(unlocated);
    var sha256 = MessageDigest.getInstance("SHA-256");
    var control = canonicalInputWithCoverage(unlocated, input, unlocated.coverage());
    assertEquals(current.canonicalContentDigest(), "ast-content:" + HexFormat.of().formatHex(sha256.digest(control)));
    var capture = AstCodec.encode(unlocated);
    // Act
    var decoded = AstCodec.decode(AstCodec.encode(original), original.identity());
    var decodedName = decoded.aggregate().nodes().stream().filter(node -> node.origin().equals(Optional.of(callRange)))
        .findFirst().orElseThrow().invocationName();
    var decodedUnlocated = AstCodec.decode(capture, current).aggregate().node(call.nodeId()).orElseThrow().invocationName();
    // Assert
    assertEquals(new InvocationName.Verified("f", token), decodedName);
    assertEquals(raw, decoded.snapshot().sourceFiles().getFirst().content().substring(start, Math.toIntExact(token.endOffsetExclusive())));
    assertEquals(new InvocationName.Unlocated("f"), decodedUnlocated);
    for (var spelling : List.of(raw, "this" + Character.toString(0x200C))) {
      // Arrange
      var writer = new CanonicalValueWriter("");
      new RetainedValueCodec(false).write(writer, call.value());
      var malformedValue = replaceValueFrame(expandedValue(writer.toByteArray(), ""), "f", spelling);
      var frame = Arrays.copyOfRange(malformedValue, Integer.BYTES, malformedValue.length);
      var fact = replacedCoverageField(referenceCoverageValue(unlocated, call.nodeId()), "unlocatedName",
          new CoverageEvidenceValue.OptionalValue(Optional.of(new CoverageEvidenceValue.Text(spelling))));
      var coverage = alteredReferenceCoverage(unlocated, call.nodeId(), call.semanticReference(), Optional.of(fact));
      var modified = canonicalInputWithCoverage(unlocated, input, coverage);
      var subject = replaceNodeValueFrame(modified, call, frame);
      var digest = "ast-content:" + HexFormat.of().formatHex(sha256.digest(subject));
      var identity = AstIdentity.fromContent(current.softwareSignature(), current.sourceModelVersion(), current.astProfileVersion(),
          current.semanticProductionRevision(), digest);
      var encoded = payloadWithAggregate(unlocated, SourceValueCapture.capture(unlocated.aggregate()), coverage);
      var envelope = replaceValueFrame(replaceNodeValueFrame(expandedPayload(encoded), call, frame), current, identity);
      // Act
      var refusal = assertThrows(AstContractException.class, () -> AstCodec.decode(envelope, identity));
      // Assert
      assertEquals("Expected an interpreted Java identifier", deepestCause(refusal).getMessage());
    }
  }

  private static byte[] canonicalInputWithCoverage(AstResult result, SyntaxAnalysisInput input, LanguageFeatureCoverageResult coverage) {
    var writer = new CanonicalValueWriter("canonical-java-source/1");
    writer.text(result.identity().sourceModelVersion());
    writer.text(result.profile().version());
    writer.text(result.identity().semanticProductionRevision());
    var codec = new RetainedValueCodec(true);
    var shape = (Fields) AstValueSchema.shape(input);
    writer.text(shape.tag());
    var components = shape.components(input, true);
    writer.count(components.size());
    for (var field : components) {
      writer.text(field.name());
      codec.write(writer, field.name().equals("languageFeatureCoverageResult") ? coverage : field.value());
    }
    return writer.toByteArray();
  }

  @TestFactory
  Stream<DynamicTest> givenUnlocatedCallWithUnchangedSource_whenCopiedSpellingOrSelectorInventoryIsSubstituted_thenAdmissionAndExactReadbackReject() {
    record Call(String expression, String memberPrefix, AstCompletion completion) {}
    var ordinary = "int f(int x) { return x; } int g() { return 1; } int use() { return ";
    var qualified = "<T> int f(int x) { return x; } int g() { return 1; } int use(Example obj) { return ";
    return Stream.of(new Call("f()", "void f() {} void run() { ", AstCompletion.COMPLETE),
        new Call("obj.<String>f()", "void run(Example obj) { ", AstCompletion.INCOMPLETE),
        new Call("f(g())", ordinary, AstCompletion.COMPLETE), new Call("f(g()", ordinary, AstCompletion.INCOMPLETE),
        new Call("obj.<String>f(g())", qualified, AstCompletion.COMPLETE), new Call("obj.<String>f(g()", qualified, AstCompletion.INCOMPLETE))
        .map(fixture -> DynamicTest.dynamicTest(fixture.expression(), () -> {
      // Arrange
      var expression = fixture.expression();
      var nested = expression.contains("g()");
      var produced = referenceResult(fixture.memberPrefix() + expression + "; }");
      var file = produced.snapshot().sourceFiles().getFirst();
      var start = file.content().lastIndexOf(expression);
      var callRange = new SourceSpan(file.sourceFileKey(), start, start + expression.length());
      var f = start + expression.indexOf("f(");
      var verifiedName = new InvocationName.Verified("f", new SourceSpan(file.sourceFileKey(), f, f + 1));
      var call = produced.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION
          && node.origin().equals(Optional.of(callRange))).findFirst().orElseThrow();
      var result = withoutNameRange(produced, callRange);
      var unlocated = result.aggregate().node(call.nodeId()).orElseThrow();
      var truthful = AstCodec.decode(AstCodec.encode(result), result.identity());
      var original = unlocated.value(SyntaxValue.Invocation.class);
      var claimed = new SyntaxValue.Invocation(Optional.of("g"), original.form(), original.semantics());
      var changed = copyNode(unlocated, unlocated.type(), claimed, unlocated.children(), unlocated.semanticReference());
      var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
      replacements.put(unlocated, changed);
      var values = withReplacedNodes(result, replacements, Set.of());
      var supplied = AstValueAdmission.admit(values);
      var neutral = replacedCoverageField(referenceCoverageValue(result, call.nodeId()), "unlocatedName",
          new CoverageEvidenceValue.OptionalValue(Optional.of(new CoverageEvidenceValue.Text("g"))));
      var coverage = alteredReferenceCoverage(result, call.nodeId(), unlocated.semanticReference(), Optional.of(neutral));
      var selectorPath = result.aggregate().writtenSourceAssociation(call.nodeId()).orElseThrow().ownerPath().child(SourceOwnerPath.Role.METHOD_SELECT, 0);
      var selector = coverage.validationEvidence().writtenInventory().contexts().stream().filter(context -> context.address().partition() == SourceContext.Partition.TREE
          && context.address().ownerPath().equals(selectorPath)).findFirst().orElseThrow();
      assertEquals(Optional.of("f"), selector.parsedMethodName());
      if (nested && fixture.completion() == AstCompletion.INCOMPLETE) {
        var diagnostics = produced.diagnostics();
        assertEquals(List.of("compiler.err.expected2"), diagnostics.stream().map(diagnostic -> diagnostic.code()).toList(), expression);
        assertEquals(List.of(new SourceSpan(file.sourceFileKey(), start + expression.length(), start + expression.length())),
            diagnostics.getFirst().origins(), expression);
      }
      for (var control : List.of(produced, AstCodec.decode(AstCodec.encode(produced), produced.identity()), result, truthful)) {
        var retained = control.aggregate().node(call.nodeId()).orElseThrow();
        var unlocatedControl = control == result || control == truthful;
        assertEquals(unlocatedControl ? AstCompletion.INCOMPLETE : fixture.completion(), control.completion(), expression);
        var retainedDiagnostics = control.diagnostics();
        var originalCount = produced.diagnostics().size();
        assertEquals(produced.diagnostics(), retainedDiagnostics.subList(0, originalCount), expression);
        if (unlocatedControl && !expression.equals("obj.<String>f()")) {
          assertEquals(originalCount + 1, retainedDiagnostics.size(), expression);
          assertEquals("frontend.missing-source-evidence", retainedDiagnostics.getLast().code(), expression);
          assertEquals(selector.origins(), retainedDiagnostics.getLast().origins(), expression);
        } else {
          assertEquals(originalCount, retainedDiagnostics.size(), expression);
        }
        assertEquals(unlocatedControl ? new InvocationName.Unlocated("f") : verifiedName, retained.invocationName(), expression);
        assertEquals(unlocatedControl ? 0 : 1, retained.children(SyntaxRole.METHOD_NAME).size(), expression);
        if (nested) {
          var argument = retained.requiredChild(SyntaxRole.ARGUMENT);
          var g = start + expression.indexOf("g()");
          assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), g, g + 3)), argument.origin(), expression);
          assertEquals(new InvocationName.Verified("g", new SourceSpan(file.sourceFileKey(), g, g + 1)), argument.invocationName(), expression);
          assertTrue(argument.requiredReference().symbolKey().orElseThrow().endsWith("#g()"), expression);
          assertTrue(retained.requiredReference().symbolKey().orElseThrow().endsWith("#f(int)"), expression);
        }
      }
      for (var independent : List.of(Optional.of("f"), Optional.of("g"), Optional.<String>empty())) {
        var expected = independent.equals(Optional.of("g")) ? "A written method name must match the terminal identifier in its captured source"
            : "A written method name must match its independently captured selector spelling";
        var evidence = replaceSelectorMeaning(coverage, selector, independent);
        var canonical = canonicalInputWithCoverage(result, SourceValueCapture.capture(result), evidence);
        var frame = new CanonicalValueWriter("");
        new RetainedValueCodec(false).write(frame, claimed);
        var subject = replaceNodeValueFrame(canonical, unlocated, Arrays.copyOfRange(frame.toByteArray(), Integer.BYTES, frame.toByteArray().length));
        var current = result.identity();
        var identity = AstIdentity.fromContent(current.softwareSignature(), current.sourceModelVersion(), current.astProfileVersion(),
            current.semanticProductionRevision(), "ast-content:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(subject)));
        var payload = replaceValueFrame(expandedPayload(payloadWithAggregate(result, values, evidence)), current, identity);
        // Act and assert
        assertAll(expression,
            () -> assertEquals(expected, assertThrows(IllegalArgumentException.class, () -> new SyntaxAnalysisInput(result.snapshot(),
                result.environment(), result.program(), Optional.of(supplied), result.diagnostics(), evidence)).getMessage()),
            () -> assertEquals(expected, deepestCause(assertThrows(AstContractException.class, () -> AstCodec.decode(payload, identity))).getMessage()));
      }
    }));
  }

  private static LanguageFeatureCoverageResult replaceSelectorMeaning(LanguageFeatureCoverageResult coverage, SourceContext selector,
      Optional<String> spelling) {
    var evidence = coverage.validationEvidence();
    var written = evidence.writtenInventory();
    var contexts = written.contexts().stream().map(context -> context.equals(selector) ? new SourceContext(context.address(), context.feature(),
        context.origins(), spelling.map(SourceContext::methodSelectorValue), false) : context).toList();
    var inventory = new SourceCoverageInventory(written.snapshot(), written.release(), written.contractIdentity(), contexts, written.writtenExpressions());
    return CoverageAdmission.fromEvidence(coverage.coverage(), inventory, new AttributedCoverageExpectations(inventory, evidence.attributedExpectations().projections()),
        evidence.outcomes(), evidence.unmatchedFacts(), evidence.diagnosticEmissions());
  }

  @TestFactory
  Stream<DynamicTest> givenAnUnlocatedQualifiedCallWithAnIncompleteTypeArgumentRange_whenBothSpellingsChange_thenTheCapturedTerminalRejectsBothPaths() {
    return Stream.of(false, true).flatMap(missingEnd -> Stream.of(false, true).map(recovered ->
        DynamicTest.dynamicTest("missing type argument " + (missingEnd ? "end" : "start") + ", recovered=" + recovered, () -> {
          // Arrange
          var expression = "self().<java.util.List<String>>named(ok()" + (recovered ? "" : ")");
          var original = referenceResult("Example self(){return this;} int ok(){return 1;} <T> int named(int n){return n;} int run(){return "
              + expression + "; }");
          var source = original.snapshot().sourceFiles().getFirst();
          var start = source.content().indexOf(expression);
          var file = source.sourceFileKey();
          var type = "java.util.List<String>";
          var typeStart = source.content().indexOf(type, start);
          var partial = JavaCoverageTestSupport.withMissingTypeArgumentEndpoint(original, new SourceSpan(file, typeStart, typeStart + type.length()), missingEnd);
          var run = partial.program().methods().stream().filter(method -> method.name().equals("run")).findFirst().orElseThrow().methodKey();
          var named = start + expression.indexOf("named");
          var ok = start + expression.indexOf("ok()");
          var unmodified = original.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION
              && node.invocationName().knownSpelling().equals(Optional.of("named"))).findFirst().orElseThrow();
          assertEquals(new InvocationName.Verified("named", new SourceSpan(file, named, named + "named".length())), unmodified.invocationName());
          assertEquals(new InvocationName.Verified("self", new SourceSpan(file, start, start + "self".length())),
              unmodified.requiredChild(SyntaxRole.RECEIVER).invocationName());
          assertEquals(new InvocationName.Verified("ok", new SourceSpan(file, ok, ok + "ok".length())),
              unmodified.requiredChild(SyntaxRole.ARGUMENT).invocationName());
          for (var control : List.of(partial, AstCodec.decode(AstCodec.encode(partial), partial.identity()))) {
            assertEquals(AstCompletion.INCOMPLETE, control.completion());
            assertEquals(partial.identity(), control.identity());
            assertEquals(partial.diagnostics(), control.diagnostics());
            assertTrue(control.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("frontend.missing-source-position")));
            assertEquals(recovered, control.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("compiler.err.expected2")));
            assertEquals(Optional.of(MethodBodyOrigin.UNAVAILABLE_SOURCE_POSITION), control.aggregate().methodBodyOrigin(run));
            var outer = control.body(run).orElseThrow().root().descendantsAndSelf().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION)
                .filter(node -> node.origin().equals(Optional.of(new SourceSpan(file, start, start + expression.length())))).findFirst().orElseThrow();
            assertEquals(new InvocationName.Unlocated("named"), outer.invocationName());
            assertTrue(outer.children(SyntaxRole.METHOD_NAME).isEmpty());
            assertTrue(outer.requiredReference().symbolKey().orElseThrow().endsWith("#named(int)"));
            var receiver = outer.requiredChild(SyntaxRole.RECEIVER);
            assertEquals(new InvocationName.Unlocated("self"), receiver.invocationName());
            assertEquals(Optional.of(new SourceSpan(file, start, start + "self()".length())), receiver.origin());
            assertTrue(receiver.requiredReference().symbolKey().orElseThrow().endsWith("#self()"));
            var argument = outer.requiredChild(SyntaxRole.ARGUMENT);
            assertEquals(new InvocationName.Unlocated("ok"), argument.invocationName());
            assertEquals(Optional.of(new SourceSpan(file, ok, ok + "ok()".length())), argument.origin());
            assertTrue(argument.requiredReference().symbolKey().orElseThrow().endsWith("#ok()"));
          }
          var trees = partial.coverage().validationEvidence().writtenInventory().contexts().stream()
              .filter(context -> context.address().partition() == SourceContext.Partition.TREE).toList();
          var selector = trees.stream().filter(context -> context.parsedMethodName().equals(Optional.of("named"))).findFirst().orElseThrow();
          var callPath = selector.address().ownerPath().parent().orElseThrow();
          var typePath = callPath.child(SourceOwnerPath.Role.TYPE_ARGUMENT, 0);
          assertEquals(List.of(new SourceSpan(file, start, named + "named".length())), selector.origins());
          assertEquals('(', source.content().charAt(named + "named".length()));
          var typeTree = trees.stream().filter(context -> context.address().ownerPath().equals(typePath)).findFirst().orElseThrow();
          assertEquals("PARAMETERIZED_TYPE", typeTree.feature().orElseThrow().identifier());
          assertTrue(typeTree.origins().isEmpty());
          var receiverSelector = selector.address().ownerPath().child(SourceOwnerPath.Role.TYPE_QUALIFIER, 0).child(SourceOwnerPath.Role.METHOD_SELECT, 0);
          var argumentSelector = callPath.child(SourceOwnerPath.Role.ARGUMENT, 0).child(SourceOwnerPath.Role.METHOD_SELECT, 0);
          assertEquals(List.of(new SourceSpan(file, start, start + "self".length())),
              trees.stream().filter(context -> context.address().ownerPath().equals(receiverSelector)).findFirst().orElseThrow().origins());
          assertEquals(List.of(new SourceSpan(file, ok, ok + "ok".length())),
              trees.stream().filter(context -> context.address().ownerPath().equals(argumentSelector)).findFirst().orElseThrow().origins());
          var call = partial.body(run).orElseThrow().root().descendantsAndSelf().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION
              && node.invocationName().equals(new InvocationName.Unlocated("named"))).findFirst().orElseThrow();
          // Act and assert
          assertSubstitutedAuxiliaryNameRejected(partial, call, selector, "other");
        })));
  }

  @TestFactory
  Stream<DynamicTest> givenNestedInvocationsWithAnUnlocatedFirstArgument_whenTheOuterClosingParenthesisIsMissing_thenEachSelectorKeepsItsOwnName() {
    record Selectors(String outer, String inner) {}
    var forms = List.of(new Selectors("obj.outer", "obj.inner"), new Selectors("outer", "obj.inner"),
        new Selectors("obj.<String>outer", "inner"));
    return forms.stream().flatMap(form -> Stream.of(false, true).flatMap(missingEnd -> Stream.of(false, true).map(recovered -> {
      var expression = form.outer() + "(" + form.inner() + "()" + (recovered ? "" : ")");
      return DynamicTest.dynamicTest(expression + ", first argument missing " + (missingEnd ? "end" : "start"), () -> {
        // Arrange
        var generic = form.outer().contains("<") ? "<T> " : "";
        var text = "class Example { int inner(){return 1;} " + generic + "int outer(int n){return n;} int run(Example obj){return " + expression + ";} }";
        var file = SourceFile.fromContent(capturedPath(Path.of("Example.java")), text);
        var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
        var original = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
            AstProfile.JAVA_SOURCE_MODULE_SERVICES).result().orElseThrow();
        var start = text.indexOf(expression);
        var outerEnd = start + form.outer().length();
        var innerStart = outerEnd + 1;
        var innerEnd = innerStart + form.inner().length();
        var fileKey = file.sourceFileKey();
        var callRange = new SourceSpan(fileKey, start, start + expression.length());
        var argumentRange = new SourceSpan(fileKey, innerStart, innerEnd + "()".length());
        var run = original.program().methods().stream().filter(method -> method.name().equals("run")).findFirst().orElseThrow().methodKey();
        var partial = JavaCoverageTestSupport.withMissingInvocationEndpoint(original, argumentRange, missingEnd);
        var trees = partial.coverage().validationEvidence().writtenInventory().contexts().stream()
            .filter(context -> context.address().partition() == Partition.TREE).toList();
        var outerSelector = trees.stream().filter(context -> context.parsedMethodName().equals(Optional.of("outer"))).findFirst().orElseThrow();
        var argumentPath = outerSelector.address().ownerPath().parent().orElseThrow().child(SourceOwnerPath.Role.ARGUMENT, 0);
        var argument = trees.stream().filter(context -> context.address().ownerPath().equals(argumentPath)).findFirst().orElseThrow();
        var innerSelector = trees.stream().filter(context -> context.address().ownerPath().equals(argumentPath.child(SourceOwnerPath.Role.METHOD_SELECT, 0)))
            .findFirst().orElseThrow();
        // Act
        var copied = AstResultAdmission.admit(SourceValueCapture.capture(partial), partial.profile(), partial.identity().semanticProductionRevision());
        var decoded = AstCodec.decode(AstCodec.encode(partial), partial.identity());
        // Assert
        assertEquals(List.of(new SourceSpan(fileKey, start, outerEnd)), outerSelector.origins());
        assertEquals(Optional.of("inner"), innerSelector.parsedMethodName());
        assertEquals(List.of(new SourceSpan(fileKey, innerStart, innerEnd)), innerSelector.origins());
        assertEquals("METHOD_INVOCATION", argument.feature().orElseThrow().identifier());
        assertEquals(List.of(), argument.origins());
        for (var control : List.of(partial, copied, decoded)) {
          assertEquals(AstCompletion.INCOMPLETE, control.completion());
          assertEquals(partial.identity(), control.identity());
          assertEquals(partial.diagnostics(), control.diagnostics());
          var diagnostics = control.diagnostics().stream().map(diagnostic -> diagnostic.code()).toList();
          assertEquals(recovered ? List.of("compiler.err.expected2", "frontend.missing-source-position") : List.of("frontend.missing-source-position"),
              diagnostics.subList(0, recovered ? 2 : 1));
          assertEquals(recovered ? 1 : 0, diagnostics.stream().filter(code -> code.startsWith("compiler.")).count());
          if (recovered) {
            assertEquals(List.of(new SourceSpan(fileKey, callRange.endOffsetExclusive(), callRange.endOffsetExclusive())), control.diagnostics().getFirst().origins());
          }
          assertEquals(Optional.of(MethodBodyOrigin.UNAVAILABLE_SOURCE_POSITION), control.aggregate().methodBodyOrigin(run));
          var outer = control.body(run).orElseThrow().root().descendantsAndSelf().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION
              && node.origin().equals(Optional.of(callRange))).findFirst().orElseThrow();
          var inner = outer.requiredChild(SyntaxRole.ARGUMENT);
          assertEquals(new InvocationName.Unlocated("outer"), outer.invocationName());
          assertEquals(new InvocationName.Unlocated("inner"), inner.invocationName());
          assertEquals(Optional.empty(), inner.origin());
          assertTrue(outer.requiredReference().symbolKey().orElseThrow().endsWith("#outer(int)"));
          assertTrue(inner.requiredReference().symbolKey().orElseThrow().endsWith("#inner()"));
        }
        var outer = partial.body(run).orElseThrow().root().descendantsAndSelf().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION
            && node.origin().equals(Optional.of(callRange))).findFirst().orElseThrow();
        assertSubstitutedAuxiliaryNameRejected(partial, outer, outerSelector, "inner");
      });
    })));
  }

  private static void assertSubstitutedAuxiliaryNameRejected(AstResult partial, SyntaxNode call, SourceContext selector, String spelling)
      throws NoSuchAlgorithmException {
    var value = call.value(SyntaxValue.Invocation.class);
    var changed = new SyntaxValue.Invocation(Optional.of(spelling), value.form(), value.semantics());
    var replacement = copyNode(call, call.type(), changed, call.children(), call.semanticReference());
    var copiedValues = withReplacedNodes(partial, new IdentityHashMap<>(Map.of(call, replacement)), Set.of());
    var copied = AstValueAdmission.admit(copiedValues);
    var coverage = replaceSelectorMeaning(partial.coverage(), selector, Optional.of(spelling));
    var envelope = exactEnvelope(partial, copiedValues, coverage);
    var expected = "A written method name must match the terminal identifier in its captured source";
    assertNotEquals(partial.identity(), envelope.identity());
    assertAll(
        () -> assertEquals(expected, assertThrows(IllegalArgumentException.class, () -> new SyntaxAnalysisInput(partial.snapshot(), partial.environment(),
            partial.program(), Optional.of(copied), partial.diagnostics(), coverage)).getMessage()),
        () -> assertEquals(expected, deepestCause(assertThrows(AstContractException.class, envelope::decode)).getMessage()));
  }

  @Test
  void givenOriginalNamedCallsInAnAuxiliaryConstructor_whenCopiedSpellingsTradePlaces_thenSourceAndExactReadbackReject()
      throws IOException, NoSuchAlgorithmException {
    // Arrange
    var file = SourceFile.fromContent(capturedPath(Path.of("Example.java")), "class Example { Example() { f(); g(); } void f() {} void g() {} }");
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
    var result = JavaCoverageTestSupport.withUnavailableBody(snapshot, AstProfile.JAVA_SOURCE_MODULE_SERVICES, "<init>");
    var key = result.program().methods().stream().filter(method -> method.constructor()).findFirst().orElseThrow().methodKey();
    var roundtrip = AstCodec.decode(AstCodec.encode(result), result.identity());
    var calls = result.body(key).orElseThrow().root().descendantsAndSelf().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION).toList();
    var decoded = roundtrip.body(key).orElseThrow().root().descendantsAndSelf().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION).toList();
    var input = SourceValueCapture.capture(result);
    var canonical = canonicalInputWithCoverage(result, input, result.coverage());
    var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
    assertEquals(MethodBodyOrigin.UNAVAILABLE_SOURCE_POSITION, roundtrip.aggregate().methodBodyOrigin(key).orElseThrow());
    assertEquals(AstCompletion.INCOMPLETE, roundtrip.completion());
    assertEquals(List.of(InvocationName.Inapplicable.INSTANCE, new InvocationName.Unlocated("f"), new InvocationName.Unlocated("g")),
        decoded.stream().map(SyntaxNode::invocationName).toList());
    for (var position = 1; position <= 2; position++) {
      var call = calls.get(position);
      var other = calls.get(3 - position).invocationName().knownSpelling();
      var original = call.value(SyntaxValue.Invocation.class);
      var changed = new SyntaxValue.Invocation(other, original.form(), original.semantics());
      replacements.put(call, copyNode(call, call.type(), changed, call.children(), call.semanticReference()));
      canonical = replaceNodeValueFrame(canonical, call, changed);
    }
    var values = withReplacedNodes(result, replacements, Set.of());
    var aggregate = AstValueAdmission.admit(values);
    var current = result.identity();
    var identity = AstIdentity.fromContent(current.softwareSignature(), current.sourceModelVersion(), current.astProfileVersion(),
        current.semanticProductionRevision(), "ast-content:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical)));
    var envelope = replaceValueFrame(expandedPayload(payloadWithAggregate(result, values)), current, identity);

    // Act
    var admission = assertThrows(IllegalArgumentException.class, () -> new SyntaxAnalysisInput(snapshot, result.environment(), result.program(),
        Optional.of(aggregate), result.diagnostics(), result.coverage()));
    var binary = assertThrows(AstContractException.class, () -> AstCodec.decode(envelope, identity));

    // Assert
    assertEquals("A written method name must match its independently captured selector spelling", admission.getMessage());
    assertEquals(admission.getMessage(), deepestCause(binary).getMessage());
  }

  @TestFactory
  Stream<DynamicTest> givenAKnownSelectorWithoutAPublishedRange_whenTheCallOmitsItsName_thenSourceAndExactReadbackRejectTheOmission() {
    return Stream.of(MethodBodyOrigin.SOURCE_AST, MethodBodyOrigin.UNAVAILABLE_SOURCE_POSITION).flatMap(origin ->
        Stream.of(true, false).map(retainInventoryName -> DynamicTest.dynamicTest(origin + " with inventory spelling " + retainInventoryName, () -> {
          // Arrange
          var original = referenceResult("Example() { sum(3, 5); } int sum(int a, int b) { return a + b; }");
          var located = namedCalls(original, "sum").getFirst();
          var result = origin == MethodBodyOrigin.SOURCE_AST ? withoutNameRange(original, located.origin().orElseThrow())
              : JavaCoverageTestSupport.withUnavailableBody(original.snapshot(), AstProfile.JAVA_SOURCE_MODULE_SERVICES, "<init>");
          var scope = result.program().methods().stream().filter(method -> method.constructor()).findFirst().orElseThrow().methodKey();
          var call = result.body(scope).orElseThrow().root().descendantsAndSelf().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION
              && node.invocationName().equals(new InvocationName.Unlocated("sum"))).findFirst().orElseThrow();
          var invocation = call.value(SyntaxValue.Invocation.class);
          var omitted = new SyntaxValue.Invocation(Optional.empty(), invocation.form(), invocation.semantics());
          var changed = copyNode(call, call.type(), omitted, call.children(), call.semanticReference());
          var values = withReplacedNodes(result, new IdentityHashMap<>(Map.of(call, changed)), Set.of());
          var aggregate = AstValueAdmission.admit(values);
          var coverage = result.coverage();
          if (origin == MethodBodyOrigin.SOURCE_AST) {
            var neutral = replacedCoverageField(referenceCoverageValue(result, call.nodeId()), "unlocatedName",
                new CoverageEvidenceValue.OptionalValue(Optional.empty()));
            coverage = alteredReferenceCoverage(result, call.nodeId(), call.semanticReference(), Optional.of(neutral));
          }
          var selector = coverage.validationEvidence().writtenInventory().contexts().stream()
              .filter(context -> context.parsedMethodName().equals(Optional.of("sum"))).findFirst().orElseThrow();
          var evidence = retainInventoryName ? coverage : replaceSelectorMeaning(coverage, selector, Optional.empty());
          var exact = exactEnvelope(result, values, evidence);
          var expected = "An invocation must retain its independently known method name";
          // Act and assert
          assertEquals(origin, result.aggregate().methodBodyOrigin(scope).orElseThrow());
          assertEquals(InvocationName.Unknown.INSTANCE, changed.invocationName());
          assertTrue(changed.requiredReference().symbolKey().orElseThrow().endsWith("#sum(int,int)"));
          assertNotEquals(result.identity(), exact.identity());
          assertAll(
              () -> assertEquals(expected, assertThrows(IllegalArgumentException.class, () -> new SyntaxAnalysisInput(result.snapshot(), result.environment(),
                  result.program(), Optional.of(aggregate), result.diagnostics(), evidence)).getMessage()),
              () -> assertEquals(expected, deepestCause(assertThrows(AstContractException.class, exact::decode)).getMessage()));
        })));
  }

  @Test
  void givenVerifiedCallName_whenAnotherSpellingOrAConstructorFormIsSupplied_thenCopyAndBinaryAdmissionRejectBoth()
      throws IOException, NoSuchAlgorithmException {
    // Arrange
    var result = referenceResult("void f() {} void run() { f(); }");
    var call = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION
        && node.invocationName().knownSpelling().equals(Optional.of("f"))).findFirst().orElseThrow();
    var value = call.value(SyntaxValue.Invocation.class);
    var control = exactEnvelope(result, SourceValueCapture.capture(result.aggregate()));
    assertEquals(result.identity(), control.identity());
    assertArrayEquals(AstCodec.encode(result), control.bytes());
    var cases = Map.of(new SyntaxValue.Invocation(Optional.of("f"), value.form(), value.semantics()),
        "A verified method name cannot coexist with an unlocated spelling",
        new SyntaxValue.Invocation(Optional.empty(), InvocationForm.THIS_CONSTRUCTOR, Optional.empty()),
        "Syntax role METHOD_NAME has invalid cardinality for its parent kind");
    for (var entry : cases.entrySet()) {
      var subject = exactEnvelope(result, bytes -> replaceNodeValueFrame(bytes, call, entry.getKey()));
      // Act
      var direct = assertThrows(IllegalArgumentException.class,
          () -> copyNode(call, call.type(), entry.getKey(), call.children(), call.semanticReference()));
      var binary = assertThrows(AstContractException.class, subject::decode);
      // Assert
      assertNotEquals(result.identity(), subject.identity());
      assertEquals(entry.getValue(), direct.getMessage());
      assertEquals(direct.getMessage(), deepestCause(binary).getMessage());
    }
  }

  @Test
  void givenVerifiedCallName_whenItsRangeIsEmptyForeignOrOutsideTheCall_thenCopyAndBinaryAdmissionRejectEachRange()
      throws IOException, NoSuchAlgorithmException {
    // Arrange
    var result = referenceResult("void f() {} void run() { f(); }");
    var leaf = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.METHOD_NAME).findFirst().orElseThrow();
    var call = result.aggregate().nodes().stream().filter(node -> node.children(SyntaxRole.METHOD_NAME).contains(leaf)).findFirst().orElseThrow();
    var range = leaf.origin().orElseThrow();
    var cases = Map.of(new SourceSpan(range.sourceFileKey(), range.startOffset(), range.startOffset()),
        "A method name requires a nonempty written range at method-name position zero",
        new SourceSpan("another-file", range.startOffset(), range.endOffsetExclusive()), "Syntax source range must belong to the node's source file",
        new SourceSpan(range.sourceFileKey(), 0, 1), "A method name must belong to its exact written call and range");
    for (var entry : cases.entrySet()) {
      var subject = exactEnvelope(result, bytes -> replaceExactFrame(bytes, leafFields(leaf, range), leafFields(leaf, entry.getKey())));
      // Act
      var direct = assertThrows(IllegalArgumentException.class, () -> {
        var changed = SyntaxNode.source(leaf.sourceFileKey(), leaf.structuralPath(), leaf.sourceKind(), leaf.syntaxKind(), leaf.type(),
            leaf.value(), leaf.children(), leaf.semanticReference(), entry.getKey());
        copyNode(call, call.type(), call.value(), List.of(new SyntaxChild(SyntaxRole.METHOD_NAME, 0, changed)), call.semanticReference());
      });
      var binary = assertThrows(AstContractException.class, subject::decode);
      // Assert
      assertNotEquals(result.identity(), subject.identity());
      assertEquals(entry.getValue(), direct.getMessage());
      assertEquals(direct.getMessage(), deepestCause(binary).getMessage());
    }
  }

  @Test
  void givenOneVerifiedCallName_whenItsLeafIsAttachedTwice_thenCopyAndBinaryAdmissionRejectTheSecondEdge() throws IOException, NoSuchAlgorithmException {
    // Arrange
    var result = referenceResult("void f() {} void run() { f(); }");
    var call = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION
        && node.invocationName().knownSpelling().equals(Optional.of("f"))).findFirst().orElseThrow();
    var leaf = call.requiredChild(SyntaxRole.METHOD_NAME);
    var second = new SyntaxChild(SyntaxRole.METHOD_NAME, 1, leaf);
    var leafFrame = leafFields(leaf, leaf.origin().orElseThrow());
    var subject = exactEnvelope(result, bytes -> {
      var leafOffset = uniqueFrameOffset(bytes, leafFrame);
      var leafOrdinal = ByteBuffer.wrap(bytes).getInt(leafOffset - Integer.BYTES);
      return replaceExactFrame(bytes, callNameChildren(call, leafFrame, leafOrdinal, false), callNameChildren(call, leafFrame, leafOrdinal, true));
    });
    // Act
    var direct = assertThrows(IllegalArgumentException.class, () -> copyNode(call, call.type(), call.value(),
        List.of(call.children().getFirst(), second), call.semanticReference()));
    var binary = assertThrows(AstContractException.class, subject::decode);
    // Assert
    assertNotEquals(result.identity(), subject.identity());
    assertEquals("Syntax role METHOD_NAME has invalid cardinality for its parent kind", direct.getMessage());
    assertEquals(direct.getMessage(), deepestCause(binary).getMessage());
  }

  private static byte[] leafFields(SyntaxNode leaf, SourceSpan range) {
    var writer = new CanonicalValueWriter("");
    var codec = new RetainedValueCodec(false);
    var fields = ((Fields) AstValueSchema.shape(leaf)).components(leaf, false);
    writer.count(fields.size());
    for (var field : fields) {
      writer.text(field.name());
      codec.write(writer, field.name().equals("origin") ? Optional.of(range) : field.value());
    }
    return Arrays.copyOfRange(writer.toByteArray(), Integer.BYTES, writer.toByteArray().length);
  }

  private static byte[] callNameChildren(SyntaxNode call, byte[] leafFields, int ordinal, boolean duplicate) {
    var writer = new CanonicalValueWriter("");
    var codec = new RetainedValueCodec(false);
    writeNodePrefix(writer, codec, call);
    writer.text("type");
    codec.write(writer, call.type());
    writer.text("value");
    codec.write(writer, call.value());
    writer.text("children");
    writer.text("list");
    writer.count(duplicate ? 2 : 1);
    var bytes = new ByteArrayOutputStream();
    bytes.writeBytes(Arrays.copyOfRange(writer.toByteArray(), Integer.BYTES, writer.toByteArray().length));
    bytes.writeBytes(callNameEdge(0, "source-node", ordinal));
    bytes.writeBytes(leafFields);
    if (duplicate) {
      bytes.writeBytes(callNameEdge(1, "source-node-reference", ordinal));
    }
    return bytes.toByteArray();
  }

  private static byte[] callNameEdge(int position, String nodeTag, int ordinal) {
    var writer = new CanonicalValueWriter("");
    var codec = new RetainedValueCodec(false);
    writer.text("syntax-child");
    writer.count(3);
    writer.text("role");
    codec.write(writer, SyntaxRole.METHOD_NAME);
    writer.text("position");
    codec.write(writer, position);
    writer.text("node");
    writer.text(nodeTag);
    writer.integer(ordinal);
    return Arrays.copyOfRange(writer.toByteArray(), Integer.BYTES, writer.toByteArray().length);
  }

  @Test
  void givenRetainedAnnotationInInitializerBlock_whenReconstructedWithoutDirectSource_thenTheSharedCategoryRejectsPlacement() {
    for (var kind : List.of(SyntaxKind.BLOCK, SyntaxKind.STATIC_INITIALIZER_BLOCK, SyntaxKind.INSTANCE_INITIALIZER_BLOCK)) {
      // Arrange
      var path = SyntaxStructuralPath.sourceFileRoot();
      var leaf = SyntaxNode.withoutDirectSource("source", path.child(SyntaxRole.STATEMENT, 0), JavaSourceKind.EMPTY_STATEMENT,
          SyntaxKind.EMPTY, SyntaxType.NotApplicable.INSTANCE, SyntaxValue.None.INSTANCE, List.of(), Optional.empty());
      var block = SyntaxNode.withoutDirectSource("source", path, JavaSourceKind.BLOCK, kind, SyntaxType.NotApplicable.INSTANCE,
          SyntaxValue.None.INSTANCE, List.of(new SyntaxChild(SyntaxRole.STATEMENT, 0, leaf)), Optional.empty());
      var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
      new RetainedValueCodec(false).write(writer, block);
      var malformed = StatementBranchFixture.withDeclaration(expandedValue(writer.toByteArray(), AstCodec.FORMAT_VERSION), AstCodec.FORMAT_VERSION, leaf,
          JavaSourceKind.ANNOTATION_TYPE, false);
      // Act
      var failure = assertThrows(IllegalArgumentException.class,
          () -> new RetainedValueCodec(false).read(new CanonicalValueReader(malformed, AstCodec.FORMAT_VERSION)));
      // Assert
      assertTrue(deepestCause(failure).getMessage().contains("child category"), failure.toString());
    }
  }

  @TestFactory
  Stream<DynamicTest> givenBoundedAndExpandedBranches_whenDeclarationsReplaceLeafBodies_thenReconstructionRejectsTheCategory() {
    return Stream.of(AstProfile.JAVA_SOURCE_BOUNDED, AstProfile.JAVA_SOURCE_MODULE_SERVICES).flatMap(profile -> Stream.of(SyntaxRole.THEN_BRANCH, SyntaxRole.ELSE_BRANCH)
        .map(role -> DynamicTest.dynamicTest("given" + profile.version() + role
            + "_whenLeafIsReplacedByDeclaration_thenReconstructionRejectsCategory", () -> {
          // Arrange
          var original = StatementBranchFixture.produce(directory, profile).result().orElseThrow();
          var bytes = AstCodec.encode(original);
          var leaf = StatementBranchFixture.branch(AstOutcome.available(original), role);
          // Act
          var decoded = AstCodec.decode(bytes, original.identity());
          // Assert
          assertEquals(original.identity(), decoded.identity());
          assertEquals(original.completion(), decoded.completion());
          assertEquals(original.aggregate(), decoded.aggregate());
          assertArrayEquals(bytes, AstCodec.encode(decoded));
          for (var kind : StatementBranchFixture.DECLARATIONS) {
            for (var unsupported : List.of(false, true)) {
              // Arrange
              var malformed = StatementBranchFixture.withDeclaration(original, leaf, kind, unsupported);
              // Act
              var failure = assertThrows(AstContractException.class, () -> AstCodec.decode(malformed, original.identity()));
              // Assert
              assertTrue(deepestCause(failure).getMessage().contains("child category"), kind + " " + unsupported + " " + failure);
              assertInstanceOf(IllegalArgumentException.class, deepestCause(failure));
            }
          }
        })));
  }

  @TestFactory
  Stream<DynamicTest> givenVoidAtAnyArrayDepth_whenCopiedOrDecoded_thenValueComponentsRejectWhileDirectVoidResultsRemainLegal() {
    return IntStream.rangeClosed(1, 2).boxed().flatMap(depth -> Stream.of("parameter", "return").map(part -> DynamicTest.dynamicTest(depth + " " + part, () -> {
      // Arrange
      JavaTypeStructure component = new JavaTypeStructure.Primitive(JavaTypeCategory.INT);
      for (var index = 0; index < depth; index++) component = new JavaTypeStructure.Array(component);
      var array = new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.ARRAY, "int" + "[]".repeat(depth), "int" + "[]".repeat(depth)), component);
      var voidType = new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.VOID, "void", "void"), new JavaTypeStructure.Primitive(JavaTypeCategory.VOID));
      var erasure = new JavaExecutableErasure(part.equals("parameter") ? List.of(array) : List.of(), part.equals("return") ? array : voidType);
      var signature = new JavaTypeStructure.Executable(List.of(), part.equals("parameter") ? List.of(SyntaxType.Unresolved.INSTANCE) : List.of(),
          part.equals("return") ? SyntaxType.Unresolved.INSTANCE : voidType, Optional.empty(), List.of(), erasure);
      var codec = new RetainedValueCodec(false);
      var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
      codec.write(writer, signature);
      var malformed = replaceValueFrame(expandedValue(writer.toByteArray(), AstCodec.FORMAT_VERSION), new JavaTypeStructure.Primitive(JavaTypeCategory.INT), new JavaTypeStructure.Primitive(JavaTypeCategory.VOID));
      // Act
      var copying = assertThrows(IllegalArgumentException.class, () -> new JavaTypeStructure.Array(new JavaTypeStructure.Primitive(JavaTypeCategory.VOID)));
      var decoding = assertThrows(IllegalArgumentException.class, () -> codec.read(new CanonicalValueReader(malformed, AstCodec.FORMAT_VERSION)));
      var matching = codec.read(new CanonicalValueReader(writer.toByteArray(), AstCodec.FORMAT_VERSION));
      // Assert
      assertEquals("Void cannot be a value-type component", copying.getMessage());
      assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
      assertEquals(signature, matching);
      assertTrue(new JavaExecutableErasure(List.of(), voidType).isComplete());
    })));
  }

  @TestFactory
  Stream<DynamicTest> givenUnattributedNominalArrayLeaves_whenSelectedDimensionsChange_thenPublicAndClosedBoundariesReject() {
    return Stream.of(new WrittenErasureCase("String[]", "String[][]"), new WrittenErasureCase("java.lang.String[][]", "java.lang.String[]"),
        new WrittenErasureCase("String @Mark []", "String @Mark [][]"))
        .flatMap(variant -> Stream.of("return", "constructor").flatMap(part -> Stream.of(false, true).map(identityOnly -> DynamicTest.dynamicTest(variant + " " + part + " identity-only=" + identityOnly, () -> {
          // Arrange
          var annotations = "@java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE) @interface Mark {} ";
          var original = referenceResult(annotations + arrayReferenceMember(variant.written(), part));
          var other = referenceResult(annotations + arrayReferenceMember(variant.contrasting(), part));
          var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
          var removed = new HashSet<String>();
          var node = referenceNode(original);
          var written = part.equals("constructor") ? node.requiredChild(SyntaxRole.QUALIFIER) : selectedDeclaration(original).requiredChild(SyntaxRole.RETURN_TYPE);
          unavailableNominalTypes(written, replacements, removed);
          var children = node.children().stream().map(child -> new SyntaxChild(child.role(), child.position(), replaceNode(child.node(), replacements))).toList();
          replacements.put(node, copyNode(node, node.type(), partialArraySelection(node.value(SyntaxValue.MemberReference.class), part, identityOnly), children, node.semanticReference()));
          var positive = reconciledResult(original, AstValueAdmission.admit(withReplacedNodes(original, replacements, removed)));
          var otherValue = referenceNode(other).value(SyntaxValue.MemberReference.class);
          var wrongSelected = partialArraySelection(otherValue, part, identityOnly).selectedType();
          var positiveNode = referenceNode(positive);
          var value = positiveNode.value(SyntaxValue.MemberReference.class);
          var wrong = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(), wrongSelected, value.selection(), value.staticMember());
          var neutral = referenceCoverageValue(positive, positiveNode.nodeId());
          var otherReplacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
          var otherNode = referenceNode(other);
          var otherPartial = partialArraySelection(otherValue, part, identityOnly);
          otherReplacements.put(otherNode, copyNode(otherNode, otherNode.type(), otherPartial, otherNode.children(), otherNode.semanticReference()));
          var otherPositive = reconciledResult(other, AstValueAdmission.admit(withReplacedNodes(other, otherReplacements, Set.of())));
          var selectedProjection = coverageField(referenceCoverageValue(otherPositive, referenceNode(otherPositive).nodeId()), "selectedType");
          var coverage = alteredReferenceCoverage(positive, positiveNode.nodeId(), positiveNode.semanticReference(), Optional.of(replacedCoverageField(neutral, "selectedType", selectedProjection)));
          var codec = new RetainedValueCodec(false);
          var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
          codec.write(writer, positiveNode);
          var malformedNode = replaceNodeValueFrame(expandedValue(writer.toByteArray(), AstCodec.FORMAT_VERSION), positiveNode, wrong);
          var values = SourceValueCapture.capture(positive.aggregate());
          var malformed = replaceNodeValueFrame(expandedPayload(payloadWithAggregate(positive, values, coverage)), positiveNode, wrong);
          // Act
          IllegalArgumentException copying;
          if (part.equals("constructor")) {
            copying = assertThrows(IllegalArgumentException.class, () -> copyNode(positiveNode, positiveNode.type(), wrong, positiveNode.children(), positiveNode.semanticReference()));
            var decoding = assertThrows(IllegalArgumentException.class, () -> codec.read(new CanonicalValueReader(malformedNode, AstCodec.FORMAT_VERSION)));
            assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
          } else {
            var changed = copyNode(positiveNode, positiveNode.type(), wrong, positiveNode.children(), positiveNode.semanticReference());
            copying = assertThrows(IllegalArgumentException.class, () -> AstValueAdmission.admit(withReplacedNodes(positive,
                new IdentityHashMap<>(Map.of(positiveNode, changed)), Set.of())));
          }
          var envelope = assertThrows(AstContractException.class, () -> AstCodec.decode(malformed, positive.identity()));
          var matching = AstCodec.decode(AstCodec.encode(positive), positive.identity());
          // Assert
          assertEquals(part.equals("constructor") ? "A selected type must agree with its known written components" : "A selected erasure must agree with its known written type form", copying.getMessage());
          assertEquals(copying.getMessage(), deepestCause(envelope).getMessage());
          assertEquals(AstCompletion.INCOMPLETE, matching.completion());
          assertEquals(positive.aggregate(), matching.aggregate());
          assertEquals(original.program(), positive.program());
          assertEquals(SyntaxType.Unresolved.INSTANCE, matching.aggregate().node(written.nodeId()).orElseThrow().type());
          assertTrue(removed.stream().allMatch(key -> matching.aggregate().node(key).orElseThrow().semanticReference().isEmpty()));
        }))));
  }

  private static SyntaxValue.MemberReference partialArraySelection(SyntaxValue.MemberReference value, String part, boolean identityOnly) {
    SyntaxType selectedType = value.selectedType();
    if (part.equals("constructor")) {
      if (identityOnly) selectedType = new SyntaxType.StructureUnavailable(selectedType.knownIdentity().orElseThrow());
    } else {
      var selected = (SyntaxType.Resolved) selectedType;
      var signature = (JavaTypeStructure.Executable) selected.structure().orElseThrow();
      var raw = signature.erasure().returnType();
      var partialRaw = identityOnly ? new SyntaxType.StructureUnavailable(raw.knownIdentity().orElseThrow()) : raw;
      var partial = new JavaTypeStructure.Executable(signature.variables(), signature.parameters(), SyntaxType.Unresolved.INSTANCE,
          signature.receiver(), signature.thrownTypes(), new JavaExecutableErasure(signature.erasure().parameters(), partialRaw));
      selectedType = new SyntaxType.Resolved(selected.identity(), partial);
    }
    return new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(), selectedType, value.selection(), value.staticMember());
  }

  @TestFactory
  Stream<DynamicTest> givenOwnedVariableBoundsWithPartialHeaders_whenSelectedErasureContradictsTheLeftmostBound_thenPublicAndClosedAdmissionReject() {
    return Stream.of(
        new BoundErasureCase("static <T> T selected() { return null; } java.util.function.Supplier<Object> subject() { return Example::selected; }", "String", false),
        new BoundErasureCase("static <T extends Number> T selected() { return null; } java.util.function.Supplier<Number> subject() { return Example::selected; }", "String", false),
        new BoundErasureCase("static <U extends Number,T extends U> T selected() { return null; } java.util.function.Supplier<Number> subject() { return Example::selected; }", "String", false),
        new BoundErasureCase("static <T extends Number & Comparable<T>> T selected() { return null; } java.util.function.Supplier<Number> subject() { return Example::selected; }", "String", false),
        new BoundErasureCase("static <T extends Number> T[] selected() { return null; } java.util.function.Supplier<Number[]> subject() { return Example::selected; }", "String[]", false),
        new BoundErasureCase("static class Owner<T extends Number> { T selected() { return null; } } java.util.function.Supplier<Number> subject(Owner<Number> owner) { return owner::selected; }", "String", false),
        new BoundErasureCase("interface Ref { Number apply(Number input); } static <T extends Number> T selected(T input) { return input; } Ref subject() { return Example::selected; }", "String", true))
        .flatMap(variant -> Stream.of("selected-variable", "semantic-unresolved", "erasure-identity-only", "erasure-key-contradiction").map(state -> DynamicTest.dynamicTest(variant + " " + state, () -> {
          // Arrange
          var original = referenceResult(variant.members());
          var other = referenceResult("static " + variant.contrasting() + " selected() { return null; } java.util.function.Supplier<" + variant.contrasting() + "> subject() { return Example::selected; }");
          var node = referenceNode(original);
          var value = node.value(SyntaxValue.MemberReference.class);
          var selected = (SyntaxType.Resolved) value.selectedType();
          var signature = (JavaTypeStructure.Executable) selected.structure().orElseThrow();
          var written = variant.parameter() ? selectedDeclaration(original).children(SyntaxRole.PARAMETER).getFirst().requiredChild(SyntaxRole.DECLARED_TYPE)
              : selectedDeclaration(original).requiredChild(SyntaxRole.RETURN_TYPE);
          var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
          unavailableWrittenTypes(written, replacements);
          var raw = variant.parameter() ? signature.erasure().parameters().getFirst() : signature.erasure().returnType();
          var partialRaw = state.equals("erasure-identity-only") ? new SyntaxType.StructureUnavailable(raw.knownIdentity().orElseThrow()) : raw;
          var originalSemantic = variant.parameter() ? signature.parameters().getFirst() : signature.returnType();
          var partialSemantic = state.equals("selected-variable") ? originalSemantic : SyntaxType.Unresolved.INSTANCE;
          var positiveSignature = new JavaTypeStructure.Executable(signature.variables(), variant.parameter() ? List.of(partialSemantic) : signature.parameters(),
              variant.parameter() ? signature.returnType() : partialSemantic, signature.receiver(), signature.thrownTypes(),
              new JavaExecutableErasure(variant.parameter() ? List.of(partialRaw) : signature.erasure().parameters(), variant.parameter() ? signature.erasure().returnType() : partialRaw));
          var positiveValue = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(), new SyntaxType.Resolved(selected.identity(), positiveSignature), value.selection(), value.staticMember());
          replacements.put(node, copyNode(node, node.type(), positiveValue, node.children(), node.semanticReference()));
          var positive = reconciledResult(original, AstValueAdmission.admit(withReplacedNodes(original, replacements, Set.of())));
          var otherSignature = (JavaTypeStructure.Executable) ((SyntaxType.Resolved) referenceNode(other).value(SyntaxValue.MemberReference.class).selectedType()).structure().orElseThrow();
          SyntaxType wrongRaw = state.equals("erasure-identity-only") ? new SyntaxType.StructureUnavailable(otherSignature.erasure().returnType().knownIdentity().orElseThrow()) : otherSignature.erasure().returnType();
          if (state.equals("erasure-key-contradiction")) {
            wrongRaw = new SyntaxType.Resolved(raw.knownIdentity().orElseThrow(), ((SyntaxType.Resolved) wrongRaw).structure().orElseThrow());
          }
          var wrongSemantic = state.equals("selected-variable") ? new SyntaxType.Resolved(new JavaTypeIdentity(originalSemantic.knownIdentity().orElseThrow().category(),
              originalSemantic.knownIdentity().orElseThrow().displayName(), wrongRaw.knownIdentity().orElseThrow().erasedName()), ((SyntaxType.Resolved) originalSemantic).structure().orElseThrow()) : SyntaxType.Unresolved.INSTANCE;
          var wrongErasure = new JavaExecutableErasure(variant.parameter() ? List.of(wrongRaw) : signature.erasure().parameters(), variant.parameter() ? signature.erasure().returnType() : wrongRaw);
          var wrongSignature = new JavaTypeStructure.Executable(signature.variables(), variant.parameter() ? List.of(wrongSemantic) : signature.parameters(),
              variant.parameter() ? signature.returnType() : wrongSemantic, signature.receiver(), signature.thrownTypes(), wrongErasure);
          var wrongType = new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.EXECUTABLE, selected.identity().displayName(), wrongErasure.signature()), wrongSignature);
          var wrongValue = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(), wrongType, value.selection(), value.staticMember());
          var positiveNode = referenceNode(positive);
          var values = withReplacedNodes(positive, new IdentityHashMap<>(Map.of(positiveNode, copyNode(positiveNode, positiveNode.type(), wrongValue, positiveNode.children(), positiveNode.semanticReference()))), Set.of());
          var neutral = referenceCoverageValue(positive, positiveNode.nodeId());
          var selectedProjection = (CoverageEvidenceValue.Structure) coverageField(neutral, "selectedType");
          var executableProjection = (CoverageEvidenceValue.Structure) ((CoverageEvidenceValue.OptionalValue) coverageField(selectedProjection, "structure")).value().orElseThrow();
          var coverage = alteredReferenceCoverage(positive, positiveNode.nodeId(), positiveNode.semanticReference(), Optional.of(replacedCoverageField(neutral, "selectedType",
              boundErasureCoverage(selectedProjection, executableProjection, referenceCoverageValue(other, referenceNode(other).nodeId()), wrongType, wrongSignature, variant.parameter()))));
          // Act
          var copying = assertThrows(IllegalArgumentException.class, () -> AstValueAdmission.admit(values));
          var envelope = assertThrows(AstContractException.class, () -> AstCodec.decode(payloadWithAggregate(positive, values, coverage), positive.identity()));
          var matching = AstCodec.decode(AstCodec.encode(positive), positive.identity());
          // Assert
          assertEquals("A selected erasure must match its available owned type-variable bounds", copying.getMessage());
          assertEquals(copying.getMessage(), deepestCause(envelope).getMessage());
          assertEquals(AstCompletion.INCOMPLETE, matching.completion());
          assertEquals(positive.aggregate(), matching.aggregate());
          assertEquals(written.semanticReference(), matching.aggregate().node(written.nodeId()).orElseThrow().semanticReference());
          assertEquals(original.program(), positive.program());
        })));
  }

  private record BoundErasureCase(String members, String contrasting, boolean parameter) {}

  private static CoverageEvidenceValue.Structure boundErasureCoverage(CoverageEvidenceValue.Structure selected,
      CoverageEvidenceValue.Structure executable, CoverageEvidenceValue.Structure otherReference, SyntaxType.Resolved wrongType,
      JavaTypeStructure.Executable wrongSignature, boolean parameter) {
    var otherSelected = (CoverageEvidenceValue.Structure) coverageField(otherReference, "selectedType");
    var otherExecutable = (CoverageEvidenceValue.Structure) ((CoverageEvidenceValue.OptionalValue) coverageField(otherSelected, "structure")).value().orElseThrow();
    var otherErasure = (CoverageEvidenceValue.Structure) coverageField(otherExecutable, "erasure");
    var wrongRaw = parameter ? wrongSignature.erasure().parameters().getFirst() : wrongSignature.erasure().returnType();
    var rawProjection = wrongRaw instanceof SyntaxType.StructureUnavailable
        ? new CoverageEvidenceValue.Structure(CoverageEvidenceValue.Tag.TYPE_STRUCTURE_UNAVAILABLE, List.of(new CoverageEvidenceValue.Field("identity", new CoverageEvidenceValue.TypeIdentity(wrongRaw.knownIdentity().orElseThrow()))))
        : replacedCoverageField((CoverageEvidenceValue.Structure) coverageField(otherErasure, "returnType"), "identity", new CoverageEvidenceValue.TypeIdentity(wrongRaw.knownIdentity().orElseThrow()));
    var originalErasure = (CoverageEvidenceValue.Structure) coverageField(executable, "erasure");
    var changedErasure = replacedCoverageField(originalErasure, parameter ? "parameters" : "returnType", parameter ? new CoverageEvidenceValue.Sequence(List.of(rawProjection)) : rawProjection);
    var semanticProjection = parameter ? ((CoverageEvidenceValue.Sequence) coverageField(executable, "parameters")).values().getFirst() : coverageField(executable, "returnType");
    var semantic = parameter ? wrongSignature.parameters().getFirst() : wrongSignature.returnType();
    if (semantic instanceof SyntaxType.Resolved resolved) {
      semanticProjection = replacedCoverageField((CoverageEvidenceValue.Structure) semanticProjection, "identity", new CoverageEvidenceValue.TypeIdentity(resolved.identity()));
    }
    var changedExecutable = replacedCoverageField(replacedCoverageField(executable, "erasure", changedErasure), parameter ? "parameters" : "returnType",
        parameter ? new CoverageEvidenceValue.Sequence(List.of(semanticProjection)) : semanticProjection);
    return replacedCoverageField(replacedCoverageField(selected, "identity", new CoverageEvidenceValue.TypeIdentity(wrongType.identity())), "structure",
        new CoverageEvidenceValue.OptionalValue(Optional.of(changedExecutable)));
  }

  private static String arrayReferenceMember(String type, String part) {
    var target = type.replace(" @Mark ", "");
    return part.equals("constructor") ? "java.util.function.IntFunction<" + target + "> subject() { return " + type + "::new; }"
        : "static " + type + " selected() { return null; } java.util.function.Supplier<" + target + "> subject() { return Example::selected; }";
  }

  private static SyntaxNode selectedDeclaration(AstResult result) {
    return result.aggregate().nodes().stream().filter(node -> node.value() instanceof SyntaxValue.ExecutableDeclaration && node.declarationSpelling().orElseThrow().equals("selected")).findFirst().orElseThrow();
  }

  private static SyntaxNode unavailableNominalTypes(SyntaxNode node, Map<SyntaxNode, SyntaxNode> replacements, Set<String> removed) {
    if (node.syntaxKind() != SyntaxKind.TYPE_USE) return node;
    var children = node.children().stream().map(child -> new SyntaxChild(child.role(), child.position(), unavailableNominalTypes(child.node(), replacements, removed))).toList();
    if (node.semanticReference().isPresent()) removed.add(node.nodeId());
    var result = copyNode(node, node.value() instanceof SyntaxValue.PackageQualifier ? node.type() : SyntaxType.Unresolved.INSTANCE, node.value(), children, Optional.empty());
    replacements.put(node, result);
    return result;
  }
  @TestFactory
  Stream<DynamicTest> givenUnavailableSemanticPeers_whenErasureContradictsItsOwnPrimitiveOrArrayStructure_thenPublicAndClosedValuesReject() {
    return Stream.of(new WrittenErasureCase("int", "long"), new WrittenErasureCase("int[]", "long[]"),
        new WrittenErasureCase("int[]", "int[][]"), new WrittenErasureCase("int[][]", "int[]"),
        new WrittenErasureCase("String[]", "String[][]"), new WrittenErasureCase("String[][]", "String[]"))
        .flatMap(variant -> Stream.of("parameter", "return").map(part -> DynamicTest.dynamicTest(variant + " " + part, () -> {
          // Arrange
          var original = referenceResult(referenceMember(variant.written(), variant.written()));
          var other = referenceResult(referenceMember(variant.contrasting(), variant.contrasting()));
          var signature = (JavaTypeStructure.Executable) ((SyntaxType.Resolved) referenceNode(original).value(SyntaxValue.MemberReference.class).selectedType()).structure().orElseThrow();
          var otherSignature = (JavaTypeStructure.Executable) ((SyntaxType.Resolved) referenceNode(other).value(SyntaxValue.MemberReference.class).selectedType()).structure().orElseThrow();
          var raw = (SyntaxType.Resolved) signature.erasure().returnType();
          var otherRaw = (SyntaxType.Resolved) otherSignature.erasure().returnType();
          var contradictory = raw.identity().category() == JavaTypeCategory.ARRAY
              ? new SyntaxType.Resolved(raw.identity(), otherRaw.structure().orElseThrow())
              : new SyntaxType.Resolved(new JavaTypeIdentity(raw.identity().category(), raw.identity().displayName(), otherRaw.identity().erasedName()), raw.structure().orElseThrow());
          var voidType = new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.VOID, "void", "void"), new JavaTypeStructure.Primitive(JavaTypeCategory.VOID));
          var erasure = new JavaExecutableErasure(part.equals("parameter") ? List.of(raw) : List.of(), part.equals("return") ? raw : voidType);
          var partial = new JavaTypeStructure.Executable(List.of(), part.equals("parameter") ? List.of(SyntaxType.Unresolved.INSTANCE) : List.of(),
              part.equals("return") ? SyntaxType.Unresolved.INSTANCE : voidType, Optional.empty(), List.of(), erasure);
          var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
          var codec = new RetainedValueCodec(false);
          codec.write(writer, erasure);
          var malformed = replaceValueFrame(expandedValue(writer.toByteArray(), AstCodec.FORMAT_VERSION), raw, contradictory);
          var partialWriter = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
          codec.write(partialWriter, partial);
          // Act
          var copying = assertThrows(IllegalArgumentException.class, () -> new JavaExecutableErasure(
              part.equals("parameter") ? List.of(contradictory) : List.of(), part.equals("return") ? contradictory : voidType));
          var decoding = assertThrows(IllegalArgumentException.class, () -> codec.read(new CanonicalValueReader(malformed, AstCodec.FORMAT_VERSION)));
          var matching = codec.read(new CanonicalValueReader(partialWriter.toByteArray(), AstCodec.FORMAT_VERSION));
          var unavailable = new JavaExecutableErasure(List.of(new SyntaxType.StructureUnavailable(raw.identity())), voidType);
          // Assert
          assertEquals("Executable erasure identity conflicts with its known recursive structure", copying.getMessage());
          assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
          assertEquals(partial, matching);
          assertEquals(raw.identity(), unavailable.parameters().getFirst().knownIdentity().orElseThrow());
          assertFalse(unavailable.isComplete());
        })));
  }

  @Test
  void givenAnnotatedPrimitiveArraySignature_whenErasedAndDecoded_thenBareErasureAndWrittenAnnotationsRemainDistinct() throws IOException {
    // Arrange
    var original = referenceResult("@java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE) @interface Mark {} interface Ref { int[] apply(int[] input); } static int @Mark [] selected(int @Mark [] input) { return input; } Ref subject() { return Example::selected; }");
    var signature = (JavaTypeStructure.Executable) ((SyntaxType.Resolved) referenceNode(original).value(SyntaxValue.MemberReference.class).selectedType()).structure().orElseThrow();
    // Act
    var decoded = AstCodec.decode(AstCodec.encode(original), original.identity());
    // Assert
    assertEquals(AstCompletion.COMPLETE, original.completion());
    assertEquals("(int[])int[]", signature.erasure().signature());
    assertTrue(signature.parameters().getFirst().knownIdentity().orElseThrow().displayName().contains("Mark"));
    assertEquals("int[]", signature.erasure().parameters().getFirst().knownIdentity().orElseThrow().displayName());
    assertEquals(original.aggregate(), decoded.aggregate());
  }

  @TestFactory
  Stream<DynamicTest> givenPartialAttributedThrows_whenSelectedStructureContradictsWrittenTypeReference_thenPublicAndFullClosedAdmissionReject() {
    return IntStream.range(0, 2).mapToObj(position -> DynamicTest.dynamicTest("thrown type " + position, () -> {
      // Arrange
      var original = referenceResult("interface Ref { void run() throws Exception; } static void selected() throws java.io.IOException, java.lang.ReflectiveOperationException {} Ref subject() { return Example::selected; }");
      var other = referenceResult("interface Ref { void run() throws Exception; } static void selected() throws java.lang.IllegalArgumentException, java.lang.IllegalStateException {} Ref subject() { return Example::selected; }");
      var node = referenceNode(original);
      var value = node.value(SyntaxValue.MemberReference.class);
      var selected = (SyntaxType.Resolved) value.selectedType();
      var signature = (JavaTypeStructure.Executable) selected.structure().orElseThrow();
      var otherSignature = (JavaTypeStructure.Executable) ((SyntaxType.Resolved) referenceNode(other).value(SyntaxValue.MemberReference.class).selectedType()).structure().orElseThrow();
      var declaration = original.aggregate().nodes().stream().filter(candidate -> candidate.value() instanceof SyntaxValue.ExecutableDeclaration && candidate.declarationSpelling().orElseThrow().equals("selected")).findFirst().orElseThrow();
      var executable = declaration.value(SyntaxValue.ExecutableDeclaration.class);
      var written = declaration.children(SyntaxRole.THROWN_TYPE).get(position);
      var header = executable.attributedHeader();
      var partialTypes = new ArrayList<>(header.thrownTypes());
      partialTypes.set(position, new SyntaxType.Resolved(partialTypes.get(position).knownIdentity().orElseThrow()));
      var partialHeader = new SyntaxValue.ExecutableDeclaration.AttributedHeader(header.receiverType(), header.receiverOwnerKey(), header.receiverSimpleName(), header.enclosingTypeKey(), partialTypes, header.defaultValue());
      var partialDeclaration = new ExecutableDeclaration(executable.unlocatedName(), executable.ownerKey(), executable.declarationKey(), executable.kind(), executable.modifierHeader(), executable.effectiveModifiers(), executable.shape(), partialHeader);
      var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
      unavailableWrittenTypes(written, replacements);
      replacements.put(declaration, copyNode(declaration, declaration.type(), partialDeclaration,
          declaration.children().stream().map(child -> new SyntaxChild(child.role(), child.position(), replaceNode(child.node(), replacements))).toList(), declaration.semanticReference()));
      var positive = reconciledResult(original, AstValueAdmission.admit(withReplacedNodes(original, replacements, Set.of())));
      var selectedThrows = new ArrayList<>(signature.thrownTypes());
      selectedThrows.set(position, new SyntaxType.Resolved(signature.thrownTypes().get(position).knownIdentity().orElseThrow(),
          ((SyntaxType.Resolved) otherSignature.thrownTypes().get(position)).structure().orElseThrow()));
      var wrongSignature = new JavaTypeStructure.Executable(signature.variables(), signature.parameters(), signature.returnType(), signature.receiver(), selectedThrows, signature.erasure());
      var wrongValue = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(), new SyntaxType.Resolved(selected.identity(), wrongSignature), value.selection(), value.staticMember());
      var positiveNode = referenceNode(positive);
      var values = withReplacedNodes(positive, new IdentityHashMap<>(Map.of(positiveNode, copyNode(positiveNode, positiveNode.type(), wrongValue, positiveNode.children(), positiveNode.semanticReference()))), Set.of());
      var neutralValue = referenceCoverageValue(positive, positiveNode.nodeId());
      var selectedProjection = (CoverageEvidenceValue.Structure) coverageField(neutralValue, "selectedType");
      var executableProjection = (CoverageEvidenceValue.Structure) ((CoverageEvidenceValue.OptionalValue) coverageField(selectedProjection, "structure")).value().orElseThrow();
      var otherSelectedProjection = (CoverageEvidenceValue.Structure) coverageField(referenceCoverageValue(other, referenceNode(other).nodeId()), "selectedType");
      var otherExecutableProjection = (CoverageEvidenceValue.Structure) ((CoverageEvidenceValue.OptionalValue) coverageField(otherSelectedProjection, "structure")).value().orElseThrow();
      var neutralThrows = new ArrayList<>(((CoverageEvidenceValue.Sequence) coverageField(executableProjection, "thrownTypes")).values());
      var otherThrown = (CoverageEvidenceValue.Structure) ((CoverageEvidenceValue.Sequence) coverageField(otherExecutableProjection, "thrownTypes")).values().get(position);
      neutralThrows.set(position, replacedCoverageField((CoverageEvidenceValue.Structure) neutralThrows.get(position), "structure", coverageField(otherThrown, "structure")));
      var wrongExecutableProjection = replacedCoverageField(executableProjection, "thrownTypes", new CoverageEvidenceValue.Sequence(neutralThrows));
      var wrongSelectedProjection = replacedCoverageField(selectedProjection, "structure", new CoverageEvidenceValue.OptionalValue(Optional.of(wrongExecutableProjection)));
      var coverage = alteredReferenceCoverage(positive, positiveNode.nodeId(), positiveNode.semanticReference(),
          Optional.of(replacedCoverageField(neutralValue, "selectedType", wrongSelectedProjection)));
      // Act
      var copying = assertThrows(IllegalArgumentException.class, () -> AstValueAdmission.admit(values));
      var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(payloadWithAggregate(positive, values, coverage), positive.identity()));
      var matching = AstCodec.decode(AstCodec.encode(positive), positive.identity());
      // Assert
      assertEquals("A selected type must agree with its known written components", copying.getMessage());
      assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
      assertEquals(AstCompletion.INCOMPLETE, matching.completion());
      assertEquals(positive.aggregate(), matching.aggregate());
      assertEquals(SyntaxType.Unresolved.INSTANCE, matching.aggregate().node(written.nodeId()).orElseThrow().type());
      assertEquals(written.semanticReference(), matching.aggregate().node(written.nodeId()).orElseThrow().semanticReference());
      assertEquals(signature.thrownTypes(), ((JavaTypeStructure.Executable) ((SyntaxType.Resolved) referenceNode(matching).value(SyntaxValue.MemberReference.class).selectedType()).structure().orElseThrow()).thrownTypes());
    }));
  }

  private static CoverageEvidenceValue coverageField(CoverageEvidenceValue.Structure value, String name) {
    return value.fields().stream().filter(field -> field.name().equals(name)).findFirst().orElseThrow().value();
  }

  private static CoverageEvidenceValue.Structure replacedCoverageField(CoverageEvidenceValue.Structure value, String name, CoverageEvidenceValue replacement) {
    return new CoverageEvidenceValue.Structure(value.tag(), value.fields().stream().map(field -> field.name().equals(name)
        ? new CoverageEvidenceValue.Field(name, replacement) : field).toList());
  }

  @Test
  void givenExecutableSignatureAsArrayComponent_whenCopiedOrDecoded_thenValueTypeComponentsRejectIt() throws IOException {
    // Arrange
    var original = referenceResult("static int selected(int input) { return input; } java.util.function.IntUnaryOperator subject() { return Example::selected; }");
    var signature = ((SyntaxType.Resolved) referenceNode(original).value(SyntaxValue.MemberReference.class).selectedType()).structure().orElseThrow();
    var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
    writer.text("java-type-structure/array");
    writer.count(1);
    writer.text("component");
    new RetainedValueCodec(false).write(writer, signature);
    // Act
    var copying = assertThrows(IllegalArgumentException.class, () -> new JavaTypeStructure.Array(signature));
    var decoding = assertThrows(AstContractException.class,
        () -> new RetainedValueCodec(false).read(new CanonicalValueReader(writer.toByteArray(), AstCodec.FORMAT_VERSION)));
    // Assert
    assertEquals("An executable signature cannot be a value-type component", copying.getMessage());
    assertEquals(copying.getMessage(), decoding.getCause().getMessage());
  }

  @TestFactory
  Stream<DynamicTest> givenPartiallyAvailableSelectedSignatures_whenReconciled_thenKnownComponentsSurviveAndContradictionsStillReject() {
    return Stream.of("parameter", "return").map(part -> DynamicTest.dynamicTest(part, () -> {
      // Arrange
      var original = referenceResult("static String selected(String input) { return input; } java.util.function.UnaryOperator<String> subject() { return Example::selected; }");
      var node = referenceNode(original);
      var value = node.value(SyntaxValue.MemberReference.class);
      var selected = (SyntaxType.Resolved) value.selectedType();
      var signature = (JavaTypeStructure.Executable) selected.structure().orElseThrow();
      var unavailable = new SyntaxType.StructureUnavailable(signature.returnType().knownIdentity().orElseThrow());
      var partialSignature = new JavaTypeStructure.Executable(signature.variables(), part.equals("parameter") ? List.of(unavailable) : signature.parameters(),
          part.equals("return") ? unavailable : signature.returnType(), signature.receiver(), signature.thrownTypes(), signature.erasure());
      var partialValue = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(),
          new SyntaxType.Resolved(selected.identity(), partialSignature), value.selection(), value.staticMember());
      var truthful = copyNode(node, node.type(), partialValue, node.children(), node.semanticReference());
      var positive = reconciledResult(original, AstValueAdmission.admit(withReplacedNodes(original,
          new IdentityHashMap<>(Map.of(node, truthful)), Set.of())));
      var wrong = new SyntaxType.StructureUnavailable(new JavaTypeIdentity(JavaTypeCategory.DECLARED, "java.lang.Integer", "java.lang.Integer"));
      var wrongSignature = new JavaTypeStructure.Executable(signature.variables(), part.equals("parameter") ? List.of(wrong) : signature.parameters(),
          part.equals("return") ? wrong : signature.returnType(), signature.receiver(), signature.thrownTypes(),
          new JavaExecutableErasure(part.equals("parameter") ? List.of(wrong) : signature.erasure().parameters(),
              part.equals("return") ? wrong : signature.erasure().returnType()));
      var erasure = part.equals("parameter") ? "(java.lang.Integer)java.lang.String" : "(java.lang.String)java.lang.Integer";
      var contradictory = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(),
          new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.EXECUTABLE, erasure, erasure), wrongSignature), value.selection(), value.staticMember());
      var changed = copyNode(node, node.type(), contradictory, node.children(), node.semanticReference());
      var values = withReplacedNodes(positive, new IdentityHashMap<>(Map.of(referenceNode(positive), changed)), Set.of());
      // Act
      var copying = assertThrows(IllegalArgumentException.class, () -> AstValueAdmission.admit(values));
      var envelope = assertThrows(AstContractException.class, () -> AstCodec.decode(payloadWithAggregate(positive, values), positive.identity()));
      var decoded = AstCodec.decode(AstCodec.encode(positive), positive.identity());
      // Assert
      assertEquals("A selected signature type must agree with its known written type", copying.getMessage());
      assertEquals(copying.getMessage(), envelope.getCause().getMessage());
      assertEquals(AstCompletion.INCOMPLETE, decoded.completion());
      assertEquals(partialValue, referenceNode(decoded).value());
    }));
  }

  @Test
  void givenExecutableIdentityWithConflictingErasure_whenCopied_thenKnownComponentIdentityRejectsTheContradiction() throws IOException {
    // Arrange
    var original = referenceResult("static int selected(int input) { return input; } java.util.function.IntUnaryOperator subject() { return Example::selected; }");
    var selected = (SyntaxType.Resolved) referenceNode(original).value(SyntaxValue.MemberReference.class).selectedType();
    // Act
    var failure = assertThrows(IllegalArgumentException.class,
        () -> new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.EXECUTABLE, "(long)int", "(long)int"), selected.structure()));
    // Assert
    assertEquals("Executable identity erasure conflicts with its known signature components", failure.getMessage());
  }

  @TestFactory
  Stream<DynamicTest> givenUnavailableSignaturePeers_whenOuterErasureDisagrees_thenPublicAndClosedValuesRejectKnownContradictions() {
    return Stream.of("first", "second", "return", "result", "arity").map(part -> DynamicTest.dynamicTest(part, () -> {
      // Arrange
      var original = referenceResult("interface Pair { int apply(int first, int second); } static int selected(int first, int second) { return first + second; } Pair subject() { return Example::selected; }");
      var node = referenceNode(original);
      var value = node.value(SyntaxValue.MemberReference.class);
      var selected = (SyntaxType.Resolved) value.selectedType();
      var signature = (JavaTypeStructure.Executable) selected.structure().orElseThrow();
      var primitive = new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.INT, "int", "int"), new JavaTypeStructure.Primitive(JavaTypeCategory.INT));
      assertEquals(new JavaExecutableErasure(List.of(primitive, primitive), primitive), signature.erasure());
      var parameters = List.of(part.equals("second") || part.equals("arity") ? SyntaxType.Unresolved.INSTANCE : signature.parameters().getFirst(),
          part.equals("first") || part.equals("result") || part.equals("arity") ? SyntaxType.Unresolved.INSTANCE : signature.parameters().getLast());
      var resultType = part.equals("return") || part.equals("arity") ? SyntaxType.Unresolved.INSTANCE : signature.returnType();
      var partial = new JavaTypeStructure.Executable(signature.variables(), parameters, resultType, signature.receiver(), signature.thrownTypes(), signature.erasure());
      var partialValue = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(), new SyntaxType.Resolved(selected.identity(), partial), value.selection(), value.staticMember());
      var changed = copyNode(node, node.type(), partialValue, node.children(), node.semanticReference());
      var positive = reconciledResult(original, AstValueAdmission.admit(withReplacedNodes(original, new IdentityHashMap<>(Map.of(node, changed)), Set.of())));
      var descriptor = part.equals("second") ? "(int,long)int" : part.equals("result") ? "(int,int)long" : part.equals("arity") ? "(int)int" : "(long,int)int";
      var wrongIdentity = new JavaTypeIdentity(JavaTypeCategory.EXECUTABLE, descriptor, descriptor);
      var encodedValue = new CanonicalValueWriter("");
      new RetainedValueCodec(false).write(encodedValue, partialValue);
      var malformedValue = replaceValueFrame(expandedValue(encodedValue.toByteArray(), ""), selected.identity(), wrongIdentity);
      var malformedPayload = replaceNodeValueFrame(expandedPayload(positive), referenceNode(positive), Arrays.copyOfRange(malformedValue, Integer.BYTES, malformedValue.length));
      // Act
      var copying = assertThrows(IllegalArgumentException.class, () -> new SyntaxType.Resolved(wrongIdentity, partial));
      var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(malformedPayload, positive.identity()));
      var decoded = AstCodec.decode(AstCodec.encode(positive), positive.identity());
      // Assert
      assertEquals("Executable identity erasure conflicts with its known signature components", copying.getMessage());
      assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
      assertEquals(AstCompletion.INCOMPLETE, positive.completion());
      assertEquals(AstCompletion.INCOMPLETE, decoded.completion());
      assertEquals(positive.aggregate(), decoded.aggregate());
      assertEquals(partialValue, referenceNode(decoded).value());
    }));
  }

  @TestFactory
  Stream<DynamicTest> givenMissingSelectedComponents_whenKnownErasureContradictsOwnedHeaders_thenPublicAndClosedAggregatesReject() {
    return Stream.of("parameter", "return").map(part -> DynamicTest.dynamicTest(part, () -> {
      // Arrange
      var original = referenceResult("interface Pair { int apply(int first, int second); } static int selected(int first, int second) { return first + second; } Pair subject() { return Example::selected; }");
      var node = referenceNode(original);
      var value = node.value(SyntaxValue.MemberReference.class);
      var selected = (SyntaxType.Resolved) value.selectedType();
      var signature = (JavaTypeStructure.Executable) selected.structure().orElseThrow();
      var parameters = part.equals("parameter") ? List.of(SyntaxType.Unresolved.INSTANCE, signature.parameters().getLast()) : signature.parameters();
      var resultType = part.equals("return") ? SyntaxType.Unresolved.INSTANCE : signature.returnType();
      var partial = new JavaTypeStructure.Executable(signature.variables(), parameters, resultType, signature.receiver(), signature.thrownTypes(), signature.erasure());
      var partialValue = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(), new SyntaxType.Resolved(selected.identity(), partial), value.selection(), value.staticMember());
      var positive = reconciledResult(original, AstValueAdmission.admit(withReplacedNodes(original,
          new IdentityHashMap<>(Map.of(node, copyNode(node, node.type(), partialValue, node.children(), node.semanticReference()))), Set.of())));
      var wrong = new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.LONG, "long", "long"), new JavaTypeStructure.Primitive(JavaTypeCategory.LONG));
      var wrongErasure = new JavaExecutableErasure(part.equals("parameter") ? List.of(wrong, signature.erasure().parameters().getLast()) : signature.erasure().parameters(),
          part.equals("return") ? wrong : signature.erasure().returnType());
      var wrongSignature = new JavaTypeStructure.Executable(signature.variables(), parameters, resultType, signature.receiver(), signature.thrownTypes(), wrongErasure);
      var wrongValue = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(),
          new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.EXECUTABLE, wrongErasure.signature(), wrongErasure.signature()), wrongSignature), value.selection(), value.staticMember());
      var changed = copyNode(node, node.type(), wrongValue, node.children(), node.semanticReference());
      var values = withReplacedNodes(positive, new IdentityHashMap<>(Map.of(referenceNode(positive), changed)), Set.of());
      // Act
      var copying = assertThrows(IllegalArgumentException.class, () -> AstValueAdmission.admit(values));
      var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(payloadWithAggregate(positive, values), positive.identity()));
      var decoded = AstCodec.decode(AstCodec.encode(positive), positive.identity());
      // Assert
      assertEquals("Executable erasure conflicts with a known signature component", copying.getMessage());
      assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
      assertEquals(AstCompletion.INCOMPLETE, decoded.completion());
      assertEquals(partialValue, referenceNode(decoded).value());
    }));
  }

  @TestFactory
  Stream<DynamicTest> givenUnavailablePeers_whenCopiedErasureComponentsContradictKnownFacts_thenSignatureAndClosedAdmissionReject() {
    return Stream.of("first", "second", "return", "arity").map(part -> DynamicTest.dynamicTest(part, () -> {
      // Arrange
      var original = referenceResult("interface Pair { int apply(int first, int second); } static int selected(int first, int second) { return first + second; } Pair subject() { return Example::selected; }");
      var node = referenceNode(original);
      var value = node.value(SyntaxValue.MemberReference.class);
      var selected = (SyntaxType.Resolved) value.selectedType();
      var signature = (JavaTypeStructure.Executable) selected.structure().orElseThrow();
      var parameters = List.of(part.equals("second") || part.equals("return") || part.equals("arity") ? SyntaxType.Unresolved.INSTANCE : signature.parameters().getFirst(),
          part.equals("first") || part.equals("arity") ? SyntaxType.Unresolved.INSTANCE : signature.parameters().getLast());
      var resultType = part.equals("arity") ? SyntaxType.Unresolved.INSTANCE : signature.returnType();
      var partial = new JavaTypeStructure.Executable(signature.variables(), parameters, resultType, signature.receiver(), signature.thrownTypes(), signature.erasure());
      var partialValue = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(), new SyntaxType.Resolved(selected.identity(), partial), value.selection(), value.staticMember());
      var positive = reconciledResult(original, AstValueAdmission.admit(withReplacedNodes(original,
          new IdentityHashMap<>(Map.of(node, copyNode(node, node.type(), partialValue, node.children(), node.semanticReference()))), Set.of())));
      var wrong = new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.LONG, "long", "long"), new JavaTypeStructure.Primitive(JavaTypeCategory.LONG));
      var wrongParameters = part.equals("arity") ? List.of(signature.erasure().parameters().getFirst())
          : List.of(part.equals("first") ? wrong : signature.erasure().parameters().getFirst(), part.equals("second") ? wrong : signature.erasure().parameters().getLast());
      var wrongErasure = new JavaExecutableErasure(wrongParameters, part.equals("return") ? wrong : signature.erasure().returnType());
      var encodedValue = new CanonicalValueWriter("");
      new RetainedValueCodec(false).write(encodedValue, partialValue);
      var malformedValue = replaceValueFrame(expandedValue(encodedValue.toByteArray(), ""), signature.erasure(), wrongErasure);
      var malformedPayload = replaceNodeValueFrame(expandedPayload(positive), referenceNode(positive), Arrays.copyOfRange(malformedValue, Integer.BYTES, malformedValue.length));
      // Act
      var copying = assertThrows(IllegalArgumentException.class, () -> new JavaTypeStructure.Executable(signature.variables(), parameters, resultType,
          signature.receiver(), signature.thrownTypes(), wrongErasure));
      var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(malformedPayload, positive.identity()));
      var decoded = AstCodec.decode(AstCodec.encode(positive), positive.identity());
      // Assert
      assertEquals(part.equals("arity") ? "Executable erasure must preserve its parameter count" : "Executable erasure conflicts with a known signature component", copying.getMessage());
      assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
      assertEquals(AstCompletion.INCOMPLETE, decoded.completion());
      assertEquals(partialValue, referenceNode(decoded).value());
    }));
  }

  @TestFactory
  Stream<DynamicTest> givenUnavailableSemanticResults_whenIntrinsicReferenceErasureContradictsItsDeclaration_thenPublicAndClosedNodesReject() {
    return Stream.of(false, true).map(constructor -> DynamicTest.dynamicTest(constructor ? "constructor" : "array clone", () -> {
      // Arrange
      var original = referenceResult(constructor ? "java.util.function.Supplier<Example> subject() { return Example::new; }"
          : "java.util.function.Function<int[],int[]> subject() { return int[]::clone; }");
      var node = referenceNode(original);
      var value = node.value(SyntaxValue.MemberReference.class);
      var selected = (SyntaxType.Resolved) value.selectedType();
      var signature = (JavaTypeStructure.Executable) selected.structure().orElseThrow();
      var partial = new JavaTypeStructure.Executable(signature.variables(), signature.parameters(), SyntaxType.Unresolved.INSTANCE,
          signature.receiver(), signature.thrownTypes(), signature.erasure());
      var partialValue = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(), new SyntaxType.Resolved(selected.identity(), partial), value.selection(), value.staticMember());
      var positive = reconciledResult(original, AstValueAdmission.admit(withReplacedNodes(original,
          new IdentityHashMap<>(Map.of(node, copyNode(node, node.type(), partialValue, node.children(), node.semanticReference()))), Set.of())));
      var wrongReturn = constructor ? new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.INT, "int", "int"), new JavaTypeStructure.Primitive(JavaTypeCategory.INT))
          : new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.ARRAY, "int[]", "int[]"), new JavaTypeStructure.Array(new JavaTypeStructure.Primitive(JavaTypeCategory.INT)));
      var wrongErasure = new JavaExecutableErasure(signature.erasure().parameters(), wrongReturn);
      var wrongSignature = new JavaTypeStructure.Executable(signature.variables(), signature.parameters(), SyntaxType.Unresolved.INSTANCE,
          signature.receiver(), signature.thrownTypes(), wrongErasure);
      var wrongValue = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(),
          new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.EXECUTABLE, wrongErasure.signature(), wrongErasure.signature()), wrongSignature), value.selection(), value.staticMember());
      // Act
      var copying = assertThrows(IllegalArgumentException.class, () -> copyNode(node, node.type(), wrongValue, node.children(), node.semanticReference()));
      var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(replaceNodeValueFrame(expandedPayload(positive), referenceNode(positive), wrongValue), positive.identity()));
      var decoded = AstCodec.decode(AstCodec.encode(positive), positive.identity());
      // Assert
      assertEquals(constructor ? "A constructor reference requires a void declaration return type" : "An intrinsic array clone requires its compiler declaration signature", copying.getMessage());
      assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
      assertEquals(AstCompletion.INCOMPLETE, decoded.completion());
      assertEquals(partialValue, referenceNode(decoded).value());
    }));
  }

  @TestFactory
  Stream<DynamicTest> givenUnavailableWrittenAndSelectedTypes_whenErasureContradictsKnownSyntax_thenPublicAndFullClosedAdmissionReject() {
    return Stream.of(new WrittenErasureCase("int", "long"), new WrittenErasureCase("int[]", "long[]"),
        new WrittenErasureCase("int[]", "int[][]"), new WrittenErasureCase("int[][]", "int[]"), new WrittenErasureCase("String", "Integer"))
        .flatMap(variant -> Stream.of("parameter", "return").map(part -> DynamicTest.dynamicTest(variant + " " + part, () -> {
          // Arrange
          var original = referenceResult(referenceMember(variant.written(), variant.written()));
          var node = referenceNode(original);
          var value = node.value(SyntaxValue.MemberReference.class);
          var selected = (SyntaxType.Resolved) value.selectedType();
          var signature = (JavaTypeStructure.Executable) selected.structure().orElseThrow();
          var declaration = original.aggregate().nodes().stream().filter(candidate -> candidate.value() instanceof SyntaxValue.ExecutableDeclaration
              && candidate.declarationSpelling().orElseThrow().equals("selected")).findFirst().orElseThrow();
          var written = part.equals("parameter") ? declaration.children(SyntaxRole.PARAMETER).getFirst().requiredChild(SyntaxRole.DECLARED_TYPE) : declaration.requiredChild(SyntaxRole.RETURN_TYPE);
          var partialValue = unavailableSelectedComponent(value, part);
          var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
          unavailableWrittenTypes(written, replacements);
          replacements.put(node, copyNode(node, node.type(), partialValue, node.children(), node.semanticReference()));
          var positive = reconciledResult(original, AstValueAdmission.admit(withReplacedNodes(original, replacements, Set.of())));
          var other = referenceResult(referenceMember(part.equals("parameter") ? variant.contrasting() : variant.written(), part.equals("return") ? variant.contrasting() : variant.written()));
          var otherNode = referenceNode(other);
          var otherValue = unavailableSelectedComponent(otherNode.value(SyntaxValue.MemberReference.class), part);
          var otherPositive = reconciledResult(other, AstValueAdmission.admit(withReplacedNodes(other,
              new IdentityHashMap<>(Map.of(otherNode, copyNode(otherNode, otherNode.type(), otherValue, otherNode.children(), otherNode.semanticReference()))), Set.of())));
          var wrongErasure = ((JavaTypeStructure.Executable) ((SyntaxType.Resolved) otherValue.selectedType()).structure().orElseThrow()).erasure();
          var partial = (JavaTypeStructure.Executable) ((SyntaxType.Resolved) partialValue.selectedType()).structure().orElseThrow();
          var wrongSignature = new JavaTypeStructure.Executable(signature.variables(), partial.parameters(), partial.returnType(), signature.receiver(), signature.thrownTypes(), wrongErasure);
          var wrongValue = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(),
              new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.EXECUTABLE, wrongErasure.signature(), wrongErasure.signature()), wrongSignature), value.selection(), value.staticMember());
          assertEquals(otherValue, wrongValue);
          var positiveNode = referenceNode(positive);
          var values = withReplacedNodes(positive, new IdentityHashMap<>(Map.of(positiveNode, copyNode(positiveNode, positiveNode.type(), wrongValue, positiveNode.children(), positiveNode.semanticReference()))), Set.of());
          var coverage = alteredReferenceCoverage(positive, node.nodeId(), node.semanticReference(), Optional.of(referenceCoverageValue(otherPositive, otherNode.nodeId())));
          // Act
          var copying = assertThrows(IllegalArgumentException.class, () -> AstValueAdmission.admit(values));
          var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(payloadWithAggregate(positive, values, coverage), positive.identity()));
          var decoded = AstCodec.decode(AstCodec.encode(positive), positive.identity());
          // Assert
          assertEquals("A selected erasure must agree with its known written type form", copying.getMessage());
          assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
          assertEquals(AstCompletion.INCOMPLETE, decoded.completion());
          assertEquals(positive.aggregate(), decoded.aggregate());
          assertEquals(partialValue, referenceNode(decoded).value());
          assertEquals(written.value(), decoded.aggregate().node(written.nodeId()).orElseThrow().value());
        })));
  }

  @Test
  void givenMissingWrittenNominalResolution_whenSelectedErasureConflictsWithCanonicalParameter_thenPublicInputAndClosedAdmissionReject() throws IOException {
    // Arrange
    var original = referenceResult(referenceMember("String", "String"));
    var node = referenceNode(original);
    var declaration = original.aggregate().nodes().stream().filter(candidate -> candidate.value() instanceof SyntaxValue.ExecutableDeclaration && candidate.declarationSpelling().orElseThrow().equals("selected")).findFirst().orElseThrow();
    var written = declaration.children(SyntaxRole.PARAMETER).getFirst().requiredChild(SyntaxRole.DECLARED_TYPE);
    var missing = copyNode(written, SyntaxType.Unresolved.INSTANCE, written.value(), written.children(), Optional.empty());
    var partialValue = unavailableSelectedComponent(node.value(SyntaxValue.MemberReference.class), "parameter");
    var positive = reconciledResult(original, AstValueAdmission.admit(withReplacedNodes(original,
        new IdentityHashMap<>(Map.of(written, missing, node, copyNode(node, node.type(), partialValue, node.children(), node.semanticReference()))), Set.of(written.nodeId()))));
    var other = referenceResult(referenceMember("Integer", "String"));
    var otherNode = referenceNode(other);
    var wrongValue = unavailableSelectedComponent(otherNode.value(SyntaxValue.MemberReference.class), "parameter");
    var otherPositive = reconciledResult(other, AstValueAdmission.admit(withReplacedNodes(other,
        new IdentityHashMap<>(Map.of(otherNode, copyNode(otherNode, otherNode.type(), wrongValue, otherNode.children(), otherNode.semanticReference()))), Set.of())));
    var positiveNode = referenceNode(positive);
    var values = withReplacedNodes(positive, new IdentityHashMap<>(Map.of(positiveNode, copyNode(positiveNode, positiveNode.type(), wrongValue, positiveNode.children(), positiveNode.semanticReference()))), Set.of());
    var aggregate = AstValueAdmission.admit(values);
    var coverage = alteredReferenceCoverage(positive, node.nodeId(), node.semanticReference(), Optional.of(referenceCoverageValue(otherPositive, otherNode.nodeId())));
    // Act
    var copying = assertThrows(IllegalArgumentException.class, () -> new SyntaxAnalysisInput(positive.snapshot(), positive.environment(), positive.program(), Optional.of(aggregate), positive.diagnostics(), coverage));
    var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(payloadWithAggregate(positive, values, coverage), positive.identity()));
    var decoded = AstCodec.decode(AstCodec.encode(positive), positive.identity());
    // Assert
    assertEquals("Executable erasure conflicts with a known signature component", copying.getMessage());
    assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
    assertEquals(AstCompletion.INCOMPLETE, decoded.completion());
    assertEquals(positive.aggregate(), decoded.aggregate());
    assertEquals(SyntaxType.Unresolved.INSTANCE, decoded.aggregate().node(written.nodeId()).orElseThrow().type());
    assertTrue(decoded.aggregate().node(written.nodeId()).orElseThrow().semanticReference().isEmpty());
  }

  private record WrittenErasureCase(String written, String contrasting) {}

  @Test
  void givenUnattributedWrittenUnboundedArrayArgument_whenSelectedBoundChanges_thenPublicNodeAndBothClosedBoundariesReject() throws IOException {
    // Arrange
    var original = referenceResult("java.util.function.IntFunction<java.util.List<?>[]> subject() { return java.util.List<?>[]::new; }");
    var node = referenceNode(original);
    var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
    unavailableWrittenTypes(node.requiredChild(SyntaxRole.QUALIFIER), replacements);
    var positive = reconciledResult(original, AstValueAdmission.admit(withReplacedNodes(original, replacements, Set.of())));
    var positiveNode = referenceNode(positive);
    var other = referenceResult("java.util.List<? extends Number>[] bound(java.util.List<? extends Number>[] input) { return input; }");
    var selectedType = other.aggregate().nodes().stream().filter(candidate -> candidate.value() instanceof SyntaxValue.ExecutableDeclaration && candidate.declarationSpelling().orElseThrow().equals("bound"))
        .findFirst().orElseThrow().requiredChild(SyntaxRole.RETURN_TYPE);
    var value = node.value(SyntaxValue.MemberReference.class);
    var wrong = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(), selectedType.type(), value.selection(), value.staticMember());
    var neutral = referenceCoverageValue(positive, node.nodeId());
    var changedNeutral = new CoverageEvidenceValue.Structure(neutral.tag(), neutral.fields().stream().map(field -> field.name().equals("selectedType")
        ? new CoverageEvidenceValue.Field(field.name(), sourceCoverageType(other, selectedType.nodeId())) : field).toList());
    var coverage = alteredReferenceCoverage(positive, node.nodeId(), node.semanticReference(), Optional.of(changedNeutral));
    var nodeWriter = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
    var codec = new RetainedValueCodec(false);
    codec.write(nodeWriter, positiveNode);
    var malformedNode = replaceNodeValueFrame(expandedValue(nodeWriter.toByteArray(), AstCodec.FORMAT_VERSION), positiveNode, wrong);
    var malformedPayload = replaceValueFrame(replaceNodeValueFrame(expandedPayload(positive), positiveNode, wrong), positive.coverage(), coverage);
    // Act
    var copying = assertThrows(IllegalArgumentException.class, () -> copyNode(positiveNode, positiveNode.type(), wrong, positiveNode.children(), positiveNode.semanticReference()));
    var decoding = assertThrows(IllegalArgumentException.class, () -> codec.read(new CanonicalValueReader(malformedNode, AstCodec.FORMAT_VERSION)));
    var envelope = assertThrows(AstContractException.class, () -> AstCodec.decode(malformedPayload, positive.identity()));
    var decoded = AstCodec.decode(AstCodec.encode(positive), positive.identity());
    // Assert
    assertEquals("A selected wildcard must agree with its written bound form", copying.getMessage());
    assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
    assertEquals(copying.getMessage(), deepestCause(envelope).getMessage());
    assertEquals(AstCompletion.INCOMPLETE, decoded.completion());
    assertEquals(positive.aggregate(), decoded.aggregate());
    assertEquals(JavaSourceKind.UNBOUNDED_WILDCARD, referenceNode(decoded).requiredChild(SyntaxRole.QUALIFIER).requiredChild(SyntaxRole.COMPONENT_TYPE).children(SyntaxRole.TYPE_ARGUMENT).getFirst().sourceKind());
  }

  @TestFactory
  Stream<DynamicTest> givenUnavailableWrittenWildcardBounds_whenSelectionContradictsKindCategoryOrBound_thenPublicAndFullClosedAdmissionReject() {
    return Stream.of("? extends Number", "? super Number").flatMap(written -> Stream.of(
        written.startsWith("? extends") ? "? super Number" : "? extends Number", "Integer", written.replace("Number", "Integer"))
        .map(contrasting -> DynamicTest.dynamicTest(written + " selected " + contrasting, () -> {
          // Arrange
          var original = referenceResult(wildcardReferenceMember(written));
          var node = referenceNode(original);
          var declaration = original.aggregate().nodes().stream().filter(candidate -> candidate.value() instanceof SyntaxValue.ExecutableDeclaration && candidate.declarationSpelling().orElseThrow().equals("selected")).findFirst().orElseThrow();
          var type = declaration.children(SyntaxRole.PARAMETER).getFirst().requiredChild(SyntaxRole.DECLARED_TYPE);
          var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
          unavailableWrittenTypes(type, replacements);
          var positive = reconciledResult(original, AstValueAdmission.admit(withReplacedNodes(original, replacements, Set.of())));
          var other = referenceResult(wildcardReferenceMember(contrasting));
          var otherNode = referenceNode(other);
          var wrong = otherNode.value(SyntaxValue.MemberReference.class);
          var positiveNode = referenceNode(positive);
          var values = withReplacedNodes(positive, new IdentityHashMap<>(Map.of(positiveNode, copyNode(positiveNode, positiveNode.type(), wrong, positiveNode.children(), positiveNode.semanticReference()))), Set.of());
          var coverage = alteredReferenceCoverage(positive, node.nodeId(), node.semanticReference(), Optional.of(referenceCoverageValue(other, otherNode.nodeId())));
          // Act
          var copying = assertThrows(IllegalArgumentException.class, () -> AstValueAdmission.admit(values));
          var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(payloadWithAggregate(positive, values, coverage), positive.identity()));
          var decoded = AstCodec.decode(AstCodec.encode(positive), positive.identity());
          // Assert
          assertEquals(contrasting.equals(written.replace("Number", "Integer")) ? "A selected type must agree with its known written components" : "A selected wildcard must agree with its written bound form", copying.getMessage());
          assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
          assertEquals(AstCompletion.INCOMPLETE, decoded.completion());
          assertEquals(positive.aggregate(), decoded.aggregate());
          var preserved = decoded.aggregate().node(type.nodeId()).orElseThrow().children(SyntaxRole.TYPE_ARGUMENT).getFirst();
          assertEquals(written.startsWith("? extends") ? JavaSourceKind.EXTENDS_WILDCARD : JavaSourceKind.SUPER_WILDCARD, preserved.sourceKind());
          assertEquals(SyntaxType.Unresolved.INSTANCE, preserved.type());
        })));
  }

  private static String wildcardReferenceMember(String argument) {
    return "static void selected(java.util.List<" + argument + "> input) {} java.util.function.Consumer<java.util.List<" + argument + ">> subject() { return Example::selected; }";
  }

  private static CoverageEvidenceValue sourceCoverageType(AstResult result, String nodeKey) {
    return result.coverage().validationEvidence().outcomes().stream().flatMap(outcome -> outcome.support().facts().stream())
        .filter(fact -> fact.identity().equals(nodeKey)).map(CoverageFactReference::value).filter(CoverageFactValue.Source.class::isInstance)
        .map(CoverageFactValue.Source.class::cast).map(CoverageFactValue.Source::value).map(CoverageSourceFact::type).findFirst().orElseThrow();
  }

  private static String referenceMember(String parameter, String result) {
    var returned = result.equals("int") || result.equals("long") ? "0" : "null";
    return "interface Ref { " + result + " apply(" + parameter + " input); } static " + result + " selected(" + parameter + " input) { return " + returned + "; } Ref subject() { return Example::selected; }";
  }

  private static SyntaxValue.MemberReference unavailableSelectedComponent(SyntaxValue.MemberReference value, String part) {
    var selected = (SyntaxType.Resolved) value.selectedType();
    var signature = (JavaTypeStructure.Executable) selected.structure().orElseThrow();
    var partial = new JavaTypeStructure.Executable(signature.variables(), part.equals("parameter") ? List.of(SyntaxType.Unresolved.INSTANCE) : signature.parameters(),
        part.equals("return") ? SyntaxType.Unresolved.INSTANCE : signature.returnType(), signature.receiver(), signature.thrownTypes(), signature.erasure());
    return new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(), new SyntaxType.Resolved(selected.identity(), partial), value.selection(), value.staticMember());
  }

  private static SyntaxNode unavailableWrittenTypes(SyntaxNode node, Map<SyntaxNode, SyntaxNode> replacements) {
    var children = node.children().stream().map(child -> new SyntaxChild(child.role(), child.position(), unavailableWrittenTypes(child.node(), replacements))).toList();
    var type = node.value() instanceof SyntaxValue.PackageQualifier ? node.type() : SyntaxType.Unresolved.INSTANCE;
    var result = copyNode(node, type, node.value(), children, node.semanticReference());
    replacements.put(node, result);
    return result;
  }

  @TestFactory
  Stream<DynamicTest> givenPartialCanonicalHeaders_whenKnownTypesDisagree_thenReturnAndEachParameterRemainBinding() {
    // Arrange
    var parts = Stream.of("return", "parameter", "parameter-with-missing-peer");
    // Act
    var tests = parts.map(part -> DynamicTest.dynamicTest(switch (part) {
      case "return" -> "givenAPartialReturnHeader_whenItsKnownTypeConflicts_thenCanonicalCorrespondenceRefuses";
      case "parameter" -> "givenAPartialParameterHeader_whenItsKnownTypeConflicts_thenCanonicalCorrespondenceRefuses";
      default -> "givenAParameterWithAMissingPeerType_whenItsKnownTypeConflicts_thenCanonicalCorrespondenceRefuses";
    }, () -> {
      // Arrange
      var original = referenceResult("String subject(String value, String other) { return \"result\"; }");
      var declaration = original.aggregate().nodes().stream().filter(node -> node.value() instanceof SyntaxValue.ExecutableDeclaration
          && node.declarationSpelling().orElseThrow().equals("subject")).findFirst().orElseThrow();
      var node = part.equals("return") ? declaration.requiredChild(SyntaxRole.RETURN_TYPE)
          : declaration.children(SyntaxRole.PARAMETER).getFirst().requiredChild(SyntaxRole.DECLARED_TYPE);
      var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
      if (part.equals("parameter-with-missing-peer")) {
        var peer = declaration.children(SyntaxRole.PARAMETER).get(1).requiredChild(SyntaxRole.DECLARED_TYPE);
        replacements.put(peer, copyNode(peer, SyntaxType.Unresolved.INSTANCE, peer.value(), peer.children(), peer.semanticReference()));
      }
      var partial = copyNode(node, new SyntaxType.StructureUnavailable(node.type().knownIdentity().orElseThrow()), node.value(), node.children(), node.semanticReference());
      replacements.put(node, partial);
      var positive = reconciledResult(original, AstValueAdmission.admit(withReplacedNodes(original, replacements, Set.of())));
      var wrong = new SyntaxType.StructureUnavailable(new JavaTypeIdentity(JavaTypeCategory.DECLARED, "java.lang.Integer", "java.lang.Integer"));
      var changed = copyNode(partial, wrong, partial.value(), partial.children(), partial.semanticReference());
      var malformed = AstValueAdmission.admit(withReplacedNodes(positive,
          new IdentityHashMap<>(Map.of(positive.aggregate().node(node.nodeId()).orElseThrow(), changed)), Set.of()));
      // Act
      var copying = assertThrows(IllegalArgumentException.class, () -> new SyntaxAnalysisInput(positive.snapshot(), positive.environment(),
          positive.program(), Optional.of(malformed), positive.diagnostics(), positive.coverage()));
      var envelope = assertThrows(AstContractException.class, () -> AstCodec.decode(replaceNodeTypeFrame(expandedPayload(positive),
          positive.aggregate().node(node.nodeId()).orElseThrow(), wrong), positive.identity()));
      var decoded = AstCodec.decode(AstCodec.encode(positive), positive.identity());
      // Assert
      assertTrue(copying.getMessage().contains("Canonical method declaration contradicts its retained written header"), copying.toString());
      assertEquals(copying.getMessage(), deepestCause(envelope).getMessage());
      assertEquals(AstCompletion.INCOMPLETE, decoded.completion());
      assertEquals(positive.aggregate(), decoded.aggregate());
    }));
    // Assert
    return tests;
  }

  @TestFactory
  Stream<DynamicTest> givenContradictoryOwnedOverloadSignatures_whenCopiedOrFullyDecoded_thenCanonicalComponentsRejectBothDirections() {
    return Stream.of("selected-type", "selected-key").flatMap(change -> Stream.of(false, true)
        .map(reverse -> DynamicTest.dynamicTest(change + " reverse " + reverse, () -> {
          // Arrange
          var original = referenceResult("static String pick(int value) { return \"int\"; } static String pick(long value) { return \"long\"; } "
              + "java.util.function.IntFunction<String> subject() { return Example::pick; } "
              + "java.util.function.LongFunction<String> alternative() { return Example::pick; }");
          var references = original.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.MEMBER_REFERENCE).toList();
          var node = references.get(reverse ? 1 : 0);
          var other = references.get(reverse ? 0 : 1);
          var value = node.value(SyntaxValue.MemberReference.class);
          var contrasting = other.value(SyntaxValue.MemberReference.class);
          var altered = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(),
              change.equals("selected-type") ? contrasting.selectedType() : value.selectedType(), value.selection(), value.staticMember());
          var selection = change.equals("selected-key") ? other.semanticReference() : node.semanticReference();
          var changed = copyNode(node, node.type(), altered, node.children(), selection);
          var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
          replacements.put(node, changed);
          var malformed = withAdditionalEdge(withReplacedNodes(original, replacements, Set.of(node.nodeId())), changed.semanticEdges().getFirst());
          var coverage = alteredReferenceCoverage(original, node.nodeId(), selection,
              change.equals("selected-type") ? Optional.of(referenceCoverageValue(original, other.nodeId())) : Optional.empty());
          // Act
          var copying = assertThrows(IllegalArgumentException.class, () -> AstValueAdmission.admit(malformed));
          var decoding = assertThrows(AstContractException.class,
              () -> AstCodec.decode(payloadWithAggregate(original, malformed, coverage), original.identity()));
          var positive = AstCodec.decode(AstCodec.encode(original), original.identity());
          // Assert
          assertNotEquals(node.requiredReference().symbolKey(), other.requiredReference().symbolKey());
          assertNotEquals(value.selectedType(), contrasting.selectedType());
          assertEquals("A selected signature type must agree with its known written type", copying.getMessage());
          assertEquals(copying.getMessage(), decoding.getCause().getMessage());
          assertEquals(AstCompletion.COMPLETE, positive.completion());
          assertEquals(original.aggregate(), positive.aggregate());
        })));
  }

  @TestFactory
  Stream<DynamicTest> givenAlteredIntrinsicCloneSignature_whenCopiedOrDecoded_thenEveryKnownDeclarationComponentIsEnforced() {
    return Stream.of("return", "parameter", "throws", "receiver", "variable").map(component -> DynamicTest.dynamicTest(component, () -> {
      // Arrange
      var original = referenceResult("java.util.function.Function<int[],int[]> subject() { return int[]::clone; }");
      var node = referenceNode(original);
      var value = node.value(SyntaxValue.MemberReference.class);
      var selected = (SyntaxType.Resolved) value.selectedType();
      var signature = (JavaTypeStructure.Executable) selected.structure().orElseThrow();
      var object = signature.returnType();
      var integer = new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.INT, "int", "int"), new JavaTypeStructure.Primitive(JavaTypeCategory.INT));
      var objectArray = new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.ARRAY, "java.lang.Object[]", "java.lang.Object[]"),
          new JavaTypeStructure.Array(((SyntaxType.Resolved) object).structure().orElseThrow()));
      var changedSignature = new JavaTypeStructure.Executable(
          component.equals("variable") ? List.of(new JavaTypeStructure.Variable("type-parameter:external:0")) : signature.variables(),
          component.equals("parameter") ? List.of(integer) : signature.parameters(),
          component.equals("return") ? objectArray : object,
          component.equals("receiver") ? Optional.of(object) : signature.receiver(),
          component.equals("throws") ? List.of(object) : signature.thrownTypes(),
          new JavaExecutableErasure(component.equals("parameter") ? List.of(integer) : signature.erasure().parameters(),
              component.equals("return") ? objectArray : signature.erasure().returnType()));
      var changedValue = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(),
          new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.EXECUTABLE, "supplied clone declaration",
              component.equals("parameter") ? "(int)java.lang.Object" : component.equals("return") ? "()java.lang.Object[]" : "()java.lang.Object"),
              changedSignature), value.selection(), value.staticMember());
      var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
      new RetainedValueCodec(false).write(writer, node);
      // Act
      var copying = assertThrows(IllegalArgumentException.class,
          () -> copyNode(node, node.type(), changedValue, node.children(), node.semanticReference()));
      var decoding = assertThrows(IllegalArgumentException.class, () -> new RetainedValueCodec(false)
          .read(new CanonicalValueReader(replaceNodeValueFrame(expandedValue(writer.toByteArray(), AstCodec.FORMAT_VERSION), node, changedValue), AstCodec.FORMAT_VERSION)));
      var envelope = assertThrows(AstContractException.class,
          () -> AstCodec.decode(replaceNodeValueFrame(expandedPayload(original), node, changedValue), original.identity()));
      // Assert
      assertEquals("An intrinsic array clone requires its compiler declaration signature", copying.getMessage());
      assertEquals(copying.getMessage(), decoding.getMessage());
      assertEquals(copying.getMessage(), envelope.getCause().getMessage());
      assertEquals(new JavaTypeStructure.Declared("type:java.lang.Object", Optional.empty(), List.of()),
          ((SyntaxType.Resolved) signature.returnType()).structure().orElseThrow());
      assertEquals(original.aggregate(), AstCodec.decode(AstCodec.encode(original), original.identity()).aggregate());
    }));
  }

  @TestFactory
  Stream<DynamicTest> givenPartialWrittenTypes_whenKnownCategoryConflicts_thenPublicAndClosedAdmissionRejectWhileMatchingPartialValuesRemainIncomplete() {
    return Stream.of("array", "primitive").map(form -> DynamicTest.dynamicTest(form, () -> {
      // Arrange
      var original = referenceResult(form.equals("array") ? "String[] subject(Object input) { return (String[]) input; }"
          : "int subject(Object input) { return (int) input; }");
      var cast = original.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.TYPE_CAST).findFirst().orElseThrow();
      var node = cast.requiredChild(SyntaxRole.TYPE_OPERAND);
      var partial = new SyntaxType.StructureUnavailable(node.type().knownIdentity().orElseThrow());
      var truthful = copyNode(node, partial, node.value(), node.children(), node.semanticReference());
      var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
      replacements.put(node, truthful);
      var positive = reconciledResult(original, AstValueAdmission.admit(withReplacedNodes(original, replacements, Set.of())));
      var wrong = new SyntaxType.StructureUnavailable(form.equals("array")
          ? new JavaTypeIdentity(JavaTypeCategory.DECLARED, "java.lang.String", "java.lang.String")
          : new JavaTypeIdentity(JavaTypeCategory.LONG, "long", "long"));
      var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
      new RetainedValueCodec(false).write(writer, truthful);
      // Act
      var copying = assertThrows(IllegalArgumentException.class, () -> copyNode(node, wrong, node.value(), node.children(), node.semanticReference()));
      var decoding = assertThrows(IllegalArgumentException.class, () -> new RetainedValueCodec(false)
          .read(new CanonicalValueReader(replaceNodeTypeFrame(expandedValue(writer.toByteArray(), AstCodec.FORMAT_VERSION), truthful, wrong), AstCodec.FORMAT_VERSION)));
      var envelope = assertThrows(AstContractException.class,
          () -> AstCodec.decode(replaceNodeTypeFrame(expandedPayload(positive), positive.aggregate().node(node.nodeId()).orElseThrow(), wrong), positive.identity()));
      var accepted = AstCodec.decode(AstCodec.encode(positive), positive.identity());
      // Assert
      assertEquals("Written type-use kind conflicts with known attributed category", copying.getMessage());
      assertEquals(copying.getMessage(), decoding.getMessage());
      assertEquals(copying.getMessage(), envelope.getCause().getMessage());
      assertEquals(AstCompletion.INCOMPLETE, accepted.completion());
      assertEquals(partial, accepted.aggregate().node(node.nodeId()).orElseThrow().type());
    }));
  }

  @TestFactory
  Stream<DynamicTest> givenPartialArrayTypeUses_whenKnownDimensionsConflict_thenPublicAndClosedAdmissionRejectWhileMatchingValuesRemainIncomplete() {
    return Stream.of(Map.entry("String[]", 1), Map.entry("String[][]", 2), Map.entry("String @Mark []", 1), Map.entry("String @Mark [] @Mark []", 2))
        .flatMap(form -> Stream.of("field", "cast").flatMap(context -> Stream.of(false, true).map(missingLeaf -> DynamicTest.dynamicTest(
            form.getKey() + " " + context + " missing leaf=" + missingLeaf, () -> {
              // Arrange
              var declaration = "@java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE) @interface Mark {} ";
              var original = referenceResult(declaration + (context.equals("field") ? form.getKey() + " value;"
                  : form.getKey() + " subject(Object input) { return (" + form.getKey() + ") input; }"));
              var role = context.equals("field") ? SyntaxRole.DECLARED_TYPE : SyntaxRole.TYPE_OPERAND;
              var node = original.aggregate().nodes().stream().filter(candidate -> candidate.syntaxKind() == SyntaxKind.TYPE_USE
                  && candidate.structuralPath().steps().getLast().role() == role).findFirst().orElseThrow();
              var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
              var truthful = partialArrayTypeUse(node, missingLeaf, replacements);
              var removedReferences = replacements.entrySet().stream().filter(entry -> entry.getValue().semanticReference().isEmpty())
                  .map(entry -> entry.getKey().nodeId()).collect(Collectors.toSet());
              var positive = reconciledResult(original, AstValueAdmission.admit(withReplacedNodes(original, replacements, removedReferences)));
              var wrongName = "java.lang.String" + "[]".repeat(form.getValue() + 1);
              var wrong = new SyntaxType.StructureUnavailable(new JavaTypeIdentity(JavaTypeCategory.ARRAY, wrongName, wrongName));
              var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
              new RetainedValueCodec(false).write(writer, truthful);
              // Act
              var copying = assertThrows(IllegalArgumentException.class,
                  () -> copyNode(truthful, wrong, truthful.value(), truthful.children(), truthful.semanticReference()));
              var decoding = assertThrows(IllegalArgumentException.class, () -> new RetainedValueCodec(false)
                  .read(new CanonicalValueReader(replaceNodeTypeFrame(expandedValue(writer.toByteArray(), AstCodec.FORMAT_VERSION), truthful, wrong), AstCodec.FORMAT_VERSION)));
              var envelope = assertThrows(AstContractException.class,
                  () -> AstCodec.decode(replaceNodeTypeFrame(expandedPayload(positive), positive.aggregate().node(node.nodeId()).orElseThrow(), wrong), positive.identity()));
              var accepted = AstCodec.decode(AstCodec.encode(positive), positive.identity());
              // Assert
              assertEquals("Written type-use dimensions conflict with known attributed identity", copying.getMessage());
              assertEquals(copying.getMessage(), decoding.getMessage());
              assertEquals(copying.getMessage(), envelope.getCause().getMessage());
              assertEquals(AstCompletion.INCOMPLETE, accepted.completion());
              assertEquals(truthful, accepted.aggregate().node(node.nodeId()).orElseThrow());
              assertEquals(original.aggregate(), AstCodec.decode(AstCodec.encode(original), original.identity()).aggregate());
            }))));
  }

  private static SyntaxNode partialArrayTypeUse(SyntaxNode original, boolean missingLeaf, Map<SyntaxNode, SyntaxNode> replacements) {
    SyntaxNode partial;
    if (original.sourceKind() == JavaSourceKind.ARRAY_TYPE || original.sourceKind() == JavaSourceKind.ANNOTATED_TYPE) {
      var children = original.children().stream().map(child -> new SyntaxChild(child.role(), child.position(),
          child.role() == SyntaxRole.COMPONENT_TYPE || child.role() == SyntaxRole.UNDERLYING_TYPE
              ? partialArrayTypeUse(child.node(), missingLeaf, replacements) : child.node())).toList();
      partial = copyNode(original, new SyntaxType.StructureUnavailable(original.type().knownIdentity().orElseThrow()), original.value(), children, original.semanticReference());
    } else if (missingLeaf) {
      partial = copyNode(original, SyntaxType.Unresolved.INSTANCE, original.value(), original.children(), Optional.empty());
    } else {
      return original;
    }
    replacements.put(original, partial);
    return partial;
  }

  @TestFactory
  Stream<DynamicTest> givenPartialCastResult_whenKnownIdentityConflictsWithWrittenOperand_thenContainingOccurrenceRejectsBothDirections() {
    return Stream.of(false, true).map(partialParent -> DynamicTest.dynamicTest("partial parent " + partialParent, () -> {
      // Arrange
      var original = referenceResult("String[] subject(Object input) { return (String[]) input; }");
      var cast = original.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.TYPE_CAST).findFirst().orElseThrow();
      var operand = cast.requiredChild(SyntaxRole.TYPE_OPERAND);
      var wrong = new SyntaxType.StructureUnavailable(new JavaTypeIdentity(JavaTypeCategory.ARRAY, "java.lang.Integer[]", "java.lang.Integer[]"));
      var children = partialParent ? cast.children() : cast.children().stream().map(child -> child.role() == SyntaxRole.TYPE_OPERAND
          ? new SyntaxChild(child.role(), child.position(), copyNode(operand, wrong, operand.value(), operand.children(), operand.semanticReference())) : child).toList();
      // Act
      var failure = assertThrows(IllegalArgumentException.class,
          () -> copyNode(cast, partialParent ? wrong : cast.type(), cast.value(), children, cast.semanticReference()));
      // Assert
      assertEquals("A known written body type must match its containing occurrence's type", failure.getMessage());
    }));
  }

  @Test
  void givenSelectedExecutableWithoutRecursiveSignature_whenReconciled_thenMissingEvidenceRemainsIncomplete() throws IOException {
    // Arrange
    var original = referenceResult("static int selected(int input) { return input; } java.util.function.IntUnaryOperator subject() { return Example::selected; }");
    var node = referenceNode(original);
    var value = node.value(SyntaxValue.MemberReference.class);
    var identityOnly = new SyntaxType.Resolved(value.selectedType().knownIdentity().orElseThrow());
    var changedValue = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(), identityOnly, value.selection(), value.staticMember());
    var changed = copyNode(node, node.type(), changedValue, node.children(), node.semanticReference());
    // Act
    var admitted = AstValueAdmission.admit(withReplacedNodes(original, new IdentityHashMap<>(Map.of(node, changed)), Set.of()));
    var partial = reconciledResult(original, admitted);
    var decoded = AstCodec.decode(AstCodec.encode(partial), partial.identity());
    // Assert
    assertEquals(AstCompletion.INCOMPLETE, decoded.completion());
    assertEquals(identityOnly, referenceNode(decoded).value(SyntaxValue.MemberReference.class).selectedType());
    assertEquals(node.semanticReference(), referenceNode(decoded).semanticReference());
  }

  @TestFactory
  Stream<DynamicTest> givenUnavailableStructureWithContradictoryKnownReferenceFacts_whenCopiedOrDecoded_thenKnownIdentitiesStillRejectEachConflict() {
    return Stream.of("array-selected-executable", "method-selected-array", "target-array", "bound-clone-nonarray", "bound-array-named-clone", "written-array-nonarray", "constructed-array-identity")
        .map(fact -> DynamicTest.dynamicTest(fact, () -> {
          // Arrange
          var clone = fact.contains("clone") || fact.equals("written-array-nonarray");
          var bound = fact.startsWith("bound");
          var member = clone ? (bound ? "java.util.function.Supplier<int[]> subject(int[] values) { return values::clone; }"
              : "java.util.function.Function<int[],int[]> subject() { return int[]::clone; }")
              : fact.equals("method-selected-array") ? "java.util.function.ToIntFunction<String> subject() { return String::length; }"
                  : "java.util.function.IntFunction<int[]> subject() { return int[]::new; }";
          var result = referenceResult(member);
          var node = referenceNode(result);
          var qualifier = node.requiredChild(SyntaxRole.QUALIFIER);
          var value = node.value(SyntaxValue.MemberReference.class);
          var type = node.type();
          var qualifierType = qualifier.type();
          var changedValue = value;
          var expected = "A reference requires an executable selection or its exact array type";
          switch (fact) {
            case "array-selected-executable", "method-selected-array" -> changedValue = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(),
                new SyntaxType.StructureUnavailable(fact.equals("array-selected-executable") ? new JavaTypeIdentity(JavaTypeCategory.EXECUTABLE, "()void", "()void")
                    : new JavaTypeIdentity(JavaTypeCategory.ARRAY, "int[]", "int[]")), value.selection(), value.staticMember());
            case "target-array" -> {
              type = new SyntaxType.StructureUnavailable(new JavaTypeIdentity(JavaTypeCategory.ARRAY, "int[]", "int[]"));
              expected = "A reference target must be a functional interface or intersection type";
            }
            case "bound-clone-nonarray", "written-array-nonarray" -> {
              qualifierType = new SyntaxType.StructureUnavailable(new JavaTypeIdentity(JavaTypeCategory.DECLARED, "java.lang.String", "java.lang.String"));
              expected = fact.equals("written-array-nonarray") ? "A reference qualifier must retain its exact written form and constructed array type"
                  : "An intrinsic array clone reference requires its actual array qualifier";
            }
            case "bound-array-named-clone" -> {
              qualifierType = new SyntaxType.StructureUnavailable(((SyntaxType.Resolved) qualifier.type()).identity());
              changedValue = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(), value.selectedType(), SyntaxValue.ReferenceSelection.EXECUTABLE, false);
              expected = "A reference selection must agree with its actual array qualifier";
            }
            case "constructed-array-identity" -> {
              changedValue = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(),
                  new SyntaxType.StructureUnavailable(new JavaTypeIdentity(JavaTypeCategory.ARRAY, "java.lang.String[]", "java.lang.String[]")), value.selection(), false);
              expected = "A reference qualifier must retain its exact written form and constructed array type";
            }
            default -> throw new AssertionError(fact);
          }
          if (fact.equals("written-array-nonarray")) {
            // Act
            var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
            new RetainedValueCodec(false).write(writer, qualifier);
            var changedType = qualifierType;
            var copying = assertThrows(IllegalArgumentException.class,
                () -> copyNode(qualifier, changedType, qualifier.value(), qualifier.children(), qualifier.semanticReference()));
            var decoding = assertThrows(IllegalArgumentException.class, () -> new RetainedValueCodec(false)
                .read(new CanonicalValueReader(replaceNodeTypeFrame(expandedValue(writer.toByteArray(), AstCodec.FORMAT_VERSION), qualifier, changedType), AstCodec.FORMAT_VERSION)));
            var envelope = assertThrows(AstContractException.class,
                () -> AstCodec.decode(replaceNodeTypeFrame(expandedPayload(result), qualifier, changedType), result.identity()));
            // Assert
            assertEquals("Written type-use kind conflicts with known attributed category", copying.getMessage());
            assertEquals(copying.getMessage(), decoding.getMessage());
            assertEquals(copying.getMessage(), envelope.getCause().getMessage());
            return;
          }
          var changedQualifier = copyNode(qualifier, qualifierType, qualifier.value(), qualifier.children(), qualifier.semanticReference());
          var children = List.of(new SyntaxChild(SyntaxRole.QUALIFIER, 0, changedQualifier));
          var selectedValue = changedValue;
          var targetType = type;
          var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
          new RetainedValueCodec(false).write(writer, node);
          var malformedNode = replaceNodeTypeFrame(replaceNodeValueFrame(expandedValue(writer.toByteArray(), AstCodec.FORMAT_VERSION), node, changedValue), node, type);
          malformedNode = replaceNodeTypeFrame(malformedNode, qualifier, qualifierType);
          var malformedEnvelope = replaceNodeTypeFrame(replaceNodeValueFrame(expandedPayload(result), node, changedValue), node, type);
          malformedEnvelope = replaceNodeTypeFrame(malformedEnvelope, qualifier, qualifierType);
          var nodeBytes = malformedNode;
          var envelopeBytes = malformedEnvelope;
          // Act
          var copying = assertThrows(IllegalArgumentException.class, () -> copyNode(node, targetType, selectedValue, children, node.semanticReference()));
          var decoding = assertThrows(IllegalArgumentException.class, () -> new RetainedValueCodec(false).read(new CanonicalValueReader(nodeBytes, AstCodec.FORMAT_VERSION)));
          var envelope = assertThrows(AstContractException.class, () -> AstCodec.decode(envelopeBytes, result.identity()));
          // Assert
          assertEquals(expected, copying.getMessage());
          assertEquals(copying.getMessage(), decoding.getMessage());
          assertEquals(copying.getMessage(), envelope.getCause().getMessage());
          assertEquals(result.aggregate(), AstCodec.decode(AstCodec.encode(result), result.identity()).aggregate());
        }));
  }

  @TestFactory
  Stream<DynamicTest> givenUnavailableNonArrayQualifier_whenArraySelectionIsSupplied_thenCopyAndBothDecodersRejectKnownWrittenContradictions() {
    return Stream.of(false, true).map(selectedKnown -> DynamicTest.dynamicTest("selected array known=" + selectedKnown, () -> {
      // Arrange
      var result = referenceResult("java.util.function.Supplier<Example> subject() { return Example::new; }");
      var node = referenceNode(result);
      var qualifier = node.requiredChild(SyntaxRole.QUALIFIER);
      var unavailable = copyNode(qualifier, SyntaxType.Unresolved.INSTANCE, qualifier.value(), qualifier.children(), qualifier.semanticReference());
      var children = List.of(new SyntaxChild(SyntaxRole.QUALIFIER, 0, unavailable));
      var original = node.value(SyntaxValue.MemberReference.class);
      var partialValue = new SyntaxValue.MemberReference(original.name(), original.mode(), original.qualifier(), SyntaxType.Unresolved.INSTANCE, original.selection(), false);
      var truthful = copyNode(node, node.type(), partialValue, children, Optional.empty());
      var arrayType = referenceNode(referenceResult("java.util.function.IntFunction<int[]> subject() { return int[]::new; }")).value(SyntaxValue.MemberReference.class).selectedType();
      var contradictory = new SyntaxValue.MemberReference("new", SyntaxValue.ReferenceMode.CONSTRUCTOR, SyntaxValue.ReferenceQualifier.ARRAY_TYPE,
          selectedKnown ? arrayType : SyntaxType.Unresolved.INSTANCE, SyntaxValue.ReferenceSelection.ARRAY_CONSTRUCTOR, false);
      var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
      replacements.put(qualifier, unavailable);
      replacements.put(node, truthful);
      var values = withReplacedNodes(result, replacements, Set.of(node.nodeId()));
      var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
      new RetainedValueCodec(false).write(writer, truthful);
      var malformedNode = replaceValueFrame(expandedValue(writer.toByteArray(), AstCodec.FORMAT_VERSION), partialValue, contradictory);
      var malformedEnvelope = replaceValueFrame(expandedPayload(payloadWithAggregate(result, values)), partialValue, contradictory);
      // Act
      var copying = assertThrows(IllegalArgumentException.class, () -> copyNode(node, node.type(), contradictory, children, Optional.empty()));
      var decoding = assertThrows(IllegalArgumentException.class, () -> new RetainedValueCodec(false).read(new CanonicalValueReader(malformedNode, AstCodec.FORMAT_VERSION)));
      var envelope = assertThrows(AstContractException.class, () -> AstCodec.decode(malformedEnvelope, result.identity()));
      // Assert
      assertEquals("A reference selection must agree with its actual array qualifier", copying.getMessage());
      assertEquals(copying.getMessage(), decoding.getMessage());
      assertEquals(copying.getMessage(), envelope.getCause().getMessage());
      assertEquals(truthful, AstValueAdmission.admit(values).node(node.nodeId()).orElseThrow());
    }));
  }

  @Test
  void givenUnavailableNonArrayTypeQualifier_whenIntrinsicCloneIsSupplied_thenCopyAndBothDecodersRejectTheWrittenContradiction() throws IOException {
    // Arrange
    var result = referenceResult("java.util.function.ToIntFunction<String> subject() { return String::length; }");
    var node = referenceNode(result);
    var qualifier = node.requiredChild(SyntaxRole.QUALIFIER);
    var unavailable = copyNode(qualifier, SyntaxType.Unresolved.INSTANCE, qualifier.value(), qualifier.children(), qualifier.semanticReference());
    var children = List.of(new SyntaxChild(SyntaxRole.QUALIFIER, 0, unavailable));
    var original = node.value(SyntaxValue.MemberReference.class);
    var truthful = copyNode(node, node.type(), original, children, Optional.empty());
    var contradictory = new SyntaxValue.MemberReference("clone", SyntaxValue.ReferenceMode.METHOD, SyntaxValue.ReferenceQualifier.TYPE,
        original.selectedType(), SyntaxValue.ReferenceSelection.ARRAY_CLONE, false);
    var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
    replacements.put(qualifier, unavailable);
    replacements.put(node, truthful);
    var values = withReplacedNodes(result, replacements, Set.of(node.nodeId()));
    var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
    new RetainedValueCodec(false).write(writer, truthful);
    // Act
    var copying = assertThrows(IllegalArgumentException.class, () -> copyNode(node, node.type(), contradictory, children, Optional.empty()));
    var decoding = assertThrows(IllegalArgumentException.class, () -> new RetainedValueCodec(false).read(new CanonicalValueReader(replaceValueFrame(expandedValue(writer.toByteArray(), AstCodec.FORMAT_VERSION), original, contradictory), AstCodec.FORMAT_VERSION)));
    var envelope = assertThrows(AstContractException.class, () -> AstCodec.decode(replaceValueFrame(expandedPayload(payloadWithAggregate(result, values)), original, contradictory), result.identity()));
    // Assert
    assertEquals("An intrinsic array clone reference requires its actual array qualifier", copying.getMessage());
    assertEquals(copying.getMessage(), decoding.getMessage());
    assertEquals(copying.getMessage(), envelope.getCause().getMessage());
    assertEquals(truthful, AstValueAdmission.admit(values).node(node.nodeId()).orElseThrow());
  }

  @TestFactory
  Stream<DynamicTest> givenKnownNonClassConstructorQualifier_whenKnownSelectionIsSupplied_thenCopyAndBothDecodersRejectWithoutErasingCompilerErrors() {
    return Stream.of("java.util.function.Supplier<Integer> subject() { return int::new; }",
        "<T> java.util.function.Supplier<T> subject() { return T::new; }")
        .flatMap(member -> Stream.of("resolved", "unresolved", "structure-unavailable").flatMap(state -> Stream.of(false, true)
            .map(selectionPartial -> DynamicTest.dynamicTest(member + " qualifier " + state + " partial selection " + selectionPartial, () -> {
      // Arrange
      var result = referenceResult(member);
      var node = referenceNode(result);
      var qualifier = node.requiredChild(SyntaxRole.QUALIFIER);
      var qualifierType = switch (state) {
        case "unresolved" -> SyntaxType.Unresolved.INSTANCE;
        case "structure-unavailable" -> new SyntaxType.StructureUnavailable(((SyntaxType.Resolved) qualifier.type()).identity());
        default -> qualifier.type();
      };
      var partialQualifier = copyNode(qualifier, qualifierType, qualifier.value(), qualifier.children(), qualifier.semanticReference());
      var children = List.of(new SyntaxChild(SyntaxRole.QUALIFIER, 0, partialQualifier));
      var truthfulNode = copyNode(node, node.type(), node.value(), children, node.semanticReference());
      var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
      replacements.put(qualifier, partialQualifier);
      replacements.put(node, truthfulNode);
      var truthfulValues = withReplacedNodes(result, replacements, Set.of());
      var value = node.value(SyntaxValue.MemberReference.class);
      var selectedType = referenceNode(referenceResult("java.util.function.Supplier<Example> subject() { return Example::new; }")).value(SyntaxValue.MemberReference.class).selectedType();
      if (selectionPartial) selectedType = new SyntaxType.StructureUnavailable(((SyntaxType.Resolved) selectedType).identity());
      var contradictory = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(), selectedType, value.selection(), false);
      var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
      new RetainedValueCodec(false).write(writer, truthfulNode);
      var malformedNode = replaceValueFrame(expandedValue(writer.toByteArray(), AstCodec.FORMAT_VERSION), value, contradictory);
      var malformedEnvelope = replaceNodeValueFrame(expandedPayload(payloadWithAggregate(result, truthfulValues)), truthfulNode, contradictory);
      // Act
      var copying = assertThrows(IllegalArgumentException.class, () -> copyNode(node, node.type(), contradictory, children, node.semanticReference()));
      var decoding = assertThrows(IllegalArgumentException.class, () -> new RetainedValueCodec(false).read(new CanonicalValueReader(malformedNode, AstCodec.FORMAT_VERSION)));
      var envelope = assertThrows(AstContractException.class, () -> AstCodec.decode(malformedEnvelope, result.identity()));
      var truthful = AstCodec.decode(AstCodec.encode(result), result.identity());
      // Assert
      assertEquals("A selected class constructor requires a declared qualifier type", copying.getMessage());
      assertEquals(copying.getMessage(), decoding.getMessage());
      assertEquals(copying.getMessage(), envelope.getCause().getMessage());
      assertEquals(AstCompletion.INCOMPLETE, truthful.completion());
      assertEquals(SyntaxType.Unresolved.INSTANCE, value.selectedType());
      assertTrue(truthful.diagnostics().stream().anyMatch(diagnostic -> diagnostic.isError() && diagnostic.code().startsWith("compiler.")));
      assertEquals(result.aggregate(), truthful.aggregate());
      assertEquals(truthfulNode, AstValueAdmission.admit(truthfulValues).node(node.nodeId()).orElseThrow());
    }))));
  }

  @TestFactory
  Stream<DynamicTest> givenOwnedSelectedMethod_whenStaticFactIsReversed_thenCopiedAggregateAndFullDecoderRejectBothDirections() {
    return Stream.of(false, true).map(staticMember -> DynamicTest.dynamicTest("owned static=" + staticMember, () -> {
      // Arrange
      var result = referenceResult((staticMember ? "static " : "") + "int selected() { return 1; } "
          + (staticMember ? "java.util.function.IntSupplier" : "java.util.function.ToIntFunction<Example>") + " subject() { return Example::selected; }");
      var node = referenceNode(result);
      var value = node.value(SyntaxValue.MemberReference.class);
      var altered = new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(), value.selectedType(), value.selection(), !staticMember);
      var changed = copyNode(node, node.type(), altered, node.children(), node.semanticReference());
      var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
      replacements.put(node, changed);
      var malformed = withReplacedNodes(result, replacements, Set.of());
      var payload = payloadWithAggregate(result, malformed);
      // Act
      var copying = assertThrows(IllegalArgumentException.class, () -> AstValueAdmission.admit(malformed));
      var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(payload, result.identity()));
      // Assert
      assertEquals(AstCompletion.COMPLETE, result.completion(), result.diagnostics().toString());
      assertEquals(staticMember, value.staticMember());
      assertTrue(copying.getMessage().contains("member reference must agree with its owned executable static modifier"));
      assertEquals(copying.getMessage(), decoding.getCause().getMessage());
      assertEquals(result.aggregate(), AstValueAdmission.admit(SourceValueCapture.capture(result.aggregate())));
      assertEquals(result.aggregate(), AstCodec.decode(AstCodec.encode(result), result.identity()).aggregate());
    }));
  }

  @TestFactory
  Stream<DynamicTest> givenOwnedSelectedMethod_whenWrittenNameDisagrees_thenCopiedAggregateAndFullDecoderRejectBothModifierForms() {
    return Stream.of(false, true).map(staticMember -> DynamicTest.dynamicTest("owned static=" + staticMember, () -> {
      // Arrange
      var result = referenceResult((staticMember ? "static " : "") + "int selected() { return 1; } "
          + (staticMember ? "java.util.function.IntSupplier" : "java.util.function.ToIntFunction<Example>") + " subject() { return Example::selected; }");
      var node = referenceNode(result);
      var value = node.value(SyntaxValue.MemberReference.class);
      var altered = new SyntaxValue.MemberReference("different", value.mode(), value.qualifier(), value.selectedType(), value.selection(), value.staticMember());
      var changed = copyNode(node, node.type(), altered, node.children(), node.semanticReference());
      var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
      replacements.put(node, changed);
      var malformed = withReplacedNodes(result, replacements, Set.of());
      // Act
      var copying = assertThrows(IllegalArgumentException.class, () -> AstValueAdmission.admit(malformed));
      var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(payloadWithAggregate(result, malformed), result.identity()));
      // Assert
      assertTrue(copying.getMessage().contains("member reference must agree with its owned executable name"));
      assertEquals(copying.getMessage(), decoding.getCause().getMessage());
      assertEquals(result.aggregate(), AstCodec.decode(AstCodec.encode(result), result.identity()).aggregate());
    }));
  }

  @Test
  void givenInheritedOwnedSelection_whenQualifierNamesASubclass_thenCanonicalNameAndClosedValuesRemainValid() throws IOException {
    // Arrange
    var result = referenceResult("static class Parent { int selected() { return 1; } } static class Child extends Parent {} "
        + "java.util.function.ToIntFunction<Child> subject() { return Child::selected; }");
    // Act
    var copied = AstValueAdmission.admit(SourceValueCapture.capture(result.aggregate()));
    var decoded = AstCodec.decode(AstCodec.encode(result), result.identity());
    // Assert
    assertEquals(AstCompletion.COMPLETE, result.completion(), result.diagnostics().toString());
    assertEquals(result.aggregate(), copied);
    assertEquals(result.aggregate(), decoded.aggregate());
    assertEquals("selected", referenceNode(decoded).value(SyntaxValue.MemberReference.class).name());
  }

  @TestFactory
  Stream<DynamicTest> givenKnownNonClassQualifierWithMissingSelectedType_whenNamedConstructorIsResolved_thenCopyAndBothDecodersRejectKnownSelection() {
    return Stream.of("java.util.function.Supplier<Integer> subject() { return int::new; }", "<T> java.util.function.Supplier<T> subject() { return T::new; }")
        .flatMap(member -> Stream.of("resolved", "unresolved", "structure-unavailable").map(state -> DynamicTest.dynamicTest(member + " qualifier " + state, () -> {
          // Arrange
          var result = referenceResult(member);
          var node = referenceNode(result);
          var qualifier = node.requiredChild(SyntaxRole.QUALIFIER);
          var qualifierType = switch (state) {
            case "unresolved" -> SyntaxType.Unresolved.INSTANCE;
            case "structure-unavailable" -> new SyntaxType.StructureUnavailable(((SyntaxType.Resolved) qualifier.type()).identity());
            default -> qualifier.type();
          };
          var partialQualifier = copyNode(qualifier, qualifierType, qualifier.value(), qualifier.children(), qualifier.semanticReference());
          var children = List.of(new SyntaxChild(SyntaxRole.QUALIFIER, 0, partialQualifier));
          var truthful = copyNode(node, node.type(), node.value(), children, node.semanticReference());
          var selectedReference = referenceNode(referenceResult("java.util.function.Supplier<Example> subject() { return Example::new; }")).semanticReference();
          var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
          replacements.put(qualifier, partialQualifier);
          replacements.put(node, truthful);
          var values = withReplacedNodes(result, replacements, Set.of());
          var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
          new RetainedValueCodec(false).write(writer, truthful);
          var malformedNode = withSelectedReference(expandedValue(writer.toByteArray(), AstCodec.FORMAT_VERSION), truthful, selectedReference);
          var malformedEnvelope = withSelectedReference(expandedPayload(payloadWithAggregate(result, values)), truthful, selectedReference);
          // Act
          var copying = assertThrows(IllegalArgumentException.class, () -> copyNode(node, node.type(), node.value(), children, selectedReference));
          var decoding = assertThrows(IllegalArgumentException.class, () -> new RetainedValueCodec(false).read(new CanonicalValueReader(malformedNode, AstCodec.FORMAT_VERSION)));
          var envelope = assertThrows(AstContractException.class, () -> AstCodec.decode(malformedEnvelope, result.identity()));
          // Assert
          assertEquals(SyntaxType.Unresolved.INSTANCE, node.value(SyntaxValue.MemberReference.class).selectedType());
          assertEquals(ResolutionStatus.RESOLVED, selectedReference.orElseThrow().status());
          assertEquals("A selected class constructor requires a declared qualifier type", copying.getMessage());
          assertEquals(copying.getMessage(), decoding.getMessage());
          assertEquals(copying.getMessage(), envelope.getCause().getMessage());
          assertEquals(truthful, AstValueAdmission.admit(values).node(node.nodeId()).orElseThrow());
          assertEquals(AstCompletion.INCOMPLETE, AstCodec.decode(AstCodec.encode(result), result.identity()).completion());
        })));
  }

  @TestFactory
  Stream<DynamicTest> givenUnavailableArrayAttribution_whenKnownComponentsConflictWithConstruction_thenCopyAndBothDecodersRejectExactComponentAndDimensionChanges() {
    return Stream.of("int[]", "int[][]", "String @Mark []").map(written -> DynamicTest.dynamicTest(written, () -> {
      // Arrange
      var result = referenceResult("@java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE) @interface Mark {} "
          + "java.util.function.IntFunction<" + (written.startsWith("String") ? "String[]" : written) + "> subject() { return " + written + "::new; }");
      var node = referenceNode(result);
      var qualifier = node.requiredChild(SyntaxRole.QUALIFIER);
      var unavailable = copyNode(qualifier, SyntaxType.Unresolved.INSTANCE, qualifier.value(), qualifier.children(), qualifier.semanticReference());
      var children = List.of(new SyntaxChild(SyntaxRole.QUALIFIER, 0, unavailable));
      var truthful = copyNode(node, node.type(), node.value(), children, node.semanticReference());
      var original = node.value(SyntaxValue.MemberReference.class);
      var different = referenceNode(referenceResult("java.util.function.IntFunction<" + (written.equals("int[]") ? "String[]" : "int[]") + "> subject() { return " + (written.equals("int[]") ? "String[]" : "int[]") + "::new; }")).value(SyntaxValue.MemberReference.class).selectedType();
      var contradictory = new SyntaxValue.MemberReference(original.name(), original.mode(), original.qualifier(), different, original.selection(), false);
      var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
      replacements.put(qualifier, unavailable);
      replacements.put(node, truthful);
      var values = withReplacedNodes(result, replacements, Set.of());
      var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
      new RetainedValueCodec(false).write(writer, truthful);
      // Act
      var copying = assertThrows(IllegalArgumentException.class, () -> copyNode(node, node.type(), contradictory, children, node.semanticReference()));
      var decoding = assertThrows(IllegalArgumentException.class, () -> new RetainedValueCodec(false).read(new CanonicalValueReader(replaceValueFrame(expandedValue(writer.toByteArray(), AstCodec.FORMAT_VERSION), original, contradictory), AstCodec.FORMAT_VERSION)));
      var envelope = assertThrows(AstContractException.class, () -> AstCodec.decode(replaceValueFrame(expandedPayload(payloadWithAggregate(result, values)), original, contradictory), result.identity()));
      // Assert
      assertEquals("A selected type must agree with its known written components", copying.getMessage());
      assertEquals(copying.getMessage(), decoding.getMessage());
      assertEquals(copying.getMessage(), envelope.getCause().getMessage());
      assertEquals(truthful, AstValueAdmission.admit(values).node(node.nodeId()).orElseThrow());
    }));
  }

  private AstResult referenceResult(String members) throws IOException {
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(SourceFile.fromContent(capturedPath(Path.of("Example.java")), "class Example { " + members + " }")));
    return new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), AstProfile.JAVA_SOURCE_EXPANDED).result().orElseThrow();
  }

  @TestFactory
  Stream<DynamicTest> givenQualifiedTerminalIdentifier_whenCopiedProvenanceIsReplaced_thenAdmissionAndDecodingRejectTheSpecificMismatch() {
    return Stream.of("earlier call", "comment", "different meaning", "standalone tree", "normalized expression", "other owner")
        .map(variant -> DynamicTest.dynamicTest(variant, () -> {
          // Arrange
          var expression = "obj.f().f /* f */ ()";
          var result = referenceResult("Example f() { return this; } Example test(Example obj) { return " + expression
              + "; } String constant() { return \"a\" + \"b\"; }");
          var file = result.snapshot().sourceFiles().getFirst();
          var start = file.content().indexOf(expression);
          var call = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION
              && node.origin().equals(Optional.of(new SourceSpan(file.sourceFileKey(), start, start + expression.length())))).findFirst().orElseThrow();
          var leaf = call.requiredChild(SyntaxRole.METHOD_NAME);
          var association = result.aggregate().writtenSourceAssociation(leaf.nodeId()).orElseThrow();
          var selector = association.methodSelector().orElseThrow();
          var evidence = association;
          var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
          String expected;
          switch (variant) {
            case "earlier call", "comment" -> {
              var offset = start + (variant.equals("earlier call") ? expression.indexOf('f') : expression.lastIndexOf('f'));
              var span = new SourceSpan(file.sourceFileKey(), offset, offset + 1);
              var altered = SyntaxNode.source(leaf.sourceFileKey(), leaf.structuralPath(), leaf.sourceKind(), leaf.syntaxKind(), leaf.type(),
                  leaf.value(), leaf.children(), leaf.semanticReference(), span);
              replacements.put(leaf, altered);
              evidence = WrittenSourceAssociation.methodName(altered, association.ownerPath().parent().orElseThrow(), selector.selectorKind(),
                  new SourceSpan(file.sourceFileKey(), start, offset + 1));
              expected = variant.equals("earlier call") ? "A method name must precede the argument list of its owning invocation"
                  : "A method name must match the physical identifier and its meaning at the original selector";
            }
            case "different meaning" -> {
              replacements.put(leaf, copyNode(leaf, leaf.type(), new SyntaxValue.MethodName("g"), leaf.children(), leaf.semanticReference()));
              expected = "A method name must match the physical identifier and its meaning at the original selector";
            }
            case "standalone tree" -> {
              evidence = new WrittenSourceAssociation(leaf.nodeId(), leaf.sourceFileKey(), association.ownerPath(), leaf.sourceKind(), leaf.origin());
              expected = "A method name requires its grammar-derived terminal-selector association";
            }
            case "normalized expression" -> {
              var other = result.aggregate().writtenSourceAssociations().stream().filter(value -> value.normalizedExpression().isPresent()).findFirst().orElseThrow();
              evidence = new WrittenSourceAssociation(leaf.nodeId(), other.sourceFileKey(), other.ownerPath(), other.sourceKind(), other.origin(), other.normalizedExpression());
              expected = "A method name requires its grammar-derived terminal-selector association";
            }
            case "other owner" -> {
              var wrongCall = association.ownerPath().child(SourceOwnerPath.Role.TYPE_QUALIFIER, 0);
              evidence = WrittenSourceAssociation.methodName(leaf, wrongCall, selector.selectorKind(), selector.selectorRange());
              expected = "A method name must belong to the original parsed invocation's method-select slot";
            }
            default -> throw new AssertionError(variant);
          }
          var captured = withReplacedNodes(result, replacements, Set.of());
          var replacement = evidence;
          var associations = captured.associations().stream().map(value -> value.nodeKey().equals(leaf.nodeId()) ? replacement : value).toList();
          var altered = new CopiedAstValues(captured.snapshot(), captured.sources(), captured.bodies(), captured.memberOrders(), associations,
              captured.declarationTypes(), captured.scopes());
          var subject = exactEnvelope(result, altered);
          // Act
          var copying = assertThrows(AstContractException.class, () -> AstValueAdmission.admit(altered));
          var decoding = assertThrows(AstContractException.class, subject::decode);
          // Assert
          assertEquals(AstCompletion.COMPLETE, result.completion(), result.diagnostics().toString());
          assertEquals(expected, copying.getMessage());
          assertEquals(expected, deepestCause(decoding).getMessage());
          assertNotEquals(result.identity(), subject.identity());
          assertEquals(leaf, AstCodec.decode(AstCodec.encode(result), result.identity()).aggregate().node(leaf.nodeId()).orElseThrow());
        }));
  }

  @TestFactory
  Stream<DynamicTest> givenOwnedSelectedExecutable_whenCanonicalKindIsReversed_thenAdmissionAndReconciledClosedEnvelopeRejectBothDirections() {
    return Stream.of(false, true).flatMap(constructor -> Stream.of(false, true).map(missingType -> DynamicTest.dynamicTest(
        "constructor=" + constructor + " missing selected type=" + missingType, () -> {
          // Arrange
          var original = referenceResult(constructor
              ? "Example() {} int selected() { return 1; } java.util.function.Supplier<Example> subject() { return Example::new; }"
              : "Example() {} int Example() { return 1; } java.util.function.ToIntFunction<Example> subject() { return Example::Example; }");
          var node = referenceNode(original);
          var value = node.value(SyntaxValue.MemberReference.class);
          var partialValue = missingType ? new SyntaxValue.MemberReference(value.name(), value.mode(), value.qualifier(),
              SyntaxType.Unresolved.INSTANCE, value.selection(), value.staticMember()) : value;
          var truthful = copyNode(node, node.type(), partialValue, node.children(), node.semanticReference());
          var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
          replacements.put(node, truthful);
          var positive = reconciledResult(original, AstValueAdmission.admit(withReplacedNodes(original, replacements, Set.of())));
          var wrong = original.aggregate().nodes().stream().filter(candidate -> candidate.value() instanceof SyntaxValue.ExecutableDeclaration)
              .filter(candidate -> constructor ? candidate.declarationSpelling().orElseThrow().equals("selected")
                  : candidate.value(SyntaxValue.ExecutableDeclaration.class).kind() == SyntaxValue.ExecutableDeclaration.ExecutableKind.CONSTRUCTOR)
              .map(candidate -> candidate.value(SyntaxValue.ExecutableDeclaration.class)).findFirst().orElseThrow();
          var selected = truthful.requiredReference();
          var contradiction = new SemanticReference(selected.referenceKind(), selected.status(), Optional.of(wrong.declarationKey()),
              selected.typeName(), selected.typeAlternativeNames(), selected.assignableToTypeNames(), Optional.empty());
          var changed = copyNode(truthful, truthful.type(), truthful.value(), truthful.children(), Optional.of(contradiction));
          replacements.clear();
          replacements.put(referenceNode(positive), changed);
          var values = withReplacedNodes(positive, replacements, Set.of(changed.nodeId()));
          values = withAdditionalEdge(values, changed.semanticEdges().getFirst());
          var malformed = values;
          var coverage = alteredReferenceCoverage(positive, changed.nodeId(), Optional.of(contradiction), Optional.empty());
          var payload = payloadWithAggregate(positive, malformed, coverage);
          // Act
          var copying = assertThrows(IllegalArgumentException.class, () -> AstValueAdmission.admit(malformed));
          var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(payload, positive.identity()));
          var accepted = AstCodec.decode(AstCodec.encode(positive), positive.identity());
          // Assert
          assertTrue(copying.getMessage().contains("member reference must agree with its owned executable kind"));
          assertEquals(copying.getMessage(), decoding.getCause().getMessage());
          assertEquals(missingType ? AstCompletion.INCOMPLETE : AstCompletion.COMPLETE, accepted.completion());
          assertEquals(positive.aggregate(), accepted.aggregate());
          assertEquals(partialValue, referenceNode(accepted).value());
        })));
  }

  @TestFactory
  Stream<DynamicTest> givenPartialKnownArrayComponent_whenSelectedTypeContradictsAvailableFacts_thenPublicCopyAndBothClosedBoundariesReject() {
    return Stream.of("category", "nominal-key", "nominal-key-only", "type-parameter", "type-parameter-key-only", "different-type-parameter-key")
        .map(fact -> DynamicTest.dynamicTest(fact, () -> {
          // Arrange
          var variable = fact.contains("type-parameter");
          var original = referenceResult(variable
              ? "<T> java.util.function.IntFunction<T[]> subject() { return T[]::new; }"
              : "java.util.function.IntFunction<String[]> subject() { return String[]::new; }");
          var node = referenceNode(original);
          var qualifier = node.requiredChild(SyntaxRole.QUALIFIER);
          var component = qualifier.requiredChild(SyntaxRole.COMPONENT_TYPE);
          var partialType = fact.endsWith("key-only") ? SyntaxType.Unresolved.INSTANCE
              : new SyntaxType.StructureUnavailable(component.type().knownIdentity().orElseThrow());
          var partialComponent = copyNode(component, partialType, component.value(), component.children(), component.semanticReference());
          var partialQualifier = copyNode(qualifier, SyntaxType.Unresolved.INSTANCE, qualifier.value(),
              List.of(new SyntaxChild(SyntaxRole.COMPONENT_TYPE, 0, partialComponent)), qualifier.semanticReference());
          var originalValue = node.value(SyntaxValue.MemberReference.class);
          var matchingValue = variable ? new SyntaxValue.MemberReference(originalValue.name(), originalValue.mode(), originalValue.qualifier(),
              qualifier.type(), originalValue.selection(), false) : originalValue;
          var children = List.of(new SyntaxChild(SyntaxRole.QUALIFIER, 0, partialQualifier));
          var truthful = copyNode(node, node.type(), matchingValue, children, node.semanticReference());
          var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
          replacements.put(component, partialComponent);
          replacements.put(qualifier, partialQualifier);
          replacements.put(node, truthful);
          var positive = reconciledResult(original, AstValueAdmission.admit(withReplacedNodes(original, replacements, Set.of())));
          var other = referenceResult(fact.equals("different-type-parameter-key")
              ? "<U> java.util.function.IntFunction<U[]> alternative() { return U[]::new; }"
              : "java.util.function.IntFunction<" + (fact.equals("category") ? "int[]" : "Integer[]")
                  + "> subject() { return " + (fact.equals("category") ? "int[]" : "Integer[]") + "::new; }");
          var otherNode = referenceNode(other);
          var selectedType = fact.equals("different-type-parameter-key") ? otherNode.requiredChild(SyntaxRole.QUALIFIER).type()
              : otherNode.value(SyntaxValue.MemberReference.class).selectedType();
          if (fact.equals("different-type-parameter-key")) {
            var selected = (JavaTypeStructure.Array) ((SyntaxType.Resolved) selectedType).structure().orElseThrow();
            assertNotEquals(component.requiredReference().symbolKey().orElseThrow(), ((JavaTypeStructure.Variable) selected.component()).parameterKey());
          }
          var contradictory = new SyntaxValue.MemberReference(matchingValue.name(), matchingValue.mode(), matchingValue.qualifier(),
              selectedType, matchingValue.selection(), false);
          var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
          new RetainedValueCodec(false).write(writer, referenceNode(positive));
          var malformedNode = replaceNodeValueFrame(expandedValue(writer.toByteArray(), AstCodec.FORMAT_VERSION), referenceNode(positive), contradictory);
          var coverageValue = referenceCoverageValue(other, otherNode.nodeId());
          if (fact.equals("different-type-parameter-key")) {
            var knownArray = referenceCoverageValue(reconciledResult(other, AstValueAdmission.admit(withReplacedNodes(other,
                new IdentityHashMap<>(Map.of(otherNode, copyNode(otherNode, otherNode.type(), contradictory, otherNode.children(), otherNode.semanticReference()))), Set.of()))), otherNode.nodeId());
            coverageValue = knownArray;
          }
          var changedCoverage = alteredReferenceCoverage(positive, truthful.nodeId(), truthful.semanticReference(), Optional.of(coverageValue));
          var values = SourceValueCapture.capture(positive.aggregate());
          var payload = replaceNodeValueFrame(expandedPayload(payloadWithAggregate(positive, values, changedCoverage)), referenceNode(positive), contradictory);
          // Act
          var copying = assertThrows(IllegalArgumentException.class, () -> copyNode(node, node.type(), contradictory, children, node.semanticReference()));
          var decoding = assertThrows(IllegalArgumentException.class, () -> new RetainedValueCodec(false)
              .read(new CanonicalValueReader(malformedNode, AstCodec.FORMAT_VERSION)));
          var envelope = assertThrows(AstContractException.class, () -> AstCodec.decode(payload, positive.identity()));
          var accepted = AstCodec.decode(AstCodec.encode(positive), positive.identity());
          // Assert
          assertEquals("A selected type must agree with its known written components", copying.getMessage());
          assertEquals(copying.getMessage(), decoding.getMessage());
          assertEquals(copying.getMessage(), envelope.getCause().getMessage());
          assertEquals(AstCompletion.INCOMPLETE, accepted.completion());
          assertEquals(positive.aggregate(), accepted.aggregate());
          assertEquals(partialType, referenceNode(accepted).requiredChild(SyntaxRole.QUALIFIER).requiredChild(SyntaxRole.COMPONENT_TYPE).type());
          assertEquals(component.semanticReference(), referenceNode(accepted).requiredChild(SyntaxRole.QUALIFIER)
              .requiredChild(SyntaxRole.COMPONENT_TYPE).semanticReference());
        }));
  }

  @Test
  void givenEntirelyMissingArrayComponentAttribution_whenCopiedAndReconciled_thenNoContradictionIsInvented() throws IOException {
    // Arrange
    var original = referenceResult("java.util.function.IntFunction<String[]> subject() { return String[]::new; }");
    var node = referenceNode(original);
    var qualifier = node.requiredChild(SyntaxRole.QUALIFIER);
    var component = qualifier.requiredChild(SyntaxRole.COMPONENT_TYPE);
    var missing = copyNode(component, SyntaxType.Unresolved.INSTANCE, component.value(), component.children(), Optional.empty());
    var partial = copyNode(qualifier, SyntaxType.Unresolved.INSTANCE, qualifier.value(),
        List.of(new SyntaxChild(SyntaxRole.COMPONENT_TYPE, 0, missing)), qualifier.semanticReference());
    var changed = copyNode(node, node.type(), node.value(), List.of(new SyntaxChild(SyntaxRole.QUALIFIER, 0, partial)), node.semanticReference());
    var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
    replacements.put(component, missing);
    replacements.put(qualifier, partial);
    replacements.put(node, changed);
    // Act
    var admitted = AstValueAdmission.admit(withReplacedNodes(original, replacements, Set.of(component.nodeId())));
    var positive = reconciledResult(original, admitted);
    var decoded = AstCodec.decode(AstCodec.encode(positive), positive.identity());
    // Assert
    assertEquals(AstCompletion.INCOMPLETE, decoded.completion());
    assertEquals(admitted, decoded.aggregate());
    var retained = referenceNode(decoded).requiredChild(SyntaxRole.QUALIFIER).requiredChild(SyntaxRole.COMPONENT_TYPE);
    assertEquals(SyntaxType.Unresolved.INSTANCE, retained.type());
    assertTrue(retained.semanticReference().isEmpty());
    assertEquals(component.value(), retained.value());
    assertEquals(component.origin(), retained.origin());
  }

  private static AstResult reconciledResult(AstResult original, JavaAstAggregate aggregate) {
    var input = new SyntaxAnalysisInput(original.snapshot(), original.environment(), original.program(), Optional.of(original.aggregate()),
        original.diagnostics(), original.coverage());
    var reconciled = JavaCoverageTestSupport.capture(input, original.profile()).withFacts(input.program(), Optional.of(aggregate));
    return AstProductionAdmission.outcome(reconciled, original.profile(), original.identity().semanticProductionRevision()).result().orElseThrow();
  }

  @TestFactory
  Stream<DynamicTest> givenOwnedConstructorSelection_whenKnownQualifierNamesAnotherType_thenCanonicalOwnerRejectsSimpleAndParameterizedForms() {
    return Stream.of("Constructed", "Constructed<String>").flatMap(qualifier -> Stream.of("resolved", "structure-unavailable", "unresolved")
        .map(state -> DynamicTest.dynamicTest(qualifier + " " + state, () -> {
      // Arrange
      var original = referenceResult("static class Constructed<T> { Constructed() {} } static class Other { Other() {} } "
          + "java.util.function.Supplier<" + qualifier + "> subject() { return " + qualifier + "::new; }");
      var node = referenceNode(original);
      var written = node.requiredChild(SyntaxRole.QUALIFIER);
      var partialType = switch (state) {
        case "structure-unavailable" -> new SyntaxType.StructureUnavailable(written.type().knownIdentity().orElseThrow());
        case "unresolved" -> SyntaxType.Unresolved.INSTANCE;
        default -> written.type();
      };
      var partial = copyNode(written, partialType, written.value(), written.children(), written.semanticReference());
      var truthful = copyNode(node, node.type(), node.value(), List.of(new SyntaxChild(SyntaxRole.QUALIFIER, 0, partial)), node.semanticReference());
      var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
      replacements.put(written, partial);
      replacements.put(node, truthful);
      var positive = reconciledResult(original, AstValueAdmission.admit(withReplacedNodes(original, replacements, Set.of())));
      var wrong = original.aggregate().nodes().stream().filter(candidate -> candidate.value() instanceof SyntaxValue.ExecutableDeclaration)
          .filter(candidate -> candidate.value(SyntaxValue.ExecutableDeclaration.class).kind() == SyntaxValue.ExecutableDeclaration.ExecutableKind.CONSTRUCTOR
              && candidate.declarationSpelling().orElseThrow().equals("Other"))
          .map(candidate -> candidate.value(SyntaxValue.ExecutableDeclaration.class)).findFirst().orElseThrow();
      var selected = node.requiredReference();
      var contradiction = new SemanticReference(selected.referenceKind(), selected.status(), Optional.of(wrong.declarationKey()),
          selected.typeName(), selected.typeAlternativeNames(), selected.assignableToTypeNames(), Optional.empty());
      var changed = copyNode(truthful, truthful.type(), truthful.value(), truthful.children(), Optional.of(contradiction));
      replacements.clear();
      replacements.put(referenceNode(positive), changed);
      var values = withAdditionalEdge(withReplacedNodes(positive, replacements, Set.of(node.nodeId())), changed.semanticEdges().getFirst());
      var coverage = alteredReferenceCoverage(positive, node.nodeId(), Optional.of(contradiction), Optional.empty());
      // Act
      var copying = assertThrows(IllegalArgumentException.class, () -> AstValueAdmission.admit(values));
      var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(payloadWithAggregate(positive, values, coverage), positive.identity()));
      var accepted = AstCodec.decode(AstCodec.encode(positive), positive.identity());
      // Assert
      assertTrue(copying.getMessage().contains("member reference must agree with its owned constructor type"));
      assertEquals(copying.getMessage(), decoding.getCause().getMessage());
      assertEquals(state.equals("resolved") ? AstCompletion.COMPLETE : AstCompletion.INCOMPLETE, accepted.completion(), accepted.diagnostics().toString());
      assertEquals(positive.aggregate(), accepted.aggregate());
    })));
  }

  private static CoverageEvidenceValue.Structure referenceCoverageValue(AstResult result, String nodeKey) {
    return result.coverage().validationEvidence().outcomes().stream().flatMap(outcome -> outcome.support().facts().stream())
        .filter(fact -> fact.identity().equals(nodeKey)).map(CoverageFactReference::value).filter(CoverageFactValue.Source.class::isInstance)
        .map(CoverageFactValue.Source.class::cast).map(CoverageFactValue.Source::value).map(CoverageSourceFact::value).findFirst().orElseThrow();
  }

  private static LanguageFeatureCoverageResult alteredReferenceCoverage(AstResult result, String nodeKey,
      Optional<SemanticReference> selection, Optional<CoverageEvidenceValue.Structure> replacementValue) {
    var evidence = result.coverage().validationEvidence();
    var outcomes = evidence.outcomes().stream().map(outcome -> {
      var support = outcome.support();
      var facts = support.facts().stream().map(fact -> {
        if (!fact.identity().equals(nodeKey) || !(fact.value() instanceof CoverageFactValue.Source source)) return fact;
        var value = source.value();
        return new CoverageFactReference(fact.kind(), fact.identity(), fact.sourceFileKey(), new CoverageFactValue.Source(
            new CoverageSourceFact(value.structuralPath(), value.sourceKind(), value.syntaxKind(), value.type(),
                replacementValue.orElse(value.value()), value.children(), selection, value.sourceAssociation())), fact.origin());
      }).toList();
      return new FeatureContextOutcome(outcome.address(), outcome.occurrence(), outcome.observation(), outcome.encounteredValue(),
          new FeatureContextOutcome.Support(support.mode(), facts, support.policyContext(), support.sourceFile(), support.negativeState()), outcome.emissions());
    }).toList();
    return CoverageAdmission.fromEvidence(result.coverage().coverage(), evidence.writtenInventory(), evidence.attributedExpectations(),
        outcomes, evidence.unmatchedFacts(), evidence.diagnosticEmissions());
  }

  private static SyntaxNode referenceNode(AstResult result) {
    return result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.MEMBER_REFERENCE).findFirst().orElseThrow();
  }

  @Test
  void givenExchangedCallAndSelectorRangesAtCorrectSlots_whenSourceInputAndEnvelopeAreAdmitted_thenIndependentParsedInventoryRejectsBoth()
      throws IOException, NoSuchAlgorithmException {
    // Arrange
    var result = referenceResult("void f() {} void use() { f(); f(); }");
    var calls = namedCalls(result, "f");
    assertEquals(2, calls.size());
    var supplied = relocatedOccurrences(result, List.of(calls.getFirst(), calls.getLast()), List.of(calls.getLast(), calls.getFirst()), false);
    var aggregate = AstValueAdmission.admit(supplied);
    var subject = exactEnvelope(result, supplied);
    // Act
    var admission = assertThrows(IllegalArgumentException.class, () -> new SyntaxAnalysisInput(result.snapshot(), result.environment(), result.program(),
        Optional.of(aggregate), result.diagnostics(), result.coverage()));
    var decoding = assertThrows(AstContractException.class, subject::decode);
    // Assert
    assertNotEquals(result.identity(), subject.identity());
    assertEquals("A method name requires its independent original call and selector tree inventory", admission.getMessage());
    assertEquals(admission.getMessage(), deepestCause(decoding).getMessage());
  }

  @TestFactory
  Stream<DynamicTest> givenDistinctParsedCalls_whenCompleteOccurrencesChangeSlots_thenCopiedAndBinaryAdmissionRejectTheExchange() {
    return Stream.of("adjacent calls", "complete statements", "sibling arguments", "unlocated names").map(variant -> DynamicTest.dynamicTest(variant, () -> {
      // Arrange
      var statements = !variant.equals("sibling arguments");
      var members = statements ? "void f() {} void use() { f(); f(); f(); }"
          : "int f() { return 0; } void g(int a, int b, int c) {} void use() { g(f(), f(), f()); }";
      var original = referenceResult(members);
      var result = original;
      if (variant.equals("unlocated names")) {
        for (var call : namedCalls(original, "f")) {
          result = withoutNameRange(result, call.origin().orElseThrow());
        }
      }
      var calls = namedCalls(result, "f");
      assertEquals(3, calls.size());
      var selected = variant.equals("complete statements") ? result.aggregate().nodes().stream()
          .filter(node -> node.syntaxKind() == SyntaxKind.EXPRESSION_STATEMENT && calls.contains(node.requiredChild(SyntaxRole.EXPRESSION)))
          .sorted(Comparator.comparingLong(node -> node.origin().orElseThrow().startOffset())).toList() : calls;
      var rotated = List.of(selected.get(1), selected.getLast(), selected.getFirst());
      var supplied = relocatedOccurrences(result, selected, rotated, true);
      var subject = exactEnvelope(result, supplied);
      // Act
      var control = AstCodec.decode(AstCodec.encode(result), result.identity());
      var copying = assertThrows(AstContractException.class, () -> AstValueAdmission.admit(supplied));
      var decoding = assertThrows(AstContractException.class, subject::decode);
      // Assert
      assertEquals(variant.equals("unlocated names") ? AstCompletion.INCOMPLETE : AstCompletion.COMPLETE, control.completion());
      assertNotEquals(result.identity(), subject.identity());
      assertEquals(calls.stream().map(SyntaxNode::origin).toList(), namedCalls(control, "f").stream().map(SyntaxNode::origin).toList());
      assertEquals("A named invocation requires its exact parsed occurrence within the enclosing written syntax", copying.getMessage());
      assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
    }));
  }

  private static List<SyntaxNode> namedCalls(AstResult result, String spelling) {
    return result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION
        && node.invocationName().knownSpelling().equals(Optional.of(spelling)))
        .sorted(Comparator.comparingLong(node -> node.origin().orElseThrow().startOffset())).toList();
  }

  @Test
  void givenEnumArgumentsAndCallsInNestedExpressionForms_whenReadmitted_thenEverySelectorRetainsItsOriginalRoleAndRange() throws IOException {
    // Arrange
    var text = "class Example { static int f() { return 0; } Example next() { return this; } int[] array() { return new int[1]; } class Inner {} "
        + "enum Choice { A(f(), f()); Choice(int a, int b) {} } "
        + "java.util.function.Supplier<String> use() { return () -> \"a\" + \"b\" + next().next().f(); } "
        + "int pick() { return switch (array()[f()]) { case 0 -> f(); default -> f(); }; } Inner inner() { return next().new Inner(); } }";
    var file = SourceFile.fromContent(capturedPath(Path.of("Example.java")), text);
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
    var result = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
        AstProfile.JAVA_SOURCE_ENUM_INITIALIZATION).result().orElseThrow();
    var expected = List.of("f", "f", "next", "next", "f", "array", "f", "f", "f", "next");
    // Act
    var copy = AstValueAdmission.admit(SourceValueCapture.capture(result.aggregate()));
    var read = AstCodec.decode(AstCodec.encode(result), result.identity());
    var observed = read.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION)
        .map(node -> assertInstanceOf(InvocationName.Verified.class, node.invocationName()))
        .sorted(Comparator.comparingLong(name -> name.origin().startOffset())).toList();
    // Assert
    assertEquals(AstCompletion.COMPLETE, read.completion(), read.diagnostics().toString());
    assertEquals(copy, read.aggregate());
    assertEquals(expected, observed.stream().map(InvocationName.Verified::spelling).toList());
    var cursor = text.indexOf("enum Choice");
    for (var index = 0; index < expected.size(); index++) {
      var spelling = expected.get(index);
      var start = text.indexOf(spelling + "()", cursor);
      cursor = start + spelling.length();
      assertEquals(new SourceSpan(file.sourceFileKey(), start, cursor), observed.get(index).origin());
    }
    assertTrue(copy.nodes().stream().filter(node -> copy.writtenSourceAssociation(node.nodeId())
        .flatMap(WrittenSourceAssociation::normalizedExpression).isPresent())
        .anyMatch(node -> node.descendantsAndSelf().stream().anyMatch(child -> child.syntaxKind() == SyntaxKind.INVOCATION)));
  }

  private static CopiedAstValues relocatedOccurrences(AstResult result, List<SyntaxNode> targets, List<SyntaxNode> originals, boolean moveParsedSlots) {
    var replacements = new IdentityHashMap<SyntaxNode, SyntaxNode>();
    var origins = new HashMap<String, SyntaxNode>();
    for (var index = 0; index < targets.size(); index++) {
      relocateOccurrence(targets.get(index), originals.get(index), origins, replacements);
    }
    var captured = withReplacedNodes(result, replacements, Set.of());
    var associations = captured.associations().stream().map(value -> {
      var donor = origins.get(value.nodeKey());
      if (donor == null) return value;
      var original = result.aggregate().writtenSourceAssociation(donor.nodeId()).orElseThrow();
      return new WrittenSourceAssociation(value.nodeKey(), value.sourceFileKey(), moveParsedSlots ? original.ownerPath() : value.ownerPath(),
          value.sourceKind(), original.origin(), original.normalizedExpression(), original.methodSelector());
    }).toList();
    var bodies = captured.bodies().stream().map(body -> {
      var invocations = body.invocations().stream().map(value -> {
        var original = origins.get(value.consumerNodeId());
        if (original == null) return value;
        var address = value.applicability().origin();
        var relocated = new EvidenceOrigin(address.scopeKey(), address.nodeKey(), address.slot(), original.origin());
        return new InvocationEvidence(EvidenceValue.known(value.applicability().knownValue().orElseThrow(), relocated));
      }).toList();
      return new CopiedAstValues.Body(body.methodKey(), body.root(), body.origin(), body.uses(), invocations, body.staticAccesses(),
          body.concatenations(), body.constructors(), body.attributedOccurrences());
    }).toList();
    return new CopiedAstValues(captured.snapshot(), captured.sources(), bodies, captured.memberOrders(), associations,
        captured.declarationTypes(), captured.scopes());
  }

  private static SyntaxNode relocateOccurrence(SyntaxNode target, SyntaxNode original, Map<String, SyntaxNode> origins,
      Map<SyntaxNode, SyntaxNode> replacements) {
    var children = target.children().stream().map(child -> new SyntaxChild(child.role(), child.position(),
        relocateOccurrence(child.node(), original.children(child.role()).get(child.position()), origins, replacements))).toList();
    var changed = SyntaxNode.source(target.sourceFileKey(), target.structuralPath(), target.sourceKind(), target.syntaxKind(),
        target.type(), target.value(), children, target.semanticReference(), original.origin().orElseThrow());
    origins.put(target.nodeId(), original);
    replacements.put(target, changed);
    return changed;
  }

  private static SyntaxNode copyNode(SyntaxNode original, SyntaxType type, SyntaxValue value, List<SyntaxChild> children, Optional<SemanticReference> reference) {
    return original.origin().isPresent()
        ? SyntaxNode.source(original.sourceFileKey(), original.structuralPath(), original.sourceKind(), original.syntaxKind(), type, value, children, reference, original.origin().orElseThrow())
        : SyntaxNode.withoutDirectSource(original.sourceFileKey(), original.structuralPath(), original.sourceKind(), original.syntaxKind(), type, value, children, reference);
  }

  @Test
  void givenAdjacentCalls_whenBothAllocationsClaimTheSameParsedIdentifier_thenCopiedAndBinaryAdmissionRejectDuplicateOwnership()
      throws IOException, NoSuchAlgorithmException {
    // Arrange
    var members = " { void f() {} void use() { f(); f(); } }";
    var file = SourceFile.fromContent(capturedPath(Path.of("First.java")), "class First" + members);
    var other = SourceFile.fromContent(capturedPath(Path.of("Other.java")), "class Other" + members);
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file, other));
    var result = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
        AstProfile.JAVA_SOURCE_EXPANDED).result().orElseThrow();
    var firstStart = file.content().indexOf("f(); f();");
    var secondStart = firstStart + "f(); ".length();
    var calls = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION).toList();
    var first = calls.stream().filter(node -> node.origin().equals(Optional.of(new SourceSpan(file.sourceFileKey(), firstStart, firstStart + 3)))).findFirst().orElseThrow();
    var second = calls.stream().filter(node -> node.origin().equals(Optional.of(new SourceSpan(file.sourceFileKey(), secondStart, secondStart + 3)))).findFirst().orElseThrow();
    var firstName = first.requiredChild(SyntaxRole.METHOD_NAME);
    var secondName = second.requiredChild(SyntaxRole.METHOD_NAME);
    var supplied = relocatedOccurrences(result, List.of(second), List.of(first), true);
    var subject = exactEnvelope(result, supplied);
    // Act
    var control = AstCodec.decode(AstCodec.encode(result), result.identity());
    var copying = assertThrows(AstContractException.class, () -> AstValueAdmission.admit(supplied));
    var decoding = assertThrows(AstContractException.class, subject::decode);
    // Assert
    assertEquals(AstCompletion.COMPLETE, control.completion());
    assertEquals(1L, control.aggregate().rangeTuples().stream().filter(tuple -> tuple.range().equals(new SourceSpan(other.sourceFileKey(), firstStart, firstStart + 1)))
        .filter(tuple -> control.aggregate().node(tuple.nodeKey()).orElseThrow().syntaxKind() == SyntaxKind.METHOD_NAME).count());
    assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), firstStart, firstStart + 1)), control.aggregate().node(firstName.nodeId()).orElseThrow().origin());
    assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), secondStart, secondStart + 1)), control.aggregate().node(secondName.nodeId()).orElseThrow().origin());
    assertNotEquals(firstName.nodeId(), secondName.nodeId());
    assertNotEquals(result.identity(), subject.identity());
    assertEquals("A written method identifier token can belong to only one invocation", copying.getMessage());
    assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
  }

  private static CopiedAstValues withReplacedNodes(AstResult result, Map<SyntaxNode, SyntaxNode> replacements, Set<String> removedReferenceSources) {
    var captured = SourceValueCapture.capture(result.aggregate());
    var sources = captured.sources().stream().map(source -> new SyntaxSourceContribution(source.sourceFileKey(), replaceNode(source.root(), replacements),
        source.nodes().stream().map(node -> replaceNode(node, replacements)).toList(), source.structuralEdges(),
        source.semanticEdges().stream().filter(edge -> !removedReferenceSources.contains(edge.sourceKey())).toList())).toList();
    var bodies = captured.bodies().stream().map(body -> new CopiedAstValues.Body(body.methodKey(), replaceNode(body.root(), replacements), body.origin(), body.uses(), body.invocations(),
        body.staticAccesses(), body.concatenations(), body.constructors(), body.attributedOccurrences())).toList();
    return new CopiedAstValues(captured.snapshot(), sources, bodies, captured.memberOrders(), captured.associations(), captured.declarationTypes(), captured.scopes());
  }

  private static SyntaxNode replaceNode(SyntaxNode original, Map<SyntaxNode, SyntaxNode> replacements) {
    var previous = replacements.get(original);
    if (previous != null) return previous;
    var children = original.children().stream().map(child -> new SyntaxChild(child.role(), child.position(), replaceNode(child.node(), replacements))).toList();
    var unchanged = IntStream.range(0, children.size()).allMatch(index -> children.get(index).node() == original.children().get(index).node());
    var changed = unchanged ? original : copyNode(original, original.type(), original.value(), children, original.semanticReference());
    replacements.put(original, changed);
    return changed;
  }

  @Test
  void givenAnnotatedWrittenArrayWithUnavailableQualifierType_whenNamedSelectionIsSupplied_thenWrittenArrayFactsStillRejectTheContradiction() throws IOException {
    // Arrange
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(SourceFile.fromContent(capturedPath(Path.of("Example.java")),
        "import java.lang.annotation.*; @Target(ElementType.TYPE_USE) @interface Mark {} "
            + "class Example { java.util.function.IntFunction<int[]> subject() { return int @Mark []::new; } }")));
    var result = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
        AstProfile.JAVA_SOURCE_EXPANDED).result().orElseThrow();
    var node = result.aggregate().nodes().stream().filter(candidate -> candidate.syntaxKind() == SyntaxKind.MEMBER_REFERENCE).findFirst().orElseThrow();
    var qualifier = node.requiredChild(SyntaxRole.QUALIFIER);
    var unavailable = SyntaxNode.source(qualifier.sourceFileKey(), qualifier.structuralPath(), qualifier.sourceKind(), qualifier.syntaxKind(),
        SyntaxType.Unresolved.INSTANCE, qualifier.value(), qualifier.children(), qualifier.semanticReference(), qualifier.origin().orElseThrow());
    var children = node.children().stream().map(child -> child.role() == SyntaxRole.QUALIFIER ? new SyntaxChild(child.role(), child.position(), unavailable) : child).toList();
    var truthful = SyntaxNode.source(node.sourceFileKey(), node.structuralPath(), node.sourceKind(), node.syntaxKind(), node.type(), node.value(), children, node.semanticReference(), node.origin().orElseThrow());
    var reference = node.value(SyntaxValue.MemberReference.class);
    var contradictory = new SyntaxValue.MemberReference("new", SyntaxValue.ReferenceMode.CONSTRUCTOR, SyntaxValue.ReferenceQualifier.TYPE,
        new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.EXECUTABLE, "(int)int[]", "(int)int[]")), SyntaxValue.ReferenceSelection.EXECUTABLE, false);
    var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
    new RetainedValueCodec(false).write(writer, truthful);
    var malformed = replaceValueFrame(expandedValue(writer.toByteArray(), AstCodec.FORMAT_VERSION), reference, contradictory);
    // Act
    var copying = assertThrows(IllegalArgumentException.class, () -> SyntaxNode.source(node.sourceFileKey(), node.structuralPath(), node.sourceKind(), node.syntaxKind(),
        node.type(), contradictory, children, node.semanticReference(), node.origin().orElseThrow()));
    var decoding = assertThrows(IllegalArgumentException.class, () -> new RetainedValueCodec(false).read(new CanonicalValueReader(malformed, AstCodec.FORMAT_VERSION)));
    var copied = (SyntaxNode) new RetainedValueCodec(false).read(new CanonicalValueReader(writer.toByteArray(), AstCodec.FORMAT_VERSION));
    // Assert
    assertEquals(AstCompletion.COMPLETE, result.completion(), result.diagnostics().toString());
    assertEquals(JavaSourceKind.ANNOTATED_TYPE, qualifier.sourceKind());
    assertEquals("A reference selection must agree with its actual array qualifier", copying.getMessage());
    assertEquals(copying.getMessage(), decoding.getMessage());
    assertEquals(SyntaxType.Unresolved.INSTANCE, copied.requiredChild(SyntaxRole.QUALIFIER).type());
    assertEquals(SyntaxValue.ReferenceSelection.ARRAY_CONSTRUCTOR, copied.value(SyntaxValue.MemberReference.class).selection());
  }

  @TestFactory
  Stream<DynamicTest> givenSelectionsContradictingKnownQualifiers_whenCopiedOrDecoded_thenIntrinsicAdmissionRejectsThem() {
    return Stream.of(
        new ReferenceCase("java.util.function.IntFunction<int[]>", "int[]::new"),
        new ReferenceCase("java.util.function.Function<int[],int[]>", "int[]::clone"),
        new ReferenceCase("java.util.function.Supplier<int[]>", "array::clone"),
        new ReferenceCase("java.util.function.Supplier<Example>", "Example::new"))
        .map(variant -> DynamicTest.dynamicTest(variant.expression(), () -> {
          // Arrange
          var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(SourceFile.fromContent(capturedPath(Path.of("Example.java")),
              "class Example { " + variant.target() + " subject(int[] array) { return " + variant.expression() + "; } }")));
          var result = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
              AstProfile.JAVA_SOURCE_EXPANDED).result().orElseThrow();
          var node = result.aggregate().nodes().stream().filter(candidate -> candidate.syntaxKind() == SyntaxKind.MEMBER_REFERENCE).findFirst().orElseThrow();
          var reference = node.value(SyntaxValue.MemberReference.class);
          var namedConstructor = variant.expression().equals("Example::new");
          var altered = new SyntaxValue.MemberReference(reference.name(), reference.mode(),
              namedConstructor ? SyntaxValue.ReferenceQualifier.ARRAY_TYPE : reference.qualifier() == SyntaxValue.ReferenceQualifier.ARRAY_TYPE ? SyntaxValue.ReferenceQualifier.TYPE : reference.qualifier(),
              namedConstructor ? SyntaxType.Unresolved.INSTANCE : reference.mode() == SyntaxValue.ReferenceMode.CONSTRUCTOR
                  ? new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.EXECUTABLE, "(int)int[]", "(int)int[]")) : reference.selectedType(),
              namedConstructor ? SyntaxValue.ReferenceSelection.ARRAY_CONSTRUCTOR : SyntaxValue.ReferenceSelection.EXECUTABLE, false);
          var nodeWriter = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
          new RetainedValueCodec(false).write(nodeWriter, node);
          var copiedNode = namedConstructor ? withSelectedReference(expandedValue(nodeWriter.toByteArray(), AstCodec.FORMAT_VERSION), node, Optional.empty()) : expandedValue(nodeWriter.toByteArray(), AstCodec.FORMAT_VERSION);
          var copiedEnvelope = namedConstructor ? withSelectedReference(expandedPayload(result), node, Optional.empty()) : expandedPayload(result);
          var malformedNode = replaceValueFrame(copiedNode, reference, altered);
          var malformedEnvelope = replaceValueFrame(copiedEnvelope, reference, altered);
          // Act
          var copying = assertThrows(IllegalArgumentException.class, () -> SyntaxNode.source(node.sourceFileKey(), node.structuralPath(), node.sourceKind(),
              node.syntaxKind(), node.type(), altered, node.children(), namedConstructor ? Optional.empty() : node.semanticReference(), node.origin().orElseThrow()));
          var decoding = assertThrows(IllegalArgumentException.class, () -> new RetainedValueCodec(false).read(new CanonicalValueReader(malformedNode, AstCodec.FORMAT_VERSION)));
          var envelope = assertThrows(AstContractException.class, () -> AstCodec.decode(malformedEnvelope, result.identity()));
          // Assert
          assertEquals(AstCompletion.COMPLETE, result.completion(), result.diagnostics().toString());
          assertEquals("A reference selection must agree with its actual array qualifier", copying.getMessage());
          assertEquals(copying.getMessage(), decoding.getMessage());
          assertEquals(copying.getMessage(), envelope.getCause().getMessage());
          assertEquals(result.aggregate(), AstCodec.decode(AstCodec.encode(result), result.identity()).aggregate());
        }));
  }

  private static SourceContext withDeclarationSlot(SourceContext context, Optional<DeclarationNameEvidence> declarationName) {
    return new SourceContext(context.address(), context.feature(), context.origins(), context.writtenValue(), context.requiresAttribution(), declarationName);
  }

  private static SourceCoverageInventory replacingContext(SourceCoverageInventory inventory, SourceContext original, SourceContext replacement) {
    assertEquals(1, inventory.contexts().stream().filter(original::equals).count());
    var contexts = inventory.contexts().stream().map(context -> context.equals(original) ? replacement : context).toList();
    return new SourceCoverageInventory(inventory.snapshot(), inventory.release(), inventory.contractIdentity(), contexts, inventory.writtenExpressions());
  }

  private static void assertIndependentSlotRefused(AstResult result, SourceContext original,
      Optional<DeclarationNameEvidence> substituted, String expectedMessage) {
    var changed = withDeclarationSlot(original, substituted);
    var evidence = result.coverage().validationEvidence();
    var copied = replacingContext(evidence.writtenInventory(), original, changed);
    var payload = replaceBothInventoryContexts(expandedPayload(result), original, changed);
    var copying = assertThrows(IllegalArgumentException.class, () -> CoverageAdmission.fromEvidence(result.coverage().coverage(), copied,
        new AttributedCoverageExpectations(copied, evidence.attributedExpectations().projections()), evidence.outcomes(), evidence.unmatchedFacts(), evidence.diagnosticEmissions()));
    var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(payload, result.identity()));
    assertEquals(expectedMessage, copying.getMessage());
    assertEquals(expectedMessage, deepestCause(decoding).getMessage());
  }

  private static byte[] replaceBothInventoryContexts(byte[] bytes, SourceContext original, SourceContext changed) {
    return replaceBothInventoryContextFrames(bytes, expandedFrame(original), expandedFrame(changed));
  }

  private static byte[] replaceBothInventoryContextFrames(byte[] bytes, byte[] frame, byte[] replacement) {
    var output = new ByteArrayOutputStream();
    var copiedThrough = 0;
    var matches = 0;
    for (var index = 0; index <= bytes.length - frame.length; index++) {
      if (Arrays.equals(bytes, index, index + frame.length, frame, 0, frame.length)) {
        output.write(bytes, copiedThrough, index - copiedThrough);
        output.writeBytes(replacement);
        copiedThrough = index + frame.length;
        matches++;
      }
    }
    output.write(bytes, copiedThrough, bytes.length - copiedThrough);
    assertEquals(2, matches, "The written and attributed inventory each carry the original encounter");
    return output.toByteArray();
  }

  private static byte[] replaceValueFrame(byte[] bytes, Object original, Object replacement) {
    return replaceExactFrame(bytes, expandedFrame(original), expandedFrame(replacement));
  }

  private static Throwable deepestCause(Throwable failure) {
    var result = failure;
    while (result.getCause() != null) result = result.getCause();
    return result;
  }

  private static byte[] replaceNodeValueFrame(byte[] bytes, SyntaxNode node, SyntaxValue replacementValue) {
    return replaceNodeValueFrame(bytes, node, expandedFrame(replacementValue));
  }

  private static byte[] replaceNodeValueFrame(byte[] bytes, SyntaxNode node, byte[] replacementValue) {
    return replaceExactFrame(bytes, nodeFieldsThrough(node, node.type(), expandedFrame(node.value())),
        nodeFieldsThrough(node, node.type(), replacementValue));
  }

  private static byte[] replaceNodeTypeFrame(byte[] bytes, SyntaxNode node, SyntaxType replacementType) {
    return replaceExactFrame(bytes, nodeFieldsThrough(node, node.type(), null), nodeFieldsThrough(node, replacementType, null));
  }

  private static byte[] nodeFieldsThrough(SyntaxNode node, SyntaxType type, byte[] value) {
    var writer = new CanonicalValueWriter("");
    writeNodePrefix(writer, new RetainedValueCodec(false), node);
    var output = new ByteArrayOutputStream();
    var prefix = writer.toByteArray();
    output.write(prefix, Integer.BYTES, prefix.length - Integer.BYTES);
    appendField(output, "type", expandedFrame(type));
    if (value != null) {
      appendField(output, "value", value);
    }
    return output.toByteArray();
  }

  private static void appendField(ByteArrayOutputStream output, String name, byte[] value) {
    output.writeBytes(new CanonicalValueWriter(name).toByteArray());
    output.writeBytes(value);
  }

  private static void writeNodePrefix(CanonicalValueWriter writer, RetainedValueCodec codec, SyntaxNode node) {
    writer.count(9);
    writer.text("sourceFileKey");
    codec.write(writer, node.sourceFileKey());
    writer.text("structuralPath");
    codec.write(writer, node.structuralPath());
    writer.text("sourceKind");
    codec.write(writer, node.sourceKind());
    writer.text("syntaxKind");
    codec.write(writer, node.syntaxKind());
  }

  private static byte[] withSelectedReference(byte[] bytes, SyntaxNode node, Optional<SemanticReference> selectedReference) {
    var original = new ByteArrayOutputStream();
    var replacement = new ByteArrayOutputStream();
    var origin = expandedFrame(node.origin());
    appendField(original, "semanticReference", expandedFrame(node.semanticReference()));
    appendField(original, "origin", origin);
    appendField(replacement, "semanticReference", expandedFrame(selectedReference));
    appendField(replacement, "origin", origin);
    return replaceExactFrame(bytes, original.toByteArray(), replacement.toByteArray());
  }

  private static byte[] replaceExactFrame(byte[] bytes, byte[] originalFrame, byte[] replacementFrame) {
    var offset = uniqueFrameOffset(bytes, originalFrame);
    var altered = new ByteArrayOutputStream();
    altered.write(bytes, 0, offset);
    altered.writeBytes(replacementFrame);
    altered.write(bytes, offset + originalFrame.length, bytes.length - offset - originalFrame.length);
    return altered.toByteArray();
  }

  private static int uniqueFrameOffset(byte[] bytes, byte[] originalFrame) {
    var offset = -1;
    var matches = 0;
    for (var index = 0; index <= bytes.length - originalFrame.length; index++) {
      if (Arrays.equals(bytes, index, index + originalFrame.length, originalFrame, 0, originalFrame.length)) {
        offset = index;
        matches++;
      }
    }
    assertEquals(1, matches, "The fixture contains exactly one selected reference value frame");
    return offset;
  }

  @TestFactory
  Stream<DynamicTest> givenConstructorReferencesWithMethodOnlyQualifiers_whenConstructedOrDecoded_thenIntrinsicAdmissionRejectsEachContradiction() {
    return Stream.of(SyntaxValue.ReferenceQualifier.EXPRESSION, SyntaxValue.ReferenceQualifier.SUPER, SyntaxValue.ReferenceQualifier.QUALIFIED_SUPER)
        .map(qualifier -> DynamicTest.dynamicTest(qualifier.name(), () -> {
          // Arrange
          var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(SourceFile.fromContent(capturedPath(Path.of("Example.java")),
              "class Example { java.util.function.Supplier<Example> subject() { return Example::new; } }")));
          var result = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
              AstProfile.JAVA_SOURCE_EXPANDED).result().orElseThrow();
          var value = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.MEMBER_REFERENCE).findFirst().orElseThrow()
              .value(SyntaxValue.MemberReference.class);
          var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
          var codec = new RetainedValueCodec(false);
          var shape = (Fields) AstValueSchema.shape(value);
          var components = shape.components(value, false);
          writer.text(shape.tag());
          writer.count(components.size());
          for (var index = 0; index < components.size(); index++) {
            var field = components.get(index).name();
            writer.text(field);
            codec.write(writer, field.equals("qualifier") ? qualifier : components.get(index).value());
          }
          // Act
          var construction = assertThrows(IllegalArgumentException.class, () -> new SyntaxValue.MemberReference(value.name(), value.mode(), qualifier,
              value.selectedType(), value.selection(), value.staticMember()));
          var decoding = assertThrows(IllegalArgumentException.class, () -> codec.read(new CanonicalValueReader(writer.toByteArray(), AstCodec.FORMAT_VERSION)));
          // Assert
          assertEquals("Reference mode, name and qualifier must agree", construction.getMessage());
          assertEquals(construction.getMessage(), decoding.getCause().getMessage());
          assertEquals(result.aggregate(), AstCodec.decode(AstCodec.encode(result), result.identity()).aggregate());
        }));
  }

  @TestFactory
  Stream<DynamicTest> givenExtraReferenceDeclarationEdges_whenCopiedOrFullyDecoded_thenSelectedAssociationConsistencyRejectsThem() {
    return Stream.of(
        new ReferenceCase("java.util.function.Supplier<Example>", "Example::selected"),
        new ReferenceCase("java.util.function.Supplier<Example>", "Example::new"),
        new ReferenceCase("java.util.function.IntFunction<int[]>", "int[]::new"),
        new ReferenceCase("java.util.function.Function<int[],int[]>", "int[]::clone"))
        .flatMap(variant -> Stream.of(false, true).map(occurrence -> DynamicTest.dynamicTest(variant.expression() + (occurrence ? " occurrence" : " declaration"), () -> {
          // Arrange
          var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(SourceFile.fromContent(capturedPath(Path.of("Example.java")),
              "class Example { Example() {} static Example selected() { return new Example(); } static void unrelated() {} "
                  + variant.target() + " subject() { return " + variant.expression() + "; } }")));
          var result = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
              AstProfile.JAVA_SOURCE_EXPANDED).result().orElseThrow();
          var reference = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.MEMBER_REFERENCE).findFirst().orElseThrow();
          var unrelated = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.METHOD_DECLARATION)
              .filter(node -> node.declarationSpelling().orElseThrow().equals("unrelated")).findFirst().orElseThrow();
          SyntaxSemanticTarget target = occurrence ? new SyntaxSemanticTarget.SourceOccurrence(unrelated.nodeId())
              : new SyntaxSemanticTarget.Declaration(new SemanticReference(ReferenceKind.METHOD, ResolutionStatus.RESOLVED,
                  Optional.of(unrelated.value(SyntaxValue.ExecutableDeclaration.class).declarationKey()), Optional.empty(), List.of(), List.of(), Optional.empty()));
          var captured = SourceValueCapture.capture(result.aggregate());
          var malformed = withAdditionalEdge(captured, new SyntaxSemanticEdge(reference.nodeId(), SyntaxSemanticRelation.DECLARATION_REFERENCE, target));
          var payload = payloadWithAggregate(result, malformed);
          // Act
          var admission = assertThrows(IllegalArgumentException.class, () -> AstValueAdmission.admit(malformed));
          var decoding = assertThrows(AstContractException.class, () -> AstCodec.decode(payload, result.identity()));
          // Assert
          assertTrue(admission.getMessage().contains("declaration reference must match its selected target"), admission.toString());
          assertEquals(admission.getMessage(), decoding.getCause().getMessage());
          assertEquals(result.aggregate(), AstCodec.decode(AstCodec.encode(result), result.identity()).aggregate());
          if (reference.semanticReference().isPresent()) {
            var selectedKey = reference.requiredReference().symbolKey().orElseThrow();
            var selected = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.METHOD_DECLARATION)
                .filter(node -> node.value(SyntaxValue.ExecutableDeclaration.class).declarationKey().equals(selectedKey)).findFirst().orElseThrow();
            var matching = withAdditionalEdge(captured, new SyntaxSemanticEdge(reference.nodeId(), SyntaxSemanticRelation.DECLARATION_REFERENCE,
                new SyntaxSemanticTarget.SourceOccurrence(selected.nodeId())));
            assertEquals(reference, AstValueAdmission.admit(matching).node(reference.nodeId()).orElseThrow());
          }
        })));
  }

  private record ReferenceCase(String target, String expression) {}

  @TestFactory
  Stream<DynamicTest> givenDetachedBodyWithCanonicalFormals_whenItsSelectionContradictsTheSignature_thenResultAndDecoderReject() {
    // Arrange
    var primitiveSignature = "int first(int value)";
    var referenceSignature = "Object first(java.util.List<?> value)";
    var arraySignature = "Object first(String[] value)";
    var cases = List.of(new FormalSelection("UnknownKey", primitiveSignature, "value", 1, Optional.empty()),
        new FormalSelection("WrongName", primitiveSignature, "different", 0, Optional.empty()),
        new FormalSelection("WrongPrimitiveType", primitiveSignature, "value", 0,
            Optional.of(new JavaTypeIdentity(JavaTypeCategory.CHAR, "char", "char"))),
        new FormalSelection("WrongDeclaredErasure", referenceSignature, "value", 0,
            Optional.of(new JavaTypeIdentity(JavaTypeCategory.DECLARED, "java.util.Set<?>", "java.util.Set"))),
        new FormalSelection("WrongArrayErasure", arraySignature, "value", 0,
            Optional.of(new JavaTypeIdentity(JavaTypeCategory.ARRAY, "java.lang.Integer[]", "java.lang.Integer[]"))));

    // Act
    var observations = cases.stream().map(value -> DynamicTest.dynamicTest("givenDetachedFormalWith" + value.variant()
        + "_whenTheResultIsAdmittedAndDecoded_thenTheCanonicalFormalIsRequired", () -> {
          // Arrange
          var original = formalResult(value.signature());
          var method = original.program().methods().getFirst();
          var values = SourceValueCapture.capture(original.aggregate());
          var positive = detachedBodyWithoutHeader(values, UnaryOperator.identity());
          var control = admitDetachedFormal(original, positive);
          var negative = detachedBodyWithoutHeader(values, node -> {
            var reference = node.semanticReference().orElseThrow();
            var typeName = value.type().map(JavaTypeIdentity::displayName);
            var erasedNames = value.type().map(JavaTypeIdentity::erasedName).stream().toList();
            var selected = new SemanticReference(reference.referenceKind(), reference.status(),
                Optional.of(method.methodKey() + ":parameter:" + value.ordinal()), typeName.or(reference::typeName),
                value.type().isPresent() ? erasedNames : reference.typeAlternativeNames(),
                value.type().isPresent() ? erasedNames : reference.assignableToTypeNames(), Optional.empty());
            return SyntaxNode.withoutDirectSource(node.sourceFileKey(), node.structuralPath(), node.sourceKind(), node.syntaxKind(),
                value.type().<SyntaxType>map(SyntaxType.Resolved::new).orElse(node.type()), new SyntaxValue.SourceSymbol(value.name()),
                node.children(), Optional.of(selected));
          });
          var aggregate = AstValueAdmission.admit(negative);
          var bytes = payloadWithAggregate(control, negative);

          // Act
          var decoded = AstCodec.decode(AstCodec.encode(control), control.identity());
          var copied = assertThrows(IllegalArgumentException.class, () -> AstProductionAdmission.outcome(
              new SyntaxAnalysisInput(control.snapshot(), control.environment(), control.program(), Optional.of(aggregate),
                  control.diagnostics(), control.coverage()), control.profile(), control.identity().semanticProductionRevision()));
          var retained = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, control.identity()));

          // Assert
          assertEquals(AstCompletion.COMPLETE, original.completion());
          assertEquals(AstCompletion.INCOMPLETE, decoded.completion());
          assertEquals(MethodBodyOrigin.UNAVAILABLE_SOURCE_POSITION, decoded.aggregate().methodBodyOrigin(method.methodKey()).orElseThrow());
          var operand = formalAccess(decoded);
          var parameter = method.parameters().getFirst();
          var operandType = operand.resolvedType().orElseThrow();
          assertEquals(parameter.parameterKey(), operand.requiredReference().symbolKey().orElseThrow());
          assertEquals(parameter.name(), operand.value(SyntaxValue.SourceSymbol.class).name());
          assertEquals(parameter.staticType().category(), operandType.category());
          assertEquals(parameter.staticType().erasedName(), operandType.erasedName());
          if (value.signature().equals(referenceSignature)) {
            assertNotEquals(parameter.staticType().displayName(), operandType.displayName());
            assertTrue(operandType.displayName().contains(" of ?"), operandType.displayName());
          }
          var diagnostic = value.type().isPresent() ? "detached formal reference type" : "exact canonical name and source";
          assertTrue(copied.getMessage().contains(diagnostic), copied.toString());
          var construction = assertInstanceOf(AstContractException.class, retained.getCause());
          assertEquals(copied.getMessage(), construction.getCause().getMessage());
        }));

    // Assert
    return observations;
  }

  @TestFactory
  Stream<DynamicTest> givenDetachedFormalWithMissingOrErroneousType_whenTheResultIsAdmittedAndDecoded_thenTypeEvidenceRemainsExplicit() {
    // Arrange
    var evidence = List.of(SyntaxType.Unresolved.INSTANCE, SyntaxType.Erroneous.INSTANCE);

    // Act
    var observations = evidence.stream().map(type -> DynamicTest.dynamicTest("givenDetachedFormalWith" + type.getClass().getSimpleName()
        + "Type_whenTheResultIsAdmittedAndDecoded_thenTheTypeOutcomeIsRetained", () -> {
          // Arrange
          var original = formalResult("int first(int value)");
          var parameter = original.program().methods().getFirst().parameters().getFirst();
          var status = type == SyntaxType.Erroneous.INSTANCE ? ResolutionStatus.ERROR : ResolutionStatus.RESOLVED;
          var values = detachedBodyWithoutHeader(SourceValueCapture.capture(original.aggregate()), operand -> {
            var reference = new SemanticReference(ReferenceKind.PARAMETER, status, Optional.of(parameter.parameterKey()), Optional.empty(),
                List.of(), List.of(), Optional.empty());
            return SyntaxNode.withoutDirectSource(operand.sourceFileKey(), operand.structuralPath(), operand.sourceKind(), operand.syntaxKind(),
                type, operand.value(), operand.children(), Optional.of(reference));
          });

          // Act
          var result = admitDetachedFormal(original, values);
          var decoded = AstCodec.decode(AstCodec.encode(result), result.identity());
          var operand = formalAccess(decoded);

          // Assert
          assertEquals(AstCompletion.INCOMPLETE, decoded.completion());
          assertEquals(type, operand.type());
          assertEquals(status, operand.semanticReference().orElseThrow().status());
          assertEquals(Optional.of(parameter.parameterKey()), operand.semanticReference().orElseThrow().symbolKey());
        }));

    // Assert
    return observations;
  }

  private AstResult formalResult(String signature) throws IOException {
    var source = SourceFile.fromContent(capturedPath(Path.of("Example.java")), "interface Example { static " + signature + " { return value; } }");
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(source));
    return new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
        AstProfile.JAVA_SOURCE_BOUNDED).result().orElseThrow();
  }

  private static AstResult admitDetachedFormal(AstResult original, CopiedAstValues values) {
    return AstProductionAdmission.outcome(JavaCoverageTestSupport.capture(SourceValueCapture.capture(original), original.profile()).withFacts(original.program(), Optional.of(AstValueAdmission.admit(values))),
        original.profile(), original.identity().semanticProductionRevision()).result().orElseThrow();
  }

  private static SyntaxNode formalAccess(AstResult result) {
    var method = result.program().methods().getFirst();
    return result.aggregate().methodSyntax(method.methodKey()).orElseThrow().root().requiredChild(SyntaxRole.STATEMENT)
        .requiredChild(SyntaxRole.EXPRESSION);
  }

  private record FormalSelection(String variant, String signature, String name, int ordinal, Optional<JavaTypeIdentity> type) {
  }

  private static CopiedAstValues detachedBodyWithoutHeader(CopiedAstValues values, UnaryOperator<SyntaxNode> operandChange) {
    var original = values.sources().getFirst().root();
    var root = SyntaxNode.source(original.sourceFileKey(), original.structuralPath(), original.sourceKind(), original.syntaxKind(),
        original.type(), original.value(), List.of(), original.semanticReference(), original.origin().orElseThrow());
    var source = new SyntaxSourceContribution(root.sourceFileKey(), root, List.of(root), List.of(), root.semanticEdges());
    var body = values.bodies().getFirst();
    var detached = new CopiedAstValues.Body(body.methodKey(), withoutPositions(body.root(), operandChange),
        MethodBodyOrigin.UNAVAILABLE_SOURCE_POSITION, List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    return new CopiedAstValues(values.snapshot(), List.of(source), List.of(detached), List.of(),
        values.associations().stream().filter(association -> association.nodeKey().equals(root.nodeId())).toList(), List.of(), List.of());
  }

  private static SyntaxNode withoutPositions(SyntaxNode node, UnaryOperator<SyntaxNode> operandChange) {
    var children = node.children().stream().map(child -> new SyntaxChild(child.role(), child.position(),
        withoutPositions(child.node(), operandChange))).toList();
    var copied = SyntaxNode.withoutDirectSource(node.sourceFileKey(), node.structuralPath(), node.sourceKind(), node.syntaxKind(),
        node.type(), node.value(), children, node.semanticReference());
    return node.syntaxKind() == SyntaxKind.VARIABLE_ACCESS ? operandChange.apply(copied) : copied;
  }

  private static CopiedAstValues withAdditionalEdge(CopiedAstValues captured, SyntaxSemanticEdge edge) {
    var sources = captured.sources().stream().map(source -> {
      if (source.nodes().stream().noneMatch(node -> node.nodeId().equals(edge.sourceKey()))) return source;
      var edges = new ArrayList<>(source.semanticEdges());
      edges.add(edge);
      return new SyntaxSourceContribution(source.sourceFileKey(), source.root(), source.nodes(), source.structuralEdges(), edges);
    }).toList();
    return new CopiedAstValues(captured.snapshot(), sources, captured.bodies(), captured.memberOrders(), captured.associations(), captured.declarationTypes(), captured.scopes());
  }

  @Test
  void givenCurrentLambda_whenDecoded_thenWrittenFunctionalValuesKeepTheirIdentity() throws IOException {
    // Arrange
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(SourceFile.fromContent(capturedPath(Path.of("Example.java")),
        "class Example { Runnable subject() { return () -> {}; } }")));
    var current = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), AstProfile.JAVA_SOURCE_EXPANDED).result().orElseThrow();
    // Act
    var decoded = AstCodec.decode(AstCodec.encode(current), current.identity());
    // Assert
    assertEquals(current.identity(), decoded.identity());
    assertEquals(current.aggregate(), decoded.aggregate());
    assertEquals(current.coverage(), decoded.coverage());
    var originalProperties = current.coverage().validationEvidence().outcomes().stream()
        .filter(outcome -> outcome.address().role().startsWith("LambdaExpressionTree::")).toList();
    var retainedProperties = decoded.coverage().validationEvidence().outcomes().stream()
        .filter(outcome -> outcome.address().role().startsWith("LambdaExpressionTree::")).toList();
    assertEquals(Set.of("LambdaExpressionTree::Tree#getKind()", "LambdaExpressionTree::LambdaExpressionTree#getBodyKind()",
        "LambdaExpressionTree::LambdaExpressionTree#getBody()", "LambdaExpressionTree::LambdaExpressionTree#getParameters()"),
        retainedProperties.stream().map(outcome -> outcome.address().role()).collect(Collectors.toSet()));
    assertEquals(4, retainedProperties.size());
    assertEquals(originalProperties.stream().map(outcome -> outcome.encounteredValue()).toList(), retainedProperties.stream().map(outcome -> outcome.encounteredValue()).toList());
    assertEquals(List.of(CoveragePropertyValue.State.EMPTY), retainedProperties.stream().filter(outcome -> outcome.address().role().endsWith("#getParameters()"))
        .map(outcome -> outcome.encounteredValue().orElseThrow().state()).toList());
    assertEquals(current.coverage().validationEvidence().writtenInventory().contexts().stream().filter(context -> context.address().role().startsWith("LambdaExpressionTree::")).toList(),
        decoded.coverage().validationEvidence().writtenInventory().contexts().stream().filter(context -> context.address().role().startsWith("LambdaExpressionTree::")).toList());
    assertEquals(AstCompletion.COMPLETE, decoded.completion());
  }
  @TempDir Path directory;

  @TestFactory
  Stream<DynamicTest> givenImpossibleKnownLambdaTargets_whenConstructedOrDecoded_thenIntrinsicSourceValidationRejectsThem() {
    return Stream.of(
        new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.INT, "int", "int")),
        new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.VOID, "void", "void")),
        new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.ARRAY, "int[]", "int[]"),
            new JavaTypeStructure.Array(new JavaTypeStructure.Primitive(JavaTypeCategory.INT))),
        new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.TYPE_VARIABLE, "T", "java.lang.Object")),
        new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.WILDCARD, "?", "java.lang.Object"),
            new JavaTypeStructure.Wildcard(JavaTypeStructure.Wildcard.BoundKind.UNBOUNDED, Optional.empty())))
        .map(target -> DynamicTest.dynamicTest(target.identity().category().name(), () -> {
          // Arrange
          var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(SourceFile.fromContent(capturedPath(Path.of("Example.java")),
              "class Example { Runnable subject() { return () -> {}; } }")));
          var result = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
              AstProfile.JAVA_SOURCE_EXPANDED).result().orElseThrow();
          var lambda = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.LAMBDA_EXPRESSION)
              .findFirst().orElseThrow();
          var nodeWriter = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
          new RetainedValueCodec(false).write(nodeWriter, lambda);
          var originalType = new CanonicalValueWriter("");
          new RetainedValueCodec(false).write(originalType, lambda.type());
          var replacementType = new CanonicalValueWriter("");
          new RetainedValueCodec(false).write(replacementType, target);
          var bytes = nodeWriter.toByteArray();
          var oldType = Arrays.copyOfRange(originalType.toByteArray(), Integer.BYTES, originalType.toByteArray().length);
          var offset = -1;
          var matches = 0;
          for (var index = 0; index <= bytes.length - oldType.length; index++) {
            if (Arrays.equals(bytes, index, index + oldType.length, oldType, 0, oldType.length)) {
              offset = index;
              matches++;
            }
          }
          assertEquals(1, matches, "The closed node contains one functional target type frame");
          var altered = new ByteArrayOutputStream();
          altered.write(bytes, 0, offset);
          altered.writeBytes(Arrays.copyOfRange(replacementType.toByteArray(), Integer.BYTES, replacementType.toByteArray().length));
          altered.write(bytes, offset + oldType.length, bytes.length - offset - oldType.length);
          // Act
          var construction = assertThrows(IllegalArgumentException.class, () -> SyntaxNode.source(lambda.sourceFileKey(),
              lambda.structuralPath(), lambda.sourceKind(), lambda.syntaxKind(), target, lambda.value(), lambda.children(),
              lambda.semanticReference(), lambda.origin().orElseThrow()));
          var decoding = assertThrows(IllegalArgumentException.class,
              () -> new RetainedValueCodec(false).read(new CanonicalValueReader(altered.toByteArray(), AstCodec.FORMAT_VERSION)));
          var valid = new RetainedValueCodec(false).read(new CanonicalValueReader(bytes, AstCodec.FORMAT_VERSION));
          // Assert
          assertTrue(construction.getMessage().contains("lambda target"), construction.toString());
          assertTrue(decoding.getMessage().contains("lambda target"), decoding.toString());
          assertEquals(lambda, valid);
        }));
  }

  @Test
  void givenCurrentAssertionAndMonitor_whenDecoded_thenWrittenValuesRemainReadable() throws IOException {
    // Arrange
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(SourceFile.fromContent(capturedPath(Path.of("Stored.java")),
        "class Stored { void value(Object lock) { assert lock != null; synchronized (lock) {} } }")));
    var current = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
        AstProfile.JAVA_SOURCE_EXPANDED).result().orElseThrow();
    // Act
    var decoded = AstCodec.decode(AstCodec.encode(current), current.identity());
    // Assert
    var kinds = decoded.aggregate().nodes().stream().map(SyntaxNode::syntaxKind).collect(Collectors.toSet());
    assertTrue(kinds.containsAll(Set.of(SyntaxKind.ASSERT, SyntaxKind.SYNCHRONIZED)));
    assertEquals(AstCompletion.COMPLETE, decoded.completion());
    assertEquals(current.aggregate(), decoded.aggregate());
    assertArrayEquals(AstCodec.encode(current), AstCodec.encode(decoded));
  }

  @Test
  void givenCurrentIteration_whenDecoded_thenLabelsRemainReadable() throws IOException {
    // Arrange
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(SourceFile.fromContent(capturedPath(Path.of("Stored.java")),
        "class Stored { void value(int n) { outer: for (int i = 0; i < n; i++) { if (i == 2) break outer; } } }")));
    var current = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
        AstProfile.JAVA_SOURCE_EXPANDED).result().orElseThrow();
    var bytes = AstCodec.encode(current);
    // Act
    var decoded = AstCodec.decode(bytes, current.identity());
    // Assert
    var labels = decoded.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.LABELED_STATEMENT)
        .map(node -> node.value(SyntaxValue.StatementLabel.class).name().orElseThrow()).toList();
    assertEquals(List.of("outer"), labels);
    assertEquals(AstCompletion.COMPLETE, decoded.completion());
    assertEquals(current.aggregate(), decoded.aggregate());
    assertEquals(current.identity(), decoded.identity());
    assertArrayEquals(bytes, AstCodec.encode(decoded));
  }

  @Test
  void givenCurrentArrayCreation_whenDecoded_thenDimensionsStayOrdered() throws IOException {
    // Arrange
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(SourceFile.fromContent(capturedPath(Path.of("Stored.java")),
        "class Stored { int[][] value(int n) { return new int[n][]; } }")));
    var current = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
        AstProfile.JAVA_SOURCE_EXPANDED).result().orElseThrow();
    var bytes = AstCodec.encode(current);
    // Act
    var decoded = AstCodec.decode(bytes, current.identity());
    // Assert
    var creation = decoded.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.ARRAY_CREATION)
        .findFirst().orElseThrow();
    assertEquals(1, creation.children(SyntaxRole.DIMENSION).size());
    assertEquals(current.identity(), decoded.identity());
    assertEquals(current.aggregate(), decoded.aggregate());
    assertEquals(AstCompletion.COMPLETE, decoded.completion());
    assertArrayEquals(bytes, AstCodec.encode(decoded));
  }

  @Test
  void givenCurrentBoundedResult_whenDecodedAndDerived_thenIdentityAndValuesRemainUsable() throws IOException {
    // Arrange
    var current = fixture();
    var bytes = AstCodec.encode(current);
    var method = current.program().methods().stream().filter(value -> value.name().equals("value")).findFirst().orElseThrow();

    // Act
    var decoded = AstCodec.decode(bytes, current.identity());
    var cfg = CfgDerivers.standard().derive(decoded,
        new CfgRequest(decoded.identity(), List.of(method.methodKey()), CfgProfile.JAVA_BOUNDED));

    // Assert
    assertEquals(AstResult.SOURCE_MODEL_VERSION, current.identity().sourceModelVersion());
    assertEquals(current.identity(), decoded.identity());
    assertEquals(current.aggregate(), decoded.aggregate());
    assertEquals(current.coverage(), decoded.coverage());
    assertTrue(decoded.coverage().validationEvidence().writtenInventory().writtenExpressions().isPresent());
    assertEquals(AstCompletion.COMPLETE, decoded.completion());
    assertEquals(MethodCfgState.AVAILABLE, cfg.methods().getFirst().state());
    assertArrayEquals(bytes, AstCodec.encode(decoded));
    assertEquals(AstCodec.materialize(current), AstCodec.materialize(decoded));
  }

  @Test
  void givenCurrentUpdates_whenDecodedAndDerived_thenWrittenValuesRemainReadable() throws IOException {
    // Arrange
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(SourceFile.fromContent(capturedPath(Path.of("Stored.java")),
        "class Stored { int value(int input) { input += 2; return input++; } }")));
    var current = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
        AstProfile.JAVA_SOURCE_EXPANDED).result().orElseThrow();
    var bytes = AstCodec.encode(current);
    var method = current.program().methods().stream().filter(value -> value.name().equals("value")).findFirst().orElseThrow();
    // Act
    var decoded = AstCodec.decode(bytes, current.identity());
    var cfg = CfgDerivers.standard().derive(decoded, new CfgRequest(decoded.identity(), List.of(method.methodKey()), CfgProfile.JAVA_BOUNDED));
    // Assert
    assertEquals(AstCompletion.COMPLETE, decoded.completion());
    assertEquals(current.identity(), decoded.identity());
    assertEquals(current.aggregate(), decoded.aggregate());
    assertEquals(current.coverage(), decoded.coverage());
    assertEquals(AstCodec.materialize(current), AstCodec.materialize(decoded));
    assertArrayEquals(bytes, AstCodec.encode(decoded));
    assertEquals(MethodCfgState.UNSUPPORTED, cfg.methods().getFirst().state());
    assertEquals(List.of(SyntaxKind.COMPOUND_ASSIGNMENT, SyntaxKind.UPDATE), decoded.body(method.methodKey()).orElseThrow().root()
        .descendantsAndSelf().stream().map(node -> node.syntaxKind()).filter(kind -> kind == SyntaxKind.COMPOUND_ASSIGNMENT || kind == SyntaxKind.UPDATE).toList());
  }

  @Test
  void givenValidCurrentIdentityFollowedByAnOptionalChain_whenDecoded_thenTheWrongInputShapeRejectsBeforeDescent() throws IOException {
    // Arrange
    var original = fixture();
    var malformed = retainedEnvelope(original);
    for (var index = 0; index < 20_000; index++) {
      malformed.text("optional/present");
    }
    malformed.text("optional/absent");
    var validBytes = AstCodec.encode(original);

    // Act
    var failure = assertThrows(AstContractException.class, () -> AstCodec.decode(malformed.toByteArray(), original.identity()));
    var decoded = AstCodec.decode(validBytes, original.identity());

    // Assert
    assertEquals(original.identity(), decoded.identity());
    var cause = assertInstanceOf(ClassCastException.class, failure.getCause());
    assertEquals("Wrong retained value type: SyntaxAnalysisInput", cause.getMessage());
  }

  @Test
  void givenDeepWellTypedOccurrencesEndingInAnUnfinishedReference_whenDecoded_thenTheExactReferenceRejects() throws IOException {
    // Arrange
    var original = fixture();
    var valid = AstCodec.encode(original);
    var nodeHeader = new CanonicalValueWriter("source-node");
    nodeHeader.integer(0);
    var prefix = nodeHeader.toByteArray();
    var offset = 0;
    while (offset <= valid.length - prefix.length
        && !Arrays.equals(valid, offset, offset + prefix.length, prefix, 0, prefix.length)) {
      offset++;
    }
    assertTrue(offset <= valid.length - prefix.length, "The admitted envelope contains source occurrence zero");

    var anchor = new CanonicalValueWriter("");
    var codec = new RetainedValueCodec(false);
    var sourceKey = original.snapshot().sourceFiles().getFirst().sourceFileKey();
    for (var ordinal = 0; ordinal < 6_000; ordinal++) {
      anchor.text("source-node");
      anchor.integer(ordinal);
      anchor.count(9);
      anchor.text("sourceFileKey");
      codec.write(anchor, sourceKey);
      anchor.text("structuralPath");
      new RetainedValueCodec(false).write(anchor, SyntaxStructuralPath.sourceFileRoot());
      anchor.text("sourceKind");
      codec.write(anchor, JavaSourceKind.BLOCK);
      anchor.text("syntaxKind");
      codec.write(anchor, SyntaxKind.BLOCK);
      anchor.text("type");
      codec.write(anchor, SyntaxType.NotApplicable.INSTANCE);
      anchor.text("value");
      codec.write(anchor, SyntaxValue.None.INSTANCE);
      anchor.text("children");
      anchor.text("list");
      anchor.count(1);
      anchor.text("syntax-child");
      anchor.count(3);
      anchor.text("role");
      codec.write(anchor, SyntaxRole.STATEMENT);
      anchor.text("position");
      codec.write(anchor, 0);
      anchor.text("node");
    }
    anchor.text("source-node-reference");
    anchor.integer(0);
    var part = anchor.toByteArray();
    var malformed = new ByteArrayOutputStream();
    malformed.write(valid, 0, offset);
    malformed.write(part, Integer.BYTES, part.length - Integer.BYTES);

    // Act
    var failure = assertThrows(AstContractException.class, () -> AstCodec.decode(malformed.toByteArray(), original.identity()));
    var decoded = AstCodec.decode(valid, original.identity());

    // Assert
    assertEquals(original.identity(), decoded.identity());
    assertEquals("Source occurrence reference requires an earlier complete occurrence", failure.getCause().getMessage());
  }

  @Test
  void givenCurrentInputWithTwoValidFieldsSwapped_whenDecoded_thenExactFieldOrderIsRequired() throws IOException {
    // Arrange
    var original = fixture();
    var malformed = retainedEnvelope(original);
    var codec = new RetainedValueCodec(false);
    malformed.text("syntax-analysis-input");
    malformed.count(6);
    malformed.text("environmentSnapshot");
    codec.write(malformed, original.environment());
    malformed.text("snapshot");
    codec.write(malformed, original.snapshot());
    malformed.text("program");
    codec.write(malformed, original.program());
    malformed.text("aggregate");
    codec.write(malformed, Optional.of(original.aggregate()));
    malformed.text("diagnostics");
    codec.write(malformed, original.diagnostics());
    malformed.text("languageFeatureCoverageResult");
    codec.write(malformed, original.coverage());

    // Act
    var failure = assertThrows(AstContractException.class, () -> AstCodec.decode(malformed.toByteArray(), original.identity()));
    var decoded = AstCodec.decode(AstCodec.encode(original), original.identity());

    // Assert
    assertEquals(original.identity(), decoded.identity());
    assertEquals("Wrong retained field order: syntax-analysis-input/snapshot", failure.getCause().getMessage());
  }

  @Test
  void givenValidCurrentAstWithAnExtraByte_whenDecoded_thenTrailingDataRejects() throws IOException {
    // Arrange
    var original = fixture();
    var valid = AstCodec.encode(original);
    var malformed = Arrays.copyOf(valid, valid.length + 1);

    // Act
    var failure = assertThrows(AstContractException.class, () -> AstCodec.decode(malformed, original.identity()));
    var decoded = AstCodec.decode(valid, original.identity());

    // Assert
    assertEquals(original.identity(), decoded.identity());
    assertTrue(failure.getCause().getMessage().contains("unread trailing bytes"));
  }

  private static CanonicalValueWriter retainedEnvelope(AstResult result) {
    var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
    writer.text(result.profile().version());
    writer.text(result.identity().semanticProductionRevision());
    writer.text(result.completion().name());
    new RetainedValueCodec(false).write(writer, result.identity());
    return writer;
  }

  @Test
  void givenUnknownFormatIdentity_whenDecoding_thenUnsupportedFormatPrecedesPayloadDecoding() throws IOException {
    // Arrange
    var current = fixture();
    var identity = current.identity();
    var unknown = AstIdentity.fromContent(identity.softwareSignature(), "java-source/future", identity.astProfileVersion(),
        identity.semanticProductionRevision(), identity.canonicalContentDigest());

    // Act
    var failure = assertThrows(AstContractException.class, () -> AstCodec.decode(new byte[0], unknown));

    // Assert
    assertTrue(failure.getMessage().contains("Unsupported retained AST format: java-source/future"));
    assertEquals(AstResult.SOURCE_MODEL_VERSION, identity.sourceModelVersion());
  }

  @Test
  void givenCurrentBindings_whenDecodedAndDerived_thenCoverageAndClosedValuesRemainReadable() throws IOException {
    // Arrange
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(SourceFile.fromContent(capturedPath(Path.of("Stored.java")), """
        import java.lang.annotation.*;
        @Target({ElementType.LOCAL_VARIABLE, ElementType.TYPE_USE}) @interface Mark { int value(); }
        class Stored {
          int named(int input) {
            final int first=input; int second; second=first+1; var inferred=second; return inferred;
          }
          int expanded(int[] input) {
            @Mark(3) final int first=1, second[]=input;
            var inferred=first; int _=7; return inferred;
          }
        }
        """)));
    var current = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
        AstProfile.JAVA_SOURCE_EXPANDED).result().orElseThrow();
    var bytes = AstCodec.encode(current);
    var method = current.program().methods().stream().filter(value -> value.name().equals("named")).findFirst().orElseThrow();
    var expanded = current.program().methods().stream().filter(value -> value.name().equals("expanded")).findFirst().orElseThrow();

    // Act
    var decoded = AstCodec.decode(bytes, current.identity());
    var cfg = CfgDerivers.standard().derive(decoded,
        new CfgRequest(decoded.identity(), List.of(method.methodKey(), expanded.methodKey()), CfgProfile.JAVA_BOUNDED));
    var locals = decoded.body(method.methodKey()).orElseThrow().root().descendantsAndSelf().stream()
        .filter(node -> node.syntaxKind() == SyntaxKind.LOCAL_DECLARATION).toList();
    var expandedLocals = decoded.body(expanded.methodKey()).orElseThrow().root().descendantsAndSelf().stream()
        .filter(node -> node.syntaxKind() == SyntaxKind.LOCAL_DECLARATION).toList();

    // Assert
    assertEquals(current.identity(), decoded.identity());
    assertEquals(current.aggregate(), decoded.aggregate());
    assertEquals(current.coverage(), decoded.coverage());
    assertEquals(current.coverage().validationEvidence().writtenInventory().contexts(),
        decoded.coverage().validationEvidence().writtenInventory().contexts());
    assertEquals(current.coverage().validationEvidence().attributedExpectations().projections(),
        decoded.coverage().validationEvidence().attributedExpectations().projections());
    assertEquals(AstCompletion.COMPLETE, decoded.completion());
    assertEquals(List.of("first", "second", "inferred"), locals.stream().map(node -> node.value(SyntaxValue.LocalDeclaration.class).name()).toList());
    assertTrue(locals.stream().allMatch(node -> node.value(SyntaxValue.LocalDeclaration.class).bindingEvidence().isPresent()));
    assertTrue(locals.stream().allMatch(node -> node.semanticReference().isPresent()));
    assertTrue(locals.get(1).optionalChild(SyntaxRole.INITIALIZER).isEmpty());
    assertEquals(LocalBindingEvidence.TypeForm.INFERRED, locals.get(2).value(SyntaxValue.LocalDeclaration.class).bindingEvidence().orElseThrow().typeForm());
    assertEquals(List.of("first", "second", "inferred", "_"),
        expandedLocals.stream().map(node -> node.value(SyntaxValue.LocalDeclaration.class).name()).toList());
    assertEquals(List.of(expandedLocals.getFirst().requiredChild(SyntaxRole.ANNOTATION).nodeId()),
        expandedLocals.get(1).value(SyntaxValue.LocalDeclaration.class).bindingEvidence().orElseThrow().sharedAnnotationKeys());
    assertTrue(expandedLocals.getLast().semanticReference().isEmpty());
    assertTrue(expandedLocals.getLast().value(SyntaxValue.LocalDeclaration.class).bindingEvidence().orElseThrow().declarationKey().isPresent());
    assertEquals(MethodCfgState.AVAILABLE, cfg.methods().stream().filter(value -> value.methodKey().equals(method.methodKey())).findFirst().orElseThrow().state());
    assertEquals(MethodCfgState.UNSUPPORTED, cfg.methods().stream().filter(value -> value.methodKey().equals(expanded.methodKey())).findFirst().orElseThrow().state());
    assertEquals(AstCodec.materialize(current), AstCodec.materialize(decoded));
    assertArrayEquals(bytes, AstCodec.encode(decoded));
    assertThrows(IllegalArgumentException.class, () -> new CanonicalValueReader(AstCodec.encode(current), "java-source/3"));
  }

  @Test
  void givenNewFormatResult_whenThePrecedingFrameReaderIsUsed_thenItRejectsTheFormatBeforeReadingValues() throws IOException {
    // Arrange
    var current = fixture();
    var bytes = AstCodec.encode(current);

    // Act
    var failure = assertThrows(IllegalArgumentException.class, () -> new CanonicalValueReader(bytes, "java-source/2"));

    // Assert
    assertEquals("Unsupported canonical value format: " + AstResult.SOURCE_MODEL_VERSION, failure.getMessage());
  }

  @Test
  void givenCurrentPlainLocalValues_whenTheFullResultIsDecoded_thenTypesInitializersAndIdentitySurvive()
      throws IOException {
    // Arrange
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(SourceFile.fromContent(capturedPath(Path.of("Stored.java")),
        "class Stored { int subject() { int first=1; int second; second=first+2; return second; } }")));
    var current = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
        AstProfile.JAVA_SOURCE_EXPANDED).result().orElseThrow();
    var bytes = AstCodec.encode(current);

    // Act
    var decoded = AstCodec.decode(bytes, current.identity());
    var locals = decoded.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.LOCAL_DECLARATION).toList();

    // Assert
    assertEquals(AstCompletion.COMPLETE, decoded.completion());
    assertEquals(current.identity(), decoded.identity());
    assertEquals(List.of("first", "second"), locals.stream().map(node -> node.value(SyntaxValue.LocalDeclaration.class).name()).toList());
    assertTrue(locals.stream().allMatch(node -> node.value(SyntaxValue.LocalDeclaration.class).bindingEvidence().isPresent()));
    assertEquals("int", locals.getFirst().requiredChild(SyntaxRole.DECLARED_TYPE).resolvedType().orElseThrow().displayName());
    assertTrue(locals.getFirst().optionalChild(SyntaxRole.INITIALIZER).isPresent());
    assertTrue(locals.getLast().optionalChild(SyntaxRole.INITIALIZER).isEmpty());
    assertEquals(current.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.VARIABLE_ACCESS)
        .map(SyntaxNode::semanticReference).toList(), decoded.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.VARIABLE_ACCESS)
            .map(SyntaxNode::semanticReference).toList());
    assertEquals(current.aggregate(), decoded.aggregate());
    assertArrayEquals(bytes, AstCodec.encode(decoded));
    assertEquals(AstCodec.materialize(current), AstCodec.materialize(decoded));
  }

  @Test
  void givenLocalDeclarationWithoutEvidence_whenEncoded_thenTheEvidenceFieldRecordsAbsence() {
    // Arrange
    var writer = new CanonicalValueWriter("copied-local-value");
    writer.text("syntax-value/local-declaration");
    writer.count(4);
    writer.text("name");
    writer.text("text");
    writer.text("value");
    writer.text("writtenType");
    writer.text("optional/absent");
    writer.text("modifierHeader");
    writer.text("modifier-header");
    writer.count(3);
    writer.text("shared");
    writer.text("flag");
    writer.flag(false);
    writer.text("extent");
    writer.text("optional/absent");
    writer.text("slots");
    writer.text("list");
    writer.count(0);
    writer.text("bindingEvidence");
    writer.text("optional/absent");
    var bytes = writer.toByteArray();

    // Act
    var reader = new CanonicalValueReader(bytes, "copied-local-value");
    var local = (SyntaxValue.LocalDeclaration) new RetainedValueCodec(false).read(reader);
    reader.requireFinished();
    var encoded = new CanonicalValueWriter("copied-local-value");
    new RetainedValueCodec(false).write(encoded, local);
    var materialized = new AstValueProjector().project(local);

    // Assert
    assertEquals("value", local.name());
    assertTrue(local.writtenType().isEmpty());
    assertEquals(ModifierHeader.EMPTY, local.modifierHeader());
    assertTrue(local.bindingEvidence().isEmpty());
    assertArrayEquals(bytes, encoded.toByteArray());
    assertEquals("syntax-value/local-declaration", materialized.nodes().getFirst().tag());
    assertEquals(List.of("name", "writtenType", "modifierHeader", "bindingEvidence"), materialized.links().stream()
        .filter(link -> link.sourceOrdinal() == 0).map(AstValueProjection.Link::field).toList());
  }

  @TestFactory
  Stream<DynamicTest> givenContradictoryKnownWrittenBodyTypeInAFullPayload_whenDecoding_thenIntrinsicRejectionPrecedesQualification() {
    return Stream.of(AstProfile.JAVA_SOURCE_BOUNDED, AstProfile.JAVA_SOURCE_EXPANDED)
        .flatMap(profile -> Stream.of(false, true).map(local -> DynamicTest.dynamicTest(profile.version() + ": " + local,
            () -> assertContradictoryBodyTypePayload(profile, local))));
  }

  private void assertContradictoryBodyTypePayload(AstProfile profile, boolean local) throws IOException {
    // Arrange
    var source = local ? "class Example { int subject(long input) { int narrowed = (int) input; return narrowed; } }"
        : "class Example { int subject(long input) { return (int) input; } }";
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(SourceFile.fromContent(capturedPath(Path.of("Example.java")), source)));
    var original = new JavaFrontend(new JavaSourceLoader())
        .produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), profile).result().orElseThrow();
    var kind = local ? SyntaxKind.LOCAL_DECLARATION : SyntaxKind.TYPE_CAST;
    var role = local ? SyntaxRole.DECLARED_TYPE : SyntaxRole.TYPE_OPERAND;
    var target = original.aggregate().nodes().stream().filter(node -> node.syntaxKind() == kind).findFirst().orElseThrow()
        .requiredChild(role);
    var contradictory = SyntaxNode.source(target.sourceFileKey(), target.structuralPath(), target.sourceKind(), target.syntaxKind(),
        new SyntaxType.Resolved(new JavaTypeIdentity(JavaTypeCategory.LONG, "long", "long"),
            Optional.of(new JavaTypeStructure.Primitive(JavaTypeCategory.LONG))),
        new SyntaxValue.PrimitiveType(JavaTypeCategory.LONG), target.children(), target.semanticReference(), target.origin().orElseThrow());
    var bytes = AstCodec.encode(original);
    var edited = replaceExactFrame(expandedPayload(bytes), leafNodeContent(target), leafNodeContent(contradictory));

    // Act
    var failure = assertThrows(AstContractException.class, () -> AstCodec.decode(edited, original.identity()));
    var decoded = AstCodec.decode(bytes, original.identity());

    // Assert
    assertTrue(failure.getMessage().contains("written body type"), failure.toString());
    assertEquals(AstCompletion.COMPLETE, decoded.completion());
    assertEquals(original.identity(), decoded.identity());
    assertEquals(original.coverage().validationEvidence().writtenInventory(), decoded.coverage().validationEvidence().writtenInventory());
    assertEquals(original.coverage().validationEvidence().attributedExpectations(),
        decoded.coverage().validationEvidence().attributedExpectations());
    assertArrayEquals(bytes, AstCodec.encode(original));
  }

  private static byte[] leafNodeContent(SyntaxNode node) {
    assertTrue(node.children().isEmpty());
    var frame = expandedFrame(node);
    var prefix = new CanonicalValueWriter("source-node");
    prefix.integer(0);
    return Arrays.copyOfRange(frame, prefix.toByteArray().length, frame.length);
  }

  @TestFactory
  Stream<DynamicTest> givenSameKeyAlteredMethodPayload_whenDecoding_thenDeclarationContradictionPrecedesIdentityValidation() {
    return Stream.of(AstProfile.JAVA_SOURCE_BOUNDED, AstProfile.JAVA_SOURCE_EXPANDED).flatMap(profile -> Stream.of("signature", "returnType")
        .map(field -> DynamicTest.dynamicTest(profile.version() + "/" + field, () -> {
          // Arrange
          var original = fixture(profile);
          var bytes = payload(original, "method", field);

          // Act
          var failure = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, original.identity()));

          // Assert
          Throwable cause = failure;
          while (cause.getCause() != null) {
            cause = cause.getCause();
          }
          assertInstanceOf(IllegalArgumentException.class, cause);
          assertTrue(cause.getMessage().contains("Canonical method declaration contradicts"), failure.toString());
          assertEquals(AstCompletion.COMPLETE, original.completion());
          assertArrayEquals(AstCodec.encode(original), payload(original, "method", ""));
        })));
  }

  @Test
  void givenRetainedOperatorContradictingSourceKind_whenDecoding_thenIntrinsicContradictionPrecedesIdentityValidation() throws IOException {
    // Arrange: alter one operator payload in an otherwise real canonical result.
    var original = fixture();
    var bytes = AstCodec.encode(original);
    var oldValue = operatorPayload("PLUS");
    var newValue = operatorPayload("DIVIDE");
    var offset = -1;
    for (var index = 0; index <= bytes.length - oldValue.length; index++) {
      if (Arrays.equals(bytes, index, index + oldValue.length, oldValue, 0, oldValue.length)) {
        offset = index;
        break;
      }
    }
    assertTrue(offset >= 0, "The real payload must contain the PLUS operator record");
    var altered = new ByteArrayOutputStream();
    altered.write(bytes, 0, offset);
    altered.writeBytes(newValue);
    altered.write(bytes, offset + oldValue.length, bytes.length - offset - oldValue.length);

    // Act
    var failure = assertThrows(AstContractException.class, () -> AstCodec.decode(altered.toByteArray(), original.identity()));

    // Assert
    assertTrue(failure.getMessage().contains("operator contradicts"), failure.toString());
    assertArrayEquals(bytes, AstCodec.encode(original));
  }

  private static byte[] operatorPayload(String operator) {
    var writer = new CanonicalValueWriter("syntax-value/operator");
    writer.count(1);
    writer.text("operator");
    writer.text("syntax-operator");
    writer.text(operator);
    return writer.toByteArray();
  }

  @Test
  void givenWrongAggregateAndBodyCollectionMembers_whenDecoding_thenContractRejectionRetainsTheTypeFailure() throws IOException {
    // Arrange
    var original = fixture();
    var aggregateFields = List.of("sources", "bodies", "memberOrders", "associations", "declarationTypes");
    var bodyFields = List.of("uses", "invocations", "staticAccesses", "concatenations", "constructors", "attributedOccurrences");

    // Act and assert
    assertAll(aggregateFields.stream().<Executable>map(field -> () -> assertMalformed(original, "aggregate", field)));
    assertAll(bodyFields.stream().<Executable>map(field -> () -> assertMalformed(original, "body", field)));
    assertArrayEquals(AstCodec.encode(original), payload(original, "aggregate", ""));
    assertArrayEquals(AstCodec.encode(original), payload(original, "body", ""));
    assertEquals(original.aggregate(), AstCodec.decode(payload(original, "body", ""), original.identity()).aggregate());
  }

  @Test
  void givenWrongCoverageCollectionMembers_whenDecoding_thenContractRejectionRetainsTheTypeFailure() throws IOException {
    // Arrange
    var original = fixture();

    // Act and assert
    assertAll(List.of("outcomes", "unmatchedFacts", "diagnosticEmissions").stream()
        .<Executable>map(field -> () -> assertMalformed(original, "coverage", field)));
    assertArrayEquals(AstCodec.encode(original), payload(original, "coverage", ""));
    assertEquals(original.coverage(), AstCodec.decode(payload(original, "coverage", ""), original.identity()).coverage());
  }

  @Test
  void givenWrongNestedSetAndOptionalMembers_whenDecoding_thenContractRejectionRetainsTheTypeFailure() throws IOException {
    // Arrange
    var original = fixture();

    // Act and assert
    assertAll(List.of("modifiers", "enclosingType").stream()
        .<Executable>map(field -> () -> assertMalformed(original, "type", field)));
    assertArrayEquals(AstCodec.encode(original), payload(original, "type", ""));
    assertEquals(original.program(), AstCodec.decode(payload(original, "type", ""), original.identity()).program());
  }

  private static void assertMalformed(AstResult original, String owner, String field) {
    var bytes = payload(original, owner, field);
    var failure = assertThrows(AstContractException.class, () -> AstCodec.decode(bytes, original.identity()), owner + "/" + field);
    Throwable cause = failure.getCause();
    while (cause instanceof AstContractException && cause.getCause() != null) {
      cause = cause.getCause();
    }
    assertInstanceOf(ClassCastException.class, cause, owner + "/" + field);
  }

  private AstResult fixture() throws IOException {
    return fixture(AstProfile.JAVA_SOURCE_BOUNDED);
  }

  private AstResult fixture(AstProfile profile) throws IOException {
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory),
        List.of(SourceFile.fromContent(capturedPath(Path.of("Stored.java")), "class Stored { int value(int x) { return x + 1; } }")));
    var outcome = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
        profile);
    assertEquals(AstCompletion.COMPLETE, outcome.completion());
    return outcome.result().orElseThrow();
  }

  private static byte[] payload(AstResult original, String owner, String changedField) {
    var writer = new CanonicalValueWriter(original.identity().sourceModelVersion());
    writer.text(original.profile().version());
    writer.text(original.identity().semanticProductionRevision());
    writer.text(original.completion().name());
    var codec = new RetainedValueCodec(false);
    codec.write(writer, original.identity());
    var input = new SyntaxAnalysisInput(original.snapshot(), original.environment(), original.program(), Optional.of(original.aggregate()),
        original.diagnostics(), original.coverage());
    var shape = (Fields) AstValueSchema.shape(input);
    var components = shape.components(input, false);
    writer.text(shape.tag());
    writer.count(components.size());
    for (var index = 0; index < components.size(); index++) {
      var field = components.get(index).name();
      writer.text(field);
      if ("program".equals(field) && "method".equals(owner) && !changedField.isEmpty()) {
        codec.write(writer, changedMethodProgram(original.program(), changedField));
      } else if ("program".equals(field) && "type".equals(owner)) {
        writer.text("java-program");
        writer.count(1);
        writer.text("types");
        writer.text("list");
        writer.count(original.program().types().size());
        for (var type : original.program().types()) {
          writeRecord(writer, codec, type, changedField);
        }
      } else if ("aggregate".equals(field) && ("aggregate".equals(owner) || "body".equals(owner))) {
        writer.text("optional/present");
        writer.text("source-aggregate");
        writer.count(1);
        writer.text("copiedValues");
        writeAggregate(writer, codec, SourceValueCapture.capture(original.aggregate()), owner, changedField);
      } else if ("languageFeatureCoverageResult".equals(field) && "coverage".equals(owner)) {
        writer.text("source-coverage-result");
        writer.count(2);
        writer.text("coverage");
        codec.write(writer, original.coverage().coverage());
        writer.text("validationEvidence");
        writeRecord(writer, codec, original.coverage().validationEvidence(), changedField);
      } else {
        codec.write(writer, components.get(index).value());
      }
    }
    return writer.toByteArray();
  }

  private static JavaProgram changedMethodProgram(JavaProgram program, String field) {
    return new JavaProgram(program.types().stream().map(type -> new JavaType(type.typeKey(), type.qualifiedName(), type.kind(),
        type.modifiers(), type.enclosingType(), type.directSuperclass(), type.directInterfaces(), type.permittedSubclasses(),
        type.typeParameters(), type.sourceDeclared(), type.fields(), type.recordComponents(), type.methods().stream().map(method -> {
          if (!method.name().equals("value")) {
            return method;
          }
          return new JavaMethod(method.methodKey(), method.ownerTypeKey(), method.name(),
              field.equals("signature") ? "value(long)" : method.signature(), field.equals("returnType") ? "long" : method.returnType(),
              method.parameters(), method.modifiers(), method.constructor(), method.sourceDeclared(), method.hasBody(), method.origins());
        }).toList(), type.synthesizedDeclarations(), type.origins(),
    type.nesting(), type.staticType(), type.displayName())).toList());
  }

  private static void writeAggregate(CanonicalValueWriter writer, RetainedValueCodec codec, CopiedAstValues values, String owner,
      String changedField) {
    if ("aggregate".equals(owner)) {
      writeRecord(writer, codec, values, changedField);
      return;
    }
    var shape = (Fields) AstValueSchema.shape(values);
    var components = shape.components(values, false);
    writer.text(shape.tag());
    writer.count(components.size());
    for (var index = 0; index < components.size(); index++) {
      var field = components.get(index).name();
      writer.text(field);
      if ("bodies".equals(field)) {
        writer.text("list");
        writer.count(values.bodies().size());
        for (var body : values.bodies()) {
          writeRecord(writer, codec, body, changedField);
        }
      } else {
        codec.write(writer, components.get(index).value());
      }
    }
  }

  @Test
  void givenAnUnknownMethodNameOnAnArray_whenOnlyTheSelectedMethodChangesToObjectClone_thenCopyAndReadbackRejectIt()
      throws IOException, NoSuchAlgorithmException {
    // Arrange
    var original = referenceResult("void partial(int[] array) { array.(); } int hash(int[] array) { return array.hashCode(); } "
        + "Object inherited() throws CloneNotSupportedException { return super.clone(); }");
    var selected = original.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION
        && node.invocationName().knownSpelling().equals(Optional.of("hashCode"))).findFirst().orElseThrow();
    var objectClone = original.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION
        && node.invocationName().knownSpelling().equals(Optional.of("clone"))).findFirst().orElseThrow();
    var scope = original.program().methods().stream().filter(method -> method.name().equals("partial")).findFirst().orElseThrow().methodKey();
    var call = original.body(scope).orElseThrow().root().descendantsAndSelf().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION).findFirst().orElseThrow();
    var positive = withSelectedInvocation(original, scope, call, selected);
    var partial = positive.aggregate().node(call.nodeId()).orElseThrow();
    var encoded = AstCodec.encode(positive);
    var subject = exactEnvelope(positive, bytes -> withSelectedReference(bytes, partial, objectClone.semanticReference()));

    // Act
    var retained = AstCodec.decode(encoded, positive.identity()).aggregate().node(call.nodeId()).orElseThrow();
    var copying = assertThrows(IllegalArgumentException.class, () -> copyNode(partial, partial.type(), partial.value(),
        partial.children(), objectClone.semanticReference()));
    var decoding = assertThrows(AstContractException.class, subject::decode);

    // Assert
    assertEquals(InvocationName.Unknown.INSTANCE, retained.invocationName());
    assertNotEquals(positive.identity(), subject.identity());
    assertEquals(InvocationSelection.NAMED_EXECUTABLE, retained.value(SyntaxValue.Invocation.class).semantics().orElseThrow().selection());
    assertTrue(retained.requiredReference().symbolKey().orElseThrow().endsWith("#hashCode()"));
    assertTrue(objectClone.requiredReference().symbolKey().orElseThrow().endsWith("#clone()"));
    assertEquals("A resolved array clone cannot select a named executable declaration", copying.getMessage());
    assertEquals(copying.getMessage(), deepestCause(decoding).getMessage());
  }

  private static void writeRecord(CanonicalValueWriter writer, RetainedValueCodec codec, Object value, String changedField) {
    var shape = (Fields) AstValueSchema.shape(value);
    var components = shape.components(value, false);
    writer.text(shape.tag());
    writer.count(components.size());
    for (var index = 0; index < components.size(); index++) {
      var field = components.get(index).name();
      writer.text(field);
      var replacement = switch (changedField) {
        case "modifiers" -> Set.of("wrong retained member");
        case "enclosingType" -> Optional.of("wrong retained member");
        default -> List.of("wrong retained member");
      };
      codec.write(writer, field.equals(changedField) ? replacement : components.get(index).value());
    }
  }
}

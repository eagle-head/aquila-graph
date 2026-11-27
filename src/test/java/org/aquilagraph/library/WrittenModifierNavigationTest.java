package org.aquilagraph.library;

import static org.aquilagraph.testsupport.TestLocations.capturedAbsolute;
import static org.aquilagraph.testsupport.TestLocations.capturedPath;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.aquilagraph.application.AnalysisCapabilities;
import org.aquilagraph.application.AstPublicationRequest;
import org.aquilagraph.application.CommitKnowledge;
import org.aquilagraph.application.PublicationIntent;
import org.aquilagraph.application.PublicationStatus;
import org.aquilagraph.application.port.RepositoryException;
import org.aquilagraph.frontend.internal.JavaCoverageTestSupport;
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
import org.aquilagraph.source.api.JavaDeclarationModifier;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.MethodBodyOrigin;
import org.aquilagraph.source.api.ModifierHeader;
import org.aquilagraph.source.api.ModifierHeader.Owner;
import org.aquilagraph.source.api.ModifierHeader.Slot;
import org.aquilagraph.source.api.SourceQualificationReason.EvidenceRole;
import org.aquilagraph.source.api.SourceQualificationReason.Node;
import org.aquilagraph.source.api.SyntaxChild;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxValue.LocalDeclaration;
import org.aquilagraph.source.api.SyntaxValue.ModifierKeyword;
import org.aquilagraph.source.api.SyntaxValue.VariableDeclaration;
import org.aquilagraph.source.internal.SourceValueCapture;
import org.aquilagraph.source.retention.AstCodec;
import org.aquilagraph.testsupport.CopiedSourceTree;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WrittenModifierNavigationTest {
  private static final List<AstProfile> PROFILES = List.of(AstProfile.JAVA_SOURCE_BOUNDED, AstProfile.JAVA_SOURCE_EXPANDED,
      AstProfile.JAVA_SOURCE_INITIALIZATION, AstProfile.JAVA_SOURCE_NESTED, AstProfile.JAVA_SOURCE_ENUM_INITIALIZATION,
      AstProfile.JAVA_SOURCE_DECLARATIONS, AstProfile.JAVA_SOURCE_UNITS, AstProfile.JAVA_SOURCE_FIDELITY, AstProfile.JAVA_SOURCE_MODULE_SERVICES);
  @TempDir Path directory;

  @Test
  void givenAnInvalidStaticConstructorReceiver_whenProducing_thenTheFrontendRetainsItsDiagnosticsAndOtherSource() {
    for (var profile : PROFILES) {
      // Arrange
      var prefix = "class T { class Inner { ";
      var suffix = " {} } } class Retained { int kept; }";
      // Act
      var invalid = produce(prefix + "static Inner(T T.this)" + suffix, profile);
      var legal = produce(prefix + "Inner(T T.this)" + suffix, profile);
      var recovered = produce(prefix + "static Inner()" + suffix, profile);
      // Assert
      assertEquals(AstCompletion.COMPLETE, legal.completion());
      assertEquals(AstCompletion.INCOMPLETE, recovered.completion());
      for (var value : List.of(invalid, decode(invalid))) {
        assertEquals(AstCompletion.INCOMPLETE, value.completion());
        assertEquals(invalid.diagnostics(), value.diagnostics());
        var codes = value.diagnostics().stream().map(diagnostic -> diagnostic.code()).toList();
        assertTrue(codes.containsAll(List.of("compiler.err.mod.not.allowed.here", "compiler.err.non-static.cant.be.ref", "frontend.invalid-executable-header")), codes::toString);
        assertTrue(value.aggregate().nodes().stream().anyMatch(node -> node.value() instanceof VariableDeclaration field && field.name().equals("kept")));
      }
    }
  }

  @Test
  void givenRetainedAuxiliaryLocals_whenReadBack_thenOnlyUnmodifiedOwnersHaveKnownEmptyHeaders() throws IOException {
    // Arrange
    var body = "void m(){final int a=1,b=2; int plain=3;}";
    for (var profile : PROFILES) {
      var valid = produce("class T { " + body + " }", profile);
      var methodKey = valid.program().methods().stream().filter(method -> method.name().equals("m")).findFirst().orElseThrow().methodKey();
      // Act
      var recovered = produce("class T { Missing bad; " + body + " }", profile);
      var withheld = JavaCoverageTestSupport.withUnavailableBody(valid.snapshot(), profile, "m");
      // Assert
      assertEquals(Optional.of(MethodBodyOrigin.SOURCE_AST), valid.aggregate().methodBodyOrigin(methodKey));
      for (var result : List.of(valid, decode(valid))) {
        var locals = result.body(methodKey).orElseThrow().root().descendantsAndSelf().stream().filter(node -> node.value() instanceof LocalDeclaration).toList();
        assertEquals(Optional.of(Set.of(JavaDeclarationModifier.FINAL)), result.aggregate().modifierOwner(locals.getFirst().nodeId()).orElseThrow().writtenModifiers());
      }
      for (var original : List.of(recovered, withheld)) {
        var origin = original == recovered ? MethodBodyOrigin.COMPILER_ATTRIBUTED_BODY : MethodBodyOrigin.UNAVAILABLE_SOURCE_POSITION;
        for (var result : List.of(original, decode(original))) {
          assertEquals(AstCompletion.INCOMPLETE, result.completion());
          assertEquals(original.diagnostics(), result.diagnostics());
          assertEquals(Optional.of(origin), result.aggregate().methodBodyOrigin(methodKey));
          var locals = result.body(methodKey).orElseThrow().root().descendantsAndSelf().stream().filter(node -> node.value() instanceof LocalDeclaration).toList();
          assertEquals(List.of("a", "b", "plain"), locals.stream().map(node -> node.value(LocalDeclaration.class).name()).toList());
          var first = locals.getFirst();
          assertTrue(first.writtenModifiers().isEmpty());
          assertEquals(List.of(new Slot(false, Optional.of(JavaDeclarationModifier.FINAL))), first.value(LocalDeclaration.class).modifierHeader().slots());
          assertEquals(ModifierHeader.SHARED, locals.get(1).value(LocalDeclaration.class).modifierHeader());
          assertSame(first, result.aggregate().modifierOwner(locals.get(1).nodeId()).orElseThrow());
          assertSame(locals.getLast(), result.aggregate().modifierOwner(locals.getLast().nodeId()).orElseThrow());
          assertTrue(locals.get(1).writtenModifiers().isEmpty());
          assertEquals(Optional.of(Set.of()), locals.getLast().writtenModifiers());
          assertTrue(first.children(SyntaxRole.MODIFIER_KEYWORD).isEmpty());
          assertTrue(result.qualification().reasons().stream().anyMatch(reason -> reason.subject().equals(new Node(first.nodeId(), first.sourceFileKey())) && reason.role() == EvidenceRole.SOURCE_FORM));
          assertTrue(result.coverage().validationEvidence().writtenInventory().contexts().stream()
              .flatMap(context -> context.modifierEncounters().stream()).anyMatch(slot -> slot.keyword().equals(Optional.of(JavaDeclarationModifier.FINAL)) && slot.origin().isPresent()));
        }
      }
    }
  }

  @Test
  void givenAConstructorBodyWithoutItsPosition_whenReadBack_thenInsertedSuperDoesNotDisplaceLocalHeaders() throws IOException {
    // Arrange
    var profile = AstProfile.JAVA_SOURCE_MODULE_SERVICES;
    var original = produce("class Calls { Calls() { final int p=1; int plain=2; f(); } void f() {} }", profile);
    var key = original.program().methods().stream().filter(method -> method.constructor()).findFirst().orElseThrow().methodKey();

    // Act
    var partial = JavaCoverageTestSupport.withUnavailableBody(original.snapshot(), profile, "<init>");

    // Assert
    assertEquals(Optional.of(MethodBodyOrigin.SOURCE_AST), original.aggregate().methodBodyOrigin(key));
    for (var result : List.of(partial, decode(partial))) {
      assertEquals(Optional.of(MethodBodyOrigin.UNAVAILABLE_SOURCE_POSITION), result.aggregate().methodBodyOrigin(key));
      var nodes = result.body(key).orElseThrow().root().descendantsAndSelf();
      var locals = nodes.stream().filter(node -> node.value() instanceof LocalDeclaration).toList();
      assertEquals(List.of("p", "plain"), locals.stream().map(node -> node.value(LocalDeclaration.class).name()).toList());
      var owner = locals.getFirst();
      assertEquals(List.of(new Slot(false, Optional.of(JavaDeclarationModifier.FINAL))), owner.value(LocalDeclaration.class).modifierHeader().slots());
      assertTrue(owner.writtenModifiers().isEmpty());
      assertEquals(Optional.of(Set.of()), locals.getLast().writtenModifiers());
      var calls = nodes.stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION).toList();
      assertEquals(2, calls.size());
      assertEquals(Optional.of("f"), calls.getLast().invocationName().knownSpelling());
      assertEquals(Set.of(new Node(owner.nodeId(), owner.sourceFileKey()), new Node(calls.getLast().nodeId(), owner.sourceFileKey())),
          Set.copyOf(result.qualification().reasons().stream().filter(reason -> reason.role() == EvidenceRole.SOURCE_FORM).map(reason -> reason.subject()).toList()));
    }
  }

  @Test
  void givenAnInferredLambdaParameter_whenItsCompilerRangeBeginsAtVar_thenItsLeadingHeaderRemainsPhysicalAfterReadmission() {
    // Arrange
    for (var parameter : List.of("final var x", "final /* before type */ var x", "@Mark final var x", "final int x")) {
      var text = "@interface Mark {} class T { interface F { int apply(int x); } F m() { return (" + parameter + ") -> x; } }";
      var fresh = produce(text, AstProfile.JAVA_SOURCE_MODULE_SERVICES);

      // Act and assert
      for (var result : List.of(fresh, decode(fresh))) {
        assertEquals(AstCompletion.COMPLETE, result.completion(), result.diagnostics()::toString);
        var local = result.aggregate().nodes().stream().filter(node -> node.value() instanceof LocalDeclaration).findFirst().orElseThrow();
        var file = local.sourceFileKey();
        var start = text.indexOf(parameter);
        var mark = text.indexOf("final", start);
        var header = local.value(LocalDeclaration.class).modifierHeader();
        assertEquals(Optional.of(new SourceSpan(file, start, mark + "final".length())), header.extent());
        assertEquals(Optional.of(Set.of(JavaDeclarationModifier.FINAL)), local.writtenModifiers());
        var originalStart = parameter.startsWith("final") && parameter.contains("var") ? text.indexOf("var", mark) : start;
        assertEquals(originalStart, local.origin().orElseThrow().startOffset());
        var words = local.modifierOccurrences().stream().flatMap(node -> node.origin().stream())
            .map(range -> text.substring(Math.toIntExact(range.startOffset()), Math.toIntExact(range.endOffsetExclusive()))).toList();
        assertEquals(parameter.startsWith("@Mark") ? List.of("@Mark", "final") : List.of("final"), words);
      }
    }
  }

  @Test
  void givenEmbeddedHeaderConstituents_whenTheirRangesDoNotBelongToTheHeader_thenOnlyComparablePhysicalChildrenAreReturned() {
    // Arrange
    var text = "@interface Mark {} class T { @Mark private int f; int after; }";
    var original = produce(text, AstProfile.JAVA_SOURCE_MODULE_SERVICES);
    var field = original.aggregate().nodes().stream().filter(node -> node.value() instanceof VariableDeclaration variable && variable.name().equals("f")).findFirst().orElseThrow();
    var file = field.sourceFileKey();
    var annotation = field.children(SyntaxRole.ANNOTATION).getFirst();
    var keyword = field.children(SyntaxRole.MODIFIER_KEYWORD).getFirst();
    var other = text.indexOf("after");
    var insideDeclaration = text.indexOf("int f");
    record Location(String file, SourceSpan span) {}
    var locations = List.of(new Location(file, new SourceSpan(file, text.indexOf("@Mark"), text.indexOf("@Mark"))),
        new Location(file, new SourceSpan(file, insideDeclaration, insideDeclaration + 3)),
        new Location(file, new SourceSpan(file, other, other + 5)), new Location("other", new SourceSpan("other", 0, 5)));

    // Act and assert
    var foreignExtent = Optional.of(new SourceSpan("other", 0, 5));
    var layout = field.value(VariableDeclaration.class).modifierHeader();
    assertThrows(IllegalArgumentException.class, () -> new ModifierHeader(true, foreignExtent, List.of()));
    assertThrows(IllegalArgumentException.class, () -> withHeader(field, new ModifierHeader(false, foreignExtent, layout.slots()), field.children()));
    for (var location : locations) {
      var displaced = SyntaxNode.source(location.file(), annotation.structuralPath(), annotation.sourceKind(), annotation.syntaxKind(), annotation.type(),
          annotation.value(), annotation.children(), annotation.semanticReference(), location.span());
      var children = field.children().stream().map(edge -> edge.node() == annotation ? new SyntaxChild(edge.role(), edge.position(), displaced) : edge).toList();
      var embedded = withHeader(field, field.value(VariableDeclaration.class).modifierHeader(), children);
      assertEquals(List.of(displaced), embedded.children(SyntaxRole.ANNOTATION));
      assertEquals(List.of(keyword), embedded.modifierOccurrences());
      assertEquals(Optional.of(Set.of(JavaDeclarationModifier.PRIVATE)), embedded.writtenModifiers());
    }
    var outside = new SourceSpan(file, other, other + 5);
    var displaced = SyntaxNode.source(file, keyword.structuralPath(), keyword.sourceKind(), keyword.syntaxKind(), keyword.type(),
        keyword.value(), keyword.children(), keyword.semanticReference(), outside);
    var children = field.children().stream().map(edge -> edge.node() == keyword ? new SyntaxChild(edge.role(), edge.position(), displaced) : edge).toList();
    var embedded = withHeader(field, field.value(VariableDeclaration.class).modifierHeader(), children);
    assertEquals(List.of(annotation), embedded.modifierOccurrences());
    assertTrue(embedded.writtenModifiers().isEmpty());
  }

  @Test
  void givenAnEmbeddedAnnotationWithoutAnOrigin_whenEnumeratingPhysicalModifiers_thenItsStructuralEdgeSurvives() {
    // Arrange
    var original = produce("@interface Mark {} class T { @Mark int a; @Mark private int b; }", AstProfile.JAVA_SOURCE_MODULE_SERVICES);
    var fields = original.aggregate().nodes().stream().filter(node -> node.value() instanceof VariableDeclaration).toList();
    assertEquals(2, fields.size());
    assertAll(fields.stream().map(field -> () -> {
      var annotated = field.children(SyntaxRole.ANNOTATION).getFirst();
      var missing = SyntaxNode.withoutDirectSource(annotated.sourceFileKey(), annotated.structuralPath(), annotated.sourceKind(), annotated.syntaxKind(),
          annotated.type(), annotated.value(), annotated.children(), annotated.semanticReference());
      var edges = field.children().stream().map(edge -> edge.node() == annotated ? new SyntaxChild(edge.role(), edge.position(), missing) : edge).toList();
      var embedded = withHeader(field, field.value(VariableDeclaration.class).modifierHeader(), edges);

      // Act and assert
      assertEquals(List.of(missing), embedded.children(SyntaxRole.ANNOTATION));
      assertEquals(field.children(SyntaxRole.MODIFIER_KEYWORD), embedded.modifierOccurrences());
      assertThrows(IllegalArgumentException.class, () -> CopiedSourceTree.replacing(original, field, embedded));
    }));
  }

  @Test
  void givenDeclarationAndTypeUseAnnotations_whenQueried_thenOnlyPhysicalHeadersHaveModifierOccurrences() {
    // Arrange
    var text = "import java.lang.annotation.*; @Target(ElementType.TYPE_USE) @interface A {} "
        + "class T { final String @A [] xs = new String @A [1]; java.util.List<@A String> strings; private @A static int f, g; }";
    var fresh = produce(text, AstProfile.JAVA_SOURCE_MODULE_SERVICES);

    // Act and assert
    for (var result : List.of(fresh, decode(fresh))) {
      assertEquals(AstCompletion.COMPLETE, result.completion());
      assertTrue(result.diagnostics().isEmpty());
      var tree = result.aggregate();
      var typeAnnotations = new ArrayList<Integer>();
      for (var node : tree.nodes()) {
        if (tree.modifierOwner(node.nodeId()).isEmpty()) {
          for (var annotation : node.children(SyntaxRole.ANNOTATION)) {
            var span = annotation.origin().orElseThrow();
            var start = Math.toIntExact(span.startOffset());
            assertEquals("@A", text.substring(start, Math.toIntExact(span.endOffsetExclusive())));
            typeAnnotations.add(start);
          }
          assertTrue(node.modifierOccurrences().isEmpty(), node.syntaxKind()::name);
        }
        if (node.value() instanceof VariableDeclaration field) {
          var expected = switch (field.name()) {
            case "xs" -> List.of("final");
            case "f" -> List.of("private", "@A", "static");
            default -> List.<String>of();
          };
          var words = node.modifierOccurrences().stream().map(occurrence -> occurrence.origin().orElseThrow())
              .map(span -> text.substring(Math.toIntExact(span.startOffset()), Math.toIntExact(span.endOffsetExclusive()))).toList();
          assertEquals(expected, words, field::name);
          if (field.name().equals("g")) {
            assertEquals("f", tree.modifierOwner(node.nodeId()).orElseThrow().value(VariableDeclaration.class).name());
          }
        }
      }
      assertEquals(List.of(text.indexOf("@A []"), text.indexOf("@A [1]"), text.indexOf("@A String")), typeAnnotations.stream().sorted().toList());
    }
  }

  @Test
  void givenSharedFieldAndLocalHeaders_whenReadBack_thenEachKeywordHasOnePhysicalOwner() {
    // Arrange
    var text = "@interface Mark {} class T { private @Mark static int a, b; void run() { final int x = 1, y = 2; @Mark int c, d; } }";
    for (var profile : PROFILES) {
      // Act
      var fresh = produce(text, profile);
      // Assert
      for (var result : List.of(fresh, decode(fresh))) {
        var tree = result.aggregate();
        var declarations = tree.nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_DECLARATION || node.syntaxKind() == SyntaxKind.LOCAL_DECLARATION).toList();
        for (var pair : List.of(List.of("a", "b"), List.of("x", "y"), List.of("c", "d"))) {
          var selected = declarations.stream().filter(node -> pair.contains(node.value() instanceof LocalDeclaration local ? local.name() : node.value(VariableDeclaration.class).name())).toList();
          assertEquals(2, selected.size());
          var first = selected.getFirst();
          assertEquals(first, tree.modifierOwner(selected.getLast().nodeId()).orElseThrow());
          assertEquals(first, tree.modifierOwner(first.nodeId()).orElseThrow());
          assertTrue(selected.getLast().children(SyntaxRole.MODIFIER_KEYWORD).isEmpty());
          var expected = switch (pair.getFirst()) {
            case "a" -> List.of("private", "static");
            case "x" -> List.of("final");
            default -> List.<String>of();
          };
          assertEquals(expected, first.writtenModifiers().orElseThrow().stream().map(JavaDeclarationModifier::spelling).toList());
          var leaves = first.children(SyntaxRole.MODIFIER_KEYWORD);
          for (int i = 0; i < expected.size(); i++) {
            var word = expected.get(i);
            var start = text.indexOf(word);
            var range = new SourceSpan(first.sourceFileKey(), start, start + word.length());
            var keys = tree.rangeTuples().stream().filter(row -> row.range().equals(range)).map(row -> row.nodeKey()).toList();
            var child = leaves.get(i);
            assertEquals(List.of(child.nodeId()), keys);
            assertEquals(first.structuralPath().child(SyntaxRole.MODIFIER_KEYWORD, i), child.structuralPath());
            assertEquals(child, tree.node(child.nodeId()).orElseThrow());
            assertEquals(JavaSourceKind.MODIFIER_KEYWORD, child.sourceKind());
            assertTrue(child.children().isEmpty());
            assertTrue(child.semanticReference().isEmpty());
          }
          var sequence = first.modifierOccurrences().stream().map(node -> node.origin().orElseThrow())
              .map(span -> text.substring(Math.toIntExact(span.startOffset()), Math.toIntExact(span.endOffsetExclusive()))).toList();
          assertEquals(pair.getFirst().equals("a") ? List.of("private", "@Mark", "static") : pair.getFirst().equals("c") ? List.of("@Mark") : List.of("final"), sequence);
        }
      }
    }
  }

  @Test
  void givenOneMissingKeyword_whenReadmitted_thenTheGroupPreservesItsOriginalOrdinalsAndPublicationDecision() {
    // Arrange
    var source = "class T { private static transient int a, b; }";
    var acquisitions = new AtomicInteger();
    var failure = new RepositoryException("Cannot acquire repository", new IllegalStateException("Controlled acquisition"));
    var retention = AnalysisCapabilities.astRetention(context -> {
      acquisitions.incrementAndGet();
      throw failure;
    });
    for (var profile : PROFILES) {
      var complete = produce(source, profile);
      assertEquals(AstCompletion.COMPLETE, complete.completion(), complete.qualification()::toString);
      var fields = complete.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_DECLARATION).toList();
      var first = fields.getFirst();
      var original = first.children(SyntaxRole.MODIFIER_KEYWORD);
      var captured = JavaCoverageTestSupport.capture(SourceValueCapture.capture(complete), profile);
      for (int i = 0; i < original.size(); i++) {
        var missing = i;
        var slots = new ArrayList<>(((Owner) first.value()).modifierHeader().slots());
        slots.set(i, new Slot(false, Optional.of(original.get(i).value(ModifierKeyword.class).keyword())));
        var edges = first.children().stream().filter(child -> child.role() != SyntaxRole.MODIFIER_KEYWORD || child.position() != missing).toList();
        var changed = withHeader(first, new ModifierHeader(false, ((Owner) first.value()).modifierHeader().extent(), slots), edges);
        var aggregate = CopiedSourceTree.replacing(complete, first, changed);
        // Act
        var input = captured.withInventoryFacts(captured.inventory(), complete.program(), Optional.of(aggregate));
        var partial = AstProductionAdmission.outcome(input, profile, complete.identity().semanticProductionRevision());
        var publication = retention.retainAst(new AstPublicationRequest(partial, PublicationIntent.SAVE_COMPLETE_AST));
        // Assert
        assertEquals(PublicationStatus.NOT_ELIGIBLE, publication.status());
        assertEquals(CommitKnowledge.NOT_STARTED, publication.knowledge());
        assertEquals(0, acquisitions.get());
        var produced = partial.result().orElseThrow();
        for (var result : List.of(produced, decode(produced))) {
          assertEquals(AstCompletion.INCOMPLETE, result.completion());
          assertEquals(produced.diagnostics(), result.diagnostics());
          assertTrue(result.qualification().reasons().stream().anyMatch(reason -> reason.role() == EvidenceRole.SOURCE_FORM
              && reason.subject().equals(new Node(first.nodeId(), first.sourceFileKey()))));
          for (var field : fields) {
            var header = result.aggregate().modifierOwner(field.nodeId()).orElseThrow();
            assertEquals(first.nodeId(), header.nodeId());
            assertTrue(header.writtenModifiers().isEmpty());
            assertEquals(header.children(SyntaxRole.MODIFIER_KEYWORD), header.modifierOccurrences());
            assertEquals(edges.stream().filter(child -> child.role() == SyntaxRole.MODIFIER_KEYWORD).map(SyntaxChild::position).toList(),
                header.children().stream().filter(child -> child.role() == SyntaxRole.MODIFIER_KEYWORD).map(SyntaxChild::position).toList());
            assertEquals(original.stream().filter(word -> !word.equals(original.get(missing))).map(SyntaxNode::rangeTuple).toList(),
                header.children(SyntaxRole.MODIFIER_KEYWORD).stream().map(SyntaxNode::rangeTuple).toList());
          }
        }
        assertThrows(IllegalArgumentException.class, () -> withHeader(first, ((Owner) first.value()).modifierHeader(), edges));
      }
      var publication = retention.retainAst(new AstPublicationRequest(AstOutcome.available(complete), PublicationIntent.SAVE_COMPLETE_AST));
      assertEquals(1, acquisitions.getAndSet(0));
      assertEquals(PublicationStatus.FAILED, publication.status());
      assertSame(failure, publication.failure().orElseThrow().effectivePrimary());
    }
  }

  @Test
  void givenEscapedAndRecoveredHeaders_whenNavigatedAcrossProfiles_thenOnlyPhysicalKeywordsBelongToTheDeclaration() {
    // Arrange
    var raw = "non" + "\\u002d" + "sealed";
    for (var tail : List.of("", " int broken = ;")) {
      var source = "sealed class Base permits T {} " + raw + " class T extends Base { @interface Mark {} @Mark int a, b; void run(final int n) {" + tail + "} }";
      for (var profile : PROFILES) {
        // Act
        var fresh = produce(source, profile);
        // Assert
        for (var result : List.of(fresh, decode(fresh))) {
          var tree = result.aggregate();
          assertEquals(fresh.diagnostics(), result.diagnostics());
          if (!tail.isEmpty()) {
            assertEquals(AstCompletion.INCOMPLETE, result.completion());
            assertTrue(!result.diagnostics().isEmpty());
          }
          var child = tree.nodes().stream().filter(node -> node.value() instanceof ModifierKeyword keyword && keyword.keyword() == JavaDeclarationModifier.NON_SEALED).findFirst().orElseThrow();
          var start = source.indexOf(raw);
          assertEquals(new SourceSpan(child.sourceFileKey(), start, start + raw.length()), child.origin().orElseThrow());
          for (var declaration : tree.nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_DECLARATION).toList()) {
            var header = tree.modifierOwner(declaration.nodeId()).orElseThrow();
            assertTrue(header.writtenModifiers().orElseThrow().isEmpty());
            assertEquals(1, header.children(SyntaxRole.ANNOTATION).size());
          }
        }
      }
    }
  }

  @Test
  void givenEveryReferenceDeclarationForm_whenReadBack_thenEachExplicitKeywordBelongsToItsGrammaticalOwner() {
    // Arrange
    var source = """
        abstract class T {
          protected T() {}
          volatile int field;
          synchronized void act(final int arg, final String... rest) { final int local=1; }
          protected interface I { public static final int CONSTANT=1; }
          private enum E { ITEM }
          private @interface A { public abstract int value(); }
          static record R(int x) { public R {} }
        }
        """;
    record Declaration(String prefix, SyntaxKind kind, List<String> words) {}
    var type = SyntaxKind.TYPE_DECLARATION;
    var method = SyntaxKind.METHOD_DECLARATION;
    var parameter = SyntaxKind.PARAMETER_DECLARATION;
    var field = SyntaxKind.FIELD_DECLARATION;
    var declarations = List.of(new Declaration("abstract class", type, List.of("abstract")),
        new Declaration("protected T()", method, List.of("protected")), new Declaration("volatile int", field, List.of("volatile")),
        new Declaration("synchronized void", method, List.of("synchronized")), new Declaration("final int arg", parameter, List.of("final")),
        new Declaration("final String...", parameter, List.of("final")), new Declaration("final int local", SyntaxKind.LOCAL_DECLARATION, List.of("final")),
        new Declaration("protected interface", type, List.of("protected")), new Declaration("public static final", field, List.of("public", "static", "final")),
        new Declaration("private enum", type, List.of("private")), new Declaration("private @interface", type, List.of("private")),
        new Declaration("public abstract int value", method, List.of("public", "abstract")), new Declaration("static record", type, List.of("static")),
        new Declaration("public R", method, List.of("public")));
    for (var profile : PROFILES) {
      // Act
      var fresh = produce(source, profile);
      // Assert
      for (var result : List.of(fresh, decode(fresh))) {
        for (var declaration : declarations) {
          var offset = source.indexOf(declaration.prefix());
          var candidates = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == declaration.kind())
              .filter(node -> node.origin().filter(span -> span.startOffset() == offset).isPresent()).toList();
          assertEquals(1, candidates.size(), profile.version() + " " + declaration.prefix());
          var header = result.aggregate().modifierOwner(candidates.getFirst().nodeId()).orElseThrow();
          assertEquals(declaration.words(), header.writtenModifiers().orElseThrow().stream().map(JavaDeclarationModifier::spelling).toList());
          for (var edge : header.children().stream().filter(child -> child.role() == SyntaxRole.MODIFIER_KEYWORD).toList()) {
            var word = declaration.words().get(edge.position());
            var start = source.indexOf(word, offset);
            assertEquals(new SourceSpan(header.sourceFileKey(), start, start + word.length()), edge.node().origin().orElseThrow());
          }
        }
      }
    }
  }

  @Test
  void givenRecordComponentsAndReceivers_whenReadBack_thenOnlyTheExplicitParametersOwnWrittenKeywords() {
    var annotation = "@java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE) @interface Mark {} ";
    for (var damaged : List.of(false, true)) {
      var modifier = damaged ? "final " : "";
      var source = annotation + "record T(" + modifier + "int x, String... rest) { void m("
          + modifier + "@Mark T this) {} void bare(T this) {} }";
      for (var profile : PROFILES) {
        var fresh = produce(source, profile);
        for (var result : List.of(fresh, decode(fresh))) {
          assertEquals(damaged ? AstCompletion.INCOMPLETE : AstCompletion.COMPLETE, result.completion(), result.qualification()::toString);
          assertEquals(fresh.diagnostics(), result.diagnostics());
          var owners = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.RECORD_COMPONENT_DECLARATION
              || node.syntaxKind() == SyntaxKind.RECEIVER_PARAMETER).toList();
          assertEquals(4, owners.size());
          for (var owner : owners) {
            var range = owner.origin().orElseThrow();
            var start = Math.toIntExact(range.startOffset());
            var written = source.startsWith("final ", start);
            assertSame(owner, result.aggregate().modifierOwner(owner.nodeId()).orElseThrow());
            assertEquals(written ? List.of(JavaDeclarationModifier.FINAL) : List.of(), List.copyOf(owner.writtenModifiers().orElseThrow()));
            var children = owner.children(SyntaxRole.MODIFIER_KEYWORD);
            assertEquals(written ? 1 : 0, children.size());
            if (written) {
              var child = children.getFirst();
              assertEquals(new SourceSpan(owner.sourceFileKey(), start, start + "final".length()), child.origin().orElseThrow());
              assertEquals(owner.structuralPath().child(SyntaxRole.MODIFIER_KEYWORD, 0), child.structuralPath());
              assertEquals(JavaDeclarationModifier.FINAL, child.value(ModifierKeyword.class).keyword());
            }
          }
          assertEquals(damaged ? 2 : 0, owners.stream().mapToInt(owner -> owner.children(SyntaxRole.MODIFIER_KEYWORD).size()).sum());
        }
      }
    }
  }

  @Test
  void givenUnlocatedComponentAndReceiverKeywords_whenReadBack_thenTheMissingEvidenceStaysWithEachExplicitOwner() {
    var source = "record T(fi\\u00nal int x, String... rest) { void m(fi\\u00nal T this) {} }";
    for (var profile : PROFILES) {
      var fresh = produce(source, profile);
      assertTrue(fresh.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("compiler.err.illegal.unicode.esc")));
      for (var result : List.of(fresh, decode(fresh))) {
        assertEquals(AstCompletion.INCOMPLETE, result.completion());
        assertEquals(fresh.diagnostics(), result.diagnostics());
        var owners = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.RECORD_COMPONENT_DECLARATION
            || node.syntaxKind() == SyntaxKind.RECEIVER_PARAMETER).toList();
        assertEquals(3, owners.size());
        for (var owner : owners) {
          assertSame(owner, result.aggregate().modifierOwner(owner.nodeId()).orElseThrow());
          assertTrue(owner.children(SyntaxRole.MODIFIER_KEYWORD).isEmpty());
          if (source.startsWith("String", Math.toIntExact(owner.origin().orElseThrow().startOffset()))) {
            assertTrue(owner.writtenModifiers().orElseThrow().isEmpty());
          } else {
            assertTrue(owner.writtenModifiers().isEmpty());
            assertEquals(List.of(new Slot(false, Optional.of(JavaDeclarationModifier.FINAL))), ((Owner) owner.value()).modifierHeader().slots());
            assertTrue(result.qualification().reasons().stream().anyMatch(reason -> reason.role() == EvidenceRole.SOURCE_FORM
                && reason.subject().equals(new Node(owner.nodeId(), owner.sourceFileKey()))));
          }
        }
      }
    }
  }

  @Test
  void givenARecoveredModifierSpelling_whenProducingAndDecoding_thenUnlocatedEncountersKeepTheirOriginalOrdinals() {
    // Arrange
    for (var damaged : List.of("pri\\u00vate", "pri\\u00\uFF176ate", "\\u00private")) {
      var source = "class T { " + damaged + " static int a,b; transient " + damaged + " static int c,d; static "
          + damaged + " int e,f; " + damaged + " int g,h; }";
      for (var profile : PROFILES) {
        // Act
        var fresh = produce(source, profile);
        // Assert
        if (damaged.contains("00vate")) {
          assertTrue(fresh.diagnostics().stream().anyMatch(diagnostic -> diagnostic.code().equals("compiler.err.illegal.unicode.esc")));
        }
        for (var result : List.of(fresh, decode(fresh))) {
          assertEquals(AstCompletion.INCOMPLETE, result.completion());
          assertEquals(fresh.diagnostics(), result.diagnostics());
          assertRecoveredGroup(result, source, "a", "b", 0, List.of("private", "static"));
          assertRecoveredGroup(result, source, "c", "d", 1, List.of("transient", "private", "static"));
          assertRecoveredGroup(result, source, "e", "f", 1, List.of("static", "private"));
          assertRecoveredGroup(result, source, "g", "h", 0, List.of("private"));
        }
      }
    }
  }

  private static void assertRecoveredGroup(AstResult result, String source, String firstName, String siblingName,
      int missing, List<String> expected) {
    var tree = result.aggregate();
    var fields = tree.nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_DECLARATION)
        .filter(node -> List.of(firstName, siblingName).contains(node.value(VariableDeclaration.class).name())).toList();
    assertEquals(2, fields.size());
    var first = fields.getFirst();
    assertEquals(firstName, first.value(VariableDeclaration.class).name());
    assertSame(first, tree.modifierOwner(fields.getLast().nodeId()).orElseThrow());
    assertTrue(first.writtenModifiers().isEmpty());
    assertTrue(result.qualification().reasons().stream().anyMatch(reason -> reason.role() == EvidenceRole.SOURCE_FORM
        && reason.subject().equals(new Node(first.nodeId(), first.sourceFileKey()))));
    var slots = first.value(VariableDeclaration.class).modifierHeader().slots();
    assertEquals(expected.size(), slots.size());
    assertEquals(new Slot(false, Optional.of(JavaDeclarationModifier.PRIVATE)), slots.get(missing));
    var edges = first.children().stream().filter(child -> child.role() == SyntaxRole.MODIFIER_KEYWORD).toList();
    assertEquals(expected.size() - 1, edges.size());
    for (var edge : edges) {
      var position = edge.position();
      assertTrue(position != missing);
      var word = expected.get(position);
      assertEquals(word, edge.node().value(ModifierKeyword.class).keyword().spelling());
      var start = source.indexOf(word, Math.toIntExact(first.origin().orElseThrow().startOffset()));
      assertEquals(new SourceSpan(first.sourceFileKey(), start, start + word.length()), edge.node().origin().orElseThrow());
      assertEquals(first.structuralPath().child(SyntaxRole.MODIFIER_KEYWORD, position), edge.node().structuralPath());
    }
  }

  @Test
  void givenARepeatedWrittenKeyword_whenReadBack_thenEveryPhysicalSlotSurvivesAndMembershipIsUnique() {
    // Arrange
    var source = "class T { static private private int field; }";
    var expected = List.of(JavaDeclarationModifier.STATIC, JavaDeclarationModifier.PRIVATE);
    // Act
    var fresh = produce(source, AstProfile.JAVA_SOURCE_EXPANDED);
    // Assert
    for (var result : List.of(fresh, decode(fresh))) {
      assertEquals(AstCompletion.INCOMPLETE, result.completion());
      assertTrue(!result.diagnostics().isEmpty());
      assertEquals(fresh.diagnostics(), result.diagnostics());
      var field = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_DECLARATION).findFirst().orElseThrow();
      assertEquals(expected, List.copyOf(field.writtenModifiers().orElseThrow()));
      var leaves = field.children(SyntaxRole.MODIFIER_KEYWORD);
      assertEquals(List.of(JavaDeclarationModifier.STATIC, JavaDeclarationModifier.PRIVATE, JavaDeclarationModifier.PRIVATE),
          leaves.stream().map(leaf -> leaf.value(ModifierKeyword.class).keyword()).toList());
      assertEquals(List.of(source.indexOf("static"), source.indexOf("private"), source.lastIndexOf("private")),
          leaves.stream().map(leaf -> Math.toIntExact(leaf.origin().orElseThrow().startOffset())).toList());
    }
  }

  private static SyntaxNode withHeader(SyntaxNode field, ModifierHeader header, List<SyntaxChild> children) {
    var value = field.value(VariableDeclaration.class);
    var changed = new VariableDeclaration(value.name(), value.ownerKey(), value.declarationKey(), value.kind(), header, value.effectiveModifiers(),
        value.declaredType(), value.annotations(), value.type(), value.initializer(), value.argumentList(), value.arguments(), value.constantBody(), value.sharedDeclaratorKeys());
    return SyntaxNode.source(field.sourceFileKey(), field.structuralPath(), field.sourceKind(), field.syntaxKind(), field.type(), changed,
        children, field.semanticReference(), field.origin().orElseThrow());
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

}

package org.aquilagraph.library;

import org.aquilagraph.source.api.SourceContext;
import org.aquilagraph.source.api.InvocationForm;
import static org.aquilagraph.testsupport.TestLocations.capturedAbsolute;
import static org.aquilagraph.testsupport.TestLocations.capturedPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.aquilagraph.application.port.RepositoryException;
import org.aquilagraph.source.api.MethodBodyOrigin;
import org.aquilagraph.source.api.SyntaxValue;
import org.aquilagraph.testsupport.MemberSelectorFixture;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.aquilagraph.application.AnalysisCapabilities;
import org.aquilagraph.application.AstPublicationRequest;
import org.aquilagraph.application.CommitKnowledge;
import org.aquilagraph.application.PublicationIntent;
import org.aquilagraph.application.PublicationStatus;
import org.aquilagraph.cfg.CfgDerivers;
import org.aquilagraph.cfg.api.CfgProfile;
import org.aquilagraph.cfg.api.CfgRequest;
import org.aquilagraph.cfg.api.MethodCfgState;
import org.aquilagraph.cfg.api.OperationKind;
import org.aquilagraph.cfg.api.OperationNode;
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
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.JavaTypeDeclarationIdentity;
import org.aquilagraph.source.api.MemberNameEvidence;
import org.aquilagraph.source.api.ReferenceKind;
import org.aquilagraph.source.api.SourceQualificationReason;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxType;
import org.aquilagraph.source.retention.AstCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WrittenMemberNavigationTest {
  private static final List<AstProfile> PROFILES = List.of(AstProfile.JAVA_SOURCE_BOUNDED, AstProfile.JAVA_SOURCE_EXPANDED, AstProfile.JAVA_SOURCE_INITIALIZATION,
        AstProfile.JAVA_SOURCE_NESTED, AstProfile.JAVA_SOURCE_ENUM_INITIALIZATION, AstProfile.JAVA_SOURCE_DECLARATIONS,
        AstProfile.JAVA_SOURCE_UNITS, AstProfile.JAVA_SOURCE_FIDELITY, AstProfile.JAVA_SOURCE_MODULE_SERVICES);
  @TempDir Path directory;

  @Test
  void givenBareAndRepeatedFieldSelections_whenReadingEveryProfile_thenEachWrittenTokenHasOneOwner() {
    // Arrange
    var template = "class T { T field; T read(){ %s return field.field.field; } }";
    for (var profile : PROFILES) {
      for (var recovery : List.of("", "missing();")) {
        var source = template.formatted(recovery);
        // Act
        var fresh = produce(source, profile);
        var decoded = decode(fresh);
        // Assert
        assertEquals(recovery.isEmpty() ? AstCompletion.COMPLETE : AstCompletion.INCOMPLETE, fresh.completion(), fresh.qualification()::toString);
        assertEquals(fresh.diagnostics(), decoded.diagnostics());
        for (var result : List.of(fresh, decoded)) {
          var start = source.indexOf("field.field.field");
          var bare = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.FIELD_ACCESS
              && node.sourceKind() == JavaSourceKind.IDENTIFIER && node.origin().equals(Optional.of(span(result, start, start + 5)))).findFirst().orElseThrow();
          assertEquals(List.of(), bare.children(SyntaxRole.MEMBER_NAME));
          assertEquals(new MemberNameEvidence(Optional.of("field"), bare.origin()), bare.memberName().orElseThrow());
          assertEquals(ReferenceKind.FIELD, bare.requiredReference().referenceKind());
          var inner = selected(result, start + 6, "field", SyntaxKind.FIELD_ACCESS);
          var outer = selected(result, start + 12, "field", SyntaxKind.FIELD_ACCESS);
          assertSame(bare, inner.requiredChild(SyntaxRole.RECEIVER));
          assertSame(inner, outer.requiredChild(SyntaxRole.RECEIVER));
        }
        var inner = selected(fresh, source.indexOf("field.field.field") + 6, "field", SyntaxKind.FIELD_ACCESS);
        var incomplete = MemberSelectorFixture.withoutProjectedName(fresh, inner, true).result().orElseThrow();
        var partial = decode(incomplete);
        assertEquals(AstCompletion.INCOMPLETE, partial.completion());
        assertEquals(incomplete.coverage(), partial.coverage());
        assertEquals(incomplete.qualification(), partial.qualification());
        assertEquals(fresh.diagnostics(), partial.diagnostics());
        assertTrue(partial.qualification().reasons().stream().anyMatch(reason -> reason.role() == SourceQualificationReason.EvidenceRole.SOURCE_FORM
            && reason.subject().equals(new SourceQualificationReason.Node(inner.nodeId(), inner.sourceFileKey()))));
        assertEquals(new MemberNameEvidence(Optional.of("field"), Optional.empty()), partial.aggregate().node(inner.nodeId()).orElseThrow().memberName().orElseThrow());
        selected(partial, source.lastIndexOf("field"), "field", SyntaxKind.FIELD_ACCESS);
      }
    }
  }

  @Test
  void givenRecoveredSelectorAndClassLiteral_whenReadingEveryProfile_thenUnknownAndInapplicableStayDistinct() {
    // Arrange
    var text = "class T { Object broken(){return this.;} Class<?> valid(){return T.class;} }";
    for (var profile : PROFILES) {
      // Act
      var fresh = produce(text, profile);
      // Assert
      assertFalse(fresh.diagnostics().isEmpty());
      for (var result : List.of(fresh, decode(fresh))) {
        assertEquals(AstCompletion.INCOMPLETE, result.completion());
        assertEquals(fresh.diagnostics(), result.diagnostics());
        for (var fragment : List.of("this.", "T.class")) {
          var start = text.indexOf(fragment);
          var range = span(result, start, start + fragment.length());
          var expected = fragment.equals("this.") ? Optional.of(new MemberNameEvidence(Optional.empty(), Optional.empty()))
              : Optional.<MemberNameEvidence>empty();
          var original = result.coverage().validationEvidence().writtenInventory().contexts().stream()
              .filter(context -> context.address().partition() == SourceContext.Partition.TREE
                  && context.feature().filter(feature -> JavaSourceKind.MEMBER_SELECT.name().equals(feature.identifier())).isPresent()
                  && context.origins().equals(List.of(range))).findFirst().orElseThrow();
          var owner = result.aggregate().nodes().stream().filter(node -> node.origin().equals(Optional.of(range))
              && node.sourceKind() == JavaSourceKind.MEMBER_SELECT).findFirst().orElseThrow();
          assertEquals(expected, original.memberName());
          assertEquals(expected, owner.memberName());
          assertTrue(owner.optionalChild(SyntaxRole.MEMBER_NAME).isEmpty());
          if (expected.isPresent()) {
            assertTrue(result.qualification().reasons().stream().anyMatch(reason -> reason.role() == SourceQualificationReason.EvidenceRole.SOURCE_FORM
                && reason.subject().equals(new SourceQualificationReason.Node(owner.nodeId(), owner.sourceFileKey()))));
          }
        }
      }
    }
  }

  @Test
  void givenQualifiedReceiversAndClassLiterals_whenReadingTheirPrefixes_thenOnlyGrammaticalSelectionsOwnNames() {
    // Arrange
    var prefix = "Outer.Middle";
    var profile = AstProfile.JAVA_SOURCE_MODULE_SERVICES;
    for (var expression : List.of("Outer.Middle.this", "Outer.Middle.super.toString()", "Outer.Middle.class")) {
      var text = "class Outer { class Middle { class Inner { Object read(){ return " + expression + "; } } } }";
      var start = text.indexOf(expression);
      // Act
      var fresh = produce(text, profile);
      // Assert
      for (var result : List.of(fresh, decode(fresh))) {
        assertEquals(AstCompletion.COMPLETE, result.completion(), result.qualification()::toString);
        var range = span(result, start, start + prefix.length());
        var original = result.coverage().validationEvidence().writtenInventory().contexts().stream()
            .filter(context -> context.address().partition() == SourceContext.Partition.TREE
                && context.feature().filter(feature -> JavaSourceKind.MEMBER_SELECT.name().equals(feature.identifier())).isPresent()
                && context.origins().equals(List.of(range))).findFirst().orElseThrow();
        var node = result.aggregate().nodes().stream().filter(owner -> owner.syntaxKind() == SyntaxKind.TYPE_USE
            && owner.origin().equals(Optional.of(range))).findFirst().orElseThrow();
        if (expression.endsWith(".class")) {
          assertTrue(original.memberName().isEmpty());
          assertTrue(node.memberName().isEmpty());
          assertTrue(node.children(SyntaxRole.MEMBER_NAME).isEmpty());
        } else {
          assertSame(node, selected(result, start + "Outer.".length(), "Middle", SyntaxKind.TYPE_USE));
          assertEquals(node.memberName(), original.memberName());
          assertTrue(node.type() instanceof SyntaxType.Resolved);
          assertEquals(SyntaxKind.TYPE_USE, node.requiredChild(SyntaxRole.TYPE_QUALIFIER).syntaxKind());
          var partial = MemberSelectorFixture.withoutProjectedName(result, node, false).result().orElseThrow();
          var retained = decode(partial);
          assertEquals(AstCompletion.INCOMPLETE, retained.completion());
          assertEquals(new MemberNameEvidence(Optional.of("Middle"), Optional.empty()),
              retained.aggregate().node(node.nodeId()).orElseThrow().memberName().orElseThrow());
          assertTrue(retained.qualification().reasons().stream().anyMatch(reason -> reason.role() == SourceQualificationReason.EvidenceRole.SOURCE_FORM
              && reason.subject().equals(new SourceQualificationReason.Node(node.nodeId(), node.sourceFileKey()))));
        }
      }
    }
  }

  @Test
  void givenQualifiedSuperConstructor_whenReadingTheEnclosingInstance_thenItsFieldIsEvaluatedOnce() {
    // Arrange
    var text = "class Outer { class Base {} } class Holder { Outer outer; } class T extends Outer.Base { T(Holder h){h.outer.super();} }";
    // Act
    var fresh = produce(text, AstProfile.JAVA_SOURCE_MODULE_SERVICES);
    // Assert
    for (var result : List.of(fresh, decode(fresh))) {
      assertEquals(AstCompletion.COMPLETE, result.completion(), result.qualification()::toString);
      var field = selected(result, text.lastIndexOf("outer"), "outer", SyntaxKind.FIELD_ACCESS);
      assertEquals(ReferenceKind.FIELD, field.requiredReference().referenceKind());
      var call = result.aggregate().nodes().stream().filter(node -> node.value() instanceof SyntaxValue.Invocation invocation
          && invocation.form() == InvocationForm.QUALIFIED_SUPER_CONSTRUCTOR).findFirst().orElseThrow();
      assertSame(field, call.requiredChild(SyntaxRole.RECEIVER));
      assertTrue(call.optionalChild(SyntaxRole.METHOD_NAME).isEmpty());
      var graph = operations(result, "<init>(Holder)");
      var reads = graph.stream().filter(op -> op.kind() == OperationKind.MEMBER_ACCESS).toList();
      assertEquals(1, reads.size());
      var read = reads.getFirst();
      assertEquals("outer", read.detail());
      var check = graph.stream().filter(op -> op.kind() == OperationKind.ENCLOSING_INSTANCE_CHECK).findFirst().orElseThrow();
      var invoke = graph.stream().filter(op -> op.kind() == OperationKind.INVOKE).findFirst().orElseThrow();
      assertTrue(graph.indexOf(read) < graph.indexOf(check) && graph.indexOf(check) < graph.indexOf(invoke));
      assertEquals(read.definedValue().orElseThrow(), check.operands().getFirst().value());
      assertEquals(read.definedValue().orElseThrow(), invoke.operands().getFirst().value());
      assertTrue(check.possibleExceptions().contains("java.lang.NullPointerException"));
    }
  }

  @Test
  void givenBareFieldResources_whenReadingOriginalAndLexicalRanges_thenOnlyTheIdentifierIsNavigable() {
    // Arrange
    var escaped = "f /* separator */ " + "\\u003b";
    for (var resources : List.of("f", "f;", "f;g", escaped + "g", "this.f;this.g")) {
      var text = "class T { final java.io.Closeable f=null,g=null; void read() throws Exception {try(" + resources + "){} } }";
      // Act
      var fresh = produce(text, AstProfile.JAVA_SOURCE_MODULE_SERVICES);
      // Assert
      for (var result : List.of(fresh, decode(fresh))) {
        assertEquals(AstCompletion.COMPLETE, result.completion(), result.qualification()::toString);
        var start = text.indexOf("try(") + 4;
        for (var name : List.of("f", "g")) {
          var index = text.indexOf(name, start);
          if (index < 0) {
            continue;
          }
          if (resources.startsWith("this.")) {
            selected(result, index, name, SyntaxKind.FIELD_ACCESS);
            continue;
          }
          var lexical = span(result, index, index + 1);
          var hits = result.aggregate().rangeTuples().stream().filter(tuple -> tuple.range().equals(lexical)).toList();
          assertEquals(1, hits.size());
          var bare = result.aggregate().node(hits.getFirst().nodeKey()).orElseThrow();
          assertEquals(JavaSourceKind.IDENTIFIER, bare.sourceKind());
          assertEquals(ReferenceKind.FIELD, bare.requiredReference().referenceKind());
          assertEquals(Optional.of(new MemberNameEvidence(Optional.of(name), Optional.of(lexical))), bare.memberName());
          assertTrue(bare.children(SyntaxRole.MEMBER_NAME).isEmpty());
          var end = name.equals("f") && resources.startsWith(escaped) ? index + escaped.length()
              : text.charAt(index + 1) == ';' ? index + 2 : index + 1;
          var association = result.aggregate().writtenSourceAssociation(bare.nodeId()).orElseThrow();
          assertEquals(Optional.of(span(result, index, end)), association.origin());
          assertTrue(result.coverage().validationEvidence().writtenInventory().contexts().stream().anyMatch(context ->
              context.address().partition() == SourceContext.Partition.TREE && context.address().ownerPath().equals(association.ownerPath())
                  && context.origins().equals(association.origin().stream().toList())));
        }
      }
    }
  }

  @Test
  void givenAnnotationAndNestedTypeSelectors_whenDecoding_thenTargetsAndQualifierRolesSurvive() {
    // Arrange
    var source = "import java.lang.annotation.*; @Retention(RetentionPolicy.RUNTIME) @interface A {} "
        + "class DefaultDateTypeAdapter { enum DateType { DATE } } class T { Object read(){ return DefaultDateTypeAdapter.DateType.DATE; }}";
    // Act
    var fresh = produce(source, AstProfile.JAVA_SOURCE_MODULE_SERVICES);
    // Assert
    assertEquals(AstCompletion.COMPLETE, fresh.completion(), fresh.qualification()::toString);
    for (var result : List.of(fresh, decode(fresh))) {
      var annotation = selected(result, source.indexOf("RUNTIME"), "RUNTIME", SyntaxKind.ANNOTATION_NAME_REFERENCE);
      assertEquals(ReferenceKind.ENUM_CONSTANT, annotation.requiredReference().referenceKind());
      assertEquals(SyntaxKind.TYPE_USE, annotation.requiredChild(SyntaxRole.QUALIFIER).syntaxKind());
      var inner = selected(result, source.lastIndexOf("DateType.DATE"), "DateType", SyntaxKind.TYPE_USE);
      assertTrue(inner.type() instanceof SyntaxType.Resolved);
      assertEquals(SyntaxKind.TYPE_USE, inner.requiredChild(SyntaxRole.TYPE_QUALIFIER).syntaxKind());
      var outer = selected(result, source.lastIndexOf("DATE"), "DATE", SyntaxKind.FIELD_ACCESS);
      assertSame(inner, outer.requiredChild(SyntaxRole.QUALIFIER));
    }
    var writtenBody = fresh.aggregate().methodBodyKeys().stream().filter(key -> key.endsWith("#read()")).findFirst().orElseThrow();
    var readRoot = fresh.aggregate().methodSyntax(writtenBody).orElseThrow().root();
    var auxiliary = fresh.aggregate().methodBodyKeys().stream()
        .filter(key -> fresh.aggregate().methodBodyOrigin(key).orElseThrow() == MethodBodyOrigin.COMPILER_ATTRIBUTED_BODY
            && fresh.aggregate().methodSyntax(key).orElseThrow().root().nodeId().equals(readRoot.nodeId())).findFirst().orElseThrow();
    var inner = selected(fresh, source.lastIndexOf("DateType.DATE"), "DateType", SyntaxKind.TYPE_USE);
    var incomplete = MemberSelectorFixture.withoutProjectedName(fresh, inner, true).result().orElseThrow();
    for (var result : List.of(incomplete, decode(incomplete))) {
      assertEquals(AstCompletion.INCOMPLETE, result.completion());
      var outer = selected(result, source.lastIndexOf("DATE"), "DATE", SyntaxKind.FIELD_ACCESS);
      var missing = outer.requiredChild(SyntaxRole.QUALIFIER);
      assertEquals(fresh.aggregate().methodSyntax(auxiliary).orElseThrow().root(), result.aggregate().methodSyntax(auxiliary).orElseThrow().root());
      assertEquals(fresh.aggregate().bodyAttributions(auxiliary), result.aggregate().bodyAttributions(auxiliary));
      assertEquals(inner.nodeId(), missing.nodeId());
      assertEquals(inner.type(), missing.type());
      assertEquals(inner.requiredChild(SyntaxRole.TYPE_QUALIFIER), missing.requiredChild(SyntaxRole.TYPE_QUALIFIER));
      assertTrue(missing.optionalChild(SyntaxRole.MEMBER_NAME).isEmpty());
      assertEquals(new MemberNameEvidence(Optional.of("DateType"), Optional.empty()), missing.memberName().orElseThrow());
      assertTrue(result.qualification().reasons().stream().anyMatch(reason -> reason.role() == SourceQualificationReason.EvidenceRole.SOURCE_FORM
          && reason.subject().equals(new SourceQualificationReason.Node(inner.nodeId(), inner.sourceFileKey()))));
    }
  }

  @Test
  void givenKnownFieldAndArrayNamesWithoutRanges_whenDerivingGraphs_thenLabelsOperandsAndExceptionsSurvive() {
    // Arrange
    var source = "class T { int field; int fieldRead(){return this.field;} int arrayRead(Class<?> rawType){return rawType.getDeclaredConstructors().length;} }";
    var complete = produce(source, AstProfile.JAVA_SOURCE_MODULE_SERVICES);
    assertEquals(AstCompletion.COMPLETE, complete.completion(), complete.qualification()::toString);
    var opened = new AtomicInteger();
    var failure = new RepositoryException("Acquisition failed", new IllegalStateException("Controlled acquisition failure"));
    var publicationFailure = AnalysisCapabilities.astRetention(context -> {
      opened.incrementAndGet();
      throw failure;
    }).retainAst(new AstPublicationRequest(AstOutcome.available(complete), PublicationIntent.SAVE_COMPLETE_AST));
    assertEquals(1, opened.get());
    assertEquals(PublicationStatus.FAILED, publicationFailure.status());
    assertEquals(CommitKnowledge.NOT_STARTED, publicationFailure.knowledge());
    assertSame(failure, publicationFailure.failure().orElseThrow().effectivePrimary());
    for (var field : List.of(true, false)) {
      var name = field ? "field" : "length";
      var owner = selected(complete, field ? source.indexOf("this.field") + 5 : source.indexOf("length"), name,
          field ? SyntaxKind.FIELD_ACCESS : SyntaxKind.ARRAY_LENGTH);
      var acquisitions = new AtomicInteger();
      var retention = AnalysisCapabilities.astRetention(context -> {
        acquisitions.incrementAndGet();
        throw new AssertionError("Incomplete AST acquired a repository");
      });
      // Act
      var partial = MemberSelectorFixture.withoutProjectedName(complete, owner, false);
      var incomplete = partial.result().orElseThrow();
      var publication = retention.retainAst(new AstPublicationRequest(partial, PublicationIntent.SAVE_COMPLETE_AST));
      // Assert
      assertEquals(PublicationStatus.NOT_ELIGIBLE, publication.status());
      assertEquals(CommitKnowledge.NOT_STARTED, publication.knowledge());
      assertEquals(0, acquisitions.get());
      assertEquals(AstCompletion.INCOMPLETE, incomplete.completion());
      for (var result : List.of(complete, decode(complete), incomplete, decode(incomplete))) {
        if (result.completion() == AstCompletion.INCOMPLETE) {
          assertEquals(complete.diagnostics(), result.diagnostics());
          var missing = result.aggregate().node(owner.nodeId()).orElseThrow();
          assertEquals(Optional.empty(), missing.optionalChild(SyntaxRole.MEMBER_NAME));
          assertEquals(new MemberNameEvidence(Optional.of(name), Optional.empty()), missing.memberName().orElseThrow());
          assertTrue(result.qualification().reasons().stream().anyMatch(reason -> reason.role() == SourceQualificationReason.EvidenceRole.SOURCE_FORM
              && reason.subject().equals(new SourceQualificationReason.Node(owner.nodeId(), owner.sourceFileKey()))));
        }
        var operations = operations(result, field ? "fieldRead()" : "arrayRead(java.lang.Class)");
        var reads = operations.stream().filter(op -> op.kind() == (field ? OperationKind.MEMBER_ACCESS : OperationKind.ARRAY_LENGTH)).toList();
        assertEquals(1, reads.size());
        var read = reads.getFirst();
        assertEquals(name, read.detail());
        assertEquals(Optional.of(name), read.definedValue().orElseThrow().displayName());
        assertEquals(1, read.operands().size());
        if (field) {
          assertEquals(Optional.of("this"), read.operands().getFirst().value().displayName());
        } else {
          var calls = operations.stream().filter(op -> op.kind() == OperationKind.INVOKE).toList();
          assertEquals(1, calls.size());
          assertEquals("getDeclaredConstructors", calls.getFirst().detail());
          assertEquals(calls.getFirst().definedValue().orElseThrow(), read.operands().getFirst().value());
          assertTrue(read.possibleExceptions().contains("java.lang.NullPointerException"), read::toString);
        }
      }
    }
  }

  @Test
  void givenStaticAndInstanceReceivers_whenReadingAndAssigningDecodedSelections_thenOnlyExpressionReceiversExecute() {
    // Arrange
    var source = "class Holder { static int shared; int field; } class T { Holder get(){return null;} int rhs(){return 7;} "
        + "int typeRead(){return Holder.shared;} int expressionRead(){return get().shared;} "
        + "void typeWrite(){Holder.shared=rhs();} void expressionWrite(){get().shared=rhs();} void instanceWrite(){get().field=rhs();} }";
    // Act
    var fresh = produce(source, AstProfile.JAVA_SOURCE_MODULE_SERVICES);
    // Assert
    assertEquals(AstCompletion.COMPLETE, fresh.completion(), fresh.qualification()::toString);
    for (var result : List.of(fresh, decode(fresh))) {
      for (var method : List.of("typeRead", "expressionRead", "typeWrite", "expressionWrite", "instanceWrite")) {
        var graph = operations(result, method + "()");
        var writes = method.endsWith("Write");
        var evaluates = !method.startsWith("type");
        var instance = method.equals("instanceWrite");
        var calls = graph.stream().filter(op -> op.kind() == OperationKind.INVOKE).toList();
        var expectedCalls = evaluates ? writes ? List.of("get", "rhs") : List.of("get") : writes ? List.of("rhs") : List.of();
        assertEquals(expectedCalls, calls.stream().map(OperationNode::detail).toList());
        var access = graph.stream().filter(op -> op.kind() == (writes ? OperationKind.WRITE : OperationKind.MEMBER_ACCESS)).findFirst().orElseThrow();
        if (writes) {
          var operands = access.operands().stream().map(operand -> operand.value()).toList();
          assertEquals((instance ? calls : List.of(calls.getLast())).stream().map(op -> op.definedValue().orElseThrow()).toList(), operands);
        } else {
          assertEquals(List.of(), access.operands());
          assertEquals("shared", access.detail());
          assertEquals(Optional.of("shared"), access.definedValue().orElseThrow().displayName());
        }
        assertEquals(instance ? 0 : 1, graph.stream().filter(op -> op.kind() == OperationKind.CLASS_INITIALIZATION).count());
      }
    }
  }

  @Test
  void givenAnEscapedSelector_whenTheOwnerIsNested_thenOnlyProfilesRetainingTheBodyExposeItsWrittenToken() {
    // Arrange
    var raw = "na" + "\\u006d" + "e";
    var source = "class T { int name; int healthy(){return this.name;} void outer(){ class Local { int read(){return T.this." + raw + ";} } } }";
    for (var profile : PROFILES) {
      // Act
      var fresh = produce(source, profile);
      // Assert
      for (var result : List.of(fresh, decode(fresh))) {
        selected(result, source.indexOf("this.name") + 5, "name", SyntaxKind.FIELD_ACCESS);
        var start = source.indexOf(raw);
        var names = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.MEMBER_NAME
            && node.origin().equals(Optional.of(span(result, start, start + raw.length())))).toList();
        if (profile.supportsNestedDeclarations()) {
          assertEquals(1, names.size());
          assertEquals("name", names.getFirst().value(SyntaxValue.MemberName.class).spelling());
          assertEquals(raw, result.snapshot().sourceFiles().getFirst().content().substring(start, start + raw.length()));
        } else {
          assertTrue(names.isEmpty());
        }
      }
    }
  }

  private AstResult produce(String source, AstProfile profile) {
    var file = SourceFile.fromContent(capturedPath(Path.of("T.java")), source);
    var input = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
    try (var graph = AquilaGraph.open(ObservabilityConfiguration.disabled())) {
      var outcome = graph.produceAst(new AstProductionRequest(input, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), profile));
      assertTrue(outcome.result().isPresent(), outcome.diagnostics()::toString);
      return outcome.result().orElseThrow();
    }
  }

  private static AstResult decode(AstResult result) {
    return AstCodec.decode(AstCodec.encode(result), result.identity());
  }

  private static SourceSpan span(AstResult result, int start, int end) {
    return new SourceSpan(result.snapshot().sourceFiles().getFirst().sourceFileKey(), start, end);
  }

  private static SyntaxNode selected(AstResult result, int start, String spelling, SyntaxKind kind) {
    var aggregate = result.aggregate();
    var token = span(result, start, start + spelling.length());
    var edges = aggregate.rangeTuples().stream().filter(tuple -> tuple.range().equals(token))
        .flatMap(tuple -> aggregate.structuralEdges().stream().filter(edge -> edge.role() == SyntaxRole.MEMBER_NAME
            && edge.childKey().equals(tuple.nodeKey()))).toList();
    assertEquals(1, edges.size(), token::toString);
    var edge = edges.getFirst();
    assertEquals(0, edge.position());
    var owner = aggregate.node(edge.parentKey()).orElseThrow();
    var leaf = aggregate.node(edge.childKey()).orElseThrow();
    assertEquals(kind, owner.syntaxKind());
    assertSame(leaf, owner.requiredChild(SyntaxRole.MEMBER_NAME));
    assertEquals(SyntaxType.NotApplicable.INSTANCE, leaf.type());
    assertFalse(leaf.semanticReference().isPresent());
    assertEquals(new MemberNameEvidence(Optional.of(spelling), Optional.of(token)), owner.memberName().orElseThrow());
    return owner;
  }

  private static List<OperationNode> operations(AstResult result, String method) {
    var key = new JavaTypeDeclarationIdentity(Optional.empty(), "T").declarationKey() + "#" + method;
    var outcome = CfgDerivers.standard().derive(result, new CfgRequest(result.identity(), List.of(key), CfgProfile.JAVA_BOUNDED));
    var derived = outcome.methods().getFirst();
    assertEquals(MethodCfgState.AVAILABLE, derived.state(), outcome.diagnostics()::toString);
    return derived.graph().orElseThrow().operationNodes();
  }
}

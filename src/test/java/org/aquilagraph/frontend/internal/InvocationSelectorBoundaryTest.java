package org.aquilagraph.frontend.internal;

import static org.aquilagraph.testsupport.TestLocations.capturedAbsolute;
import static org.aquilagraph.testsupport.TestLocations.capturedPath;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TreeVisitor;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;
import javax.lang.model.element.ExecutableElement;
import javax.tools.ToolProvider;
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
import org.aquilagraph.source.api.ExecutionScope;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.MethodBodyOrigin;
import org.aquilagraph.source.api.InvocationForm;
import org.aquilagraph.source.api.InvocationMode;
import org.aquilagraph.source.api.InvocationName;
import org.aquilagraph.source.api.JavaTypeDeclarationIdentity;
import org.aquilagraph.source.api.ReferenceKind;
import org.aquilagraph.source.api.ResolutionStatus;
import org.aquilagraph.source.api.SourceQualificationReason.EvidenceRole;
import org.aquilagraph.source.api.SourceQualificationReason.Node;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxStructuralPath;
import org.aquilagraph.source.api.SyntaxValue;
import org.aquilagraph.source.retention.AstCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

class InvocationSelectorBoundaryTest {
  private static final CompilerConfiguration CONFIGURATION = CompilerConfiguration.forRelease(JavaRelease.JAVA_25);
  private static final AstProfile PROFILE = AstProfile.JAVA_SOURCE_MODULE_SERVICES;

  @TempDir Path directory;

  @Test
  void givenUnresolvedOrMalformedCall_whenCompilerAndProducerRun_thenExactFailureAndFollowingHealthyResultSurvive()
      throws IOException {
    for (var expected : erroneousCalls().toList()) {
      // Arrange
      var input = snapshot("class Sample { void known() {} void run() { " + expected.expression() + "; } }");
      var frontend = JavaFrontends.standard();

      // Act
      var observations = selectors(input, "run");
      var outcome = frontend.produce(new AstProductionRequest(input, CONFIGURATION, PROFILE));
      var original = outcome.result().orElseThrow();
      var decoded = AstCodec.decode(AstCodec.encode(original), original.identity());
      var healthy = frontend.produce(new AstProductionRequest(snapshot("class Sample { void known() {} void run() { known(); } }"),
          CONFIGURATION, PROFILE));

      // Assert
      assertEquals(expected.selectors(), observations.stream().map(SelectorObservation::selector).toList());
      assertEquals(AstCompletion.INCOMPLETE, outcome.completion(), outcome.diagnostics().toString());
      assertEquals(expected.diagnostics(), outcome.diagnostics().stream().map(diagnostic -> diagnostic.code()).toList());
      assertTrue(outcome.diagnostics().stream().filter(diagnostic -> diagnostic.code().startsWith("compiler.err."))
          .allMatch(diagnostic -> diagnostic.isError() && !diagnostic.origins().isEmpty()));
      for (var result : List.of(original, decoded)) {
        assertMethodCalls(result, observations);
      }
      assertEquals(AstCompletion.COMPLETE, healthy.completion(), healthy.diagnostics().toString());
      assertEquals(List.of(), healthy.diagnostics());
      var healthyCalls = healthy.result().orElseThrow().aggregate().nodes().stream()
          .filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION && node.invocationName().knownSpelling().equals(Optional.of("known")))
          .toList();
      assertEquals(1, healthyCalls.size());
      assertEquals(InvocationForm.INSTANCE_IMPLICIT, healthyCalls.getFirst().value(SyntaxValue.Invocation.class).form());
      assertTrue(healthyCalls.getFirst().requiredReference().symbolKey().isPresent());
    }
  }

  private static void assertMethodCalls(AstResult result, List<SelectorObservation> observations) {
    var method = new JavaTypeDeclarationIdentity(Optional.empty(), "Sample").declarationKey() + "#run()";
    var scope = result.aggregate().methodSyntax(method).orElseThrow().root().descendantsAndSelf();
    var calls = result.aggregate().nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION
        && node.invocationName() != InvocationName.Inapplicable.INSTANCE).toList();
    assertEquals(observations.size(), calls.size());
    for (var observed : observations) {
      var matches = calls.stream().filter(node -> node.origin().equals(observed.origin())).toList();
      assertEquals(1, matches.size());
      var call = matches.getFirst();
      assertTrue(scope.contains(call));
      var value = call.value(SyntaxValue.Invocation.class);
      var unknown = observed.selector().name().equals("<error>");
      if (unknown) {
        assertEquals(InvocationName.Unknown.INSTANCE, call.invocationName());
        assertTrue(call.children(SyntaxRole.METHOD_NAME).isEmpty());
      } else {
        assertEquals(Optional.of(observed.selector().name()), call.invocationName().knownSpelling());
      }
      assertEquals(observed.selector().form(), value.form());
      assertEquals(observed.selector().selected(), value.semantics().isPresent());
      assertEquals(ReferenceKind.METHOD, call.requiredReference().referenceKind());
      assertEquals(observed.selector().selected(), call.requiredReference().symbolKey().isPresent());
      if (observed.selector().form() == InvocationForm.INSTANCE_THIS) {
        var roles = unknown ? List.of(SyntaxRole.QUALIFIER) : List.of(SyntaxRole.QUALIFIER, SyntaxRole.METHOD_NAME);
        assertEquals(roles, call.children().stream().map(child -> child.role()).toList());
        var qualifier = call.children().getFirst();
        var start = observed.origin().orElseThrow().startOffset();
        assertEquals(0, qualifier.position());
        assertEquals(new SourceSpan(call.sourceFileKey(), start, start + "this".length()), qualifier.node().origin().orElseThrow());
      }
    }
  }

  @TestFactory
  Stream<DynamicTest> givenIncompatibleConstructorArgument_whenProducedAndDecoded_thenDelegationRetainsItsFormOperandsAndUnresolvedConstructor() {
    return unresolvedDelegations().map(delegation -> DynamicTest.dynamicTest(delegation.call(), () -> {
      // Arrange
      var input = snapshot(delegation.source());
      var file = input.sourceFiles().getFirst();
      var start = file.content().indexOf(delegation.call());
      var callSpan = new SourceSpan(file.sourceFileKey(), start, start + delegation.call().length());
      var argumentStart = file.content().indexOf("(x)", start) + 1;
      var argument = new SourceSpan(file.sourceFileKey(), argumentStart, argumentStart + 1);
      var method = new JavaTypeDeclarationIdentity(Optional.empty(), "Sample").declarationKey() + "#" + delegation.constructor();

      // Act
      var compilerCalls = selectors(input, "<init>");
      var outcome = JavaFrontends.standard().produce(new AstProductionRequest(input, CONFIGURATION, PROFILE));
      var original = outcome.result().orElseThrow();
      var decoded = AstCodec.decode(AstCodec.encode(original), original.identity());

      // Assert
      assertEquals(List.of(false), compilerCalls.stream().filter(call -> call.origin().equals(Optional.of(callSpan)))
          .map(call -> call.selector().selected()).toList());
      for (var result : List.of(original, decoded)) {
        assertEquals(AstCompletion.INCOMPLETE, result.completion(), result.diagnostics().toString());
        assertEquals(List.of("compiler.err.prob.found.req", "frontend.unresolved-reference"),
            result.diagnostics().stream().map(diagnostic -> diagnostic.code()).toList());
        assertEquals(List.of(argument), result.diagnostics().getFirst().origins());
        assertEquals(List.of(callSpan), result.diagnostics().getLast().origins());
        var calls = result.aggregate().methodSyntax(method).orElseThrow().root().descendantsAndSelf().stream()
            .filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION).toList();
        assertEquals(1, calls.size());
        var call = calls.getFirst();
        assertEquals(Optional.of(callSpan), call.origin());
        var value = call.value(SyntaxValue.Invocation.class);
        assertEquals(InvocationName.Inapplicable.INSTANCE, call.invocationName());
        assertFalse(result.qualification().reasons().stream().anyMatch(reason -> reason.role() == EvidenceRole.SOURCE_FORM
            && reason.subject().equals(new Node(call.nodeId(), call.sourceFileKey()))));
        assertEquals(delegation.form(), value.form());
        assertTrue(value.semantics().isEmpty());
        assertEquals(ReferenceKind.CONSTRUCTOR, call.requiredReference().referenceKind());
        assertEquals(ResolutionStatus.UNRESOLVED, call.requiredReference().status());
        assertTrue(call.requiredReference().symbolKey().isEmpty());
        var qualified = delegation.form() == InvocationForm.QUALIFIED_SUPER_CONSTRUCTOR;
        assertEquals(qualified ? List.of(SyntaxRole.RECEIVER, SyntaxRole.ARGUMENT) : List.of(SyntaxRole.ARGUMENT),
            call.children().stream().map(child -> child.role()).toList());
        assertEquals(0, call.children().getLast().position());
        assertEquals(Optional.of(argument), call.children().getLast().node().origin());
        if (qualified) {
          var receiver = call.children().getFirst();
          assertEquals(0, receiver.position());
          assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), start, start + "outer".length())), receiver.node().origin());
        }
      }
    }));
  }

  private static Stream<Delegation> unresolvedDelegations() {
    return Stream.of(
        new Delegation("class Outer { class Parent { Parent(int x) {} } } "
            + "class Sample extends Outer.Parent { Sample(Outer outer, String x) { outer.super(x); } }",
            "outer.super(x)", "<init>(Outer,java.lang.String)", InvocationForm.QUALIFIED_SUPER_CONSTRUCTOR),
        new Delegation("class Base { Base(int x) {} } class Sample extends Base { Sample(String x) { super(x); } }",
            "super(x)", "<init>(java.lang.String)", InvocationForm.SUPER_CONSTRUCTOR),
        new Delegation("class Sample { Sample(int x) {} Sample(String x, int unused) { this(x); } }",
            "this(x)", "<init>(java.lang.String,int)", InvocationForm.THIS_CONSTRUCTOR));
  }

  @Test
  void givenImplicitSuperAndWrittenCreation_whenProducedAndDecoded_thenOnlyTheWrittenConstructorUseHasASourceOccurrence()
      throws IOException {
    // Arrange
    var input = snapshot("class Sample { Sample(int x) {} static Sample make() { return new Sample(17); } }");
    var file = input.sourceFiles().getFirst();
    var start = file.content().indexOf("new Sample(17)");
    var typeStart = start + "new ".length();
    var argumentStart = start + "new Sample(".length();
    var owner = new JavaTypeDeclarationIdentity(Optional.empty(), "Sample").declarationKey();

    // Act
    var attributed = selectors(input, "<init>");
    var original = JavaFrontends.standard().produce(new AstProductionRequest(input, CONFIGURATION, PROFILE)).result().orElseThrow();
    var decoded = AstCodec.decode(AstCodec.encode(original), original.identity());

    // Assert
    assertEquals(List.of(new SelectorObservation(
        new Selector(Tree.Kind.IDENTIFIER, "super", true, InvocationForm.SUPER_CONSTRUCTOR), Optional.empty())), attributed);
    for (var result : List.of(original, decoded)) {
      assertEquals(AstCompletion.COMPLETE, result.completion(), result.diagnostics().toString());
      var constructor = result.aggregate().methodSyntax(owner + "#<init>(int)").orElseThrow();
      assertTrue(constructor.root().descendantsAndSelf().stream().noneMatch(node -> node.syntaxKind() == SyntaxKind.INVOCATION));
      var method = result.aggregate().methodSyntax(owner + "#make()").orElseThrow();
      var creations = method.root().descendantsAndSelf().stream().filter(node -> node.syntaxKind() == SyntaxKind.OBJECT_CREATION).toList();
      assertEquals(1, creations.size());
      var creation = creations.getFirst();
      assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), start, start + "new Sample(17)".length())), creation.origin());
      var value = creation.value(SyntaxValue.Invocation.class);
      assertEquals(InvocationName.Inapplicable.INSTANCE, creation.invocationName());
      assertEquals(InvocationForm.OBJECT_CREATION, value.form());
      assertEquals(InvocationMode.CONSTRUCTOR, value.semantics().orElseThrow().mode());
      assertEquals(ReferenceKind.CONSTRUCTOR, creation.requiredReference().referenceKind());
      assertEquals(Optional.of(owner + "#<init>(int)"), creation.requiredReference().symbolKey());
      assertEquals(List.of(SyntaxRole.ARGUMENT, SyntaxRole.TYPE_OPERAND), creation.children().stream().map(child -> child.role()).toList());
      assertEquals(List.of(0, 0), creation.children().stream().map(child -> child.position()).toList());
      assertEquals(List.of(new SourceSpan(file.sourceFileKey(), argumentStart, argumentStart + "17".length()),
              new SourceSpan(file.sourceFileKey(), typeStart, typeStart + "Sample".length())),
          creation.children().stream().map(child -> child.node().origin().orElseThrow()).toList());
    }
  }

  @Test
  void givenRecoveredSelectorInFieldLambda_whenBoundedSourceIsProducedAndDecoded_thenDiagnosticsAndHealthyMethodSurvive() {
    // Arrange
    var input = snapshot("class Sample { Runnable value = () -> { x.@A f(); }; void ok() {} }");
    var file = input.sourceFiles().getFirst();
    var bodyStart = file.content().indexOf("{}");
    var body = new SourceSpan(file.sourceFileKey(), bodyStart, bodyStart + 2);
    var diagnostics = List.of("compiler.err.cant.resolve.location", "compiler.err.doesnt.exist", "frontend.unsupported-field-initializer",
        "frontend.unrepresented-source-type-use", "frontend.unrepresented-source-annotation");

    // Act
    var outcome = JavaFrontends.standard().produce(new AstProductionRequest(input, CONFIGURATION, AstProfile.JAVA_SOURCE_BOUNDED));
    var original = outcome.result().orElseThrow();
    var decoded = AstCodec.decode(AstCodec.encode(original), original.identity());

    // Assert
    assertEquals(AstCompletion.INCOMPLETE, outcome.completion());
    for (var result : List.of(original, decoded)) {
      assertEquals(AstCompletion.INCOMPLETE, result.completion());
      assertEquals(diagnostics, result.diagnostics().stream().map(diagnostic -> diagnostic.code()).toList());
      var root = result.aggregate().methodSyntax("type:Sample#ok()").orElseThrow().root();
      assertEquals(SyntaxKind.BLOCK, root.syntaxKind());
      assertEquals(Optional.of(body), root.origin());
      assertTrue(root.children().isEmpty());
    }
  }

  @Test
  void givenRecoveredSelectorInFieldLambda_whenInitializationIsProducedAndDecoded_thenTheFieldOwnsTheGapAndTheMethodRemainsWritten() {
    // Arrange
    var input = snapshot("class Sample { Runnable value = () -> { x.@A f(); }; void ok() {} }");
    var file = input.sourceFiles().getFirst();
    var start = file.content().indexOf("x.@A f()");
    var origin = new SourceSpan(file.sourceFileKey(), start, start + "x.@A f()".length());

    // Act
    var original = JavaFrontends.standard().produce(new AstProductionRequest(input, CONFIGURATION, AstProfile.JAVA_SOURCE_INITIALIZATION))
        .result().orElseThrow();
    var decoded = AstCodec.decode(AstCodec.encode(original), original.identity());

    // Assert
    assertEquals(original.diagnostics(), decoded.diagnostics());
    for (var result : List.of(original, decoded)) {
      assertEquals(AstCompletion.INCOMPLETE, result.completion());
      var field = result.aggregate().executionSyntax("type:Sample#field:value").orElseThrow();
      assertEquals(new ExecutionScope.Field("type:Sample#field:value", "type:Sample"), field.scope());
      var lambda = field.root().requiredChild(SyntaxRole.INITIALIZER);
      assertEquals(SyntaxKind.LAMBDA_EXPRESSION, lambda.syntaxKind());
      var gap = lambda.requiredChild(SyntaxRole.BODY).requiredChild(SyntaxRole.STATEMENT).requiredChild(SyntaxRole.EXPRESSION);
      assertEquals(Optional.of(origin), gap.origin());
      assertEquals(JavaSourceKind.METHOD_INVOCATION, gap.sourceKind());
      assertEquals(SyntaxKind.UNSUPPORTED, gap.syntaxKind());
      assertEquals(new SyntaxValue.Unsupported("METHOD_INVOCATION"), gap.value());
      assertTrue(gap.semanticReference().isEmpty());
      assertTrue(gap.children().isEmpty());
      assertTrue(field.invocationEvidence(gap.nodeId()).isEmpty());
      var diagnostics = result.diagnostics().stream().filter(value -> value.code().equals("frontend.unsupported-syntax")).toList();
      assertEquals(1, diagnostics.size());
      assertEquals(List.of(origin), diagnostics.getFirst().origins());
      assertTrue(diagnostics.getFirst().message().contains("ANNOTATED_TYPE"));
      assertEquals(Optional.of(MethodBodyOrigin.SOURCE_AST), result.aggregate().methodBodyOrigin("type:Sample#ok()"));
      assertTrue(result.aggregate().methodSyntax("type:Sample#ok()").orElseThrow().root().children().isEmpty());
    }
  }

  @Test
  void givenRecoveredSelectorWithTwoArguments_whenProducedAndDecoded_thenBothWrittenArgumentPositionsAndTheStaticSiblingSurvive() {
    // Arrange
    var input = snapshot("class Sample { static <T> void accept() {} void run() { x.@A f(7, 11); Sample.<String>accept(); } }");
    var file = input.sourceFiles().getFirst();
    var owner = new JavaTypeDeclarationIdentity(Optional.empty(), "Sample").declarationKey();
    var callStart = file.content().indexOf("x.@A f(");
    var first = file.content().indexOf('7', callStart);
    var second = file.content().indexOf("11", first);
    var arguments = List.of(new SourceSpan(file.sourceFileKey(), first, first + 1), new SourceSpan(file.sourceFileKey(), second, second + 2));

    // Act
    var original = JavaFrontends.standard().produce(new AstProductionRequest(input, CONFIGURATION, PROFILE)).result().orElseThrow();
    var decoded = AstCodec.decode(AstCodec.encode(original), original.identity());

    // Assert
    for (var result : List.of(original, decoded)) {
      assertEquals(AstCompletion.INCOMPLETE, result.completion());
      var method = result.aggregate().methodSyntax(owner + "#run()").orElseThrow();
      var statements = method.root().children(SyntaxRole.STATEMENT);
      assertEquals(2, statements.size());
      var gap = statements.getFirst().requiredChild(SyntaxRole.EXPRESSION);
      assertEquals(new SyntaxValue.Unsupported("METHOD_INVOCATION"), gap.value());
      assertTrue(method.invocationEvidence(gap.nodeId()).isEmpty());
      assertEquals(List.of(SyntaxRole.ARGUMENT, SyntaxRole.ARGUMENT), gap.children().stream().map(child -> child.role()).toList());
      assertEquals(List.of(0, 1), gap.children().stream().map(child -> child.position()).toList());
      var operands = gap.children(SyntaxRole.ARGUMENT);
      assertEquals(arguments, operands.stream().map(node -> node.origin().orElseThrow()).toList());
      assertEquals(List.of("7", "11"), operands.stream().map(node -> node.value(SyntaxValue.Literal.class).text()).toList());
      var sibling = statements.getLast().requiredChild(SyntaxRole.EXPRESSION);
      assertEquals(InvocationForm.STATIC_TYPE, sibling.value(SyntaxValue.Invocation.class).form());
      assertEquals(Optional.of(owner + "#accept()"), sibling.requiredReference().symbolKey());
      var qualifier = sibling.requiredChild(SyntaxRole.QUALIFIER).origin().orElseThrow();
      var typeArgument = sibling.requiredChild(SyntaxRole.TYPE_ARGUMENT).origin().orElseThrow();
      assertEquals("Sample", file.content().substring((int) qualifier.startOffset(), (int) qualifier.endOffsetExclusive()));
      assertEquals("String", file.content().substring((int) typeArgument.startOffset(), (int) typeArgument.endOffsetExclusive()));
    }
  }

  @Test
  void givenTwoIdenticalMalformedSelectors_whenMappingUsesDifferentCompilerOccurrences_thenOnlyOriginalOwnershipQualifies() throws IOException {
    // Arrange
    var input = snapshot("class Sample { void run() { x.@A f(); x.@A f(); } }");
    withCompilation(input, compilation -> {
      var paths = new ArrayList<TreePath>();
      new TreePathScanner<Void, Void>() {
        @Override public Void visitMethodInvocation(MethodInvocationTree invocation, Void unused) {
          if (invocation.getMethodSelect().getKind() == Tree.Kind.ANNOTATED_TYPE) {
            paths.add(getCurrentPath());
          }
          return super.visitMethodInvocation(invocation, unused);
        }
      }.scan(compilation.units().getFirst(), null);
      var path = paths.getFirst();
      var call = (MethodInvocationTree) path.getLeaf();
      var second = (MethodInvocationTree) paths.getLast().getLeaf();
      var captured = compilation.treeInventory().invocationSelector(path).orElseThrow();
      var wrongOwner = new TreePath(paths.getLast().getParentPath(), call);
      var impostor = new SuppliedInvocation(call.getMethodSelect());
      var mapping = mapping(compilation);
      var root = SyntaxStructuralPath.sourceFileRoot();

      // Act
      var actual = mapping.describe(call, path, root);
      var wrongPath = assertThrows(IllegalArgumentException.class, () -> mapping.describe(call, wrongOwner, root));
      var wrongCall = assertThrows(IllegalArgumentException.class, () -> mapping.describe(impostor, path, root));

      // Assert
      assertEquals(2, paths.size());
      assertSame(call, captured.selectorPath().getParentPath().getLeaf());
      assertTrue(captured.matchesSelector(call.getMethodSelect()));
      assertEquals(call.getMethodSelect().toString(), second.getMethodSelect().toString());
      assertFalse(captured.matchesSelector(second.getMethodSelect()));
      assertEquals(new SyntaxValue.Unsupported("METHOD_INVOCATION"), actual.value());
      assertEquals("Method invocation requires an identifier or member selector: ANNOTATED_TYPE", wrongPath.getMessage());
      assertEquals("Method invocation requires its exact compiler tree path", wrongCall.getMessage());
      return null;
    });
  }

  @Test
  void givenTwoIdenticallySpelledStaticCalls_whenSelectorAndOperandSlotsAreCorroborated_thenOnlyOriginalOrderedOccurrencesQualify()
      throws IOException {
    // Arrange
    var input = snapshot("class Sample { static <T,U> void use(int a, int b, int c) {} void run() { "
        + "Sample.<String,Integer>use(1, 2, 3); Sample.<String,Integer>use(1, 2, 3); } }");
    withCompilation(input, compilation -> {
      var paths = new ArrayList<TreePath>();
      new TreePathScanner<Void, Void>() {
        @Override public Void visitMethod(MethodTree method, Void unused) {
          return method.getName().contentEquals("run") ? super.visitMethod(method, unused) : null;
        }
        @Override public Void visitMethodInvocation(MethodInvocationTree invocation, Void unused) {
          paths.add(getCurrentPath());
          return super.visitMethodInvocation(invocation, unused);
        }
      }.scan(compilation.units().getFirst(), null);
      var first = (MethodInvocationTree) paths.getFirst().getLeaf();
      var second = (MethodInvocationTree) paths.getLast().getLeaf();
      var arguments = first.getArguments();
      var typeArguments = first.getTypeArguments();
      var firstArgument = arguments.getFirst();
      var middleReplaced = List.of(firstArgument, second.getArguments().get(1), arguments.getLast());
      var swappedTail = List.of(firstArgument, arguments.getLast(), arguments.get(1));
      var replaced = new SuppliedInvocation(first.getMethodSelect(), () -> middleReplaced, second::getTypeArguments);
      var permuted = new SuppliedInvocation(first.getMethodSelect(), () -> swappedTail, typeArguments::reversed);
      var truncated = new SuppliedInvocation(first.getMethodSelect(), () -> List.of(firstArgument), () -> List.of(typeArguments.getFirst()));
      var original = compilation.treeInventory().invocationSelector(paths.getFirst()).orElseThrow();

      // Act
      var ownSelector = original.representsSelector(first.getMethodSelect());
      var otherSelector = original.representsSelector(second.getMethodSelect());
      var operandPrefixes = List.of(first, replaced, permuted, truncated, second).stream()
          .map(original::corroboratedArguments).toList();
      var typeMatches = List.of(first, replaced, permuted, truncated, second).stream().map(original::matchesTypeArguments).toList();

      // Assert
      assertEquals(2, paths.size());
      assertEquals(first.getMethodSelect().toString(), second.getMethodSelect().toString());
      assertEquals(ParsedInvocationSelector.Form.NAMED, original.form());
      assertTrue(ownSelector);
      assertFalse(otherSelector);
      assertEquals(List.of(arguments, List.of(firstArgument), List.of(firstArgument), List.of(firstArgument), List.of()), operandPrefixes);
      assertEquals(List.of(true, false, false, false, false), typeMatches);
      return null;
    });
  }

  @Test
  void givenWrittenAndCompilerInsertedCalls_whenMappedUnderForeignAncestry_thenOnlyTheirActualOccurrencesResolve() throws IOException {
    // Arrange
    var input = snapshot("class Sample { Sample() {} void ok() {} void run() { ok(); } }");
    withCompilation(input, compilation -> {
      var paths = new ArrayList<TreePath>();
      new TreePathScanner<Void, Void>() {
        @Override public Void visitMethodInvocation(MethodInvocationTree invocation, Void unused) {
          paths.add(getCurrentPath());
          return super.visitMethodInvocation(invocation, unused);
        }
      }.scan(compilation.units().getFirst(), null);
      var generatedPath = paths.getFirst();
      var writtenPath = paths.getLast();
      var generated = (MethodInvocationTree) generatedPath.getLeaf();
      var written = (MethodInvocationTree) writtenPath.getLeaf();
      var generatedStatement = generatedPath.getParentPath();
      var writtenStatement = writtenPath.getParentPath();
      var foreignWritten = new TreePath(new TreePath(generatedStatement.getParentPath(), writtenStatement.getLeaf()), written);
      var foreignGenerated = new TreePath(new TreePath(writtenStatement.getParentPath(), generatedStatement.getLeaf()), generated);
      var invented = new SuppliedInvocation(written.getMethodSelect());
      var inventedPath = new TreePath(new TreePath(writtenStatement.getParentPath(), new SuppliedStatement(invented)), invented);
      var profile = mapping(compilation);
      var location = SyntaxStructuralPath.sourceFileRoot();

      // Act
      var observedWritten = profile.describe(written, writtenPath, location);
      var observedGenerated = profile.describe(generated, generatedPath, location);
      var wrongWritten = assertThrows(IllegalArgumentException.class, () -> profile.describe(written, foreignWritten, location));
      var wrongGenerated = assertThrows(IllegalArgumentException.class, () -> profile.describe(generated, foreignGenerated, location));
      var wrongInvented = assertThrows(IllegalArgumentException.class, () -> profile.describe(invented, inventedPath, location));

      // Assert
      assertEquals(2, paths.size());
      assertTrue(compilation.treeInventory().invocationSelector(writtenPath).isPresent());
      assertTrue(compilation.treeInventory().invocationSelector(generatedPath).isEmpty());
      assertEquals(Optional.of("ok"), ((SyntaxValue.Invocation) observedWritten.value()).unlocatedName());
      assertEquals(InvocationForm.INSTANCE_IMPLICIT, ((SyntaxValue.Invocation) observedWritten.value()).form());
      assertEquals(InvocationForm.SUPER_CONSTRUCTOR, ((SyntaxValue.Invocation) observedGenerated.value()).form());
      for (var failure : List.of(wrongWritten, wrongGenerated, wrongInvented)) {
        assertTrue(failure.getMessage().contains("Method invocation requires its actual compiler occurrence"), failure::getMessage);
      }
      return null;
    });
  }

  @Test
  void givenSuppliedLiteralSelector_whenMappingIsRequested_thenInvalidShapeRejectsBeforeCompilerLookup() throws IOException {
    // Arrange
    var input = snapshot("class Sample { int value() { return 1; } }");
    withCompilation(input, compilation -> {
      var literals = new ArrayList<TreePath>();
      new TreePathScanner<Void, Void>() {
        @Override
        public Void visitLiteral(LiteralTree literal, Void unused) {
          literals.add(getCurrentPath());
          return super.visitLiteral(literal, unused);
        }
      }.scan(compilation.units().getFirst(), null);
      var literal = literals.getFirst();
      var supplied = new SuppliedInvocation((ExpressionTree) literal.getLeaf());
      var path = new TreePath(literal.getParentPath(), supplied);
      var mapping = mapping(compilation);

      // Act
      var failure = assertThrows(IllegalArgumentException.class,
          () -> mapping.describe(supplied, path, SyntaxStructuralPath.sourceFileRoot()));

      // Assert
      assertEquals("Method invocation requires an identifier or member selector: INT_LITERAL", failure.getMessage());
      return null;
    });
  }

  private InputSnapshot snapshot(String content) {
    return InputSnapshot.fromSources(capturedAbsolute(directory), List.of(SourceFile.fromContent(capturedPath(Path.of("Sample.java")), content)));
  }

  private static List<SelectorObservation> selectors(InputSnapshot input, String methodName) throws IOException {
    return withCompilation(input, compilation -> {
      var observations = new ArrayList<SelectorObservation>();
      var mapping = mapping(compilation);
      new TreePathScanner<Void, Void>() {
        @Override
        public Void visitMethod(MethodTree method, Void unused) {
          return method.getName().contentEquals(methodName) ? super.visitMethod(method, unused) : null;
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree invocation, Void unused) {
          var description = mapping.describe(invocation, getCurrentPath(), SyntaxStructuralPath.sourceFileRoot());
          var value = (SyntaxValue.Invocation) description.value();
          var selector = invocation.getMethodSelect();
          var label = selector instanceof IdentifierTree identifier ? identifier.getName().toString()
              : ((MemberSelectTree) selector).getIdentifier().toString();
          observations.add(new SelectorObservation(new Selector(selector.getKind(), label,
              compilation.semantics().element(getCurrentPath()) instanceof ExecutableElement, value.form()),
              compilation.sourceEvidence().origin(getCurrentPath().getCompilationUnit(), input.sourceFiles().getFirst(), invocation)));
          return super.visitMethodInvocation(invocation, unused);
        }
      }.scan(compilation.units().getFirst(), null);
      return List.copyOf(observations);
    });
  }

  private static JavaExecutableSyntaxProfile mapping(JavaCompilation compilation) {
    return new JavaExecutableSyntaxProfile(compilation.semantics(), compilation.treeInventory(),
        JavaExecutableProjectionContext.remainingAttributedBody(JavaTranslationPolicy.forProfile(PROFILE)));
  }

  private static <T> T withCompilation(InputSnapshot input, Function<JavaCompilation, T> action) throws IOException {
    var policy = JavaTranslationPolicy.forProfile(PROFILE);
    var sources = new SnapshotSourceCatalog(input);
    try (var session = CompilerSessionAcquisition.open(ToolProvider.getSystemJavaCompiler(), JavaCompilerInvocation.from(CONFIGURATION), sources)) {
      return action.apply(session.analyze(session.parse(), policy));
    }
  }

  private static Stream<ErroneousCall> erroneousCalls() {
    return Stream.of(
        new ErroneousCall("missing()", List.of(new Selector(Tree.Kind.IDENTIFIER, "missing", false, InvocationForm.INSTANCE_IMPLICIT)),
            List.of("compiler.err.cant.resolve.location.args", "frontend.error-type", "frontend.unresolved-reference")),
        new ErroneousCall("this.missing()", List.of(new Selector(Tree.Kind.MEMBER_SELECT, "missing", false, InvocationForm.INSTANCE_THIS)),
            List.of("compiler.err.cant.resolve.args", "frontend.error-type", "frontend.unresolved-reference")),
        new ErroneousCall("known(", List.of(new Selector(Tree.Kind.IDENTIFIER, "known", false, InvocationForm.INSTANCE_IMPLICIT)),
            List.of("compiler.err.illegal.start.of.expr", "frontend.unsupported-tree-kind.erroneous", "frontend.error-type",
                "frontend.unresolved-reference", "frontend.unsupported-syntax", "frontend.unexpected-source-evidence")),
        new ErroneousCall("this.()", List.of(new Selector(Tree.Kind.MEMBER_SELECT, "<error>", false, InvocationForm.INSTANCE_THIS)),
            List.of("compiler.err.expected", "frontend.error-type", "frontend.unresolved-reference")),
        new ErroneousCall("(known)()", List.of(), List.of("compiler.err.expected", "compiler.err.not.stmt", "compiler.err.cant.resolve.location",
            "frontend.unsupported-tree-kind.erroneous", "frontend.unsupported-syntax", "frontend.unexpected-source-evidence")),
        new ErroneousCall("known()()", List.of(new Selector(Tree.Kind.IDENTIFIER, "known", true, InvocationForm.INSTANCE_IMPLICIT)),
            List.of("compiler.err.expected")),
        new ErroneousCall("<String>()", List.of(), List.of("compiler.err.illegal.start.of.expr", "frontend.unsupported-tree-kind.erroneous",
            "frontend.unsupported-syntax", "frontend.unexpected-source-evidence")));
  }

  private record Selector(Tree.Kind kind, String name, boolean selected, InvocationForm form) {}
  private record Delegation(String source, String call, String constructor, InvocationForm form) {}
  private record SelectorObservation(Selector selector, Optional<SourceSpan> origin) {}
  private record ErroneousCall(String expression, List<Selector> selectors, List<String> diagnostics) {}

  private record SuppliedStatement(ExpressionTree expression) implements ExpressionStatementTree {
    @Override public ExpressionTree getExpression() { return expression; }
    @Override public Kind getKind() { return Kind.EXPRESSION_STATEMENT; }
    @Override public <R, D> R accept(TreeVisitor<R, D> visitor, D data) { return visitor.visitExpressionStatement(this, data); }
  }

  private record SuppliedInvocation(ExpressionTree selector, Supplier<List<? extends ExpressionTree>> arguments,
      Supplier<List<? extends Tree>> typeArguments) implements MethodInvocationTree {
    private SuppliedInvocation(ExpressionTree selector) {
      this(selector, () -> { throw new AssertionError("Rejected selector must not read arguments"); },
          () -> { throw new AssertionError("Rejected selector must not read type arguments"); });
    }
    @Override public List<? extends Tree> getTypeArguments() { return typeArguments.get(); }
    @Override public ExpressionTree getMethodSelect() { return selector; }
    @Override public List<? extends ExpressionTree> getArguments() { return arguments.get(); }
    @Override public Kind getKind() { return Kind.METHOD_INVOCATION; }
    @Override public <R, D> R accept(TreeVisitor<R, D> visitor, D data) { return visitor.visitMethodInvocation(this, data); }
  }
}

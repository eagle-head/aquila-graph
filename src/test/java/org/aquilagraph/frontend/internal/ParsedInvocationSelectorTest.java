package org.aquilagraph.frontend.internal;

import static org.aquilagraph.testsupport.TestLocations.capturedAbsolute;
import static org.aquilagraph.testsupport.TestLocations.capturedPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.Tree.Kind;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.tools.Diagnostic;
import javax.tools.ToolProvider;
import org.aquilagraph.frontend.internal.ParsedInvocationSelector.Form;
import org.aquilagraph.identity.api.CompilerConfiguration;
import org.aquilagraph.identity.api.InputSnapshot;
import org.aquilagraph.identity.api.JavaRelease;
import org.aquilagraph.identity.api.SourceFile;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.api.AstProfile;
import org.aquilagraph.source.api.InvocationName;
import org.aquilagraph.source.api.JavaTypeDeclarationIdentity;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ParsedInvocationSelectorTest {
  @TempDir Path directory;

  @Test
  void givenOriginalSelectors_whenParsed_thenOnlyTheTerminalIdentifierHasANameRange() throws IOException {
    // Arrange
    var supplementary = Character.toString(0x10400);
    var escaped = "\\u0066\\u200c";
    var genericPrefix = "f.<f, Box<Box<f>>> /* f */\r\n ";
    var file = file("class Outer { class Base { Base(int x) { super(); } } } "
        + "class Child extends Outer.Base { Child(Outer outer) { this(outer, 0); } Child(Outer outer, int x) { outer.super(x); } "
        + "void sample(Child obj, int x) { /* " + supplementary + " */ obj.f(x); f(x); "
        + genericPrefix + escaped + " /* f */ (f); obj." + supplementary + "(x); super.f(x); this.(); healthy(); } "
        + "Runnable value = () -> { x.@A f(); healthy(); }; }");
    var cases = List.of(
        new SelectorCase("super()", "super", Kind.IDENTIFIER, Form.SUPER_CONSTRUCTOR, "", ""),
        new SelectorCase("this(outer, 0)", "this", Kind.IDENTIFIER, Form.THIS_CONSTRUCTOR, "", ""),
        new SelectorCase("outer.super(x)", "outer.super", Kind.MEMBER_SELECT, Form.QUALIFIED_SUPER_CONSTRUCTOR, "", ""),
        new SelectorCase("obj.f(x)", "obj.f", Kind.MEMBER_SELECT, Form.NAMED, "f", "f"),
        new SelectorCase("f(x)", "f", Kind.IDENTIFIER, Form.NAMED, "f", "f"),
        new SelectorCase(genericPrefix + escaped + " /* f */ (f)", genericPrefix + escaped, Kind.MEMBER_SELECT, Form.NAMED, escaped, "f"),
        new SelectorCase("obj." + supplementary + "(x)", "obj." + supplementary, Kind.MEMBER_SELECT, Form.NAMED, supplementary, supplementary),
        new SelectorCase("super.f(x)", "super.f", Kind.MEMBER_SELECT, Form.NAMED, "f", "f"),
        new SelectorCase("this.()", "this.", Kind.MEMBER_SELECT, Form.NAMED, "", ""),
        new SelectorCase("healthy()", "healthy", Kind.IDENTIFIER, Form.NAMED, "healthy", "healthy"),
        new SelectorCase("x.@A f()", "x.@A f", Kind.ANNOTATED_TYPE, Form.UNRECOGNIZED, "", ""),
        new SelectorCase("healthy()", "healthy", Kind.IDENTIFIER, Form.NAMED, "healthy", "healthy"));

    try (var session = open(file)) {
      // Act
      var parsed = session.parse();

      // Assert
      var unit = parsed.units().getFirst();
      var paths = invocations(unit);
      assertEquals(cases.size(), paths.size());
      var cursor = 0;
      for (var index = 0; index < cases.size(); index++) {
        var expected = cases.get(index);
        var callStart = file.content().indexOf(expected.call(), cursor);
        assertTrue(callStart >= cursor, expected.call());
        cursor = callStart + expected.call().length();
        var callPath = paths.get(index);
        var call = assertInstanceOf(MethodInvocationTree.class, callPath.getLeaf());
        var callRange = Optional.of(new SourceSpan(file.sourceFileKey(), callStart, cursor));
        assertEquals(callRange, parsed.sourceEvidence().origin(unit, file, call));
        var selectorEnd = callStart + expected.selector().length();
        var selector = parsed.treeInventory().invocationSelector(callPath).orElseThrow();
        assertEquals(callRange, selector.callRange());
        assertSame(unit, selector.selectorPath().getCompilationUnit());
        assertSame(call, selector.selectorPath().getParentPath().getLeaf());
        assertSame(call.getMethodSelect(), selector.selectorPath().getLeaf());
        assertEquals(expected.kind(), selector.selectorPath().getLeaf().getKind());
        var selectorRange = Optional.of(new SourceSpan(file.sourceFileKey(), callStart, selectorEnd));
        assertEquals(selectorRange, parsed.sourceEvidence().origin(unit, file, selector.selectorPath().getLeaf()));
        assertEquals(selectorRange, selector.selectorRange());
        assertEquals(expected.form(), selector.form(), expected.call());
        assertEquals(expected.name().isEmpty() ? Optional.empty() : Optional.of(expected.name()), selector.name(), expected.call());
        var range = expected.rawName().isEmpty() ? Optional.empty()
            : Optional.of(new SourceSpan(file.sourceFileKey(), selectorEnd - expected.rawName().length(), selectorEnd));
        assertEquals(range, selector.nameRange(), expected.call());
      }
    }
  }

  @Test
  void givenNestedSameNamedCalls_whenOuterSelectorEndpointIsDisplaced_thenOnlyItsRangeIsWithheld() throws IOException {
    // Arrange
    var file = file("class Calls { void run() { lookup.lookup /* lookup */ (lookup()); } }");
    try (var session = open(file)) {
      var parsed = session.parse();
      var unit = parsed.units().getFirst();
      var paths = invocations(unit);
      var outer = paths.getFirst();
      var inner = paths.getLast();
      var receiverEnd = file.content().indexOf(".lookup");
      var actualEnd = file.content().indexOf(" /*");
      var commentEnd = file.content().indexOf(" */");
      var innerEnd = file.content().indexOf("());");
      var outerSelector = assertInstanceOf(MethodInvocationTree.class, outer.getLeaf()).getMethodSelect();
      var selectorStart = parsed.sourceEvidence().rawStart(unit, outerSelector);
      var unrelatedParent = new TreePath(outer.getParentPath(), inner.getLeaf());

      // Act
      var inventories = List.of(Diagnostic.NOPOS, (long) receiverEnd, (long) commentEnd, (long) innerEnd).stream()
          .map(end -> new JavaSourceEvidence(new SelectorPositions(parsed.sourceEvidence(), outerSelector, selectorStart, end)))
          .map(evidence -> ParsedTreeInventory.capture(parsed.units(), ignored -> Optional.of(file), evidence)).toList();

      // Assert
      assertEquals(2, paths.size());
      assertEquals(Optional.empty(), parsed.treeInventory().invocationSelector(unrelatedParent));
      assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), actualEnd - "lookup".length(), actualEnd)),
          parsed.treeInventory().invocationSelector(outer).orElseThrow().nameRange());
      for (var inventory : inventories) {
        var nameWithoutLocation = inventory.invocationSelector(outer).orElseThrow();
        assertEquals(Optional.of("lookup"), nameWithoutLocation.name());
        assertEquals(Optional.empty(), nameWithoutLocation.nameRange());
        assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), innerEnd - "lookup".length(), innerEnd)),
            inventory.invocationSelector(inner).orElseThrow().nameRange());
      }
    }
  }

  @Test
  void givenOriginalSelectorWithoutItsEnd_whenWrittenBodyIsProjected_thenResolvedCallRetainsOnlyTheUnlocatedSpelling() throws IOException {
    // Arrange
    var file = file("class C { int f() { return 7; } int use(C obj) { return obj.f(); } }");
    var snapshot = InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file));
    var sources = new SnapshotSourceCatalog(snapshot);
    var policy = JavaTranslationPolicy.forProfile(AstProfile.JAVA_SOURCE_MODULE_SERVICES);
    var owner = new JavaTypeDeclarationIdentity(Optional.empty(), "C").declarationKey();
    try (var session = open(file)) {
      var parsed = session.parse();
      var unit = parsed.units().getFirst();
      var call = (MethodInvocationTree) invocations(unit).getFirst().getLeaf();
      var selector = call.getMethodSelect();
      var positions = parsed.sourceEvidence();
      var missing = new JavaSourceEvidence(new SelectorPositions(positions, selector, positions.rawStart(unit, selector), Diagnostic.NOPOS));
      var captured = new ParsedJavaSource(parsed.units(), missing, ParsedTreeInventory.capture(parsed.units(), sources::find, missing));
      var inventory = JavaSourceCoverageCapture.capture(snapshot, captured, sources,
          JavaLanguageFeatureCoverage.fromConfiguration(CompilerConfiguration.forRelease(JavaRelease.JAVA_25)), policy).inventory();

      // Act
      var compilation = session.analyze(captured, policy);
      var translated = new JavaProgramTranslator(sources, compilation.semantics(), missing, captured.treeInventory(), policy)
          .translate(snapshot, compilation.units());
      var calls = translated.value().aggregate().orElseThrow().methodSyntax(owner + "#use(C)").orElseThrow().root()
          .descendantsAndSelf().stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION).toList();

      // Assert
      assertEquals(1, calls.size());
      var invocation = calls.getFirst();
      var selectors = inventory.contexts().stream().filter(context -> context.parsedMethodName().equals(Optional.of("f"))).toList();
      assertEquals(1, selectors.size());
      assertTrue(selectors.getFirst().origins().isEmpty());
      var start = file.content().indexOf("obj.f()");
      assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), start, start + "obj.f()".length())), invocation.origin());
      assertEquals(Optional.of(owner + "#f()"), invocation.requiredReference().symbolKey());
      assertEquals(new InvocationName.Unlocated("f"), invocation.invocationName());
      assertEquals(List.of(), invocation.children(SyntaxRole.METHOD_NAME));
    }
  }

  @Test
  void givenSameNamedCallsInDifferentStatements_whenTheFirstBorrowsTheSecondRange_thenOnlyItsNameLocationIsWithheld()
      throws IOException {
    // Arrange
    var file = file("interface C { int f(); void consume(int x); default void run() { f(); consume(f()); } }");
    var firstStart = file.content().indexOf("f(); consume");
    var secondStart = file.content().lastIndexOf("f()");
    var firstName = Optional.of(new SourceSpan(file.sourceFileKey(), firstStart, firstStart + 1));
    var secondName = Optional.of(new SourceSpan(file.sourceFileKey(), secondStart, secondStart + 1));
    try (var session = open(file)) {
      var parsed = session.parse();
      var paths = invocations(parsed.units().getFirst());
      var first = (MethodInvocationTree) paths.getFirst().getLeaf();
      var original = parsed.sourceEvidence();
      var movedCall = positionedAt(original, first, secondStart, "f()");
      var movedSelector = positionedAt(original, first.getMethodSelect(), secondStart, "f");
      var movedBoth = positionedAt(movedCall, first.getMethodSelect(), secondStart, "f");

      // Act
      var captures = List.of(movedCall, movedSelector, movedBoth).stream()
          .map(evidence -> ParsedTreeInventory.capture(parsed.units(), ignored -> Optional.of(file), evidence)).toList();

      // Assert
      assertEquals(3, paths.size());
      assertEquals(firstName, parsed.treeInventory().invocationSelector(paths.getFirst()).orElseThrow().nameRange());
      assertEquals(secondName, parsed.treeInventory().invocationSelector(paths.getLast()).orElseThrow().nameRange());
      for (var capture : captures) {
        var displaced = capture.invocationSelector(paths.getFirst()).orElseThrow();
        assertEquals(Optional.of("f"), displaced.name());
        assertTrue(displaced.nameRange().isEmpty());
        assertNamedCall(file, capture, paths.get(1), "consume(f())", "consume");
        assertNamedCall(file, capture, paths.getLast(), "f()", "f");
      }
    }
  }

  @Test
  void givenEqualBinaryOperands_whenTheirNameRangesCollideOrTradePlaces_thenNoDisplacedCallPublishesTheOtherName() throws IOException {
    assertOrderedCallRanges("interface C { int f(); default int run() { return f() + f(); } }");
  }

  @Test
  void givenEqualAssertionOperands_whenTheirNameRangesCollideOrTradePlaces_thenNoDisplacedCallPublishesTheOtherName() throws IOException {
    assertOrderedCallRanges("interface C { boolean f(); default void run() { assert f() : f(); } }");
  }

  private void assertOrderedCallRanges(String source) throws IOException {
    // Arrange
    var file = file(source);
    try (var session = open(file)) {
      var parsed = session.parse();
      var paths = invocations(parsed.units().getFirst());
      var starts = List.of(source.indexOf("f()", source.indexOf("run()")), source.lastIndexOf("f()"));
      var left = (MethodInvocationTree) paths.getFirst().getLeaf();
      var right = (MethodInvocationTree) paths.getLast().getLeaf();
      var movedLeft = emptyCallAt(parsed.sourceEvidence(), left, starts.getLast());
      var movedRight = emptyCallAt(parsed.sourceEvidence(), right, starts.getFirst());
      var swapped = emptyCallAt(movedLeft, right, starts.getFirst());

      // Act
      var collisions = List.of(movedLeft, movedRight).stream()
          .map(evidence -> ParsedTreeInventory.capture(parsed.units(), ignored -> Optional.of(file), evidence)).toList();
      var reversed = ParsedTreeInventory.capture(parsed.units(), ignored -> Optional.of(file), swapped);

      // Assert
      assertEquals(2, paths.size());
      for (var index = 0; index < starts.size(); index++) {
        var other = 1 - index;
        var ownRange = new SourceSpan(file.sourceFileKey(), starts.get(index), starts.get(index) + 1);
        var claimedRange = new SourceSpan(file.sourceFileKey(), starts.get(other), starts.get(other) + 1);
        assertEquals(Optional.of(ownRange), parsed.treeInventory().invocationSelector(paths.get(index)).orElseThrow().nameRange());
        var displaced = collisions.get(index).invocationSelector(paths.get(index)).orElseThrow();
        var competing = collisions.get(index).invocationSelector(paths.get(other)).orElseThrow();
        assertEquals(Optional.of("f"), displaced.name());
        assertEquals(Optional.of("f"), competing.name());
        assertEquals(Optional.of(claimedRange), displaced.selectorRange());
        assertEquals(Optional.of(claimedRange), competing.selectorRange());
        assertTrue(displaced.nameRange().isEmpty());
        competing.nameRange().ifPresent(range -> assertEquals(claimedRange, range));
        var swappedName = reversed.invocationSelector(paths.get(index)).orElseThrow();
        assertEquals(Optional.of("f"), swappedName.name());
        assertEquals(Optional.of(claimedRange), swappedName.selectorRange());
        assertTrue(swappedName.nameRange().isEmpty());
      }
    }
  }

  @Test
  void givenPartiallyPositionedNeighbor_whenOneCallTakesItsToken_thenTheIndependentEndpointRejectsTheClaim() throws IOException {
    assertPartialPeerBounds("interface C { int f(); default int run() { return f() + f(); } }", false);
  }

  @Test
  void givenUnpositionedWrappers_whenOneCallTakesItsNeighborsToken_thenTheirDescendantBoundsRejectTheClaim() throws IOException {
    assertPartialPeerBounds("interface C { int f(); default int run() { return (f()) + (f()); } }", true);
  }

  private void assertPartialPeerBounds(String source, boolean omitParentheses) throws IOException {
    // Arrange
    var file = file(source);
    var starts = List.of(source.indexOf("f()", source.indexOf("return")), source.lastIndexOf("f()"));
    try (var session = open(file)) {
      var parsed = session.parse();
      var unit = parsed.units().getFirst();
      var paths = invocations(unit);
      var evidence = parsed.sourceEvidence();
      if (omitParentheses) {
        for (var path : paths) {
          var wrapper = path.getParentPath().getLeaf();
          assertEquals(Kind.PARENTHESIZED, wrapper.getKind());
          evidence = new JavaSourceEvidence(new SelectorPositions(evidence, wrapper, Diagnostic.NOPOS, Diagnostic.NOPOS));
        }
      }

      // Act and assert
      assertEquals(2, paths.size());
      for (var index = 0; index < paths.size(); index++) {
        var other = 1 - index;
        var displaced = (MethodInvocationTree) paths.get(index).getLeaf();
        var neighbor = paths.get(other).getLeaf();
        var moved = emptyCallAt(evidence, displaced, starts.get(other));
        var partial = new JavaSourceEvidence(new SelectorPositions(moved, neighbor,
            index == 0 ? starts.get(other) : Diagnostic.NOPOS, index == 0 ? Diagnostic.NOPOS : starts.get(other) + 3));
        var captured = ParsedTreeInventory.capture(parsed.units(), ignored -> Optional.of(file), partial);
        var selector = captured.invocationSelector(paths.get(index)).orElseThrow();
        assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), starts.get(index), starts.get(index) + 1)),
            parsed.treeInventory().invocationSelector(paths.get(index)).orElseThrow().nameRange());
        assertEquals(Optional.of("f"), selector.name());
        assertTrue(selector.nameRange().isEmpty());
      }
    }
  }

  @Test
  void givenConstructorTypeInReceiver_whenAnArgumentMethodClaimsItsToken_thenItsOwnArgumentListRejectsThePosition() throws IOException {
    // Arrange
    var file = file("class C { class F { class H { H(int x) {} } int g(int x) { return x; } } int F() { return 0; } " +
        "void run() { new F().g(F()); new F().new H(F()) {}; } }");
    var source = file.content();
    var methodReceiver = source.indexOf("F().g");
    var constructorReceiver = source.indexOf("F().new H");
    var genuineStarts = List.of(source.indexOf("F()", methodReceiver + 3), source.indexOf("F()", constructorReceiver + 3));
    var receiverStarts = List.of(methodReceiver, constructorReceiver);
    try (var session = open(file)) {
      var parsed = session.parse();
      var unit = parsed.units().getFirst();
      var calls = invocations(unit);

      // Act and assert
      assertEquals(3, calls.size());
      var arguments = List.of(calls.get(1), calls.get(2));
      assertEquals(Kind.METHOD_INVOCATION, arguments.getFirst().getParentPath().getLeaf().getKind());
      assertEquals(Kind.NEW_CLASS, arguments.getLast().getParentPath().getLeaf().getKind());
      for (var index = 0; index < arguments.size(); index++) {
        var path = arguments.get(index);
        var moved = emptyCallAt(parsed.sourceEvidence(), (MethodInvocationTree) path.getLeaf(), receiverStarts.get(index));
        var captured = ParsedTreeInventory.capture(parsed.units(), ignored -> Optional.of(file), moved);
        var genuine = parsed.treeInventory().invocationSelector(path).orElseThrow();
        assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), genuineStarts.get(index), genuineStarts.get(index) + 1)),
            genuine.nameRange());
        var supplied = captured.invocationSelector(path).orElseThrow();
        assertEquals(Optional.of("F"), supplied.name());
        assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), receiverStarts.get(index), receiverStarts.get(index) + 1)),
            supplied.selectorRange());
        assertTrue(supplied.nameRange().isEmpty());
      }
    }
  }

  @Test
  void givenArgumentWithOneMissingEndpoint_whenItsSiblingIsPositioned_thenTheWrittenSeparatorStillLocatesTheSibling() throws IOException {
    // Arrange
    var file = file("interface C { int f(); int take(int a, int b); default int run() { return take(f(), f()); } }");
    var starts = List.of(file.content().indexOf("f(), f()"), file.content().lastIndexOf("f()"));
    try (var session = open(file)) {
      var parsed = session.parse();
      var unit = parsed.units().getFirst();
      var calls = invocations(unit);
      assertEquals(3, calls.size());
      var arguments = List.of(calls.get(1), calls.get(2));

      // Act and assert
      for (var index = 0; index < arguments.size(); index++) {
        var other = 1 - index;
        var partial = new JavaSourceEvidence(new SelectorPositions(parsed.sourceEvidence(), arguments.get(other).getLeaf(),
            other == 0 ? starts.get(other) : Diagnostic.NOPOS, other == 0 ? Diagnostic.NOPOS : starts.get(other) + 3));
        var capture = ParsedTreeInventory.capture(parsed.units(), ignored -> Optional.of(file), partial);
        var sibling = capture.invocationSelector(arguments.get(index)).orElseThrow();
        assertEquals(Optional.of("f"), sibling.name());
        assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), starts.get(index), starts.get(index) + 1)), sibling.nameRange());
      }
    }
  }

  @Test
  void givenNestedSameArityCalls_whenTheOuterRangesMoveToItsArgument_thenTheOuterNameCannotTakeTheInnerToken() throws IOException {
    // Arrange
    var file = file("interface C { int f(int x); int g(); default int run() { return f(f(g())); } }");
    var innerStart = file.content().indexOf("f(g())");
    var outerStart = file.content().indexOf("f(f(g()))");
    try (var session = open(file)) {
      var parsed = session.parse();
      var paths = invocations(parsed.units().getFirst());
      var outer = (MethodInvocationTree) paths.getFirst().getLeaf();
      var moved = positionedAt(positionedAt(parsed.sourceEvidence(), outer, innerStart, "f(g())"), outer.getMethodSelect(), innerStart, "f");

      // Act
      var captured = ParsedTreeInventory.capture(parsed.units(), ignored -> Optional.of(file), moved);

      // Assert
      assertEquals(3, paths.size());
      assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), outerStart, outerStart + 1)),
          parsed.treeInventory().invocationSelector(paths.getFirst()).orElseThrow().nameRange());
      assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), innerStart, innerStart + 1)),
          parsed.treeInventory().invocationSelector(paths.get(1)).orElseThrow().nameRange());
      var supplied = captured.invocationSelector(paths.getFirst()).orElseThrow();
      assertEquals(Optional.of("f"), supplied.name());
      assertTrue(supplied.nameRange().isEmpty());
      assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), innerStart, innerStart + 1)),
          captured.invocationSelector(paths.get(1)).orElseThrow().nameRange());
      var nested = captured.invocationSelector(paths.getLast()).orElseThrow();
      var g = file.content().lastIndexOf("g()");
      assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), g, g + 1)), nested.nameRange());
    }
  }

  @Test
  void givenWrappedOperands_whenOnlyTheirCallsExchangePositions_thenEnclosingBoundsRejectBothNameRanges() throws IOException {
    // Arrange
    var file = file("interface C { int f(); default int run() { return (f()) + (f()); } }");
    var leftStart = file.content().indexOf("f()", file.content().indexOf("return"));
    var rightStart = file.content().lastIndexOf("f()");
    try (var session = open(file)) {
      var parsed = session.parse();
      var unit = parsed.units().getFirst();
      var paths = invocations(unit);
      var left = paths.getFirst();
      var right = paths.getLast();
      var original = parsed.sourceEvidence();
      var swapped = emptyCallAt(emptyCallAt(original, (MethodInvocationTree) left.getLeaf(), rightStart),
          (MethodInvocationTree) right.getLeaf(), leftStart);
      var leftOperand = left.getParentPath().getLeaf();
      var rightOperand = right.getParentPath().getLeaf();
      var leftEndOnly = new JavaSourceEvidence(new SelectorPositions(swapped, leftOperand, Diagnostic.NOPOS, original.rawEnd(unit, leftOperand)));
      var partial = new JavaSourceEvidence(new SelectorPositions(leftEndOnly, rightOperand, original.rawStart(unit, rightOperand), Diagnostic.NOPOS));

      // Act
      var captures = List.of(swapped, partial).stream()
          .map(evidence -> ParsedTreeInventory.capture(parsed.units(), ignored -> Optional.of(file), evidence)).toList();

      // Assert
      assertEquals(2, paths.size());
      assertEquals(Kind.PARENTHESIZED, leftOperand.getKind());
      assertEquals(Kind.PARENTHESIZED, rightOperand.getKind());
      assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), leftStart, leftStart + 1)),
          parsed.treeInventory().invocationSelector(left).orElseThrow().nameRange());
      assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), rightStart, rightStart + 1)),
          parsed.treeInventory().invocationSelector(right).orElseThrow().nameRange());
      for (var capture : captures) {
        for (var path : paths) {
          var selector = capture.invocationSelector(path).orElseThrow();
          assertEquals(Optional.of("f"), selector.name());
          assertTrue(selector.nameRange().isEmpty());
        }
      }
    }
  }

  @Test
  void givenNestedReceiverAndArgumentCalls_whenOriginalPositionsAreCaptured_thenEachNameKeepsItsOwnLexicalOrder() throws IOException {
    // Arrange
    var file = file("interface C { C f(); void take(C a, C b); default void run() { f().f(); take(f(), f()); } }");
    var chain = file.content().indexOf("f().f()");
    var receiver = chain;
    var terminal = chain + "f().".length();
    var take = file.content().indexOf("take(f(), f())");
    var first = take + "take(".length();
    var second = first + "f(), ".length();
    try (var session = open(file)) {
      // Act
      var parsed = session.parse();
      var calls = invocations(parsed.units().getFirst());
      var selectors = calls.stream().map(path -> parsed.treeInventory().invocationSelector(path).orElseThrow()).toList();

      // Assert
      assertEquals(List.of("f", "f", "take", "f", "f"), selectors.stream().map(value -> value.name().orElseThrow()).toList());
      assertEquals(List.of(new SourceSpan(file.sourceFileKey(), terminal, terminal + 1),
          new SourceSpan(file.sourceFileKey(), receiver, receiver + 1), new SourceSpan(file.sourceFileKey(), take, take + "take".length()),
          new SourceSpan(file.sourceFileKey(), first, first + 1), new SourceSpan(file.sourceFileKey(), second, second + 1)),
          selectors.stream().map(value -> value.nameRange().orElseThrow()).toList());
    }
  }

  private static JavaSourceEvidence positionedAt(JavaSourceEvidence evidence, Tree tree, int start, String spelling) {
    return new JavaSourceEvidence(new SelectorPositions(evidence, tree, start, start + spelling.length()));
  }

  private static JavaSourceEvidence emptyCallAt(JavaSourceEvidence evidence, MethodInvocationTree call, int start) {
    var name = call.getMethodSelect().toString();
    return positionedAt(positionedAt(evidence, call, start, name + "()"), call.getMethodSelect(), start, name);
  }

  @Test
  void givenWrittenTypeArgumentsAndEnumConstants_whenTheirArgumentsContainCalls_thenTheOriginalNamesStayPositioned() throws IOException {
    // Arrange
    var file = file("import java.lang.annotation.*; import java.util.List; @Target(ElementType.TYPE_USE) @interface A {} " +
        "class C<T> { C(int n) {} static int v() { return 1; } static <T> int id(int n) {return n;} " +
        "void run() { new @A C<List<String>>(v()); new C<>(v()) {}; C.<List<String>>id(v()); } } " +
        "enum E { A(C.v()); E(int n) {} }");
    var source = file.content();
    var first = source.indexOf(">>(v())") + ">>(".length();
    var second = source.indexOf("<>(v())") + "<>(".length();
    var method = source.indexOf("id(v())");
    var last = source.indexOf("C.v()") + "C.".length();
    var expected = List.of(new SourceSpan(file.sourceFileKey(), first, first + 1), new SourceSpan(file.sourceFileKey(), second, second + 1),
        new SourceSpan(file.sourceFileKey(), method, method + 2), new SourceSpan(file.sourceFileKey(), method + 3, method + 4),
        new SourceSpan(file.sourceFileKey(), last, last + 1));
    try (var session = open(file)) {
      // Act
      var parsed = session.parse();
      var names = invocations(parsed.units().getFirst()).stream().map(path -> parsed.treeInventory().invocationSelector(path).orElseThrow())
          .map(selector -> selector.nameRange().orElseThrow()).toList();

      // Assert
      assertEquals(expected, names);
      assertTrue(session.analyze(parsed, JavaTranslationPolicy.legacyAnalysis()).diagnostics().isEmpty());
    }
  }

  @Test
  void givenAMissingMemberName_whenItsArgumentIsACompleteCall_thenTheChildKeepsItsOwnNameAndRange() throws IOException {
    for (var member : List.of("", "<String> /* missing member */ ", "named", "<String>named")) {
      // Arrange
      var expression = "this." + member + "(ok())";
      var file = file("class C { int ok(){return 1;} <T> void named(int x){} void run(){ " + expression + "; } }");
      var source = file.content();
      var childStart = source.lastIndexOf("ok()");
      var memberWritten = member.endsWith("named");
      try (var session = open(file)) {
        // Act
        var parsed = session.parse();
        var calls = invocations(parsed.units().getFirst());
        var parent = parsed.treeInventory().invocationSelector(calls.getFirst()).orElseThrow();
        var child = parsed.treeInventory().invocationSelector(calls.getLast()).orElseThrow();
        var compilation = session.analyze(parsed, JavaTranslationPolicy.legacyAnalysis());

        // Assert
        assertEquals(2, calls.size());
        assertSame(calls.getLast().getLeaf(), parent.arguments().getFirst());
        assertEquals(memberWritten ? Optional.of("named") : Optional.empty(), parent.name());
        var memberStart = source.lastIndexOf("named(");
        var parentRange = memberWritten ? Optional.of(new SourceSpan(file.sourceFileKey(), memberStart, memberStart + "named".length()))
            : Optional.<SourceSpan>empty();
        assertEquals(parentRange, parent.nameRange());
        assertEquals(Optional.of("ok"), child.name());
        assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), childStart, childStart + "ok".length())), child.nameRange());
        assertEquals(memberWritten ? List.of() : List.of("compiler.err.expected"), compilation.diagnostics().stream().map(Diagnostic::getCode).toList());
      }
    }
  }

  @Test
  void givenAnAnnotatedFirstArgument_whenTheReceiverEndIsMissing_thenTheSecondCallKeepsItsOriginalName() throws IOException {
    var declarations = "import java.util.function.ToIntFunction; import java.lang.annotation.*; @Target(ElementType.TYPE_USE) @interface A {} "
        + "class C { int ok(){return 1;} void fn(ToIntFunction<String> action,int value){} void run(){ ";
    for (var closing : List.of("", ")")) {
      // Arrange
      var file = file(declarations + "this.fn(@A String::length, ok()" + closing + "; } }");
      var source = file.content();
      var childStart = source.lastIndexOf("ok()");
      var expected = Optional.of(new SourceSpan(file.sourceFileKey(), childStart, childStart + 2));
      try (var session = open(file)) {
        var parsed = session.parse();
        var unit = parsed.units().getFirst();
        var calls = invocations(unit);
        var parent = (MethodInvocationTree) calls.getFirst().getLeaf();
        var receiver = ((MemberSelectTree) parent.getMethodSelect()).getExpression();
        var evidence = parsed.sourceEvidence();
        var missing = new JavaSourceEvidence(new SelectorPositions(evidence, receiver, evidence.rawStart(unit, receiver), Diagnostic.NOPOS));

        // Act and assert
        assertEquals(source.indexOf("String::length"), evidence.rawStart(unit, parent.getArguments().getFirst()));
        for (var provider : List.of(evidence, missing)) {
          var inventory = ParsedTreeInventory.capture(parsed.units(), ignored -> Optional.of(file), provider);
          var original = inventory.invocationSelector(calls.getFirst()).orElseThrow();
          assertEquals(2, original.arguments().size());
          assertSame(calls.getLast().getLeaf(), original.arguments().get(1));
          assertEquals(expected, inventory.invocationSelector(calls.getLast()).orElseThrow().nameRange());
        }
        var diagnostics = session.analyze(parsed, JavaTranslationPolicy.legacyAnalysis()).diagnostics();
        assertEquals(closing.isEmpty() ? List.of("compiler.err.expected2") : List.of(), diagnostics.stream().map(Diagnostic::getCode).toList());
      }
    }
  }

  @Test
  void givenAnUnavailableMemberPrefixEndpoint_whenTheListIsCorroborated_thenTheChildKeepsItsVerifiedName() throws IOException {
    for (var expression : List.of("this.(ok())", "this.named(ok())", "(this).<String> /* missing */ (ok())",
        "self().<java.util.List<String>>named(ok())")) {
      // Arrange
      var file = file("class C { C self(){return this;} int ok(){return 1;} <T> void named(int n){} void run(){ " + expression + "; } }");
      var childStart = file.content().lastIndexOf("ok()");
      var expected = Optional.of(new SourceSpan(file.sourceFileKey(), childStart, childStart + 2));
      try (var session = open(file)) {
        var parsed = session.parse();
        var unit = parsed.units().getFirst();
        var calls = invocations(unit);
        var parent = (MethodInvocationTree) calls.getFirst().getLeaf();
        var receiver = ((MemberSelectTree) parent.getMethodSelect()).getExpression();
        var evidence = parsed.sourceEvidence();
        var cases = new ArrayList<JavaSourceEvidence>();
        cases.add(new JavaSourceEvidence(new SelectorPositions(evidence, receiver, evidence.rawStart(unit, receiver), Diagnostic.NOPOS)));
        if (!parent.getTypeArguments().isEmpty()) {
          var type = parent.getTypeArguments().getFirst();
          cases.add(new JavaSourceEvidence(new SelectorPositions(evidence, type, Diagnostic.NOPOS, evidence.rawEnd(unit, type))));
          cases.add(new JavaSourceEvidence(new SelectorPositions(evidence, type, evidence.rawStart(unit, type), Diagnostic.NOPOS)));
        }

        // Act and assert
        assertEquals(expected, parsed.treeInventory().invocationSelector(calls.getLast()).orElseThrow().nameRange());
        for (var missing : cases) {
          var inventory = ParsedTreeInventory.capture(parsed.units(), ignored -> Optional.of(file), missing);
          var selector = inventory.invocationSelector(calls.getFirst()).orElseThrow();
          assertSame(calls.getLast().getLeaf(), selector.arguments().getFirst());
          assertEquals(expected, inventory.invocationSelector(calls.getLast()).orElseThrow().nameRange());
          assertEquals(expression.contains("named") ? Optional.of("named") : Optional.empty(), selector.name());
        }
        var expectedDiagnostics = expression.contains("named") ? List.of() : List.of("compiler.err.expected");
        assertEquals(expectedDiagnostics, session.analyze(parsed, JavaTranslationPolicy.legacyAnalysis()).diagnostics().stream().map(Diagnostic::getCode).toList());
      }
    }
  }

  @Test
  void givenAnEnclosingParenthesis_whenTheCallEndIncludesTheWrapper_thenTheReceiverCannotBecomeAnArgument() throws IOException {
    // Arrange
    var file = file("class C { record F() { int g(int x) { return x; } } int F() { return 0; } int run() { return (new F().g(F())); } }");
    var source = file.content();
    var parentStart = source.indexOf("new F()");
    var receiver = source.indexOf("F().g");
    var argument = source.indexOf("F()", receiver + "F()".length());
    var expected = Optional.of(new SourceSpan(file.sourceFileKey(), argument, argument + 1));
    try (var session = open(file)) {
      var parsed = session.parse();
      var unit = parsed.units().getFirst();
      var paths = invocations(unit);
      var parent = paths.getFirst().getLeaf();
      var childPath = paths.getLast();
      var child = (MethodInvocationTree) childPath.getLeaf();
      var original = parsed.sourceEvidence();
      var wrapperEnd = parentStart + "new F().g(F()))".length();
      var extended = new JavaSourceEvidence(new SelectorPositions(original, parent, parentStart, wrapperEnd));
      var member = (MemberSelectTree) ((MethodInvocationTree) parent).getMethodSelect();
      var missingReceiverEnd = new JavaSourceEvidence(new SelectorPositions(original, member.getExpression(), parentStart, Diagnostic.NOPOS));

      // Act and assert
      assertEquals(Kind.PARENTHESIZED, paths.getFirst().getParentPath().getLeaf().getKind());
      assertEquals(wrapperEnd - 1, original.rawEnd(unit, parent));
      assertEquals(wrapperEnd, original.rawEnd(unit, paths.getFirst().getParentPath().getLeaf()));
      for (var evidence : List.of(original, extended, missingReceiverEnd)) {
        var retained = ParsedTreeInventory.capture(parsed.units(), ignored -> Optional.of(file), evidence);
        assertEquals(expected, retained.invocationSelector(childPath).orElseThrow().nameRange());
        var relocated = emptyCallAt(evidence, child, receiver);
        var moved = ParsedTreeInventory.capture(parsed.units(), ignored -> Optional.of(file), relocated);
        var selector = moved.invocationSelector(childPath).orElseThrow();
        assertEquals(Optional.of("F"), selector.name());
        assertTrue(selector.nameRange().isEmpty());
      }
    }
  }

  @Test
  void givenASelectorEndpointInItsReceiver_whenTheArgumentIsIntact_thenTheArgumentKeepsItsVerifiedName() throws IOException {
    // Arrange
    var file = file("class C { record F() { int g(int x) { return x; } } int F() { return 0; } int run() { return new F().g(F()); } }");
    var source = file.content();
    var receiverName = source.indexOf("F().g");
    var argument = source.indexOf("F()", receiverName + "F()".length());
    try (var session = open(file)) {
      var parsed = session.parse();
      var paths = invocations(parsed.units().getFirst());
      var head = ((MethodInvocationTree) paths.getFirst().getLeaf()).getMethodSelect();
      var wrongEnd = new JavaSourceEvidence(new SelectorPositions(parsed.sourceEvidence(), head, source.indexOf("new F()"), receiverName + 1));

      // Act
      var inventory = ParsedTreeInventory.capture(parsed.units(), ignored -> Optional.of(file), wrongEnd);

      // Assert
      var parent = inventory.invocationSelector(paths.getFirst()).orElseThrow();
      assertEquals(Optional.of("g"), parent.name());
      assertTrue(parent.nameRange().isEmpty());
      assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), argument, argument + 1)),
          inventory.invocationSelector(paths.getLast()).orElseThrow().nameRange());
    }
  }

  @Test
  void givenAnUnclosedListAndMissingParentSelectorEnd_whenTheChildIsComplete_thenTheChildKeepsItsVerifiedName() throws IOException {
    // Arrange
    var file = file("interface C { int f(int x); int g(); default int run(){ return f(g(); } }");
    var parentStart = file.content().indexOf("f(g()");
    var childStart = parentStart + "f(".length();
    try (var session = open(file)) {
      var parsed = session.parse();
      var paths = invocations(parsed.units().getFirst());
      var head = ((MethodInvocationTree) paths.getFirst().getLeaf()).getMethodSelect();
      var missing = new JavaSourceEvidence(new SelectorPositions(parsed.sourceEvidence(), head, parentStart, Diagnostic.NOPOS));

      // Act
      var captured = ParsedTreeInventory.capture(parsed.units(), ignored -> Optional.of(file), missing);

      // Assert
      assertEquals(Optional.of("f"), captured.invocationSelector(paths.getFirst()).orElseThrow().name());
      assertTrue(captured.invocationSelector(paths.getFirst()).orElseThrow().nameRange().isEmpty());
      assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), childStart, childStart + 1)),
          captured.invocationSelector(paths.getLast()).orElseThrow().nameRange());
    }
  }

  @Test
  void givenAnUnqualifiedNestedCall_whenBothOuterNameOffsetsPointToTheArgument_thenOnlyTheInnerRangeSurvivesAttribution() throws IOException {
    // Arrange
    var file = file("interface Calls { int f(); int f(int x); default int run() { return f(f()); } }");
    var outerStart = file.content().indexOf("f(f())");
    var innerStart = outerStart + "f(".length();
    var innerRange = Optional.of(new SourceSpan(file.sourceFileKey(), innerStart, innerStart + 1));
    try (var session = open(file)) {
      var parsed = session.parse();
      var unit = parsed.units().getFirst();
      var outer = assertInstanceOf(MethodInvocationTree.class, invocations(unit).getFirst().getLeaf());
      var selector = outer.getMethodSelect();
      var shifted = new JavaSourceEvidence(new SelectorPositions(parsed.sourceEvidence(), selector, innerStart, innerStart + 1));
      var outerEnd = outerStart + "f(f())".length();
      var shiftedCall = new JavaSourceEvidence(new SelectorPositions(shifted, outer, innerStart, outerEnd));

      // Act
      var inventory = ParsedTreeInventory.capture(parsed.units(), ignored -> Optional.of(file), shifted);
      var shiftedCallInventory = ParsedTreeInventory.capture(parsed.units(), ignored -> Optional.of(file), shiftedCall);
      var compilation = session.analyze(new ParsedJavaSource(parsed.units(), shiftedCall, shiftedCallInventory), JavaTranslationPolicy.legacyAnalysis());
      var calls = invocations(compilation.units().getFirst());

      // Assert
      assertEquals(List.of(), compilation.diagnostics());
      assertEquals(2, calls.size());
      var outerRange = Optional.of(new SourceSpan(file.sourceFileKey(), outerStart, outerStart + 1));
      assertEquals(outerRange, parsed.treeInventory().invocationSelector(calls.getFirst()).orElseThrow().nameRange());
      assertEquals(innerRange, parsed.treeInventory().invocationSelector(calls.getLast()).orElseThrow().nameRange());
      assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), outerStart, outerEnd)),
          inventory.invocationSelector(calls.getFirst()).orElseThrow().callRange());
      assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), innerStart, outerEnd)),
          compilation.treeInventory().invocationSelector(calls.getFirst()).orElseThrow().callRange());
      for (var captured : List.of(inventory, compilation.treeInventory())) {
        var displaced = captured.invocationSelector(calls.getFirst()).orElseThrow();
        assertEquals(Optional.of("f"), displaced.name());
        assertEquals(innerRange, displaced.selectorRange());
        assertEquals(Optional.empty(), displaced.nameRange());
        assertEquals(innerRange, captured.invocationSelector(calls.getLast()).orElseThrow().nameRange());
      }
    }
  }

  @Test
  void givenAnnotatedMethodReferencesAndNestedArguments_whenParsed_thenEachNameKeepsItsOwnCallRange() throws IOException {
    // Arrange
    var nestedArgument = "wrap(/* ) */ \"(\")";
    var nestedCall = "fn(" + nestedArgument + ")";
    var file = methodReferenceCalls("fn(@A String::length); fn(String::length); " + nestedCall + ";");
    try (var session = open(file)) {
      // Act
      var parsed = session.parse();
      var unit = parsed.units().getFirst();
      var calls = invocations(unit);
      var annotatedCall = assertInstanceOf(MethodInvocationTree.class, calls.getFirst().getLeaf());
      var argument = annotatedCall.getArguments().getFirst();
      var argumentStart = parsed.sourceEvidence().rawStart(unit, argument);
      var compilation = session.analyze(parsed, JavaTranslationPolicy.legacyAnalysis());

      // Assert
      assertEquals(List.of(), compilation.diagnostics());
      assertEquals(4, calls.size());
      assertEquals(Kind.MEMBER_REFERENCE, argument.getKind());
      var annotatedStart = file.content().indexOf("@A String::length");
      assertEquals(annotatedStart + "@A ".length(), argumentStart);
      assertNamedCall(file, parsed.treeInventory(), calls.get(0), "fn(@A String::length)", "fn");
      assertNamedCall(file, parsed.treeInventory(), calls.get(1), "fn(String::length)", "fn");
      assertNamedCall(file, parsed.treeInventory(), calls.get(2), nestedCall, "fn");
      assertNamedCall(file, parsed.treeInventory(), calls.get(3), nestedArgument, "wrap");
    }
  }

  @Test
  void givenAnUnclosedAnnotatedArgument_whenTheParserRecovers_thenTheCallRetainsItsOriginalNameAndExtent() throws IOException {
    for (var followingToken : List.of("", " );")) {
      // Arrange
      var incomplete = "fn(@A String::length";
      var healthy = "fn(String::length)";
      var file = methodReferenceCalls(incomplete + ";" + followingToken + " " + healthy + ";");
      var callEnd = file.content().indexOf(incomplete) + incomplete.length();
      var expectedCodes = followingToken.isEmpty() ? List.of("compiler.err.expected2")
          : List.of("compiler.err.expected2", "compiler.err.illegal.start.of.expr");
      try (var session = open(file)) {
        // Act
        var parsed = session.parse();
        var unit = parsed.units().getFirst();
        var calls = invocations(unit);
        var argument = assertInstanceOf(MethodInvocationTree.class, calls.getFirst().getLeaf()).getArguments().getFirst();
        var argumentStart = parsed.sourceEvidence().rawStart(unit, argument);
        var compilation = session.analyze(parsed, JavaTranslationPolicy.legacyAnalysis());

        // Assert
        assertEquals(expectedCodes, compilation.diagnostics().stream().map(Diagnostic::getCode).toList());
        assertEquals(callEnd, compilation.diagnostics().getFirst().getPosition());
        assertEquals(2, calls.size());
        assertEquals(Kind.MEMBER_REFERENCE, argument.getKind());
        assertEquals(file.content().indexOf("@A String::length") + "@A ".length(), argumentStart);
        assertNamedCall(file, parsed.treeInventory(), calls.getFirst(), incomplete, "fn");
        assertNamedCall(file, parsed.treeInventory(), calls.getLast(), healthy, "fn");
      }
    }
  }

  @Test
  void givenCompleteInnerCall_whenTheOuterCallIsMissingItsClosingParenthesis_thenBothNameRangesSurviveRecovery() throws IOException {
    for (var closing : List.of("", ")")) {
      // Arrange
      var expression = "f(g()" + closing;
      var file = file("interface C { int f(int x); int g(); default int run() { return " + expression + "; } }");
      var expectedDiagnostics = closing.isEmpty() ? List.of("compiler.err.expected2") : List.<String>of();

      try (var session = open(file)) {
        // Act
        var parsed = session.parse();
        var calls = invocations(parsed.units().getFirst());
        var compilation = session.analyze(parsed, JavaTranslationPolicy.legacyAnalysis());

        // Assert
        assertEquals(expectedDiagnostics, compilation.diagnostics().stream().map(Diagnostic::getCode).toList());
        assertEquals(2, calls.size());
        assertNamedCall(file, parsed.treeInventory(), calls.getFirst(), expression, "f");
        assertNamedCall(file, parsed.treeInventory(), calls.getLast(), "g()", "g");
      }
    }
  }

  @Test
  void givenCompleteConstructorArgument_whenTheConstructionIsMissingItsClosingParenthesis_thenTheArgumentKeepsItsName() throws IOException {
    for (var closing : List.of("", ")")) {
      // Arrange
      var expression = "new Box(g()" + closing;
      var file = file("interface C { class Box { Box(int x) {} } int g(); default Box run() { return " + expression + "; } }");
      var expectedDiagnostics = closing.isEmpty() ? List.of("compiler.err.expected2") : List.<String>of();

      try (var session = open(file)) {
        // Act
        var parsed = session.parse();
        var unit = parsed.units().getFirst();
        var calls = invocations(unit);
        var parent = calls.getFirst().getParentPath().getLeaf();
        var parentRange = parsed.sourceEvidence().origin(unit, file, parent);
        var compilation = session.analyze(parsed, JavaTranslationPolicy.legacyAnalysis());

        // Assert
        assertEquals(expectedDiagnostics, compilation.diagnostics().stream().map(Diagnostic::getCode).toList());
        assertEquals(1, calls.size());
        assertEquals(Kind.NEW_CLASS, parent.getKind());
        var start = file.content().indexOf(expression);
        assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), start, start + expression.length())), parentRange);
        assertNamedCall(file, parsed.treeInventory(), calls.getFirst(), "g()", "g");
      }
    }
  }

  @Test
  void givenNestedCallsTruncatedAtEndOfFile_whenParsed_thenBothNamesKeepTheirOwnRangesAndTheOriginalDiagnostic() throws IOException {
    // Arrange
    var file = file("class Sample { void f(int x) {} void run() { f(f(");
    var end = file.content().length();
    try (var session = open(file)) {
      // Act
      var parsed = session.parse();
      var unit = parsed.units().getFirst();
      var calls = invocations(unit);
      var missing = assertInstanceOf(MethodInvocationTree.class, calls.getLast().getLeaf()).getArguments().getFirst();
      var missingRange = parsed.sourceEvidence().origin(unit, file, missing);
      var compilation = session.analyze(parsed, JavaTranslationPolicy.legacyAnalysis());

      // Assert
      assertEquals(List.of("compiler.err.premature.eof"), compilation.diagnostics().stream().map(Diagnostic::getCode).toList());
      assertEquals(end, compilation.diagnostics().getFirst().getPosition());
      assertEquals(2, calls.size());
      assertEquals(Kind.ERRONEOUS, missing.getKind());
      assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), end, end)), missingRange);
      assertNamedCall(file, parsed.treeInventory(), calls.getFirst(), "f(f(", "f");
      assertNamedCall(file, parsed.treeInventory(), calls.getLast(), "f(", "f");
    }
  }

  @Test
  void givenAnUnterminatedStringBeforeACall_whenTheLineEnds_thenTheFollowingSelectorAndTheCompilerDiagnosticSurvive() throws IOException {
    for (var closingQuote : List.of("", "\"")) {
      // Arrange
      var file = file("class Sample { void ok() {} void run() { String broken = \"unterminated" + closingQuote + "\n; ok(); } }");
      var expectedDiagnostics = closingQuote.isEmpty() ? List.of("compiler.err.unclosed.str.lit") : List.of();
      try (var session = open(file)) {
        // Act
        var parsed = session.parse();
        var writtenCalls = invocations(parsed.units().getFirst());
        var compilation = session.analyze(parsed, JavaTranslationPolicy.legacyAnalysis());

        // Assert
        assertEquals(expectedDiagnostics, compilation.diagnostics().stream().map(Diagnostic::getCode).toList());
        assertEquals(1, writtenCalls.size());
        assertNamedCall(file, parsed.treeInventory(), writtenCalls.getFirst(), "ok()", "ok");
      }
    }
  }

  @Test
  void givenAnImplicitConstructorDelegation_whenTheUnitIsAttributed_thenOnlyTheOriginalCallHasSelectorEvidence() throws IOException {
    // Arrange
    var file = file("class Example { Example() { healthy(); } void healthy() {} }");
    try (var session = open(file)) {
      var parsed = session.parse();
      var written = invocations(parsed.units().getFirst()).getFirst();

      // Act
      var compilation = session.analyze(parsed, JavaTranslationPolicy.legacyAnalysis());
      var calls = invocations(compilation.units().getFirst());

      // Assert
      assertEquals(List.of(), compilation.diagnostics());
      assertEquals(2, calls.size());
      var inserted = assertInstanceOf(MethodInvocationTree.class, calls.getFirst().getLeaf());
      assertEquals("super", inserted.getMethodSelect().toString());
      assertEquals(Optional.empty(), compilation.treeInventory().invocationSelector(calls.getFirst()));
      assertSame(written.getLeaf(), calls.getLast().getLeaf());
      var captured = compilation.treeInventory().invocationSelector(calls.getLast()).orElseThrow();
      var nameStart = file.content().indexOf("healthy();");
      assertEquals(Optional.of("healthy"), captured.name());
      assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), nameStart, nameStart + "healthy".length())), captured.nameRange());
    }
  }

  private static void assertNamedCall(SourceFile file, ParsedTreeInventory inventory, TreePath path, String call, String name) {
    var callStart = file.content().lastIndexOf(call);
    assertTrue(callStart >= 0, call);
    var expectedName = Optional.of(new SourceSpan(file.sourceFileKey(), callStart, callStart + name.length()));
    var selector = inventory.invocationSelector(path).orElseThrow();
    assertEquals(Optional.of(new SourceSpan(file.sourceFileKey(), callStart, callStart + call.length())), selector.callRange());
    assertEquals(expectedName, selector.selectorRange());
    assertEquals(Form.NAMED, selector.form());
    assertEquals(Optional.of(name), selector.name());
    assertEquals(expectedName, selector.nameRange());
  }

  private static SourceFile methodReferenceCalls(String body) {
    return file("import java.lang.annotation.ElementType; import java.lang.annotation.Target; "
        + "import java.util.function.ToIntFunction; @Target(ElementType.TYPE_USE) @interface A {} class C { "
        + "static void fn(ToIntFunction<String> action) {} static ToIntFunction<String> wrap(String s) { return String::length; } "
        + "void run() { " + body + " } }");
  }

  private static SourceFile file(String content) {
    return SourceFile.fromContent(capturedPath(Path.of("Example.java")), content);
  }

  private CompilerSession open(SourceFile file) throws IOException {
    var sources = new SnapshotSourceCatalog(InputSnapshot.fromSources(capturedAbsolute(directory), List.of(file)));
    return CompilerSessionAcquisition.open(ToolProvider.getSystemJavaCompiler(),
        JavaCompilerInvocation.from(CompilerConfiguration.forRelease(JavaRelease.JAVA_25)), sources);
  }

  private static List<TreePath> invocations(CompilationUnitTree unit) {
    var paths = new ArrayList<TreePath>();
    new TreePathScanner<Void, Void>() {
      @Override public Void visitMethodInvocation(MethodInvocationTree invocation, Void unused) {
        paths.add(getCurrentPath());
        return super.visitMethodInvocation(invocation, unused);
      }
    }.scan(unit, null);
    return paths;
  }

  private record SelectorCase(String call, String selector, Kind kind, Form form, String rawName, String name) {}

  private record SelectorPositions(JavaSourceEvidence original, Tree selector, long start, long end) implements SourcePositions {
    @Override public long getStartPosition(CompilationUnitTree unit, Tree tree) { return tree == selector ? start : original.rawStart(unit, tree); }
    @Override public long getEndPosition(CompilationUnitTree unit, Tree tree) { return tree == selector ? end : original.rawEnd(unit, tree); }
  }
}

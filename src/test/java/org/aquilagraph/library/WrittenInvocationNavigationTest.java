package org.aquilagraph.library;

import static org.aquilagraph.testsupport.TestLocations.capturedAbsolute;
import static org.aquilagraph.testsupport.TestLocations.capturedPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.aquilagraph.identity.api.CompilerConfiguration;
import org.aquilagraph.identity.api.InputSnapshot;
import org.aquilagraph.identity.api.JavaRelease;
import org.aquilagraph.identity.api.SourceFile;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.api.AstCompletion;
import org.aquilagraph.source.api.AstProductionRequest;
import org.aquilagraph.source.api.AstProfile;
import org.aquilagraph.source.api.AstResult;
import org.aquilagraph.source.api.InvocationName;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.JavaTypeDeclarationIdentity;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxNodeKey;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxStructuralEdge;
import org.aquilagraph.source.api.SyntaxType;
import org.aquilagraph.source.retention.AstCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WrittenInvocationNavigationTest {
  private static final String DECLARATIONS = """
      class Calls {
        Calls f(Calls value) { return value; }
        Calls f() { return this; }
        <T> T select(T value) { return value; }
      """;
  private static final String OWNER = new JavaTypeDeclarationIdentity(Optional.empty(), "Calls").declarationKey();

  @TempDir Path directory;

  @Test
  void givenRepeatedNamesInNestedAndChainedCalls_whenSelectingPhysicalRanges_thenEachLeafLeadsToItsOwnCallAndSelectedOverload() {
    // Arrange
    var source = DECLARATIONS + "Calls run(Calls obj) { obj.f(obj.f()); return obj.f().f(); } }";
    var nested = source.indexOf("obj.f(obj.f())");
    var chain = source.indexOf("obj.f().f()");

    // Act
    var fresh = produce(source);
    var retained = AstCodec.decode(AstCodec.encode(fresh), fresh.identity());

    // Assert
    assertEquals(AstCompletion.COMPLETE, fresh.completion(), fresh.diagnostics().toString());
    assertEquals(fresh.identity(), retained.identity());
    for (var result : List.of(fresh, retained)) {
      var outer = select(result, nested + 4, "f", "f", nested, nested + 14);
      var inner = select(result, nested + 10, "f", "f", nested + 6, nested + 13);
      assertSame(inner, outer.requiredChild(SyntaxRole.ARGUMENT));
      assertEquals(Optional.of(OWNER + "#f(Calls)"), outer.requiredReference().symbolKey());
      assertEquals(Optional.of(OWNER + "#f()"), inner.requiredReference().symbolKey());
      var first = select(result, chain + 4, "f", "f", chain, chain + 7);
      var last = select(result, chain + 8, "f", "f", chain, chain + 11);
      assertSame(first, last.requiredChild(SyntaxRole.RECEIVER));
      assertEquals(Optional.of(OWNER + "#f()"), first.requiredReference().symbolKey());
      assertEquals(first.semanticReference(), last.semanticReference());
    }
    assertEquals(fresh.aggregate().rangeTuples(), retained.aggregate().rangeTuples());
    assertEquals(fresh.aggregate().structuralEdges(), retained.aggregate().structuralEdges());
  }

  @Test
  void givenExplicitTypeArgumentsEscapedNameAndTrivia_whenReadingCapturedSource_thenOnlyTheTerminalTokenOwnsTheInterpretedName() {
    // Arrange
    var rawName = "sel" + "\\" + "u0065ct";
    var expression = "obj.<String>" + rawName + " /* select */ (x)";
    var source = DECLARATIONS + "String run(Calls obj, String x) { return " + expression + "; } }";
    var start = source.indexOf(expression);

    // Act
    var fresh = produce(source);
    var decoded = AstCodec.decode(AstCodec.encode(fresh), fresh.identity());

    // Assert
    assertEquals(AstCompletion.COMPLETE, fresh.completion(), fresh.diagnostics().toString());
    for (var result : List.of(fresh, decoded)) {
      var call = select(result, start + "obj.<String>".length(), rawName, "select", start, start + expression.length());
      assertEquals(1, call.children(SyntaxRole.TYPE_ARGUMENT).size());
      assertEquals(1, call.children(SyntaxRole.ARGUMENT).size());
      assertEquals(Optional.of(OWNER + "#select(java.lang.Object)"), call.requiredReference().symbolKey());
    }
  }

  @Test
  void givenEscapedIdentifierWithIgnorableCharacterInFieldInitializer_whenSelectingUtf16Offsets_thenRawSpellingAndOwnerSurviveReadback() {
    // Arrange
    var prefix = DECLARATIONS + "/* " + Character.toString(0x10400) + " */\r\n  Calls saved = ";
    var qualifier = "this.\r\n      ";
    var rawName = "\\u0066\\u200c";
    var callText = qualifier + rawName + " /* f */ ()";
    var source = prefix + callText + "; }";

    // Act
    var fresh = produce(source);
    var decoded = AstCodec.decode(AstCodec.encode(fresh), fresh.identity());

    // Assert
    assertEquals(AstCompletion.COMPLETE, fresh.completion(), fresh.diagnostics().toString());
    assertEquals(fresh.identity(), decoded.identity());
    for (var result : List.of(fresh, decoded)) {
      var call = select(result, prefix.length() + qualifier.length(), rawName, "f", prefix.length(), prefix.length() + callText.length());
      var field = result.aggregate().executionSyntax(OWNER + "#field:saved").orElseThrow();
      assertSame(call, field.root().requiredChild(SyntaxRole.INITIALIZER));
      assertEquals(Optional.of(OWNER + "#f()"), call.requiredReference().symbolKey());
    }
  }

  @Test
  void givenUnresolvedMethodWithWrittenIdentifier_whenReadingPartialResult_thenTheNameStillSelectsItsOwningCall() {
    // Arrange
    var source = DECLARATIONS + "void run(Calls obj) { obj.absent(); } }";
    var start = source.indexOf("obj.absent()");

    // Act
    var fresh = produce(source);
    var decoded = AstCodec.decode(AstCodec.encode(fresh), fresh.identity());

    // Assert
    assertEquals(AstCompletion.INCOMPLETE, fresh.completion());
    assertEquals(fresh.qualification(), decoded.qualification());
    assertEquals(fresh.diagnostics(), decoded.diagnostics());
    for (var result : List.of(fresh, decoded)) {
      var call = select(result, start + 4, "absent", "absent", start, start + "obj.absent()".length());
      assertTrue(call.requiredReference().symbolKey().isEmpty());
    }
  }

  private AstResult produce(String source) {
    var file = SourceFile.fromContent(capturedPath(Path.of("Calls.java")), source);
    return produce(List.of(file));
  }

  @Test
  void givenIdenticalCallOffsetsInTwoFiles_whenSelectingByFileAndRange_thenEachNameResolvesToItsOwnMethod() {
    // Arrange
    var template = "class %s { void f() {} void run() { f(); } }";
    var names = List.of("A", "B");
    var files = names.stream().map(name -> SourceFile.fromContent(capturedPath(Path.of(name + ".java")), template.formatted(name))).toList();
    int start = files.getFirst().content().indexOf("f();");

    // Act
    var fresh = produce(files);
    var decoded = AstCodec.decode(AstCodec.encode(fresh), fresh.identity());

    // Assert
    assertEquals(AstCompletion.COMPLETE, fresh.completion());
    assertEquals(fresh.qualification(), decoded.qualification());
    for (var result : List.of(fresh, decoded)) {
      for (var name : names) {
        var call = select(result, name + ".java", start, "f", "f", start, start + 3);
        var owner = new JavaTypeDeclarationIdentity(Optional.empty(), name).declarationKey();
        assertEquals(Optional.of(owner + "#f()"), call.requiredReference().symbolKey());
      }
    }
  }

  private AstResult produce(List<SourceFile> files) {
    var input = InputSnapshot.fromSources(capturedAbsolute(directory), files);
    try (var library = AquilaGraph.open(ObservabilityConfiguration.disabled())) {
      return library.produceAst(new AstProductionRequest(input, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
          AstProfile.JAVA_SOURCE_MODULE_SERVICES)).result().orElseThrow();
    }
  }

  private static SyntaxNode select(AstResult result, int start, String raw, String spelling, int callStart, int callEnd) {
    return select(result, "Calls.java", start, raw, spelling, callStart, callEnd);
  }

  static SyntaxNode select(AstResult result, String path, int start, String raw, String spelling, int callStart, int callEnd) {
    var graph = result.aggregate();
    var file = result.snapshot().sourceFiles().stream().filter(source -> source.canonicalRelativePath().equals(path)).findFirst().orElseThrow();
    var range = new SourceSpan(file.sourceFileKey(), start, start + raw.length());
    var candidates = graph.rangeTuples().stream().filter(tuple -> tuple.range().equals(range)).toList();
    var edges = candidates.stream().flatMap(tuple -> graph.structuralEdges().stream().filter(edge -> edge.childKey().equals(tuple.nodeKey())
        && edge.role() == SyntaxRole.METHOD_NAME && edge.position() == 0)).toList();
    assertEquals(1, edges.size(), range.toString());
    SyntaxStructuralEdge edge = edges.getFirst();
    var call = graph.node(edge.parentKey()).orElseThrow();
    var leaf = graph.node(edge.childKey()).orElseThrow();
    assertEquals(SyntaxKind.INVOCATION, call.syntaxKind());
    assertEquals(new SourceSpan(file.sourceFileKey(), callStart, callEnd), call.origin().orElseThrow());
    assertEquals(new InvocationName.Verified(spelling, range), call.invocationName());
    assertEquals(List.of(leaf), call.children(SyntaxRole.METHOD_NAME));
    assertEquals(SyntaxKind.METHOD_NAME, leaf.syntaxKind());
    assertEquals(JavaSourceKind.IDENTIFIER, leaf.sourceKind());
    assertEquals(SyntaxNodeKey.from(file.sourceFileKey(), call.structuralPath().child(SyntaxRole.METHOD_NAME, 0),
        JavaSourceKind.IDENTIFIER).value(), leaf.nodeId());
    var origin = leaf.origin().orElseThrow();
    assertEquals(range, origin);
    assertEquals(raw, file.content().substring(Math.toIntExact(origin.startOffset()), Math.toIntExact(origin.endOffsetExclusive())));
    assertEquals(SyntaxType.NotApplicable.INSTANCE, leaf.type());
    assertTrue(leaf.children().isEmpty());
    assertTrue(leaf.semanticReference().isEmpty());
    return call;
  }
}

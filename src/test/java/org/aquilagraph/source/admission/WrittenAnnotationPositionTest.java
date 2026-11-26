package org.aquilagraph.source.admission;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.aquilagraph.frontend.internal.JavaFrontend;
import org.aquilagraph.frontend.internal.JavaSourceLoader;
import org.aquilagraph.identity.api.CapturedLocation;
import org.aquilagraph.identity.api.CapturedLocation.Syntax;
import org.aquilagraph.identity.api.CompilerConfiguration;
import org.aquilagraph.identity.api.InputSnapshot;
import org.aquilagraph.identity.api.JavaRelease;
import org.aquilagraph.identity.api.SourceFile;
import org.aquilagraph.source.api.AstProfile;
import org.aquilagraph.source.api.SourceOwnerPath;
import org.aquilagraph.source.api.SourceOwnerPath.Role;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxValue.ArrayCreation;
import org.junit.jupiter.api.Test;

class WrittenAnnotationPositionTest {
  @Test
  void givenGroupedDimensionsAndPatternComponents_whenCheckingEachOriginalPosition_thenOnlyItsPublishedSlotMatches() throws IOException {
    // Arrange
    var text = """
        import java.lang.annotation.ElementType;
        import java.lang.annotation.Target;
        @Target(ElementType.TYPE_USE) @interface A { int value(); }
        @Target(ElementType.TYPE_USE) @interface B { int value(); }
        record Pair(String a, String b) {}
        class Example {
          int[][][] array() { return new int @A(1) @B(1) [1][2] @A(1) [3]; }
          boolean pattern(Object o) { return o instanceof Pair(@A(1) String a, @A(1) String b); }
        }
        """;
    var file = SourceFile.fromContent(CapturedLocation.parse(Syntax.POSIX, "Example.java"), text);
    var snapshot = InputSnapshot.fromSources(CapturedLocation.parse(Syntax.POSIX, "/source"), List.of(file));
    var result = new JavaFrontend(new JavaSourceLoader()).produce(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25),
        AstProfile.JAVA_SOURCE_MODULE_SERVICES).result().orElseThrow();
    var aggregate = result.aggregate();
    var evidence = result.coverage().validationEvidence();
    var index = new CoverageContextIndex(evidence.writtenInventory(), evidence.attributedExpectations(), Optional.of(aggregate));
    var array = aggregate.nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.ARRAY_CREATION).findFirst().orElseThrow();
    var pattern = aggregate.nodes().stream().filter(node -> node.syntaxKind() == SyntaxKind.DECONSTRUCTION_PATTERN).findFirst().orElseThrow();
    var arrayOwner = aggregate.writtenSourceAssociation(array.nodeId()).orElseThrow().ownerPath();
    var patternOwner = aggregate.writtenSourceAssociation(pattern.nodeId()).orElseThrow().ownerPath();
    var dimensions = List.of(arrayOwner.child(Role.DIMENSION_ANNOTATION_GROUP, 0).child(Role.ANNOTATION, 0),
        arrayOwner.child(Role.DIMENSION_ANNOTATION_GROUP, 0).child(Role.ANNOTATION, 1),
        arrayOwner.child(Role.DIMENSION_ANNOTATION_GROUP, 2).child(Role.ANNOTATION, 0));
    var components = List.of(patternOwner.child(Role.NESTED_PATTERN, 0), patternOwner.child(Role.NESTED_PATTERN, 1));
    var wrongGrouping = SyntaxNode.source(array.sourceFileKey(), array.structuralPath(), array.sourceKind(), array.syntaxKind(), array.type(),
        new ArrayCreation(true, false, List.of(1, 1, 1)), array.children(), array.semanticReference(), array.origin().orElseThrow());

    // Act
    var arrayMatches = matches(index, array, SyntaxRole.ANNOTATION, dimensions);
    var patternMatches = matches(index, pattern, SyntaxRole.PATTERN_COMPONENT, components);
    var contradictoryCounts = matches(index, wrongGrouping, SyntaxRole.ANNOTATION, dimensions);

    // Assert
    assertEquals(List.of(List.of(true, false, false), List.of(false, true, false), List.of(false, false, true)), arrayMatches);
    assertEquals(List.of(List.of(true, false), List.of(false, true)), patternMatches);
    assertEquals(List.of(List.of(false, false, false), List.of(false, false, false), List.of(false, false, false)), contradictoryCounts);
  }

  private static List<List<Boolean>> matches(CoverageContextIndex index, SyntaxNode parent, SyntaxRole role, List<SourceOwnerPath> originals) {
    return parent.children(role).stream().map(node -> originals.stream()
        .map(original -> index.originalParent(node, original, Map.of(node.nodeId(), parent)).isPresent()).toList()).toList();
  }
}

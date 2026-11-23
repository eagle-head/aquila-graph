package org.aquilagraph.source.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.aquilagraph.frontend.JavaFrontends;
import org.aquilagraph.identity.api.CanonicalValueReader;
import org.aquilagraph.identity.api.CanonicalValueWriter;
import org.aquilagraph.identity.api.CapturedLocation;
import org.aquilagraph.identity.api.CapturedLocation.Syntax;
import org.aquilagraph.identity.api.CompilerConfiguration;
import org.aquilagraph.identity.api.InputSnapshot;
import org.aquilagraph.identity.api.JavaRelease;
import org.aquilagraph.identity.api.SourceFile;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.api.AstCompletion;
import org.aquilagraph.source.api.AstProductionRequest;
import org.aquilagraph.source.api.AstProfile;
import org.aquilagraph.source.api.SourceContext.Address;
import org.aquilagraph.source.api.SourceContext.Partition;
import org.aquilagraph.source.api.SourceOwnerPath;
import org.aquilagraph.source.api.SourceOwnerPath.Role;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxStructuralPath;
import org.aquilagraph.source.retention.AstCodec;
import org.junit.jupiter.api.Test;

class RetainedLocationTest {
  private static final String REFERENCE = "source-location-reference";

  @Test
  void givenDistinctObjectsForEqualLocations_whenRetained_thenReferencesSelectTheEarlierCompletedValues() {
    // Arrange
    var address = address();
    var span = new SourceSpan("first", 4, 8);
    var syntax = syntaxPath(0);
    var copy = address();
    var originals = List.of(address, span, syntax);
    var copies = List.of(copy.ownerPath(), copy, new SourceSpan("first", 4, 8), syntaxPath(0));
    var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
    var encoder = new RetainedValueCodec(false);

    // Act
    originals.forEach(value -> encoder.write(writer, value));
    copies.forEach(value -> encoder.write(writer, value));
    var bytes = writer.toByteArray();
    var wire = reader(bytes);
    var decoder = new RetainedValueCodec(false);
    var restoredAddress = decoder.read(wire, Address.class);
    var restoredSpan = decoder.read(wire, SourceSpan.class);
    var restoredSyntax = decoder.read(wire, SyntaxStructuralPath.class);

    // Assert
    assertNotSame(address, copy);
    assertNotSame(address.ownerPath(), copy.ownerPath());
    assertNotSame(span, copies.get(2));
    assertNotSame(syntax, copies.get(3));
    assertEquals(originals, List.of(restoredAddress, restoredSpan, restoredSyntax));
    for (int slot = 0; slot < 4; slot++) {
      assertEquals(REFERENCE, wire.text());
      assertEquals(slot, wire.integer());
    }
    wire.requireFinished();
    var readback = reader(bytes);
    var actual = new RetainedValueCodec(false);
    var firstAddress = actual.read(readback, Address.class);
    var firstSpan = actual.read(readback, SourceSpan.class);
    var firstSyntax = actual.read(readback, SyntaxStructuralPath.class);
    assertSame(firstAddress.ownerPath(), actual.read(readback, SourceOwnerPath.class));
    assertSame(firstAddress, actual.read(readback, Address.class));
    assertSame(firstSpan, actual.read(readback, SourceSpan.class));
    assertSame(firstSyntax, actual.read(readback, SyntaxStructuralPath.class));
    readback.requireFinished();
  }

  @Test
  void givenEqualLocations_whenCanonicallyEmitted_thenEachValueRetainsItsCompleteLiteralFrame() {
    // Arrange
    var locations = List.of(address(), new SourceSpan("first", 4, 8), syntaxPath(0), address().ownerPath());
    var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
    var expected = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
    var encoder = new RetainedValueCodec(true);

    // Act
    for (int pass = 0; pass < 2; pass++) {
      for (var value : locations) {
        encoder.write(writer, value);
        new RetainedValueCodec(false).write(expected, value);
      }
    }

    // Assert
    assertArrayEquals(expected.toByteArray(), writer.toByteArray());
  }

  @Test
  void givenDifferentFilesOffsetsAndOwnerSlots_whenReadBack_thenEveryLocationPreservesItsDistinctValue() {
    // Arrange
    var initial = address();
    var otherPath = SourceOwnerPath.root().child(Role.ARGUMENT, 1);
    var values = List.of(initial, new Address("second", Partition.TREE, initial.ownerPath(), "tree", 0),
        new Address("first", Partition.TREE, otherPath, "tree", 0), new Address("first", Partition.TREE, initial.ownerPath(), "tree", 1),
        syntaxPath(0), syntaxPath(1), new SourceSpan("first", 4, 8), new SourceSpan("first", 5, 8), new SourceSpan("first", 4, 9),
        new SourceSpan("second", 4, 8));
    var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);

    // Act
    new RetainedValueCodec(false).write(writer, values);
    var input = reader(writer.toByteArray());
    var result = new RetainedValueCodec(false).read(input);

    // Assert
    assertEquals(values, result);
    input.requireFinished();
  }

  @Test
  void givenNegativeOrFutureLocationSlots_whenReadAfterOneDefinition_thenEachReferenceIsRefused() {
    // Arrange
    var span = new SourceSpan("first", 4, 8);
    for (int slot : List.of(-1, 1)) {
      var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
      new RetainedValueCodec(false).write(writer, span);
      writer.text(REFERENCE);
      writer.integer(slot);
      var input = reader(writer.toByteArray());
      var decoder = new RetainedValueCodec(false);
      var defined = decoder.read(input, SourceSpan.class);

      // Act
      var failure = assertThrows(IllegalArgumentException.class, () -> decoder.read(input, SourceSpan.class));

      // Assert
      assertEquals(span, defined);
      assertEquals("Source location reference requires an earlier complete location", failure.getMessage());
    }
  }

  @Test
  void givenAValidSpanSlotInAnOwnerPathField_whenDecoded_thenTheFieldRejectsTheWrongLocationType() {
    // Arrange
    var writer = new CanonicalValueWriter(AstCodec.FORMAT_VERSION);
    var encoder = new RetainedValueCodec(false);
    encoder.write(writer, new SourceSpan("first", 4, 8));
    writer.text("source-context/address");
    writer.count(5);
    writer.text("sourceFileKey");
    encoder.write(writer, "first");
    writer.text("partition");
    encoder.write(writer, Partition.TREE);
    writer.text("ownerPath");
    writer.text(REFERENCE);
    writer.integer(0);
    writer.text("role");
    encoder.write(writer, "tree");
    writer.text("ordinal");
    encoder.write(writer, 0);
    var input = reader(writer.toByteArray());
    var decoder = new RetainedValueCodec(false);
    decoder.read(input, SourceSpan.class);

    // Act
    var failure = assertThrows(ClassCastException.class, () -> decoder.read(input, Address.class));

    // Assert
    assertEquals("Wrong retained value type: source-context/address/ownerPath", failure.getMessage());
  }

  @Test
  void givenAnOriginalMethodSelector_whenItsAstIsReadmitted_thenItsNameAndProvenanceShareTheExactCapturedRange() {
    // Arrange
    var source = "final class Calls { void ping() {} void use() { ping(); } }";
    var file = SourceFile.fromContent(CapturedLocation.parse(Syntax.POSIX, "Calls.java"), source);
    var snapshot = InputSnapshot.fromSources(CapturedLocation.parse(Syntax.POSIX, "/captured"), List.of(file));
    var request = new AstProductionRequest(snapshot, CompilerConfiguration.forRelease(JavaRelease.JAVA_25), AstProfile.JAVA_SOURCE_MODULE_SERVICES);
    var produced = JavaFrontends.standard().produce(request).result().orElseThrow();
    var start = source.indexOf("ping();");
    var expected = new SourceSpan(file.sourceFileKey(), start, start + "ping".length());

    // Act
    var decoded = AstCodec.decode(AstCodec.encode(produced), produced.identity());
    var names = decoded.aggregate().rangeTuples().stream().filter(tuple -> tuple.range().equals(expected)).toList();

    // Assert
    assertEquals(AstCompletion.COMPLETE, decoded.completion());
    assertEquals(produced.identity(), decoded.identity());
    assertEquals(1, names.size());
    var name = decoded.aggregate().node(names.getFirst().nodeKey()).orElseThrow();
    var association = decoded.aggregate().writtenSourceAssociation(name.nodeId()).orElseThrow();
    var nameRange = name.origin().orElseThrow();
    assertEquals(expected, nameRange);
    assertSame(nameRange, association.origin().orElseThrow());
    assertSame(nameRange, association.methodSelector().orElseThrow().selectorRange());
  }

  private static Address address() {
    return new Address("first", Partition.TREE, SourceOwnerPath.root().child(Role.ARGUMENT, 0), "tree", 0);
  }

  private static SyntaxStructuralPath syntaxPath(int position) {
    return SyntaxStructuralPath.sourceFileRoot().child(SyntaxRole.ARGUMENT, position);
  }

  private static CanonicalValueReader reader(byte[] bytes) {
    return new CanonicalValueReader(bytes, AstCodec.FORMAT_VERSION);
  }
}

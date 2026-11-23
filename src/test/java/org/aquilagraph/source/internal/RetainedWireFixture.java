package org.aquilagraph.source.internal;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.aquilagraph.identity.api.CanonicalValueReader;
import org.aquilagraph.identity.api.CanonicalValueWriter;
import org.aquilagraph.source.api.AstResult;
import org.aquilagraph.source.internal.AstValueSchema.Container;
import org.aquilagraph.source.internal.AstValueSchema.Fields;
import org.aquilagraph.source.internal.AstValueSchema.Scalar;
import org.aquilagraph.source.retention.AstCodec;

/** Expands retained locations to independent literal frames before a control edits their values. */
public final class RetainedWireFixture {
  private static final Set<String> LOCATIONS = Set.of("source-span", "source-owner-path", "syntax-structural-path", "source-context/address");

  private final byte[] input;
  private final CanonicalValueReader reader;
  private final List<byte[]> locations = new ArrayList<>();

  private RetainedWireFixture(byte[] input, String version) {
    this.input = input;
    reader = new CanonicalValueReader(input, version);
  }

  public static byte[] expandedPayload(AstResult result) {
    return expandedPayload(AstCodec.encode(result));
  }

  static byte[] expandedPayload(byte[] bytes) {
    var fixture = new RetainedWireFixture(bytes, AstCodec.FORMAT_VERSION);
    var output = new ByteArrayOutputStream();
    fixture.reader.text();
    fixture.reader.text();
    fixture.reader.text();
    fixture.copyFrom(0, output);
    fixture.expand(output);
    fixture.expand(output);
    fixture.reader.requireFinished();
    return output.toByteArray();
  }

  static byte[] expandedFrame(Object value) {
    var writer = new CanonicalValueWriter("");
    new RetainedValueCodec(false).write(writer, value);
    var framed = expandedValue(writer.toByteArray(), "");
    return Arrays.copyOfRange(framed, Integer.BYTES, framed.length);
  }

  static byte[] expandedValue(byte[] framedValue, String version) {
    var fixture = new RetainedWireFixture(framedValue, version);
    var output = new ByteArrayOutputStream();
    fixture.copyFrom(0, output);
    fixture.expand(output);
    fixture.reader.requireFinished();
    return output.toByteArray();
  }

  private void expand(ByteArrayOutputStream output) {
    int start = position();
    var tag = reader.text();
    if (tag.equals("source-location-reference")) {
      output.writeBytes(locations.get(reader.integer()));
      return;
    }
    if (tag.equals(AstValueSchema.OCCURRENCE_REFERENCE)) {
      reader.integer();
      copyFrom(start, output);
      return;
    }
    switch (AstValueSchema.tag(tag)) {
      case Scalar scalar -> {
        scalar.read().apply(reader);
        copyFrom(start, output);
      }
      case Container container -> {
        int count = switch (container) {
          case ABSENT -> 0;
          case PRESENT -> 1;
          case LIST, SET -> reader.count();
        };
        copyFrom(start, output);
        for (int index = 0; index < count; index++) {
          expand(output);
        }
      }
      case Fields fields -> {
        if (fields.occurrence()) {
          reader.integer();
        }
        int count = reader.count();
        boolean location = LOCATIONS.contains(tag);
        var record = location ? new ByteArrayOutputStream() : output;
        copyFrom(start, record);
        for (int index = 0; index < count; index++) {
          int fieldStart = position();
          reader.text();
          copyFrom(fieldStart, record);
          expand(record);
        }
        if (location) {
          var frame = record.toByteArray();
          locations.add(frame);
          output.writeBytes(frame);
        }
      }
    }
  }

  private int position() {
    return input.length - reader.remaining();
  }

  private void copyFrom(int start, ByteArrayOutputStream output) {
    output.write(input, start, position() - start);
  }
}

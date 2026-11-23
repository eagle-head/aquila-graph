package org.aquilagraph.source.internal;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.function.UnaryOperator;
import org.aquilagraph.identity.api.AstIdentity;
import org.aquilagraph.source.internal.AstValueSchema.Fields;
import org.aquilagraph.identity.api.CanonicalValueWriter;
import org.aquilagraph.source.admission.CopiedAstValues;
import org.aquilagraph.source.api.AstResult;
import org.aquilagraph.source.api.LanguageFeatureCoverageResult;
import org.aquilagraph.source.retention.AstCodec;

/** Supplies retained aggregate frames independently of aggregate admission. */
final class RetainedSourceFixture {
  private RetainedSourceFixture() {
  }

  static byte[] payloadWithAggregate(AstResult result, CopiedAstValues aggregate) {
    return payloadWithAggregate(result, aggregate, result.coverage());
  }

  static byte[] payloadWithAggregate(AstResult result, CopiedAstValues aggregate, LanguageFeatureCoverageResult coverage) {
    return envelope(result, aggregate, coverage, result.identity());
  }

  static ExactEnvelope exactEnvelope(AstResult result, CopiedAstValues aggregate) throws NoSuchAlgorithmException {
    return exactEnvelope(result, aggregate, result.coverage());
  }

  static ExactEnvelope exactEnvelope(AstResult result, CopiedAstValues aggregate, LanguageFeatureCoverageResult coverage)
      throws NoSuchAlgorithmException {
    return exactEnvelope(result, aggregate, coverage, UnaryOperator.identity(), UnaryOperator.identity());
  }

  static ExactEnvelope exactEnvelope(AstResult result, UnaryOperator<byte[]> change) throws NoSuchAlgorithmException {
    return exactEnvelope(result, SourceValueCapture.capture(result.aggregate()), result.coverage(), change,
        bytes -> change.apply(RetainedWireFixture.expandedPayload(bytes)));
  }

  private static ExactEnvelope exactEnvelope(AstResult result, CopiedAstValues aggregate, LanguageFeatureCoverageResult coverage,
      UnaryOperator<byte[]> changeCanonical, UnaryOperator<byte[]> changeRetained)
      throws NoSuchAlgorithmException {
    var original = result.identity();
    var canonical = new CanonicalValueWriter("canonical-java-source/1");
    canonical.text(original.sourceModelVersion());
    canonical.text(result.profile().version());
    canonical.text(original.semanticProductionRevision());
    writeInput(canonical, new RetainedValueCodec(true), result, aggregate, coverage, true);
    var digest = MessageDigest.getInstance("SHA-256").digest(changeCanonical.apply(canonical.toByteArray()));
    var identity = AstIdentity.fromContent(original.softwareSignature(), original.sourceModelVersion(), original.astProfileVersion(),
        original.semanticProductionRevision(), "ast-content:" + HexFormat.of().formatHex(digest));
    return new ExactEnvelope(identity, changeRetained.apply(envelope(result, aggregate, coverage, identity)));
  }

  record ExactEnvelope(AstIdentity identity, byte[] bytes) {
    AstResult decode() {
      return AstCodec.decode(bytes, identity);
    }
  }

  private static byte[] envelope(AstResult result, CopiedAstValues aggregate, LanguageFeatureCoverageResult coverage, AstIdentity identity) {
    var writer = new CanonicalValueWriter(identity.sourceModelVersion());
    var codec = new RetainedValueCodec(false);
    writer.text(result.profile().version());
    writer.text(result.identity().semanticProductionRevision());
    writer.text(result.completion().name());
    codec.write(writer, identity);
    writeInput(writer, codec, result, aggregate, coverage, false);
    return writer.toByteArray();
  }

  private static void writeInput(CanonicalValueWriter writer, RetainedValueCodec codec, AstResult result, CopiedAstValues aggregate,
      LanguageFeatureCoverageResult coverage, boolean canonical) {
    var input = SourceValueCapture.capture(result);
    var shape = (Fields) AstValueSchema.shape(input);
    var components = shape.components(input, canonical);
    writer.text(shape.tag());
    writer.count(components.size());
    for (var index = 0; index < components.size(); index++) {
      var field = components.get(index).name();
      writer.text(field);
      if (field.equals("aggregate")) {
        writer.text("optional/present");
        writer.text("source-aggregate");
        writer.count(1);
        writer.text("copiedValues");
        codec.write(writer, aggregate);
      } else {
        codec.write(writer, field.equals("languageFeatureCoverageResult") ? coverage : components.get(index).value());
      }
    }
  }
}

package org.aquilagraph.source.api;

import java.util.Objects;
import org.aquilagraph.identity.api.SourceSpan;

/**
 * Original parsed selector carrying a written method identifier. Its full range can extend over the receiver and explicit type arguments.
 *
 * @param selectorKind
 *          original selector tree category
 * @param selectorRange
 *          complete physical range of that selector
 */
public record MethodSelectorEvidence(JavaSourceKind selectorKind, SourceSpan selectorRange) {
  /**
   * Requires a nonempty source selector capable of carrying a method identifier.
   *
   * @throws IllegalArgumentException
   *           if the range is empty or the selector has another tree category
   */
  public MethodSelectorEvidence {
    Objects.requireNonNull(selectorRange, "selectorRange");
    if ((selectorKind != JavaSourceKind.IDENTIFIER && selectorKind != JavaSourceKind.MEMBER_SELECT) || selectorRange.length() == 0) {
      throw new IllegalArgumentException("A written method name requires a nonempty identifier or member selector");
    }
  }
}

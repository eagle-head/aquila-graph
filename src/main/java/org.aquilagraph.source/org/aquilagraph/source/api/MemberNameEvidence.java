package org.aquilagraph.source.api;

import java.util.Objects;
import java.util.Optional;
import org.aquilagraph.identity.api.SourceSpan;

/**
 * Interpreted identifier and independently corroborated terminal range of a member selection.
 *
 * @param spelling
 *          interpreted identifier when known
 * @param origin
 *          physical bounds when corroborated
 */
public record MemberNameEvidence(Optional<String> spelling, Optional<SourceSpan> origin) {
  /** Requires a valid spelling for a located token. */
  public MemberNameEvidence {
    SyntaxValueSupport.requireOptionalIdentifier(spelling);
    if (Objects.requireNonNull(origin, "origin").filter(range -> range.length() == 0 || spelling.isEmpty()).isPresent()) {
      throw new IllegalArgumentException("A located member name requires an identifier and nonempty range");
    }
  }
}

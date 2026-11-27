package org.aquilagraph.source.api;

import java.util.Objects;
import java.util.Optional;
import org.aquilagraph.identity.api.SourceSpan;

/**
 * One original grammatical keyword encounter before attribution.
 * 
 * @param keyword
 *          justified parsed spelling when available
 * @param origin
 *          original raw token endpoints when corroborated
 */
public record ModifierEncounter(Optional<JavaDeclarationModifier> keyword, Optional<SourceSpan> origin) {
  /** Requires a known spelling and nonempty physical bounds for a located keyword. */
  public ModifierEncounter {
    Objects.requireNonNull(keyword, "keyword");
    Objects.requireNonNull(origin, "origin");
    if (origin.isPresent() && (keyword.isEmpty() || origin.orElseThrow().length() == 0)) {
      throw new IllegalArgumentException("A located modifier requires its spelling and physical bounds");
    }
  }
}

package org.aquilagraph.source.api;

import java.util.Objects;
import java.util.Optional;
import org.aquilagraph.identity.api.SourceSpan;

/**
 * Spelling and physical location available for a grammatical declaration-name slot.
 *
 * @param role
 *          grammatical role on the retained owner
 * @param spelling
 *          interpreted identifier, when available
 * @param origin
 *          physical identifier bounds, when established
 */
public record DeclarationNameEvidence(SyntaxRole role, Optional<String> spelling, Optional<SourceSpan> origin) {
  /** Requires a declaration slot and a justified spelling for located evidence. */
  public DeclarationNameEvidence {
    Objects.requireNonNull(spelling, "spelling");
    Objects.requireNonNull(origin, "origin");
    if ((role != SyntaxRole.EXECUTABLE_NAME && role != SyntaxRole.PARAMETER_NAME)
        || spelling.filter(name -> !SyntaxValue.WrittenIdentifier.isIdentifier(name)).isPresent()
        || origin.filter(range -> spelling.isEmpty() || range.length() == 0).isPresent()) {
      throw new IllegalArgumentException("Invalid declaration name evidence");
    }
  }
}

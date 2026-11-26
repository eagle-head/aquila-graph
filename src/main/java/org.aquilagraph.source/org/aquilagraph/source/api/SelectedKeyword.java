package org.aquilagraph.source.api;

import java.util.Optional;

/** Original terminal keyword of a class literal or qualified receiver. */
public enum SelectedKeyword {
  /** Class literal. */
  CLASS,
  /** Qualified current receiver. */
  THIS,
  /** Qualified superclass receiver. */
  SUPER;

  /**
   * Recognizes the interpreted terminal word of a parsed selection.
   *
   * @param spelling
   *          interpreted terminal
   * @return the selected keyword when applicable
   */
  public static Optional<SelectedKeyword> fromSpelling(String spelling) {
    return switch (spelling) {
      case "class" -> Optional.of(CLASS);
      case "this" -> Optional.of(THIS);
      case "super" -> Optional.of(SUPER);
      default -> Optional.empty();
    };
  }

  /**
   * Identifies a qualifier belonging to the type grammar.
   *
   * @param referenceQualifier
   *          whether the selection directly qualifies a member reference
   * @return whether nested names use the type grammar
   */
  public boolean hasTypeOnlyQualifier(boolean referenceQualifier) {
    return this == CLASS || (this == SUPER && referenceQualifier);
  }
}

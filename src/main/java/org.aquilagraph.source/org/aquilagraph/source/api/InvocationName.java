package org.aquilagraph.source.api;

import java.util.Objects;
import java.util.Optional;
import org.aquilagraph.identity.api.SourceSpan;

/** Written method identifier of a call, independently of executable selection. */
public sealed interface InvocationName {
  /**
   * Returns the interpreted identifier when it is known.
   *
   * @return the written spelling after Java lexical translation
   */
  default Optional<String> knownSpelling() {
    return switch (this) {
      case Verified name -> Optional.of(name.spelling());
      case Unlocated name -> Optional.of(name.spelling());
      case Unknown ignored -> Optional.empty();
      case Inapplicable ignored -> Optional.empty();
    };
  }

  /**
   * Identifier derived from a corroborated name leaf.
   *
   * @param spelling
   *          interpreted Java identifier
   * @param origin
   *          physical token span in the captured file
   */
  record Verified(String spelling, SourceSpan origin) implements InvocationName {
    /** Requires the interpreted spelling and nonempty physical range. */
    public Verified {
      SyntaxValueSupport.requireWrittenIdentifier(spelling);
      if (Objects.requireNonNull(origin, "origin").length() == 0) {
        throw new IllegalArgumentException("A verified method name requires a nonempty token range");
      }
    }
  }

  /**
   * Identifier known from the original selector without a corroborated range.
   *
   * @param spelling
   *          interpreted Java identifier
   */
  record Unlocated(String spelling) implements InvocationName {
    /** Requires the independently known spelling. */
    public Unlocated {
      SyntaxValueSupport.requireWrittenIdentifier(spelling);
    }
  }

  /** A named invocation whose selector spelling could not be recovered. */
  enum Unknown implements InvocationName {
    /** Unknown written identifier. */
    INSTANCE
  }

  /** A construction with no written method-name slot. */
  enum Inapplicable implements InvocationName {
    /** No applicable identifier. */
    INSTANCE
  }
}

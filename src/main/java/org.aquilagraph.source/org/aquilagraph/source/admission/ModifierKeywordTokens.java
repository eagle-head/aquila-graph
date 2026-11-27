package org.aquilagraph.source.admission;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.api.JavaDeclarationModifier;
import org.aquilagraph.source.api.ModifierEncounter;

/** Reads the written keywords in an original modifier tree, excluding its annotation subtrees. */
public final class ModifierKeywordTokens {
  private ModifierKeywordTokens() {
  }

  /**
   * Retains the grammatical count when only unordered parsed flags are available. A single flag also establishes its spelling.
   *
   * @param flags
   *          distinct parsed flags of the written declaration
   * @return unlocated encounters without an invented source order
   */
  public static List<ModifierEncounter> unlocated(List<JavaDeclarationModifier> flags) {
    var spelling = flags.size() == 1 ? Optional.of(flags.getFirst()) : Optional.<JavaDeclarationModifier>empty();
    return Collections.nCopies(flags.size(), new ModifierEncounter(spelling, Optional.empty()));
  }

  /**
   * Collects grammatical encounters in source order. A recovered keyword keeps its position even when the original lexical view cannot
   * corroborate its complete physical token.
   * 
   * @param tokens
   *          original file tokenization
   * @param header
   *          extent of the original modifiers tree
   * @param annotations
   *          physical extents of modifier annotations
   * @return ordered keyword occurrences with their corroborated UTF-16 endpoints when available
   */
  public static List<ModifierEncounter> encounters(JavaSourceTokens tokens, SourceSpan header, List<SourceSpan> annotations) {
    var original = scan(tokens, header, annotations);
    var recovery = tokens.recovery();
    if (recovery.isEmpty()) {
      return original;
    }
    var physical = Set.copyOf(original);
    return scan(recovery.orElseThrow(), header, annotations).stream()
        .map(slot -> physical.contains(slot) ? slot : new ModifierEncounter(slot.keyword(), Optional.empty())).toList();
  }

  private static List<ModifierEncounter> scan(JavaSourceTokens tokens, SourceSpan header, List<SourceSpan> annotations) {
    var sequence = tokens.within(header.startOffset(), header.endOffsetExclusive());
    var result = new ArrayList<ModifierEncounter>();
    var next = 0;
    while (next < sequence.size()) {
      var token = sequence.get(next);
      next++;
      if (annotations.stream().anyMatch(span -> span.startOffset() <= token.start() && token.start() < span.endOffsetExclusive())) {
        continue;
      }
      var spelling = token.meaning();
      var end = token.end();
      if ("non".equals(spelling) && next + 1 < sequence.size()) {
        var dash = sequence.get(next);
        var sealed = sequence.get(next + 1);
        if (dash.start() == end && "-".equals(dash.meaning()) && sealed.start() == dash.end() && "sealed".equals(sealed.meaning())) {
          spelling = "non-sealed";
          end = sealed.end();
          next += 2;
        }
      }
      var keyword = JavaDeclarationModifier.fromSpelling(spelling);
      if (keyword.isPresent()) {
        result.add(new ModifierEncounter(keyword, Optional.of(new SourceSpan(header.sourceFileKey(), token.start(), end))));
      }
    }
    return List.copyOf(result);
  }
}

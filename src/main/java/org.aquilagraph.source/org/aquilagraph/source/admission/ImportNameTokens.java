package org.aquilagraph.source.admission;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.admission.JavaSourceTokens.Kind;
import org.aquilagraph.source.admission.JavaSourceTokens.Token;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxValue.ImportDeclaration;
import org.aquilagraph.source.api.SyntaxValue.ImportIdentifier;

/** Physical identifier slots in the grammar of one captured import declaration. */
public final class ImportNameTokens {
  private static final List<ImportDeclaration> IMPORT_FORMS = List.of(new ImportDeclaration(false, false, false),
      new ImportDeclaration(false, false, true), new ImportDeclaration(true, false, false), new ImportDeclaration(true, false, true),
      new ImportDeclaration(false, true, false));
  private final String sourceFile;
  private final List<Token> components;

  private ImportNameTokens(String file, List<Token> names) {
    sourceFile = file;
    components = List.copyOf(names);
  }

  /**
   * Locates the named target between the import introducer and its terminator.
   *
   * @param tokens
   *          translated tokens of the captured source
   * @param owner
   *          complete physical import declaration
   * @param form
   *          parsed source flags
   * @return the written identifiers in source order when the grammar agrees
   */
  private static Optional<ImportNameTokens> locate(JavaSourceTokens tokens, SourceSpan owner, ImportDeclaration form) {
    var written = tokens.within(owner.startOffset(), owner.endOffsetExclusive());
    // A seemingly complete strict layout can hide components inside trivia that javac recovers differently.
    if (tokens.recovery().filter(view -> !written.equals(view.within(owner.startOffset(), owner.endOffsetExclusive()))).isPresent()) {
      return Optional.empty();
    }
    if (written.isEmpty() || !"import".equals(written.getFirst().meaning()) || written.getFirst().start() != owner.startOffset()
        || !";".equals(written.getLast().meaning()) || written.getLast().end() != owner.endOffsetExclusive()) {
      return Optional.empty();
    }
    int start = 1;
    int end = written.size() - 1;
    if (form.moduleImport() || form.staticImport()) {
      if (start >= end || !(form.moduleImport() ? "module" : "static").equals(written.get(start).meaning())) {
        return Optional.empty();
      }
      start++;
    }
    if (form.onDemand()) {
      if (end - start < 3 || !"*".equals(written.get(end - 1).meaning()) || !".".equals(written.get(end - 2).meaning())) {
        return Optional.empty();
      }
      end -= 2;
    }
    return parseComponents(owner.sourceFileKey(), written, start, end);
  }

  private static Optional<ImportNameTokens> parseComponents(String file, List<Token> written, int start, int end) {
    if (start >= end || (end - start) % 2 == 0) {
      return Optional.empty();
    }
    var names = new ArrayList<Token>();
    for (int index = start; index < end; index += 2) {
      var token = written.get(index);
      if (token.kind() != Kind.IDENTIFIER || (index > start && !".".equals(written.get(index - 1).meaning()))) {
        return Optional.empty();
      }
      names.add(token);
    }
    return Optional.of(new ImportNameTokens(file, names));
  }

  private static Optional<ImportNameTokens> withinName(JavaSourceTokens tokens, SourceSpan extent) {
    var anchored = tokens.forParsedRange(extent);
    var written = anchored.all();
    if (written.isEmpty() || written.getFirst().start() != extent.startOffset() || written.getLast().end() != extent.endOffsetExclusive()
        || anchored.recovery().filter(view -> !written.equals(view.all())).isPresent()) {
      return Optional.empty();
    }
    return parseComponents(extent.sourceFileKey(), written, 0, written.size());
  }

  /**
   * Identifies the outer named target from the original import grammar.
   *
   * @param tokens
   *          tokens anchored at the original declaration
   * @param owner
   *          parsed declaration extent
   * @param form
   *          original import flags
   * @return position from which the parsed prefix chain can be followed
   */
  public static NamePosition target(JavaSourceTokens tokens, SourceSpan owner, ImportDeclaration form) {
    var layout = locate(tokens, owner, form);
    var recovered = tokens.recovery().flatMap(view -> locate(view, owner, form));
    int last = layout.or(() -> recovered).map(ImportNameTokens::size).orElse(0) - 1;
    return new NamePosition(layout, recovered, last);
  }

  /** Position on the original qualifier chain, with separate physical and recovered lexical evidence. */
  public static final class NamePosition {
    private final Optional<ImportNameTokens> physicalLayout;
    private final Optional<ImportNameTokens> recoveredLayout;
    private final int componentIndex;

    private NamePosition(Optional<ImportNameTokens> physical, Optional<ImportNameTokens> recovered, int index) {
      physicalLayout = physical;
      recoveredLayout = recovered;
      componentIndex = index;
    }

    /**
     * Uses the nearest intact parsed subtree as a lexical anchor for all of its descendants.
     *
     * @param tokens
     *          original physical tokens
     * @param original
     *          optional independent extent for this parsed subtree
     * @return lexical evidence for this position and its prefixes
     */
    public NamePosition within(JavaSourceTokens tokens, Optional<SourceSpan> original) {
      if (physicalLayout.isPresent()) {
        return this;
      }
      var local = corroboratedExtent(tokens, componentIndex).or(() -> original).or(() -> recoveredExtent(componentIndex))
          .flatMap(span -> withinName(tokens, span));
      return local.filter(parts -> recoveredLayout.isEmpty() || parts.size() == componentIndex + 1)
          .map(parts -> new NamePosition(local, recoveredLayout, parts.size() - 1)).orElse(this);
    }

    /**
     * Follows the next original qualifier.
     *
     * @return position of its immediate prefix
     */
    public NamePosition prefix() {
      return new NamePosition(physicalLayout, recoveredLayout, componentIndex - 1);
    }

    /**
     * Corroborates the physical subtree and its terminal independently.
     *
     * @param tokens
     *          physical source tokens
     * @param original
     *          optional original subtree extent
     * @param qualified
     *          whether the tree is a member selection
     * @param qualifier
     *          optional original qualifier extent
     * @return available physical interval and terminal evidence
     */
    public Optional<Slot> physicalSlot(JavaSourceTokens tokens, Optional<SourceSpan> original, boolean qualified,
        Optional<SourceSpan> qualifier) {
      if (physicalLayout.isPresent()) {
        return slot(tokens, physicalLayout, componentIndex, original, qualified, qualifier);
      }
      // The parsed qualifier chain can bound a partial composite even when its terminal has no verified physical identifier.
      var extent = corroboratedExtent(tokens, componentIndex).or(() -> original).or(() -> recoveredExtent(componentIndex));
      var prefixExtent = qualifier.or(() -> recoveredExtent(componentIndex - 1));
      return slot(tokens, Optional.empty(), -1, extent, qualified, prefixExtent);
    }

    private Optional<SourceSpan> corroboratedExtent(JavaSourceTokens tokens, int index) {
      return recoveredLayout.filter(parts -> index >= 0 && index < parts.size())
          .filter(parts -> parts.observedBoundary(tokens, 0) && parts.observedBoundary(tokens, index)).map(parts -> parts.extent(index));
    }

    private Optional<SourceSpan> recoveredExtent(int index) {
      return recoveredLayout.filter(parts -> index >= 0 && index < parts.size()).map(parts -> parts.extent(index));
    }

    Optional<SourceSpan> firstComponent() {
      return physicalLayout.map(parts -> parts.extent(0));
    }

    Optional<Token> parsedTerminal(JavaSourceTokens tokens, Optional<SourceSpan> original, boolean qualified,
        Optional<SourceSpan> qualifier, Optional<Slot> physical) {
      if (recoveredLayout.isPresent()) {
        return slot(tokens, recoveredLayout, componentIndex, original, qualified, qualifier).flatMap(Slot::terminal);
      }
      return tokens.recovery().flatMap(view -> slot(view, Optional.empty(), -1, original, qualified, qualifier)).flatMap(Slot::terminal)
          .or(() -> physical.flatMap(Slot::terminal));
    }
  }

  private boolean observedBoundary(JavaSourceTokens tokens, int index) {
    return exactToken(tokens, identifier(index)).equals(Optional.of(component(index)));
  }

  private static Optional<Slot> slot(JavaSourceTokens tokens, Optional<ImportNameTokens> layout, int index, Optional<SourceSpan> original,
      boolean qualified, Optional<SourceSpan> qualifier) {
    if (layout.isPresent()) {
      var parts = layout.orElseThrow();
      if (index < 0 || index >= parts.size() || qualified != (index > 0)) {
        throw new IllegalArgumentException("The import grammar contradicts the original qualifier chain");
      }
      return Optional.of(new Slot(parts.extent(index), Optional.of(parts.component(index))));
    }
    return original.filter(span -> span.length() > 0).map(span -> {
      var terminal = qualified
          ? qualifier.filter(prefix -> prefix.endOffsetExclusive() < span.endOffsetExclusive())
              .flatMap(prefix -> MemberSelectorTokens.observedTerminal(
                  tokens.forParsedRange(new SourceSpan(span.sourceFileKey(), prefix.endOffsetExclusive(), span.endOffsetExclusive())), span,
                  prefix, false))
          : exactToken(tokens, span);
      return new Slot(span, terminal);
    });
  }

  /**
   * Identifies one physical import subtree and the token for its terminal, when provable.
   *
   * @param extent
   *          independently located subtree interval
   * @param terminal
   *          observed terminal token, including a token that cannot be an identifier
   */
  public record Slot(SourceSpan extent, Optional<Token> terminal) {
    /**
     * Identifies a leaf only when its interpreted text matches the parsed name.
     *
     * @param spelling
     *          parsed name
     * @return verified physical identifier interval
     */
    public Optional<SourceSpan> identifierRange(CharSequence spelling) {
      return terminal.filter(MemberSelectorTokens::isIdentifier).filter(token -> token.meaning().contentEquals(spelling))
          .map(token -> new SourceSpan(extent.sourceFileKey(), token.start(), token.end()));
    }
  }

  private static Optional<Token> exactToken(JavaSourceTokens tokens, SourceSpan span) {
    return tokens.forParsedRange(span).before(span.endOffsetExclusive())
        .filter(token -> token.start() == span.startOffset() && token.end() == span.endOffsetExclusive());
  }

  /**
   * Validates the supplied physical facts of an import, including partial projected trees.
   *
   * @param owner
   *          import declaration
   * @param fileTokens
   *          captured snapshot tokens
   */
  public static void validateProjection(SyntaxNode owner, JavaSourceTokens fileTokens) {
    var form = owner.value(ImportDeclaration.class);
    var extent = owner.origin().orElseThrow();
    var tokens = fileTokens.forParsedRange(extent);
    var layout = locate(tokens, extent, form);
    if (layout.isEmpty()) {
      validateRecoveredProjection(owner, tokens, extent);
      return;
    }
    var parts = layout.orElseThrow();
    var name = owner.optionalChild(SyntaxRole.IMPORT_TARGET);
    for (int index = parts.size() - 1; name.isPresent(); index--) {
      var node = name.orElseThrow();
      if (!node.origin().equals(Optional.of(parts.extent(index))) || (index == 0) != (node.value() instanceof ImportIdentifier)) {
        throw new IllegalArgumentException("An import name must occupy its own grammatical interval");
      }
      var terminal = index == 0 ? name : node.optionalChild(SyntaxRole.IMPORT_COMPONENT);
      if (terminal.isPresent()) {
        var leaf = terminal.orElseThrow();
        if (!leaf.origin().equals(Optional.of(parts.identifier(index)))
            || !parts.matchesIdentifier(index, leaf.value(ImportIdentifier.class).spelling())) {
          throw new IllegalArgumentException("An import component must occupy its own written identifier");
        }
      }
      name = node.optionalChild(SyntaxRole.IMPORT_PREFIX);
    }
  }

  private static void validateRecoveredProjection(SyntaxNode owner, JavaSourceTokens tokens, SourceSpan extent) {
    var grammar = tokens.recovery().orElse(tokens);
    if (locate(grammar, extent, owner.value(ImportDeclaration.class)).isEmpty()
        && IMPORT_FORMS.stream().anyMatch(form -> locate(grammar, extent, form).isPresent())) {
      throw new IllegalArgumentException("Import flags and physical declaration grammar disagree");
    }
    for (var node : owner.descendantsAndSelf()) {
      var range = node.origin().orElseThrow();
      if (range.startOffset() < extent.startOffset() || range.endOffsetExclusive() > extent.endOffsetExclusive()
          || (node.value() instanceof ImportIdentifier leaf && exactToken(tokens, range).filter(MemberSelectorTokens::isIdentifier)
              .filter(token -> token.meaning().equals(leaf.spelling())).isEmpty())) {
        throw new IllegalArgumentException("A recovered import constituent must match its captured physical slot");
      }
    }
  }

  /**
   * Counts the named components.
   *
   * @return number of written components, excluding any wildcard
   */
  private int size() {
    return components.size();
  }

  /**
   * Reads one physical token.
   *
   * @param index
   *          zero-based component in source order
   * @return the physical token and its interpreted spelling
   */
  private Token component(int index) {
    return components.get(index);
  }

  /**
   * Checks whether the parsed name identifies a legal written component in this slot.
   *
   * @param index
   *          component in source order
   * @param parsed
   *          name supplied by the parsed tree
   * @return whether a dedicated identifier can be published
   */
  private boolean matchesIdentifier(int index, CharSequence parsed) {
    var token = component(index);
    return MemberSelectorTokens.isIdentifier(token) && token.meaning().contentEquals(parsed);
  }

  /**
   * Locates an entire prefix, including intervening trivia.
   *
   * @param index
   *          last included component
   * @return half-open physical extent from the first identifier to that component
   */
  private SourceSpan extent(int index) {
    return new SourceSpan(sourceFile, components.getFirst().start(), components.get(index).end());
  }

  /**
   * Locates one identifier without surrounding trivia.
   *
   * @param index
   *          component in source order
   * @return physical bounds of that single identifier
   */
  private SourceSpan identifier(int index) {
    var token = components.get(index);
    return new SourceSpan(sourceFile, token.start(), token.end());
  }
}

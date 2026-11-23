package org.aquilagraph.source.admission;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import org.aquilagraph.identity.api.SourceFile;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.admission.JavaSourceTokens.Token;
import org.aquilagraph.source.api.JavaAstAggregate;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.MethodBodyOrigin;
import org.aquilagraph.source.api.ConstructorContext;
import org.aquilagraph.source.api.InvocationForm;
import org.aquilagraph.source.api.SourceContext;
import org.aquilagraph.source.api.SourceCoverageInventory;
import org.aquilagraph.source.api.SourceExecutionTraversal;
import org.aquilagraph.source.api.SourceOwnerPath;
import org.aquilagraph.source.api.SourceOwnerPath.Role;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxValue;

/** Corroborates a terminal subrange with the independent, pre-attribution tree inventory. */
final class MethodSelectorAdmission {
  private static final int ORIGINAL_TREE_COUNT = 1;
  private MethodSelectorAdmission() {
  }

  static void validate(JavaAstAggregate aggregate, CoverageContextIndex contexts, SourceCoverageInventory inventory) {
    var sources = new HashMap<String, SourceFile>();
    aggregate.snapshot().sourceFiles().forEach(source -> sources.put(source.sourceFileKey(), source));
    var tokens = new HashMap<String, JavaSourceTokens>();
    for (var call : aggregate.nodes()) {
      if (call.syntaxKind() != SyntaxKind.INVOCATION) {
        continue;
      }
      var association = aggregate.writtenSourceAssociation(call.nodeId());
      if (association.isEmpty()) {
        if (call.invocationName().knownSpelling().isEmpty()
            && contexts.at(SourceContext.Partition.TREE, call.sourceFileKey(), SourceOwnerPath.root()).isEmpty()) {
          continue;
        }
        throw new IllegalArgumentException("A known method name requires its original parsed invocation");
      }
      var original = association.orElseThrow();
      var file = call.sourceFileKey();
      var callTrees = contexts.at(SourceContext.Partition.TREE, file, original.ownerPath());
      var selectorPath = original.ownerPath().child(Role.METHOD_SELECT, 0);
      var selectorTrees = contexts.at(SourceContext.Partition.TREE, file, selectorPath);
      if (callTrees.size() != ORIGINAL_TREE_COUNT
          || !callTrees.getFirst().origins().equals(original.origin().stream().toList()) || callTrees.getFirst().feature()
              .filter(feature -> JavaSourceKind.METHOD_INVOCATION.name().equals(feature.identifier())).isEmpty()
          || selectorTrees.size() != ORIGINAL_TREE_COUNT) {
        throw new IllegalArgumentException("A method name requires its independent original call and selector tree inventory");
      }
      var selector = selectorTrees.getFirst();
      var captured = tokens.computeIfAbsent(file, key -> JavaSourceTokens.capture(Objects.requireNonNull(sources.get(key)).content()));
      validateSelector(call, selector, captured, original.origin(), contexts);
      var leaf = call.optionalChild(SyntaxRole.METHOD_NAME);
      if (leaf.isPresent()) {
        var terminal = aggregate.writtenSourceAssociation(leaf.orElseThrow().nodeId()).orElseThrow();
        if (!terminal.supportsMethodSelector(selector)) {
          throw new IllegalArgumentException("A method name requires its independent original call and selector tree inventory");
        }
        if (terminal.methodSelector().orElseThrow().selectorKind() == JavaSourceKind.MEMBER_SELECT && qualifiedTerminal(captured, selector,
            qualifierRange(selector, contexts)
                .filter(range -> range.startOffset() == terminal.methodSelector().orElseThrow().selectorRange().startOffset())
                .map(SourceSpan::endOffsetExclusive),
            contexts).filter(token -> token.start() == terminal.origin().orElseThrow().startOffset()).isEmpty()) {
          throw new IllegalArgumentException("A qualified method name must follow the original qualifier and explicit type arguments");
        }
      }
    }
    var callsByMethod = new HashMap<String, List<SyntaxNode>>();
    for (var key : aggregate.methodBodyKeys()) {
      if (aggregate.methodBodyOrigin(key).orElseThrow() == MethodBodyOrigin.SOURCE_AST) {
        continue;
      }
      var body = aggregate.methodSyntax(key).orElseThrow();
      var calls = SourceExecutionTraversal.nodes(body.root()).stream().filter(node -> node.syntaxKind() == SyntaxKind.INVOCATION)
          .filter(node -> body.constructorEvidence(node.nodeId()).flatMap(value -> value.corroboration().knownValue())
              .flatMap(ConstructorContext::insertedInvocation).isEmpty())
          .toList();
      if (!calls.isEmpty()) {
        callsByMethod.put(key, calls);
      }
    }
    if (callsByMethod.isEmpty()) {
      return;
    }
    var auxiliary = new AuxiliaryMethodSelectors(inventory, contexts, callsByMethod.keySet());
    for (var entry : callsByMethod.entrySet()) {
      var body = aggregate.methodSyntax(entry.getKey()).orElseThrow();
      var calls = entry.getValue();
      var owners = auxiliary.selectors(body, calls);
      for (var call : calls) {
        var selector = owners.get(call.nodeId());
        if (selector == null) {
          continue;
        }
        var original = contexts
            .at(SourceContext.Partition.TREE, call.sourceFileKey(), selector.address().ownerPath().parent().orElseThrow()).getFirst();
        if (call.origin().isPresent() && !original.origins().isEmpty() && !original.origins().equals(call.origin().stream().toList())) {
          throw new IllegalArgumentException("An auxiliary call must retain the range of its exact original parsed invocation");
        }
        var captured = tokens.computeIfAbsent(call.sourceFileKey(),
            file -> JavaSourceTokens.capture(Objects.requireNonNull(sources.get(file)).content()));
        validateSelector(call, selector, captured, originalRange(original), contexts);
      }
    }
  }

  private static void validateSelector(SyntaxNode call, SourceContext selector, JavaSourceTokens tokens, Optional<SourceSpan> range,
      CoverageContextIndex contexts) {
    var spelling = call.invocationName().knownSpelling();
    if (spelling.isEmpty() && selector.parsedMethodName().isPresent()) {
      throw new IllegalArgumentException("An invocation must retain its independently known method name");
    }
    if (!spelling.equals(selector.parsedMethodName())) {
      throw new IllegalArgumentException("A written method name must match its independently captured selector spelling");
    }
    var form = call.value(SyntaxValue.Invocation.class).form();
    var delegation = Optional.of(form).filter(value -> !value.hasMethodName());
    if (!delegation.equals(selector.parsedConstructorForm())) {
      throw new IllegalArgumentException("A written invocation must match its independently captured constructor delegation");
    }
    if (call.optionalChild(SyntaxRole.METHOD_NAME).isEmpty()) {
      validatePhysicalSpelling(tokens, selector,
          spelling.or(() -> delegation.map(value -> value == InvocationForm.THIS_CONSTRUCTOR ? "this" : "super")), range, contexts);
    }
  }

  private static void validatePhysicalSpelling(JavaSourceTokens tokens, SourceContext selector, Optional<String> spelling,
      Optional<SourceSpan> call, CoverageContextIndex contexts) {
    var token = physicalTerminal(tokens, selector, call, contexts);
    if (token.isEmpty()) {
      return;
    }
    var meaning = token.orElseThrow().meaning();
    if (spelling.isEmpty()) {
      if (token.orElseThrow().kind() == JavaSourceTokens.Kind.IDENTIFIER && SyntaxValue.MethodName.isIdentifier(meaning)) {
        throw new IllegalArgumentException("An invocation must retain its independently known method name");
      }
      if ("super".equals(meaning) || ("this".equals(meaning) && identifierSelector(selector))) {
        throw new IllegalArgumentException("A written invocation must match its independently captured constructor delegation");
      }
    } else if (!spelling.orElseThrow().equals(meaning)) {
      throw new IllegalArgumentException("A written method name must match the terminal identifier in its captured source");
    }
  }

  private static Optional<Token> physicalTerminal(JavaSourceTokens tokens, SourceContext selector, Optional<SourceSpan> call,
      CoverageContextIndex contexts) {
    var range = originalRange(selector);
    var file = selector.address().sourceFileKey();
    var path = selector.address().ownerPath().parent().orElseThrow();
    var qualifier = qualifierRange(selector, contexts);
    var start = call.or(() -> range).or(() -> qualifier).map(SourceSpan::startOffset);
    var typeArguments = !contexts.at(SourceContext.Partition.TREE, file, path.child(Role.TYPE_ARGUMENT, 0)).isEmpty();
    var arguments = argumentOpenings(tokens, contexts, file, path, start);
    var fromEnd = call.flatMap(origin -> tokens.before(origin.endOffsetExclusive())
        .filter(close -> close.end() == origin.endOffsetExclusive() && close.isClosingParenthesis()).flatMap(tokens::openingParenthesis));
    var lists = Stream.concat(fromEnd.stream(), arguments.stream()).distinct()
        .flatMap(opening -> beforeOpening(tokens, selector, opening, typeArguments).stream());
    var atSelectorEnd = range.flatMap(origin -> tokens.atOrAfter(origin.endOffsetExclusive()).filter(Token::isOpeningParenthesis)
        .flatMap(left -> beforeOpening(tokens, selector, left, typeArguments))
        .filter(token -> token.end() == origin.endOffsetExclusive() && token.start() >= origin.startOffset()));
    var prefixes = Stream.of(range, call, qualifier).distinct()
        .flatMap(head -> terminalFromPrefix(tokens, selector, head, range, contexts).stream());
    var candidates = Stream.concat(Stream.concat(prefixes, atSelectorEnd.stream()), lists).distinct()
        .filter(token -> start.filter(offset -> identifierSelector(selector) ? token.start() != offset : token.start() <= offset).isEmpty())
        .filter(token -> qualifier.filter(span -> span.startOffset() == start.orElseThrow() && token.start() < span.endOffsetExclusive())
            .isEmpty())
        .filter(token -> ownsOpening(tokens, token, start, arguments)).toList();
    return onlyToken(candidates);
  }

  private static List<Token> argumentOpenings(JavaSourceTokens tokens, CoverageContextIndex contexts, String file, SourceOwnerPath call,
      Optional<Long> start) {
    var result = new ArrayList<Token>();
    for (int ordinal = 0;; ordinal++) {
      var path = call.child(Role.ARGUMENT, ordinal);
      var trees = contexts.at(SourceContext.Partition.TREE, file, path);
      if (trees.isEmpty()) {
        return result;
      }
      var argument = originalRange(trees.getFirst());
      var position = argument.map(SourceSpan::startOffset).or(() -> contexts.firstTreeStart(file, path).stream().boxed().findFirst());
      var token = position.flatMap(offset -> tokens.atOrAfter(offset).filter(value -> value.start() == offset));
      var opening = token.flatMap(value -> start.flatMap(offset -> tokens.outermostOpeningSince(value, offset)));
      if (start.isEmpty() && ordinal == 0 && argument.isPresent()) {
        opening = token.flatMap(value -> tokens.before(value.start())).filter(Token::isOpeningParenthesis);
      }
      opening.ifPresent(result::add);
    }
  }

  private static boolean ownsOpening(JavaSourceTokens tokens, Token terminal, Optional<Long> start, List<Token> arguments) {
    var opening = terminal.isOpeningParenthesis()
        ? Optional.of(terminal)
        : tokens.atOrAfter(terminal.end()).filter(Token::isOpeningParenthesis);
    if (opening.isEmpty()) {
      return arguments.isEmpty();
    }
    var left = opening.orElseThrow();
    return arguments.stream().allMatch(left::equals)
        && tokens.enclosingParenthesis(left).filter(parent -> start.filter(offset -> parent.start() >= offset).isPresent()).isEmpty();
  }

  private static Optional<Token> beforeOpening(JavaSourceTokens tokens, SourceContext selector, Token opening, boolean typeArguments) {
    var before = tokens.before(opening.start());
    if (before.isEmpty()) {
      return Optional.empty();
    }
    var token = before.orElseThrow();
    var previous = tokens.before(token.start());
    if (identifierSelector(selector)) {
      return before.filter(value -> value.kind() == JavaSourceTokens.Kind.IDENTIFIER && previous.filter(prefix -> switch (prefix.value()) {
        case ".", "::", "new", "@" -> true;
        default -> false;
      }).isEmpty());
    }
    if (memberDelimiter(token, typeArguments)) {
      return Optional.of(opening);
    }
    return before.filter(value -> value.kind() == JavaSourceTokens.Kind.IDENTIFIER
        && previous.filter(prefix -> memberDelimiter(prefix, typeArguments)).isPresent());
  }

  private static boolean memberDelimiter(Token token, boolean typeArguments) {
    return typeArguments ? switch (token.value()) {
      case ">", ">>", ">>>" -> true;
      default -> false;
    } : ".".equals(token.value());
  }

  private static boolean identifierSelector(SourceContext selector) {
    return JavaSourceKind.IDENTIFIER.name().equals(selector.feature().orElseThrow().identifier());
  }

  private static Optional<Token> terminalFromPrefix(JavaSourceTokens tokens, SourceContext selector, Optional<SourceSpan> head,
      Optional<SourceSpan> range, CoverageContextIndex contexts) {
    var terminal = identifierSelector(selector)
        ? head.flatMap(origin -> tokens.atOrAfter(origin.startOffset()).filter(token -> token.start() == origin.startOffset()))
        : qualifiedTerminal(tokens, selector, originalQualifierEnd(tokens, selector, head, contexts), contexts);
    return terminal.filter(token -> range.filter(origin -> token.end() == origin.endOffsetExclusive()).isPresent()
        || token.isOpeningParenthesis() || tokens.atOrAfter(token.end()).filter(Token::isOpeningParenthesis).isPresent());
  }

  private static Optional<Token> onlyToken(List<Token> candidates) {
    return candidates.size() == ORIGINAL_TREE_COUNT ? Optional.of(candidates.getFirst()) : Optional.empty();
  }
  private static Optional<SourceSpan> originalRange(SourceContext context) {
    return switch (context.origins().size()) {
      case 0 -> Optional.empty();
      case 1 -> Optional.of(context.origins().getFirst());
      default -> throw new IllegalArgumentException("An original method invocation tree or selector requires one unambiguous source range");
    };
  }

  private static Optional<Long> originalQualifierEnd(JavaSourceTokens tokens, SourceContext selector, Optional<SourceSpan> head,
      CoverageContextIndex contexts) {
    var file = selector.address().sourceFileKey();
    var path = selector.address().ownerPath().child(Role.TYPE_QUALIFIER, 0);
    var qualifiers = contexts.at(SourceContext.Partition.TREE, file, path);
    if (qualifiers.size() != ORIGINAL_TREE_COUNT) {
      return Optional.empty();
    }
    var qualifier = qualifiers.getFirst();
    if (!qualifier.origins().isEmpty()) {
      return originalRange(qualifier).filter(origin -> head.filter(span -> span.startOffset() != origin.startOffset()).isEmpty())
          .map(SourceSpan::endOffsetExclusive);
    }
    // An identifier receiver occupies one complete token at the common start of the call and selector.
    if (qualifier.feature().filter(feature -> JavaSourceKind.IDENTIFIER.name().equals(feature.identifier())).isEmpty()) {
      return Optional.empty();
    }
    return head
        .flatMap(origin -> tokens.atOrAfter(origin.startOffset())
            .filter(token -> token.start() == origin.startOffset() && token.kind() == JavaSourceTokens.Kind.IDENTIFIER))
        .map(token -> (long) token.end());
  }

  private static Optional<SourceSpan> qualifierRange(SourceContext selector, CoverageContextIndex contexts) {
    return treeRange(contexts, selector.address().sourceFileKey(), selector.address().ownerPath().child(Role.TYPE_QUALIFIER, 0));
  }

  private static Optional<Token> qualifiedTerminal(JavaSourceTokens tokens, SourceContext selector, Optional<Long> qualifier,
      CoverageContextIndex contexts) {
    if (qualifier.isEmpty()) {
      return Optional.empty();
    }
    var file = selector.address().sourceFileKey();
    var qualifierEnd = qualifier.orElseThrow();
    var call = selector.address().ownerPath().parent().orElseThrow();
    var first = contexts.at(SourceContext.Partition.TREE, file, call.child(Role.TYPE_ARGUMENT, 0));
    if (first.isEmpty()) {
      return afterPunctuation(tokens, qualifierEnd, ".");
    }
    if (first.size() == 1 && first.getFirst().origins().size() == 1
        && tokens.source().separatedBy(qualifierEnd, ".<", first.getFirst().origins().getFirst().startOffset())) {
      var last = first;
      var ordinal = 1;
      var next = contexts.at(SourceContext.Partition.TREE, file, call.child(Role.TYPE_ARGUMENT, ordinal));
      while (!next.isEmpty()) {
        last = next;
        ordinal++;
        next = contexts.at(SourceContext.Partition.TREE, file, call.child(Role.TYPE_ARGUMENT, ordinal));
      }
      if (last.size() == 1 && last.getFirst().origins().size() == 1) {
        return afterPunctuation(tokens, last.getFirst().origins().getFirst().endOffsetExclusive(), ">");
      }
    }
    return Optional.empty();
  }

  private static Optional<Token> afterPunctuation(JavaSourceTokens tokens, long from, String punctuation) {
    return tokens.atOrAfter(from).flatMap(token -> punctuation.equals(token.value()) ? tokens.atOrAfter(token.end()) : Optional.of(token))
        .filter(token -> tokens.source().separatedBy(from, punctuation, token.start()));
  }

  private static Optional<SourceSpan> treeRange(CoverageContextIndex contexts, String file, SourceOwnerPath path) {
    List<SourceContext> trees = contexts.at(SourceContext.Partition.TREE, file, path);
    return trees.size() == 1 && trees.getFirst().origins().size() == 1
        ? Optional.of(trees.getFirst().origins().getFirst())
        : Optional.empty();
  }
}

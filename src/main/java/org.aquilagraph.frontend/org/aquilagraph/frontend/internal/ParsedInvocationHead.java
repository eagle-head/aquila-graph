package org.aquilagraph.frontend.internal;

import org.aquilagraph.source.admission.JavaSourceTokens;
import com.sun.source.tree.AnnotatedTypeTree;
import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParameterizedTypeTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import javax.lang.model.SourceVersion;
import javax.tools.Diagnostic;
import org.aquilagraph.frontend.internal.JavaCoverageTopology.Owner;
import org.aquilagraph.source.admission.JavaSourceTokens.Token;

/** Corroborates the head immediately before a written argument list using original parse-time grammar. */
record ParsedInvocationHead(Owner owner, TreePath path, ParsedOperandOrder operands, JavaSourceEvidence positions,
    JavaSourceTokens tokens) {
  Optional<Token> opening() {
    if (path.getLeaf() instanceof NewClassTree creation) {
      return enumConstant(creation).or(() -> constructedType(creation).flatMap(first -> typeOpening(creation.getIdentifier(), first)));
    }
    var call = (MethodInvocationTree) path.getLeaf();
    var selector = call.getMethodSelect();
    var label = ParsedInvocationSelector.selectorLabel(selector);
    if (label.isEmpty()) {
      return at(start(selector)).or(() -> at(start(call))).flatMap(first -> typeOpening(selector, first));
    }
    if (selector instanceof MemberSelectTree member) {
      return memberOpening(call, member, label.orElseThrow());
    }
    var name = label.orElseThrow();
    var anchored = Stream.of(at(start(selector)), at(start(call)), endingAt(end(selector))).flatMap(Optional::stream)
        .filter(token -> unqualifiedName(token, name)).distinct().toList();
    if (!anchored.isEmpty()) {
      return anchored.size() == 1 ? listAfter(anchored.getFirst()) : Optional.empty();
    }
    // When the reported head itself falls inside an operand, its extent cannot identify the parent. The original first
    // operand and terminal delimiter can still identify the same grammatical head outside the argument subtree.
    var firstArgument = openingBeforeFirstArgument();
    var terminal = endingAt(end(call)).filter(Token::isClosingParenthesis).flatMap(tokens::openingParenthesis);
    var openings = Stream.of(firstArgument, terminal).flatMap(Optional::stream)
        .filter(left -> tokens.before(left.start()).filter(token -> unqualifiedName(token, name)).isPresent()).distinct().toList();
    return openings.size() == 1 ? Optional.of(openings.getFirst()) : Optional.empty();
  }

  private Optional<Token> memberOpening(MethodInvocationTree call, MemberSelectTree member, String name) {
    var types = call.getTypeArguments();
    if (end(member.getExpression()) == Diagnostic.NOPOS
        || (!types.isEmpty() && (start(types.getFirst()) == Diagnostic.NOPOS || end(types.getLast()) == Diagnostic.NOPOS))) {
      return corroboratedMemberOpening(call, member, name);
    }
    var prefixEnd = types.isEmpty() ? end(member.getExpression()) : end(types.getLast());
    var terminal = afterPunctuation(prefixEnd, types.isEmpty() ? "." : ">")
        .filter(token -> ParsedInvocationSelector.hasMemberPrefix(owner, call, positions, tokens.source(), token.start()));
    if (!SourceVersion.isIdentifier(name)) {
      // A recovered selector can leave the argument list directly after the qualified prefix.
      return terminal.filter(Token::isOpeningParenthesis);
    }
    return terminal.filter(token -> named(token, name)).flatMap(this::listAfter);
  }

  private Optional<Token> corroboratedMemberOpening(MethodInvocationTree call, MemberSelectTree member, String name) {
    var first = openingBeforeFirstArgument();
    var close = endingAt(end(call)).filter(Token::isClosingParenthesis).flatMap(tokens::openingParenthesis);
    var headEnd = end(member);
    var head = tokens.atOrAfter(headEnd).filter(Token::isOpeningParenthesis)
        .filter(token -> tokens.source().separatedBy(headEnd, "", token.start()));
    // A recovered call can end at its child's closing parenthesis. Only agreeing independent boundaries identify the list.
    var opening = first.equals(close) && first.isPresent()
        ? first
        : head.filter(left -> first.filter(left::equals).isPresent() || close.filter(left::equals).isPresent());
    return opening.filter(left -> {
      var terminal = SourceVersion.isIdentifier(name) ? tokens.before(left.start()).filter(token -> named(token, name)) : Optional.of(left);
      return terminal.filter(token -> hasReceiverBefore(call, member, token)).isPresent();
    });
  }

  private Optional<Token> openingBeforeFirstArgument() {
    return tokens.before(operands.firstArgumentStart(path)).filter(Token::isOpeningParenthesis);
  }

  private boolean hasReceiverBefore(MethodInvocationTree call, MemberSelectTree member, Token terminal) {
    var types = call.getTypeArguments();
    var receiver = member.getExpression();
    Optional<Token> dot;
    if (end(receiver) != Diagnostic.NOPOS) {
      dot = tokens.atOrAfter(end(receiver)).filter(token -> tokens.source().separatedBy(end(receiver), "", token.start()));
    } else if (types.isEmpty()) {
      dot = tokens.before(terminal.start());
    } else {
      dot = tokens.before(start(types.getFirst())).filter(token -> "<".equals(token.value()))
          .flatMap(token -> tokens.before(token.start()));
    }
    return dot.filter(token -> ".".equals(token.value())).filter(token -> matchesReceiver(call, member, token))
        .filter(token -> types.isEmpty()
            ? tokens.source().separatedBy(token.end(), "", terminal.start())
            : hasWrittenTypeArguments(types, token, terminal))
        .isPresent();
  }

  private boolean matchesReceiver(MethodInvocationTree call, MemberSelectTree member, Token dot) {
    var receiver = member.getExpression();
    var first = start(receiver);
    if (first < 0 || first >= dot.start() || (start(call) != Diagnostic.NOPOS && first != start(call))
        || (start(member) != Diagnostic.NOPOS && first != start(member)) || !operands.receiverWithin(path, first, dot.start())) {
      return false;
    }
    if (end(receiver) != Diagnostic.NOPOS) {
      return true;
    }
    var previous = tokens.before(dot.start());
    var expected = switch (receiver) {
      case IdentifierTree identifier -> at(first).filter(token -> identifier.getName().contentEquals(token.meaning()));
      case LiteralTree ignored -> at(first);
      case ParenthesizedTree ignored -> at(first).flatMap(tokens::closingParenthesis);
      case MethodInvocationTree invocation when end(invocation.getMethodSelect()) >= 0 -> closingListAfter(invocation.getMethodSelect());
      case NewClassTree creation when creation.getClassBody() != null && end(creation.getClassBody()) >= 0 ->
        endingAt(end(creation.getClassBody()));
      case NewClassTree creation when creation.getClassBody() == null && end(creation.getIdentifier()) >= 0 ->
        closingListAfter(creation.getIdentifier());
      case MemberSelectTree select when end(select.getExpression()) >= 0 ->
        afterPunctuation(end(select.getExpression()), ".").filter(token -> select.getIdentifier().contentEquals(token.meaning())
            && tokens.source().separatedBy(end(select.getExpression()), ".", token.start()));
      case ArrayAccessTree access when end(access.getIndex()) >= 0 ->
        tokens.atOrAfter(end(access.getIndex())).filter(token -> "]".equals(token.value()));
      default -> previous;
    };
    return expected.isPresent() && expected.equals(previous);
  }

  private Optional<Token> closingListAfter(Tree head) {
    return tokens.atOrAfter(end(head)).filter(Token::isOpeningParenthesis).flatMap(tokens::closingParenthesis);
  }

  private boolean hasWrittenTypeArguments(List<? extends Tree> types, Token dot, Token terminal) {
    var left = tokens.atOrAfter(dot.end()).filter(token -> "<".equals(token.value()));
    var right = tokens.before(terminal.start()).filter(token -> switch (token.value()) {
      case ">", ">>", ">>>" -> true;
      default -> false;
    });
    if (left.isEmpty() || right.isEmpty() || left.orElseThrow().end() >= right.orElseThrow().end()) {
      return false;
    }
    var first = tokens.atOrAfter(left.orElseThrow().end()).orElseThrow().start();
    // javac can end the last type inside a compound >> or >>> token.
    var text = tokens.source();
    var rightStart = text.rawStart(text.translatedOffset(right.orElseThrow().end()).orElseThrow() - 1);
    var last = end(types.getLast());
    return first < rightStart && (start(types.getFirst()) == Diagnostic.NOPOS || first == start(types.getFirst()))
        && (last == Diagnostic.NOPOS || text.separatedBy(last, ">", terminal.start())) && types.stream().allMatch(type -> {
          var begin = start(type);
          var finish = end(type);
          return (begin != Diagnostic.NOPOS || finish != Diagnostic.NOPOS)
              && (begin == Diagnostic.NOPOS || (first <= begin && begin < rightStart))
              && (finish == Diagnostic.NOPOS || (first < finish && finish <= rightStart));
        });
  }

  private boolean unqualifiedName(Token token, String name) {
    if (!named(token, name)) {
      return false;
    }
    return tokens.before(token.start()).filter(previous -> switch (previous.value()) {
      case ".", "::", "new", "@" -> true;
      default -> false;
    }).isEmpty();
  }

  private Optional<Token> enumConstant(NewClassTree creation) {
    var declaration = path.getParentPath();
    if (declaration == null || !(declaration.getLeaf() instanceof VariableTree variable) || declaration.getParentPath() == null
        || !(declaration.getParentPath().getLeaf() instanceof ClassTree type) || type.getKind() != Tree.Kind.ENUM
        || !JavaProjectionIdentity.sameInstance(variable.getInitializer(), creation)) {
      return Optional.empty();
    }
    return at(start(creation)).filter(Token::isOpeningParenthesis)
        .filter(left -> tokens.before(left.start()).filter(token -> named(token, variable.getName().toString())).isPresent());
  }

  private Optional<Token> constructedType(NewClassTree creation) {
    var enclosing = creation.getEnclosingExpression();
    var keyword = enclosing == null
        ? at(start(creation))
        : afterPunctuation(end(enclosing), ".").filter(token -> tokens.source().separatedBy(end(enclosing), ".", token.start()));
    var types = creation.getTypeArguments();
    var allocation = keyword.filter(token -> "new".equals(token.value()));
    if (types.isEmpty()) {
      return allocation.flatMap(token -> tokens.atOrAfter(token.end()));
    }
    var last = end(types.getLast());
    return allocation.filter(token -> tokens.source().separatedBy(token.end(), "<", start(types.getFirst())))
        .flatMap(ignored -> afterPunctuation(last, ">")).filter(token -> tokens.source().separatedBy(last, ">", token.start()));
  }

  private Optional<Token> typeOpening(Tree type, Token first) {
    if (type instanceof ParameterizedTypeTree parameterized) {
      var nominal = typeName(parameterized.getType(), first, List.of());
      if (nominal.isEmpty()) {
        return Optional.empty();
      }
      var typeArguments = parameterized.getTypeArguments();
      if (typeArguments.isEmpty()) {
        var left = tokens.atOrAfter(nominal.orElseThrow().end()).filter(token -> "<".equals(token.value()));
        return left.flatMap(token -> tokens.atOrAfter(token.end())).filter(token -> ">".equals(token.value())).flatMap(this::listAfter);
      }
      var last = end(typeArguments.getLast());
      return afterPunctuation(last, ">").filter(Token::isOpeningParenthesis)
          .filter(open -> tokens.source().separatedBy(last, ">", open.start())
              && tokens.source().separatedBy(nominal.orElseThrow().end(), "<", start(typeArguments.getFirst())));
    }
    return typeName(type, first, List.of()).flatMap(this::listAfter);
  }

  private Optional<Token> typeName(Tree type, Token first, List<? extends AnnotationTree> annotations) {
    return switch (type) {
      case AnnotatedTypeTree annotated -> typeName(annotated.getUnderlyingType(), first, annotated.getAnnotations());
      case IdentifierTree identifier -> (annotations.isEmpty() ? Optional.of(first) : afterAnnotations(first, annotations))
          .filter(token -> named(token, identifier.getName().toString()));
      case MemberSelectTree member -> {
        var qualifierEnd = end(member.getExpression());
        var afterDot = afterPunctuation(qualifierEnd, ".").filter(
            token -> first.start() == start(member.getExpression()) && tokens.source().separatedBy(qualifierEnd, ".", token.start()));
        yield (annotations.isEmpty() ? afterDot : afterDot.flatMap(annotation -> afterAnnotations(annotation, annotations)))
            .filter(token -> named(token, member.getIdentifier().toString()));
      }
      default -> Optional.empty();
    };
  }

  private Optional<Token> afterAnnotations(Token first, List<? extends AnnotationTree> annotations) {
    var last = end(annotations.getLast());
    return first.start() == start(annotations.getFirst()) && "@".equals(first.value()) && last > first.start()
        ? tokens.atOrAfter(last)
        : Optional.empty();
  }

  private boolean named(Token token, String meaning) {
    return token.kind() == JavaSourceTokens.Kind.IDENTIFIER && meaning.equals(token.meaning())
        && !operands.overlapsArgument(path, token.start(), token.end());
  }

  private Optional<Token> listAfter(Token token) {
    return tokens.atOrAfter(token.end()).filter(Token::isOpeningParenthesis);
  }

  private Optional<Token> afterPunctuation(long from, String punctuation) {
    if (from < 0) {
      return Optional.empty();
    }
    return tokens.atOrAfter(from).flatMap(token -> punctuation.equals(token.value()) ? tokens.atOrAfter(token.end()) : Optional.of(token));
  }

  private Optional<Token> at(long offset) {
    return tokens.atOrAfter(offset).filter(token -> token.start() == offset);
  }

  private Optional<Token> endingAt(long offset) {
    return tokens.before(offset).filter(token -> token.end() == offset);
  }

  private long start(Tree tree) {
    return positions.rawStart(owner.unit(), tree);
  }

  private long end(Tree tree) {
    return positions.rawEnd(owner.unit(), tree);
  }
}

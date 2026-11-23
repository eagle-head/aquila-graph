package org.aquilagraph.frontend.internal;

import org.aquilagraph.source.admission.JavaSourceTokens;
import org.aquilagraph.source.admission.JavaTranslatedSource;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;
import java.util.List;
import java.util.Optional;
import javax.lang.model.SourceVersion;
import javax.tools.Diagnostic;
import org.aquilagraph.identity.api.SourceSpan;

/** Original invocation slots used to corroborate the selector, written name and independently positioned operands. */
record ParsedInvocationSelector(TreePath selectorPath, Optional<SourceSpan> callRange, Optional<SourceSpan> selectorRange, Form form,
    Optional<String> name, Optional<SourceSpan> nameRange, List<? extends ExpressionTree> arguments, List<? extends Tree> typeArguments) {
  ParsedInvocationSelector {
    arguments = List.copyOf(arguments);
    typeArguments = List.copyOf(typeArguments);
  }

  enum Form {
    NAMED, THIS_CONSTRUCTOR, SUPER_CONSTRUCTOR, QUALIFIED_SUPER_CONSTRUCTOR, UNRECOGNIZED
  }

  static ParsedInvocationSelector capture(JavaCoverageTopology.Owner owner, MethodInvocationTree call, JavaSourceEvidence positions,
      JavaSourceTokens tokens, ParsedOperandOrder operands) {
    var selector = call.getMethodSelect();
    var selectorPath = new TreePath(owner.treePath(), selector);
    var range = positions.origin(owner.unit(), owner.source(), selector);
    var label = selectorLabel(selector);
    var form = label.map(spelling -> classify(selector, spelling)).orElse(Form.UNRECOGNIZED);
    var name = label.filter(spelling -> form == Form.NAMED && SourceVersion.isIdentifier(spelling) && !SourceVersion.isKeyword(spelling));
    var location = name.filter(ignored -> withinOriginalOwners(owner, positions, tokens, operands))
        .flatMap(meaning -> owner.origin().flatMap(envelope -> range.flatMap(
            slot -> terminalName(owner, call, positions, tokens, meaning, envelope, slot, operands.firstArgumentStart(owner.treePath())))))
        .filter(span -> !operands.overlapsArgument(owner.treePath(), span.startOffset(), span.endOffsetExclusive()));
    return new ParsedInvocationSelector(selectorPath, owner.origin(), range, form, name, location, call.getArguments(),
        call.getTypeArguments());
  }

  boolean matchesSelector(ExpressionTree selector) {
    return JavaProjectionIdentity.sameInstance(selectorPath.getLeaf(), selector);
  }

  boolean representsSelector(ExpressionTree selector) {
    return form != Form.UNRECOGNIZED && matchesSelector(selector);
  }

  ParsedInvocationSelector withoutNameRange() {
    return new ParsedInvocationSelector(selectorPath, callRange, selectorRange, form, name, Optional.empty(), arguments, typeArguments);
  }

  List<? extends ExpressionTree> corroboratedArguments(MethodInvocationTree call) {
    // Structural positions are contiguous. Retain each operand up to the first unwitnessed slot.
    return arguments.subList(0, matchingPrefix(arguments, call.getArguments()));
  }

  boolean matchesTypeArguments(MethodInvocationTree call) {
    var current = call.getTypeArguments();
    return typeArguments.size() == current.size() && matchingPrefix(typeArguments, current) == current.size();
  }

  private static int matchingPrefix(List<? extends Tree> original, List<? extends Tree> current) {
    var count = Math.min(original.size(), current.size());
    var index = 0;
    while (index < count && JavaProjectionIdentity.sameInstance(original.get(index), current.get(index))) {
      index++;
    }
    return index;
  }

  static Optional<String> selectorLabel(ExpressionTree selector) {
    return switch (selector) {
      case IdentifierTree identifier -> Optional.of(identifier.getName().toString());
      case MemberSelectTree member -> Optional.of(member.getIdentifier().toString());
      default -> Optional.empty();
    };
  }

  static Form classify(ExpressionTree selector, String label) {
    return switch (label) {
      case "this" -> selector instanceof IdentifierTree ? Form.THIS_CONSTRUCTOR : Form.NAMED;
      case "super" -> selector instanceof IdentifierTree ? Form.SUPER_CONSTRUCTOR : Form.QUALIFIED_SUPER_CONSTRUCTOR;
      default -> Form.NAMED;
    };
  }

  private static Optional<SourceSpan> terminalName(JavaCoverageTopology.Owner owner, MethodInvocationTree call,
      JavaSourceEvidence positions, JavaSourceTokens tokens, String meaning, SourceSpan envelope, SourceSpan slot,
      long firstArgumentStart) {
    if (slot.startOffset() != envelope.startOffset() || slot.endOffsetExclusive() >= envelope.endOffsetExclusive()) {
      return Optional.empty();
    }
    var after = tokens.firstIndexStartingAtOrAfter(slot.endOffsetExclusive());
    var unitTokens = tokens.all();
    if (after == 0 || after >= unitTokens.size()) {
      return Optional.empty();
    }
    var nameToken = unitTokens.get(after - 1);
    var opening = unitTokens.get(after);
    if (nameToken.kind() != JavaSourceTokens.Kind.IDENTIFIER || !meaning.equals(nameToken.meaning())
        || nameToken.end() != slot.endOffsetExclusive() || !opening.isOpeningParenthesis()
        || opening.end() > envelope.endOffsetExclusive()) {
      return Optional.empty();
    }
    if (!matchesSelectorStart(owner, call, positions, tokens.source(), slot.startOffset(), nameToken.start())) {
      return Optional.empty();
    }
    if (!ownsArgumentList(owner, call, positions, tokens, after, envelope.endOffsetExclusive(), firstArgumentStart)) {
      return Optional.empty();
    }
    return Optional.of(new SourceSpan(slot.sourceFileKey(), nameToken.start(), nameToken.end()));
  }

  private static boolean withinOriginalOwners(JavaCoverageTopology.Owner owner, JavaSourceEvidence positions, JavaSourceTokens tokens,
      ParsedOperandOrder operands) {
    if (owner.origin().isEmpty()) {
      return false;
    }
    var call = owner.origin().orElseThrow();
    for (var path = owner.treePath(); path != null; path = path.getParentPath()) {
      var start = positions.rawStart(owner.unit(), path.getLeaf());
      var end = positions.rawEnd(owner.unit(), path.getLeaf());
      if (operands.conflicts(path) || !ParsedArgumentList.containsDescendant(owner, path, operands, call, positions, tokens)
          || (start != Diagnostic.NOPOS && (start < 0 || start > call.startOffset()))
          || (end != Diagnostic.NOPOS && (end < call.endOffsetExclusive() || end > owner.source().content().length()))) {
        return false;
      }
    }
    return true;
  }

  private static boolean ownsArgumentList(JavaCoverageTopology.Owner owner, MethodInvocationTree call, JavaSourceEvidence positions,
      JavaSourceTokens tokens, int openingIndex, long callEnd, long firstStart) {
    var opening = tokens.all().get(openingIndex);
    var nextIndex = openingIndex + 1;
    var arguments = call.getArguments();
    if (arguments.isEmpty()) {
      if (nextIndex == tokens.all().size()) {
        return false;
      }
      var next = tokens.all().get(nextIndex);
      return next.isClosingParenthesis() && next.end() == callEnd;
    }
    var closing = tokens.closingParenthesis(opening).filter(delimiter -> delimiter.end() <= callEnd);
    if (closing.isPresent()) {
      // A complete list is witnessed by its own delimiters independently of erroneous operand positions.
      var delimiter = closing.orElseThrow();
      return delimiter.end() == callEnd && tokens.all().get(nextIndex).start() < delimiter.start();
    }
    var rootStart = positions.rawStart(owner.unit(), arguments.getFirst());
    var lastEnd = positions.rawEnd(owner.unit(), arguments.getLast());
    if (firstStart < opening.end() || lastEnd < firstStart || lastEnd > callEnd
        || (rootStart != Diagnostic.NOPOS && (rootStart < firstStart || rootStart > lastEnd))) {
      return false;
    }
    if (nextIndex == tokens.all().size()) {
      return firstStart == callEnd && lastEnd == callEnd && tokens.source().separatedBy(opening.end(), "", callEnd);
    }
    // A recovered list can still have an original operand, including a leading type annotation.
    return tokens.all().get(nextIndex).start() == firstStart;
  }

  private static boolean matchesSelectorStart(JavaCoverageTopology.Owner owner, MethodInvocationTree call, JavaSourceEvidence positions,
      JavaTranslatedSource text, long selectorStart, int nameStart) {
    if (!(call.getMethodSelect() instanceof MemberSelectTree member)) {
      return selectorStart == nameStart;
    }
    var qualifier = member.getExpression();
    if (positions.rawStart(owner.unit(), qualifier) != selectorStart) {
      return false;
    }
    return hasMemberPrefix(owner, call, positions, text, nameStart);
  }

  static boolean hasMemberPrefix(JavaCoverageTopology.Owner owner, MethodInvocationTree call, JavaSourceEvidence positions,
      JavaTranslatedSource text, int nameStart) {
    var member = (MemberSelectTree) call.getMethodSelect();
    var qualifierEnd = positions.rawEnd(owner.unit(), member.getExpression());
    var typeArguments = call.getTypeArguments();
    if (typeArguments.isEmpty()) {
      return text.separatedBy(qualifierEnd, ".", nameStart);
    }
    return text.separatedBy(qualifierEnd, ".<", positions.rawStart(owner.unit(), typeArguments.getFirst()))
        && text.separatedBy(positions.rawEnd(owner.unit(), typeArguments.getLast()), ">", nameStart);
  }
}

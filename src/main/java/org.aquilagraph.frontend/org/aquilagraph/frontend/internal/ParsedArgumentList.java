package org.aquilagraph.frontend.internal;

import org.aquilagraph.source.admission.JavaSourceTokens;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.util.TreePath;
import java.util.List;
import java.util.Optional;
import org.aquilagraph.frontend.internal.JavaCoverageTopology.Owner;
import org.aquilagraph.identity.api.SourceSpan;

/** The interior of an original invocation's or class creation's written argument list. */
record ParsedArgumentList(long lowerBound, long upperBound) {
  static boolean containsDescendant(Owner owner, TreePath child, ParsedOperandOrder operands, SourceSpan range,
      JavaSourceEvidence positions, JavaSourceTokens tokens) {
    var argument = operands.argumentIndex(child);
    if (argument < 0) {
      return true;
    }
    var tree = child.getParentPath().getLeaf();
    var arguments = switch (tree) {
      case MethodInvocationTree invocation -> invocation.getArguments();
      case NewClassTree creation -> creation.getArguments();
      default -> List.<ExpressionTree>of();
    };
    if (arguments.isEmpty()) {
      return true;
    }
    return argument < arguments.size() && JavaProjectionIdentity.sameInstance(arguments.get(argument), child.getLeaf())
        && bounds(owner, child.getParentPath(), operands, positions, tokens)
            .filter(list -> list.ownsSlot(owner, arguments, argument, range, positions, tokens)).isPresent();
  }

  private static Optional<ParsedArgumentList> bounds(Owner owner, TreePath parent, ParsedOperandOrder operands,
      JavaSourceEvidence positions, JavaSourceTokens tokens) {
    var end = positions.rawEnd(owner.unit(), parent.getLeaf());
    return new ParsedInvocationHead(owner, parent, operands, positions, tokens).opening().flatMap(left -> {
      var closed = tokens.closingParenthesis(left);
      // Recovery may end the owner's extent at a child's closing token while the owner's list is still open.
      var limit = closed.filter(right -> end < 0 || right.end() <= end).map(right -> (long) right.start()).orElse(end);
      return limit < left.end() ? Optional.empty() : Optional.of(new ParsedArgumentList(left.end(), limit));
    });
  }

  private boolean ownsSlot(Owner owner, List<? extends ExpressionTree> arguments, int index, SourceSpan range, JavaSourceEvidence positions,
      JavaSourceTokens tokens) {
    var separators = tokens.possibleArgumentSeparators(lowerBound, upperBound);
    var extra = separators.size() - (arguments.size() - 1);
    if (extra == 0) {
      var lower = index == 0 ? lowerBound : separators.get(index - 1).end();
      var upper = index == separators.size() ? upperBound : separators.get(index).start();
      return lower <= range.startOffset() && range.endOffsetExclusive() <= upper;
    }
    var lower = lowerBound;
    var upper = upperBound;
    if (index > 0) {
      var previous = positions.rawEnd(owner.unit(), arguments.get(index - 1));
      if (previous >= 0) {
        var separator = tokens.atOrAfter(previous).filter(token -> ",".equals(token.value()));
        lower = Math.max(lower, separator.map(token -> (long) token.end()).orElse(previous));
      } else if (extra > 0) {
        // Without the neighboring endpoint, admit only text beyond every possible preceding separator.
        lower = separators.get(index - 1 + extra).end();
      } else {
        return false;
      }
    }
    if (index + 1 < arguments.size()) {
      var following = positions.rawStart(owner.unit(), arguments.get(index + 1));
      if (following >= 0) {
        var separator = tokens.before(following).filter(token -> ",".equals(token.value()));
        upper = Math.min(upper, separator.map(token -> (long) token.start()).orElse(following));
      } else if (extra > 0) {
        upper = separators.get(index).start();
      } else {
        return false;
      }
    }
    return lower <= range.startOffset() && range.endOffsetExclusive() <= upper;
  }
}

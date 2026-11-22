package org.aquilagraph.frontend.internal;

import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.util.TreePath;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import javax.tools.Diagnostic;
import org.aquilagraph.frontend.internal.JavaCoverageTopology.Owner;
import org.aquilagraph.source.api.SourceOwnerPath.Role;

/** Captures independent operand positions and argument slots in the original parsed topology. */
final class ParsedOperandOrder {
  private final Set<TreePath> conflictingPaths = Collections.newSetFromMap(new IdentityHashMap<>());
  private final Map<TreePath, Integer> argumentIndices;
  private final Map<TreePath, List<SubtreeBounds>> argumentBounds;
  private final Map<TreePath, SubtreeBounds> receiverBounds;

  private ParsedOperandOrder(List<Owner> topology, JavaSourceEvidence evidence) {
    var groups = topology.stream().filter(ParsedOperandOrder::isOrderedOperand).map(Owner::treePath)
        .collect(Collectors.groupingBy(TreePath::getParentPath, IdentityHashMap::new, Collectors.toList()));
    var bounds = subtreeBounds(topology, evidence);
    var indices = new IdentityHashMap<TreePath, Integer>();
    var ranges = new IdentityHashMap<TreePath, List<SubtreeBounds>>();
    var receivers = new IdentityHashMap<TreePath, SubtreeBounds>();
    topology.forEach(owner -> {
      var path = owner.treePath();
      var parent = path.getParentPath();
      if (parent != null) {
        var slot = owner.path().lastStep().orElseThrow();
        if (slot.role() == Role.ARGUMENT) {
          indices.put(path, slot.ordinal());
          ranges.computeIfAbsent(parent, ignored -> new ArrayList<>()).add(Objects.requireNonNull(bounds.get(path)));
        } else if (parent.getLeaf() instanceof MemberSelectTree member
            && JavaProjectionIdentity.sameInstance(owner.tree(), member.getExpression())
            && parent.getParentPath().getLeaf() instanceof MethodInvocationTree invocation
            && JavaProjectionIdentity.sameInstance(invocation.getMethodSelect(), member)) {
          receivers.put(parent.getParentPath(), Objects.requireNonNull(bounds.get(path)));
        }
      }
    });
    ranges.replaceAll((parent, values) -> List.copyOf(values));
    argumentIndices = Collections.unmodifiableMap(indices);
    argumentBounds = Collections.unmodifiableMap(ranges);
    receiverBounds = Collections.unmodifiableMap(receivers);
    for (var operands : groups.values()) {
      var previousEnd = -1L;
      for (var operand : operands) {
        var observed = Objects.requireNonNull(bounds.get(operand));
        if (observed.minimum < previousEnd) {
          conflictingPaths.add(operand);
        }
        previousEnd = Math.max(previousEnd, observed.maximum);
      }
      var followingStart = Long.MAX_VALUE;
      for (var operand : operands.reversed()) {
        var observed = Objects.requireNonNull(bounds.get(operand));
        if (observed.maximum > followingStart) {
          conflictingPaths.add(operand);
        }
        followingStart = Math.min(followingStart, observed.minimum);
      }
    }
  }

  static ParsedOperandOrder capture(List<Owner> topology, JavaSourceEvidence evidence) {
    return new ParsedOperandOrder(topology, evidence);
  }

  boolean conflicts(TreePath path) {
    return conflictingPaths.contains(path);
  }

  int argumentIndex(TreePath child) {
    return argumentIndices.getOrDefault(child, -1);
  }

  long firstArgumentStart(TreePath call) {
    var arguments = argumentBounds.getOrDefault(call, List.of());
    return arguments.isEmpty() || arguments.getFirst().firstStart == Long.MAX_VALUE ? Diagnostic.NOPOS : arguments.getFirst().firstStart;
  }

  boolean overlapsArgument(TreePath call, long start, long end) {
    return argumentBounds.getOrDefault(call, List.of()).stream().anyMatch(bounds -> bounds.minimum < end && start < bounds.maximum);
  }

  boolean receiverWithin(TreePath call, long start, long end) {
    var receiver = receiverBounds.get(call);
    return receiver != null && receiver.minimum <= receiver.maximum && start <= receiver.minimum && receiver.maximum <= end;
  }

  private static Map<TreePath, SubtreeBounds> subtreeBounds(List<Owner> topology, JavaSourceEvidence evidence) {
    var bounds = new IdentityHashMap<TreePath, SubtreeBounds>();
    // Descendants precede their parent in reverse traversal. Each available offset constrains the whole operand's place among its peers.
    topology.reversed().forEach(owner -> {
      var path = owner.treePath();
      var observed = bounds.computeIfAbsent(path, ignored -> new SubtreeBounds());
      observed.include(evidence.rawStart(owner.unit(), owner.tree()), evidence.rawEnd(owner.unit(), owner.tree()),
          owner.source().content().length());
      var parent = path.getParentPath();
      if (parent != null) {
        bounds.computeIfAbsent(parent, ignored -> new SubtreeBounds()).combine(observed);
      }
    });
    return bounds;
  }

  private static final class SubtreeBounds {
    private long firstStart = Long.MAX_VALUE;
    private long minimum = Long.MAX_VALUE;
    private long maximum = Long.MIN_VALUE;

    private void include(long start, long end, int limit) {
      if (start >= 0 && start <= limit) {
        firstStart = Math.min(firstStart, start);
        minimum = Math.min(minimum, start);
        maximum = Math.max(maximum, start);
      }
      if (end >= 0 && end <= limit) {
        minimum = Math.min(minimum, end);
        maximum = Math.max(maximum, end);
      }
    }

    private void combine(SubtreeBounds child) {
      firstStart = Math.min(firstStart, child.firstStart);
      minimum = Math.min(minimum, child.minimum);
      maximum = Math.max(maximum, child.maximum);
    }
  }

  private static boolean isOrderedOperand(Owner owner) {
    if (!(owner.tree() instanceof ExpressionTree)) {
      return false;
    }
    // Value operands are disjoint in source order. Type and method-selector slots may instead overlap written syntax.
    return switch (owner.path().lastStep().orElseThrow().role()) {
      case ARGUMENT, ARRAY_INITIALIZER, ASSIGNED_VARIABLE, BODY, CONDITION, CONSTANT_EXPRESSION, DEFAULT_VALUE, DETAIL, DIMENSION,
          ENCLOSING_EXPRESSION, EXPRESSION, FALSE_EXPRESSION, GUARD, INDEX, INITIALIZER, ITERABLE, LEFT_OPERAND, MONITOR, RESOURCE,
          RIGHT_OPERAND, TRUE_EXPRESSION, YIELDED_VALUE ->
        true;
      default -> false;
    };
  }
}

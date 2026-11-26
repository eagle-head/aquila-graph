package org.aquilagraph.source.admission;

import java.util.stream.Collectors;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.aquilagraph.source.api.SourceCoverageInventory;
import org.aquilagraph.source.api.SourceOwnerPath;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.WrittenExpressionRegion;

/** Binds intact compiler operands to their positions in independently captured written expressions. */
final class WrittenOperandPaths {
  record Parent(SyntaxNode node, SourceOwnerPath original) {
  }

  private record Operand(WrittenExpressionRegion region, WrittenExpressionRegion.Occurrence occurrence) {
    Optional<Parent> enclosing(SyntaxNode operand, Map<String, SyntaxNode> parents) {
      var current = operand;
      for (var step : occurrence.path().reversed()) {
        if (current == null || !current.structuralPath().steps().getLast().equals(step)) {
          return Optional.empty();
        }
        current = parents.get(current.nodeId());
      }
      return Optional.ofNullable(current).filter(region::matches).map(root -> new Parent(root, region.compilerOwner()));
    }
  }

  private final Map<String, Map<SourceOwnerPath, List<Operand>>> operands;

  WrittenOperandPaths(SourceCoverageInventory inventory) {
    operands = inventory.writtenExpressions().stream().flatMap(List::stream)
        .flatMap(region -> region.occurrences().stream()
            .filter(occurrence -> !occurrence.path().isEmpty() && occurrence.compilerOperand().isPresent())
            .map(occurrence -> new Operand(region, occurrence)))
        .collect(Collectors.groupingBy(operand -> operand.region().origin().sourceFileKey(),
            Collectors.groupingBy(operand -> operand.occurrence().compilerOperand().orElseThrow())));
  }

  Optional<Parent> enclosing(SyntaxNode node, SourceOwnerPath original, Map<String, SyntaxNode> parents) {
    return operands.getOrDefault(node.sourceFileKey(), Map.of()).getOrDefault(original, List.of()).stream()
        .flatMap(operand -> operand.enclosing(node, parents).stream()).findFirst();
  }
}

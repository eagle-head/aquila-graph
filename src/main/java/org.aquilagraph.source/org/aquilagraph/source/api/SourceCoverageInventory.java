package org.aquilagraph.source.api;

import org.aquilagraph.source.api.SourceContext.Address;
import org.aquilagraph.source.api.SourceContext.Partition;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.aquilagraph.identity.api.InputSnapshot;
import org.aquilagraph.identity.api.JavaRelease;

/**
 * Written obligations frozen before attribution and translation output.
 *
 * @param snapshot
 *          immutable captured source input
 * @param release
 *          active Java release
 * @param contractIdentity
 *          active language-feature coverage contract identity
 * @param contexts
 *          distinct snapshot-owned contexts in evidence partition order
 * @param writtenExpressions
 *          independent grammar regions, absent when an inventory has no written-expression evidence
 */
public record SourceCoverageInventory(InputSnapshot snapshot, JavaRelease release, String contractIdentity, List<SourceContext> contexts,
    Optional<List<WrittenExpressionRegion>> writtenExpressions) {
  /** Validates snapshot ownership, distinct addresses and partition order. */
  public SourceCoverageInventory {
    Objects.requireNonNull(snapshot, "snapshot");
    Objects.requireNonNull(release, "release");
    Objects.requireNonNull(contractIdentity, "contractIdentity");
    contexts = List.copyOf(Objects.requireNonNull(contexts, "contexts"));
    writtenExpressions = Objects.requireNonNull(writtenExpressions, "writtenExpressions").map(List::copyOf);
    var sourceKeys = new HashSet<String>();
    snapshot.sourceFiles().forEach(source -> sourceKeys.add(source.sourceFileKey()));
    var addresses = new HashSet<Address>();
    var expectedWildcards = new HashSet<Address>();
    var observedWildcards = new HashSet<Address>();
    var partition = Partition.TREE;
    for (var context : contexts) {
      if (!sourceKeys.contains(context.address().sourceFileKey()) || !addresses.add(context.address())
          || context.address().partition().compareTo(partition) < 0) {
        throw new IllegalArgumentException("Written inventory requires unique ordered snapshot-owned contexts");
      }
      var address = context.address();
      partition = address.partition();
      context.expectedImportWildcard().ifPresent(expectedWildcards::add);
      if (context.isImportWildcard()) {
        observedWildcards.add(address);
      }
    }
    if (!expectedWildcards.equals(observedWildcards)) {
      throw new IllegalArgumentException("An import wildcard must belong to the outer selector of its original on-demand declaration");
    }
    for (var region : writtenExpressions.stream().flatMap(List::stream).toList()) {
      var source = snapshot.sourceFiles().stream().filter(file -> file.sourceFileKey().equals(region.origin().sourceFileKey())).findFirst()
          .orElse(null);
      if (source == null || region.origin().endOffsetExclusive() > source.content().length()
          || contexts.stream()
              .filter(context -> context.address().partition() == Partition.WRITTEN_EXPRESSION
                  && context.address().sourceFileKey().equals(region.origin().sourceFileKey())
                  && context.address().ownerPath().equals(region.compilerOwner()) && context.origins().equals(List.of(region.origin())))
              .count() != 1) {
        throw new IllegalArgumentException("Every written expression region requires its exact independent source obligation");
      }
    }
  }
}

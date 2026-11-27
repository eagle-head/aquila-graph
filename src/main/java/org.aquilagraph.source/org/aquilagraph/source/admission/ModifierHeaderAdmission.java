package org.aquilagraph.source.admission;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import org.aquilagraph.identity.api.SourceFile;
import org.aquilagraph.identity.api.SourceSpan;
import org.aquilagraph.source.api.JavaAstAggregate;
import org.aquilagraph.source.api.JavaDeclarationModifier;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.ModifierEncounter;
import org.aquilagraph.source.api.ModifierHeader;
import org.aquilagraph.source.api.ModifierHeader.Owner;
import org.aquilagraph.source.api.SourceContext;
import org.aquilagraph.source.api.SourceContext.Partition;
import org.aquilagraph.source.api.SourceContext.Address;
import org.aquilagraph.source.api.SourceCoverageInventory;
import org.aquilagraph.source.api.SourceOwnerPath;
import org.aquilagraph.source.api.SourceOwnerPath.Role;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxValue.LocalDeclaration;
import org.aquilagraph.source.api.SyntaxValue.ModifierKeyword;

/** Reconciles retained header slots with parse-time encounters and the captured physical source. */
final class ModifierHeaderAdmission {
  private static final int ORIGINAL_TREE_COUNT = 1;

  private ModifierHeaderAdmission() {
  }

  static void validatePopulation(SourceCoverageInventory inventory, CoverageContextIndex contexts) {
    var sources = inventory.snapshot().sourceFiles().stream().collect(Collectors.toMap(SourceFile::sourceFileKey, SourceFile::content));
    var tokens = new HashMap<String, JavaSourceTokens>();
    for (var parsed : inventory.contexts()) {
      if (parsed.address().partition() == Partition.TREE
          && parsed.feature().filter(kind -> JavaSourceKind.MODIFIERS.name().equals(kind.identifier())).isPresent()) {
        var encounters = parsed.origins().isEmpty()
            ? unlocatedEncounters(contexts, parsed)
            : physicalEncounters(contexts, parsed, sources, tokens);
        if (!encounters.equals(parsed.modifierEncounters())) {
          throw new IllegalArgumentException("Modifier inventory contradicts the original physical header");
        }
      }
    }
  }

  static void validate(JavaAstAggregate aggregate, CoverageContextIndex contexts, SourceCoverageInventory inventory) {
    for (var declaration : aggregate.nodes()) {
      if (declaration.value() instanceof Owner owner) {
        validateDeclaration(aggregate, contexts, declaration, owner);
      }
    }
    if (!contexts.auxiliaryBodyOrigins().locals().isEmpty()) {
      validateAuxiliary(aggregate, contexts, inventory);
    }
  }

  private record VariableStart(String file, SourceOwnerPath parent, Role role, long offset) {
    static Optional<VariableStart> from(SourceContext variable) {
      return variable.origins().stream().findFirst()
          .map(origin -> new VariableStart(origin.sourceFileKey(), variable.address().ownerPath().parent().orElseThrow(),
              variable.address().ownerPath().lastStep().orElseThrow().role(), origin.startOffset()));
    }
  }

  private static void validateAuxiliary(JavaAstAggregate aggregate, CoverageContextIndex contexts, SourceCoverageInventory inventory) {
    var locals = contexts.auxiliaryBodyOrigins().locals();
    var originalOwners = new HashMap<VariableStart, Address>();
    inventory.contexts().stream()
        .filter(original -> original.address().partition() == Partition.TREE
            && original.feature().filter(kind -> JavaSourceKind.VARIABLE.name().equals(kind.identifier())).isPresent())
        .forEach(original -> VariableStart.from(original)
            .ifPresent(start -> originalOwners.merge(start, original.address(),
                (left, right) -> left.ownerPath().lastStep().orElseThrow().ordinal() <= right.ownerPath().lastStep().orElseThrow().ordinal()
                    ? left
                    : right)));
    var parsedAddresses = locals.stream().collect(Collectors.toMap(local -> local.node().nodeId(), local -> local.original().address()));
    for (var occurrence : locals) {
      var original = occurrence.original();
      var node = occurrence.node();
      if (node.origin().isPresent() && !original.origins().contains(node.origin().orElseThrow())) {
        throw new IllegalArgumentException("An auxiliary local contradicts its original declaration interval");
      }
      var expected = VariableStart.from(original).map(originalOwners::get).orElse(original.address());
      var first = aggregate.modifierOwner(node.nodeId()).orElseThrow();
      if (!expected.equals(parsedAddresses.get(first.nodeId()))) {
        throw new IllegalArgumentException("An auxiliary local must resolve to its original first declarator");
      }
      var parsed = parsedHeader(contexts, original.address().sourceFileKey(), original.address().ownerPath());
      if (!first.value(LocalDeclaration.class).modifierHeader().equals(ModifierHeader.withoutOccurrences(parsed.modifierEncounters()))) {
        throw new IllegalArgumentException("An auxiliary local must preserve its original unlocated modifier slots");
      }
    }
  }

  private static void validateDeclaration(JavaAstAggregate aggregate, CoverageContextIndex contexts, SyntaxNode declaration, Owner owner) {
    var original = aggregate.writtenSourceAssociation(declaration.nodeId());
    var file = declaration.sourceFileKey();
    if (original.isEmpty() && owner.modifierHeader().equals(ModifierHeader.EMPTY)
        && contexts.at(Partition.TREE, file, SourceOwnerPath.root()).isEmpty()) {
      return;
    }
    var association = original.orElseThrow(() -> new IllegalArgumentException("A modifier header requires its original parsed owner"));
    var parsed = parsedHeader(contexts, file, association.ownerPath());
    var physical = aggregate.modifierOwner(declaration.nodeId()).orElseThrow();
    if (!((Owner) physical.value()).modifierHeader().extent().equals(parsed.origins().stream().findFirst())) {
      throw new IllegalArgumentException("The physical modifier range contradicts its original parsed header");
    }
    validateSlots(physical, parsed.modifierEncounters());
    if (owner.modifierHeader().shared()) {
      var first = aggregate.writtenSourceAssociation(physical.nodeId()).orElseThrow();
      var header = parsedHeader(contexts, physical.sourceFileKey(), first.ownerPath());
      if (!parsed.origins().equals(header.origins()) || !parsed.modifierEncounters().equals(header.modifierEncounters())) {
        throw new IllegalArgumentException("Shared declarators require the same original modifier header and keyword encounters");
      }
    }
  }

  private static SourceContext parsedHeader(CoverageContextIndex contexts, String file, SourceOwnerPath declaration) {
    var trees = contexts.at(Partition.TREE, file, declaration.child(Role.MODIFIERS, 0));
    if (trees.size() != ORIGINAL_TREE_COUNT) {
      throw new IllegalArgumentException("A declaration requires one independent modifier tree");
    }
    return trees.getFirst();
  }

  private static void validateSlots(SyntaxNode physical, List<ModifierEncounter> expected) {
    var layout = ((Owner) physical.value()).modifierHeader();
    if (layout.slots().size() != expected.size()) {
      throw new IllegalArgumentException("The physical modifier layout contradicts the original keyword count");
    }
    var children = physical.children(SyntaxRole.MODIFIER_KEYWORD).iterator();
    for (var i = 0; i < expected.size(); i++) {
      var encounter = expected.get(i);
      var slot = layout.slots().get(i);
      if (slot.verified()) {
        var child = children.next();
        if (!encounter.keyword().equals(Optional.of(child.value(ModifierKeyword.class).keyword()))
            || !encounter.origin().equals(child.origin())) {
          throw new IllegalArgumentException("A verified modifier keyword contradicts its original spelling or physical slot");
        }
      } else if (!slot.unlocated().equals(encounter.keyword())) {
        throw new IllegalArgumentException("An unlocated modifier contradicts the independently known spelling");
      }
    }
  }

  private static List<ModifierEncounter> unlocatedEncounters(CoverageContextIndex contexts, SourceContext parsed) {
    var file = parsed.address().sourceFileKey();
    var declaration = parsed.address().ownerPath().parent().orElseThrow();
    var flags = contexts.at(Partition.WRITTEN_PROPERTY, file, declaration).stream()
        .filter(context -> context.address().role().endsWith("#getModifiers()")).flatMap(context -> context.writtenValue().stream())
        .flatMap(value -> value.items().stream()).flatMap(item -> item.modifierFlags().stream()).findFirst().orElse(List.of());
    if (flags.isEmpty() || hasImplicitVariableFlags(contexts, file, declaration)) {
      return List.of();
    }
    return ModifierKeywordTokens.unlocated(flags.stream().map(
        flag -> JavaDeclarationModifier.fromSpelling(flag).orElseThrow(() -> new IllegalArgumentException("Unknown parsed modifier flag")))
        .toList());
  }

  private static boolean hasImplicitVariableFlags(CoverageContextIndex contexts, String file, SourceOwnerPath declaration) {
    if (declaration.lastStep().filter(step -> step.role() == Role.MEMBER).isEmpty() || contexts.at(Partition.TREE, file, declaration)
        .stream().noneMatch(tree -> tree.feature().filter(kind -> JavaSourceKind.VARIABLE.name().equals(kind.identifier())).isPresent())) {
      return false;
    }
    var parent = contexts.at(Partition.TREE, file, declaration.parent().orElseThrow()).stream().flatMap(tree -> tree.feature().stream())
        .findFirst();
    if (parent.filter(kind -> JavaSourceKind.RECORD.name().equals(kind.identifier())).isPresent()) {
      return true;
    }
    return parent.filter(kind -> JavaSourceKind.ENUM.name().equals(kind.identifier())).isPresent()
        && contexts.at(Partition.TREE, file, declaration.child(Role.DECLARED_TYPE, 0)).stream().allMatch(type -> type.origins().isEmpty());
  }

  private static List<ModifierEncounter> physicalEncounters(CoverageContextIndex contexts, SourceContext parsed,
      Map<String, String> sources, Map<String, JavaSourceTokens> tokens) {
    var file = parsed.address().sourceFileKey();
    var path = parsed.address().ownerPath();
    var source = Objects.requireNonNull(sources.get(file), "Missing captured source for the modifier header");
    var extent = parsed.origins().getFirst();
    if (parsed.origins().size() != 1 || extent.endOffsetExclusive() > source.length()) {
      throw new IllegalArgumentException("The original modifier header requires one extent within its captured source");
    }
    var annotations = new ArrayList<SourceSpan>();
    for (var index = 0;; index++) {
      var entries = contexts.at(Partition.TREE, file, path.child(Role.ANNOTATION, index));
      if (entries.isEmpty()) {
        break;
      }
      annotations.addAll(entries.getFirst().origins());
    }
    var view = tokens.computeIfAbsent(file, ignored -> JavaSourceTokens.capture(source));
    return ModifierKeywordTokens.encounters(view.forParsedRange(extent), extent, annotations);
  }
}

package org.aquilagraph.frontend.internal;

import java.util.Objects;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.Tree.Kind;
import com.sun.source.tree.VariableTree;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.aquilagraph.identity.api.SourceSpan;
import java.util.Set;
import org.aquilagraph.frontend.internal.JavaCoverageTopology.Owner;
import org.aquilagraph.source.admission.JavaSourceTokens;
import org.aquilagraph.source.admission.ModifierKeywordTokens;
import org.aquilagraph.source.api.JavaDeclarationModifier;
import org.aquilagraph.source.api.JavaSourceKind;
import org.aquilagraph.source.api.ModifierEncounter;
import org.aquilagraph.source.api.ModifierHeader;
import org.aquilagraph.source.api.ModifierHeader.Slot;
import org.aquilagraph.source.api.SyntaxChild;
import org.aquilagraph.source.api.SyntaxKind;
import org.aquilagraph.source.api.SyntaxNode;
import org.aquilagraph.source.api.SyntaxRole;
import org.aquilagraph.source.api.SyntaxStructuralPath;
import org.aquilagraph.source.api.SyntaxType.NotApplicable;
import org.aquilagraph.source.api.SyntaxValue.ModifierKeyword;

/** Preserves the original modifier grammar and the physical owner of each split variable declaration. */
final class ParsedModifierHeaders {
  private record ParsedHeader(Optional<SourceSpan> extent, List<ModifierEncounter> encounters) {
    private static final ParsedHeader ABSENT = new ParsedHeader(Optional.empty(), List.of());
  }

  private final Map<ModifiersTree, ParsedHeader> originalHeaders;
  private final Set<Tree> shared = Collections.newSetFromMap(new IdentityHashMap<>());

  ParsedModifierHeaders(List<Owner> owners, Map<CompilationUnitTree, JavaSourceTokens> tokens, JavaSourceEvidence evidence) {
    var encountered = new IdentityHashMap<ModifiersTree, ParsedHeader>();
    var variableStarts = new IdentityHashMap<Tree, Set<Long>>();
    for (var owner : owners) {
      if (owner.tree() instanceof VariableTree variable && owner.origin().isPresent()) {
        if (isLaterDeclarator(owner, variableStarts)) {
          shared.add(variable);
        }
      }
      if (owner.tree() instanceof ModifiersTree modifiers) {
        var input = Objects.requireNonNull(tokens.get(owner.unit()), "Missing token snapshot for the original unit");
        encountered.put(modifiers, capture(owner, modifiers, input, evidence));
      }
    }
    originalHeaders = Collections.unmodifiableMap(encountered);
  }

  private static boolean isLaterDeclarator(Owner owner, Map<Tree, Set<Long>> variableStarts) {
    var starts = variableStarts.computeIfAbsent(owner.treePath().getParentPath().getLeaf(), ignored -> new HashSet<>());
    return !starts.add(owner.origin().orElseThrow().startOffset());
  }

  private static ParsedHeader capture(Owner owner, ModifiersTree modifiers, JavaSourceTokens tokens, JavaSourceEvidence evidence) {
    if (owner.origin().isPresent()) {
      var annotations = modifiers.getAnnotations().stream()
          .flatMap(annotation -> evidence.origin(owner.unit(), owner.source(), annotation).stream()).toList();
      var extent = owner.origin().orElseThrow();
      return new ParsedHeader(owner.origin(), ModifierKeywordTokens.encounters(tokens.forParsedRange(extent), extent, annotations));
    }
    var flags = modifiers.getFlags();
    var parent = owner.treePath().getParentPath();
    if (flags.isEmpty() || JavaEnumConstantSyntax.isConstant(parent, evidence) || (parent.getLeaf() instanceof VariableTree
        && parent.getParentPath() != null && parent.getParentPath().getLeaf() instanceof ClassTree type && type.getKind() == Kind.RECORD)) {
      return ParsedHeader.ABSENT;
    }
    var unlocated = ModifierKeywordTokens.unlocated(flags.stream().map(flag -> JavaDeclarationModifier.valueOf(flag.name())).toList());
    return new ParsedHeader(Optional.empty(), unlocated);
  }

  List<ModifierEncounter> encounters(Tree tree) {
    return originalHeaders.getOrDefault(tree, ParsedHeader.ABSENT).encounters();
  }

  ModifierHeader auxiliary(VariableTree variable) {
    return shared.contains(variable) ? ModifierHeader.SHARED : ModifierHeader.withoutOccurrences(encounters(variable.getModifiers()));
  }

  ModifierHeader project(Tree declaration, ModifiersTree modifiers, SyntaxStructuralPath parent, List<SyntaxChild> children) {
    if (shared.contains(declaration)) {
      return ModifierHeader.SHARED;
    }
    var header = originalHeaders.getOrDefault(modifiers, ParsedHeader.ABSENT);
    var layout = new ArrayList<Slot>();
    for (var slot : header.encounters()) {
      layout.add(projectSlot(slot, parent, layout.size(), children));
    }
    return new ModifierHeader(false, header.extent(), layout);
  }

  private static Slot projectSlot(ModifierEncounter encounter, SyntaxStructuralPath parent, int position, List<SyntaxChild> children) {
    if (encounter.origin().isEmpty()) {
      return new Slot(false, encounter.keyword());
    }
    var origin = encounter.origin().orElseThrow();
    var child = SyntaxNode.source(origin.sourceFileKey(), parent.child(SyntaxRole.MODIFIER_KEYWORD, position),
        JavaSourceKind.MODIFIER_KEYWORD, SyntaxKind.MODIFIER_KEYWORD, NotApplicable.INSTANCE,
        new ModifierKeyword(encounter.keyword().orElseThrow()), List.of(), Optional.empty(), origin);
    children.add(new SyntaxChild(SyntaxRole.MODIFIER_KEYWORD, position, child));
    return Slot.LOCATED;
  }
}

package org.aquilagraph.source.api;

import org.aquilagraph.source.api.SyntaxValue.RecordComponentDeclaration;

import org.aquilagraph.source.api.SyntaxValue.ReceiverParameter;

import org.aquilagraph.source.api.SyntaxValue.VariableDeclaration;

import org.aquilagraph.source.api.SyntaxValue.TypeDeclaration;

import org.aquilagraph.source.api.SyntaxValue.ParameterDeclaration;

import org.aquilagraph.source.api.SyntaxValue.LocalDeclaration;

import org.aquilagraph.source.api.SyntaxValue.ExecutableDeclaration;

import java.util.List;
import org.aquilagraph.identity.api.SourceSpan;
import java.util.Objects;
import java.util.Optional;

/**
 * Layout of a physical modifier header. Each slot has the original keyword ordinal. A shared declarator resolves its header through its
 * admitted sibling group.
 *
 * @param shared
 *          whether an earlier declarator owns the physical header
 * @param extent
 *          original range of the modifiers tree, when available on a physical declaration
 * @param slots
 *          ordered keyword slots on the physical owner
 */
public record ModifierHeader(boolean shared, Optional<SourceSpan> extent, List<Slot> slots) {
  static final String FIELD_NAME = "modifierHeader";

  /** An owned header with no written keyword. */
  public static final ModifierHeader EMPTY = new ModifierHeader(false, Optional.empty(), List.of());
  /** A later declarator in a shared header. */
  public static final ModifierHeader SHARED = new ModifierHeader(true, Optional.empty(), List.of());

  /** Copies and checks the keyword layout. */
  public ModifierHeader {
    Objects.requireNonNull(extent, "extent");
    slots = List.copyOf(slots);
    if (shared && (extent.isPresent() || !slots.isEmpty())) {
      throw new IllegalArgumentException("Only the physical owner can carry a modifier range or slots");
    }
  }

  /**
   * Describes an owned header when its original grammatical encounters cannot be published as physical source children.
   *
   * @param encounters
   *          original encounters in grammatical order
   * @return owned slots with all justified spellings and no physical children
   */
  public static ModifierHeader withoutOccurrences(List<ModifierEncounter> encounters) {
    return new ModifierHeader(false, Optional.empty(), encounters.stream().map(encounter -> new Slot(false, encounter.keyword())).toList());
  }

  boolean contains(SourceSpan constituent) {
    return constituent.length() > 0 && extent.filter(range -> range.sourceFileKey().equals(constituent.sourceFileKey())
        && range.startOffset() <= constituent.startOffset() && constituent.endOffsetExclusive() <= range.endOffsetExclusive()).isPresent();
  }

  /** Declaration with an independently observable written header. */
  public sealed interface Owner permits ExecutableDeclaration, LocalDeclaration, ParameterDeclaration, ReceiverParameter,
      RecordComponentDeclaration, TypeDeclaration, VariableDeclaration {
    /**
     * Returns the physical layout or the association with the first declarator.
     *
     * @return owned or shared modifier header
     */
    ModifierHeader modifierHeader();
  }

  /**
   * State at one grammatical keyword position.
   * 
   * @param verified
   *          whether the physical keyword child is present
   * @param unlocated
   *          independently known keyword when location is missing
   */
  public record Slot(boolean verified, Optional<JavaDeclarationModifier> unlocated) {
    /** A slot whose spelling and location are supplied by its typed child. */
    public static final Slot LOCATED = new Slot(true, Optional.empty());

    /** Enforces a single spelling authority for a located slot. */
    public Slot {
      Objects.requireNonNull(unlocated, "unlocated");
      if (verified && unlocated.isPresent()) {
        throw new IllegalArgumentException("A located modifier derives its spelling from its keyword child");
      }
    }
  }
}

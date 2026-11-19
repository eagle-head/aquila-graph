# AGENTS.md

## Instruction Precedence

- Follow all active global Codex instructions unless a more specific instruction within this repository explicitly overrides them.
- Local instructions supplement global instructions by default. The absence of a local rule does not override a global rule.
- A nested `AGENTS.md` or `AGENTS.override.md` may override repository-level rules only within its directory tree.

## Scope

These instructions apply to the entire directory tree rooted at this file. More specific `AGENTS.md` or `AGENTS.override.md` files in descendant directories may add to or override these rules for their own scope.

## Diagrams Directory: Explicit Requests Only

- Exclude `diagrams/` and all of its contents from every task and analysis unless the user explicitly and directly requests work on that directory or its contents.
- Do not consult, inspect, review, validate, render, modify, or use that directory as evidence or architectural authority during other work. Exclude it from repository searches and analysis; ignore incidental results from it.
- References to `diagrams/` in other documents, architecture-related work, and changes to code or documentation do not authorize diagram work or require diagram synchronization.
- The diagram-specific rules below apply only after an explicit and direct user request about `diagrams/` or its contents. They never require consulting the directory during unrelated work.

## CodeGraph Location

- Keep the CodeGraph index at `D:\Projects\aquila-graph\aquila-graph\.codegraph`; use `D:\Projects\aquila-graph\aquila-graph` as the CodeGraph project path.
- Index the repository root so all production modules and test consumers share one project. Do not place CodeGraph metadata inside production or test source directories.
- After source moves, renames, or removals, refresh the existing root index with `codegraph index D:\Projects\aquila-graph\aquila-graph` and verify that indexed paths resolve to current files. Do not create separate indexes for individual modules.
- Before initializing CodeGraph or reporting that no index exists, search the entire repository tree for directories named `.codegraph`.

## Language

- Write all new or materially revised repository content stored outside chat in United States English.
- This rule applies to source code identifiers, code comments, documentation, diagrams, configuration, schemas, tests, fixtures, commit messages, logs, generated text, and other artifacts stored in the repository.
- Chat and other conversational responses have no fixed language. Respond in the language and regional variety used by the user unless the user requests another language. Preserve established technical terms when translating them would be inaccurate, ambiguous, or unnatural.
- Preserve non-English text in repository content only when it is a load-bearing external value, such as an exact protocol field, quoted source passage, legal name, or compatibility fixture. Explain the exception in United States English within the relevant repository content.

## Third-Party Library Source

- Do not modify the source code of any third-party library, including installed, vendored, or copied source.
  An exception requires an explicit user request for the change and a separate explicit user authorization
  during execution, before editing the library source.
- When investigating a problem involving a third-party library, reproduce the case directly with the unmodified
  library version used by the project. Use the same input and relevant settings as the failing case.
- If the library causes the problem, document it as a limitation with the library version, reproduction steps,
  and observed result. Do not implement a workaround.
- If project code causes the problem, fix it at its source in the project.

## Supported Validation Platforms

- Windows and Linux are the project's required build, integration, and acceptance platforms.
- macOS is outside the project's objectives, implementation commitments, validation campaigns, and acceptance criteria because no macOS machine is available.
- Do not add macOS obligations, retain macOS as pending verification, or block a task or epic on missing macOS evidence. Generic non-Windows code and command compatibility do not establish a macOS support commitment.
- Reintroduce macOS only after an explicit user decision confirms an actual available host and defines the intended scope. Update the owning contracts before making or verifying any macOS claim.

## Platform-Specific Build Commands

- When showing repository build commands, use `make <target>` for Linux and `.\Invoke-Build.ps1 <target>` for Windows.
- Use the [build quality guide](docs/build-quality.md#commands) for the available targets and their validation responsibilities.

## Validation After Removals

- Follow the current [development verification scope](docs/build-quality.md#development-verification-scope). Real-environment integration campaigns are deferred until a new explicit user decision; removals, task completion, reviews, or acceptance readiness do not reactivate them.
- When test execution is authorized, validate removals against the complete active isolated scope at acceptance readiness, using focused checks during corrections. Follow the [validation cadence](docs/build-quality.md#validation-cadence) and [removal validation procedure](docs/build-quality.md#validation-after-removals), and report deferred integrated verification separately.

## Coverage Freshness

- Before accepting changed code or tests, regenerate JaCoCo coverage for the final candidate with the `coverage` build target. This is an acceptance requirement, not a command to rerun the complete unit suite after each intermediate correction. Follow the [validation cadence](docs/build-quality.md#validation-cadence) and [coverage freshness procedure](docs/build-quality.md#coverage-freshness).

## Diagram Paths and Filenames (Explicit Requests Only)

- Treat every diagram path as one semantic identifier composed of its directories and filename.
- Use directories to identify the diagram category or modeling scope, and use the filename only for the distinct subject represented within that context.
- Do not repeat in a filename information already expressed by its directory path. In particular, omit redundant terms such as `diagram`, `use-case`, `component`, or another diagram category when the containing directories already provide that meaning.
- Choose the destination directory before naming a new or renamed diagram, then evaluate the filename in the context of the complete target path.
- Example: use `diagrams/use-case/aquila-graph-priority.puml`, not `diagrams/use-case/aquila-graph-priority-use-case-diagram.puml`.

## Diagram Navigation (Explicit Requests Only)

- Before creating, selecting, reviewing, or modifying a diagram, consult the local `diagrams/README.md` index. The ignored diagram directory is not included in public checkouts; if it is unavailable, report that limitation before diagram work.
- Use the routing triggers in the index to identify the appropriate view, its model, and its companion documentation.
- Update the index in the same change whenever a diagram is added, renamed, moved, or removed, or when its routing triggers or scope change materially.
- Keep the index limited to navigation and scope discrimination. Record model-specific explanations in the companion documentation located with the diagram.

## Repository Content

- Keep versioned documentation limited to current contracts, design decisions, build and deployment instructions, navigation, and outstanding product requirements.
- Keep public documentation in `docs/`. Store internal epics, task plans, prompts, detailed roadmaps, and review procedures in the ignored root `private-docs/` directory. When those local materials are available and relevant to an explicitly requested task, use `private-docs/README.md` for navigation.
- Keep `diagrams/` local and ignored by Git. Preserve its canonical sources on disk when changing Git tracking. Private materials require a separate backup or private version-control location; this repository does not track their future revisions.
- Public documentation must not depend on private documents or local diagrams. Preserve shared product contracts in `docs/` and update links when moving internal materials.
- For explicitly requested diagram work, keep one canonical source for each diagram. Put generated previews and exports under ignored build output such as `target/diagrams/`.
- Use Git history for previous versioned source and document revisions. Do not commit source snapshots, copied repository trees, review packets, session logs, or repeated historical exports.
- When removing or consolidating documentation, preserve applicable contracts and outstanding requirements in their owning documents and update inbound links.

## Evidence and Inference

- Support every substantive factual claim in user-facing responses and project documentation with a verifiable reference.
- Prefer primary sources. For local evidence, identify the exact file and the narrowest useful locator, such as a line, section, symbol, or page. For external evidence, provide a stable direct link to the source.
- End every substantive user-facing response with a `References` section containing the sources and verification evidence used.
- Never fabricate a citation, locator, command result, test result, or source relationship.
- Clearly label any claim that cannot be directly verified as `Inference:`. State the verified observations on which the inference depends and do not present the inference as established fact.
- Distinguish source statements, observed system behavior, and interpretation. A source establishes what the source says; it does not automatically establish actual system behavior.

## Evidence-Type Separation

- Match the verification method to the claim being made.
- Validate textual claims through source inspection, citation accuracy, and explicit argument. Do not create unit tests, integration tests, fixtures, benchmarks, executable scripts, hashes, or runtime checks to claim that prose is semantically true, complete, or well supported.
- Validate executable behavior through applicable code inspection, contracts, builds, static analysis, tests, and runtime observation. Do not treat prose, diagrams, plans, citations, or documentation review as proof that code behaves correctly.
- A mechanical tool may check only the property it actually observes. For example, a Markdown checker may establish formatting compliance, and a diagram parser may establish whether the diagram can be parsed; neither establishes the truth of the document or model.
- Do not add verifiable references, citations, source URLs, bibliography entries, or evidence narratives to comments in executable source code, tests, or scripts.
- Keep executable comments limited to local intent, invariants, constraints, and non-obvious implementation behavior.
- Record references and evidence for implementation decisions in auxiliary documentation, such as ADRs, design notes, evidence records, traceability documents, or research notes. Link the auxiliary document to the relevant durable component or decision without copying its bibliography into executable comments.

## References

- OpenAI Docs, [Custom instructions with AGENTS.md](https://learn.chatgpt.com/docs/agent-configuration/agents-md).

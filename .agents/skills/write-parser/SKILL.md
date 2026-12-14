---
name: write-parser
description: >
  Write, extend or fix Groovy parsers that translate source content (DOCX, XML, JSON, CSV, exports of other CCM
  tools, ...) into the Quadient Inspire Migration Model in the migration examples project. Use when asked to create,
  update, debug or extend a parser, importer, field mapping or source-to-model transformation, or to analyse a
  source format for migration.
compatibility: Requires the migration examples project (JDK + Gradle) with a reachable migration database; deployment needs Inspire Designer or Interactive
---

# Parser Development

You build parsers that migrate content from CCM (Customer Communications Management) systems to Quadient Inspire.
A parser reads source files and stores Migration Model objects (templates, blocks, variables, styles, display rules,
images, ...) in the migration database; the rest of the migration stack deploys them to Inspire.

## Mindset

- **Every format is different.** Decide the approach from the actual samples, not from another parser. The examples
  reference shows how one parser solved specific problems — take ideas from it, do not copy its structure.
- **Coverage over perfection.** A parser that handles 90 % of the content well and makes the remaining 10 % visible
  beats one that handles 100 % of a few samples and silently loses content elsewhere.
- **Never drop content silently.** When something cannot be translated, keep a trace in the model (skip with a reason,
  a skipped display rule without definition that keeps the source in `originContent`, a custom field) and log a
  warning with the source location.
- **Verify by running.** A parser is not done until it ran against the samples and you inspected what it stored.

## Workflow

### 1. Understand the source

- Ask for (or locate) samples, the format name and the expected scope: analysis only, a basic parser (e.g. text,
  paragraphs, styles) or a complete one. Do not invent source data.
- Survey **all** samples, not just one: list the structures that occur (element/tag/record types, field kinds,
  expression syntax, layout constructs) with counts. A small throwaway script is usually the fastest way. This
  inventory drives the mapping and shows early which constructs are rare and which matter.
- Look for existing tools for the format (libraries already on the classpath — e.g. Apache POI for Office files —
  or public specs) before writing low-level parsing.

### 2. Map to the Migration Model

For each relevant source construct decide its model counterpart, or that it is out of scope. Typical questions:

- What is a template, what are reusable blocks, what is just inline content (`internal` blocks)?
- How are styles defined and inherited in the source, and how are they deduplicated?
- How are data fields referenced, and is the data structure (variable structure, arrays) known?
- Are there conditions/expressions, and which of them can be translated to display rules?
- What is positioned (pages, areas) and what flows?

Share the mapping (or the open questions) with the user before building a large parser; it is the cheapest point to
correct course.

### 3. Implement in slices

Start with the skeleton (files → templates → plain paragraphs), run it, then add one construct at a time (styles,
variables, tables, conditions, images, layout, ...), running after each step. See [Script conventions](#script-conventions)
for file layout and the [Migration API](references/MIGRATION-API.md) for builders.

### 4. Run and verify

See [Running and verifying](#running-and-verifying). After each run check: the script finished, warnings make sense,
object counts match the inventory, and a few objects inspected in detail look right.

### 5. Test

Add unit tests for non-trivial translation logic (expression parsing, style resolution, structural heuristics) in
`src/test/groovy/...` next to the parser's package. Build small inputs in code rather than relying on large sample
files, and use `com.quadient.migration.example.Utils.mockMigration()` as the migration. Run them with the Gradle
`test` task.

### 6. Report back

Summarise what is covered, what is skipped or approximated (and how it is marked in the model), and what remains
open. Point out source constructs that need a decision from the user.

## Running and verifying

### Configuration

Scripts read two config files from `migration-examples/src/main/resources/`:

- `migration-config.toml` — DB, storage and Inspire connection. **Read it, never change it.** If it is missing, ask
  the user.
- The active project config — the file named in `active-project-config` (default `project-config.toml`). It defines
  the project name, input data path, target folders, base template, output (Designer/Interactive) and `[context]`
  parser settings.

**Never modify the user's config files.** For your own runs create a copy of the active project config named
`agent-<format>-project-config.toml` in the same folder (the `*project-config.toml` pattern is git-ignored) and in it:

- set a distinct `name` (e.g. `agent-<format>`) — DB data is scoped by project name, so your runs cannot disturb the
  user's project;
- point `inputDataPath` at the samples;
- keep the rest; change `defaultTargetFolder` only to a folder the user agreed on before deploying.

Select the copy per run with the `--active-project-config` script argument; do not edit `active-project-config`.

### Running scripts

Every script with `//!` frontmatter is a Gradle task named after its file. From the repository root:

```bash
./gradlew :migration-examples:<ScriptName> -PscriptArgs="--active-project-config agent-<format>-project-config.toml"
```

(If `migration-examples` is the root project, drop the `:migration-examples:` prefix. On Windows use `gradlew.bat`.
If Gradle fails with "Unable to establish loopback connection" in a sandbox, add `--no-daemon`.)

### Inspecting results

- **Logs** of the parse run: warnings for unsupported or approximated content.
- **`Validate`** script: fails on references to missing objects.
- **Mapping exports** (`Export Document Objects`, `Export Variables`, `Export Text Styles`, ... in `common/mapping/`)
  write CSVs of the stored objects, including skip flags and reasons — a quick overview without writing code.
- **Reports** in `common/report/`: Complexity Report (per-object content metrics), Display Rule Report (translated vs.
  untranslated rules with `originContent`).
- **A throwaway inspection script** using the repositories (`listAll`, `find`, `findUsages`) when you need to look at
  specific content. Keep it out of the parser's package and delete it when done. Prefer this over querying the DB
  directly.
- Re-running the parser overwrites objects with the same IDs. Objects whose IDs changed between versions stay in the
  DB; to start clean, run `Destroy` (deletes all data of the project, asks for confirmation on stdin) — **only** with
  `--active-project-config` pointing to your agent copy, never with the user's config.

### Deploying (optional, ask first)

Deployment shows how Inspire accepts the output (`DeployStyles`, then `DeployDocumentObjects`; errors and warnings
per object are logged and written to the deployment report). It writes to a real Designer/Interactive environment,
so **ask the user before the first deployment** and deploy only with your agent project config into the agreed target
folder. Further deployments in the same session with the same config need no new confirmation.

## Script conventions

- The entry script starts with frontmatter, which registers it as a Gradle task and in the migration app:

  ```groovy
  //! ---
  //! displayName: Parse <Format>
  //! category: Parser
  //! description: Parses <format> files from the project input path into the migration model.
  //! sourceFormat: <Format>
  //! ---
  package com.quadient.migration.example.<format>
  ```

- Keep the entry script short (init migration, call the parser, `migration.mappingRepository.applyAll()` so that the
  user's persisted mappings are re-applied) and put the logic into helper scripts/classes in a package per format,
  split by concern once it grows (e.g. `parser/`, `style/`, `report/`, `util/`).
- Make re-runs deterministic: same input → same IDs. Mappings, deployment tracking and reports depend on it.
- Put format options a user might want to tune into the project config `[context]` table rather than hard-coding them.

## References

- [Migration Library API](references/MIGRATION-API.md) — builders, repositories, model objects.
- [Examples & Patterns](references/EXAMPLES.md) — situations met while writing the DOCX parser and how they were
  solved; read it for ideas, not as a template.

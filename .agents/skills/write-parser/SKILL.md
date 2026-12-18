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
- **Translate everything, hide nothing.** Aim to translate all content of the samples, knowing the parser is only as
  complete as the samples (or format documentation) it was written from. Whatever it cannot translate, whether a
  construct the target cannot express or one it first meets in files beyond the samples, leaves a trace in the model;
  drop only what you classified as noise. See [Handling what the parser does not support](#handling-what-the-parser-does-not-support).
- **Verify by running.** A parser is not done until it ran against the samples and you inspected what it stored.

## Workflow

### 1. Understand the source

- Ask for (or locate) samples, the format name and the expected scope: analysis only, a basic parser (e.g. text,
  paragraphs, styles) or a complete one. Do not invent source data.
- Survey **all** samples, not just one: list the structures that occur (element/tag/record types, attributes, field
  kinds, expression syntax, layout constructs) with counts. A small throwaway script is usually the fastest way. This
  inventory drives the mapping, shows early which constructs are rare and which matter, and is where you first sort
  constructs into the [buckets](#classify-every-construct).
- Write the naive source extractor for the [content coverage check](#content-coverage-check) as early as you know
  which parts of the source carry text; it is small, and it measures every slice that follows. For markup-like
  formats that needs some understanding of the format first (escapes, aliases, which arguments are text), so expect
  to refine its spelling rules after the first comparisons.
- Look for existing tools for the format (libraries already on the classpath — e.g. Apache POI for Office files —
  or public specs) before writing low-level parsing.

### 2. Map to the Migration Model

For each relevant source construct decide its model counterpart, or that it is out of scope. Typical questions:

- What is a template, what are reusable blocks, what is just inline content (`internal` blocks)?
- How are styles defined and inherited in the source, and how are they deduplicated?
- How are data fields referenced, and is the data structure (variable structure, arrays) known?
- Are there conditions/expressions, and which of them can be translated to display rules?
- What is positioned (pages, areas) and what flows? If the page layout is not part of the input (a framework or
  base document outside the samples), put the flow directly into the template; the base template of the project
  config provides the pages.
- Do source hierarchies overlap? A condition or loop that starts inside a paragraph and contains paragraph breaks
  does not fit the model's tree (paragraph → text → content). Decide early how to split it (conditional text runs
  where it stays inline, a FirstMatch or condition on whole paragraphs where it does not), and trace only where the
  split changes the output.
- Does a construct depend on context set elsewhere (parameters of a module call, a rebinding of the data a module
  sees, styles defined in an included file)? Shared blocks have no call-site context, so decide what carries it.

Share the mapping (or the open questions) with the user before building a large parser; it is the cheapest point to
correct course.

### 3. Implement in slices

Start with the skeleton (files → templates → plain paragraphs), run it, then add one construct at a time (styles,
variables, tables, conditions, images, layout, ...), running after each step. See [Script conventions](#script-conventions)
for file layout and the [Migration API](references/MIGRATION-API.md) for builders.

### 4. Run and verify

See [Running and verifying](#running-and-verifying). After each run check: the script finished, warnings make sense,
object counts match the inventory, the content coverage check shows no unexplained missing content, and a few
objects inspected in detail look right. Check effective values there (font, size, bold), not just presence: silent
errors come from the format's implicit defaults and inheritance (an implicit parent style, a property that carries
over to the next paragraph until reset, a unit measured from a different origin), and the coverage check cannot see
them.

### 5. Test

Add unit tests for non-trivial translation logic (expression parsing, style resolution, structural heuristics) in
`src/test/groovy/...` next to the parser's package. Build small inputs in code rather than relying on large sample
files, and use `com.quadient.migration.example.Utils.mockMigration()` as the migration. Run them with the Gradle
`test` task.

### 6. Report back

Summarise what is covered, what is skipped or approximated (and how it is marked in the model), the coverage
numbers, and what remains open. Point out source constructs that need a decision from the user.

## Handling what the parser does not support

Unsupported content is not handled by "store everything that is not translated as skipped". Most of what a parser
does not translate is not lost at all, and recording all of it would bury the few losses that matter. Classify
first, then trace what is meaningful in the form that fits the loss. Expect to misjudge some cases; the coverage
check and the traces are what make misjudgements visible and fixable.

### Classify every construct

Ask of each element, attribute or property: **if it were deleted from the source, would the output or the behavior
(rendered result, conditions, data binding, pagination) change?**

| Bucket | Meaning | Handling |
|---|---|---|
| Translated | Has a model counterpart | Build it |
| Absorbed | No counterpart of its own, but feeds something translated (style inheritance, a section that becomes a page layout, a grouping wrapper) | Resolve it into what it feeds; no trace |
| Noise | Deleting it changes nothing (editor metadata, revision IDs, cached rendering artefacts, values equal to the effective default, fallback copies) | Drop it, but only because it is on an explicit list |
| Unsupported | Changes the output and cannot be expressed | Leave a trace (below) and log a warning with the location |
| Unknown | Not classified yet | Treat as unsupported until classified |

- **Ignore by list, report by default.** Dispatch over known constructs, keep a named set of ignored ones (each with a
  short reason), and let the default branch warn and recurse into children. Never the reverse ("handle what I know,
  ignore the rest") — that is how content disappears.
- **Classify where the construct is used**, not only by its name: a bookmark is noise unless something references
  it; an empty paragraph is spacing, an empty run is noise; an attribute is noise when it equals the inherited value
  and meaningful when it overrides it. The parent decides too: the same run property is visible on a run and
  invisible on a paragraph mark (`w:pPr/w:rPr`), so survey element paths, not bare element names. A construct can
  also change the meaning of content in *another* object (call arguments, a rebinding of the data a called module
  sees); the text survives, so only a trace on the call makes the loss visible.
- **Alternative representations are a decision**, not unsupported content: pick the authoritative copy (modern vs.
  fallback, authored vs. cached) and ignore the other deliberately.

### Trace by kind of loss

| What was lost | Trace |
|---|---|
| Content (text, image, field, include) | An internal block at its position, skipped with the source rendering (or a short description) as placeholder, `originContent` set to the source fragment, the reason naming the construct |
| Logic (a condition) | A skipped display rule without definition, with `originContent` |
| A whole object | `skip(placeholder, reason)` on that object, with `originContent` |
| Part of a translated object (an approximated style property, a dropped wrapper meaning, content without a counterpart) | `addTranslationIssue(kind, message, data)` on the smallest addressable object |
| Noise | Nothing |

Issue kinds are stable keys `<format>:<category>:<detail>` (`docx:field:SEQ`, `xdp:element:exclGroup`) so the
same kind aggregates across objects and runs. Custom fields stay for debugging details, not for losses.

Record traces that carry content (placeholders, `originContent`, issue data with source text) once per occurrence,
even when identical: the coverage check counts words, so merging two identical occurrences turns the second into
missing content. Issues about formatting only may be merged per object.

### Containers

The meaning of a wrapper and its children are separate problems. `skip` removes the children too, so do not skip
a container only because the container itself is unsupported:

- **Modifier wrappers** (content control, lock, data binding, a repeat you cannot map): translate the children
  normally inside an internal block named after the construct; record the lost meaning as a translation issue on the
  block, and if the meaning was a condition, attach a skipped display rule.
- **Containers whose children are meaningless without them** (chart data cache, preview of an embedded object):
  one skipped block with a placeholder for the whole container; do not recurse.
- **Unknown containers:** recurse by default so text gets through, then check the output — recursing into hidden
  metadata produces garbage text, which the coverage check shows as extra content.
- Nested unsupported constructs: report each level, but place one placeholder, at the outermost skip.

### Degrade per instance, fail per object

A construct supported for some values only (an expression with an unknown operator) falls back to its trace for
that instance instead of throwing. Errors fail the object, not the run: catch per template, log, continue — one odd
file must not hide the findings of the others.

### When to record what

Early in development most findings are "not handled yet" and change with every slice: keep them in the log and the
coverage report. What remains when the parser is done is deliberate — untranslatable, ambiguous or approximated —
and that is what must be persisted as skips, `originContent` and translation issues for the user's review.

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
  untranslated rules with `originContent`), Content Coverage Report (below).
- **A throwaway inspection script** using the repositories (`listAll`, `find`, `findUsages`) when you need to look at
  specific content. Keep it out of the parser's package and delete it when done. Prefer this over querying the DB
  directly.
- Re-running the parser overwrites objects with the same IDs. Objects whose IDs changed between versions stay in the
  DB; to start clean, run `Destroy` (deletes all data of the project, asks for confirmation on stdin) — **only** with
  `--active-project-config` pointing to your agent copy, never with the user's config.

### Content coverage check

The structural approach has a blind spot: it only reports what the parser visits. A part the parser never opens
(footnotes, text boxes, a second story) produces no warning at all. The coverage check compares content
quantities of the source with the model, without rendering anything:

1. **Source side, per format, written by you:** a deliberately naive extractor that shares no code with the parser
   (unzip and take every text node, every text-bearing attribute, ...). It writes
   `<DATA_DIR>/report/<project>-source-content.json`:

   ```json
   {"files": [{"file": "<what the parser writes to the root object's originLocations>",
               "texts": ["<paragraph text>", "..."],
               "counts": {"table": 2, "image": 1}}]}
   ```

   Count keys must match `ContentSummary.counts` keys (`paragraph`, `table`, `image`, `variable`, `condition`, ...);
   include only counts that should match one to one.
2. **Model side, generic:** run the `ContentCoverageReport` script (`--source-content <path>` to read another
   file). For each source file it flattens the matching non-internal document objects through their references with
   `migration.contentCollector`, stopping at objects that are roots of other source files (a called module is
   checked against its own file) and compares words regardless of position: translated content, variable names and
   ids, and image alternate texts count as translated; placeholders, `originContent` and translation issue data
   count as traced; the rest is missing.
3. **Read the result** (`<project>-content-coverage.csv` and `...-missing.csv`, also logged): every missing
   phrase is either a parser gap (handle it or trace it) or noise the extractor over-reports (exclude it there, with
   the reason in a comment). Aim for zero unexplained missing words; the traced share is what the user will review.
   The same single word missing many times usually means the two sides spell one thing differently (a variable
   path against its name, a symbol against its character), not lost content.

The check sees text and the counts you provide, nothing else. Formatting and purely visual constructs (lines and
shapes, image cropping and effects, borders, sub- and superscript) pass it silently; the attribute survey of step 1
is the only net for them. When one maps one to one to the model, count it in the extractor (`shape`, ...) so the
check covers it from then on.

`report/DocxSourceContent.groovy` is an example extractor; `DocxContentCoverageTest` shows how to run the whole
loop in memory with `mockMigration()` when the DB is not available.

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

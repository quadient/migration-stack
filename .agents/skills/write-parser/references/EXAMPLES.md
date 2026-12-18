# Examples & Patterns

This is a catalogue of **situations** met while writing real parsers and how they were solved. Most come from the
DOCX parser (`migration-examples/src/main/groovy/com/quadient/migration/example/docx/`), the most complete parser
in this repository.

**Read it for inspiration, not as a blueprint.** Every source format has its own model of documents, styles, data
and logic; the DOCX solutions fit Word's quirks and may be wrong for your format. For each situation ask whether your
source has the same problem, and if so, whether the same idea fits — often a simpler or entirely different one will.

Paths below are relative to the `docx/` package.

---

## Orchestration

### One entry script, logic in modules

`DocxParse.groovy` only initialises the migration, calls `parser/DocxTemplateParser.parseDocxFiles` and re-applies
persisted mappings (`migration.mappingRepository.applyAll()`). Logic lives in static helper scripts split by concern
(`parser/`, `style/`, `report/`, `util/`), which keeps each piece testable. A small format may need just one or two
files — split when it helps, not by default.

### Walking the input folder

`DocxTemplateParser.parseDocxFiles` walks `projectConfig.inputDataPath` recursively, skips Office lock files
(`~$*.docx`), and derives:

- the template ID from the file name,
- `originLocations` from the path relative to the input folder,
- the `targetFolder` from the default target folder plus the source subfolder, so the Inspire folder structure
  mirrors the source,
- a `documentType` custom field from the parent folder name.

Think about: what identifies a template in your source (file, record, element)? Is the folder structure meaningful
to users?

### Create model objects in one traversal

The DOCX parser creates model objects directly while walking the source. When something is referenced before it is
defined (a field defined after its use, a style library in a separate file, rules referenced by name), build a
lookup map (ID → definition) up front and keep the main traversal single-pass.

---

## Identity and deduplication

### Hash the defining properties into the ID

Word styles are inherited and overridden per run, so the same visible formatting appears under many names and the
same style name can look different. `style/DocxTextStyles.captureTextStyle` resolves the *effective* properties,
puts them into an ordered map, and uses a SHA of the values as the style ID:

```groovy
LinkedHashMap styleAttributes = [name: styleId, fontName: ..., fontSize: ..., bold: ..., italic: ..., color: ...]
String sha = calculateSHA(styleAttributes)
if (migration.textStyleRepository.find(sha) == null) {
    // build with definition, readable name (styleName + short hash), and the attributes as custom fields
    migration.textStyleRepository.upsert(builder.build())
}
return sha
```

Same formatting → same ID → one style object, no explicit dedup logic. The attributes stored as custom fields make
the style understandable in the mapping export. Note the comment in the code: **changing attribute order or
fallbacks changes every ID and invalidates the user's persisted mappings** — treat ID recipes as a compatibility
contract once users have started mapping.

The same idea is used for display rules (`docx_if_<hash of canonical condition>`), see below.

### Content checksums for binary resources

`parser/DocxImages` deduplicates pictures by POI's checksum: the same logo in 200 documents becomes one Image
object. Images are written to `migration.storage` and referenced by `sourcePath`.

### Generated IDs with a stable counter

Where the source has no IDs and content is not shared (pages, internal blocks), IDs are composed from the parent ID
and a counter: `"${pageId}_section${n}"`, `"${pageId}_table${n}"`, `"${fileName}_img_${n}"`. Stable as long as the
traversal order is stable.

### Readable names

`parser/DocxBlocks.blockName` names a block after its heading or first table cell (shortened at a word boundary),
falling back to the ID. Users navigate Inspire by names; `section3` tells them nothing.

---

## Styles

### Resolving inheritance chains

`style/StyleChainResolver` builds the property chain *direct formatting → style → basedOn ancestors → document
defaults* and takes the first value that is set (`resolveFirst`). Any format with cascading styles (CSS, style
libraries, master/child styles) needs something like this; flattening to effective values is usually easier than
reproducing the source's inheritance in the model.

Watch for format-specific traps: Word has script-specific font slots, so a direct East-Asian font must not override
an inherited Latin font (`resolveEffectiveFontName`); Word stores font size in half-points and lengths in twips/EMUs
(`util/DocxUtils` converts them).

### Context-dependent styles

`captureTextStyle` takes an optional `context` (e.g. header vs. body), which becomes part of the hash and the name.
Use this when the same source style must become different target styles depending on where it is used.

---

## Data and variables

### Several ways to reference data in one format

Word documents reference data through MERGEFIELDs, content controls and plain-text markers like `${Name}` or
`<<Name>>`. The DOCX parser handles each (`parser/DocxMergeFields`, `parser/DocxContentControls`,
`parser/DocxVariablePatterns`) and funnels them into one `ensureVariable` (create once, type `String`).

### Let the user configure detection

Text markers differ per customer, so `DocxVariablePatterns` reads regexes from `projectConfig.context`
(`docxVariablePatterns`), validates them (one capturing group required) and warns about invalid ones instead of
failing. Consider this whenever detection depends on customer conventions rather than the format itself.

### Generated variables, loudly

A content control without tag or title still holds data. `DocxContentControls.variableId` generates
`${fileName}_ContentControl_${id}` and logs a warning, so the content is not lost and the user knows to rename it.

### System values

Word fields like PAGE/NUMPAGES become variables with `system*` IDs (`DocxMergeFields.systemFieldVariableId`), so
they do not collide with data fields and the user can map them to target system variables.

---

## Conditions and display rules

### Translating an expression language

Word IF fields (`IF {MERGEFIELD x} = "A" "then" "else"`) are tokenised and parsed in `parser/DocxMergeFields`:

- each condition becomes a `DisplayRuleDefinition` built directly from `Binary`/`Group`/`Literal`;
- the else-branch reuses the condition with an **inverted operator** (`=` ↔ `<>`, `>` ↔ `<=`, …), keeping every rule a
  flat AND group;
- nested IFs extend a *condition path*, so each leaf gets a rule ANDing all conditions leading to it;
- the rule ID is a hash of the canonical condition text (`docx_if_…`), the readable condition is the rule name and
  its `originContent`.

### Recognising idioms

A run of IFs on the same variable with different `=` values and no else is really a switch, so it becomes one
`FirstMatch` (`canJoinFirstMatch`). Look for such idioms in your source — they produce much cleaner output than a
literal translation.

### Conditional structures, not just text

A table wrapped in an IF field is either appended to the preceding table as conditional rows (if the column grids
match within a tolerance — `DocxTableParser.haveSameGrid`) or wrapped in an internal block referenced with the
display rule (`DocxBodyContent.addConditionalTable`). The general idea: put the condition on the smallest model
element that can carry it.

### What cannot be translated

When you cannot translate a condition, prefer a **skipped** display rule *without definition* that keeps the source
text in `originContent` (see the API reference): the content keeps its condition reference, the Display Rule Report
lists it as untranslated, and the skip placeholder makes it visible in Designer after deployment. (Unsupported fields
nested inside IF branches are still logged and dropped in the current DOCX parser — a known gap.)

### Unsupported content at its position

A top-level Word field the parser does not know (`FORMTEXT`, `SEQ`, `REF`, ...) used to vanish together with the text
the author saw. `DocxMergeFields.addUnsupportedField` now replaces it with a reference to an internal **skipped
block**: the cached field result is the placeholder (so the output still shows what the author saw, marked as
skipped in Designer), the field instruction is `originContent`, and the reason names the field type. The block ID
hashes instruction and result, so identical fields share one block. Use the same pattern for any inline construct
you cannot translate but whose position matters.

### Content without a counterpart

Footnotes and endnotes have no model counterpart yet. `parser/DocxNotes` records each one as a translation issue
(`docx:footnote`, `docx:endnote`) with its text on the template, after filtering Word's separator notes as noise.
The content is not deployed, but it is recorded and counted, not lost.

---

## Document structure

### Deriving structure the source does not have

Word has no blocks. `parser/DocxBodyContent.sectionBlocks` cuts each page's flow into internal blocks at the
top-level headings it finds (`parser/DocxHeadings` decides what a heading is — by style name first, then outline
level, ignoring direct formatting). This gives users meaningful, named pieces instead of one huge block. Your
source may already have explicit components; then use those.

### Cached layout vs. authored structure

Word stores `lastRenderedPageBreak` markers — output of the last rendering, not authored page breaks.
`DocxPageSections.groupIntoPages` ignores them and starts a new page only at non-continuous section breaks;
mapping cached breaks would freeze a flowing document into fixed pages. Ask the same of your format: is this
information authored intent or a rendering artefact?

### Flow vs. positioned content

Each page gets one main flow area (`flowToNextPage(true)`, `interactiveFlowName("Letter Content")`) plus positioned
areas for headers/footers (`DocxHeaderFooters`), background shapes and floating text boxes
(`DocxAnchoredAreas`) and floating tables (`DocxFloatingTables`). For positioned elements in formats with absolute
coordinates, sort by y, then x, when you need a reading order.

### Duplicate representations

Word's `AlternateContent` stores a floating object twice (modern DrawingML and a VML fallback);
`DocxAnchoredAreas` emits only the modern one. Formats with fallbacks or cached results (Word field results after
`separate` are ignored too, except as the placeholder of an unsupported field) need an explicit decision about which
copy is authoritative.

### Graceful fallbacks

- Missing page size or margins → A4 defaults (`DocxPageLayout`); note that `0` is a valid margin, so no
  truthiness-based fallback.
- Picture without size data → image without resize options rather than a failed run.
- Rows with fewer cells than the grid → padded with empty cells and a warning (`DocxTableParser.addRows`).
- VML shapes → converted to SVG (`DocxVmlImages`) instead of being dropped.

---

## Reporting

### Statistics as custom fields

`parser/DocxStatistics` stores per-template counts (paragraphs, tables, cells, images, shapes, headers, footers,
text length) as custom fields; `report/DocxComplexityReport.groovy` writes them to CSV. It helps users estimate and
prioritise the migration. Custom fields are meant for user insight and debugging, so feeding a report from them is
a pragmatic shortcut rather than the intended use; keep such fields few and clearly named.

### Counting what you do not handle

`DocxTemplateParser.parsePages` counts body elements it does not recognise into an `otherElements` custom field. A
count alone does not say *what* was missed, though — record at least the kind of construct and where it occurred,
so it can be found and decided on later.

### Checking that nothing disappeared

`report/DocxSourceContent.groovy` is the DOCX source extractor for the Content Coverage Report: a few dozen lines
of StAX over the document, header, footer, footnote and endnote parts, collecting `w:t` text per paragraph and
counting tables and images. It shares no code with the parser on purpose. Its two exclusions are noise found by
running it, each with its reason in the code: `mc:Fallback` (repeats `mc:Choice`) and cached results of render-time
fields (`PAGE`, `NUMPAGES`, `DATE`, ...).

Running it on the DOCX samples found two silent losses in a parser that looked complete: footnotes (never read) and
legacy form fields (dropped with their visible text). `DocxContentCoverageTest` runs the whole loop in memory —
parse a sample with `mockMigration()`, store upserts in maps, collect, compare — and asserts that no source word is
missing.

---

## Testing

The DOCX tests (`src/test/groovy/com/quadient/migration/example/docx/`) build minimal Word documents in code with
POI and run single parser functions against `Utils.mockMigration()`:

```groovy
@Test
void "external hyperlinks become model hyperlinks while surrounding text remains plain"() {
    new XWPFDocument().withCloseable { doc ->
        doc.createStyles()
        def paragraph = doc.createParagraph()
        paragraph.createRun().setText('Read ')
        paragraph.createHyperlinkRun('https://example.com/terms').setText('the terms')

        def parsed = DocxParagraphParser.parseParagraph(mockMigration(), paragraph, 'sample')

        assert parsed.content*.content.flatten().collect { it instanceof Hyperlink ? it : it.value } ==
                ['Read ', new Hyperlink('https://example.com/terms', 'the terms', null)]
    }
}
```

Shared fixture builders (`DocxFieldFixtures`) keep the format's verbose markup out of the tests. For text-based
formats, inline XML/JSON strings serve the same purpose. Test names describe the behaviour, so a failing test
explains which translation rule broke.

---

## General Groovy tips

- `XmlSlurper` / `GPathResult`: missing elements are empty results, not `null` — check `isEmpty()`; attribute values
  need `.toString()`.
- Pass shared parse state in a small state/context object (the DOCX parser's `FieldParseState`, `DocxBodyContent`)
  rather than many parameters or global variables; static mutable state (like the image checksum cache) must be
  reset per run.
- A slashy string cannot end in a backslash (`/\\/` does not compile); use a quoted string (`'\\\\'`) or
  `Pattern.quote`.
- Builders in Groovy closures receive the nested builder as `it`; name it (`{ fb -> ... }`) when closures nest.
- Prefer explicit types on helper method signatures — Groovy's dynamic dispatch can pick the wrong overload for
  `null` or mixed types (see the `storage.write` comment in `DocxImages`).

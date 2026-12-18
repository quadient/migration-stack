# Migration Library API Reference

The Migration Model is the common intermediate representation every source format is parsed into. Parser scripts
create model objects with **builders** (fluent API, finished with `.build()`) and store them in **repositories**.

The library source is the final authority: builders live in
`migration-library/src/main/kotlin/com/quadient/migration/api/dto/migrationmodel/builder/` (KDoc on every method),
enums and value types in `.../migration/shared/`. When this reference and the code disagree, the code wins.
`migration-examples/src/main/groovy/com/quadient/migration/example/example/Import.groovy` exercises nearly every
object type in one runnable script.

## Getting Started

```groovy
import static com.quadient.migration.example.common.util.InitMigration.initMigration

Migration migration = initMigration(this.binding)
```

`initMigration` reads `migration-config.toml` (DB, storage, Inspire connection) and the active project config (see
SKILL.md for how to select one). Useful project config values:

```groovy
migration.projectConfig.name                  // project name; DB data is scoped by it
migration.projectConfig.inputDataPath         // where the source files are
migration.projectConfig.defaultTargetFolder   // IcmPath, call .toString()
migration.projectConfig.context               // Map<String, Any> — free-form parser settings from the [context] table
```

`context` is the place for format-specific switches the user may want to tune without code changes (e.g. the DOCX
parser reads its variable marker regexes from it).

## Core Rules

- **IDs are the identity.** Use source IDs where they exist, otherwise derive deterministic IDs (parent ID + suffix +
  counter, or a hash of the defining properties). Never random UUIDs — re-running the parser must produce the same IDs,
  otherwise persisted mappings and deployment tracking break.
- **`upsert` is idempotent** per ID. A hashed ID plus `find(id) == null` before building is the standard way to create
  shared objects (styles, display rules, variables) once.
- `name` defaults to the ID. Names become file names in Inspire, so keep them readable and unique per folder.
- `originLocations(List<String>)` on every top-level object you create — it is what lets a user trace output back to
  the source.
- `addCustomField(key, value)` stores String metadata (serialize anything else). `addCustomField(key, value, condition)`
  adds it only when `condition` is true. Custom fields are for the user's insight and debugging: source details
  that help understand or trace an object (original style name, source attributes, ...).
- `originContent(String)` keeps the source the object was made from (the original condition, the XML of an
  untranslatable fragment, a field instruction). Set it on skipped objects always, and on translated objects when the
  original helps review the translation (e.g. display rules).
- `addTranslationIssue(kind, message, data)` records a meaningful part of the source that a translated object could
  not carry: `kind` is a stable key `<format>:<category>:<detail>` (e.g. `docx:field:SEQ`), `message` explains what
  is missing or approximated, `data` is the source fragment. See [Skip, origin and translation issues](#skip-origin-and-translation-issues).
- Most builder methods do not accept `null` — check optional source values first.

### Top-level objects vs. content

**Top-level objects** are stored in repositories and inherit `id`, `name`, `originLocations`, `customFields`,
`originContent`, `translationIssues`: DocumentObject, Variable, VariableStructure, DisplayRule, TextStyle,
ParagraphStyle, Image, Attachment.

**Content elements** (Paragraph, Area, Table, FirstMatch, SelectByLanguage, RepeatedContent, ColumnLayout, Shape,
barcodes, …) live inside a document object's `content` and have **no** `customFields`, `originLocations` or `name`
(Area, Shape and Table do have their own `name`).

## Repositories

```groovy
migration.documentObjectRepository
migration.variableRepository
migration.variableStructureRepository
migration.displayRuleRepository
migration.textStyleRepository
migration.paragraphStyleRepository
migration.imageRepository
migration.attachmentRepository
migration.mappingRepository     // persisted user mappings, see below
```

Common methods on every object repository:

| Method                                    | Purpose                                                |
|-------------------------------------------|--------------------------------------------------------|
| `upsert(obj)`                             | Create or replace by ID                                |
| `find(id)` / `findOrFail(id)`             | Object or `null` / exception                           |
| `findByName(name)`                        | First object with that name or `null`                  |
| `findAndUpdate(id) { obj -> ... }`        | Load, mutate, save                                     |
| `listAll()` / `count()`                   | All objects of the current project                     |
| `findUsages(id)`                          | Objects referencing this one                           |
| `delete(id)`                              | Remove one object                                      |

Repositories are also the easiest way to **inspect parser results**: a throwaway script that loads the objects and
prints what you need is faster and more reliable than querying the DB directly.

### Persisted mappings

Users correct parsed objects (names, folders, data types, style targets, …) via the mapping export/import scripts in
`example/common/mapping/`. Those corrections are stored separately and survive re-parsing.
`migration.mappingRepository.applyAll()` at the end of a parse script re-applies them to the freshly parsed objects.
This only works while object IDs stay stable between runs.

---

# Top-Level Objects

## DocumentObject

**Builder:** `DocumentObjectBuilder(id, DocumentObjectType)`

| Type         | Purpose                                                 |
|--------------|---------------------------------------------------------|
| **Template** | Entry point, composes pages / content                   |
| **Page**     | Page with dimensions; content placed in areas           |
| **Block**    | Reusable content (text, tables, images, …)              |
| **Section**  | Container for blocks/sections (no direct content)       |

`internal(true)` — content is inlined at the point of use and not deployed as its own file. Use it for parts that
exist only because of how you split the source; keep `internal(false)` (default) for genuinely reused or
user-visible objects.

Frequently used methods: `name`, `targetFolder("a/b")`, `internal`, `displayRuleRef`, `variableStructureRef`,
`subject`, `pageOptions { width/height }` (or
`options(new PageOptions(w, h))`), `pdfMetadata { title/author/subject/keywords/producer }`, `metadata(key) { }`,
`categorization(name) { }`, `skip(placeholder, reason)`, plus all content methods (`paragraph`, `area`, `table`,
`documentObjectRef`, `imageRef`, `firstMatch`, `selectByLanguage`, `repeatedContent`, `columnLayout`, `shape`,
`qrCode`, `string`, `variableRef`, `content(list)`).

```groovy
def template = new DocumentObjectBuilder("invoice", DocumentObjectType.Template)
        .name("Invoice")
        .targetFolder("templates/invoices")
        .originLocations(["invoices/invoice.xml"])
        .documentObjectRef("invoice-page-1")
        .build()
migration.documentObjectRepository.upsert(template)

def block = new DocumentObjectBuilder("invoice-greeting", DocumentObjectType.Block)
        .internal(true)
        .paragraph { it.styleRef("body").text { it.string("Dear ").variableRef("customer-name") } }
        .build()
```

Email and SMS outputs have dedicated builders (`EmailObjectBuilder`, `SmsObjectBuilder`) with `emailOptions { }` /
`smsOptions { }`; `GridLayout` content is meant for emails.

## Variable

**Builder:** `VariableBuilder(id)` — `dataType` is required (`build()` throws without it).

```groovy
def customerName = new VariableBuilder("customer-name")
        .name("CustomerName")
        .dataType(DataType.String)   // DateTime, Integer, Integer64, Double, String, Boolean, Currency, Array, SubTree
        .defaultValue("Unknown")
        .build()
```

`Array` variables are collections (iteration source for `repeatedContent` / `addRepeatedRow`); `SubTree` groups
child variables under a common path. When the source gives no types, `String` is the honest default — users can
change types later through the variables mapping.

## VariableStructure

Maps variables to paths in the data structure.

```groovy
def vs = new VariableStructureBuilder("main-structure")
        .addVariable("customer-name", "Data.Clients.Value")   // literal dot-notation path
        .addVariable(cityVariable.id, clientsArrayVariable)   // path of an Array/SubTree variable
        .addVariable(jobsArray.id, clientsArrayVariable, "Jobs")  // ... with a name override
        .languageVariable("lang-var")
        .build()
```

## DisplayRule

**Builder:** `DisplayRuleBuilder(id)`

```groovy
def rule = new DisplayRuleBuilder("is-active")
        .comparison { it.variable("status").equals().value("active") }
        .build()

def rule2 = new DisplayRuleBuilder("adult-or-us")
        .group {
            it.operator(GroupOp.Or)
            it.comparison { it.variable("age").greaterOrEqualThan().value(18) }
            it.comparison { it.variable("country").equals().value("US") }
        }
        .build()
```

Operators: `equals`, `notEquals`, `greaterThan`, `greaterOrEqualThan`, `lessThan`, `lessOrEqualThan`, `contains`,
`beginsWith`, `endsWith` and their `not…` / `…CaseInsensitive` variants. `value(...)` takes String, Double, Boolean.
`negate()` negates a group; `and { }` / `or { }` are shortcuts for groups.

When converting a source expression language, building `DisplayRuleDefinition` directly is often simpler:

```groovy
new DisplayRuleBuilder(ruleId)
        .definition(new DisplayRuleDefinition(new Group([
                new Binary(new Literal("status", LiteralDataType.Variable), BinOp.Equals,
                           new Literal("active", LiteralDataType.String))
        ], GroupOp.And, false)))
        .originContent(sourceExpression)
        .build()
```

**Untranslatable conditions:** do not guess. Create the rule *without* a definition, keep the source expression in
`originContent`, and **skip** it:

```groovy
new DisplayRuleBuilder(ruleId)
        .name(sourceExpression)
        .originContent(sourceExpression)
        .skip("Manual: ${sourceExpression}", "Unsupported function in condition")
        .build()
```

Content keeps referencing the rule, and the Display Rule Report lists it as not translated. At deployment a skipped
rule is not translated: **with a placeholder** it becomes an always-true condition that carries the placeholder text
(visible in Designer, ready to be replaced by hand); **without a placeholder** the condition is dropped. Either way
the content is shown. A rule without a definition that is *not* skipped fails deployment, so never leave one
unskipped. Users can change the skip or point the rule to a hand-made rule (`targetId`) through the display rule
mapping.

Other options: `internal(false)` + `subject("…")` for shared rules, `targetId(otherRule)` to alias an existing rule,
`variableStructureRef`.

## TextStyle / ParagraphStyle

**Builders:** `TextStyleBuilder(id)`, `ParagraphStyleBuilder(id)`; formatting goes into `.definition { }`
(omitted definition = empty definition).

```groovy
def heading = new TextStyleBuilder("heading1")
        .definition {
            it.fontFamily("Arial")
            it.size(Size.ofPoints(18))
            it.bold(true)
            it.foregroundColor("#000000")
        }
        .build()
// also: italic, underline, strikethrough, superOrSubscript(SuperOrSubscript.Superscript), interspacing

def body = new ParagraphStyleBuilder("body")
        .definition {
            it.leftIndent(Size.ofMillimeters(10))
            it.spaceAfter(Size.ofPoints(6))
            it.alignment(Alignment.JustifyLeft)   // Left, Right, Center, JustifyLeft, JustifyRight, JustifyCenter, JustifyBlock, ...
            it.multipleOfLineSpacing(1.15)        // or exactLineSpacing, atLeastLineSpacing, additionalLineSpacing
            it.pdfTaggingRule(ParagraphPdfTaggingRule.Heading1)
        }
        .build()
// also: rightIndent, firstLineIndent, spaceBefore, keepWithNextParagraph, tabs, defaultTabSize
```

`styleRef(otherStyleId)` makes a style an alias of another style. This is normally set by the user through the style
mapping (export/import scripts) when many source styles should map onto one target style; a parser seldom needs it.

## Image

```groovy
def logo = new ImageBuilder("logo")
        .sourcePath("images/logo.png")      // file in storage / images path
        .imageType(ImageType.Png)           // Bmp, Gif, Jpeg, Png, Tga, Tiff, Svg, Unknown
        .options(new ImageOptions(Size.ofMillimeters(50), Size.ofMillimeters(30)))  // resizeWidth, resizeHeight
        .targetFolder("images")
        .alternateText("Company logo")
        .build()
```

## Attachment

```groovy
def terms = new AttachmentBuilder("terms")
        .sourcePath("attachments/terms.pdf")
        .attachmentType(AttachmentType.Attachment)   // Attachment, Document
        .targetFolder("attachments")
        .build()
```

---

# Content Elements

## Paragraph and Text

A paragraph holds `Text` runs; each run has content, an optional `styleRef` (text style) and `displayRuleRef`.

```groovy
.paragraph {
    it.styleRef("body")                // paragraph style
    it.displayRuleRef("is-active")     // optional
    it.text {
        it.styleRef("bold")            // text style
        it.string("Customer: ")
    }
    it.text { it.variableRef("customer-name") }
}
```

`it.string("…")` directly on a paragraph is a shortcut for a single unstyled run.

Text run content: `string`, `variableRef`, `imageRef`, `attachmentRef`, `documentObjectRef` (inline block/snippet),
`hyperlink(url, displayText, alternateText)`, `table { }`, `firstMatch { }`, `qrCode { }`, `code39Barcode { }`.

Standalone builders (`new ParagraphBuilder()`, `new ParagraphBuilder.TextBuilder()`) are handy when content is
assembled by helper functions and passed around as lists before going into `.content(list)`, which blocks, areas,
table cells, FirstMatch cases and repeated content accept (paragraphs take a list of text runs).

## Area

Positioned container on a page.

```groovy
.area {
    it.position {
        it.left(Size.ofMillimeters(20)); it.top(Size.ofMillimeters(30))
        it.width(Size.ofMillimeters(170)); it.height(Size.ofMillimeters(230))
    }
    it.interactiveFlowName("Letter Content")   // flow name in the base template (Interactive)
    it.flowToNextPage(true)                    // main content flow that continues on following pages
    it.dynamicHeight(true)                     // height adapts to content
    it.documentObjectRef("body-block")
}
```

`baseContentOrder(n)` marks the area as base template content source; it is normally set by the layout tool.

## Table

```groovy
def table = new TableBuilder()
        .addColumnWidth(Size.ofMillimeters(60), 50)   // min width, percent
        .addColumnWidth(Size.ofMillimeters(60), 50)
        .border { it.allBorders(Color.fromHex("#000000"), Size.ofMillimeters(0.3)) }
        .addHeaderRow {
            it.addCell { it.paragraph { it.string("Account") } }
            it.addCell { it.paragraph { it.string("Amount") } }
        }
        .addRow {
            it.displayRuleRef("has-total")
            it.addCell { it.paragraph { it.string("Total") } }
            it.addCell { it.paragraph { it.text { it.variableRef("total") } } }
        }
        .addRepeatedRow(transactionsArray) {          // Array variable, VariableRef or literal path
            it.addRow {
                it.addCell { it.paragraph { it.text { it.variableRef("account") } } }
                it.addCell { it.paragraph { it.text { it.variableRef("amount") } } }
            }
        }
        .build()
```

- Rows: `addFirstHeaderRow` (first page only), `addHeaderRow` (every page), `addRow`, `addFooterRow`,
  `addLastFooterRow`, `addRepeatedRow` and repeated header/footer variants.
- Every row must have the same number of cells as there are columns; use `mergeLeft` / `mergeUp` for spans.
- Cell options: `border { }` (lines, `padding`, `fill`), `alignment(CellAlignment.Center)`, `heightFixed(size)`,
  `heightCustom(min, max)`, `overflow(...)`, `displayRuleRef`.
- Table options: `percentWidth`, `minWidth`/`maxWidth`, `alignment(TableAlignment…)`, `tableStyleName("existing")`,
  `pdfTaggingRule`, `pdfAlternateText`, `action(TableAction.Flatten)` (layout tables that should not stay tables).

## FirstMatch (if / else-if / else)

```groovy
.firstMatch {
    it.case {
        it.name("Premium")
        it.displayRule("is-premium")
        it.paragraph { it.string("Premium benefits…") }
    }
    it.defaultParagraph { it.string("Standard benefits…") }
}
```

Also usable inline in a text run (`it.text { it.firstMatch { } }`).

## SelectByLanguage

```groovy
.selectByLanguage {
    it.case { it.language("en"); it.paragraph { it.string("Hello") } }
    it.case { it.language("fr"); it.paragraph { it.string("Bonjour") } }
}
```

## RepeatedContent

```groovy
.repeatedContent(jobsArrayVariable) {        // or a literal path "Data.Clients.Value.Jobs"
    it.paragraph { it.text { it.string("Job: ").variableRef(jobNameVariable) } }
}
```

For repeated table rows use `addRepeatedRow`.

## ColumnLayout

Placed in a block's content; the content after it flows in columns.

```groovy
.columnLayout {
    it.numberOfColumns(2)
    it.gutterWidth(Size.ofMillimeters(5))
    it.balancingType(ColumnBalancingType.Balanced)
    it.applyTo(ColumnApplyTo.ThisBlockOnly)    // or the whole template
}
```

## Shape

```groovy
.shape {
    it.position { it.left(Size.ofMillimeters(10)); it.top(Size.ofMillimeters(32))
                  it.width(Size.ofMillimeters(190)); it.height(Size.ofMillimeters(0.2)) }
    it.lineFill(Color.fromHex("#000000"))
    it.lineWidth(Size.ofPoints(0.5))
    it.moveTo(Size.ofMillimeters(0), Size.ofMillimeters(0))
    it.lineTo(Size.ofMillimeters(190), Size.ofMillimeters(0))
}
// also: fill, bezierTo, conicTo, square(position), ellipse(position), triangle(position)
```

## Barcodes / QR codes

Inline in a text run (`it.text { it.qrCode { } }`) or positioned directly on a document object / area.

```groovy
.qrCode {
    it.position { /* left, top, width, height */ }
    it.variableRef(qrDataVariable)         // or it.data("literal")
    it.errorCorrection(QrCodeErrorCorrectionLevel.M)
    it.moduleWidth(Size.ofMillimeters(0.58))
}
.code39Barcode {
    it.data("ABC-123")
    it.height(Size.ofMillimeters(15))
    it.useControlSum(true)
}
```

## Snippets

Lightweight reusable fragments, stored in `documentObjectRepository` and referenced with `documentObjectRef(...)`
(also inline in text runs).

```groovy
def greeting = new SnippetBuilder("greeting").simple()
        .string("Hello, ").variableRef(nameVariable)
        .variableStructureRef(variableStructure)
        .build()

def salutation = new SnippetBuilder("salutation")
        .firstMatch { fb ->
            fb.case { cb -> cb.displayRuleRef(isFrance); cb.string("Bonjour, ") }
              .defaultString("Hello, ")
        }
        .build()
```

FirstMatch snippets only hold strings and variable references; use a block with `.firstMatch { }` for richer content.

---

# Supporting Types

```groovy
Size.ofPoints(12); Size.ofMillimeters(10); Size.ofCentimeters(1); Size.ofInches(0.5); Size.fromString("12pt")
Color.fromHex("#FF0000"); new Color(255, 0, 0)
new Position(left, top, width, height)
new DocumentObjectRef(id, displayRuleRef)   // reference with a display rule, e.g. a conditional block
```

Reference types (`DocumentObjectRef`, `VariableRef`, `ImageRef`, `AttachmentRef`, `TextStyleRef`,
`ParagraphStyleRef`, `DisplayRuleRef`, `VariableStructureRef`) point to top-level objects by ID. Builders accept the
ID string, the ref or the object itself.

## Metadata and categorization

```groovy
.metadata("DocumentInfo") { mb -> mb.string("Technical example"); mb.integer(42L) }   // also float, boolean, dateTime
.categorization("Category") { it.string("department", "Sales") }                     // also number, bool, date, validityRange
```

## Skip, origin and translation issues

Three ways to record what the parser could not translate, by how much was lost:

```groovy
// Nothing of the object can be translated: skip it, keep the source.
new DocumentObjectBuilder(id, DocumentObjectType.Block)
        .internal(true)
        .originContent(sourceXml)
        .skip("[Chart: Revenue 2024]", "Charts are not supported")   // placeholder, reason
        .build()

// The object is translated, but a meaningful part of the source is missing or approximated.
templateBuilder.addTranslationIssue("docx:footnote", "Footnote is not translated", footnoteText)
textStyleBuilder.addTranslationIssue("docx:border:dashDotStroked", "Border approximated as dashed", "dashDotStroked")
```

`skip(placeholder, reason)` is available on document objects, snippets, display rules, images and attachments. A
skipped object is not deployed. A reference to a skipped block **with a placeholder** renders the placeholder text in
its place (without one the reference is dropped), so an internal skipped block is the way to mark unsupported
*content* at its exact position. Skipped pages, images and attachments show their placeholder similarly.

Skip is a decision the user can change through the mappings; `originContent` and `translationIssues` are facts the
parser rewrites on every run and the user does not edit. Issues attach to the smallest addressable object: a
paragraph has none, so its block (or template) carries the issue.

`migration.contentCollector.collect(documentObject)` returns a `ContentSummary` of an object and everything it
references: `texts` (each tagged `Content`, `Variable` (name and id), `AlternateText`, `Placeholder`, `OriginContent` or
`TranslationIssue`), `counts`
per content kind (`paragraph`, `table`, `image`, `variable`, `condition`, `skipped`, `translationIssue`, ...) and the
visited `objectIds`. The Content Coverage Report uses it.

## Validation

`build()` only checks what a single builder can (e.g. `dataType` on variables, color ranges). Missing references are
reported by the `Validate` script; other problems (e.g. rows with a wrong cell count) surface at deployment. Run
`Validate` after parsing.

Two more checks are worth running before a deployment: `ValidateStyles` (styles used by document objects) and
`ValidateConflicts` (objects that would overwrite existing ones in the target environment).

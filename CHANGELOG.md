# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/)

## [Unreleased]

### Added

- Display rule mapping now support skip

### Changed

- Reworked the layout mapping HTML: base templates, base pages and their areas can now be edited manually, including
  their grouping, positions and other properties
- Layout mapping HTML respects the existing base templates in the loaded mapping file, so the round trip between the
  HTML and the database (export, edit, import and export again) works in both directions
- **Breaking** `MappingItem.DisplayRule` has a new last constructor parameter `skip`. Groovy scripts that call the
  constructor positionally must pass it. `null` means the mapping does not skip the display rule, and applying it
  resets any skip already set on the display rule
- **Breaking** `InspireDocumentObjectBuilder.ScriptResult` moved to
  `com.quadient.migration.service.inspirebuilder.ScriptResult`
- **Breaking** `DisplayRuleDefinition.toScript(layout, variableStructure, findVar)` returns `RuleScript` instead of
  `String`. Use its `content` property to get the script text
- **Breaking** The top-level functions `variableToScript` and `getOrCreateVariable` moved to `InspireBuilderUtils.kt`,
  and the display rule script functions (`DisplayRuleDefinition.toScript`, `Group.toScript`, `Binary.toScript`,
  `BinOp.toScript`, `LiteralOrFunctionCall.toScript`, `Function.toScript` and `Literal.toScript`) moved to
  `InspireDisplayRuleBuilder.kt`. The package is the same, so Kotlin code only needs to be recompiled. Groovy and Java
  callers that reference the `InspireDocumentObjectBuilderKt` class must use `InspireBuilderUtilsKt` or
  `InspireDisplayRuleBuilderKt` instead
- **Breaking** `InspireDocumentObjectBuilder`, `DesignerDocumentObjectBuilder` and `InteractiveDocumentObjectBuilder`
  have a new last constructor parameter `displayRuleBuilder`. `InteractiveSnippetBuilder` takes `displayRuleBuilder`
  instead of `interactiveTenant` and `getDisplayRulePath`

### Fixed

- Layout mapping no longer drops a base template area with an empty height. The height is imported as 0 mm, so the
  area can grow with its content when dynamic height is set

### Removed

- **Breaking** `DisplayRuleDefinition.toCode(variableStructure, findVariable)`. Use
  `migration.displayRuleBuilder.toCode(displayRule, variableStructure)` instead. It takes the display rule instead of
  its definition and returns `null` when the display rule has no definition. Scripts that still call the removed
  method fail at runtime with `MissingMethodException`
- **Breaking** `DisplayRule.toScript(layout, variableStructure, findVar, findRule, getDisplayRulePath, output,
  interactiveTenant)`. Use `migration.displayRuleBuilder.toScript(displayRule, layout, variableStructure)` instead. It
  returns `RuleScript` (script text in `content`), or `null` when the display rule, or the rule it resolves to, is
  skipped without a placeholder. The output and the Interactive tenant come from the project config

## [17.0.34] - 2026-11-25

### Added

- Dynamic height of flow areas
- `idleTimeoutMs` option in `dbConfig` that sets how long an unused database connection stays open

### Changed

- Database connections are pooled and reused across transactions and Migration instances instead of opening a new
  connection for every transaction

### Fixed

## [17.0.33] - 2026-11-20

### Added

- Support base template deployment in evolve
- Extended migration-app, it now also contains task runner that serves as an alternative to Gradle 
- DeployDataDefinitions task that deploys data definitions based on the variable structures to Interactive
- VariableStructuresExport/Import task that allows to modify variable structure data including name and target folder
- GenerateSampleData task that prints the field tree of a variable structure and generates sample JSON data matching it,
  with the generate-sample-data agent skill on top of it
- ActivateWithoutDependencies task that activates only the selected document objects, without their dependencies

### Changed

- DeployStyles with interactive output no longer deploys a wfd file, instead it uses the default StyleDefinition.wfd
- DeployBaseTemplates task links base templates to their corresponding data definitions if available
- DOCX variable names parsing is now compatible with Inspire naming notation
- Template languages for select by language blocks are collected also from external document objects
- Internal document objects are now included in mapping, so they can be converted to external, among other things
- Layout mapping includes editable area names for both standard and base template areas
- Activate task with selected document objects now activates the selected document objects together with all their
  dependencies, consistently with other tasks

### Fixed

- Listing files and dependencies from icm not working with spaces in file path
- Converting an internal document object or display rule to external no longer changes its tracked status, it is set to
  active only when it has no status tracked yet (no more duplicate active statuses)
- Column layout is now applied properly when followed by standalone blocks/flows
- DOCX content controls parsing handles more cases and no longer fails when text style is missing
- Select by language cases containing repeated content with nested structural content are wrapped in section flows 
  to render properly in Interactive output
- Multiple usages of internal document object with display rule now correctly applies the rule condition on all of them
- Default Evolve font is now loaded from style definition if available, or it falls back to Arimo

## [17.0.32] - 2026-10-13

### Added

### Changed

- DOCX header/footer areas now reference separate internal blocks containing their original content.

### Fixed
- More robust column layout handling for DOCX parser
- Hyperlink with specified font now deployed correctly to Interactive output

## [17.0.31] - 2026-10-06

### Added

- New parser for DOCX format
- Forbidden characters in filenames are now validated during deploy stage and will not be deployed if they are present.
- DeployStyles is now supported in Evolve output
- Option to configure the initial state of Evolve resources

### Changed

- DeployStyles will now ignore styles that are named Normal or PartialEmpty to avoid collisions
- listFiles function to icm client
- Adjusted error message when base template fails to load or is missing to better describe the issue
- **Breaking** Updated groovy version to 6.0

### Fixed

- Fix icm remove not working properly
- Fix tables with 0 column width size not deploying properly

## [17.0.30] - 2026-08-31

### Added

- DeployBaseTemplates task that deploys base templates with pages, areas, interactive flows and other options.  
- Added selectedDocumentObjectsFile, selectedDocumentObjects, subProjectId to project config to assist with partial
  migration

### Changed

- Removed all the "<task>Ids" variants, they are now replaced by selectedDocumentObjects
- Updated import example to use variables for numberTo/emailTo fields instead of hardcoded strings

### Fixed

- Variables used in display rules with functions correctly registered for Interactive output (minimal supported Designer version is now 17.0.696.0)

## [17.0.29] - 2026-08-14

### Added

- Added base template model, builder and database table. Document objects and display rules can reference them by id
- Layout index.html able to export suggested base template setup to layout csv file. Importing it creates base templates,
  links templates and pages to them and assigns areas to created base template areas via interactive flow names.
- Introducing index into the layout mappings to be resistant to sorting and other potential discrepancies

### Changed

- Made builder properties public
- Further improvements to builder consistency, added overloads accepting prebuilt objects
- **Breaking** - Removed `TableBuilder.Row.addCells(List<TableBuilder.Cell>)`
  overload and replaced it by one that takes list of already built cells instead of cell builders. You will need to
  adjust your code to build the cells before adding them to the row.
- AreasExport and AreasImport tasks renamed to LayoutExport and LayoutImport to better reflect their purpose.

### Fixed

- Deployment report showing next icm path for internal display rules

## [17.0.28] - 2026-08-04

### Added

- Support for multichannel templates (content/email/sms)
- `Left`, `Right`, `Contains`, `Trim` functions to display rules

### Changed

- **Breaking** - `PageOptions` were moved from `com.quadient.migration.shared` to the
`com.quadient.migration.api.dto.migrationmodel` package, you will need to adjust imports in your code to reflect the new
path.
- Removed usedBy from the displayRuleReport
- `collectRefs()` on the migration objects now returns a set rather than a list to avoid duplicates

### Fixed

- Calculation of deploy order not accounting for transitive dependencies
- displayRuleRef with targetId (not definition) incorrectly failing in first match case branches

## [17.0.27] - 2026-07-14

### Added

- Naming support to Areas

### Changed

- Cleaned, standardized and extended content preview in mapping/report files
- More robust table fingerprint used for mapping

### Fixed

## [17.0.26] - 2026-07-09

### Added

- Added support for categorization metadata for both evolve and flex targets
- Table mapping with possibility to mark table for flattening during deployment

### Changed

### Fixed

- Fix missing image errors when deploying to Evolve
- Fixed database migrations creating latest table state in the first stage instead of building incrementally
- Cleaned up AcknowledgementLetterFromSource example
- Fixed handling of styles containing spaces sometimes causing deployment errors
- Truncating content preview in area mapping for better readability
- Potential condition variable name collision solved by better naming and positioning under the condition flow/rowset
- Fill styles have unique names to prevent name collisions

## [17.0.25] - 2026-06-15

### Added

- Added initial support for direct deployment to Evolve
- Allow mapping variables to system variables (e.g. PageCounter) via variable structure paths and names

### Changed

- Updated gradle to 9.5.1
- layout/index.html slight visual and performance improvements

### Fixed

- SelectByLanguage with a single case matching the default language is flattened into a Simple flow
- Deploying a table with no body rows now fails with a descriptive error
- Issues with very old mapping db records not being upgraded correctly
- An extra space in alignRightParagraphStyle in import script
- Deduplicated colors and set name for each color

## [17.0.24] - 2026-06-04

### Added

- layout/index.html that visualizes csv data of `Export Areas` script. It calculates similarity, suggests merged areas
  and groups similar templates and pages together as potential based template candidates. Has several options to adjust
  the results.

### Changed

- Unify dependency version under a single catalogue

### Fixed

## [17.0.23] - 2026-05-25

### Added

### Changed

- Bach database operations in mappings

### Fixed

## [17.0.22] - 2026-05-21

### Added

- Added barcode and QR code support
- Cell overflow options
- Templates in Interactive output work directly with areas in its content
- Pages marked as internal are utilized (for Interactive flows) in Interactive output without creating standalone .jld file

### Changed

- Shape (line) in Migration Model Example moved to header part of the document to avoid collision with new and dynamic content

### Fixed

- First match snippet in Designer output rendered as an inline first match flow to better fit its inline nature
- Wrapping cell content to block in Interactive output for specific cases
- Image dimensions in Interactive can be editable even without specified height or width

## [17.0.21] - 2026-05-07

### Added

- Conflict validation as a check to prevent any overwrites by the following deployment
- Allow building of first match snippets
- Possibility to nest repeated row into repeated row

### Changed

- Fallback placeholder text for unmapped repeated content and row to be distinguishable from one another
- Minimal supported Designer version is now 17.0.674.0
- Restructure the AI parser instructions as skill, based on the https://agentskills.io/specification

### Fixed

## [17.0.20] - 2026-04-27

### Added

- Display rule option for repeated row

### Changed

### Fixed

- Flow name collision in specific Interactive flow cases by suffixing with Interactive flow name when needed

## [17.0.19] - 2026-04-23

### Added

- Support for interactive simple snippets
- Added ActivateIds task
- New column layout content that works as modifier for current block or whole template depending on its settings
- Support for existing table styles
- $ sign can also be used in addition to @ sign to reference variables in variable path mapping
- Added shapes support

### Changed

### Fixed

- Ref instances now cannot be created with an empty ID
- Deployment report correctly handles missing objects
- Apply border style fill even if there are no borderline styles to apply

## [17.0.18] - 2026-04-08

### Added

- Paragraph and Text style references can also work with Interactive display names
- External display rule support along with metadata, subject, target aliasing,
  base template override, variable structure override and target folder
  override support
- Array and subtree types for variables
- Support for content (and table rows) repeated by referred array variables
- In both repeated content and variable structure paths it is possible to use literal path (e.g. Data.Clients.Value)
  or reference to a variable
- Validate that IPS does not use unsupported parameters on first access
- Support for referencing of some objects in builders by the object itself (besides id or ref object)

### Changed

- Paragraph and Text styles now can contain both definition and reference. Ref takes precedence over definition.
- Size retains unit with which it was created. This also solves some floating-point precision issues.

### Fixed

- Display rule report not showing all parents in usedBy
- Change default flowArea and flow in style definition template to avoid potential clash with default naming of flows
  in generated document templates.

## [17.0.17] - 2026-03-10

### Added

- Border configuration options to tables
- Option to add list of rows to table and list of cells to table row in their respective builders
- Support for document object pdf tagging/accessibility metadata
- Added Hierarchy task and its accompanying html visualisation

### Changed

- Changed variable paths in Migration Model Example to Data.Clients.Value and cleansed their names of variable suffix

### Fixed

- Cell condition flows are now wrapped in simple section flows to work properly in Interactive output

## [17.0.16] - 2026-02-17

### Added

- Agent instructions and API reference for writing to help with writing new parsers with AI help

### Changed

### Fixed

## [17.0.15] - 2026-02-13

### Added

- Added azureAI sample files
- Introduced attachment table that allows to work with static files. Export/import, path config and other support included
- Areas have flowToNextPage property (false by default) available in Area builder and import/export scripts.

### Changed

### Fixed

- Fixed incorrect content being generated for external blocks in Designer output

## [17.0.14] - 2026-02-03

### Added

- Added sample input files for DocBook example to the resources folder
- deployStyles now creates wfd as well as jld style definition for interactive
- A warning will now be printed if an unsupported GA version of IPS is detected
- PDF tagging support and alternate text option for tables
- PDF tagging support for paragraph styles including support in export/import mapping scripts
- Alternate text option for images including support in export/import mapping scripts
- New Hyperlink text content
- Added more upsertBatch functions to repos
- Introduced azureAI parser

### Changed

- Improve caching behavior of internal repositories

### Fixed

## [17.0.13] - 2026-01-13

### Added

- Support for the Description(Subject) Interactive metadata (recommended minimal Designer version **17.0.638.0**)

### Changed

### Fixed

## [17.0.12] - 2025-12-18

### Added

- Added `string()` convenience method to all DocumentContent builders for creating paragraphs with simple text content

### Changed

- Refactored DocumentContent builders to use shared interface, reducing code duplication and improving consistency
- Standardized string-handling methods: deprecated `content(String)` in favor of `string(String)` for clarity

### Fixed

- Complexity report now correctly collects display rule usage statistics from document object references
- Collecting references from document objects and document object references now correctly returns display rule
  reference usages
- Document object builder now assigns variable structure reference when building document object
- Some specific errors were not properly identified or logged during deployment
- Added status tracking for non-IPS errors
- Fixed values of last status and next action in deployment report for specific cases related to errors and repeated
  deployments

## [17.0.11] - 2025-12-03

### Added

- Add read-only column/field `originalName` to relevant mapping files

### Changed

- Align originLocations to the right in mapping CSVs (and unify the naming to `originlocations`)
- Mark read-only columns with a `(read-only)` suffix in CSV headers
- Allow mapping of empty (delete) values in mapping CSVs (useful for variable structure path/name)

### Fixed

- Fix mapping of areas that incorrectly assigned areas to their positions

## [17.0.10] - 2025-11-21

### Added

### Changed

- Improved error message when active project config could not be found

### Fixed

- Metadata db migration not setting a proper default value

## [17.0.9] - 2025-11-20

### Added

### Changed

### Fixed

- Handle SelectByLanguage in complexity report
- Skip mapping migration not correctly handling Unsupported document object mapping

## [17.0.8] - 2025-11-20

### Added

- Ability to skip document objects and images on purpose

### Changed

- **Breaking** Removed the `Unsupported` document object type
  - Update your parser scripts to use the "skip" functionality instead, and change the `Unsupported` type to the most fitting type based on the document object
- **Breaking** Images with `Unknown` type or empty `sourcePath` must be explicitly skipped to avoid deployment failures
  - Update your parser scripts to mark these images as skipped

### Fixed

- Language variable boolean value is now correctly parsed in VariablesImport script
- Ensure document object content always contains at least one paragraph

### Removed

## [17.0.7] - 2025-11-12

### Added

- Verify existence of base template during interactive deployment

### Changed

- Flow areas in Designer output no longer have FlowToNextPage option due to performance reasons.

### Fixed

### Removed

## [17.0.6] - 2025-11-07

### Added

- Support for ICM metadata

### Changed

### Fixed

### Removed

## [17.0.5] - 2025-11-06

### Added

- Select by language document content option to specify different content for different languages in a document (recommended minimal Designer version **17.0.635.0**)
- Project config default language option
- Option to set language variable in variable structure that is used in Designer output. Is included in variable
  export/import.

### Changed

### Fixed

- Default value of style definition path in app is now correctly set to null instead of empty string

### Removed

## [17.0.4] - 2025-10-13

### Added

- Image export/import now include an imageType field to support image formats.

### Changed

- Split document and image export/import scripts

### Fixed

- Display rule database migration
- Display rule report failing when origin content was missing

### Removed

## [17.0.3] - 2025-10-10

### Added

- Styles validation against style definition and corresponding gradle tasks
- Font identification based on used text styles and font (subfont) file localization in ICM font root folder
- Project config option to override default font root folder
- Support for function calls in display rules

### Changed

### Removed

### Fixed

- Some chars (.,:?!- etc.) in variable names/paths are now correctly transformed to underscore (\_) when used in display rule scripts (condition flows)

## [17.0.2] - 2025-09-23

### Added

- variable structure allows to override variable names that has priority over default variable name
- `styleDefinitionPath` to project config, allows to specify which style definition to use or deploy

### Changed

- New mapping column in variables import/export scripts called `inspire_name` allows to override variable name in the current variable structure

### Removed

## [0.0.1] - 2025-09-15

### Added

- This CHANGELOG file

[unreleased]: https://github.com/quadient/migration-stack/compare/v17.0.34...HEAD
[17.0.34]: https://github.com/quadient/migration-stack/compare/v17.0.33...v17.0.34
[17.0.33]: https://github.com/quadient/migration-stack/compare/v17.0.32...v17.0.33
[17.0.32]: https://github.com/quadient/migration-stack/compare/v17.0.31...v17.0.32
[17.0.31]: https://github.com/quadient/migration-stack/compare/v17.0.30...v17.0.31
[17.0.30]: https://github.com/quadient/migration-stack/compare/v17.0.29...v17.0.30
[17.0.29]: https://github.com/quadient/migration-stack/compare/v17.0.28...v17.0.29
[17.0.28]: https://github.com/quadient/migration-stack/compare/v17.0.27...v17.0.28
[17.0.27]: https://github.com/quadient/migration-stack/compare/v17.0.26...v17.0.27
[17.0.26]: https://github.com/quadient/migration-stack/compare/v17.0.25...v17.0.26
[17.0.25]: https://github.com/quadient/migration-stack/compare/v17.0.24...v17.0.25
[17.0.24]: https://github.com/quadient/migration-stack/compare/v17.0.23...v17.0.24
[17.0.23]: https://github.com/quadient/migration-stack/compare/v17.0.22...v17.0.23
[17.0.22]: https://github.com/quadient/migration-stack/compare/v17.0.21...v17.0.22
[17.0.21]: https://github.com/quadient/migration-stack/compare/v17.0.20...v17.0.21
[17.0.20]: https://github.com/quadient/migration-stack/compare/v17.0.19...v17.0.20
[17.0.19]: https://github.com/quadient/migration-stack/compare/v17.0.18...v17.0.19
[17.0.18]: https://github.com/quadient/migration-stack/compare/v17.0.17...v17.0.18
[17.0.17]: https://github.com/quadient/migration-stack/compare/v17.0.16...v17.0.17
[17.0.16]: https://github.com/quadient/migration-stack/compare/v17.0.15...v17.0.16
[17.0.15]: https://github.com/quadient/migration-stack/compare/v17.0.14...v17.0.15
[17.0.14]: https://github.com/quadient/migration-stack/compare/v17.0.13...v17.0.14
[17.0.13]: https://github.com/quadient/migration-stack/compare/v17.0.12...v17.0.13
[17.0.12]: https://github.com/quadient/migration-stack/compare/v17.0.11...v17.0.12
[17.0.11]: https://github.com/quadient/migration-stack/compare/v17.0.10..v17.0.11
[17.0.10]: https://github.com/quadient/migration-stack/compare/v17.0.9..v17.0.10
[17.0.9]: https://github.com/quadient/migration-stack/compare/v17.0.8..v17.0.9
[17.0.8]: https://github.com/quadient/migration-stack/compare/v17.0.7..v17.0.8
[17.0.7]: https://github.com/quadient/migration-stack/compare/v17.0.6..v17.0.7
[17.0.6]: https://github.com/quadient/migration-stack/compare/v17.0.5..v17.0.6
[17.0.5]: https://github.com/quadient/migration-stack/compare/v17.0.4..v17.0.5
[17.0.4]: https://github.com/quadient/migration-stack/compare/v17.0.3..v17.0.4
[17.0.3]: https://github.com/quadient/migration-stack/compare/v17.0.2..v17.0.3
[17.0.2]: https://github.com/quadient/migration-stack/compare/v0.0.1..v17.0.2
[0.0.1]: https://github.com/quadient/migration-stack/releases/tag/v0.0.1

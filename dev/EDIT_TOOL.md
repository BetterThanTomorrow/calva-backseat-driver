# Batch Structural Edit Tool - Calva Backseat Driver

## Overview

`clojure_edit_files` is a batch structural editing tool that handles create, replace, insert, and append operations across multiple files in a single call. It leverages Calva's ranges API for semantic Clojure editing, with automatic bracket balancing via Parinfer.

## Design Evolution

The current batch approach consolidates four individual tools:
- `replace_top_level_form` → `type: "replace"`
- `insert_top_level_form` → `type: "insert"`
- `clojure_create_file` → `type: "create"`
- `clojure_append_code` → `type: "append"`

Text targeting (scan ±2 lines around target) remains the core positioning mechanism for replace/insert.

## Architecture

```
Input: [{type, filePath, ...params}]
       ↓
Schema Validation (blocks all on error)
       ↓
Index edits (preserve original order)
       ↓
Group by filePath
       ↓
Per file: watch the lint → sort → apply sequentially → wait until the lint is in → diff
       ↓
Output: {summary, files: {path: {edits, new-problems, resolved-problems}}}
```

### Sort Order Within a File
1. `create` first
2. `replace`/`insert` by line descending (highest first)
3. `append` last

### Failure Handling
- Schema errors: block entire batch
- Edit failures: continue within file; the file's `edits` lists the edits that failed
- Cross-file: files processed sequentially, all attempted regardless of failures

## Tool API

### Input Schema
```json
{
  "edits": [
    {"type": "replace", "filePath": "/abs/path.clj", "line": 23, "targetLineText": "(defn foo", "newForm": "(defn foo [x] x)"},
    {"type": "insert", "filePath": "/abs/path.clj", "line": 10, "targetLineText": "(defn bar", "newForm": "(defn helper [] nil)"},
    {"type": "append", "filePath": "/abs/path.clj", "code": "(defn new-fn [] :ok)"},
    {"type": "create", "filePath": "/abs/new.clj", "content": "(ns my.new)\n\n(defn init [] :ok)"}
  ]
}
```

### Constraints
- At most one `create` per filePath
- At most one `append` per filePath
- `filePath` must be absolute (starts with `/`)
- `replace`/`insert` require: `line` (integer), `targetLineText` (string), `newForm` (string)

### Response Shape
```clojure
{:summary "3/4 edits applied across 2 files"
 :files {"/path/a.clj" {:edits [{:success false :error "..." :remedy "..." :file-context "..." :index 1}]
                         :new-problems [{:line 12 :column 14 :severity "warning"
                                         :code "unused-binding" :message "unused binding w"}]
                         :resolved-problems []}
         "/path/b.clj" {:new-problems []
                         :resolved-problems [{:line 30 :column 3 :severity "error"
                                              :code "invalid-arity" :message "..."}]}}}
```

- `edits` lists the edits with something to say, by their `index` in the call: an edit that failed, an edit that wasn't saved (`:saved false` and a `:note`), and an edit that landed on a line other than the one given (`:actual-line-used`). A file whose edits all landed where aimed and were saved has no `edits`.
- `disk-matches-buffer?` is there only when it is false.
- `new-problems` and `resolved-problems` are the clj-kondo problems the edits brought and resolved, with lines and columns from 1: a new problem's line after the edits, a resolved problem's line before them. clojure-lsp's own diagnostics are left out, and each problem is reported once, however many clojure-lsp servers lint the file. A file where no edit changed the text has neither, and doesn't wait.
- `lint-note` takes the place of the two lists when there is no lint to give: the lint isn't in after 2 seconds, or no clojure-lsp answered for the file.

### When the lint is in

clojure-lsp publishes a file's lint without saying which text it linted, so the edit flow waits until clojure-lsp has caught up. `lint_wait.cljs` watches the file's diagnostics and text changes and asks for the file's document symbols, which clojure-lsp answers once its analysis has reached the edited text. The rule for what that means, a pure function, is `lint/edit-step`, and the first edit after clojure-lsp opened a file, which clojure-lsp doesn't wait for, has a rule of its own there. Each file gets at most 2 seconds of waiting.
- The diff is in `lint.cljs`, and the file's result is built in `batch-edit/batch-result`.

## Implementation

### Key Files
- `src/calva_backseat_driver/integrations/calva/batch_edit.cljs` — pure validation, sorting, and the batch's result
- `src/calva_backseat_driver/integrations/calva/lint.cljs` — pure: a file's problems, the diff of its lint before and after the edits, and the rule for when the lint is in
- `src/calva_backseat_driver/integrations/calva/lint_wait.cljs` — waits for the lint as the rule says: watches the file's diagnostics and text changes, asks for its symbols, keeps the timer
- `src/calva_backseat_driver/integrations/calva/features.cljs` — orchestration (`edit-files+`)
- `src/calva_backseat_driver/integrations/calva/editor.cljs` — core edit primitives
- `src/calva_backseat_driver/mcp/requests.cljs` — MCP handler
- `src/calva_backseat_driver/tools.cljs` — VS Code Language Model tool registration

### Core Functions
- `batch-edit/validate-edit-schema` — pure pre-validation
- `batch-edit/sort-edits-for-file` — pure sort for safe application order
- `batch-edit/batch-result` — the summary and each file's result
- `lint/changes` — the problems the edits brought and resolved
- `lint/edit-step` and `lint/opening-step` — the rule for when an edited file's lint is in, and an opened file's
- `features/edit-files+` — orchestration entry point
- `editor/apply-form-edit+` — single form edit without diagnostics
- `editor/create-file-core+` — file creation without diagnostics
- `editor/append-code-core+` — append without diagnostics

## Known Issues & Workarounds

- **Large line offsets**: May exceed scan window (±2 lines). Consider expanding window or using absolute positioning
- **Non-structural edits**: AI agents are instructed via error messages to use built-in line-oriented tools for top-level comments and other non-structural content


## Security & Testing

TODO!

**Security**: Validate file paths, check permissions, sanitize input, respect REPL security model.

**Testing**: Unit tests for accuracy/error handling, integration tests for workflows, interactive testing with real codebases.

---

This toolset enables AI agents to edit Clojure code effectively by respecting the language's form-based nature while using error messages and validation to guide agents toward appropriate tools for different editing tasks.

(ns calva-backseat-driver.integrations.calva.features
  "A batch of structural edits: validated as a whole, then applied file by file."
  (:require
   [calva-backseat-driver.integrations.calva.batch-edit :as batch-edit]
   [calva-backseat-driver.integrations.calva.editor :as editor]
   [calva-backseat-driver.integrations.calva.lint :as lint]
   [calva-backseat-driver.integrations.calva.lint-wait :as lint-wait]))

(defn- apply-single-edit+
  "Apply a single edit operation. Returns {:success true ...} or {:success false ...}"
  [edit {:editor/keys [search-padding context-padding before-change]}]
  (case (:type edit)
    "create"  (editor/create-file-core+ (:filePath edit) (:content edit))
    "append"  (editor/append-code-core+ (:filePath edit) (:code edit) before-change)
    "replace" (editor/apply-form-edit-by-line-with-text-targeting
               {:editor/file-path (:filePath edit)
                :editor/line-number (:line edit)
                :editor/target-line (:targetLineText edit)
                :editor/new-form (:newForm edit)
                :editor/ranges-fn-key :currentTopLevelForm
                :editor/search-padding search-padding
                :editor/context-padding context-padding
                :editor/before-change before-change})
    "insert"  (editor/apply-form-edit-by-line-with-text-targeting
               {:editor/file-path (:filePath edit)
                :editor/line-number (:line edit)
                :editor/target-line (:targetLineText edit)
                :editor/new-form (:newForm edit)
                :editor/ranges-fn-key :insertionPoint
                :editor/search-padding search-padding
                :editor/context-padding context-padding
                :editor/before-change before-change})
    (js/Promise.resolve {:success false :error (str "Unknown edit type: " (:type edit))})))

(defn- ^:async apply-edits+
  "Applies `edits` one after the other, continuing on failure. Returns their results."
  [edits edit-opts]
  (loop [remaining edits
         acc []]
    (if (empty? remaining)
      acc
      (let [edit (first remaining)
            result (await (apply-single-edit+ edit edit-opts))]
        (recur (rest remaining)
               (conj acc (assoc result :index (:index edit))))))))

(defn- ^:async note-before-change+
  "Opens the file, waits for its lint when the edit flow is the one opening it, then
   notes the file's diagnostics and document version, and arms the mark for its first
   change."
  [watch file-path opened-by-edit?]
  (let [{:document/keys [version]} (await (lint-wait/document-facts+ file-path))
        opening (when opened-by-edit?
                  (await (lint-wait/opened-lint+ watch)))
        diagnostics (await (editor/get-diagnostics-for-file file-path))]
    (lint-wait/arm-mark! watch :first-change)
    {:before/diagnostics diagnostics
     :before/version version
     :before/opening opening}))

(defn- before-change-once
  "Returns the function the editing functions call before each change of the file's
   text, which notes the file before the first one, and the atom holding that note."
  [watch file-path opened-by-edit?]
  (let [!noted (atom nil)]
    [(fn []
       (or @!noted
           (reset! !noted (note-before-change+ watch file-path opened-by-edit?))))
     !noted]))

(defn- ^:async edited-outcome+
  "Waits for the lint of the edited text, with what remains of the 2 s after an opening
   wait, and resolves to how the wait ended."
  [watch file-path {:before/keys [version opening]} first-edit-after-opening?]
  (let [changes (lint-wait/changes-since watch :first-change)
        {:opening/keys [ms answer-ms]} opening
        opening-ms (or ms 0)
        {:document/keys [line-count]} (await (lint-wait/document-facts+ file-path))
        now (js/Date.now)]
    (await (lint-wait/edited-lint+
            watch
            {:lint-wait/deadline (+ now (- lint/wait-ms opening-ms))
             :lint-wait/first-edit-after-opening? (or first-edit-after-opening? (= 1 version))
             :lint-wait/change-count (count changes)
             :lint-wait/lint-empty? (lint-wait/marked-empty? watch :first-change)
             :lint-wait/line-count line-count
             :lint-wait/opening-answer-ms answer-ms
             :lint-wait/first-change-at (first changes)
             :lint-wait/last-save-at now}))))

(defn- ^:async file-lint+
  "Resolves to the file's part of the result about its lint, or nil when no edit changed
   the file's text. A created file's lint before is none."
  [watch file-path {:file/keys [created noted line-shifts first-edit-after-opening?]}]
  (let [opening-outcome (:opening/outcome (:before/opening noted))
        changed? (seq (lint-wait/changes-since watch :first-change))
        before (if created [] (:before/diagnostics noted))
        outcome (cond
                  (and changed? (#{:lint-late :no-clojure-lsp} opening-outcome)) opening-outcome
                  changed? (await (edited-outcome+ watch file-path noted first-edit-after-opening?))
                  created (:opening/outcome created))]
    (when outcome
      (lint/file-lint outcome
                      before
                      (await (editor/get-diagnostics-for-file file-path))
                      line-shifts))))

(defn- ^:async apply-watched-file-batch+
  "Applies a file's sorted `edits` while its watch watches it. A create is opened and
   its lint waited for before the file's other edits."
  [{:file/keys [watch opened-by-edit?] file-path :file/path} edits edit-opts]
  (let [create (first (filter #(= "create" (:type %)) edits))
        create-result (when create
                        (assoc (await (apply-single-edit+ create edit-opts)) :index (:index create)))
        created (when (:success create-result)
                  (await (lint-wait/created-lint+ watch file-path)))
        [before-change !noted] (before-change-once watch file-path (and opened-by-edit? (not created)))
        results (into (if create-result [create-result] [])
                      (await (apply-edits+ (remove #{create} edits)
                                           (assoc edit-opts :editor/before-change before-change))))
        noted (when-let [noting @!noted]
                (try
                  (await noting)
                  (catch :default _ nil)))]
    {:batch/edit-results results
     :batch/disk-matches-buffer? (await (editor/disk-matches-document? file-path))
     :batch/lint (await (file-lint+ watch file-path
                                    {:file/created created
                                     :file/noted (cond-> noted
                                                   created (assoc :before/opening created))
                                     :file/line-shifts (keep :editor/line-shift results)
                                     :file/first-edit-after-opening? (or opened-by-edit? (some? created))}))}))

(defn- ^:async apply-file-batch+
  "Apply all edits for a single file. Sorts edits, applies sequentially, continues on
   failure. Returns the edits' results, whether the file on disk matches the editor's
   buffer, and what the edits did to the file's lint, once the lint is in."
  [file-path edits edit-opts]
  (let [opened-by-edit? (not (lint-wait/open? file-path))
        watch (lint-wait/watch! file-path)]
    (try
      (await (apply-watched-file-batch+ {:file/watch watch
                                         :file/path file-path
                                         :file/opened-by-edit? opened-by-edit?}
                                        (batch-edit/sort-edits-for-file edits)
                                        edit-opts))
      (finally
        (lint-wait/stop! watch)))))

(defn- ^:async apply-file-batches+
  "Apply the edits in `grouped`, a map from file path to its edits, one file after the
   other. Returns a map from file path to what the file's edits gave."
  [grouped edit-opts]
  (loop [remaining (keys grouped)
         acc {}]
    (if (empty? remaining)
      acc
      (let [file-path (first remaining)
            result (await (apply-file-batch+ file-path (get grouped file-path) edit-opts))]
        (recur (rest remaining)
               (assoc acc file-path result))))))

(defn ^:async edit-files+
  "Execute a batch of structural edits across one or more files.
   Pre-validates schema, groups by file, sorts within each file,
   applies sequentially (continues on failure), and reports per file what the edits
   did to its lint."
  [edits {:editor/keys [search-padding context-padding]}]
  (let [validation-errors (batch-edit/validate-edit-schema edits)]
    (if validation-errors
      {:error "Schema validation failed — no edits were applied"
       :validation-errors validation-errors}
      (let [indexed-edits (map-indexed (fn [idx edit] (assoc edit :index idx)) edits)
            grouped (group-by :filePath indexed-edits)]
        (batch-edit/batch-result (count edits)
                                 (await (apply-file-batches+ grouped
                                                             {:editor/search-padding search-padding
                                                              :editor/context-padding context-padding})))))))

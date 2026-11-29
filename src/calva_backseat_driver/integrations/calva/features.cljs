(ns calva-backseat-driver.integrations.calva.features
  "A batch of structural edits: validated as a whole, then applied file by file."
  (:require
   [calva-backseat-driver.integrations.calva.batch-edit :as batch-edit]
   [calva-backseat-driver.integrations.calva.editor :as editor]
   [calva-backseat-driver.integrations.calva.lint :as lint]))

(defn- apply-single-edit+
  "Apply a single edit operation. Returns {:success true ...} or {:success false ...}"
  [edit search-padding context-padding]
  (case (:type edit)
    "create"  (editor/create-file-core+ (:filePath edit) (:content edit))
    "append"  (editor/append-code-core+ (:filePath edit) (:code edit))
    "replace" (editor/apply-form-edit-by-line-with-text-targeting
               {:editor/file-path (:filePath edit)
                :editor/line-number (:line edit)
                :editor/target-line (:targetLineText edit)
                :editor/new-form (:newForm edit)
                :editor/ranges-fn-key :currentTopLevelForm
                :editor/search-padding search-padding
                :editor/context-padding context-padding})
    "insert"  (editor/apply-form-edit-by-line-with-text-targeting
               {:editor/file-path (:filePath edit)
                :editor/line-number (:line edit)
                :editor/target-line (:targetLineText edit)
                :editor/new-form (:newForm edit)
                :editor/ranges-fn-key :insertionPoint
                :editor/search-padding search-padding
                :editor/context-padding context-padding})
    (js/Promise.resolve {:success false :error (str "Unknown edit type: " (:type edit))})))

(defn- ^:async apply-file-batch+
  "Apply all edits for a single file. Sorts edits, applies sequentially, continues on
   failure. Returns the edits' results, whether the file on disk matches the editor's
   buffer, and what the edits that landed did to the file's lint."
  [file-path edits search-padding context-padding]
  (let [sorted-edits (batch-edit/sort-edits-for-file edits)
        diagnostics-before (await (editor/get-diagnostics-for-file file-path))
        results (loop [remaining sorted-edits
                       acc []]
                  (if (empty? remaining)
                    acc
                    (let [edit (first remaining)
                          result (await (apply-single-edit+ edit search-padding context-padding))]
                      (recur (rest remaining)
                             (conj acc (-> result
                                           (assoc :index (:index edit))
                                           (dissoc :diagnostics-before-edit :diagnostics-after-edit)))))))
        landed? (some :success results)
        diagnostics-after (when landed?
                            (await (editor/poll-diagnostics+ file-path diagnostics-before)))]
    {:batch/edit-results results
     :batch/disk-matches-buffer? (await (editor/disk-matches-document? file-path))
     :batch/lint (when landed?
                   (lint/changes diagnostics-before
                                 diagnostics-after
                                 (keep :editor/line-shift results)))}))

(defn- ^:async apply-file-batches+
  "Apply the edits in `grouped`, a map from file path to its edits, one file after the
   other. Returns a map from file path to what the file's edits gave."
  [grouped search-padding context-padding]
  (loop [remaining (keys grouped)
         acc {}]
    (if (empty? remaining)
      acc
      (let [file-path (first remaining)
            result (await (apply-file-batch+ file-path (get grouped file-path) search-padding context-padding))]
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
                                 (await (apply-file-batches+ grouped search-padding context-padding)))))))

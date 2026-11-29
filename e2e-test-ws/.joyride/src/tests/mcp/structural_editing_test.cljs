(ns tests.mcp.structural-editing-test
  (:require
   ["fs" :as fs]
   ["path" :as path]
   ["vscode" :as vscode]
   [cljs.test :refer [is testing]]
   [clojure.string :as string]
   [e2e.macros :refer [deftest-async]]
   [e2e.mcp-helpers :as mcp]
   [e2e.utils :refer [wait-for+]]))

(def ^:private test-file-name "structural_edit_target.clj")

(defn- test-file-path []
  (path/join (.-fsPath mcp/workspace-uri) test-file-name))

(defn- ^:async read-test-file+ [previous-content]
  (if (some? previous-content)
    ;; Poll until content changes from previous
    ;; Ignore empty string — transient state from truncate-before-write on Linux
    (await (wait-for+ #(let [content (fs/readFileSync (test-file-path) "utf8")]
                         (when (and (seq content)
                                    (not= content previous-content))
                           content))
                      :interval 10
                      :timeout 5000
                      :message "File content did not change within 5s"))
    ;; No previous content — just read (file was just created)
    (fs/readFileSync (test-file-path) "utf8")))

(defn- delete-test-file! []
  (when (fs/existsSync (test-file-path))
    (fs/unlinkSync (test-file-path))))

(defn- count-consecutive-blank-lines
  "Returns the maximum number of consecutive blank lines in text"
  [text]
  (let [lines (string/split-lines text)]
    (->> lines
         (partition-by string/blank?)
         (filter #(string/blank? (first %)))
         (map count)
         (apply max 0))))

(defn- initial-file-content []
  (string/join "\n"
               ["(ns structural-edit-target)"
                ""
                "(defn add-numbers"
                "  \"Adds a and b\""
                "  [a b]"
                "  (+ a b))"
                ""
                "(defn subtract-numbers"
                "  \"Subtracts b from a\""
                "  [a b]"
                "  (- a b))"
                ""]))

(defn- expect-tool-failure [result expected-fragment]
  (let [error-text (or (:error result)
                       ;; Check per-file edit errors in the new batch format
                       (some (fn [[_path file-result]]
                               (some (fn [edit]
                                       (when (false? (:success edit))
                                         (:error edit)))
                                     (:edits file-result)))
                             (:files result))
                       "")]
    (string/includes? error-text expected-fragment)))

(defn- batch-success?
  "Check if a batch edit result indicates all edits succeeded.
   Summary format: 'N/M edits applied across K files' — success when N equals M."
  [result]
  (when-let [summary (:summary result)]
    (let [[_ applied total] (re-find #"(\d+)/(\d+)" summary)]
      (= applied total))))

(def ^:private tiny-file-name "structural_edit_tiny_target.clj")
(defn- tiny-file-path []
  (path/join (.-fsPath mcp/workspace-uri) tiny-file-name))

(defn- delete-tiny-file! []
  (when (fs/existsSync (tiny-file-path))
    (fs/unlinkSync (tiny-file-path))))

(defn- active-editor-path []
  (some-> vscode/window .-activeTextEditor .-document .-uri .-fsPath))

(defn- file-in-visible-editors? [file-path]
  (some #(= (.-fsPath (.-uri (.-document ^js %))) file-path)
        vscode/window.visibleTextEditors))

(defn- ^:async activate-decoy-editor+ []
  (let [uri (vscode/Uri.joinPath mcp/workspace-uri ".vscode" "settings.json")]
    (let [document (await (vscode/workspace.openTextDocument uri))
          _ (await (vscode/window.showTextDocument document #js {:preview false}))
          _ (await (wait-for+ #(when (= (.-fsPath uri) (active-editor-path))
                                 true)
                              :interval 10
                              :timeout 5000
                              :message "Decoy editor did not become active within 5s"))]
      nil)))

;; --- Test scenario helpers ---

(defn- ^:async test-create-file+ [socket file-path]
  (let [result (await (mcp/call-tool socket 100 "clojure_edit_files"
                                     {:edits [{:type "create"
                                               :filePath file-path
                                               :content (initial-file-content)}]}))]
    (testing "create_file creates file successfully"
      (is (batch-success? result) "File creation should succeed"))))

(defn- ^:async edit-with-decoy-and-verify+
  "Activate decoy editor, perform edit, verify active editor unchanged and file not visible."
  [_socket _file-path tool-call-fn prev-content]
  (let [_ (await (activate-decoy-editor+))
        active-before (active-editor-path)
        result (await (tool-call-fn))
        content (await (read-test-file+ prev-content))
        active-after (active-editor-path)]
    {:result result :content content
     :active-before active-before :active-after active-after}))

(defn- assert-invisible-edit [{:keys [active-before active-after]} file-path]
  (is (not= active-before file-path)
      "Edit should run while a different file is active")
  (is (not (file-in-visible-editors? file-path))
      "Edited file should not appear in any visible editor")
  (is (= active-after active-before)
      "Active editor should remain unchanged"))

(defn- assert-invisible-spacing-edit
  "Common assertions for invisible edit tests: invisible, success, proper spacing."
  [{:keys [result content] :as ctx} file-path]
  (assert-invisible-edit ctx file-path)
  (is (batch-success? result) "Edit should succeed")
  (is (<= (count-consecutive-blank-lines content) 1)
      "Edit should not leave more than 1 consecutive blank line"))

(defn- ^:async test-replace-trims-whitespace+ [socket file-path]
  (let [ctx
        (await (edit-with-decoy-and-verify+
                socket file-path
                #(mcp/call-tool socket 101 "clojure_edit_files"
                                {:edits [{:type "replace"
                                          :filePath file-path
                                          :line 3
                                          :targetLineText "(defn add-numbers"
                                          :newForm "(defn add-numbers\n  \"Adds a and b\"\n  [a b]\n  (+ a b))\n\n\n"}]})
                nil))]
    (testing "replace trims trailing whitespace"
      (assert-invisible-spacing-edit ctx file-path))))

(defn- ^:async test-replace-idempotent+ [socket file-path]
  (let [content-before (await (read-test-file+ nil))
        result (await (mcp/call-tool socket 102 "clojure_edit_files"
                                     {:edits [{:type "replace"
                                               :filePath file-path
                                               :line 3
                                               :targetLineText "(defn add-numbers"
                                               :newForm "(defn add-numbers\n  \"Adds a and b\"\n  [a b]\n  (+ a b))\n\n"}]}))
        content-after (await (read-test-file+ nil))]
    (testing "replace is idempotent for whitespace"
      (is (batch-success? result) "Second replace should succeed")
      (is (<= (count-consecutive-blank-lines content-after) 1)
          "Repeated replace should not accumulate blank lines")
      (is (= content-before content-after)
          "Replacing with same content should be idempotent"))))

(defn- ^:async test-insert-proper-spacing+ [socket file-path]
  (let [content-before (await (read-test-file+ nil))
        {:keys [_result content] :as ctx}
        (await (edit-with-decoy-and-verify+
                socket file-path
                #(mcp/call-tool socket 103 "clojure_edit_files"
                                {:edits [{:type "insert"
                                          :filePath file-path
                                          :line 3
                                          :targetLineText "(defn add-numbers"
                                          :newForm "(defn multiply-numbers\n  \"Multiplies a and b\"\n  [a b]\n  (* a b))\n\n"}]})
                content-before))]
    (testing "insert produces proper spacing"
      (assert-invisible-spacing-edit ctx file-path)
      (is (string/includes? content "(defn multiply-numbers")
          "Inserted form should appear in file"))))

(defn- ^:async test-append-trims-whitespace+ [socket file-path]
  (let [content-before (await (read-test-file+ nil))
        active-before (active-editor-path)
        result (await (mcp/call-tool socket 104 "clojure_edit_files"
                                     {:edits [{:type "append"
                                               :filePath file-path
                                               :code "(defn divide-numbers\n  \"Divides a by b\"\n  [a b]\n  (/ a b))\n\n\n"}]}))
        content (await (read-test-file+ content-before))
        active-after (active-editor-path)]
    (testing "append trims trailing whitespace"
      (is (batch-success? result) "Append should succeed")
      (is (<= (count-consecutive-blank-lines content) 1)
          "Append should not leave more than 1 consecutive blank line")
      (is (string/includes? content "(defn divide-numbers")
          "Appended form should appear in file")
      (is (not (file-in-visible-editors? file-path))
          "Edited file should not appear in any visible editor after append")
      (is (= active-after active-before)
          "Active editor should remain unchanged after append"))))

(defn- ^:async test-delete-form+ [socket file-path]
  (let [content-before (await (read-test-file+ nil))
        active-before (active-editor-path)
        result (await (mcp/call-tool socket 105 "clojure_edit_files"
                                     {:edits [{:type "replace"
                                               :filePath file-path
                                               :line 8
                                               :targetLineText "(defn add-numbers"
                                               :newForm ""}]}))
        content (await (read-test-file+ content-before))
        active-after (active-editor-path)]
    (testing "replace with empty string deletes form"
      (is (batch-success? result) "Delete should succeed")
      (is (not (string/includes? content "(defn add-numbers"))
          "Deleted form should not appear in file")
      (is (<= (count-consecutive-blank-lines content) 1)
          "Delete should not leave more than 1 consecutive blank line")
      (is (string/includes? content "(defn multiply-numbers")
          "Other forms should remain after delete")
      (is (string/includes? content "(defn subtract-numbers")
          "Other forms should remain after delete")
      (is (not (file-in-visible-editors? file-path))
          "Edited file should not appear in any visible editor after delete")
      (is (= active-after active-before)
          "Active editor should remain unchanged after delete"))))

(defn- ^:async delete-and-verify-gone+
  "Delete a form by replacing with empty string and verify it's gone from file."
  [socket file-path {:keys [id line target-text form-name test-label]}]
  (let [content-before (await (read-test-file+ nil))
        result (await (mcp/call-tool socket id "clojure_edit_files"
                                     {:edits [{:type "replace"
                                               :filePath file-path
                                               :line line
                                               :targetLineText target-text
                                               :newForm ""}]}))
        content (await (read-test-file+ content-before))]
    (testing test-label
      (is (batch-success? result))
      (is (<= (count-consecutive-blank-lines content) 1))
      (is (not (string/includes? content form-name))))))

(defn- test-delete-first-form+ [socket file-path]
  (delete-and-verify-gone+ socket file-path
                           {:id 106 :line 3 :target-text "(defn multiply-numbers"
                            :form-name "(defn multiply-numbers"
                            :test-label "delete first form keeps spacing stable"}))

(defn- test-delete-last-form+ [socket file-path]
  (delete-and-verify-gone+ socket file-path
                           {:id 107 :line 8 :target-text "(defn divide-numbers"
                            :form-name "(defn divide-numbers"
                            :test-label "delete last form keeps spacing stable"}))

(defn- ^:async test-wrong-target-text+ [socket file-path]
  (let [result (await (mcp/call-tool socket 108 "clojure_edit_files"
                                     {:edits [{:type "insert"
                                               :filePath file-path
                                               :line 3
                                               :targetLineText "(defn does-not-exist [x]"
                                               :newForm "(defn nope [] :nope)"}]}))]
    (testing "wrong targetLineText returns clear error"
      (is (expect-tool-failure result "Target line text not found")))))

(defn- ^:async test-fuzzy-window-miss+ [socket file-path]
  (let [result (await (mcp/call-tool socket 109 "clojure_edit_files"
                                     {:edits [{:type "replace"
                                               :filePath file-path
                                               :line 999
                                               :targetLineText "(defn subtract-numbers"
                                               :newForm "(defn subtract-numbers [a b] (- a b))"}]}))]
    (testing "line outside fuzzy window fails even with matching text"
      (is (expect-tool-failure result "Target line text not found")))))

(defn- ^:async test-tiny-file+ [socket]
  (let [create-result (await (mcp/call-tool socket 110 "clojure_edit_files"
                                            {:edits [{:type "create"
                                                      :filePath (tiny-file-path)
                                                      :content "(ns structural-edit-tiny-target)\n(def x 1)\n"}]}))
        replace-result (await (mcp/call-tool socket 111 "clojure_edit_files"
                                             {:edits [{:type "replace"
                                                       :filePath (tiny-file-path)
                                                       :line 2
                                                       :targetLineText "(def x 1)"
                                                       :newForm "(def x 2)"}]}))
        content (await (wait-for+ #(let [c (fs/readFileSync (tiny-file-path) "utf8")]
                                     (when (string/includes? c "(def x 2)") c))
                                  :interval 10
                                  :timeout 5000
                                  :message "Tiny file content did not update within 5s"))]
    (testing "tiny file replace works"
      (is (batch-success? create-result))
      (is (batch-success? replace-result))
      (is (string/includes? content "(def x 2)")))))

(def ^:private continue-file-names
  "A target file for each of the two tests of a batch that continues. With one file for
   both, the second test removed a file that VS Code still had a model of, and saving
   the edit could fail with File Modified Since."
  {:runtime-failure "structural_edit_continue_runtime_target.clj"
   :validation-failure "structural_edit_continue_validation_target.clj"})

(defn- continue-file-path [test-key]
  (path/join (.-fsPath mcp/workspace-uri) (get continue-file-names test-key)))

(defn- delete-continue-files! []
  (doseq [test-key (keys continue-file-names)]
    (when (fs/existsSync (continue-file-path test-key))
      (fs/unlinkSync (continue-file-path test-key)))))

(defn- ^:async test-continue-on-failure+
  "Test that a batch with one valid and one invalid edit applies the valid one."
  [socket {:keys [test-label test-key id-create id-batch valid-edit invalid-edit
                  expected-content expected-error]}]
  (let [file-path (continue-file-path test-key)
        _ (do (delete-continue-files!)
              (await (mcp/call-tool socket id-create "clojure_edit_files"
                                    {:edits [{:type "create"
                                              :filePath file-path
                                              :content (initial-file-content)}]})))
        result (await (mcp/call-tool socket id-batch "clojure_edit_files"
                                     {:edits [valid-edit invalid-edit]}))
        content (fs/readFileSync file-path "utf8")]
    (testing test-label
      (is (not (batch-success? result))
          "Summary should show partial success (1/2)")
      (is (string/includes? (:summary result) "1/2")
          "Summary should report 1 of 2 edits applied")
      (is (string/includes? content expected-content)
          "Valid edit should have been applied")
      (let [file-result (get (:files result) (keyword file-path))
            edit-results (:edits file-result)
            failed (first (filter #(false? (:success %)) edit-results))]
        (is (some? failed) "Failed edit should be in results")
        (is (string/includes? (str (:error failed)) expected-error)
            "Failed edit should report clear error")))))

(defn- test-continue-on-runtime-failure+ [socket]
  (test-continue-on-failure+ socket
                             {:test-label "batch continues past runtime failure"
                              :test-key :runtime-failure
                              :id-create 120 :id-batch 121
                              :valid-edit {:type "replace" :filePath (continue-file-path :runtime-failure)
                                           :line 3 :targetLineText "(defn add-numbers"
                                           :newForm "(defn add-numbers\n  \"Adds two numbers\"\n  [a b]\n  (+ a b))"}
                              :invalid-edit {:type "replace" :filePath (continue-file-path :runtime-failure)
                                             :line 8 :targetLineText "(defn nonexistent-function"
                                             :newForm "(defn replaced [] :replaced)"}
                              :expected-content "Adds two numbers"
                              :expected-error "Target line text not found"}))

(defn- test-continue-on-edit-validation-failure+ [socket]
  (test-continue-on-failure+ socket
                             {:test-label "batch continues past edit-level validation failure"
                              :test-key :validation-failure
                              :id-create 122 :id-batch 123
                              :valid-edit {:type "replace" :filePath (continue-file-path :validation-failure)
                                           :line 3 :targetLineText "(defn add-numbers"
                                           :newForm "(defn add-numbers\n  \"Modified\"\n  [a b]\n  (+ a b))"}
                              :invalid-edit {:type "replace" :filePath (continue-file-path :validation-failure)
                                             :line 8 :targetLineText "; this is a comment"
                                             :newForm "(defn replaced [] :replaced)"}
                              :expected-content "\"Modified\""
                              :expected-error "comment"}))

;; --- Test orchestrator ---

(defn- ^:async activate-target-editor+
  "Show file-path as the active editor (preview false)."
  [file-path]
  (let [uri (vscode/Uri.file file-path)]
    (let [document (await (vscode/workspace.openTextDocument uri))
          _ (await (vscode/window.showTextDocument document #js {:preview false}))
          _ (await (wait-for+ #(when (= file-path (active-editor-path))
                                 true)
                              :interval 10
                              :timeout 5000
                              :message "Target editor did not become active within 5s"))]
      nil)))

(def ^:private !active-file-paths
  "The target files that the active editor tests have created."
  (atom #{}))

(defn- active-file-path
  "The path of an active editor test's own target file, named by the id of the request
   that creates it. With one file for every test, each test removed a file that VS Code
   still had a model of and created it again, and VS Code then ignored the edit that
   came while it loaded the model anew."
  [create-id]
  (path/join (.-fsPath mcp/workspace-uri) (str "structural_edit_active_target_" create-id ".clj")))

(defn- delete-active-files! []
  (doseq [file-path @!active-file-paths]
    (when (fs/existsSync file-path)
      (fs/unlinkSync file-path)))
  (reset! !active-file-paths #{}))

(defn- active-document-dirty? []
  (boolean (some-> vscode/window .-activeTextEditor .-document .-isDirty)))

(defn- disk-equals-active-buffer?
  "True when disk content equals the active editor buffer for file-path."
  [file-path]
  (when-let [doc (some-> vscode/window .-activeTextEditor .-document)]
    (when (= file-path (.-fsPath (.-uri doc)))
      (= (fs/readFileSync file-path "utf8") (.getText doc)))))

(defn- ^:async read-file-content+
  "Read file-path. When previous-content is given, wait briefly for a change; on timeout return current disk content."
  [file-path previous-content]
  (if (some? previous-content)
    (try
      (await (wait-for+ #(let [content (fs/readFileSync file-path "utf8")]
                           (when (and (seq content)
                                      (not= content previous-content))
                             content))
                        :interval 10
                        :timeout 2000
                        :message "File content did not change within 2s"))
      (catch :default _
        (fs/readFileSync file-path "utf8")))
    (fs/readFileSync file-path "utf8")))

(defn- ^:async edit-with-active-target-and-verify+
  "Activate the target file, run tool-call-fn, return edit context including dirty/disk/buffer."
  [file-path tool-call-fn prev-content]
  (let [_ (await (activate-target-editor+ file-path))
        dirty-before (active-document-dirty?)
        result (await (tool-call-fn))
        content (await (read-file-content+ file-path prev-content))
        dirty-after (active-document-dirty?)
        buffer-text (some-> vscode/window .-activeTextEditor .-document .getText)
        disk-matches? (disk-equals-active-buffer? file-path)]
    {:result result
     :content content
     :buffer-text buffer-text
     :dirty-before dirty-before
     :dirty-after dirty-after
     :disk-matches? disk-matches?
     :active-path (active-editor-path)}))

(defn- edits-all-saved?
  "True when a batch tool result lists no edit that wasn't saved. An edit that was saved
   is listed only when it has something else to say."
  [result]
  (not-any? #(false? (:saved %)) (some-> result :files vals first :edits)))

(defn- assert-active-editor-saved
  "#72 contract: active-editor edit succeeds, buffer not dirty, disk equals buffer, edit on disk."
  [{:keys [result dirty-before dirty-after disk-matches? active-path buffer-text content]} file-path expected-fragment]
  (is (false? dirty-before)
      "Active editor buffer should be clean before the edit")
  (is (= file-path active-path)
      "Target file should remain the active editor")
  (is (batch-success? result) "Edit should succeed")
  (is (true? (edits-all-saved? result))
      "Clean active-editor edit should report no unsaved edit")
  (is (string/includes? (str buffer-text) expected-fragment)
      "Edit should land in the active editor buffer")
  (is (false? dirty-after)
      "Active editor buffer should not stay dirty after structural edit (#72)")
  (is (true? disk-matches?)
      "Disk content should equal the active editor buffer after structural edit")
  (is (string/includes? (str content) expected-fragment)
      "Edit should appear on disk"))

(defn- ^:async discard-active-file-editor+
  "Close the active-target editor without saving so setup can recreate the file."
  [file-path]
  (let [_ (when (= file-path (active-editor-path))
            (await (when (active-document-dirty?)
                     (vscode/commands.executeCommand "workbench.action.files.revert")))
            (await (vscode/commands.executeCommand "workbench.action.closeActiveEditor")))]
    nil))

(defn- ^:async setup-active-target-file+ [socket create-id]
  (let [file-path (active-file-path create-id)
        previous-file-path (some #{(active-editor-path)} @!active-file-paths)]
    (swap! !active-file-paths conj file-path)
    (let [_ (when previous-file-path
              (await (discard-active-file-editor+ previous-file-path)))
          _ (await (mcp/call-tool socket create-id "clojure_edit_files"
                                  {:edits [{:type "create"
                                            :filePath file-path
                                            :content (initial-file-content)}]}))]
      file-path)))

(defn- ^:async test-active-editor-replace-saves+ [socket]
  (let [file-path (await (setup-active-target-file+ socket 130))
        ctx (await (edit-with-active-target-and-verify+
                    file-path
                    #(mcp/call-tool socket 131 "clojure_edit_files"
                                    {:edits [{:type "replace"
                                              :filePath file-path
                                              :line 3
                                              :targetLineText "(defn add-numbers"
                                              :newForm "(defn add-numbers\n  \"Adds a and b\"\n  [a b]\n  (+ a b 0))"}]})
                    nil))]
    (testing "active editor replace leaves buffer saved (#72)"
      (assert-active-editor-saved ctx file-path "(+ a b 0)"))))

(defn- ^:async test-active-editor-insert-saves+ [socket]
  (let [file-path (await (setup-active-target-file+ socket 132))
        content-before (fs/readFileSync file-path "utf8")
        ctx (await (edit-with-active-target-and-verify+
                    file-path
                    #(mcp/call-tool socket 133 "clojure_edit_files"
                                    {:edits [{:type "insert"
                                              :filePath file-path
                                              :line 3
                                              :targetLineText "(defn add-numbers"
                                              :newForm "(defn multiply-active\n  [a b]\n  (* a b))\n"}]})
                    content-before))]
    (testing "active editor insert leaves buffer saved (#72)"
      (assert-active-editor-saved ctx file-path "(defn multiply-active"))))

(defn- ^:async test-active-editor-append-saves+ [socket]
  (let [file-path (await (setup-active-target-file+ socket 134))
        content-before (fs/readFileSync file-path "utf8")
        ctx (await (edit-with-active-target-and-verify+
                    file-path
                    #(mcp/call-tool socket 135 "clojure_edit_files"
                                    {:edits [{:type "append"
                                              :filePath file-path
                                              :code "(defn append-active\n  []\n  :ok)\n"}]})
                    content-before))]
    (testing "active editor append leaves buffer saved (#72)"
      (assert-active-editor-saved ctx file-path "(defn append-active"))))

(defn- ^:async dirtify-active-buffer+
  "Insert unsaved user text into the active document for file-path. Leaves isDirty true."
  [file-path marker]
  (let [_ (await (activate-target-editor+ file-path))
        ^js doc (.-document vscode/window.activeTextEditor)
        uri (.-uri doc)
        we (doto (vscode/WorkspaceEdit.)
             (.insert uri (vscode/Position. 0 0) (str ";; " marker "\n")))
        ;; applyEdit returns a Thenable; wait on isDirty rather than coercing its value.
        _ (await (vscode/workspace.applyEdit we))
        _ (await (wait-for+ #(when (.-isDirty doc) true)
                            :interval 10
                            :timeout 2000
                            :message "Buffer did not become dirty after user edit setup"))]
    (is (true? (.-isDirty doc))
        "Setup: buffer should be dirty with unsaved user text")
    (is (false? (string/includes? (fs/readFileSync file-path "utf8") marker))
        "Setup: user marker must not be on disk yet")
    marker))

(defn- ^:async test-active-editor-pre-dirty-does-not-save+ [socket]
  (let [file-path (await (setup-active-target-file+ socket 136))
        marker "user-pre-dirty-72"
        _ (await (dirtify-active-buffer+ file-path marker))
        disk-before (fs/readFileSync file-path "utf8")
        result (await (mcp/call-tool socket 137 "clojure_edit_files"
                                     {:edits [{:type "replace"
                                               :filePath file-path
                                               :line 4
                                               :targetLineText "(defn add-numbers"
                                               :newForm "(defn add-numbers\n  \"Adds a and b\"\n  [a b]\n  (+ a b 9))"}]}))
        ^js doc (.-document vscode/window.activeTextEditor)
        buffer (.getText doc)
        disk-after (fs/readFileSync file-path "utf8")
        edit (some-> result :files vals first :edits first)]
    (testing "active editor pre-dirty: edit buffer, do not save (#72)"
      (is (batch-success? result) "Edit should succeed")
      (is (false? (:saved edit)) "Pre-dirty edit should report :saved false")
      (is (string/includes? (str (:note edit)) "unsaved")
          "Pre-dirty result should note unsaved user changes")
      (is (string/includes? buffer marker)
          "User unsaved text should remain in the buffer")
      (is (string/includes? buffer "(+ a b 9)")
          "Tool edit should land in the buffer")
      (is (false? (string/includes? disk-after marker))
          "User unsaved text must not be written to disk")
      (is (= disk-before disk-after)
          "Disk should be unchanged when buffer was pre-dirty")
      (is (true? (.-isDirty doc))
          "Buffer should stay dirty when we skip save"))))

(defn- ^:async test-active-editor-two-edit-batch+ [socket]
  (let [file-path (await (setup-active-target-file+ socket 138))
        _ (await (activate-target-editor+ file-path))
        dirty-before (active-document-dirty?)
        result (await (mcp/call-tool socket 139 "clojure_edit_files"
                                     {:edits [{:type "replace"
                                               :filePath file-path
                                               :line 3
                                               :targetLineText "(defn add-numbers"
                                               :newForm "(defn add-numbers\n  \"Adds a and b\"\n  [a b]\n  (+ a b 1))"}
                                              {:type "append"
                                               :filePath file-path
                                               :code "(defn batch-active\n  []\n  :ok)\n"}]}))
        file-result (some-> result :files vals first)
        dirty-after (active-document-dirty?)
        buffer (.getText (.-document vscode/window.activeTextEditor))
        disk (fs/readFileSync file-path "utf8")]
    (testing "active editor two-edit batch reports nothing unsaved and no disk mismatch (#72)"
      (is (false? dirty-before) "Batch should start from a clean buffer")
      (is (batch-success? result) "Both edits should succeed")
      (is (empty? (:edits file-result))
          "Edits that landed where aimed and were saved aren't listed")
      (is (not (contains? file-result :disk-matches-buffer?))
          "A disk that matches the buffer isn't mentioned")
      (is (false? dirty-after) "Active buffer should not stay dirty after batch")
      (is (string/includes? buffer "(+ a b 1)"))
      (is (string/includes? buffer "(defn batch-active"))
      (is (string/includes? disk "(+ a b 1)"))
      (is (string/includes? disk "(defn batch-active")))))

(defn- ^:async test-two-replaces-in-one-file+ [socket]
  (let [file-path (path/join (.-fsPath mcp/workspace-uri) "structural_edit_two_replaces.clj")]
    (try
      (let [_ (fs/writeFileSync file-path "(ns two-replaces)\n\n(defn add-numbers\n  [a b]\n  (+ a b))\n\n(defn subtract-numbers\n  [a b]\n  (- a b))\n")
            result (await (mcp/call-tool socket 140 "clojure_edit_files"
                                         {:edits [{:type "replace"
                                                   :filePath file-path
                                                   :line 3
                                                   :targetLineText "(defn add-numbers"
                                                   :newForm "(defn add-numbers\n  [a b]\n  (+ a b 1))"}
                                                  {:type "replace"
                                                   :filePath file-path
                                                   :line 7
                                                   :targetLineText "(defn subtract-numbers"
                                                   :newForm "(defn subtract-numbers\n  [a b]\n  (- a b 1))"}]}))
            content (fs/readFileSync file-path "utf8")]
        (testing "two replaces in one file"
          (is (= "2/2 edits applied across 1 file" (:summary result))
              "Both edits land")
          (is (string/includes? content "(+ a b 1)") "The first edit is on disk")
          (is (string/includes? content "(- a b 1)") "The second edit is on disk")))
      (finally
        (when (fs/existsSync file-path)
          (fs/unlinkSync file-path))))))

(deftest-async structural-editing-tests
  (try
    (let [{:keys [socket]} (await (mcp/start-mcp-session!))
          file-path (test-file-path)]
      (await (test-create-file+ socket file-path))
      (await (test-replace-trims-whitespace+ socket file-path))
      (await (test-replace-idempotent+ socket file-path))
      (await (test-insert-proper-spacing+ socket file-path))
      (await (test-append-trims-whitespace+ socket file-path))
      (await (test-delete-form+ socket file-path))
      (await (test-delete-first-form+ socket file-path))
      (await (test-delete-last-form+ socket file-path))
      (await (test-wrong-target-text+ socket file-path))
      (await (test-fuzzy-window-miss+ socket file-path))
      (await (test-tiny-file+ socket))
      (await (test-continue-on-runtime-failure+ socket))
      (await (test-continue-on-edit-validation-failure+ socket))
      (await (test-active-editor-replace-saves+ socket))
      (await (test-active-editor-insert-saves+ socket))
      (await (test-active-editor-append-saves+ socket))
      (await (test-active-editor-pre-dirty-does-not-save+ socket))
      (await (test-active-editor-two-edit-batch+ socket))
      (await (test-two-replaces-in-one-file+ socket))
      (await (mcp/stop-mcp-session! socket)))
    (catch :default e
      (js/console.error "[structural-edit] Error:" (.-message e) e)
      (await (vscode/commands.executeCommand "calva-backseat-driver.stopMcpServer"))
      (throw e))
    (finally
      (delete-test-file!)
      (delete-tiny-file!)
      (delete-continue-files!)
      (delete-active-files!))))

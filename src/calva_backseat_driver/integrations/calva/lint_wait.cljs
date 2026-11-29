(ns calva-backseat-driver.integrations.calva.lint-wait
  "Waits for an edited file's lint as the wait rule in `lint` says: watches the file's
   diagnostics and text changes, asks for its symbols, and keeps the timer."
  (:require
   ["vscode" :as vscode]
   [calva-backseat-driver.integrations.calva.lint :as lint]
   [clojure.string :as string]))

(def ^:private paths-ignore-case?
  "True where file paths ignore letter case, as VS Code takes them on macOS and Windows."
  (contains? #{"darwin" "win32"} js/process.platform))

(defn- same-uri? [^js a ^js b]
  (let [uri-key #(cond-> (.toString ^js %) paths-ignore-case? string/lower-case)]
    (= (uri-key a) (uri-key b))))

(defn- lint-objects
  "Returns the file's clj-kondo and clojure-lsp diagnostics, as VS Code's objects."
  [uri]
  (filterv #(#{"clj-kondo" "clojure-lsp"} (.-source ^js %))
           (vscode/languages.getDiagnostics uri)))

(defn- replaced?
  "True when `after` holds other diagnostic objects than `before`. VS Code keeps a
   collection's objects until the collection is set again, so this tells a publish from
   events that other collections fire."
  [before after]
  (not (and (= (count before) (count after))
            (every? true? (map identical? before after)))))

(defn- mark-replaced
  "Notes `now` for each mark none of whose objects are among `objects` any more."
  [marks objects now]
  (let [current (set objects)]
    (update-vals marks
                 (fn [{:mark/keys [objects replaced-at] :as mark}]
                   (if (or replaced-at (empty? objects) (some current objects))
                     mark
                     (assoc mark :mark/replaced-at now))))))

(defn- record-change
  "Notes a change of the file's text, and takes the armed marks with the diagnostics the
   file has at this first change after they were armed."
  [state now]
  (-> state
      (update :watch/changes conj now)
      (update :watch/marks update-vals
              (fn [{:mark/keys [armed? at] :as mark}]
                (if (and armed? (not at))
                  (assoc mark :mark/objects (:watch/objects state) :mark/at now)
                  mark)))))

(defn- record-publish [state objects now]
  (-> state
      (assoc :watch/objects objects)
      (update :watch/publishes conj now)
      (update :watch/marks mark-replaced objects now)))

(defn open?
  "True when VS Code has the document for the file at `file-path` open."
  [file-path]
  (let [uri (vscode/Uri.file file-path)]
    (boolean (some #(same-uri? uri (.-uri ^js %)) vscode/workspace.textDocuments))))

(defn watch!
  "Starts watching the file at `file-path`: when clojure-lsp publishes its lint, when its
   text changes, and when the diagnostics it had at a mark have all been replaced. The
   mark `:opening` is the diagnostics it has now. Returns the watch, for `stop!`."
  [file-path]
  (let [uri (vscode/Uri.file file-path)
        objects (lint-objects uri)
        !state (atom {:watch/started-at (js/Date.now)
                      :watch/objects objects
                      :watch/publishes []
                      :watch/changes []
                      :watch/marks {:opening {:mark/objects objects}}})
        !on-publish (atom nil)]
    {:watch/uri uri
     :watch/!state !state
     :watch/!on-publish !on-publish
     :watch/disposables
     [(vscode/languages.onDidChangeDiagnostics
       (fn [^js e]
         (when (some #(same-uri? uri %) (.-uris e))
           (let [objs (lint-objects uri)]
             (when (replaced? (:watch/objects @!state) objs)
               (swap! !state record-publish objs (js/Date.now))
               (when-let [f @!on-publish] (f)))))))
      (vscode/workspace.onDidChangeTextDocument
       (fn [^js e]
         (when (and (same-uri? uri (.. e -document -uri))
                    (pos? (.. e -contentChanges -length)))
           (swap! !state record-change (js/Date.now)))))]}))

(defn stop!
  "Stops the watch."
  [{:watch/keys [disposables !on-publish]}]
  (reset! !on-publish nil)
  (doseq [^js d disposables]
    (.dispose d)))

(defn arm-mark!
  "Arms the mark `mark-name`, to be taken with the diagnostics the file has at the next
   change of its text."
  [{:watch/keys [!state]} mark-name]
  (swap! !state assoc-in [:watch/marks mark-name] {:mark/armed? true}))

(defn changes-since
  "Returns when the file's text changed since `mark-name` was marked, as times in ms, or
   none when it wasn't."
  [{:watch/keys [!state]} mark-name]
  (let [{:watch/keys [changes marks]} @!state]
    (if-let [at (get-in marks [mark-name :mark/at])]
      (filterv #(>= % at) changes)
      [])))

(defn- symbol-count+
  "Resolves to how many symbols VS Code's symbol providers give for the file. No
   provider, and a provider that fails, give none."
  [uri]
  (-> (vscode/commands.executeCommand "vscode.executeDocumentSymbolProvider" uri)
      (.then count (constantly 0))))

(defn- wait+
  "Resolves to how the wait ended, `:lint-wait/next` being `:lint-in`, `:lint-late` or
   `:no-clojure-lsp`, and the answers to its requests for symbols, waiting as `step-fn`,
   a wait rule in `lint`, says. The rule gets `seen`, the publishes, the answers, and
   when the diagnostics at `mark-name` had all been replaced."
  [{:watch/keys [uri !state !on-publish]} step-fn mark-name seen]
  (js/Promise.
   (fn [resolve]
     (let [!answers (atom [])
           !timer (atom nil)
           !done? (atom false)
           step! (fn step! []
                   (when-not @!done?
                     (js/clearTimeout @!timer)
                     (let [now (js/Date.now)
                           {:watch/keys [publishes marks]} @!state
                           {:lint-wait/keys [next wake-at]}
                           (step-fn (assoc seen
                                           :lint-wait/now now
                                           :lint-wait/publishes publishes
                                           :lint-wait/all-replaced-at (get-in marks [mark-name :mark/replaced-at])
                                           :lint-wait/answers @!answers))]
                       (case next
                         :ask-symbols (let [i (count @!answers)]
                                        (swap! !answers conj {:asked-at now})
                                        (.then (symbol-count+ uri)
                                               (fn [n]
                                                 (swap! !answers update i assoc :at (js/Date.now) :symbol-count n)
                                                 (step!)))
                                        (step!))
                         :wait (reset! !timer (js/setTimeout step! (- wake-at now)))
                         (do (reset! !done? true)
                             (reset! !on-publish nil)
                             (resolve {:lint-wait/next next
                                       :lint-wait/answers @!answers}))))))]
       (reset! !on-publish step!)
       (step!)))))

(defn ^:async opened-lint+
  "Waits for the lint of the text the edit flow opened, and resolves to how the wait
   ended, `:opening/outcome`, how long it took, `:opening/ms`, and how long clojure-lsp
   took to answer for the opened text, `:opening/answer-ms`."
  [{:watch/keys [!state] :as watch}]
  (let [started (js/Date.now)
        {:watch/keys [started-at marks]} @!state
        {:lint-wait/keys [next answers]}
        (await (wait+ watch lint/opening-step :opening
                      {:lint-wait/deadline (+ started lint/wait-ms)
                       :lint-wait/opened-at started-at
                       :lint-wait/lint-empty? (empty? (get-in marks [:opening :mark/objects]))}))
        {:keys [asked-at at]} (first answers)]
    {:opening/outcome next
     :opening/ms (- (js/Date.now) started)
     :opening/answer-ms (when at (- at asked-at))}))

(defn ^:async edited-lint+
  "Waits for the lint of the edited text, from `seen`, as `lint/edit-step` takes it, and
   resolves to how the wait ended."
  [watch seen]
  (:lint-wait/next (await (wait+ watch lint/edit-step :first-change seen))))

(defn ^:async document-facts+
  "Resolves to the open document's VS Code version and line count, for the file at
   `file-path`."
  [file-path]
  (let [^js document (await (vscode/workspace.openTextDocument (vscode/Uri.file file-path)))]
    {:document/version (.-version document)
     :document/line-count (.-lineCount document)}))

(defn marked-empty?
  "True when the file had no clj-kondo or clojure-lsp diagnostics at `mark-name`."
  [{:watch/keys [!state]} mark-name]
  (empty? (get-in @!state [:watch/marks mark-name :mark/objects])))

(defn ^:async created-lint+
  "Opens the file a `create` wrote and waits for its lint, as `opened-lint+` does."
  [watch file-path]
  (let [_ (await (vscode/workspace.openTextDocument (vscode/Uri.file file-path)))]
    (await (opened-lint+ watch))))

(ns calva-backseat-driver.integrations.calva.lint
  "What an edit did to a file's lint, as pure functions from the file's diagnostics, as
   data, to the problems a `clojure_edit_files` result reports. A diagnostic is a map with
   `:source`, `:code`, `:severity`, `:message` and a `:range` with positions from 0.")

(defn- lint-key [{:keys [code severity message]}]
  [code severity message])

(defn- position [{{{:keys [line character]} :start} :range}]
  [line character])

(defn- surplus
  "Returns the diagnostics in `from` that `against` lacks, counted by code, severity and
   message. Of a key's surplus, the diagnostics at positions `against` doesn't have for
   that key are taken first."
  [from against]
  (let [against-by-key (group-by lint-key against)]
    (->> (group-by lint-key from)
         (mapcat (fn [[k diagnostics]]
                   (let [others (get against-by-key k [])
                         taken (set (map position others))]
                     (->> (sort-by position diagnostics)
                          (sort-by #(contains? taken (position %)))
                          (take (- (count diagnostics) (count others)))))))
         (sort-by position))))

(defn- problem
  "Returns the `diagnostic` as a problem, with its line and column from 1."
  [{:keys [severity code message] {{:keys [line character]} :start} :range}]
  {:line (inc line)
   :column (inc character)
   :severity severity
   :code code
   :message message})

(defn problems
  "Returns the clj-kondo diagnostics in `diagnostics`, one of each. Every clojure-lsp
   server that lints the file gives its own copy."
  [diagnostics]
  (->> diagnostics
       (filter #(= "clj-kondo" (:source %)))
       distinct))

(defn changes
  "Returns the problems the edits brought, at their lines in `after`, and the problems
   they resolved, at their lines in `before`, from a file's diagnostics before and after
   the edits."
  [before after]
  (let [before (problems before)
        after (problems after)]
    {:new-problems (mapv problem (surplus after before))
     :resolved-problems (mapv problem (surplus before after))}))

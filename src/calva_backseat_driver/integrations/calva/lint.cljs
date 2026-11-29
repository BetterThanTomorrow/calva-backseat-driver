(ns calva-backseat-driver.integrations.calva.lint
  "What an edit did to a file's lint, as pure functions from the file's diagnostics, as
   data, to the problems a `clojure_edit_files` result reports. A diagnostic is a map with
   `:source`, `:code`, `:severity`, `:message` and a `:range` with positions from 0. A line
   shift is `[from to delta]`: an edit's range in the text before the edits, as positions
   `[line character]` from 0, and how many lines the edit added there.")

(defn- lint-key [{:keys [code severity message]}]
  [code severity message])

(defn- start [{{{:keys [line character]} :start} :range}]
  [line character])

(defn- shifted-line
  "Returns the line, from 0, that the position `p` before the edits is on after them, or
   nil when an edit replaced the text at `p`. The edits in a file are applied from the
   bottom up, so every shift's range is in the text before the edits."
  [line-shifts [line :as p]]
  (reduce (fn [l [from to delta]]
            (cond
              (and (neg? (compare p to)) (not (neg? (compare p from)))) (reduced nil)
              (not (neg? (compare p to))) (+ l delta)
              :else l))
          line
          line-shifts))

(defn- surplus
  "Returns the diagnostics in `from` that `against` lacks, counted by code, severity and
   message. Of a key's surplus, the diagnostics on lines no diagnostic in `against` with
   that key is on are taken first, with the lines given by `from-line` and `against-line`."
  [from from-line against against-line]
  (let [against-by-key (group-by lint-key against)]
    (->> (group-by lint-key from)
         (mapcat (fn [[k diagnostics]]
                   (let [others (get against-by-key k [])
                         taken (set (keep against-line others))]
                     (->> (sort-by start diagnostics)
                          (sort-by #(contains? taken (from-line %)))
                          (take (- (count diagnostics) (count others)))))))
         (sort-by start))))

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
   the edits and the edits' `line-shifts`."
  [before after line-shifts]
  (let [before (problems before)
        after (problems after)
        after-line (comp first start)
        before-line #(shifted-line line-shifts (start %))]
    {:new-problems (mapv problem (surplus after after-line before before-line))
     :resolved-problems (mapv problem (surplus before before-line after after-line))}))

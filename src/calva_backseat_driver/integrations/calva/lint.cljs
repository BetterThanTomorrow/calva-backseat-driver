(ns calva-backseat-driver.integrations.calva.lint
  "What an edit did to a file's lint, as pure functions from the file's diagnostics, as
   data, to the problems a `clojure_edit_files` result reports. A diagnostic is a map with
   `:source`, `:code`, `:severity`, `:message` and a `:range` with positions from 0. A line
   shift is `[from to delta]`: an edit's range in the text as the edit found it, as
   positions `[line character]` from 0, and how many lines the edit added there.")

(defn- lint-key [{:keys [code severity message]}]
  [code severity message])

(defn- start [{{{:keys [line character]} :start} :range}]
  [line character])

(defn- shifted-line
  "Returns the line, from 0, that the position `p` before the edits is on after them, or
   nil when an edit replaced the text at `p`. `line-shifts` are in the order the edits
   were applied."
  [line-shifts p]
  (some-> (reduce (fn [[line character :as position] [from to delta]]
                    (cond
                      (and (neg? (compare position to)) (not (neg? (compare position from)))) (reduced nil)
                      (not (neg? (compare position to))) [(+ line delta) character]
                      :else position))
                  p
                  line-shifts)
          first))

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

;; The wait rule

(def wait-ms
  "How long a file's lint is waited for, counting only the waiting."
  2000)

(def ^:private answer-grace-ms
  "How long after clojure-lsp's symbols answer its publish can land."
  300)

(def ^:private settle-ms
  "How long without a publish before the publishes count as in."
  50)

(defn- first-after [ts t]
  (first (filter #(> % t) ts)))

(defn- settled-at
  "Returns the last of the `publishes` from `t1` on with less than `settle-ms` to the
   one before it, up to `limit`."
  [publishes t1 limit]
  (reduce (fn [last-t t]
            (if (and (< (- t last-t) settle-ms) (<= t limit))
              t
              (reduced last-t)))
          t1
          (filter #(> % t1) publishes)))

(defn- in-after
  "Returns when the lint is in after the publish at `t1`."
  [publishes t1]
  (+ (settled-at publishes t1 ##Inf) settle-ms))

(defn- clean-wait-ms
  "How long a first edit after opening, in a file without lint, waits for a publish that
   can't be seen when the file stays without lint. `opening-answer-ms` is how long
   clojure-lsp took to answer for the opened text, which follows its pace on the file."
  [line-count opening-answer-ms]
  (max 500
       (+ 300 (* 0.3 line-count))
       (* 3 (or opening-answer-ms 0))))

(defn- no-clojure-lsp?
  "True when a symbols answer had no symbols, for a file without lint, and no publish
   was seen."
  [{:lint-wait/keys [answers lint-empty? publishes]}]
  (and lint-empty?
       (empty? publishes)
       (some #(= 0 (:symbol-count %)) answers)))

(defn- decide
  "Returns what to do next, from the `step` the rule took and the time."
  [{:lint-wait/keys [now deadline] :as seen} step]
  (let [wake-at (:lint-wait/wake-at step)]
    (cond
      (no-clojure-lsp? seen) {:lint-wait/next :no-clojure-lsp}
      (and wake-at (<= wake-at now)) {:lint-wait/next :lint-in}
      (<= deadline now) {:lint-wait/next :lint-late}
      (= :ask-symbols (:lint-wait/next step)) step
      :else {:lint-wait/next :wait
             :lint-wait/wake-at (min deadline (or wake-at deadline))})))

(defn- answered-wake-at
  "Returns when the lint is in after the symbols answer at `at`, from the publishes
   alone, or nil while that isn't known. Without a publish within `answer-grace-ms`, it
   is in at the end of it when a publish came between the first change and the answer,
   or the file had no lint, since the edited text's publish then came before the answer.
   Otherwise it is in after the next publish."
  [{:lint-wait/keys [publishes first-change-at lint-empty?]} at]
  (let [p (first-after publishes at)
        limit (+ at answer-grace-ms)
        published-before? (some #(and (> % first-change-at) (<= % at)) publishes)]
    (cond
      (and p (<= p limit)) (min (+ (settled-at publishes p limit) settle-ms) limit)
      (or published-before? lint-empty?) limit
      p (in-after publishes p))))

(defn- answered-step
  "Waits for the lint after the symbols answer at `at`. In a file that had lint, every
   clojure-lsp server that had lint for it has to have published since the first change
   too, so the lint is in no earlier than when all of it was replaced."
  [{:lint-wait/keys [lint-empty? all-replaced-at] :as seen} at]
  (let [wake-at (answered-wake-at seen at)]
    (cond
      (not wake-at) {}
      lint-empty? {:lint-wait/wake-at wake-at}
      all-replaced-at {:lint-wait/wake-at (max wake-at (+ all-replaced-at settle-ms))}
      :else {})))

(defn- symbols-step
  "Asks for the symbols at `from` or later, and waits for the lint after the answer."
  [{:lint-wait/keys [now answers] :as seen} from]
  (let [answer (first (filter #(>= (:asked-at %) from) answers))]
    (cond
      (and (not answer) (< now from)) {:lint-wait/wake-at from}
      (not answer) {:lint-wait/next :ask-symbols}
      (:at answer) (answered-step seen (:at answer))
      :else {})))

(defn- first-edit-step
  "Waits for every object the file had at the first change to be replaced, or for the
   first publish when it had none, then settles. A file without lint stays without lint
   unseen, so its wait also ends at the clean wait, counted from clojure-lsp's answer
   when that came after the first change. More changes go on to the symbols."
  [{:lint-wait/keys [change-count lint-empty? line-count opening-answer-ms first-change-at
                     publishes all-replaced-at answers] :as seen}]
  (let [p1 (if lint-empty? (first-after publishes first-change-at) all-replaced-at)
        answered-at (:at (first answers))
        in-at (cond
                p1 (in-after publishes p1)
                (and lint-empty? answered-at) (+ (max first-change-at answered-at)
                                                 (clean-wait-ms line-count opening-answer-ms)))]
    (cond
      (not in-at) {}
      (= 1 change-count) {:lint-wait/wake-at in-at}
      :else (symbols-step seen in-at))))

(defn edit-step
  "Returns what the wait for an edited file's lint does next, from what it has seen, as
   `:lint-wait/*` keys: `:lint-wait/next` is `:ask-symbols`, `:wait` with a
   `:lint-wait/wake-at`, `:lint-in`, `:lint-late` or `:no-clojure-lsp`."
  [{:lint-wait/keys [answers first-edit-after-opening? last-save-at] :as seen}]
  (decide seen
          (cond
            (empty? answers) {:lint-wait/next :ask-symbols}
            first-edit-after-opening? (first-edit-step seen)
            :else (symbols-step seen last-save-at))))

(defn opening-step
  "Returns what the wait for the lint of a file the edit flow opened does next, as
   `edit-step` does. It is in when every object the file had was replaced, or at the
   first publish when it had none, or `answer-grace-ms` after the symbols answer."
  [{:lint-wait/keys [answers publishes opened-at all-replaced-at lint-empty?] :as seen}]
  (let [{:keys [at]} (first answers)
        p1 (if lint-empty? (first-after publishes opened-at) all-replaced-at)]
    (decide seen
            (cond
              (empty? answers) {:lint-wait/next :ask-symbols}
              p1 {:lint-wait/wake-at (in-after publishes p1)}
              at {:lint-wait/wake-at (+ at answer-grace-ms)}
              :else {}))))

(def ^:private notes
  {:lint-late "The lint isn't in yet: clojure-lsp hadn't linted the edited text within 2 seconds. Look for the file's problems again later."
   :no-clojure-lsp "No clojure-lsp answered for this file, so there is no lint to report."})

(defn file-lint
  "Returns the file's part of the result about its lint: the problems the edits brought
   and resolved when the wait's `outcome` is `:lint-in`, or a note on why there are none."
  [outcome before after line-shifts]
  (if (= :lint-in outcome)
    (changes before after line-shifts)
    {:lint-note (notes outcome)}))

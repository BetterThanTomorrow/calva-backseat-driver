(ns calva-backseat-driver.integrations.calva.lint-test
  (:require [calva-backseat-driver.integrations.calva.lint :as lint]
            [cljs.test :refer [deftest is]]))

(defn- diagnostic
  ([line character code message]
   (diagnostic "clj-kondo" line character code message))
  ([source line character code message]
   {:source source
    :code code
    :severity :warning
    :message message
    :range {:start {:line line :character character}
            :end {:line line :character (+ character 3)}}}))

(deftest problems-of-diagnostics
  (is (= [(diagnostic 1 2 "unused-binding" "unused binding x")]
         (lint/problems [(diagnostic 1 2 "unused-binding" "unused binding x")
                         (diagnostic 1 2 "unused-binding" "unused binding x")
                         (diagnostic 1 2 "unused-binding" "unused binding x")]))
      "Each server's copy of a problem counts once")
  (is (= []
         (lint/problems [(diagnostic "clojure-lsp" 9 6 "clojure-lsp/unused-public-var" "Unused public var 'a/run'")]))
      "clojure-lsp's own diagnostics are left out"))

(deftest changes-when-nothing-changed
  (is (= {:new-problems [] :resolved-problems []}
         (lint/changes [(diagnostic 1 2 "unused-binding" "unused binding x")]
                       [(diagnostic 1 2 "unused-binding" "unused binding x")] []))
      "The same lint gives no changes")
  (is (= {:new-problems [] :resolved-problems []}
         (lint/changes [(diagnostic 1 2 "unused-binding" "unused binding x")]
                       [(diagnostic 5 2 "unused-binding" "unused binding x")] []))
      "A problem that moved with the lines above it is neither new nor resolved"))

(deftest changes-new-and-resolved
  (is (= {:new-problems [{:line 4 :column 5 :severity :warning :code "unused-binding" :message "unused binding w"}
                         {:line 31 :column 3 :severity :warning :code "invalid-arity" :message "greet is called with 1 arg but expects 2"}]
          :resolved-problems []}
         (lint/changes [(diagnostic 1 2 "unused-binding" "unused binding x")
                        (diagnostic 1 2 "unused-binding" "unused binding x")]
                       [(diagnostic 30 2 "invalid-arity" "greet is called with 1 arg but expects 2")
                        (diagnostic 1 2 "unused-binding" "unused binding x")
                        (diagnostic 3 4 "unused-binding" "unused binding w")
                        (diagnostic 3 4 "unused-binding" "unused binding w")
                        (diagnostic 1 2 "unused-binding" "unused binding x")] []))
      "New problems come once each, in line order, with lines and columns from 1")
  (is (= {:new-problems []
          :resolved-problems [{:line 5 :column 1 :severity :warning :code "invalid-arity" :message "greet is called with 1 arg but expects 2"}]}
         (lint/changes [(diagnostic 1 2 "unused-binding" "unused binding x")
                        (diagnostic 4 0 "invalid-arity" "greet is called with 1 arg but expects 2")]
                       [(diagnostic 1 2 "unused-binding" "unused binding x")] []))
      "A resolved problem has the line it was on before the edits"))

(deftest changes-with-one-message-twice
  (is (= [{:line 8 :column 3 :severity :warning :code "unused-binding" :message "unused binding y"}]
         (:new-problems (lint/changes [(diagnostic 1 2 "unused-binding" "unused binding y")]
                                      [(diagnostic 1 2 "unused-binding" "unused binding y")
                                       (diagnostic 7 2 "unused-binding" "unused binding y")] [])))
      "Of two problems with one message, the one at a new position is the new one")
  (is (= {:new-problems [] :resolved-problems []}
         (lint/changes [(diagnostic "clojure-lsp" 9 6 "clojure-lsp/unused-public-var" "Unused public var 'a/run'")]
                       [] []))
      "clojure-lsp's own diagnostics are neither new nor resolved"))

(deftest changes-after-lines-moved
  (is (= [{:line 81 :column 3 :severity :warning :code "invalid-arity" :message "greet is called with 1 arg but expects 2"}]
         (:new-problems (lint/changes [(diagnostic 50 2 "invalid-arity" "greet is called with 1 arg but expects 2")]
                                      [(diagnostic 53 2 "invalid-arity" "greet is called with 1 arg but expects 2")
                                       (diagnostic 80 2 "invalid-arity" "greet is called with 1 arg but expects 2")]
                                      [[[10 0] [10 0] 3]])))
      "Of two problems with one message, the one an edit above moved isn't the new one")
  (is (= [{:line 61 :column 3 :severity :warning :code "unused-binding" :message "unused binding x"}]
         (:resolved-problems (lint/changes [(diagnostic 50 2 "unused-binding" "unused binding x")
                                            (diagnostic 60 2 "unused-binding" "unused binding x")]
                                           [(diagnostic 47 2 "unused-binding" "unused binding x")]
                                           [[[20 0] [24 1] -3]])))
      "A problem that moved up with removed lines isn't the resolved one")
  (is (= {:new-problems [] :resolved-problems []}
         (lint/changes [(diagnostic 12 4 "unused-binding" "unused binding w")]
                       [(diagnostic 12 4 "unused-binding" "unused binding w")]
                       [[[10 0] [14 3] 1]]))
      "A problem inside a replaced form that is there after it too is neither new nor resolved")
  (is (= [{:line 13 :column 5 :severity :warning :code "unused-binding" :message "unused binding t"}]
         (:new-problems (lint/changes [(diagnostic 10 4 "unused-binding" "unused binding t")
                                       (diagnostic 12 6 "unused-binding" "unused binding t")]
                                      [(diagnostic 12 4 "unused-binding" "unused binding t")
                                       (diagnostic 13 4 "unused-binding" "unused binding t")
                                       (diagnostic 14 6 "unused-binding" "unused binding t")]
                                      [[[9 0] [9 0] 2] [[11 0] [13 5] 0]])))
      "An insert and a replace on one line: the replace's range is in the text after the insert"))

(defn- seen-by
  "Returns `seen` as the wait's shell has it at `now`: the publishes, the time every
   object was replaced, and the answers that have come by then."
  [seen asks now]
  (let [{:lint-wait/keys [publishes all-replaced-at]} seen]
    (assoc seen
           :lint-wait/now now
           :lint-wait/publishes (filterv #(<= % now) publishes)
           :lint-wait/all-replaced-at (when (and all-replaced-at (<= all-replaced-at now)) all-replaced-at)
           :lint-wait/answers (mapv (fn [{:keys [at] :as ask}]
                                      (if (and at (<= at now)) ask (select-keys ask [:asked-at])))
                                    asks))))

(defn- run-wait
  "Steps `step-fn` through time from `start`, the way the wait's shell does, answering
   each request for symbols with `(answer asked-at)`, an answer that comes at its `:at`.
   Returns `[next time]` for the step that ends the wait."
  [step-fn seen start answer]
  (loop [now start
         asks []
         n 0]
    (let [{:lint-wait/keys [next wake-at]} (step-fn (seen-by seen asks now))
          events (concat (:lint-wait/publishes seen) (keep :at asks) (keep :lint-wait/all-replaced-at [seen]))]
      (cond
        (> n 100) [:runaway now]
        (= :ask-symbols next) (recur now (conj asks (assoc (answer now) :asked-at now)) (inc n))
        (= :wait next) (recur (apply min wake-at (filter #(> % now) events)) asks (inc n))
        :else [next now]))))

(def ^:private edit-seen
  {:lint-wait/deadline 2000 :lint-wait/change-count 1 :lint-wait/lint-empty? false
   :lint-wait/line-count 13 :lint-wait/first-change-at 0 :lint-wait/last-save-at 30
   :lint-wait/first-edit-after-opening? false :lint-wait/publishes []})

(defn- answered-at [t symbol-count]
  (fn [_asked-at] {:at t :symbol-count symbol-count}))

(defn- answered-after [ms symbol-count]
  (fn [asked-at] {:at (+ asked-at ms) :symbol-count symbol-count}))

(deftest edit-wait-first-edit-after-opening
  (is (= [:lint-in 234]
         (run-wait lint/edit-step (assoc edit-seen :lint-wait/first-edit-after-opening? true
                                         :lint-wait/publishes [184 1520] :lint-wait/all-replaced-at 184)
                   30 (answered-after 1 3)))
      "A small file: in 50 ms after the publish that replaced the lint")
  (is (= [:lint-in 768]
         (run-wait lint/edit-step (assoc edit-seen :lint-wait/first-edit-after-opening? true :lint-wait/line-count 4902
                                         :lint-wait/publishes [718 2120] :lint-wait/all-replaced-at 718)
                   30 (answered-after 24 384)))
      "A 4902-line file: the answer comes at once, and the publish 700 ms later")
  (is (= [:lint-in 280]
         (run-wait lint/edit-step (assoc edit-seen :lint-wait/first-edit-after-opening? true
                                         :lint-wait/publishes [180 230] :lint-wait/all-replaced-at 230)
                   30 (answered-after 1 3)))
      "Two servers: in when the second one has replaced its lint too")
  (is (= [:lint-in 310]
         (run-wait lint/edit-step (assoc edit-seen :lint-wait/first-edit-after-opening? true :lint-wait/change-count 2
                                         :lint-wait/publishes [180 260] :lint-wait/all-replaced-at 180)
                   30 (answered-after 9 3)))
      "Two changes: after the first publish, the symbols are asked for again, and the publish after the answer counts"))

(deftest edit-wait-first-edit-in-a-file-without-lint
  (is (= [:lint-in 531]
         (run-wait lint/edit-step (assoc edit-seen :lint-wait/first-edit-after-opening? true :lint-wait/lint-empty? true)
                   30 (answered-after 1 3)))
      "No publish can be seen, so the wait ends at the clean wait, counted from the answer")
  (is (= [:lint-late 2000]
         (run-wait lint/edit-step (assoc edit-seen :lint-wait/first-edit-after-opening? true :lint-wait/lint-empty? true)
                   30 (fn [_] {:at nil :symbol-count nil})))
      "Without an answer from clojure-lsp, the clean wait doesn't end the wait")
  (is (= [:lint-in 1050]
         (run-wait lint/edit-step (assoc edit-seen :lint-wait/first-edit-after-opening? true :lint-wait/lint-empty? true
                                         :lint-wait/publishes [1000])
                   30 (answered-at 900 3)))
      "A late answer from a busy clojure-lsp starts the clean wait, so a publish after it is seen")
  (is (= [:lint-in 1261]
         (run-wait lint/edit-step (assoc edit-seen :lint-wait/first-edit-after-opening? true :lint-wait/lint-empty? true
                                         :lint-wait/opening-answer-ms 410)
                   30 (answered-after 1 3)))
      "The clean wait follows how long clojure-lsp took to answer for the opened text")
  (is (= [:lint-in 1801.6]
         (run-wait lint/edit-step (assoc edit-seen :lint-wait/first-edit-after-opening? true :lint-wait/lint-empty? true
                                         :lint-wait/line-count 4902)
                   30 (answered-after 1 384)))
      "The clean wait grows with the file")
  (is (= [:lint-in 240]
         (run-wait lint/edit-step (assoc edit-seen :lint-wait/first-edit-after-opening? true :lint-wait/lint-empty? true
                                         :lint-wait/publishes [190])
                   30 (answered-after 1 3)))
      "A publish that brings problems is seen"))

(deftest edit-wait-later-edits
  (is (= [:lint-in 209]
         (run-wait lint/edit-step (assoc edit-seen :lint-wait/publishes [159 1450] :lint-wait/all-replaced-at 159) 30 (answered-at 101 3)))
      "The publish 58 ms after the answer")
  (is (= [:lint-in 1242]
         (run-wait lint/edit-step (assoc edit-seen :lint-wait/line-count 4902 :lint-wait/last-save-at 60
                                         :lint-wait/publishes [889 2072] :lint-wait/all-replaced-at 889)
                   60 (answered-at 942 384)))
      "The publish came before the answer, so the lint is in 300 ms after it")
  (is (= [:lint-in 750]
         (run-wait lint/edit-step (assoc edit-seen :lint-wait/publishes [700] :lint-wait/all-replaced-at 700) 30 (answered-after 5 384)))
      "An answer at once with no publish before it, as after a clojure-lsp restart, waits for the publish")
  (is (= [:lint-in 209]
         (run-wait lint/edit-step (assoc edit-seen :lint-wait/publishes [159] :lint-wait/all-replaced-at 159) 30 (answered-at 101 0)))
      "No symbols in a file with lint, such as one without an ns form, still waits for the lint")
  (is (= [:lint-in 240]
         (run-wait lint/edit-step (assoc edit-seen :lint-wait/publishes [130 190] :lint-wait/all-replaced-at 190)
                   30 (answered-at 100 3)))
      "Two servers: in after the second one has replaced its lint, not after the first one's settles")
  (is (= [:lint-in 331]
         (run-wait lint/edit-step (assoc edit-seen :lint-wait/lint-empty? true :lint-wait/publishes [25])
                   30 (answered-at 31 0)))
      "No symbols for a file without lint, but a publish was seen: clojure-lsp answered"))

(deftest edit-wait-without-the-lint
  (is (= [:no-clojure-lsp 31]
         (run-wait lint/edit-step (assoc edit-seen :lint-wait/lint-empty? true) 30 (answered-after 1 0)))
      "No symbols and no lint: no clojure-lsp answered")
  (is (= [:lint-late 2000]
         (run-wait lint/edit-step (assoc edit-seen :lint-wait/line-count 12131 :lint-wait/publishes [7008 16296])
                   30 (answered-at 6979 900)))
      "A 12131-line file runs out of time"))

(deftest opening-wait
  (let [seen {:lint-wait/deadline 2000 :lint-wait/opened-at 0 :lint-wait/lint-empty? false :lint-wait/publishes []}]
    (is (= [:lint-in 533]
           (run-wait lint/opening-step (assoc seen :lint-wait/publishes [483] :lint-wait/all-replaced-at 483)
                     0 (answered-at 421 384)))
        "In 50 ms after the opened text's publish replaced the lint")
    (is (= [:lint-in 315]
           (run-wait lint/opening-step (assoc seen :lint-wait/lint-empty? true) 0 (answered-at 15 2)))
        "A file without lint: in 300 ms after the answer")
    (is (= [:no-clojure-lsp 1]
           (run-wait lint/opening-step (assoc seen :lint-wait/lint-empty? true) 0 (answered-at 1 0)))
        "No symbols and no lint: no clojure-lsp answered")))

(deftest file-lint-of-an-outcome
  (is (= {:new-problems [] :resolved-problems []}
         (lint/file-lint :lint-in [] [] []))
      "The lint is in")
  (is (contains? (lint/file-lint :lint-late [] [] []) :lint-note)
      "The lint isn't in")
  (is (contains? (lint/file-lint :no-clojure-lsp [] [] []) :lint-note)
      "No clojure-lsp answered"))

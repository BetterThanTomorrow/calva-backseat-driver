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
      "A problem inside a replaced form that is there after it too is neither new nor resolved"))

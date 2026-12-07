;; Dining philosophers with Clojure STM.

(ns dinphilC5
  (:import [java.util.concurrent Callable CyclicBarrier Executors]))

(def defaults
  {:mode "safe"
   :philosophers 5
   :think-ms 2
   :eat-ms 5
   :meals 100})

(def usage
  (str "Usage: clojure dinphilC5.clj "
       "[--mode safe|livelock] [--philosophers N] "
       "[--think-ms MS] [--eat-ms MS] [--meals N]\n"
       "In livelock mode, --meals is the number of synchronized attempts."))

(defn parse-args [args]
  (loop [args (seq args)
         options defaults]
    (if (nil? args)
      options
      (let [[key value & more] args
            option (case key
                     "--mode" :mode
                     "--philosophers" :philosophers
                     "--think-ms" :think-ms
                     "--eat-ms" :eat-ms
                     "--meals" :meals
                     nil)]
        (when (nil? option)
          (throw (ex-info (str "Unknown option: " key) {})))
        (when (nil? value)
          (throw (ex-info (str "Missing value for " key) {})))
        (recur more
               (assoc options option
                      (if (= option :mode)
                        value
                        (Long/parseLong value))))))))

(defn validate-options! [{:keys [mode philosophers think-ms eat-ms meals]}]
  (when-not (contains? #{"safe" "livelock"} mode)
    (throw (ex-info "--mode must be safe or livelock" {})))
  (when (< philosophers 2)
    (throw (ex-info "--philosophers must be at least 2" {})))
  (when (or (neg? think-ms) (neg? eat-ms))
    (throw (ex-info "Thinking and dining periods cannot be negative" {})))
  (when-not (pos? meals)
    (throw (ex-info "--meals must be positive" {}))))

(defn sleep-ms [milliseconds]
  (when (pos? milliseconds)
    (Thread/sleep (long milliseconds))))

(defn counted-dosync 
  "This atom is diagnostic only: it is changed once per
  evaluation of the dosync body, including evaluations repeated by STM."
  [transaction-calls transaction-evaluations body]

  (swap! transaction-calls inc)
  (dosync
   (swap! transaction-evaluations inc)
   (body)))

(defn make-forks [n]
  ;; Each fork is a Ref. :uses counts successful reservations of that fork.
  (mapv (fn [_] (ref {:busy? false :uses 0})) (range n)))

(defn reserve-two! [left right transaction-calls transaction-evaluations]
  ;; Both forks are claimed in one atomic transaction, so partial ownership
  ;; cannot occur in the safe solution.
  (counted-dosync
   transaction-calls transaction-evaluations
   (fn []
     (let [left-state @left
           right-state @right]
       (if (and (not (:busy? left-state))
                (not (:busy? right-state)))
         (do
           (alter left assoc
                  :busy? true
                  :uses (inc (:uses left-state)))
           (alter right assoc
                  :busy? true
                  :uses (inc (:uses right-state)))
           true)
         false)))))

(defn release-two! [left right transaction-calls transaction-evaluations]
  (counted-dosync
   transaction-calls transaction-evaluations
   (fn []
     (alter left assoc :busy? false)
     (alter right assoc :busy? false))))

(defn reserve-one! [fork transaction-calls transaction-evaluations]
  (counted-dosync
   transaction-calls transaction-evaluations
   (fn []
     (let [state @fork]
       (if (:busy? state)
         false
         (do
           (alter fork assoc
                  :busy? true
                  :uses (inc (:uses state)))
           true))))))

(defn release-one! [fork transaction-calls transaction-evaluations]
  (counted-dosync
   transaction-calls transaction-evaluations
   (fn []
     (alter fork assoc :busy? false))))

(defn try-reservation!
  "Count one application-level transaction attempt and any failed attempt.
   Automatic STM body re-executions are counted separately by counted-dosync."
  [attempts restarts reservation]
  (swap! attempts inc)
  (if (reservation)
    true
    (do
      (swap! restarts inc)
      false)))

(defn run-workers [n worker]
  (let [pool (Executors/newFixedThreadPool (int n))]
    (try
      (let [tasks
            (mapv (fn [id]
                    (.submit pool
                             ^Callable
                             (reify Callable
                               (call [_] (worker id)))))
                  (range n))]
        (mapv #(.get %) tasks))
      (finally
        (.shutdownNow pool)))))

(defn safe-run [{:keys [philosophers think-ms eat-ms meals]}]
  (let [forks (make-forks philosophers)
        attempts (atom 0)
        restarts (atom 0)
        transaction-calls (atom 0)
        transaction-evaluations (atom 0)
        meals-completed (atom 0)
        started-at (System/nanoTime)]
    (run-workers
     philosophers
     (fn [id]
       (let [left (forks id)
             right (forks (mod (inc id) philosophers))]
         (dotimes [_ meals]
           (sleep-ms think-ms)
           (loop []
             (if (try-reservation! attempts restarts
                                   #(reserve-two! left right
                                                  transaction-calls
                                                  transaction-evaluations))
               (do
                 (sleep-ms eat-ms)
                 (release-two! left right
                               transaction-calls transaction-evaluations)
                 (swap! meals-completed inc))
               (do
                 (Thread/yield)
                 (recur))))))))
    {:elapsed-ms (/ (double (- (System/nanoTime) started-at)) 1000000.0)
     :attempts @attempts
     :restarts @restarts
     :transaction-calls @transaction-calls
     :stm-restarts (max 0 (- @transaction-evaluations @transaction-calls))
     :meals-completed @meals-completed
     :fork-uses (mapv #(-> % deref :uses) forks)}))

(defn livelock-run [{:keys [philosophers think-ms meals]}]
  (let [forks (make-forks philosophers)
        attempts (atom 0)
        restarts (atom 0)
        transaction-calls (atom 0)
        transaction-evaluations (atom 0)
        barrier (CyclicBarrier. (int philosophers))
        started-at (System/nanoTime)]
    (run-workers
     philosophers
     (fn [id]
       (let [left (forks id)
             right (forks (mod (inc id) philosophers))]
         (dotimes [_ meals]
           (sleep-ms think-ms)
           ;; The left forks are distinct, so everyone can claim one.
           (when-not (try-reservation! attempts restarts
                                       #(reserve-one! left transaction-calls
                                                      transaction-evaluations))
             (throw (ex-info "Unexpected failure to reserve left fork" {})))
           ;; Force lockstep: every left fork is held before anyone asks for
           ;; their right fork. Thus every right fork is held by a neighbor.
           (.await barrier)
           (try-reservation! attempts restarts
                             #(reserve-one! right transaction-calls
                                            transaction-evaluations))
           (.await barrier)
           (release-one! left transaction-calls transaction-evaluations)
           (.await barrier)))))
    {:elapsed-ms (/ (double (- (System/nanoTime) started-at)) 1000000.0)
     :attempts @attempts
     :restarts @restarts
     :transaction-calls @transaction-calls
     :stm-restarts (max 0 (- @transaction-evaluations @transaction-calls))
     :meals-completed 0
     :livelock-rounds meals
     :fork-uses (mapv #(-> % deref :uses) forks)}))

(defn print-report [options result]
  (println (str "Mode: " (:mode options)))
  (println (str "Philosophers: " (:philosophers options)))
  (println (str "Thinking period: " (:think-ms options) " ms"))
  (println (str "Dining period: " (:eat-ms options) " ms"))
  (println (str "Requested meals/rounds per philosopher: " (:meals options)))
  (println (str "Meals completed: " (:meals-completed result)))
  (when (= "livelock" (:mode options))
    (println (str "Synchronized livelock rounds: "
                  (:livelock-rounds result))))
  (println (format "Overall execution time: %.3f ms" (:elapsed-ms result)))
  (println (str "Reservation transactions attempted: " (:attempts result)))
  (println (str "Total dosync calls, including releases: "
                (:transaction-calls result)))
  (println (str "Automatic STM body re-executions: "
                (:stm-restarts result)))
  (println (str "Explicit retry restarts after failed reservations: "
                (:restarts result)))
  (println (str "Successful fork-use counts: "
                (pr-str (:fork-uses result))))
  (when (and (= "safe" (:mode options))
             (not= (* 2 (:meals-completed result))
                   (reduce + (:fork-uses result))))
    (throw (ex-info "Fork-use count invariant failed" {}))))

(defn -main [& args]
  (if (some #{"--help" "-h"} args)
    (println usage)
    (let [options (parse-args args)]
      (validate-options! options)
      (print-report options
                    (if (= "safe" (:mode options))
                      (safe-run options)
                      (livelock-run options))))))

(apply -main *command-line-args*)

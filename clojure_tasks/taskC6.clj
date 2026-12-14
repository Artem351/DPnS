(ns taskC6)

;;;an empty route map
;;;it is enough to use either forward or backward part (they correspond to each other including shared reference to number of tickets)
;;;:forward is a map with route start point names as keys and nested map as values
;;;each nested map has route end point names as keys and route descriptor as values
;;;each route descriptor is a map (structure in fact) of the fixed structure where 
;;;:price contains ticket price
;;;and :tickets contains reference to tickets number
;;;:backward has the same structure but start and end points are reverted 
(def empty-map
  {:forward {},
   :backward {}})

(defn route
  "Add a new route (route) to the given route map
   route-map - route map to modify
   from - name (string) of the start point of the route
   to - name (string) of the end poiunt of the route
   price - ticket price
   tickets-num - number of tickets available"
  [route-map from to price tickets-num]
  (let [tickets (ref tickets-num :validator (fn [state] (>= state 0))),     ;reference for the number of tickets 
        orig-source-desc (or (get-in route-map [:forward from]) {}),
        orig-reverse-dest-desc (or (get-in route-map [:backward to]) {}),
        route-desc {:price price,                                            ;route descriptor
                   :tickets tickets},
        source-desc (assoc orig-source-desc to route-desc),
        reverse-dest-desc (assoc orig-reverse-dest-desc from route-desc)]
    (-> route-map
      (assoc-in [:forward from] source-desc)
      (assoc-in [:backward to] reverse-dest-desc))))


(def restart-counter (atom 0))

(defn book-tickets
  "Tries to book tickets and decrement appropriate references in route-map atomically
   returns map with either :price (for the whole route) and :path (a list of destination names) keys 
          or with :error key that indicates that booking is impossible due to lack of tickets"
  [route-map from to]
  (if (= from to)
    {:path '(), :price 0}
    (dosync
      (swap! restart-counter inc)
     (let [find-path (fn [route-map from to]
                       (loop [queue (sorted-set [0 from])
                              prices {from 0}
                              parents {}]
                         (let [[current-price current-city] (first queue)]
                          (if (nil? current-city)
                             nil
                             (let [rest-queue (disj queue [current-price current-city])]
                               (if (= current-city to)
                                 (let [path (loop [city to
                                                   result '()]
                                              (if (= city from)
                                                (conj result city)
                                                (recur (get parents city)
                                                       (conj result city))))]
                                   {:price current-price :path path})

                                 (let [neighbors (get-in route-map [:forward current-city])
                                       [new-queue new-prices new-parents]
                                       (reduce (fn [[q p par] [neighbor-city route-desc]]
                                                 (let [route-price (:price route-desc)
                                                       new-price (+ current-price route-price)
                                                       known-price (get p neighbor-city)]

                                                   (if (or (nil? known-price) (< new-price known-price))
                                                     [(conj q [new-price neighbor-city])
                                                      (assoc p neighbor-city new-price)
                                                      (assoc par neighbor-city current-city)]
                                                     [q p par])))
                                               [rest-queue prices parents]
                                               neighbors)]
                                   (recur new-queue new-prices new-parents))))))))

           result (find-path route-map from to)]

       (if (nil? result)
         {:error "No path found"}

         (let [path (:path result)
               price (:price result)]

           (let [tickets-available
                 (every? (fn [[from-city to-city]]
                           (let [route-desc (get-in route-map [:forward from-city to-city])
                                 tickets-ref (:tickets route-desc)]
                             (pos? @tickets-ref))) 
                         (partition 2 1 path))]

             (if tickets-available
               (do
                 (doseq [[from-city to-city] (partition 2 1 path)]
                   (let [route-desc (get-in route-map [:forward from-city to-city])
                         tickets-ref (:tickets route-desc)]
                     (alter tickets-ref dec)))
                 {:path path :price price})

               {:error "Not enough tickets"}))))))))

;;;cities
(def spec1 (-> empty-map
             (route "City1" "Capital"    200 5)
             (route "Capital" "City1"    250 5)
             (route "City2" "Capital"    200 5)
             (route "Capital" "City2"    250 5)
             (route "City3" "Capital"    300 3)
             (route "Capital" "City3"    400 3)
             (route "City1" "Town1_X"    50 2)
             (route "Town1_X" "City1"    150 2)
             (route "Town1_X" "TownX_2"  50 2)
             (route "TownX_2" "Town1_X"  150 2)
             (route "Town1_X" "TownX_2"  50 2)
             (route "TownX_2" "City2"    50 3)
             (route "City2" "TownX_2"    150 3)
             (route "City2" "Town2_3"    50 2)
             (route "Town2_3" "City2"    150 2)
             (route "Town2_3" "City3"    50 3)
             (route "City3" "Town2_3"    150 2)))

(defn booking-future [route-map from to init-delay loop-delay]
  (future 
    (Thread/sleep init-delay) 
    (loop [bookings []]
      (Thread/sleep loop-delay)
      (let [booking (book-tickets route-map from to)]
        (if (booking :error)
          bookings
          (recur (conj bookings booking)))))))

(defn print-bookings [name ft]
  (println (str name ":") (count ft) "bookings")
  (doseq [booking ft]
    (println "price:" (booking :price) "path:" (booking :path) )))


(defn run []
  (reset! restart-counter 0) 
  ;;try to tune timeouts in order to all the customers gain at least one booking 
  (let [f1 (booking-future spec1 "City1" "City3" 0 1),
        f2 (booking-future spec1 "City1" "City2" 100 1),
        f3 (booking-future spec1 "City2" "City3" 100 1)]
    (print-bookings "City1->City3:" @f1)
    (print-bookings "City1->City2:" @f2)
    (print-bookings "City2->City3:" @f3)
    ;;replace with you mechanism to monitor a number of transaction restarts
  (println "Total transaction (re-)starts:" @restart-counter)
    ))

(defn run-with-delays []
  (let [f1 (booking-future spec1 "City1" "City3" 0 50),     
        f2 (booking-future spec1 "City1" "City2" 100 50),   
        f3 (booking-future spec1 "City2" "City3" 200 50)]

    (let [res1 @f1
          res2 @f2
          res3 @f3]

      (print-bookings "City1->City3:" res1)
      (print-bookings "City1->City2:" res2)
      (print-bookings "City2->City3:" res3)

      (println "\nSummary:")
      (println "City1->City3:" (count res1) "bookings")
      (println "City1->City2:" (count res2) "bookings")
      (println "City2->City3:" (count res3) "bookings"))))
;;(run)
(run-with-delays)

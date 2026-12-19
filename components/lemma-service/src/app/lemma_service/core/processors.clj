(ns app.lemma-service.core.processors
  (:require [ai.obney.grain.todo-processor-v2.interface :refer [defprocessor]]
            [app.lemma-service.core.commands :as commands]))

(defprocessor :lemma erase-deleted-account-data
  {:topics #{:user/deleted}
   :grain.event-model/reads #{}
   :grain.event-model/produces #{:lemma/erase-account-data}}
  "Erase live study projections for a permanently deleted learner account."
  [{:keys [event] :as ctx}]
  (when-let [user-id (:user-id event)]
    (commands/erase-account-data! ctx user-id))
  {})

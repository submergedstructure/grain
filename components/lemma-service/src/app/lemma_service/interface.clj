(ns app.lemma-service.interface
  "Load to register the Polish lemma reference and spaced-repetition study service with Grain."
  (:require [app.lemma-service.interface.schemas]
            [app.lemma-service.core.commands :as commands]
            [app.lemma-service.core.event-model]
            [app.lemma-service.core.events]
            [app.lemma-service.core.logic :as logic]
            [app.lemma-service.core.queries :as queries]
            [app.lemma-service.core.read-models :as reads]
            [app.lemma-service.views :as views]))

(def publish-profile! commands/publish-profile!)
(def retire-profile! commands/retire-profile!)
(def review-study-card! commands/review-study-card!)
(def set-known-lemma! commands/set-known-lemma!)
(def set-personal-note! commands/set-personal-note!)
(def update-study-settings! commands/update-study-settings!)
(def request-extra-new-cards! commands/request-extra-new-cards!)
(def request-review-ahead! commands/request-review-ahead!)
(def migrate-study-preview! commands/migrate-study-preview!)
(def live-catalogue-resource commands/live-catalogue-resource)
(def representative-catalogue-resource commands/representative-catalogue-resource)
(def import-catalogue! commands/import-catalogue!)
(def load-edn-catalogue! commands/load-edn-catalogue!)
(def load-live-catalogue! commands/load-live-catalogue!)
(def load-representative-catalogue! commands/load-representative-catalogue!)
(def ensure-seed-catalogue! commands/ensure-seed-catalogue!)

(def browse reads/browse)
(def search reads/search)
(def profile reads/profile)
(def glance reads/glance)
(def active-slugs reads/active-slugs)
(def study-schedule reads/study-schedule)
(def known-lemma? reads/known-lemma?)
(def personal-note reads/personal-note)
(def learner-study-settings reads/learner-study-settings)
(def study-pacing reads/study-pacing)
(def study-queue queries/study-queue)
(def audio-routes reads/audio-routes)
(def pronunciation-clip-response reads/pronunciation-clip-response)

(def default-glance-dialog-id views/default-glance-dialog-id)
(def contextual-glance-dialog views/contextual-glance-dialog)
(def contextual-glance-trigger views/contextual-glance-trigger)

(def parse-tsv-lemmas logic/parse-tsv-lemmas)
(def validate-catalogue-entries logic/validate-catalogue-entries)
(def fold-polish logic/fold-polish)
(def lemma->slug logic/lemma->slug)
(def pronunciation-clip-available? logic/pronunciation-clip-available?)
(def pronunciation-clip-path logic/pronunciation-clip-path)
(def production-prompt logic/production-prompt)
(def lemma-study-status logic/lemma-study-status)

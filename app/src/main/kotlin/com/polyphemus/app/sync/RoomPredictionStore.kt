package com.polyphemus.app.sync

import com.polyphemus.core.model.ModelPrediction
import com.polyphemus.data.PolyphemusRepository
import com.polyphemus.inference.PredictionStore

class RoomPredictionStore(private val repository: PolyphemusRepository) : PredictionStore {

    override suspend fun persist(cycleTsMs: Long, predictions: List<ModelPrediction>) {
        repository.upsertPredictions(predictions, System.currentTimeMillis())
    }

    override suspend fun loadLast(): List<ModelPrediction>? = repository.latestCyclePredictions()
}

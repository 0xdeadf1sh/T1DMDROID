package com.polyphemus.feature.stats

import com.polyphemus.core.model.StatsComposite
import com.polyphemus.core.model.StatsWindow
import com.polyphemus.core.model.TargetRange
import com.polyphemus.core.model.UiText
import com.polyphemus.core.model.UnitSpace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Runs on source's own dispatchers; long-lived scope means state survives Activity churn. */
class StatsViewModel(
    private val source: StatsSource,
    private val scope: CoroutineScope,
) {
    data class UiState(
        val window: StatsWindow = StatsWindow.D7,
        val unitSpace: UnitSpace = UnitSpace.MgDl,
        val targetRange: TargetRange = TargetRange.DEFAULT,
        val loading: Boolean = false,
        val recomputing: Boolean = false,
        val composite: StatsComposite? = null,
        val emptyReason: UiText? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var loadJob: Job? = null

    init {
        // Unit-space changes are display-only — repaint the current composite, no recompute.
        scope.launch {
            source.unitSpace.collect { u ->
                _state.update { it.copy(unitSpace = u, composite = it.composite?.copy(unitSpace = u)) }
            }
        }
        // First emission triggers initial load; TIR/TBR/TAR need range, later change reloads.
        scope.launch {
            source.targetRange.collect { t ->
                _state.update { it.copy(targetRange = t) }
                load(_state.value.window, refresh = false)
            }
        }
    }

    fun selectWindow(window: StatsWindow) {
        if (window == _state.value.window && _state.value.composite != null) return
        load(window, refresh = false)
    }

    fun recompute() {
        load(_state.value.window, refresh = true)
    }

    /** Cheap: a memo hit unless a sample or the 5-min end edge changed. */
    fun refresh() {
        load(_state.value.window, refresh = false)
    }

    /** Reloads first: an export stamped now must not print an old load. */
    suspend fun fresh(): StatsComposite? {
        load(_state.value.window, refresh = false).join()
        loadJob?.join() // a newer load may have cancelled ours
        return _state.value.composite
    }

    fun setUnitSpace(space: UnitSpace) {
        scope.launch { source.setUnitSpace(space) } // re-emits via unitSpace → repaint
    }

    fun setTargetRange(lowMgdl: Int, highMgdl: Int) {
        scope.launch { source.setTargetRange(lowMgdl, highMgdl) } // re-emits targetRange, reloads
    }

    private fun load(window: StatsWindow, refresh: Boolean): Job {
        loadJob?.cancel()
        return scope.launch {
            _state.update { it.copy(window = window, loading = true, recomputing = refresh) }
            val local = source.localStats(window, refresh)
            val unit = _state.value.unitSpace
            val target = _state.value.targetRange
            val composite = StatsComposite(
                window = window,
                targetRange = target,
                unitSpace = unit,
                local = local,
                recomputed = refresh,
            )
            _state.update {
                it.copy(
                    loading = false,
                    recomputing = false,
                    composite = composite,
                    emptyReason = if (local.isEmpty) {
                        UiText.res(R.string.stats_not_enough_history, window.wire)
                    } else {
                        null
                    },
                )
            }
        }.also { loadJob = it }
    }
}

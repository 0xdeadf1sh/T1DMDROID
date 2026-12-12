package com.polyphemus.inference

import com.polyphemus.core.model.InferenceCause
import com.polyphemus.core.model.UiText
import com.polyphemus.inference.backend.StubBackend
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** A descriptor with no loadable .pte forecasts nothing: not drawn, stored, pushed or alarmed. */
class StubForecastTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `a missing pte publishes and stores nothing and the note names the file`() = runTest {
        val dir = tmp.newFolder("models")
        seedModel(dir, "a", pte = false)
        val store = RecordingPredictions()
        val controller = controller(dir, store)
        controller.refreshModels()

        controller.runCycle(InferenceCause.MANUAL, flatSeries(), FIXTURE_NOW)

        val s = controller.state.value
        assertTrue(s.predictions.isEmpty())
        assertTrue(store.persisted.isEmpty())
        assertFalse(s.realBackendAvailable)
        assertEquals(UiText.res(R.string.inference_note_pte_missing, "a.xnnpack.pte"), s.note)
    }

    @Test
    fun `a pte that will not load is named as such`() = runTest {
        val dir = tmp.newFolder("models")
        seedModel(dir, "a")
        val controller = controller(dir, RecordingPredictions())
        controller.refreshModels()

        assertEquals(
            UiText.res(R.string.inference_note_pte_wont_load, "a.xnnpack.pte"),
            controller.state.value.note,
        )
    }

    @Test
    fun `the stub runs nothing`() {
        val err = runCatching { StubBackend().run(StubBackend().load(fixtureDescriptor(), File("x")), emptyTensors()) }
            .exceptionOrNull()
        assertTrue("$err", err is IllegalStateException)
    }

    private fun controller(dir: File, store: PredictionStore) = InferenceController(
        native = DescriptorCore(),
        dispatchers = FixtureDispatchers(),
        store = ModelStore(dir, DescriptorCore()),
        history = EmptyHistory,
        predictionStore = store,
    )
}

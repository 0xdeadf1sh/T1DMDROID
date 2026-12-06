package com.t1dm.app.sync

import com.t1dm.core.model.UiText
import com.t1dm.sync.DrainResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NightscoutErrorTest {

    private val http503 = UiText.res(com.t1dm.sync.R.string.sync_http, 503)

    @Test
    fun `a failed pass records its error`() {
        val result = DrainResult(retried = 2, nightscoutError = http503)
        assertEquals(http503, nextNightscoutError(null, result))
    }

    @Test
    fun `a pass with nothing due keeps the last error`() {
        assertEquals(http503, nextNightscoutError(http503, DrainResult(remaining = 2)))
    }

    @Test
    fun `a delivered row clears it`() {
        assertNull(nextNightscoutError(http503, DrainResult(sent = 1, remaining = 1)))
    }
}

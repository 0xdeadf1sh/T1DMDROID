package com.t1dm.data

import com.t1dm.core.model.UiText

sealed interface PromoteResult {
    data class Promoted(val steps: Int) : PromoteResult

    data class Refused(val why: UiText) : PromoteResult {
        constructor(id: Int) : this(UiText.res(id))
    }
}

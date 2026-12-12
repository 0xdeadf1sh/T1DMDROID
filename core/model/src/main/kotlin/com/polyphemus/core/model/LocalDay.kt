package com.polyphemus.core.model

/** Local calendar day of [tsMs] under the row's own [tzOffsetMin]; SPEC invariants §2. */
fun localEpochDay(tsMs: Long, tzOffsetMin: Int): Long =
    Math.floorDiv(tsMs + tzOffsetMin * 60_000L, 86_400_000L)

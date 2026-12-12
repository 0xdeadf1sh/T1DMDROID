package com.polyphemus.data

import com.polyphemus.core.model.ReadingFlag
import com.polyphemus.core.model.ReadingProvenance
import com.polyphemus.data.db.CgmReadingEntity
import kotlin.math.abs

/** One source: NORMAL beats suppressed, then nearest |rxWallMs-tsMs|, then earliest. */
internal fun supersedesGridSlot(stored: CgmReadingEntity?, incoming: CgmReadingEntity): Boolean {
    if (stored == null) return true
    // A gap-fill line never displaces a usable measurement; a suppressed one it still may.
    if (incoming.provenance == ReadingProvenance.INTERPOLATED && stored.provenance == ReadingProvenance.MEASURED) {
        return stored.flag != ReadingFlag.NORMAL || stored.bgMgdl == null
    }
    if (stored.provenance != ReadingProvenance.MEASURED ||
        incoming.provenance != ReadingProvenance.MEASURED
    ) {
        return true
    }
    val storedNormal = stored.flag == ReadingFlag.NORMAL
    val incomingNormal = incoming.flag == ReadingFlag.NORMAL
    if (storedNormal != incomingNormal) return incomingNormal

    val storedDistance = abs(stored.rxWallMs - stored.tsMs)
    val incomingDistance = abs(incoming.rxWallMs - incoming.tsMs)
    if (incomingDistance != storedDistance) return incomingDistance < storedDistance
    if (incoming.rxWallMs != stored.rxWallMs) return incoming.rxWallMs < stored.rxWallMs
    return true
}

package com.polyphemus.app

import com.polyphemus.core.model.ExerciseKind
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.Serializable

/** Route holds pending kind in rememberSaveable across recreation: ExerciseKind must round-trip. */
class ExercisePendingKindTest {

    @Test
    fun `the kind is storable in saved instance state`() {
        assertTrue(
            "ExerciseKind is not Serializable, so rememberSaveable cannot hold it",
            Serializable::class.java.isAssignableFrom(ExerciseKind::class.java),
        )
    }

    @Test
    fun `a saved kind comes back as the same constant`() {
        for (kind in ExerciseKind.entries) {
            val bytes = ByteArrayOutputStream()
            ObjectOutputStream(bytes).use { it.writeObject(kind) }
            val back = ObjectInputStream(ByteArrayInputStream(bytes.toByteArray())).use { it.readObject() }
            assertSame(kind, back)
        }
    }
}

package com.lightningkite.lightningserver.admin

import com.lightningkite.kiteui.forms.defaultColumns
import com.lightningkite.kiteui.navigation.DefaultJson
import com.lightningkite.services.database.Condition
import com.lightningkite.services.database.HasId
import com.lightningkite.services.database.SortPartSerializer
import com.lightningkite.services.database.optics.fields
import com.lightningkite.services.database.optics.Field
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SavedViewTest {
    @Serializable
    data class Racer(override val _id: String = "", val name: String = "", val bib: Int = 0) : HasId<String>

    @Suppress("UNCHECKED_CAST")
    private val racer = Racer.serializer() as KSerializer<UnknownModel>

    @Suppress("UNCHECKED_CAST")
    private val name = Racer.serializer().fields!!.first { it.name == "name" } as Field<UnknownModel, String>

    private val view = SavedView(
        name = "Fast ones",
        collection = "racers",
        condition = DefaultJson.encodeToString(Condition.serializer(racer), Condition.OnField(name, Condition.Equal("Ann"))),
        sort = DefaultJson.encodeToString(ListSerializer(SortPartSerializer(racer)), listOf()),
        search = "ann",
        pinned = true,
    )

    @Test
    fun roundTrips() {
        val list = listOf(view)
        assertEquals(list, DefaultJson.decodeFromString(ListSerializer(SavedView.serializer()), DefaultJson.encodeToString(ListSerializer(SavedView.serializer()), list)))
    }

    @Test
    fun unknownKeysAreIgnored() {
        val stored = """{"name":"Fast ones","collection":"racers","colour":"red","search":"ann"}"""
        assertEquals(SavedView(name = "Fast ones", collection = "racers", search = "ann"), DefaultJson.decodeFromString(SavedView.serializer(), stored))
    }

    @Test
    fun sameListWhateverItsNameOrPin() {
        assertTrue(view.showsSameAs(view.copy(name = "", pinned = false)))
        assertFalse(view.showsSameAs(view.copy(search = "cy")))
        assertFalse(view.showsSameAs(view.copy(collection = "clubs")))
    }

    @Test
    fun aViewThatDecodesHasNoProblem() {
        assertNull(view.problem(racer))
    }

    @Test
    fun aMissingCollectionIsAProblem() {
        assertNotNull(view.problem(null))
    }

    @Test
    fun aConditionOnAFieldThatIsGoneIsAProblemNotAnException() {
        val stale = view.copy(condition = view.condition!!.replace("name", "nickname"))
        assertNotNull(stale.problem(racer))
    }

    @Test
    fun columnsThatNoLongerDecodeAreAProblem() {
        assertNotNull(view.copy(columns = """[{"path":"nickname"}]""").problem(racer))
    }

    @Test
    fun aViewMatchesWhatItsListShows() {
        val filter = DefaultJson.decodeFromString(Condition.serializer(racer), view.condition!!)
        assertEquals(listCondition(filter, "ann", racer.defaultColumns()), view.matching(racer))
        assertEquals(Condition.And(listOf(Condition.Always)), SavedView(name = "", collection = "racers").matching(racer))
    }
}

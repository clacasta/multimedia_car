package com.clacasta.multimediacar.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class ProfilesTest {

    private val dir = File("media")

    private fun item(id: String, vararg profiles: String) =
        VideoItem(id, id, "General", "$id.mp4", "$id.jpg", 1, profiles.toList())

    private val items = listOf(item("todos"), item("lucia", "L"), item("pablo", "P"), item("ambos", "L", "P"))

    @Test
    fun `cada nino ve sus videos y los de todos`() {
        assertEquals(listOf("todos", "lucia", "ambos"), Profiles.filter(items, "L").map { it.id })
        assertEquals(listOf("todos", "pablo", "ambos"), Profiles.filter(items, "P").map { it.id })
    }

    @Test
    fun `sin perfil elegido se ve todo`() {
        assertEquals(items, Profiles.filter(items, null))
    }

    @Test
    fun `perfiles del catalogo con y sin foto`() {
        val root = JSONObject(
            """{"version":1,"profiles":[
              {"id":"c9e435fa","name":"Lucía","photo":"/profiles/c9e435fa.jpg"},
              {"id":"58020746","name":"Pablo","photo":null},
              {"id":"../x","name":"Malo","photo":null}],"items":[]}"""
        )
        val profiles = Profiles.parse(root, dir)
        assertEquals(listOf("c9e435fa", "58020746"), profiles.map { it.id })
        assertEquals("Lucía", profiles[0].name)
        assertEquals(File(File(dir, "profiles"), "c9e435fa.jpg"), profiles[0].photo)
        assertNull(profiles[1].photo)
    }

    @Test
    fun `un catalogo antiguo sin perfiles funciona`() {
        val root = JSONObject("""{"version":1,"items":[{"id":"a","title":"A"}]}""")
        assertEquals(emptyList<Profile>(), Profiles.parse(root, dir))
        assertEquals(emptyList<String>(), Profiles.itemProfiles(root.getJSONArray("items").getJSONObject(0)))
        assertEquals(listOf("L"), Profiles.itemProfiles(JSONObject("""{"id":"b","profiles":["L"]}""")))
    }

    @Test
    fun `solo se pregunta el perfil si hay dos o mas`() {
        val one = listOf(Profile("L", "Lucía", null))
        val two = one + Profile("P", "Pablo", null)
        assertNull(Profiles.current(one, "L"))      // con uno, sin filtro ni selector
        assertNull(Profiles.current(two, null))     // hay que elegir
        assertNull(Profiles.current(two, "borrado")) // el elegido ya no existe: elegir otra vez
        assertEquals("P", Profiles.current(two, "P"))
    }

    @Test
    fun `la reanudacion es independiente por perfil`() {
        assertEquals("v1", Profiles.resumeKey("v1", null))
        assertEquals("L/v1", Profiles.resumeKey("v1", "L"))
        assertEquals("P/v1", Profiles.resumeKey("v1", "P"))
    }
}

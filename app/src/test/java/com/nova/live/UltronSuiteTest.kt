package com.nova.live

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UltronSuiteTest {

    @Test
    fun powerSuiteIncludesPowerToolsAndExcludesNormalWork() {
        for (name in listOf("pilot", "mission", "screen_vision", "termux_run", "security_recon", "web_search", "open_app", "persona")) {
            assertTrue("expected power tool $name", UltronSuite.isPowerTool(name))
        }
        for (name in listOf("set_reminder", "save_note", "memory", "mood", "expenses", "health_data", "study", "travel", "relationship", "call_contact", "send_sms", "get_weather", "get_news", "agent_task", "swarm")) {
            assertFalse("normal tool should be blocked in Ultron mode: $name", UltronSuite.isPowerTool(name))
        }
    }

    @Test
    fun dynamicToolsAreAllowed() {
        assertTrue(UltronSuite.isPowerTool("custom_my_tool"))
        assertTrue(UltronSuite.isPowerTool("mcp_server_tool"))
        assertFalse(UltronSuite.isPowerTool("custom"))
    }

    @Test
    fun filterKeepsOnlyPowerDeclarations() {
        val input = JSONArray()
            .put(JSONObject().put("name", "pilot"))
            .put(JSONObject().put("name", "set_reminder"))
            .put(JSONObject().put("name", "mission"))
            .put(JSONObject().put("name", "memory"))
            .put(JSONObject().put("name", "custom_x"))
        val out = UltronSuite.filter(input)
        val names = (0 until out.length()).map { out.optJSONObject(it)?.optString("name") }
        assertTrue(names.contains("pilot"))
        assertTrue(names.contains("mission"))
        assertTrue(names.contains("custom_x"))
        assertFalse(names.contains("set_reminder"))
        assertFalse(names.contains("memory"))
    }

    @Test
    fun allToolArraySchemasHaveItems() {
        val all = NovaTools.declarations()
        assertTrue("declarations should not be empty", all.length() > 10)
        var pilotFound = false
        var missionFound = false
        for (i in 0 until all.length()) {
            val decl = all.optJSONObject(i) ?: continue
            val name = decl.optString("name")
            if (name == "pilot") pilotFound = true
            if (name == "mission") missionFound = true
            val params = decl.optJSONObject("parameters")
            assertNotNull("$name missing parameters", params)
            validateSchema("$name.parameters", params!!)
        }
        assertTrue("pilot declaration missing", pilotFound)
        assertTrue("mission declaration missing", missionFound)
    }

    @Test
    fun pilotStepsSchemaIsArrayOfStepObjects() {
        val all = NovaTools.declarations()
        var pilot: JSONObject? = null
        for (i in 0 until all.length()) {
            val d = all.optJSONObject(i)
            if (d?.optString("name") == "pilot") pilot = d
        }
        assertNotNull(pilot)
        val steps = pilot!!.optJSONObject("parameters")?.optJSONObject("properties")?.optJSONObject("steps")
        assertNotNull("pilot.steps missing", steps)
        assertTrue(steps!!.optString("type") == "ARRAY")
        val items = steps.optJSONObject("items")
        assertNotNull("pilot.steps.items missing", items)
        assertTrue(items!!.optString("type") == "OBJECT")
        val action = items.optJSONObject("properties")?.optJSONObject("action")
        assertNotNull("pilot.steps.items.properties.action missing", action)
        assertTrue(action!!.optString("type") == "STRING")
    }

    @Test
    fun missionDeclarationHasExpectedActions() {
        val all = NovaTools.declarations()
        var mission: JSONObject? = null
        for (i in 0 until all.length()) {
            val d = all.optJSONObject(i)
            if (d?.optString("name") == "mission") mission = d
        }
        assertNotNull(mission)
        val action = mission!!.optJSONObject("parameters")?.optJSONObject("properties")?.optJSONObject("action")
        assertNotNull(action)
        val en = action!!.optJSONArray("enum")
        assertNotNull(en)
        val values = (0 until en!!.length()).map { en.optString(it) }
        for (a in listOf("start", "status", "list", "note", "notes", "pause", "abort", "resume", "clear")) {
            assertTrue("mission action missing: $a", values.contains(a))
        }
    }

    private fun validateSchema(path: String, schema: JSONObject) {
        val type = schema.optString("type")
        assertTrue("$path missing type", type.isNotEmpty())
        when (type) {
            "ARRAY" -> {
                val items = schema.optJSONObject("items")
                assertNotNull("$path ARRAY must have items (Gemini Live rejects missing items)", items)
                validateSchema("$path.items", items!!)
            }
            "OBJECT" -> {
                val props = schema.optJSONObject("properties")
                assertNotNull("$path OBJECT must have properties", props)
                if (props != null) {
                    val keys = props.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val child = props.optJSONObject(k)
                        assertNotNull("$path.properties.$k must be an object", child)
                        validateSchema("$path.properties.$k", child!!)
                    }
                }
            }
        }
    }
}

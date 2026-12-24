package org.leafoffice.core.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ToolSpecTest {

    @Test
    fun describesParametersAndWhichAreRequired() {
        val json = JSONObject(
            ToolSpec(
                "read_pages",
                "Reads \"pages\"",
                listOf(ToolParameter("first", "integer", "First page"), ToolParameter("last", "integer", "Last page", required = false)),
            ).toJson(),
        )
        assertEquals("read_pages", json.getString("name"))
        assertEquals("Reads \"pages\"", json.getString("description"))
        val parameters = json.getJSONObject("parameters")
        assertEquals("object", parameters.getString("type"))
        assertEquals("integer", parameters.getJSONObject("properties").getJSONObject("last").getString("type"))
        assertEquals("[\"first\"]", parameters.getJSONArray("required").toString())
    }

    @Test
    fun onlyGemma4UsesTools() {
        assertEquals(listOf("gemma-4-e2b"), ModelCatalog.models.filter { it.supportsTools }.map { it.id })
    }
}

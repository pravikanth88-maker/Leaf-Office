package org.leafoffice.core.ai

import org.json.JSONArray
import org.json.JSONObject

/** One value a tool takes. */
data class ToolParameter(
    val name: String,
    /** JSON schema type: "string" or "integer". */
    val type: String,
    val description: String,
    val required: Boolean = true,
)

/** A function the model may ask the app to run. */
data class ToolSpec(val name: String, val description: String, val parameters: List<ToolParameter> = emptyList()) {
    /** The description the model reads, in OpenAPI form. */
    fun toJson(): String {
        val properties = JSONObject()
        for (p in parameters) {
            properties.put(p.name, JSONObject().put("type", p.type).put("description", p.description))
        }
        return JSONObject()
            .put("name", name)
            .put("description", description)
            .put(
                "parameters",
                JSONObject()
                    .put("type", "object")
                    .put("properties", properties)
                    .put("required", JSONArray(parameters.filter { it.required }.map { it.name })),
            )
            .toString()
    }
}

/** A model's request to run a tool. The arguments are the model's own words: check them. */
data class ToolRequest(val name: String, val arguments: Map<String, Any?>)

/** What a tool gave back for the model to read. */
data class ToolResult(val name: String, val text: String)

/** One reply from the model: an answer, or tools it wants run first. */
data class ToolReply(val text: String, val requests: List<ToolRequest>)

/** A conversation in which the model can ask for tools; the caller runs them. */
interface ToolChat {
    /** Tokens of the context in use, as counted by the model; 0 when unknown. */
    val usedTokens: Int

    /** Sends the user's message. [onText] gets the reply so far, each time it grows. */
    suspend fun ask(message: String, onText: (String) -> Unit): ToolReply

    /** Sends the results of every request in the last reply. */
    suspend fun respond(results: List<ToolResult>, onText: (String) -> Unit): ToolReply
}

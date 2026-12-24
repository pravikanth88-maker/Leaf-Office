package org.leafoffice.core.ai

/** A local LLM offered in Leaf Office's model catalog (LiteRT-LM `.litertlm` format). */
data class ModelSpec(
    val id: String,
    val name: String,
    val description: String,
    val sizeMb: Int,
    val minRamGb: Int,
    val contextTokens: Int,
    val fileName: String,
    /** Opened in the user's browser via "Get file" (keeps Leaf Office free of INTERNET permission). */
    val downloadPageUrl: String,
    /** Whether it can be trusted to pick document tools; the others get the text in their prompt. */
    val supportsTools: Boolean = false,
)

object ModelCatalog {
    val models: List<ModelSpec> = listOf(
        ModelSpec(
            id = "qwen3-0.6b",
            name = "Qwen3 0.6B",
            description = "Smallest & fastest. Good for short summaries and basic questions on 6 GB phones.",
            sizeMb = 600,
            minRamGb = 6,
            contextTokens = 4096,
            fileName = "qwen3-0.6b.litertlm",
            downloadPageUrl = "https://huggingface.co/litert-community/Qwen3-0.6B",
        ),
        ModelSpec(
            id = "gemma-3-1b",
            name = "Gemma 3 1B",
            description = "Balanced quality and speed for PDF Q&A and summaries on 6 GB+ phones.",
            sizeMb = 900,
            minRamGb = 6,
            contextTokens = 4096,
            fileName = "gemma-3-1b.litertlm",
            downloadPageUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT",
        ),
        ModelSpec(
            id = "gemma-4-e2b",
            name = "Gemma 4 E2B",
            description = "Best accuracy and instruction following. Recommended for 8 GB+ phones.",
            sizeMb = 2580,
            minRamGb = 8,
            contextTokens = 8192,
            fileName = "gemma-4-e2b.litertlm",
            downloadPageUrl = "https://huggingface.co/litert-community",
            supportsTools = true,
        ),
    )

    fun byId(id: String?): ModelSpec? = models.firstOrNull { it.id == id }
}

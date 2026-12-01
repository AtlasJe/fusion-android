package dev.fusion.local

import dev.ffmpegkit.llama.Llama
import dev.ffmpegkit.llama.LlamaConfig
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * Thin adapter around the open-source llama.cpp Android runtime.
 * Calls are made by AgentOrchestrator's single worker, never by the UI thread.
 */
object LocalAiRuntime {
    @JvmStatic
    fun generate(
        modelPath: String,
        role: String,
        task: String,
        conversationContext: String,
        handoffContext: String,
    ): String {
        val modelFile = File(modelPath)
        if (!modelFile.isFile || modelFile.length() < 1024L * 1024L) {
            throw IllegalStateException("The downloaded GGUF model is missing or incomplete.")
        }

        val systemPrompt = when (role) {
            "code" -> "You are Fusion's code specialist. Review the user's request and any code carefully. " +
                    "Give a practical answer, explain important changes, and never claim code was run or tested unless it was. " +
                    "Reply in the language the user used."
            else -> "You are Fusion's text specialist. Give a direct, accurate, useful answer, and be clear about uncertainty. " +
                    "Reply in the language the user used."
        }
        val prompt = buildString {
            if (conversationContext.isNotBlank()) {
                append("Recent conversation:\n")
                append(conversationContext)
                append("\n\n")
            }
            append("Current user request:\n")
            append(task)
            if (handoffContext.isNotBlank()) {
                append("\n\nCoordinator handoff and previous specialist result:\n")
                append(handoffContext)
            }
        }
        val threads = max(1, min(4, Runtime.getRuntime().availableProcessors()))

        return runBlocking {
            val model = Llama.loadModel(
                modelPath = modelFile.absolutePath,
                config = LlamaConfig(contextSize = 2048, threads = threads),
            )
            try {
                val result = Llama.complete(
                    model = model,
                    prompt = prompt,
                    systemPrompt = systemPrompt,
                    maxTokens = 384,
                )
                result.text.trim().ifEmpty {
                    throw IllegalStateException("The local model returned an empty response.")
                }
            } finally {
                Llama.releaseModel(model)
            }
        }
    }
}

package dev.fusion.local

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID

/** Separate on-device image adapter for LiteRT-LM .litertlm bundles. */
object LiteRtVisionRuntime {
    private const val MAX_IMAGE_BYTES = 50L * 1024L * 1024L
    private const val MAX_RESPONSE_TOKENS = 128

    @JvmStatic
    fun generateVision(
        context: Context,
        modelPath: String,
        imageUri: String,
        imageName: String,
        task: String,
        conversationContext: String,
        handoffContext: String,
    ): String {
        val modelFile = File(modelPath)
        if (!modelFile.isFile || modelFile.length() < 1024L * 1024L
            || !modelFile.name.endsWith(".litertlm", ignoreCase = true)
        ) {
            throw IllegalStateException("The selected LiteRT-LM .litertlm bundle is missing or incomplete.")
        }

        val stagedImage = stageImage(context, imageUri, imageName)
        var engine: Engine? = null
        var initialized = false
        return try {
            val cacheDir = File(context.cacheDir, "litertlm").apply {
                if (!exists() && !mkdirs()) throw IOException("Could not create the LiteRT-LM cache directory.")
            }
            val createdEngine = Engine(
                EngineConfig(
                    modelPath = modelFile.absolutePath,
                    backend = Backend.CPU(),
                    visionBackend = Backend.CPU(),
                    maxNumTokens = 2048,
                    maxNumImages = 1,
                    cacheDir = cacheDir.absolutePath,
                )
            )
            engine = createdEngine
            createdEngine.initialize()
            initialized = true

            val systemInstruction = "You are Fusion's local Vision specialist. Answer questions about the single attached image only. " +
                "Be concise, grounded in visible details, and say when you cannot tell. Reply in the user's language. " +
                "This is a small vision model; do not invent fine details or claim high-confidence OCR."
            val conversation = createdEngine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(systemInstruction),
                    samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.2),
                    maxOutputToken = MAX_RESPONSE_TOKENS,
                )
            )
            try {
                val prompt = buildString {
                    if (conversationContext.isNotBlank()) {
                        append("Recent conversation text:\n")
                        append(conversationContext)
                        append("\n\n")
                    }
                    append("User request:\n")
                    append(task.ifBlank { "Describe this image." })
                    if (handoffContext.isNotBlank()) {
                        append("\n\nCoordinator handoff:\n")
                        append(handoffContext)
                    }
                }
                val response = conversation.sendMessage(
                    Contents.of(Content.Text(prompt), Content.ImageFile(stagedImage.absolutePath)),
                    maxOutputToken = MAX_RESPONSE_TOKENS,
                )
                response.toString().trim().ifEmpty {
                    throw IllegalStateException("The LiteRT-LM model returned an empty response.")
                }
            } finally {
                conversation.close()
            }
        } finally {
            try {
                if (initialized) engine?.close()
            } finally {
                stagedImage.delete()
            }
        }
    }

    private fun stageImage(context: Context, rawUri: String, displayName: String): File {
        val uri = try {
            Uri.parse(rawUri)
        } catch (error: Exception) {
            throw IllegalStateException("The attached image URI is invalid.", error)
        }
        val extension = imageExtension(context, uri, displayName)
        val staged = File(context.cacheDir, "fusion-vision-${UUID.randomUUID()}.$extension")
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Fusion could not open the attached image. Please attach it again.")
            input.use { source ->
                staged.outputStream().use { target ->
                    val buffer = ByteArray(32 * 1024)
                    var total = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_IMAGE_BYTES) {
                            throw IOException("Images larger than 50 MiB are not supported in this Vision path.")
                        }
                        target.write(buffer, 0, count)
                    }
                }
            }
            if (!staged.isFile || staged.length() == 0L) {
                throw IOException("The attached image is empty or could not be copied.")
            }
            return staged
        } catch (error: Exception) {
            staged.delete()
            throw error
        }
    }

    private fun imageExtension(context: Context, uri: Uri, displayName: String): String {
        val leafName = displayName.substringAfterLast('/')
        val dot = leafName.lastIndexOf('.')
        val fromName = if (dot > 0 && dot < leafName.lastIndex) {
            leafName.substring(dot + 1).lowercase(Locale.ROOT)
        } else ""
        val mime = context.contentResolver.getType(uri)?.lowercase(Locale.ROOT).orEmpty()
        val fromMime = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            ?.lowercase(Locale.ROOT).orEmpty()
        val supported = setOf("jpg", "jpeg", "png", "webp")
        if (mime.isNotBlank() && !mime.startsWith("image/") && mime != "application/octet-stream") {
            throw IOException("Choose a JPEG, PNG, or WebP image for local Vision.")
        }
        if (mime.startsWith("image/") && fromMime.isNotBlank() && fromMime !in supported) {
            throw IOException("This image format is not supported yet. Choose JPEG, PNG, or WebP.")
        }
        val extension = (if (fromMime in supported) fromMime else fromName)
            .filter { it.isLetterOrDigit() }
        if (extension !in supported) {
            throw IOException("This image format is not supported yet. Choose JPEG, PNG, or WebP.")
        }
        return extension
    }
}

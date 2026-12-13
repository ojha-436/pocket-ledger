package in.prince.expensetracker.ai

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.Contents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Stores a user-selected LiteRT-LM model privately and runs prompts fully on-device. */
class LocalModelManager(context: Context) {
    private val app = context.applicationContext
    private val modelFile = File(app.filesDir, "models/selected-model.litertlm")
    val isInstalled: Boolean get() = modelFile.isFile && modelFile.length() > 0

    suspend fun install(uri: Uri): Long = withContext(Dispatchers.IO) {
        val name = app.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && index >= 0) cursor.getString(index) else ""
        }.orEmpty()
        require(name.endsWith(".litertlm", true)) { "Choose a LiteRT-LM model file ending in .litertlm." }
        val temporary = File(modelFile.parentFile, "model-download.tmp")
        modelFile.parentFile?.mkdirs()
        app.contentResolver.openInputStream(uri)?.use { input -> temporary.outputStream().use(input::copyTo) }
            ?: error("Could not open the selected model file")
        if (temporary.length() == 0L) {
            temporary.delete()
            error("The selected model file is empty")
        }
        if (!temporary.renameTo(modelFile)) {
            temporary.copyTo(modelFile, overwrite = true)
            temporary.delete()
        }
        modelFile.length()
    }

    suspend fun remove() = withContext(Dispatchers.IO) { modelFile.delete(); Unit }

    suspend fun summarize(prompt: String): String = withContext(Dispatchers.IO) {
        check(isInstalled) { "Select a LiteRT-LM .litertlm model file first." }
        Engine(EngineConfig(modelPath = modelFile.absolutePath, cacheDir = app.cacheDir.absolutePath)).use { engine ->
            engine.initialize()
            engine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(
                        "You explain a personal expense report. Use only the supplied computed figures. " +
                            "Do not invent amounts or change arithmetic. Give concise, practical suggestions. " +
                            "State that all budget suggestions are optional."
                    )
                )
            ).use { conversation ->
                val response: Message = conversation.sendMessage(prompt)
                response.text.ifBlank { "The local model returned an empty summary. Try again." }
            }
        }
    }
}

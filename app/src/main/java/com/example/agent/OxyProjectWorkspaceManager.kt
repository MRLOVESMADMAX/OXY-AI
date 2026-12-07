package com.example.agent

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID

private const val TAG = "OxyProjectWorkspace"
private const val PROJECTS_ROOT_DIR = "oxy_projects"
private const val PROJECT_META_FILE = ".oxy-project.json"
private const val MAX_FILE_BYTES = 256 * 1024

data class OxyProjectFile(
    val relativePath: String,
    val content: String,
    val language: String,
    val sizeBytes: Long,
    val lineCount: Int,
    val lastModifiedMs: Long
)

data class OxyProjectFolder(
    val id: String,
    val name: String,
    val description: String = "",
    val linkedConversationId: String? = null,
    val entryFile: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val files: List<OxyProjectFile> = emptyList()
) {
    val folderDisplayName: String
        get() = "$PROJECTS_ROOT_DIR/$id"

    val hasWebPreview: Boolean
        get() = files.any {
            val lower = it.relativePath.lowercase(Locale.ROOT)
            lower.endsWith(".html") || lower.endsWith(".htm") || lower.endsWith(".svg")
        }
}

data class ParsedProjectFileAction(
    val relativePath: String,
    val language: String,
    val content: String,
    val isPatch: Boolean = false,
    val patchBlock: CodePatchBlock? = null
)

data class ProjectSaveSummary(
    val projectId: String,
    val projectName: String,
    val savedFiles: List<String>,
    val patchedFiles: List<String>,
    val previousFileContents: Map<String, String?>
) {
    val totalTouched: Int get() = savedFiles.size + patchedFiles.size
}

/**
 * Manages real on-device project folders inside app-private storage (`filesDir/oxy_projects/<id>/`).
 * Lets OXY create folders, persist multi-file codebases, read only the relevant files back into its
 * compact KV window (so small 1B–3B models never have to "remember" everything in chat history),
 * apply targeted edits or full file rewrites, bundle multi-file HTML/CSS/JS for Live Preview,
 * and undo AI edits cleanly.
 */
class OxyProjectWorkspaceManager(
    private val projectsRootDir: File
) {
    constructor(context: Context) : this(File(context.filesDir, PROJECTS_ROOT_DIR))

    init {
        if (!projectsRootDir.exists()) {
            projectsRootDir.mkdirs()
        }
    }

    suspend fun listProjects(): List<OxyProjectFolder> = withContext(Dispatchers.IO) {
        if (!projectsRootDir.exists()) return@withContext emptyList()
        projectsRootDir.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.mapNotNull { dir -> loadProjectFromDir(dir) }
            ?.sortedByDescending { it.updatedAtMs }
            .orEmpty()
    }

    suspend fun getProject(projectId: String): OxyProjectFolder? = withContext(Dispatchers.IO) {
        val dir = resolveProjectDir(projectId) ?: return@withContext null
        if (!dir.exists() || !dir.isDirectory) return@withContext null
        loadProjectFromDir(dir)
    }

    suspend fun findProjectForConversation(conversationId: String): OxyProjectFolder? = withContext(Dispatchers.IO) {
        if (conversationId.isBlank()) return@withContext null
        listProjects().firstOrNull { it.linkedConversationId == conversationId }
    }

    suspend fun createProject(
        name: String,
        description: String = "",
        linkedConversationId: String? = null,
        initialFiles: Map<String, String> = emptyMap()
    ): OxyProjectFolder = withContext(Dispatchers.IO) {
        val cleanName = name.trim().ifBlank { "Untitled Project" }.take(64)
        val slug = slugifyFolderName(cleanName)
        val uniqueId = "${slug}_${UUID.randomUUID().toString().take(6)}"
        val dir = File(projectsRootDir, uniqueId)
        dir.mkdirs()

        val now = System.currentTimeMillis()
        var firstEntry = ""
        initialFiles.forEach { (rawPath, content) ->
            val safePath = sanitizeRelativeFilePath(rawPath) ?: return@forEach
            val target = resolveSafeFileInProject(dir, safePath) ?: return@forEach
            target.parentFile?.mkdirs()
            target.writeText(content)
            if (firstEntry.isBlank() || safePath.equals("index.html", ignoreCase = true)) {
                firstEntry = safePath
            }
        }

        writeMeta(
            dir = dir,
            id = uniqueId,
            name = cleanName,
            description = description.trim().take(240),
            linkedConversationId = linkedConversationId,
            entryFile = firstEntry,
            createdAtMs = now,
            updatedAtMs = now
        )
        loadProjectFromDir(dir) ?: OxyProjectFolder(
            id = uniqueId,
            name = cleanName,
            description = description,
            linkedConversationId = linkedConversationId,
            entryFile = firstEntry,
            createdAtMs = now,
            updatedAtMs = now
        )
    }

    suspend fun linkProjectToConversation(projectId: String, conversationId: String?): OxyProjectFolder? =
        withContext(Dispatchers.IO) {
            val dir = resolveProjectDir(projectId) ?: return@withContext null
            val existing = loadProjectFromDir(dir) ?: return@withContext null
            writeMeta(
                dir = dir,
                id = existing.id,
                name = existing.name,
                description = existing.description,
                linkedConversationId = conversationId,
                entryFile = existing.entryFile,
                createdAtMs = existing.createdAtMs,
                updatedAtMs = System.currentTimeMillis()
            )
            loadProjectFromDir(dir)
        }

    suspend fun renameProject(projectId: String, newName: String): OxyProjectFolder? = withContext(Dispatchers.IO) {
        val clean = newName.trim().take(64)
        if (clean.isBlank()) return@withContext getProject(projectId)
        val dir = resolveProjectDir(projectId) ?: return@withContext null
        val existing = loadProjectFromDir(dir) ?: return@withContext null
        writeMeta(
            dir = dir,
            id = existing.id,
            name = clean,
            description = existing.description,
            linkedConversationId = existing.linkedConversationId,
            entryFile = existing.entryFile,
            createdAtMs = existing.createdAtMs,
            updatedAtMs = System.currentTimeMillis()
        )
        loadProjectFromDir(dir)
    }

    suspend fun deleteProject(projectId: String): Boolean = withContext(Dispatchers.IO) {
        val dir = resolveProjectDir(projectId) ?: return@withContext false
        if (!dir.exists()) return@withContext false
        dir.deleteRecursively()
    }

    suspend fun saveFile(
        projectId: String,
        relativePath: String,
        content: String
    ): OxyProjectFolder? = withContext(Dispatchers.IO) {
        val safePath = sanitizeRelativeFilePath(relativePath) ?: return@withContext null
        val dir = resolveProjectDir(projectId) ?: return@withContext null
        val existing = loadProjectFromDir(dir) ?: return@withContext null
        val target = resolveSafeFileInProject(dir, safePath) ?: return@withContext null
        target.parentFile?.mkdirs()
        target.writeText(content.take(MAX_FILE_BYTES))

        val nextEntry = when {
            safePath.equals("index.html", ignoreCase = true) -> safePath
            existing.entryFile.isBlank() -> safePath
            else -> existing.entryFile
        }
        writeMeta(
            dir = dir,
            id = existing.id,
            name = existing.name,
            description = existing.description,
            linkedConversationId = existing.linkedConversationId,
            entryFile = nextEntry,
            createdAtMs = existing.createdAtMs,
            updatedAtMs = System.currentTimeMillis()
        )
        loadProjectFromDir(dir)
    }

    suspend fun deleteFile(projectId: String, relativePath: String): OxyProjectFolder? = withContext(Dispatchers.IO) {
        val safePath = sanitizeRelativeFilePath(relativePath) ?: return@withContext null
        val dir = resolveProjectDir(projectId) ?: return@withContext null
        val existing = loadProjectFromDir(dir) ?: return@withContext null
        val target = resolveSafeFileInProject(dir, safePath) ?: return@withContext null
        if (target.exists() && target.isFile) {
            target.delete()
        }
        val remaining = scanProjectFiles(dir)
        val nextEntry = if (existing.entryFile == safePath) {
            remaining.firstOrNull { it.relativePath.equals("index.html", ignoreCase = true) }?.relativePath
                ?: remaining.firstOrNull()?.relativePath.orEmpty()
        } else {
            existing.entryFile
        }
        writeMeta(
            dir = dir,
            id = existing.id,
            name = existing.name,
            description = existing.description,
            linkedConversationId = existing.linkedConversationId,
            entryFile = nextEntry,
            createdAtMs = existing.createdAtMs,
            updatedAtMs = System.currentTimeMillis()
        )
        loadProjectFromDir(dir)
    }

    /**
     * Applies parsed file creations, full file updates, and targeted `oxy-patch` edits from an AI response
     * directly onto disk inside the project folder, returning previous contents for 1-tap Undo.
     */
    suspend fun applyActionsToProject(
        projectId: String,
        actions: List<ParsedProjectFileAction>
    ): ProjectSaveSummary? = withContext(Dispatchers.IO) {
        if (actions.isEmpty()) return@withContext null
        val dir = resolveProjectDir(projectId) ?: return@withContext null
        val existing = loadProjectFromDir(dir) ?: return@withContext null

        val savedFiles = mutableListOf<String>()
        val patchedFiles = mutableListOf<String>()
        val previousSnapshots = linkedMapOf<String, String?>()
        var nextEntry = existing.entryFile

        for (action in actions) {
            val safePath = sanitizeRelativeFilePath(action.relativePath) ?: continue
            val target = resolveSafeFileInProject(dir, safePath) ?: continue

            if (action.isPatch && action.patchBlock != null) {
                if (!target.exists() || !target.isFile) continue
                val currentText = target.readText()
                val patched = OxyDiffPatchEngine.applyPatchToCode(currentText, action.patchBlock) ?: continue
                if (!previousSnapshots.containsKey(safePath)) {
                    previousSnapshots[safePath] = currentText
                }
                val finalContent = if (safePath.endsWith(".html", ignoreCase = true)) {
                    OxyCodeStudioEngine.repairHtmlDocument(patched)
                } else {
                    patched
                }
                target.writeText(finalContent.take(MAX_FILE_BYTES))
                if (safePath !in patchedFiles) patchedFiles.add(safePath)
            } else {
                val prev = if (target.exists() && target.isFile) target.readText() else null
                if (!previousSnapshots.containsKey(safePath)) {
                    previousSnapshots[safePath] = prev
                }
                target.parentFile?.mkdirs()
                val cleaned = if (safePath.endsWith(".html", ignoreCase = true)) {
                    OxyCodeStudioEngine.repairHtmlDocument(action.content)
                } else {
                    action.content
                }
                target.writeText(cleaned.take(MAX_FILE_BYTES))
                if (safePath !in savedFiles) savedFiles.add(safePath)
                if (safePath.equals("index.html", ignoreCase = true) || nextEntry.isBlank()) {
                    nextEntry = safePath
                }
            }
        }

        if (savedFiles.isEmpty() && patchedFiles.isEmpty()) return@withContext null

        writeMeta(
            dir = dir,
            id = existing.id,
            name = existing.name,
            description = existing.description,
            linkedConversationId = existing.linkedConversationId,
            entryFile = nextEntry,
            createdAtMs = existing.createdAtMs,
            updatedAtMs = System.currentTimeMillis()
        )
        ProjectSaveSummary(
            projectId = existing.id,
            projectName = existing.name,
            savedFiles = savedFiles,
            patchedFiles = patchedFiles,
            previousFileContents = previousSnapshots
        )
    }

    suspend fun restoreSnapshots(
        projectId: String,
        previousContents: Map<String, String?>
    ): OxyProjectFolder? = withContext(Dispatchers.IO) {
        val dir = resolveProjectDir(projectId) ?: return@withContext null
        val existing = loadProjectFromDir(dir) ?: return@withContext null
        previousContents.forEach { (relPath, oldContent) ->
            val safePath = sanitizeRelativeFilePath(relPath) ?: return@forEach
            val target = resolveSafeFileInProject(dir, safePath) ?: return@forEach
            if (oldContent == null) {
                if (target.exists()) target.delete()
            } else {
                target.parentFile?.mkdirs()
                target.writeText(oldContent)
            }
        }
        writeMeta(
            dir = dir,
            id = existing.id,
            name = existing.name,
            description = existing.description,
            linkedConversationId = existing.linkedConversationId,
            entryFile = existing.entryFile,
            createdAtMs = existing.createdAtMs,
            updatedAtMs = System.currentTimeMillis()
        )
        loadProjectFromDir(dir)
    }

    /**
     * Bundles a multi-file web project (e.g., `index.html` + `styles.css` + `app.js` saved in the
     * same project folder) into one self-contained HTML string for offline Live Preview.
     */
    fun buildBundledProjectHtml(project: OxyProjectFolder): String? {
        val htmlFile = project.files.firstOrNull { it.relativePath.equals("index.html", ignoreCase = true) }
            ?: project.files.firstOrNull { it.relativePath.endsWith(".html", ignoreCase = true) || it.relativePath.endsWith(".htm", ignoreCase = true) }
            ?: project.files.firstOrNull { it.relativePath.endsWith(".svg", ignoreCase = true) }
            ?: return null

        var html = htmlFile.content
        val cssFiles = project.files.filter { it.relativePath.endsWith(".css", ignoreCase = true) }
        val jsFiles = project.files.filter {
            it.relativePath.endsWith(".js", ignoreCase = true) || it.relativePath.endsWith(".mjs", ignoreCase = true)
        }

        val inlinedCss = mutableListOf<String>()
        cssFiles.forEach { css ->
            val fileName = css.relativePath.substringAfterLast('/')
            val linkRegex = Regex(
                """<link[^>]+href=["'](?:\./)?(?:[^"']*/)?${Regex.escape(fileName)}["'][^>]*>""",
                RegexOption.IGNORE_CASE
            )
            if (linkRegex.containsMatchIn(html)) {
                html = html.replace(linkRegex) { "<style>\n${css.content}\n</style>" }
                inlinedCss.add(css.relativePath)
            }
        }
        val extraCss = cssFiles.filter { it.relativePath !in inlinedCss }
        if (extraCss.isNotEmpty()) {
            val cssBlock = extraCss.joinToString("\n") { "<style>\n${it.content}\n</style>" }
            html = if (html.contains("</head>", ignoreCase = true)) {
                html.replaceFirst(Regex("</head>", RegexOption.IGNORE_CASE), "$cssBlock\n</head>")
            } else {
                "$cssBlock\n$html"
            }
        }

        val inlinedJs = mutableListOf<String>()
        jsFiles.forEach { js ->
            val fileName = js.relativePath.substringAfterLast('/')
            val scriptRegex = Regex(
                """<script[^>]+src=["'](?:\./)?(?:[^"']*/)?${Regex.escape(fileName)}["'][^>]*>\s*</script>""",
                RegexOption.IGNORE_CASE
            )
            if (scriptRegex.containsMatchIn(html)) {
                html = html.replace(scriptRegex) { "<script>\n${js.content}\n</script>" }
                inlinedJs.add(js.relativePath)
            }
        }
        val extraJs = jsFiles.filter { it.relativePath !in inlinedJs }
        if (extraJs.isNotEmpty()) {
            val jsBlock = extraJs.joinToString("\n") { "<script>\n${it.content}\n</script>" }
            html = if (html.contains("</body>", ignoreCase = true)) {
                html.replaceFirst(Regex("</body>", RegexOption.IGNORE_CASE), "$jsBlock\n</body>")
            } else {
                "$html\n$jsBlock"
            }
        }

        return OxyCodeStudioEngine.repairHtmlDocument(html)
    }

    fun exportProjectAsBundleText(project: OxyProjectFolder): String = buildString {
        appendLine("# OXY Project: ${project.name}")
        appendLine("Folder: ${project.folderDisplayName}")
        appendLine("Files: ${project.files.size}")
        appendLine()
        project.files.forEach { file ->
            appendLine("## FILE: ${file.relativePath}")
            appendLine("```${file.language} file=\"${file.relativePath}\"")
            appendLine(file.content.trimEnd())
            appendLine("```")
            appendLine()
        }
    }.trim()

    private fun resolveProjectDir(projectId: String): File? {
        val cleanId = projectId.trim()
        if (cleanId.isBlank() || cleanId.contains("/") || cleanId.contains("\\") || cleanId.contains("..")) {
            return null
        }
        val dir = File(projectsRootDir, cleanId)
        val rootCanonical = projectsRootDir.canonicalPath
        val dirCanonical = dir.canonicalPath
        return if (dirCanonical.startsWith("$rootCanonical${File.separator}")) dir else null
    }

    private fun resolveSafeFileInProject(projectDir: File, safeRelPath: String): File? {
        val target = File(projectDir, safeRelPath)
        val dirCanonical = projectDir.canonicalPath
        val targetCanonical = target.canonicalPath
        return if (targetCanonical.startsWith("$dirCanonical${File.separator}")) target else null
    }

    private fun loadProjectFromDir(dir: File): OxyProjectFolder? {
        return runCatching {
            val metaFile = File(dir, PROJECT_META_FILE)
            val json = if (metaFile.exists()) JSONObject(metaFile.readText()) else JSONObject()
            val files = scanProjectFiles(dir)
            val id = json.optString("id").ifBlank { dir.name }
            val name = json.optString("name").ifBlank { dir.name.replace('_', ' ') }
            val entry = json.optString("entryFile").ifBlank {
                files.firstOrNull { it.relativePath.equals("index.html", ignoreCase = true) }?.relativePath
                    ?: files.firstOrNull()?.relativePath.orEmpty()
            }
            OxyProjectFolder(
                id = id,
                name = name,
                description = json.optString("description"),
                linkedConversationId = json.optString("linkedConversationId").takeIf { it.isNotBlank() },
                entryFile = entry,
                createdAtMs = json.optLong("createdAtMs", dir.lastModified()),
                updatedAtMs = json.optLong("updatedAtMs", dir.lastModified()),
                files = files
            )
        }.onFailure { err ->
            Log.w(TAG, "Failed reading project dir ${dir.name}: ${err.message}")
        }.getOrNull()
    }

    private fun scanProjectFiles(dir: File): List<OxyProjectFile> {
        val results = mutableListOf<OxyProjectFile>()
        fun walk(current: File, prefix: String) {
            current.listFiles()?.sortedBy { it.name.lowercase(Locale.ROOT) }?.forEach { entry ->
                if (entry.name.startsWith(".")) return@forEach
                val rel = if (prefix.isEmpty()) entry.name else "$prefix/${entry.name}"
                if (entry.isDirectory) {
                    walk(entry, rel)
                } else if (entry.isFile && entry.length() <= MAX_FILE_BYTES) {
                    val text = runCatching { entry.readText() }.getOrDefault("")
                    results.add(
                        OxyProjectFile(
                            relativePath = rel,
                            content = text,
                            language = inferLanguageFromPath(rel),
                            sizeBytes = entry.length(),
                            lineCount = if (text.isEmpty()) 0 else text.lines().size,
                            lastModifiedMs = entry.lastModified()
                        )
                    )
                }
            }
        }
        walk(dir, "")
        return results
    }

    private fun writeMeta(
        dir: File,
        id: String,
        name: String,
        description: String,
        linkedConversationId: String?,
        entryFile: String,
        createdAtMs: Long,
        updatedAtMs: Long
    ) {
        val obj = JSONObject().apply {
            put("id", id)
            put("name", name)
            put("description", description)
            put("linkedConversationId", linkedConversationId.orEmpty())
            put("entryFile", entryFile)
            put("createdAtMs", createdAtMs)
            put("updatedAtMs", updatedAtMs)
        }
        File(dir, PROJECT_META_FILE).writeText(obj.toString(2))
    }

    companion object {
        private val PROJECT_BUILD_VERBS = listOf(
            "build", "create", "make", "develop", "design", "write", "generate", "code", "banao", "bana"
        )
        private val PROJECT_NOUNS = listOf(
            "project", "app", "webapp", "web app", "website", "webpage", "calculator", "game", "todo",
            "to-do", "timer", "pomodoro", "stopwatch", "dashboard", "portfolio", "landing page",
            "tracker", "converter", "notes app", "quiz", "snake", "tic tac toe", "pong", "script",
            "folder", "workspace"
        )

        /**
         * Sanitizes any relative file path to prevent path traversal (`..`), absolute paths,
         * hidden dot-files, or OS-illegal characters.
         */
        fun sanitizeRelativeFilePath(rawPath: String): String? {
            val cleaned = rawPath
                .trim()
                .removeSurrounding("\"")
                .removeSurrounding("'")
                .removeSurrounding("`")
                .replace('\\', '/')
                .trimStart('/')
                .removePrefix("./")
            if (cleaned.isBlank() || cleaned.length > 120) return null
            val segments = cleaned.split('/').filter { it.isNotBlank() }
            if (segments.isEmpty() || segments.size > 5) return null
            val safeSegments = segments.map { seg ->
                if (seg == "." || seg == ".." || seg.startsWith(".")) return null
                val valid = seg.replace(Regex("""[^A-Za-z0-9._\-]"""), "")
                if (valid.isBlank() || valid.startsWith(".")) return null
                valid
            }
            return safeSegments.joinToString("/")
        }

        fun slugifyFolderName(name: String): String {
            val slug = name.lowercase(Locale.ROOT)
                .replace(Regex("""[^a-z0-9]+"""), "_")
                .trim('_')
                .take(28)
            return slug.ifBlank { "project" }
        }

        fun inferLanguageFromPath(relativePath: String): String {
            return when (relativePath.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
                "html", "htm" -> "html"
                "css" -> "css"
                "js", "mjs" -> "javascript"
                "ts", "tsx" -> "typescript"
                "kt", "kts" -> "kotlin"
                "java" -> "java"
                "py" -> "python"
                "json" -> "json"
                "xml", "svg" -> "xml"
                "md" -> "markdown"
                "sql" -> "sql"
                "sh" -> "bash"
                "cpp", "cc", "h" -> "cpp"
                else -> "text"
            }
        }

        fun defaultFileNameForLanguage(language: String, existingFiles: List<OxyProjectFile>): String {
            val lower = language.lowercase(Locale.ROOT).trim()
            val candidate = when (lower) {
                "html", "htm" -> "index.html"
                "css" -> "styles.css"
                "js", "javascript" -> "app.js"
                "ts", "typescript" -> "app.ts"
                "kt", "kotlin" -> "Main.kt"
                "py", "python" -> "main.py"
                "java" -> "Main.java"
                "json" -> "data.json"
                "sql" -> "schema.sql"
                "md", "markdown" -> "README.md"
                "svg" -> "graphic.svg"
                else -> "code.txt"
            }
            // If project already has a single file of this exact language, update it directly
            val matching = existingFiles.filter { it.language.equals(inferLanguageFromPath(candidate), ignoreCase = true) }
            if (matching.size == 1) return matching.first().relativePath
            if (existingFiles.any { it.relativePath.equals(candidate, ignoreCase = true) }) return candidate
            return candidate
        }

        fun shouldAutoCreateProjectForPrompt(prompt: String, generatedMarkdown: String): Boolean {
            if (OxyDiffPatchEngine.isSimpleGreetingOrAck(prompt)) return false
            if (OxyGeminiSideBrain.isIdentityQuestion(prompt)) return false
            if (!generatedMarkdown.contains("```")) return false
            val lower = prompt.lowercase(Locale.ROOT)
            val hasBuildVerb = OxyPromptUnderstanding.containsAnyWordOrPhrase(lower, PROJECT_BUILD_VERBS)
            val hasProjectNoun = OxyPromptUnderstanding.containsAnyWordOrPhrase(lower, PROJECT_NOUNS)
            if (!hasBuildVerb || !hasProjectNoun) return false

            val actions = parseProjectFileActions(generatedMarkdown, existingFiles = emptyList())
            val substantialCode = actions.any { !it.isPatch && it.content.lines().size >= 6 }
            return substantialCode
        }

        fun suggestProjectNameFromPrompt(prompt: String): String {
            val cleaned = prompt
                .replace(Regex("""(?i)\b(please|plz|can\s+you|could\s+you|make|build|create|develop|design|write|generate|code|a|an|the|me|for\s+me|in\s+html|in\s+css|in\s+js|single\s+file|with\s+modern|responsive|project|folder|workspace)\b"""), " ")
                .replace(Regex("""[^A-Za-z0-9\s\-]"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            val words = cleaned.split(' ').filter { it.length >= 2 }.take(4)
            if (words.isEmpty()) return "OXY Project"
            return words.joinToString(" ") { w ->
                w.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString() }
            }.take(42)
        }

        /**
         * Builds a compact, KV-budget-aware project context directly from saved files on disk.
         * Always lists the full folder tree, then injects ONLY the most relevant files for the
         * user's current request so small 1B–3B models stay fast and accurate without remembering history.
         */
        fun buildCompactProjectContext(
            project: OxyProjectFolder,
            userPrompt: String,
            focusedFilePath: String? = null,
            maxChars: Int = 4800
        ): String {
            if (project.files.isEmpty()) {
                return buildString {
                    appendLine("ACTIVE PROJECT WORKSPACE: ${project.name} (folder: ${project.folderDisplayName})")
                    appendLine("Current files: (empty folder — ready for new files)")
                    append("To create/save files into this project folder, put `file=\"filename.ext\"` right after the opening fence, e.g. ```html file=\"index.html\".")
                }
            }

            val lowerPrompt = userPrompt.lowercase(Locale.ROOT)
            val promptTokens = lowerPrompt.split(Regex("""[^a-z0-9_.]+""")).filter { it.length >= 3 }.toSet()

            val scoredFiles = project.files.map { file ->
                var score = 0
                val lowerPath = file.relativePath.lowercase(Locale.ROOT)
                val fileName = lowerPath.substringAfterLast('/')
                if (focusedFilePath != null && file.relativePath.equals(focusedFilePath, ignoreCase = true)) {
                    score += 100
                }
                if (lowerPrompt.contains(lowerPath) || lowerPrompt.contains(fileName)) {
                    score += 80
                }
                if (lowerPrompt.contains("css") || lowerPrompt.contains("style") || lowerPrompt.contains("color") || lowerPrompt.contains("theme") || lowerPrompt.contains("design") || lowerPrompt.contains("ui")) {
                    if (lowerPath.endsWith(".css") || lowerPath.endsWith(".html")) score += 35
                }
                if (lowerPrompt.contains("js") || lowerPrompt.contains("javascript") || lowerPrompt.contains("logic") || lowerPrompt.contains("bug") || lowerPrompt.contains("error") || lowerPrompt.contains("button") || lowerPrompt.contains("click") || lowerPrompt.contains("function")) {
                    if (lowerPath.endsWith(".js") || lowerPath.endsWith(".html")) score += 35
                }
                if (file.relativePath.equals(project.entryFile, ignoreCase = true) || fileName == "index.html") {
                    score += 20
                }
                val contentLower = file.content.lowercase(Locale.ROOT)
                promptTokens.forEach { tok ->
                    if (tok in lowerPath) score += 25
                    else if (tok.length >= 4 && contentLower.contains(tok)) score += 6
                }
                file to score
            }.sortedWith(compareByDescending<Pair<OxyProjectFile, Int>> { it.second }.thenByDescending { it.first.lastModifiedMs })

            return buildString {
                appendLine("ACTIVE PROJECT WORKSPACE: ${project.name} (folder: ${project.folderDisplayName})")
                appendLine("Saved folder files:")
                project.files.forEach { f ->
                    appendLine("- ${f.relativePath} (${f.lineCount} lines, ${f.language})")
                }
                appendLine()
                appendLine("Edit instructions: Output ONLY the complete updated or newly created file(s) using standard code fences with `file=\"path\"` on the opening fence, e.g. ```html file=\"index.html\" followed by the full runnable code. NEVER output empty fences or placeholder SEARCH/REPLACE stubs. Unchanged files remain saved in the folder automatically.")
                appendLine()

                var used = length
                val maxFilesToInline = 3
                var inlined = 0
                for ((file, _) in scoredFiles) {
                    if (inlined >= maxFilesToInline) break
                    val remaining = maxChars - used
                    if (remaining < 260) break
                    val header = "=== FILE: ${file.relativePath} ===\n"
                    val allowedBody = (remaining - header.length - 48).coerceAtLeast(180)
                    val body = if (file.content.length > allowedBody) {
                        file.content.take(allowedBody) + "\n/* ...truncated for KV fit... */"
                    } else {
                        file.content
                    }
                    append(header)
                    appendLine(body)
                    appendLine()
                    used = length
                    inlined++
                }
            }.trim()
        }

        /**
         * Parses AI-emitted code blocks and `oxy-patch` blocks into concrete file save/patch actions.
         * Supports:
         * 1. Explicit fence header: ```html file="index.html" or ```javascript path="src/app.js" or ```js app.js
         * 2. Leading comment tag on line 1 inside the block: `// file: app.js`, `<!-- file: index.html -->`, `# file: main.py`
         * 3. Explicit `oxy-patch` block with `file="..."` header (or inferred target file if only 1 file exists)
         * 4. Automatic language-to-file fallback for active project workflows when small LLMs omit `file="..."`
         */
        fun parseProjectFileActions(
            markdown: String,
            existingFiles: List<OxyProjectFile>,
            focusedFilePath: String? = null
        ): List<ParsedProjectFileAction> {
            val actions = mutableListOf<ParsedProjectFileAction>()
            val fenceRegex = Regex("""```([^\r\n]*)\r?\n([\s\S]*?)```""")

            for (match in fenceRegex.findAll(markdown)) {
                val header = match.groupValues[1].trim()
                val rawBody = match.groupValues[2].trimEnd()
                if (rawBody.isBlank()) continue

                val langToken = header.substringBefore(' ').trim().lowercase(Locale.ROOT)
                val headerPath = extractFilePathFromFenceHeader(header)

                if (langToken == "oxy-patch" || langToken == "patch" || rawBody.contains("<<<<<<< SEARCH")) {
                    // Ignore malformed/stub oxy-patch fences like ```oxy-patch file="index.html" SEARCH/REPLACE\n```
                    if (!rawBody.contains("<<<<<<< SEARCH") || !rawBody.contains(">>>>>>> REPLACE")) {
                        continue
                    }
                    val patches = OxyDiffPatchEngine.parsePatchBlocks("```oxy-patch\n$rawBody\n```")
                    val targetPath = headerPath
                        ?: extractFilePathFromFirstLine(rawBody).first
                        ?: focusedFilePath
                        ?: existingFiles.firstOrNull { it.relativePath.equals("index.html", ignoreCase = true) }?.relativePath
                        ?: existingFiles.singleOrNull()?.relativePath
                    if (targetPath != null && patches.isNotEmpty()) {
                        patches.forEach { patch ->
                            actions.add(
                                ParsedProjectFileAction(
                                    relativePath = targetPath,
                                    language = inferLanguageFromPath(targetPath),
                                    content = "",
                                    isPatch = true,
                                    patchBlock = patch
                                )
                            )
                        }
                    }
                    continue
                }

                // Skip tiny non-code prose/shell output fences unless explicitly annotated with file="..."
                val (firstLinePath, cleanedBody) = extractFilePathFromFirstLine(rawBody)
                val explicitPath = headerPath ?: firstLinePath
                if (explicitPath == null && langToken in setOf("bash", "sh", "shell", "console", "txt", "text", "output", "")) {
                    continue
                }

                val resolvedPath = explicitPath
                    ?: focusedFilePath?.takeIf {
                        langToken.isBlank() || inferLanguageFromPath(it).equals(normalizeLanguageAlias(langToken), ignoreCase = true)
                    }
                    ?: defaultFileNameForLanguage(
                        language = if (langToken.isBlank() && cleanedBody.trimStart().startsWith("<")) "html" else langToken,
                        existingFiles = existingFiles
                    )

                val safePath = sanitizeRelativeFilePath(resolvedPath) ?: continue
                actions.add(
                    ParsedProjectFileAction(
                        relativePath = safePath,
                        language = inferLanguageFromPath(safePath),
                        content = cleanedBody,
                        isPatch = false
                    )
                )
            }

            return actions
        }

        private fun normalizeLanguageAlias(lang: String): String = when (lang.lowercase(Locale.ROOT)) {
            "js", "javascript" -> "javascript"
            "ts", "typescript" -> "typescript"
            "py", "python" -> "python"
            "kt", "kotlin" -> "kotlin"
            "htm", "html" -> "html"
            else -> lang.lowercase(Locale.ROOT)
        }

        private fun extractFilePathFromFenceHeader(header: String): String? {
            if (header.isBlank()) return null
            val attrMatch = Regex("""(?:file|path|filename)\s*=\s*["']?([^"'\s]+)["']?""", RegexOption.IGNORE_CASE)
                .find(header)
            if (attrMatch != null) {
                return sanitizeRelativeFilePath(attrMatch.groupValues[1])
            }
            // Handle shorthand like ```javascript app.js or ```html index.html
            val parts = header.split(Regex("""\s+""")).filter { it.isNotBlank() }
            if (parts.size >= 2) {
                val second = parts[1]
                if (second.contains('.') && !second.contains('=')) {
                    return sanitizeRelativeFilePath(second)
                }
            }
            // Handle bare filename as fence header like ```index.html
            if (parts.size == 1 && parts[0].contains('.')) {
                return sanitizeRelativeFilePath(parts[0])
            }
            return null
        }

        private fun extractFilePathFromFirstLine(body: String): Pair<String?, String> {
            val firstNewline = body.indexOf('\n')
            val firstLine = if (firstNewline >= 0) body.substring(0, firstNewline).trim() else body.trim()
            val commentMatch = Regex(
                """^(?://|#|/\*|<!--)\s*(?:file|filename|path)\s*:\s*([A-Za-z0-9._/\-]+)\s*(?:\*/|-->)?$""",
                RegexOption.IGNORE_CASE
            ).find(firstLine)
            if (commentMatch != null) {
                val parsed = sanitizeRelativeFilePath(commentMatch.groupValues[1])
                if (parsed != null) {
                    val rest = if (firstNewline >= 0) body.substring(firstNewline + 1) else ""
                    return parsed to rest
                }
            }
            return null to body
        }
    }
}

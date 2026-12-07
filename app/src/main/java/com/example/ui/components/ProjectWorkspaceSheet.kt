package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.agent.OxyProjectFile
import com.example.agent.OxyProjectFolder
import com.example.agent.OxyWebDevIdeaRecipe
import com.example.agent.OxyWebDevKnowledgeBase
import com.example.agent.ProjectSaveSummary
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.OxyPalette
import com.example.ui.theme.OxyTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectWorkspaceSheet(
    projects: List<OxyProjectFolder>,
    activeProject: OxyProjectFolder?,
    focusedFilePath: String?,
    lastUndoSummary: ProjectSaveSummary?,
    selectedUiThemeId: String = "obsidian_glass",
    onSelectUiTheme: (String) -> Unit = {},
    onBuildWebIdea: (OxyWebDevIdeaRecipe) -> Unit = {},
    onDismiss: () -> Unit,
    onSelectProject: (String?) -> Unit,
    onCreateProject: (name: String, description: String, template: String) -> Unit,
    onRenameProject: (projectId: String, newName: String) -> Unit,
    onDeleteProject: (projectId: String) -> Unit,
    onSaveFile: (projectId: String, relativePath: String, content: String) -> Unit,
    onDeleteFile: (projectId: String, relativePath: String) -> Unit,
    onUndoLastAiEdit: () -> Unit,
    onPreviewProject: (String) -> Unit,
    onExportProject: (String) -> Unit,
    onFocusFileAndAskAi: (projectId: String, relativePath: String?, prefillPrompt: String, sendImmediately: Boolean) -> Unit
) {
    val palette = OxyTheme.palette
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var selectedTab by remember { mutableStateOf(0) } // 0 = Folders, 1 = UI Ideas & Themes
    var editingFilePath by remember(activeProject?.id) { mutableStateOf<String?>(null) }
    var editorDraft by remember(activeProject?.id, editingFilePath) {
        mutableStateOf(
            activeProject?.files?.firstOrNull { it.relativePath == editingFilePath }?.content.orEmpty()
        )
    }

    var showCreateProjectDialog by remember { mutableStateOf(false) }
    var showCreateFileDialog by remember { mutableStateOf(false) }
    var showRenameProjectDialog by remember { mutableStateOf(false) }
    var pendingDeleteProject by remember { mutableStateOf<OxyProjectFolder?>(null) }

    val editingFile: OxyProjectFile? = remember(activeProject, editingFilePath) {
        activeProject?.files?.firstOrNull { it.relativePath == editingFilePath }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.sidebarBg,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.90f)
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (editingFile != null) {
                        IconButton(
                            onClick = { editingFilePath = null },
                            modifier = Modifier
                                .size(40.dp)
                                .testTag("workspace_editor_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back to project files",
                                tint = palette.textPrimary
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = editingFile.relativePath,
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${activeProject?.name.orEmpty()} • ${editingFile.language.uppercase()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = "Project Workspace",
                            tint = palette.geminiCyan,
                            modifier = Modifier.size(22.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Project Workspace",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = palette.textPrimary
                            )
                            Text(
                                text = "On-device folders OXY reads, edits & saves",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (editingFile != null && activeProject != null) {
                        val isDirty = editorDraft != editingFile.content
                        Button(
                            onClick = {
                                onSaveFile(activeProject.id, editingFile.relativePath, editorDraft)
                            },
                            enabled = isDirty,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accentCta,
                                contentColor = palette.onAccentCta
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.testTag("workspace_save_file_button")
                        ) {
                            Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Save", style = MaterialTheme.typography.labelMedium)
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                    } else {
                        IconButton(
                            onClick = { showCreateProjectDialog = true },
                            modifier = Modifier.testTag("workspace_new_project_icon_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CreateNewFolder,
                                contentDescription = "Create new project folder",
                                tint = palette.geminiCyan
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("close_project_workspace_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close Project Workspace",
                            tint = palette.textPrimary
                        )
                    }
                }
            }

            HorizontalDivider(color = palette.borderSubtle)

            if (editingFile != null && activeProject != null) {
                // Built-in monospace code editor view
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.surface)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.geminiBlue.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, palette.geminiBlue.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .clickable {
                                    if (editorDraft != editingFile.content) {
                                        onSaveFile(activeProject.id, editingFile.relativePath, editorDraft)
                                    }
                                    onFocusFileAndAskAi(
                                        activeProject.id,
                                        editingFile.relativePath,
                                        "Improve ${editingFile.relativePath} in this project: ",
                                        false
                                    )
                                }
                                .testTag("workspace_editor_ask_oxy_button")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = palette.geminiBlue,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Ask OXY to Edit File",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                    color = palette.textPrimary
                                )
                            }
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        if (activeProject.hasWebPreview) {
                            TextButton(
                                onClick = {
                                    if (editorDraft != editingFile.content) {
                                        onSaveFile(activeProject.id, editingFile.relativePath, editorDraft)
                                    }
                                    onPreviewProject(activeProject.id)
                                },
                                modifier = Modifier.testTag("workspace_editor_preview_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = palette.green,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("Preview", color = palette.green)
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .background(palette.codeBg)
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(14.dp)
                    ) {
                        BasicTextField(
                            value = editorDraft,
                            onValueChange = { editorDraft = it },
                            textStyle = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                                color = Color(0xFFE6EDF3)
                            ),
                            cursorBrush = SolidColor(palette.geminiCyan),
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("workspace_code_editor_field")
                        )
                    }
                }
            } else {
                // Workspace mode switcher: Folders vs Built-in UI Ideas & Themes
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selectedTab == 0) palette.geminiCyan.copy(alpha = 0.16f) else palette.surface,
                        border = BorderStroke(
                            1.dp,
                            if (selectedTab == 0) palette.geminiCyan.copy(alpha = 0.55f) else palette.borderSubtle
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { selectedTab = 0 }
                            .testTag("workspace_tab_folders")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(vertical = 9.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Folder,
                                contentDescription = null,
                                tint = if (selectedTab == 0) palette.geminiCyan else palette.textSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Folders (${projects.size})",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (selectedTab == 0) palette.textPrimary else palette.textSecondary
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selectedTab == 1) palette.geminiBlue.copy(alpha = 0.16f) else palette.surface,
                        border = BorderStroke(
                            1.dp,
                            if (selectedTab == 1) palette.geminiBlue.copy(alpha = 0.55f) else palette.borderSubtle
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { selectedTab = 1 }
                            .testTag("workspace_tab_ui_ideas")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(vertical = 9.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = if (selectedTab == 1) palette.geminiBlue else palette.textSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "UI Ideas & Themes",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (selectedTab == 1) palette.textPrimary else palette.textSecondary
                            )
                        }
                    }
                }

                if (selectedTab == 1) {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        item(key = "themes_header") {
                            Text(
                                text = "INBUILT WEB DEV UI THEMES",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = palette.textSecondary
                            )
                        }

                        item(key = "themes_row") {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                items(OxyWebDevKnowledgeBase.builtInThemes, key = { it.id }) { theme ->
                                    val isChosen = theme.id == selectedUiThemeId
                                    val accentColor = Color(android.graphics.Color.parseColor(theme.accentHex))
                                    val bgSwatch = Color(android.graphics.Color.parseColor(theme.bgHex))
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = if (isChosen) palette.surfaceHigh else palette.surface,
                                        border = BorderStroke(
                                            if (isChosen) 1.5.dp else 1.dp,
                                            if (isChosen) accentColor else palette.borderSubtle
                                        ),
                                        modifier = Modifier
                                            .width(178.dp)
                                            .clickable { onSelectUiTheme(theme.id) }
                                            .testTag("ui_theme_card_${theme.id}")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(16.dp)
                                                        .clip(CircleShape)
                                                        .background(bgSwatch)
                                                        .padding(3.dp)
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .clip(CircleShape)
                                                            .background(accentColor)
                                                    )
                                                }
                                                Text(
                                                    text = theme.name,
                                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                                    color = palette.textPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Text(
                                                text = theme.summary,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.textSecondary,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = if (isChosen) "Active Theme" else theme.badge,
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = if (isChosen) accentColor else palette.textTertiary
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        item(key = "ideas_header") {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "ONE-TAP WEB DEV BLUEPRINTS",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = palette.textSecondary
                            )
                        }

                        items(OxyWebDevKnowledgeBase.builtInIdeas, key = { it.id }) { idea ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = palette.surface,
                                border = BorderStroke(1.dp, palette.borderSubtle),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onSelectUiTheme(idea.recommendedThemeId)
                                        onBuildWebIdea(idea)
                                    }
                                    .testTag("web_idea_card_${idea.id}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = idea.title,
                                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = palette.textPrimary
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = palette.geminiCyan.copy(alpha = 0.14f)
                                            ) {
                                                Text(
                                                    text = idea.category,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = palette.geminiCyan,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = idea.summary,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.textSecondary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Rounded.PlayArrow,
                                        contentDescription = "Build ${idea.title}",
                                        tint = palette.geminiCyan,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }
                    }
                } else {
                // Project folder switcher row
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    item(key = "create_folder_pill") {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = palette.geminiCyan.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, palette.geminiCyan.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .clickable { showCreateProjectDialog = true }
                                .testTag("workspace_new_project_pill")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = null,
                                    tint = palette.geminiCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "New Folder",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                    color = palette.textPrimary
                                )
                            }
                        }
                    }

                    items(projects, key = { it.id }) { proj ->
                        val isSelected = proj.id == activeProject?.id
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = if (isSelected) palette.surfaceHigh else palette.surface,
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) palette.geminiBlue else palette.borderSubtle
                            ),
                            modifier = Modifier
                                .clickable { onSelectProject(proj.id) }
                                .testTag("workspace_project_pill_${proj.id}")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = if (isSelected) Icons.Rounded.FolderOpen else Icons.Rounded.Folder,
                                    contentDescription = null,
                                    tint = if (isSelected) palette.geminiBlue else palette.textSecondary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = proj.name,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                    ),
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "${proj.files.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textTertiary
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = palette.borderSubtle)

                if (activeProject == null) {
                    // Empty state
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(28.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = palette.surfaceHigh,
                            modifier = Modifier.size(64.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.CreateNewFolder,
                                    contentDescription = null,
                                    tint = palette.geminiCyan,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "No project folder selected",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.textPrimary
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Create a project folder (or ask OXY to build any app in chat). OXY saves every file into the folder and reads only the files it needs so it can keep improving your project without forgetting.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        Button(
                            onClick = { showCreateProjectDialog = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.accentCta,
                                contentColor = palette.onAccentCta
                            ),
                            shape = RoundedCornerShape(22.dp),
                            modifier = Modifier.testTag("workspace_empty_create_button")
                        ) {
                            Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Create Project Folder")
                        }
                    }
                } else {
                    // Active project details + files list
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Folder overview card
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.surface,
                            border = BorderStroke(1.dp, palette.borderSubtle),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = activeProject.name,
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = palette.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${activeProject.folderDisplayName} • ${activeProject.files.size} file(s)",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                            color = palette.textTertiary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = { showRenameProjectDialog = true },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Edit,
                                            contentDescription = "Rename project",
                                            tint = palette.textSecondary,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { onExportProject(activeProject.id) },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.IosShare,
                                            contentDescription = "Export project bundle",
                                            tint = palette.textSecondary,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { pendingDeleteProject = activeProject },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "Delete project folder",
                                            tint = palette.red,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (activeProject.hasWebPreview) {
                                        Button(
                                            onClick = { onPreviewProject(activeProject.id) },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = palette.green,
                                                contentColor = Color.White
                                            ),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("workspace_preview_project_button")
                                        ) {
                                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Live Preview", style = MaterialTheme.typography.labelMedium)
                                        }
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            val activeTheme = OxyWebDevKnowledgeBase.resolveTheme(selectedUiThemeId)
                                            val entryTarget = activeProject.entryFile.ifBlank { "index.html" }
                                            onFocusFileAndAskAi(
                                                activeProject.id,
                                                entryTarget,
                                                "Redesign and upgrade '$entryTarget' in '${activeProject.name}' using the ${activeTheme.name} UI design system with complete interactive features, clean layout, and zero bugs. Output the full updated file inside ```html file=\"$entryTarget\".",
                                                true
                                            )
                                        },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.dp, palette.geminiBlue.copy(alpha = 0.55f)),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("workspace_improve_with_oxy_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.AutoAwesome,
                                            contentDescription = null,
                                            tint = palette.geminiBlue,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text(
                                            text = "Improve with OXY",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.textPrimary
                                        )
                                    }
                                }

                                if (lastUndoSummary != null && lastUndoSummary.projectId == activeProject.id) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = palette.amber.copy(alpha = 0.14f),
                                        border = BorderStroke(1.dp, palette.amber.copy(alpha = 0.4f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onUndoLastAiEdit() }
                                            .testTag("workspace_undo_ai_edit_button")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.Undo,
                                                contentDescription = null,
                                                tint = palette.amber,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "Undo last AI save (${(lastUndoSummary.savedFiles + lastUndoSummary.patchedFiles).distinct().joinToString(", ")})",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Files section header
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Saved Project Files",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                color = palette.textSecondary
                            )
                            TextButton(
                                onClick = { showCreateFileDialog = true },
                                modifier = Modifier.testTag("workspace_add_file_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = null,
                                    tint = palette.geminiCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("New File", color = palette.geminiCyan)
                            }
                        }

                        if (activeProject.files.isEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = palette.surface,
                                border = BorderStroke(1.dp, palette.borderSubtle),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "This folder is empty",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = palette.textPrimary
                                    )
                                    Text(
                                        text = "Add a file manually or ask OXY in chat to generate files directly into this folder.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textSecondary
                                    )
                                }
                            }
                        } else {
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                items(activeProject.files, key = { it.relativePath }) { file ->
                                    val isFocused = file.relativePath == focusedFilePath
                                    ProjectFileRow(
                                        file = file,
                                        isFocused = isFocused,
                                        palette = palette,
                                        onOpenEditor = {
                                            editingFilePath = file.relativePath
                                            editorDraft = file.content
                                        },
                                        onAskAiToEdit = {
                                            onFocusFileAndAskAi(
                                                activeProject.id,
                                                file.relativePath,
                                                "Update ${file.relativePath}: ",
                                                false
                                            )
                                        },
                                        onDelete = { onDeleteFile(activeProject.id, file.relativePath) }
                                    )
                                }
                            }
                        }

                        // Detach project option at bottom
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(
                                onClick = {
                                    onSelectProject(null)
                                    onDismiss()
                                },
                                modifier = Modifier.testTag("workspace_detach_project_button")
                            ) {
                                Text("Detach folder from chat", color = palette.textSecondary)
                            }
                        }
                    }
                }
                }
            }
        }
    }

    if (showCreateProjectDialog) {
        var nameInput by remember { mutableStateOf("") }
        var selectedTemplate by remember { mutableStateOf("web") }
        AlertDialog(
            onDismissRequest = { showCreateProjectDialog = false },
            containerColor = palette.sidebarBg,
            title = { Text("New Project Folder", color = palette.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it.take(48) },
                        label = { Text("Folder Name") },
                        placeholder = { Text("e.g. Scientific Calculator") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_project_name_input")
                    )
                    Text(
                        text = "Starter files",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textSecondary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("web" to "HTML/CSS/JS", "python" to "Python", "kotlin" to "Kotlin", "blank" to "Empty").forEach { (key, label) ->
                            val picked = selectedTemplate == key
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (picked) palette.geminiBlue.copy(alpha = 0.2f) else palette.surface,
                                border = BorderStroke(1.dp, if (picked) palette.geminiBlue else palette.borderSubtle),
                                modifier = Modifier.clickable { selectedTemplate = key }
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val finalName = nameInput.trim().ifBlank { "My Project" }
                        showCreateProjectDialog = false
                        onCreateProject(finalName, "", selectedTemplate)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accentCta,
                        contentColor = palette.onAccentCta
                    ),
                    modifier = Modifier.testTag("confirm_create_project_button")
                ) {
                    Text("Create Folder")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateProjectDialog = false }) {
                    Text("Cancel", color = palette.textSecondary)
                }
            }
        )
    }

    if (showCreateFileDialog && activeProject != null) {
        var pathInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateFileDialog = false },
            containerColor = palette.sidebarBg,
            title = { Text("New File in ${activeProject.name}", color = palette.textPrimary) },
            text = {
                OutlinedTextField(
                    value = pathInput,
                    onValueChange = { pathInput = it.take(80) },
                    label = { Text("File path") },
                    placeholder = { Text("e.g. app.js or src/utils.py") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_file_path_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val targetPath = pathInput.trim()
                        if (targetPath.isNotBlank()) {
                            showCreateFileDialog = false
                            onSaveFile(activeProject.id, targetPath, "")
                            editingFilePath = targetPath
                            editorDraft = ""
                        }
                    },
                    enabled = pathInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accentCta,
                        contentColor = palette.onAccentCta
                    ),
                    modifier = Modifier.testTag("confirm_create_file_button")
                ) {
                    Text("Create File")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFileDialog = false }) {
                    Text("Cancel", color = palette.textSecondary)
                }
            }
        )
    }

    if (showRenameProjectDialog && activeProject != null) {
        var renameInput by remember(activeProject.id) { mutableStateOf(activeProject.name) }
        AlertDialog(
            onDismissRequest = { showRenameProjectDialog = false },
            containerColor = palette.sidebarBg,
            title = { Text("Rename Project Folder", color = palette.textPrimary) },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it.take(48) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRenameProjectDialog = false
                        onRenameProject(activeProject.id, renameInput)
                    },
                    enabled = renameInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accentCta,
                        contentColor = palette.onAccentCta
                    )
                ) {
                    Text("Rename")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameProjectDialog = false }) {
                    Text("Cancel", color = palette.textSecondary)
                }
            }
        )
    }

    if (pendingDeleteProject != null) {
        val target = pendingDeleteProject!!
        AlertDialog(
            onDismissRequest = { pendingDeleteProject = null },
            containerColor = palette.sidebarBg,
            title = { Text("Delete '${target.name}'?", color = palette.textPrimary) },
            text = {
                Text(
                    text = "This permanently deletes the folder and all ${target.files.size} saved file(s) from your device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDeleteProject = null
                        onDeleteProject(target.id)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.red, contentColor = Color.White)
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteProject = null }) {
                    Text("Cancel", color = palette.textSecondary)
                }
            }
        )
    }
}

@Composable
private fun ProjectFileRow(
    file: OxyProjectFile,
    isFocused: Boolean,
    palette: OxyPalette,
    onOpenEditor: () -> Unit,
    onAskAiToEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val badgeColor = when (file.language) {
        "html" -> Color(0xFFF97316)
        "css" -> Color(0xFF38BDF8)
        "javascript", "typescript" -> Color(0xFFFACC15)
        "kotlin" -> Color(0xFFA78BFA)
        "python" -> Color(0xFF34D399)
        else -> palette.textSecondary
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isFocused) palette.surfaceHigh else palette.surface,
        border = BorderStroke(1.dp, if (isFocused) palette.geminiCyan else palette.borderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenEditor)
            .testTag("workspace_file_row_${file.relativePath}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp)
        ) {
            Icon(
                imageVector = if (file.language in setOf("html", "css", "javascript", "kotlin", "python")) {
                    Icons.Rounded.Code
                } else {
                    Icons.Rounded.Description
                },
                contentDescription = null,
                tint = badgeColor,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.relativePath,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Medium
                    ),
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${file.lineCount} lines • ${formatBytesCompact(file.sizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textTertiary
                )
            }
            IconButton(
                onClick = onAskAiToEdit,
                modifier = Modifier
                    .size(40.dp)
                    .testTag("workspace_ask_file_${file.relativePath}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = "Ask OXY to edit ${file.relativePath}",
                    tint = palette.geminiBlue,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Delete ${file.relativePath}",
                    tint = palette.textTertiary,
                    modifier = Modifier.size(17.dp)
                )
            }
        }
    }
}

private fun formatBytesCompact(bytes: Long): String {
    return when {
        bytes < 1024L -> "${bytes} B"
        else -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024f)
    }
}

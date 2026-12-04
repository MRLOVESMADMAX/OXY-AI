package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.AccentColorKey
import com.example.data.model.AgentPersona
import com.example.data.model.MemoryFact
import com.example.data.model.OxyToolMode
import com.example.data.model.PromptTemplate
import com.example.ui.theme.OxyPalette
import com.example.ui.theme.OxyTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentStudioScreen(
    personas: List<AgentPersona>,
    activePersonaId: String,
    templates: List<PromptTemplate>,
    memories: List<MemoryFact>,
    onBack: () -> Unit,
    onSelectPersona: (String) -> Unit,
    onSavePersona: (String?, String, String, String, OxyToolMode, AccentColorKey) -> Unit,
    onDeletePersona: (String) -> Unit,
    onUseTemplateInChat: (PromptTemplate) -> Unit,
    onSaveTemplate: (String?, String, String, String, OxyToolMode) -> Unit,
    onDeleteTemplate: (String) -> Unit,
    onAddMemory: (String, String) -> Unit,
    onToggleMemory: (MemoryFact) -> Unit,
    onDeleteMemory: (String) -> Unit
) {
    BackHandler(onBack = onBack)

    val palette = OxyTheme.palette
    var selectedTab by remember { mutableIntStateOf(0) }
    var editingPersona by remember { mutableStateOf<AgentPersona?>(null) }
    var showPersonaDialog by remember { mutableStateOf(false) }

    var editingTemplate by remember { mutableStateOf<PromptTemplate?>(null) }
    var showTemplateDialog by remember { mutableStateOf(false) }

    var showMemoryDialog by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = palette.bg,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Agent Studio",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textPrimary
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("studio_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back to Chat",
                            tint = palette.textPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = palette.bg)
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    when (selectedTab) {
                        0 -> {
                            editingPersona = null
                            showPersonaDialog = true
                        }
                        1 -> {
                            editingTemplate = null
                            showTemplateDialog = true
                        }
                        2 -> showMemoryDialog = true
                    }
                },
                shape = CircleShape,
                containerColor = palette.accentCta,
                contentColor = palette.onAccentCta,
                modifier = Modifier
                    .navigationBarsPadding()
                    .testTag("studio_add_fab")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Create new item")
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 760.dp)
            ) {
                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = palette.bg,
                    contentColor = palette.textPrimary,
                    indicator = { tabPositions ->
                        TabRowDefaults.SecondaryIndicator(
                            modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                            color = palette.accentCta
                        )
                    }
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        selectedContentColor = palette.textPrimary,
                        unselectedContentColor = palette.textSecondary,
                        text = { Text("Personas (${personas.size})") }
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        selectedContentColor = palette.textPrimary,
                        unselectedContentColor = palette.textSecondary,
                        text = { Text("Prompts (${templates.size})") }
                    )
                    Tab(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        selectedContentColor = palette.textPrimary,
                        unselectedContentColor = palette.textSecondary,
                        text = { Text("Memory (${memories.size})") }
                    )
                }

                when (selectedTab) {
                    0 -> PersonasListTab(
                        personas = personas,
                        activePersonaId = activePersonaId,
                        palette = palette,
                        onSelect = onSelectPersona,
                        onEdit = {
                            editingPersona = it
                            showPersonaDialog = true
                        },
                        onDelete = onDeletePersona
                    )

                    1 -> TemplatesListTab(
                        templates = templates,
                        palette = palette,
                        onUse = onUseTemplateInChat,
                        onEdit = {
                            editingTemplate = it
                            showTemplateDialog = true
                        },
                        onDelete = onDeleteTemplate
                    )

                    2 -> MemoriesListTab(
                        memories = memories,
                        palette = palette,
                        onToggle = onToggleMemory,
                        onDelete = onDeleteMemory
                    )
                }
            }
        }
    }

    if (showPersonaDialog) {
        PersonaEditorDialog(
            initial = editingPersona,
            palette = palette,
            onDismiss = { showPersonaDialog = false },
            onSave = { name, tagline, prompt, tool, accent ->
                onSavePersona(editingPersona?.id, name, tagline, prompt, tool, accent)
                showPersonaDialog = false
            }
        )
    }

    if (showTemplateDialog) {
        TemplateEditorDialog(
            initial = editingTemplate,
            palette = palette,
            onDismiss = { showTemplateDialog = false },
            onSave = { title, category, promptText, tool ->
                onSaveTemplate(editingTemplate?.id, title, category, promptText, tool)
                showTemplateDialog = false
            }
        )
    }

    if (showMemoryDialog) {
        AddMemoryDialog(
            palette = palette,
            onDismiss = { showMemoryDialog = false },
            onSave = { fact, category ->
                onAddMemory(fact, category)
                showMemoryDialog = false
            }
        )
    }
}

@Composable
private fun PersonasListTab(
    personas: List<AgentPersona>,
    activePersonaId: String,
    palette: OxyPalette,
    onSelect: (String) -> Unit,
    onEdit: (AgentPersona) -> Unit,
    onDelete: (String) -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(personas, key = { it.id }) { persona ->
            val active = persona.id == activePersonaId
            val accent = accentColorFor(persona.accentColorKey, palette)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.composerBg,
                border = BorderStroke(1.dp, if (active) palette.accentCta else palette.borderSubtle),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(persona.id) }
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .background(accent, CircleShape)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = persona.name,
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.textPrimary
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (active) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "Active Persona",
                                    tint = palette.green,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            if (!persona.builtIn) {
                                IconButton(onClick = { onEdit(persona) }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "Edit persona", tint = palette.textSecondary, modifier = Modifier.size(17.dp))
                                }
                                IconButton(onClick = { onDelete(persona.id) }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete persona", tint = palette.red, modifier = Modifier.size(17.dp))
                                }
                            }
                        }
                    }
                    if (persona.tagline.isNotBlank()) {
                        Text(
                            text = persona.tagline,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary
                        )
                    }
                    Text(
                        text = persona.systemPrompt,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary.copy(alpha = 0.72f),
                        maxLines = 2
                    )
                }
            }
        }
        item { Spacer(modifier = Modifier.height(72.dp)) }
    }
}

@Composable
private fun TemplatesListTab(
    templates: List<PromptTemplate>,
    palette: OxyPalette,
    onUse: (PromptTemplate) -> Unit,
    onEdit: (PromptTemplate) -> Unit,
    onDelete: (String) -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(templates, key = { it.id }) { tpl ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.composerBg,
                border = BorderStroke(1.dp, palette.borderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tpl.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.textPrimary
                            )
                            Text(
                                text = "${tpl.category} • ${OxyToolMode.safeValueOf(tpl.recommendedTool).label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary
                            )
                        }
                        if (!tpl.builtIn) {
                            Row {
                                IconButton(onClick = { onEdit(tpl) }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "Edit template", tint = palette.textSecondary, modifier = Modifier.size(17.dp))
                                }
                                IconButton(onClick = { onDelete(tpl.id) }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete template", tint = palette.red, modifier = Modifier.size(17.dp))
                                }
                            }
                        }
                    }
                    Text(
                        text = tpl.promptText,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                    Button(
                        onClick = { onUse(tpl) },
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accentCta,
                            contentColor = palette.onAccentCta
                        )
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Use in Chat", fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(72.dp)) }
    }
}

@Composable
private fun MemoriesListTab(
    memories: List<MemoryFact>,
    palette: OxyPalette,
    onToggle: (MemoryFact) -> Unit,
    onDelete: (String) -> Unit
) {
    if (memories.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Psychology,
                    contentDescription = null,
                    tint = palette.textSecondary,
                    modifier = Modifier.size(40.dp)
                )
                Text(
                    text = "No Saved Memories Yet",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary
                )
                Text(
                    text = "Tap + to teach OXY 4.1 facts about your preferences, Hinglish style, or coding stack.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )
            }
        }
    } else {
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(memories, key = { it.id }) { memory ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.composerBg,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(14.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = memory.category,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (memory.enabled) palette.green else palette.textSecondary
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = memory.fact,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (memory.enabled) palette.textPrimary else palette.textSecondary
                            )
                        }
                        Switch(
                            checked = memory.enabled,
                            onCheckedChange = { onToggle(memory) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = palette.onAccentCta,
                                checkedTrackColor = palette.accentCta,
                                uncheckedThumbColor = palette.textSecondary,
                                uncheckedTrackColor = palette.surfaceHigh
                            )
                        )
                        IconButton(onClick = { onDelete(memory.id) }) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete memory",
                                tint = palette.red
                            )
                        }
                    }
                }
            }
            item { Spacer(modifier = Modifier.height(72.dp)) }
        }
    }
}

@Composable
private fun PersonaEditorDialog(
    initial: AgentPersona?,
    palette: OxyPalette,
    onDismiss: () -> Unit,
    onSave: (String, String, String, OxyToolMode, AccentColorKey) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var tagline by remember { mutableStateOf(initial?.tagline.orEmpty()) }
    var systemPrompt by remember { mutableStateOf(initial?.systemPrompt.orEmpty()) }
    var defaultTool by remember { mutableStateOf(OxyToolMode.safeValueOf(initial?.defaultToolMode)) }
    var accent by remember { mutableStateOf(AccentColorKey.safeValueOf(initial?.accentColorKey)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.sidebarBg,
        title = { Text(if (initial == null) "New Persona" else "Edit Persona", color = palette.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(80) },
                    label = { Text("Persona Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = tagline,
                    onValueChange = { tagline = it.take(160) },
                    label = { Text("Tagline") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it.take(4000) },
                    label = { Text("System Prompt Instructions") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Default Tool", style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(OxyToolMode.entries) { mode ->
                        val picked = mode == defaultTool
                        Surface(
                            shape = CircleShape,
                            color = if (picked) palette.accentCta else palette.composerBg,
                            modifier = Modifier.clickable { defaultTool = mode }
                        ) {
                            Text(
                                text = mode.badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (picked) palette.onAccentCta else palette.textPrimary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
                Text("Marker Color", style = MaterialTheme.typography.labelSmall, color = palette.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AccentColorKey.entries.forEach { key ->
                        val c = accentColorFor(key.name, palette)
                        Surface(
                            shape = CircleShape,
                            color = c,
                            border = if (key == accent) BorderStroke(2.5.dp, palette.accentCta) else BorderStroke(1.dp, palette.border),
                            modifier = Modifier
                                .size(28.dp)
                                .clickable { accent = key }
                        ) {}
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, tagline, systemPrompt, defaultTool, accent) },
                enabled = name.isNotBlank() && systemPrompt.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = palette.accentCta, contentColor = palette.onAccentCta)
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = palette.textSecondary) }
        }
    )
}

@Composable
private fun TemplateEditorDialog(
    initial: PromptTemplate?,
    palette: OxyPalette,
    onDismiss: () -> Unit,
    onSave: (String, String, String, OxyToolMode) -> Unit
) {
    var title by remember { mutableStateOf(initial?.title.orEmpty()) }
    var category by remember { mutableStateOf(initial?.category ?: "Coding") }
    var promptText by remember { mutableStateOf(initial?.promptText.orEmpty()) }
    var tool by remember { mutableStateOf(OxyToolMode.safeValueOf(initial?.recommendedTool)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.sidebarBg,
        title = { Text(if (initial == null) "New Prompt Template" else "Edit Template", color = palette.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(100) },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = category,
                    onValueChange = { category = it.take(40) },
                    label = { Text("Category") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = promptText,
                    onValueChange = { promptText = it.take(4000) },
                    label = { Text("Prompt Text") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(OxyToolMode.entries) { mode ->
                        val picked = mode == tool
                        Surface(
                            shape = CircleShape,
                            color = if (picked) palette.accentCta else palette.composerBg,
                            modifier = Modifier.clickable { tool = mode }
                        ) {
                            Text(
                                text = mode.badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (picked) palette.onAccentCta else palette.textPrimary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title, category, promptText, tool) },
                enabled = title.isNotBlank() && promptText.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = palette.accentCta, contentColor = palette.onAccentCta)
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = palette.textSecondary) }
        }
    )
}

@Composable
private fun AddMemoryDialog(
    palette: OxyPalette,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit
) {
    var fact by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Preference") }
    val categories = listOf("Preference", "Coding", "Project", "Profile")

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.sidebarBg,
        title = { Text("Add Memory", color = palette.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(categories) { cat ->
                        val picked = cat == category
                        Surface(
                            shape = CircleShape,
                            color = if (picked) palette.accentCta else palette.composerBg,
                            modifier = Modifier.clickable { category = cat }
                        ) {
                            Text(
                                text = cat,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (picked) palette.onAccentCta else palette.textPrimary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = fact,
                    onValueChange = { fact = it.take(500) },
                    label = { Text("What should OXY 4.1 remember?") },
                    placeholder = { Text("e.g., Reply in Hinglish and optimize for Kotlin Compose") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(fact, category) },
                enabled = fact.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = palette.accentCta, contentColor = palette.onAccentCta)
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = palette.textSecondary) }
        }
    )
}

fun accentColorFor(key: String, palette: OxyPalette): Color = when (AccentColorKey.safeValueOf(key)) {
    AccentColorKey.CYAN -> palette.accentCta
    AccentColorKey.TEAL -> palette.green
    AccentColorKey.INDIGO -> palette.blue
    AccentColorKey.AMBER -> palette.amber
}

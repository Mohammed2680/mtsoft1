package com.example.ui.screens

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CompareArrows
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.engine.CodeSyntaxHighlighter
import com.example.data.engine.DiffEngine
import com.example.data.model.DiffLineType
import com.example.data.model.FileSnapshot
import com.example.data.model.ProjectFileNode
import com.example.data.model.ProjectRecord
import com.example.ui.EditorState
import com.example.ui.components.EmptyWorkspaceCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.CodeFontFamily
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricBlueBright
import com.example.ui.theme.NavyAbyss
import com.example.ui.theme.NavyOutline
import com.example.ui.theme.NavySurface
import com.example.ui.theme.NavySurfaceHigh
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SlateMuted
import com.example.ui.theme.SlateSecondary
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    project: ProjectRecord?,
    editor: EditorState,
    snapshots: List<FileSnapshot>,
    onOpenFile: (path: String, line: Int?) -> Unit,
    onContentChange: (String) -> Unit,
    onSave: () -> Unit,
    onToggleDiff: () -> Unit,
    onSearchChange: (String) -> Unit,
    onRestoreSnapshot: (FileSnapshot) -> Unit,
    modifier: Modifier = Modifier
) {
    var showExplorerSheet by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var isEditing by remember { mutableStateOf(false) }

    if (project == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(16.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(Modifier.widthIn(max = 640.dp)) {
                EmptyWorkspaceCard(
                    icon = Icons.Rounded.FolderOpen,
                    title = "No project open in editor",
                    subtitle = "Upload a ZIP or import a Git repository in Workspace to browse files, edit code, and inspect diffs."
                )
            }
        }
        return
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Editor Toolbar
        Surface(
            color = NavySurface,
            border = BorderStroke(1.dp, NavyOutline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { showExplorerSheet = true },
                    modifier = Modifier.testTag("editor_explorer_button")
                ) {
                    Icon(Icons.Rounded.Folder, contentDescription = "Browse project files", tint = ElectricBlueBright)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = editor.openFilePath?.substringAfterLast('/') ?: "Select a file",
                        style = MaterialTheme.typography.titleSmall,
                        color = PureWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (editor.openFilePath != null) {
                        Text(
                            text = if (editor.isDirty) "${editor.openFilePath} • unsaved" else editor.openFilePath,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (editor.isDirty) StatusWarning else SlateSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (editor.openFilePath != null) {
                    IconButton(
                        onClick = {
                            if (editor.isDiffMode) onToggleDiff()
                            isEditing = !isEditing
                        },
                        modifier = Modifier.testTag("editor_toggle_edit_button")
                    ) {
                        Icon(
                            imageVector = if (isEditing) Icons.Rounded.Visibility else Icons.Rounded.Edit,
                            contentDescription = if (isEditing) "Switch to highlighted view" else "Edit source code",
                            tint = if (isEditing) StatusSuccess else SlateSecondary
                        )
                    }
                    IconButton(
                        onClick = {
                            isEditing = false
                            onToggleDiff()
                        },
                        modifier = Modifier.testTag("editor_diff_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.CompareArrows,
                            contentDescription = "Compare original vs modified",
                            tint = if (editor.isDiffMode) ElectricBlueBright else SlateSecondary
                        )
                    }
                    IconButton(
                        onClick = { showHistorySheet = true },
                        modifier = Modifier.testTag("editor_history_button")
                    ) {
                        Icon(Icons.Rounded.History, contentDescription = "File snapshots", tint = SlateSecondary)
                    }
                    IconButton(
                        onClick = onSave,
                        enabled = editor.isDirty,
                        modifier = Modifier.testTag("editor_save_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Save,
                            contentDescription = "Save and re-analyze",
                            tint = if (editor.isDirty) StatusSuccess else SlateMuted
                        )
                    }
                }
            }
        }

        if (editor.openFilePath == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier.widthIn(max = 520.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    EmptyWorkspaceCard(
                        icon = Icons.Rounded.Description,
                        title = "Ready to inspect ${project.name}",
                        subtitle = "Tap the folder button or browse below to open Kotlin, Java, Dart, XML, Gradle, or YAML files."
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = NavySurface,
                        border = BorderStroke(1.dp, NavyOutline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                    ) {
                        FileTreeList(
                            nodes = editor.fileTree.filter { !it.isDirectory }.take(40),
                            onSelectFile = { onOpenFile(it, null) }
                        )
                    }
                }
            }
        } else if (editor.isDiffMode) {
            DiffViewerPane(
                original = editor.originalContent,
                modified = editor.currentContent,
                modifier = Modifier.fillMaxSize()
            )
        } else if (isEditing) {
            EditableCodePane(
                content = editor.currentContent,
                onContentChange = onContentChange,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            SyntaxHighlightedViewer(
                content = editor.currentContent,
                extension = editor.openFilePath.substringAfterLast('.', ""),
                highlightedLine = editor.highlightedLine,
                modifier = Modifier.fillMaxSize()
            )
        }
    }

    if (showExplorerSheet) {
        ModalBottomSheet(
            onDismissRequest = { showExplorerSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = NavySurface
        ) {
            var selectedTab by remember { mutableStateOf(0) }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(520.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(project.name, style = MaterialTheme.typography.titleLarge, color = PureWhite)
                    IconButton(onClick = { showExplorerSheet = false }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close explorer", tint = SlateSecondary)
                    }
                }
                TabRow(selectedTabIndex = selectedTab, containerColor = NavySurface) {
                    Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Files (${editor.fileTree.count { !it.isDirectory }})") })
                    Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Search") })
                }
                if (selectedTab == 0) {
                    FileTreeList(
                        nodes = editor.fileTree,
                        onSelectFile = { path ->
                            showExplorerSheet = false
                            isEditing = false
                            onOpenFile(path, null)
                        }
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = editor.searchQuery,
                            onValueChange = onSearchChange,
                            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                            placeholder = { Text("Search across all project files…") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(editor.searchHits) { hit ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = NavyAbyss,
                                    border = BorderStroke(1.dp, NavyOutline),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            showExplorerSheet = false
                                            isEditing = false
                                            onOpenFile(hit.relativePath, hit.line)
                                        }
                                ) {
                                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(hit.fileName, style = MaterialTheme.typography.titleSmall, color = ElectricBlueBright)
                                            Text("L${hit.line}:${hit.column}", style = MaterialTheme.typography.labelSmall, color = SlateSecondary)
                                        }
                                        Text(
                                            hit.preview,
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = CodeFontFamily),
                                            color = PureWhite,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showHistorySheet) {
        val fmt = remember { SimpleDateFormat("MMM d, HH:mm:ss", Locale.US) }
        ModalBottomSheet(
            onDismissRequest = { showHistorySheet = false },
            containerColor = NavySurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Version Snapshots", style = MaterialTheme.typography.titleLarge, color = PureWhite)
                if (snapshots.isEmpty()) {
                    Text("No saved versions yet for this file.", color = SlateSecondary)
                } else {
                    snapshots.forEach { snap ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = NavyAbyss,
                            border = BorderStroke(1.dp, NavyOutline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(snap.label, style = MaterialTheme.typography.titleSmall, color = PureWhite)
                                    Text(fmt.format(Date(snap.savedAtMillis)), style = MaterialTheme.typography.labelSmall, color = SlateSecondary)
                                }
                                TextButton(onClick = {
                                    showHistorySheet = false
                                    onRestoreSnapshot(snap)
                                }) {
                                    Text("Restore")
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun FileTreeList(
    nodes: List<ProjectFileNode>,
    onSelectFile: (String) -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(vertical = 8.dp, horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        items(nodes, key = { it.relativePath }) { node ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !node.isDirectory) {
                        onSelectFile(node.relativePath)
                    }
                    .padding(
                        start = (8 + node.depth * 14).dp,
                        end = 8.dp,
                        top = 10.dp,
                        bottom = 10.dp
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (node.isDirectory) Icons.Rounded.Folder else Icons.Rounded.Description,
                    contentDescription = null,
                    tint = if (node.isDirectory) StatusWarning else ElectricBlueBright,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = node.name,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = CodeFontFamily),
                    color = if (node.isDirectory) SlateSecondary else PureWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (!node.isDirectory && node.extension.isNotEmpty()) {
                    Text(
                        text = node.extension.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = SlateMuted
                    )
                }
            }
        }
    }
}

@Composable
private fun SyntaxHighlightedViewer(
    content: String,
    extension: String,
    highlightedLine: Int?,
    modifier: Modifier = Modifier
) {
    val lines = remember(content) { content.split('\n') }
    val listState = rememberLazyListState()
    val hScroll = rememberScrollState()

    LaunchedEffect(highlightedLine, content) {
        if (highlightedLine != null && highlightedLine in 1..lines.size) {
            listState.scrollToItem((highlightedLine - 4).coerceAtLeast(0))
        }
    }

    Box(
        modifier = modifier
            .background(NavyAbyss)
            .horizontalScroll(hScroll)
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(vertical = 10.dp)
        ) {
            itemsIndexed(lines) { idx, rawLine ->
                val lineNo = idx + 1
                val isTarget = highlightedLine == lineNo
                val highlighted = remember(rawLine, extension) {
                    CodeSyntaxHighlighter.highlightLine(rawLine, extension)
                }
                Row(
                    modifier = Modifier
                        .background(if (isTarget) StatusWarning.copy(alpha = 0.18f) else Color.Transparent)
                        .padding(horizontal = 10.dp, vertical = 1.5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = lineNo.toString().padStart(4, ' '),
                        style = TextStyle(fontFamily = CodeFontFamily, fontSize = 12.sp),
                        color = if (isTarget) StatusWarning else SlateMuted,
                        modifier = Modifier.width(42.dp)
                    )
                    Text(
                        text = highlighted,
                        style = TextStyle(fontFamily = CodeFontFamily, fontSize = 12.5.sp, lineHeight = 19.sp),
                        color = PureWhite,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun EditableCodePane(
    content: String,
    onContentChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    Column(modifier = modifier.background(NavyAbyss)) {
        Surface(
            color = NavySurfaceHigh,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatusPill("EDIT MODE", StatusSuccess)
                Text(
                    "Tap the Save icon when finished to snapshot & re-analyze.",
                    style = MaterialTheme.typography.bodySmall,
                    color = SlateSecondary
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(vScroll)
                .horizontalScroll(hScroll)
                .padding(12.dp)
        ) {
            BasicTextField(
                value = content,
                onValueChange = onContentChange,
                textStyle = TextStyle(
                    fontFamily = CodeFontFamily,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                    color = PureWhite
                ),
                cursorBrush = SolidColor(ElectricBlueBright),
                modifier = Modifier
                    .widthIn(min = 600.dp)
                    .testTag("code_editor_textfield")
            )
        }
    }
}

@Composable
private fun DiffViewerPane(
    original: String,
    modified: String,
    modifier: Modifier = Modifier
) {
    val diffLines = remember(original, modified) {
        DiffEngine.computeUnifiedDiff(original, modified)
    }
    val added = diffLines.count { it.type == DiffLineType.ADDED }
    val removed = diffLines.count { it.type == DiffLineType.REMOVED }

    Column(modifier = modifier.background(NavyAbyss)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(NavySurfaceHigh)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusPill("DIFF: ORIGINAL VS CURRENT", ElectricBlueBright)
            Text("+$added", style = MaterialTheme.typography.labelSmall, color = StatusSuccess)
            Text("-$removed", style = MaterialTheme.typography.labelSmall, color = StatusError)
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .horizontalScroll(rememberScrollState()),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            items(diffLines) { line ->
                val bg = when (line.type) {
                    DiffLineType.ADDED -> StatusSuccess.copy(alpha = 0.14f)
                    DiffLineType.REMOVED -> StatusError.copy(alpha = 0.14f)
                    DiffLineType.UNCHANGED -> Color.Transparent
                }
                val prefix = when (line.type) {
                    DiffLineType.ADDED -> "+"
                    DiffLineType.REMOVED -> "-"
                    DiffLineType.UNCHANGED -> " "
                }
                val fg = when (line.type) {
                    DiffLineType.ADDED -> Color(0xFF9DF2B7)
                    DiffLineType.REMOVED -> Color(0xFFFFA5A5)
                    DiffLineType.UNCHANGED -> SlateSecondary
                }
                Row(
                    modifier = Modifier
                        .background(bg)
                        .padding(horizontal = 10.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = "${line.oldLineNumber?.toString()?.padStart(3) ?: "   "} ${line.newLineNumber?.toString()?.padStart(3) ?: "   "} $prefix ",
                        style = TextStyle(fontFamily = CodeFontFamily, fontSize = 11.5.sp),
                        color = SlateMuted
                    )
                    Text(
                        text = line.text,
                        style = TextStyle(fontFamily = CodeFontFamily, fontSize = 12.sp),
                        color = fg,
                        softWrap = false
                    )
                }
            }
        }
    }
}

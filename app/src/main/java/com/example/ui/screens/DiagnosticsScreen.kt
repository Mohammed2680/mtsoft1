package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.DiagnosticRecord
import com.example.data.model.DiagnosticSeverity
import com.example.data.model.ProjectRecord
import com.example.ui.components.EmptyWorkspaceCard
import com.example.ui.components.MetricChip
import com.example.ui.components.StatusPill
import com.example.ui.components.severityColor
import com.example.ui.components.severityContainer
import com.example.ui.components.severityIcon
import com.example.ui.theme.CodeFontFamily
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricBlueBright
import com.example.ui.theme.NavyAbyss
import com.example.ui.theme.NavyOutline
import com.example.ui.theme.NavySurface
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SlateSecondary
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusPurple
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

@Composable
fun DiagnosticsScreen(
    project: ProjectRecord?,
    diagnostics: List<DiagnosticRecord>,
    filter: DiagnosticSeverity?,
    searchQuery: String,
    onFilterChange: (DiagnosticSeverity?) -> Unit,
    onSearchChange: (String) -> Unit,
    onRescan: () -> Unit,
    onOpenInEditor: (DiagnosticRecord) -> Unit,
    onAskAi: (DiagnosticRecord) -> Unit,
    modifier: Modifier = Modifier
) {
    val filtered by remember(diagnostics, filter, searchQuery) {
        derivedStateOf {
            val q = searchQuery.trim().lowercase()
            diagnostics.filter { d ->
                (filter == null || d.severity == filter) &&
                    (q.isEmpty() ||
                        d.title.lowercase().contains(q) ||
                        d.filePath.lowercase().contains(q) ||
                        d.ruleId.lowercase().contains(q) ||
                        d.explanation.lowercase().contains(q))
            }
        }
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        if (project == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                EmptyWorkspaceCard(
                    icon = Icons.Rounded.FolderOpen,
                    title = "No project selected",
                    subtitle = "Upload a ZIP archive or import a Git repository in the Workspace tab to run static diagnostics."
                )
            }
            return@Box
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 780.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Diagnostics — ${project.name}",
                            style = MaterialTheme.typography.headlineSmall,
                            color = PureWhite,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${project.projectType.displayName} • ${project.packageName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = SlateSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onRescan,
                        modifier = Modifier.testTag("diagnostics_rescan_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Re-analyze project",
                            tint = ElectricBlueBright
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetricChip("Errors", project.errorCount.toString(), StatusError, Modifier.weight(1f))
                    MetricChip("Security", project.securityCount.toString(), StatusPurple, Modifier.weight(1f))
                    MetricChip("Warn", project.warningCount.toString(), StatusWarning, Modifier.weight(1f))
                    MetricChip("Info", project.infoCount.toString(), StatusInfo, Modifier.weight(1f))
                }
            }

            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    leadingIcon = {
                        Icon(Icons.Rounded.Search, contentDescription = null, tint = SlateSecondary)
                    },
                    placeholder = { Text("Filter by file, rule, or message…") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("diagnostics_search_input")
                )
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = filter == null,
                        onClick = { onFilterChange(null) },
                        label = { Text("All (${diagnostics.size})") },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ElectricBlue,
                            selectedLabelColor = PureWhite
                        )
                    )
                    DiagnosticSeverity.entries.forEach { sev ->
                        val count = diagnostics.count { it.severity == sev }
                        FilterChip(
                            selected = filter == sev,
                            onClick = { onFilterChange(if (filter == sev) null else sev) },
                            label = { Text("${sev.label} ($count)") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = severityColor(sev).copy(alpha = 0.25f),
                                selectedLabelColor = severityColor(sev)
                            )
                        )
                    }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    EmptyWorkspaceCard(
                        icon = Icons.Rounded.CheckCircle,
                        title = if (diagnostics.isEmpty()) "No static issues detected" else "No matching issues",
                        subtitle = if (diagnostics.isEmpty()) {
                            "XML/Manifest, Gradle, syntax, and secret scans found zero problems. Run a real compiler worker before releasing."
                        } else {
                            "Try clearing your severity filter or search text."
                        }
                    )
                }
            } else {
                items(filtered, key = { it.id }) { diag ->
                    DiagnosticCard(
                        diagnostic = diag,
                        onOpenInEditor = { onOpenInEditor(diag) },
                        onAskAi = { onAskAi(diag) }
                    )
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun DiagnosticCard(
    diagnostic: DiagnosticRecord,
    onOpenInEditor: () -> Unit,
    onAskAi: () -> Unit
) {
    val accent = severityColor(diagnostic.severity)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = NavySurface,
        border = BorderStroke(1.dp, NavyOutline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = severityIcon(diagnostic.severity),
                        contentDescription = diagnostic.severity.label,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                    StatusPill(
                        text = diagnostic.severity.label.uppercase(),
                        accent = accent,
                        container = severityContainer(diagnostic.severity)
                    )
                    StatusPill(
                        text = diagnostic.category.label,
                        accent = SlateSecondary
                    )
                }
                Text(
                    text = "L${diagnostic.line}:C${diagnostic.column}",
                    style = MaterialTheme.typography.labelSmall,
                    color = ElectricBlueBright
                )
            }

            Text(
                text = diagnostic.title,
                style = MaterialTheme.typography.titleMedium,
                color = PureWhite
            )

            Text(
                text = diagnostic.filePath,
                style = MaterialTheme.typography.labelSmall,
                color = ElectricBlueBright,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            if (diagnostic.codeSnippet.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(NavyAbyss)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = diagnostic.codeSnippet,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = CodeFontFamily),
                        color = PureWhite.copy(alpha = 0.9f),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Text(
                text = diagnostic.explanation,
                style = MaterialTheme.typography.bodySmall,
                color = SlateSecondary
            )

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = StatusSuccess.copy(alpha = 0.08f),
                border = BorderStroke(1.dp, StatusSuccess.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Fix: ${diagnostic.suggestedFix}",
                    style = MaterialTheme.typography.bodySmall,
                    color = PureWhite.copy(alpha = 0.9f),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenInEditor,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("open_error_editor_button"),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, NavyOutline)
                ) {
                    Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Open Line", maxLines = 1)
                }
                Button(
                    onClick = onAskAi,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("ai_assist_button"),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("AI Assist", maxLines = 1)
                }
            }
        }
    }
}

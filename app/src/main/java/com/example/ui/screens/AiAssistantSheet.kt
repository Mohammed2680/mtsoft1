package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.AiAssistantResponse
import com.example.data.model.DiagnosticRecord
import com.example.ui.components.InfoBanner
import com.example.ui.components.StatusPill
import com.example.ui.theme.CodeFontFamily
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricBlueBright
import com.example.ui.theme.NavyAbyss
import com.example.ui.theme.NavyOutline
import com.example.ui.theme.NavySurface
import com.example.ui.theme.PureWhite
import com.example.ui.theme.SlateSecondary
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.ui.theme.StatusWarningContainer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiAssistantSheet(
    diagnostic: DiagnosticRecord,
    response: AiAssistantResponse?,
    isWorking: Boolean,
    isPlaceholderMode: Boolean,
    onDismiss: () -> Unit,
    onExplain: () -> Unit,
    onSuggestFix: () -> Unit,
    onApproveAndApplyFix: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = NavySurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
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
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = ElectricBlueBright)
                    Text("AI Error Assistant", style = MaterialTheme.typography.titleLarge, color = PureWhite)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close assistant", tint = SlateSecondary)
                }
            }

            if (isPlaceholderMode) {
                InfoBanner(
                    icon = Icons.Rounded.Info,
                    title = "Firebase AI Logic not enabled",
                    body = stringResource(R.string.ai_firebase_notice),
                    accent = StatusWarning,
                    container = StatusWarningContainer
                )
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = NavyAbyss,
                border = BorderStroke(1.dp, NavyOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StatusPill("${diagnostic.fileName}:${diagnostic.line}:${diagnostic.column}", ElectricBlueBright)
                    Text(diagnostic.title, style = MaterialTheme.typography.titleSmall, color = PureWhite)
                    if (diagnostic.codeSnippet.isNotBlank()) {
                        Text(
                            text = diagnostic.codeSnippet,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = CodeFontFamily),
                            color = SlateSecondary
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onExplain,
                    enabled = !isWorking,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("ai_explain_button")
                ) {
                    Text("Explain Error", maxLines = 1)
                }
                Button(
                    onClick = onSuggestFix,
                    enabled = !isWorking,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("ai_suggest_fix_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue)
                ) {
                    Text("Suggest Fix", maxLines = 1)
                }
            }

            if (isWorking) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Analyzing redacted diagnostic…", color = SlateSecondary)
                }
            }

            if (response != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = NavyAbyss,
                    border = BorderStroke(1.dp, ElectricBlue.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = response.providerNote,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (response.isPlaceholder) StatusWarning else StatusSuccess
                        )
                        Text(
                            text = response.explanation,
                            style = MaterialTheme.typography.bodyMedium,
                            color = PureWhite
                        )

                        if (!response.patchedPreview.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(NavySurface)
                                    .padding(10.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    response.patchedPreview.split('\n').forEach { diffLine ->
                                        val col = when {
                                            diffLine.startsWith("-") -> StatusError
                                            diffLine.startsWith("+") -> StatusSuccess
                                            else -> SlateSecondary
                                        }
                                        Text(
                                            text = diffLine,
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = CodeFontFamily),
                                            color = col
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.Shield, contentDescription = null, tint = StatusSuccess, modifier = Modifier.size(14.dp))
                            Text(
                                text = response.redactedNotice,
                                style = MaterialTheme.typography.bodySmall,
                                color = SlateSecondary
                            )
                        }

                        if (!response.suggestedLineReplacement.isNullOrBlank()) {
                            Button(
                                onClick = onApproveAndApplyFix,
                                enabled = !isWorking,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("ai_apply_fix_button"),
                                colors = ButtonDefaults.buttonColors(containerColor = StatusSuccess)
                            ) {
                                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Approve & Apply Fix")
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

package com.w0qs1.ncmcreader.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.w0qs1.ncmcreader.R
import com.w0qs1.ncmcreader.viewmodel.MainViewModel
import com.w0qs1.ncmcreader.viewmodel.Screen
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardDetailsScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val selectedCard by viewModel.selectedCard.collectAsState()
    val isMaskPanEnabled by viewModel.isMaskPanEnabled.collectAsState()
    val isMaskTimeEnabled by viewModel.isMaskTimeEnabled.collectAsState()
    val isMaskDateEnabled by viewModel.isMaskDateEnabled.collectAsState()
    val isMaskMetadataEnabled by viewModel.isMaskMetadataEnabled.collectAsState()
    val tutorialStep by viewModel.tutorialStep.collectAsState()
    var showKebabMenu by remember { mutableStateOf(false) }
    var showRawLogsDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var newCardTitle by remember { mutableStateOf("") }
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Card Details") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                navigationIcon = {
                    TextButton(onClick = { viewModel.navigateTo(Screen.ALL_CARDS) }) {
                        Text("< Back")
                    }
                },
                actions = {
                    if (selectedCard != null) {
                        UpdateBalanceButton()
                    }
                    Box(
                        modifier = if (tutorialStep == 6) {
                            Modifier.border(2.dp, MaterialTheme.colorScheme.error, RoundedCornerShape(8.dp))
                        } else {
                            Modifier
                        }
                    ) {
                        IconButton(onClick = { showKebabMenu = true }) {
                            Text(
                                text = "⋮",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        DropdownMenu(
                            expanded = showKebabMenu,
                            onDismissRequest = { showKebabMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Rename Card") },
                                onClick = {
                                    showKebabMenu = false
                                    newCardTitle = selectedCard?.cardTitle ?: ""
                                    showRenameDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Settings") },
                                onClick = {
                                    showKebabMenu = false
                                    viewModel.setShowSettingsDialog(true)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("View Raw Card Logs") },
                                onClick = {
                                    showKebabMenu = false
                                    showRawLogsDialog = true
                                }
                            )
                        }
                    }
                }
            )
        },
        modifier = modifier
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 16.dp)
        ) {
            selectedCard?.let { card ->
                CardDetailsView(
                    card = card,
                    viewModel = viewModel,
                    isMaskPanEnabled = isMaskPanEnabled,
                    isMaskTimeEnabled = isMaskTimeEnabled,
                    isMaskDateEnabled = isMaskDateEnabled,
                    isMaskMetadataEnabled = isMaskMetadataEnabled
                )
            } ?: run {
                Text("No card selected")
            }
        }
    }

    if (showRawLogsDialog) {
        val logsText = selectedCard?.rawScanLogs?.joinToString("\n") ?: "No raw scan logs available for this card."
        AlertDialog(
            onDismissRequest = { showRawLogsDialog = false },
            title = { Text("Raw Scanned Card Logs") },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    SelectionContainer {
                        Text(
                            text = logsText,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            },
            confirmButton = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(
                        onClick = {
                            coroutineScope.launch {
                                val clipData = ClipData.newPlainText("Raw Card Logs", logsText)
                                clipboard.setClipEntry(ClipEntry(clipData))
                            }
                        }
                    ) {
                        Text("Copy")
                    }
                    Button(onClick = { showRawLogsDialog = false }) {
                        Text("Close")
                    }
                }
            }
        )
    }

    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("Rename Card") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newCardTitle,
                        onValueChange = {
                            if (it.length <= 32) {
                                newCardTitle = it
                            } else {
                                newCardTitle = it.take(32)
                            }
                        },
                        label = { Text("Card Name") },
                        singleLine = true,
                        maxLines = 1,
                        modifier = Modifier.fillMaxWidth(),
                        supportingText = {
                            Text("${newCardTitle.length}/32")
                        }
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRenameDialog = false
                        selectedCard?.let { card ->
                            val finalTitle = if (newCardTitle.isBlank()) "RuPay NCMC Card" else newCardTitle.trim()
                            viewModel.updateCardTitle(card.pan, finalTitle.take(32))
                        }
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UpdateBalanceButton() {
    val context = LocalContext.current
    val label = stringResource(R.string.update_balance)
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState()
    ) {
        IconButton(onClick = { openAirtelBalanceUpdate(context) }) {
            Icon(painterResource(R.drawable.ic_update_balance), contentDescription = label)
        }
    }
}

private fun openAirtelBalanceUpdate(context: Context) {
    val intent = Intent(Intent.ACTION_VIEW, "myairtel://app/ncmc_nfc?type=balance_update".toUri())
        .setPackage("com.myairtelapp")
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.airtel_unavailable, Toast.LENGTH_LONG).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, R.string.airtel_blocked, Toast.LENGTH_LONG).show()
    }
}

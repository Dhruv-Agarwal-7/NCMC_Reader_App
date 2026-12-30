package com.w0qs1.ncmcreader.topup

import android.content.ActivityNotFoundException
import android.content.Intent
import android.database.SQLException
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.w0qs1.ncmcreader.data.NcmcCard
import kotlinx.coroutines.launch

@Composable
internal fun AddMoneyButton(card: NcmcCard, store: CardTopUps) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by rememberSaveable { mutableStateOf(false) }
    Button(
        onClick = {
            scope.launch {
                try {
                    val savedUri = store.load(card.pan)
                    if (savedUri != null) {
                        val payee = runCatching { UpiTopUp.fromQr(savedUri, card) }.getOrNull()
                        if (payee?.hasPanMismatch(card) == true) {
                            Toast.makeText(context, "Warning: Card number doesn't match", Toast.LENGTH_LONG).show()
                        }
                    }
                } catch (_: Exception) {}
                open = true
            }
        },
        modifier = Modifier.fillMaxWidth()
    ) {
        Text("Add money (UPI)")
    }
    if (open) TopUpDialog(card, store, onClose = { open = false })
}

@Composable
private fun TopUpDialog(card: NcmcCard, store: CardTopUps, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(true) }
    var saved by remember { mutableStateOf<UpiTopUp?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    var scannedUri by rememberSaveable { mutableStateOf<String?>(null) }
    var amount by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(card.pan) {
        try {
            saved = store.load(card.pan)?.let { UpiTopUp.fromQr(it, card) }
        } catch (e: IllegalArgumentException) {
            error = e.message
        } catch (_: SQLException) {
            error = "Could not read the saved UPI ID."
        } finally {
            busy = false
        }
    }

    fun save(payee: UpiTopUp?) {
        busy = true
        scope.launch {
            try {
                store.save(card.pan, payee)
                if (payee == null) onClose()
                saved = payee
                scannedUri = null
                input = ""
                editing = false
                amount = ""
                error = null
            } catch (_: SQLException) {
                error = "Could not update the saved UPI ID."
            } finally {
                busy = false
            }
        }
    }

    val recipient = if (editing) null else saved
    val linking = recipient == null
    val lastFour = card.pan.takeLast(4)
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = {
            Text(when {
                removing -> "Remove UPI ID?"
                linking && !busy -> "Link top-up UPI ID"
                else -> "Add money"
            })
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Card ending in $lastFour", style = MaterialTheme.typography.labelLarge)
                when {
                    busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    removing -> Text("You can scan the card QR or enter the ID again later.")
                    recipient == null -> LinkFields(
                        card = card,
                        input = input,
                        onInput = { value, uri ->
                            input = value
                            scannedUri = uri
                            error = null
                        },
                        onError = { error = it }
                    )
                    else -> {
                        Text(recipient.vpa, style = MaterialTheme.typography.bodyMedium)
                        Row {
                            TextButton(onClick = {
                                input = recipient.vpa
                                scannedUri = recipient.baseUri
                                editing = true
                                error = null
                            }) { Text("Change") }
                            TextButton(onClick = {
                                removing = true
                                error = null
                            }) { Text("Remove") }
                        }
                        AmountFields(amount) {
                            amount = it
                            error = null
                        }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && (removing || if (linking) input.isNotBlank() else amount.isNotBlank()),
                onClick = {
                    try {
                        when {
                            removing -> save(null)
                            recipient == null -> {
                                val payee = scannedUri?.let { UpiTopUp.fromQr(it, card) }
                                    ?: UpiTopUp.fromVpa(input, card)
                                save(payee)
                            }
                            else -> {
                                val uri = recipient.paymentUri(amount).toUri()
                                // The UPI handoff does not confirm payment or change the stored balance.
                                context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                                onClose()
                            }
                        }
                    } catch (e: IllegalArgumentException) {
                        error = e.message
                    } catch (_: ActivityNotFoundException) {
                        error = "Install a UPI app to make a payment."
                    } catch (_: SecurityException) {
                        error = "Android blocked access to the UPI app."
                    }
                }
            ) {
                Text(when {
                    removing -> "Remove"
                    linking -> "Save UPI ID"
                    else -> "Pay via UPI"
                })
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onClose) { Text("Cancel") }
        }
    )
}

@Composable
private fun LinkFields(
    card: NcmcCard,
    input: String,
    onInput: (String, String?) -> Unit,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val text = result.contents
        Log.d("AddMoneyButton", "Scan result contents: '$text'")
        if (text == null) {
            Log.w("AddMoneyButton", "Scan result contents is null")
            return@rememberLauncherForActivityResult
        }
        if (!UpiTopUp.isUpiCode(text)) {
            Toast.makeText(context, "Not a valid QR code", Toast.LENGTH_LONG).show()
            onInput("", null)
            onError("Not a valid QR code.")
            return@rememberLauncherForActivityResult
        }
        try {
            val payee = UpiTopUp.fromQr(text, card)
            Log.d("AddMoneyButton", "Successfully parsed QR/VPA: vpa=${payee.vpa}, baseUri=${payee.baseUri}")
            onInput(payee.vpa, payee.baseUri)
        } catch (e: IllegalArgumentException) {
            Log.e("AddMoneyButton", "Failed to parse QR/VPA: ${e.message}", e)
            onInput("", null)
            onError(e.message ?: "Invalid top-up QR.")
        }
    }

    OutlinedButton(
        onClick = {
            val options = ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt("Scan the top-up QR on the back of your card")
                .setOrientationLocked(false)
                .setBeepEnabled(false)
                .setBarcodeImageEnabled(false)
            try {
                scanner.launch(options)
            } catch (_: ActivityNotFoundException) {
                onError("Scanner unavailable. Enter the UPI ID manually.")
            } catch (_: SecurityException) {
                onError("Camera access blocked. Enter the UPI ID manually.")
            }
        },
        modifier = Modifier.fillMaxWidth()
    ) { Text("Scan card QR") }
    Text("Or enter the UPI ID printed on the card.", style = MaterialTheme.typography.bodyMedium)
    OutlinedTextField(
        value = input,
        onValueChange = { onInput(it, null) },
        label = { Text("UPI ID (VPA)") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
        maxLines = 3,
        modifier = Modifier.fillMaxWidth()
    )
    Text(
        "Check the full ID before saving. You can reuse it for future top-ups.",
        style = MaterialTheme.typography.bodySmall
    )
}

@Composable
private fun AmountFields(amount: String, onAmount: (String) -> Unit) {
    OutlinedTextField(
        value = amount,
        onValueChange = onAmount,
        label = { Text("Amount (₹)") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        for (value in listOf("100", "200", "500")) {
            SuggestionChip(onClick = { onAmount(value) }, label = { Text("₹$value") })
        }
    }
    Text(
        "Verify the payee and total in your UPI app. After paying, update the card balance and scan again.",
        style = MaterialTheme.typography.bodySmall
    )
}

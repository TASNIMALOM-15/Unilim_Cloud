package com.unofficial.unlimcloud

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
private fun PinField(value: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(v.filter { it.isDigit() }.take(12)) },
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        colors = glassFieldColors(),
        modifier = Modifier.fillMaxWidth()
    )
}

private fun biometricAvailable(ctx: Context): Boolean {
    if (Build.VERSION.SDK_INT < 28) return false
    if (Build.VERSION.SDK_INT >= 29) {
        val m = ctx.getSystemService(BiometricManager::class.java)
        @Suppress("DEPRECATION")
        return m?.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
    }
    return ctx.packageManager.hasSystemFeature("android.hardware.fingerprint")
}

private fun showBiometric(ctx: Context, cancel: CancellationSignal) {
    if (Build.VERSION.SDK_INT < 28) return
    BiometricPrompt.Builder(ctx)
        .setTitle(tr("Unlock Unlim Cloud", "Unlim Cloud আনলক"))
        .setNegativeButton(tr("Use PIN", "PIN ব্যবহার করুন"), ctx.mainExecutor) { _, _ -> }
        .build()
        .authenticate(cancel, ctx.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult?) {
                Security.locked = false
            }
            override fun onAuthenticationFailed() = Security.log(tr("App lock: wrong fingerprint", "অ্যাপ লক: ভুল ফিঙ্গারপ্রিন্ট"))
        })
}

@Composable
private fun PinEntry(key: String, title: String, onOk: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        PinField(pin, "PIN") { pin = it }
        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        GlassButton(primary = true, enabled = pin.length >= 4, onClick = {
            val result = Security.tryPin(key, pin)
            pin = ""
            if (result == null) onOk() else error = result
        }, modifier = Modifier.fillMaxWidth()) { Text(tr("Open", "খুলুন")) }
    }
}

/** সব কিছুর ওপরে আলাদা উইন্ডো, তাই নিচের স্ক্রিনের অবস্থা হারায় না */
@Composable
fun LockOverlay() {
    val activity = LocalContext.current as Activity
    Dialog(
        onDismissRequest = { activity.moveTaskToBack(true) },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
            decorFitsSystemWindows = false
        )
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setDimAmount(1f)
            window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        }
        val canBio = remember { biometricAvailable(activity) }
        val cancel = remember { CancellationSignal() }
        DisposableEffect(Unit) {
            if (canBio) showBiometric(activity, cancel)
            onDispose { cancel.cancel() }
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.imePadding()) {
                PinEntry(APP_PIN, tr("App is locked", "অ্যাপ লক করা আছে")) { Security.locked = false }
                if (canBio) {
                    TextButton(
                        onClick = { showBiometric(activity, CancellationSignal()) },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(32.dp)
                    ) { Text(tr("Unlock with fingerprint", "ফিঙ্গারপ্রিন্ট দিয়ে খুলুন")) }
                }
            }
        }
    }
}

/** new PIN সেট/বদল। আগের PIN থাকলে সেটি চাওয়া হয়। remove = true হলে শুধু বন্ধ করা। */
@Composable
private fun PinDialog(key: String, remove: Boolean = false, onDone: () -> Unit) {
    val exists = remember { Security.hasPin(key) }
    var old by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    GlassAlertDialog(
        onDismissRequest = onDone,
        title = { Text(if (remove) tr("Turn off app lock", "অ্যাপ লক বন্ধ") else if (key == APP_PIN) tr("App PIN", "অ্যাপ PIN") else tr("Vault PIN", "ভল্ট PIN")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (exists) PinField(old, tr("Current PIN", "বর্তমান PIN")) { old = it }
                if (!remove) {
                    PinField(new, tr("New PIN (4–12 digits)", "নতুন PIN (৪–১২ সংখ্যা)")) { new = it }
                    PinField(again, tr("Enter again", "আবার লিখুন")) { again = it }
                }
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val other = if (key == APP_PIN) VAULT_PIN else APP_PIN
                if (!remove && (new.length < 4 || new != again)) error = tr("New PINs don't match or are too short", "নতুন PIN মেলেনি বা খুব ছোট")
                else if (!remove && Security.matches(other, new)) error = tr("App and vault PINs must be different", "অ্যাপ ও ভল্টের PIN আলাদা হতে হবে")
                else {
                    val bad = if (exists) Security.tryPin(key, old) else null
                    if (bad != null) error = bad
                    else {
                        if (remove) Security.removePin(key) else Security.setPin(key, new)
                        onDone()
                    }
                }
            }) { Text(tr("OK", "ঠিক আছে")) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(tr("Cancel", "বাতিল")) } }
    )
}

@Composable
fun VaultGate(onBack: () -> Unit) {
    var tick by remember { mutableIntStateOf(0) }
    var creating by remember { mutableStateOf(false) }
    val hasPin = remember(tick) { Security.hasPin(VAULT_PIN) }
    Box(Modifier.fillMaxSize()) {
        if (hasPin) PinEntry(VAULT_PIN, tr("Hidden vault", "লুকানো ভল্ট")) { Security.vaultOpen = true }
        else GlassButton(primary = true, onClick = { creating = true }, modifier = Modifier.align(Alignment.Center)) {
            Text(tr("Create a vault PIN", "ভল্টের PIN তৈরি করুন"))
        }
        BackTextButton(onBack, Modifier.padding(8.dp))
    }
    if (creating) PinDialog(VAULT_PIN) { creating = false; tick++ }
}

@Composable
fun SecurityCard() {
    val activity = LocalContext.current as Activity
    var dialog by remember { mutableStateOf("") }
    var secure by remember { mutableStateOf(Security.blockScreenshots) }
    var paused by remember { mutableStateOf(Security.paused) }
    var after by remember { mutableStateOf(Security.lockAfterMs) }
    val appLock = remember(dialog) { Security.hasPin(APP_PIN) }
    val log = remember(dialog) { Security.entries() }

    GlassCard {
        SectionHeader(tr("Security", "নিরাপত্তা"))
        GlassButton(onClick = { dialog = "app" }) { Text(if (appLock) tr("Change app PIN", "অ্যাপ PIN বদলান") else tr("Turn on app lock", "অ্যাপ লক চালু করুন")) }
        Text(tr("Lock after leaving the app", "অ্যাপ থেকে বের হওয়ার পর লক"), Modifier.padding(vertical = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(30_000L to tr("30 sec", "৩০ সেকেন্ড"), 5 * 60_000L to tr("5 min", "৫ মিনিট")).forEach { (ms, label) ->
                GlassChip(selected = after == ms, onClick = { after = ms; Security.lockAfterMs = ms }, label = { Text(label) })
            }
            if (appLock) GlassChip(selected = false, onClick = { dialog = "off" }, label = { Text(tr("Lock off", "লক বন্ধ")) })
        }
        if (Security.hasPin(VAULT_PIN)) TextButton(onClick = { dialog = "vault" }) { Text(tr("Change vault PIN", "ভল্ট PIN বদলান")) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Block screenshots and recents preview", "স্ক্রিনশট ও রিসেন্ট প্রিভিউ ব্লক"), Modifier.weight(1f))
            Switch(checked = secure, onCheckedChange = {
                secure = it
                Security.blockScreenshots = it
                Security.applySecure(activity)
            })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Keep encrypted vault unlocked (testing)", "Encrypted Vault-এর লক সাময়িক বন্ধ"), Modifier.weight(1f))
            Switch(checked = paused, onCheckedChange = {
                if (it && appLock) dialog = "pause"
                else {
                    paused = it
                    Security.paused = it
                    if (!it) VaultSkip.clear(activity)
                }
            })
        }
        TextButton(onClick = { dialog = "log" }) { Text(tr("Failed attempt log (${log.size})", "ব্যর্থ চেষ্টার লগ (${log.size})")) }
    }

    when (dialog) {
        "app" -> PinDialog(APP_PIN) { dialog = "" }
        "off" -> PinDialog(APP_PIN, remove = true) { dialog = "" }
        "vault" -> PinDialog(VAULT_PIN) { dialog = "" }
        "pause" -> {
            var pin by remember { mutableStateOf("") }
            var error by remember { mutableStateOf("") }
            GlassAlertDialog(
                onDismissRequest = { dialog = "" },
                title = { Text(tr("Turn off vault lock", "ভল্টের লক সাময়িক বন্ধ")) },
                text = {
                    Column {
                        PinField(pin, tr("App PIN", "অ্যাপ PIN")) { pin = it }
                        if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val bad = Security.tryPin(APP_PIN, pin)
                        if (bad != null) error = bad
                        else { paused = true; Security.paused = true; dialog = "" }
                    }) { Text(tr("OK", "ঠিক আছে")) }
                },
                dismissButton = { TextButton(onClick = { dialog = "" }) { Text(tr("Cancel", "বাতিল")) } }
            )
        }
        "log" -> {
            val fmt = remember { SimpleDateFormat("dd/MM/yyyy hh:mm:ss a", Lang.locale) }
            GlassAlertDialog(
                onDismissRequest = { dialog = "" },
                title = { Text(tr("Failed attempt log", "ব্যর্থ চেষ্টার লগ")) },
                text = {
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(log.size) { i ->
                            val (time, what) = log[i].split("|", limit = 2)
                            Text("$what\n${fmt.format(Date(time.toLong()))}", Modifier.padding(vertical = 4.dp))
                        }
                        if (log.isEmpty()) item { Text(tr("No failed attempts.", "কোনো ব্যর্থ চেষ্টা নেই।")) }
                    }
                },
                confirmButton = { TextButton(onClick = { dialog = "" }) { Text(tr("OK", "ঠিক আছে")) } },
                dismissButton = { TextButton(onClick = { Security.clearLog(); dialog = "" }) { Text(tr("Delete", "মুছুন")) } }
            )
        }
    }
}

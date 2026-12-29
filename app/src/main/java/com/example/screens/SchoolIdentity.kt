package com.example.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.firebase.FirebaseException
import com.google.firebase.auth.*
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await

private suspend fun identity(action: String, vararg fields: Pair<String, String>): Map<*, *> {
    val api = FirebaseFunctions.getInstance("us-central1").getHttpsCallable("schoolIdentity")
    return api.call(mapOf("action" to action, *fields)).await().data as Map<*, *>
}

private fun Exception.notice() = when (this) {
    is FirebaseAuthUserCollisionException -> "This number belongs to another account. Contact school support."
    is FirebaseAuthInvalidCredentialsException -> "Check the number or request a new SMS code."
    is FirebaseFunctionsException -> when (code) {
        FirebaseFunctionsException.Code.PERMISSION_DENIED -> "Access denied. Check your account or refresh."
        FirebaseFunctionsException.Code.NOT_FOUND -> "Assignment or verification service unavailable."
        FirebaseFunctionsException.Code.INVALID_ARGUMENT -> "Check your phone number and registration details."
        else -> "School service unavailable. Please retry."
    }
    else -> "Could not complete verification. Check your connection and try again."
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

@Composable
private fun VerifyNumber(ownerUid: String? = null, done: () -> Unit) {
    val activity = LocalContext.current.activity()
    val scope = rememberCoroutineScope()
    var number by rememberSaveable { mutableStateOf("") }
    var challenge by rememberSaveable { mutableStateOf<String?>(null) }
    var code by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(sending, attempt) {
        if (sending) {
            delay(65000)
            if (sending) { sending = false; attempt++; error = "Request a new code." }
        }
    }
    fun verify(credential: PhoneAuthCredential) {
        if (checking || !scope.isActive) return
        checking = true
        scope.launch {
            try {
                val auth = FirebaseAuth.getInstance()
                if (ownerUid == null) {
                    auth.signInWithCredential(credential).await()
                } else {
                    val user = checkNotNull(auth.currentUser)
                    check(user.uid == ownerUid && user.phoneNumber.isNullOrBlank())
                    user.linkWithCredential(credential).await()
                    user.getIdToken(true).await()
                }
                attempt++
                done()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.notice() }
            finally { checking = false; sending = false }
        }
    }
    val busy = sending || checking
    OutlinedTextField(number, { number = it.take(20) }, label = { Text("Kenyan mobile number") },
        singleLine = true, enabled = !busy && challenge == null)
    if (challenge == null) {
        Text("Firebase will verify this number by SMS. Standard rates may apply.")
        Button(enabled = !busy && activity != null, onClick = {
            val phone = number.replace(Regex("[\\s-]"), "").removePrefix("+")
            val full = if (phone.startsWith("0")) "254" + phone.drop(1) else phone
            if (!Regex("254[17][0-9]{8}").matches(full)) {
                error = "Enter a number starting with 07 or 01."
            } else {
                sending = true
                error = ""
                val current = ++attempt
                val callbacks = object : PhoneAuthProvider.OnVerificationStateChangedCallbacks() {
                    override fun onVerificationCompleted(value: PhoneAuthCredential) {
                        if (current == attempt) verify(value)
                    }
                    override fun onVerificationFailed(e: FirebaseException) {
                        if (current == attempt) { sending = false; error = e.notice() }
                    }
                    override fun onCodeSent(id: String, token: PhoneAuthProvider.ForceResendingToken) {
                        if (current == attempt) { challenge = id; sending = false }
                    }
                }
                try {
                    PhoneAuthProvider.verifyPhoneNumber(PhoneAuthOptions.newBuilder(FirebaseAuth.getInstance())
                        .setPhoneNumber("+$full").setTimeout(60L, TimeUnit.SECONDS)
                        .setActivity(checkNotNull(activity)).setCallbacks(callbacks).build())
                } catch (e: Exception) { sending = false; error = e.notice() }
            }
        }) { Text(if (busy) "Verifying…" else "Send SMS code") }
    } else {
        OutlinedTextField(code, { code = it.filter(Char::isDigit).take(6) },
            label = { Text("Six-digit code") }, enabled = !busy)
        Button(enabled = !busy && code.length == 6, onClick = {
            challenge?.let { verify(PhoneAuthProvider.getCredential(it, code)) }
        }) { Text("Verify number") }
        TextButton(enabled = !busy, onClick = { attempt++; code = ""; challenge = null; error = "" }) {
            Text("Change number or request a new code")
        }
    }
    if (error.isNotEmpty()) Text(error)
}

@Composable
internal fun PhonePortal(modifier: Modifier, close: () -> Unit) {
    var signedIn by remember { mutableStateOf(FirebaseAuth.getInstance().currentUser != null) }
    var message by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    var assignments by remember { mutableStateOf<List<Map<*, *>>>(emptyList()) }
    fun leave() {
        FirebaseAuth.getInstance().signOut()
        close()
    }
    BackHandler { leave() }
    Surface(modifier.fillMaxSize()) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("School access", style = MaterialTheme.typography.headlineSmall)
            if (!signedIn) {
                Text("Use the number your school registered for you.")
                VerifyNumber { signedIn = true }
            } else {
                LaunchedEffect(retry) {
                    assignments = emptyList()
                    message = "Checking school assignments…"
                    try {
                        val roles = identity("match")["roles"] as List<*>
                        assignments = roles.filterIsInstance<Map<*, *>>()
                        message = if (assignments.isEmpty()) "No active assignment. Ask your school to check your number." else ""
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { message = e.notice() }
                }
                if (message.isNotEmpty()) Text(message)
                for (item in assignments) {
                    key(item["schoolId"], item["role"]) {
                        TripPanel(item["schoolId"].toString(), item["school"].toString(), item["role"].toString())
                    }
                }
                TextButton(onClick = { retry++ }) { Text("Refresh assignments") }
            }
            TextButton(onClick = { leave() }) { Text(if (signedIn) "Sign out" else "Back") }
        }
    }
}

@Composable
internal fun SchoolCheck(uid: String, approved: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var linked by remember { mutableStateOf(!FirebaseAuth.getInstance().currentUser?.phoneNumber.isNullOrBlank()) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("parent") }
    var certificate by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            certificate = ""
            try {
                certificate = withContext(Dispatchers.IO) {
                    val input = checkNotNull(context.contentResolver.openInputStream(uri))
                    val bytes = java.io.ByteArrayOutputStream()
                    input.use {
                        val block = ByteArray(8192)
                        while (true) {
                            val count = it.read(block)
                            if (count < 0) break
                            require(bytes.size() + count <= 524288)
                            bytes.write(block, 0, count)
                        }
                    }
                    Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
                }
                notice = "Certificate selected"
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { notice = "Choose a JPEG up to 512 KB." }
            finally { busy = false }
        }
    }
    fun send(action: String) {
        if (busy) return
        busy = true
        notice = ""
        scope.launch {
            try {
                val reply = when (action) {
                    "submit" -> identity(action, "location" to location, "certificate" to certificate)
                    "status" -> identity(action)
                    else -> identity(action, "phone" to phone, "role" to role)
                }
                status = reply["status"].toString()
                certificate = ""
                if (action == "assign") notice = "Role assigned"
                if (action == "revoke") notice = "Role removed"
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { notice = e.notice() }
            finally { busy = false }
        }
    }
    LaunchedEffect(uid) { send("status") }
    Text("School verification", style = MaterialTheme.typography.titleMedium)
    if (notice.isNotEmpty()) Text(notice)
    if (busy) LinearProgressIndicator()
    when (status) {
        "approved" -> {
            Text("Verified school • Manage phone access")
            OutlinedTextField(phone, { phone = it.take(20) }, label = { Text("Member phone") })
            listOf("parent", "driver", "attendant", "coordinator", "headteacher").forEach { option ->
                FilterChip(selected = option == role, onClick = { role = option }, label = { Text(option) })
            }
            Button(enabled = !busy, onClick = { send("assign") }) { Text("Assign role") }
            TextButton(enabled = !busy, onClick = { send("revoke") }) { Text("Revoke role") }
            approved()
        }
        "pending" -> Text("Submitted for review. Refresh after the platform owner checks your details.")
        "unverified", "rejected" -> {
            if (status == "rejected") Text("Review declined. Check your details and resubmit.")
            Text("Verify your school before adding students or operating routes. Your account email and verified phone are the official contacts.")
            if (!linked) {
                Text("Link the school number to this account. It can also be used to sign in.")
                VerifyNumber(uid) { linked = true }
            } else {
                OutlinedTextField(location, { location = it.take(180) }, label = { Text("School location") })
                OutlinedButton(enabled = !busy, onClick = { picker.launch("image/jpeg") }) {
                    Text("Choose registration certificate (JPEG, up to 512 KB)")
                }
                Button(enabled = !busy && location.trim().length >= 2 && certificate.isNotEmpty(),
                    onClick = { send("submit") }) { Text("Submit for review") }
            }
        }
    }
    TextButton(enabled = !busy, onClick = { send("status") }) { Text("Refresh verification") }
}

@Composable
internal fun SchoolReview() {
    val scope = rememberCoroutineScope()
    var item by remember { mutableStateOf<Map<*, *>>(emptyMap<String, String>()) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    fun review(decision: String?) {
        busy = true
        scope.launch {
            try {
                if (decision != null) {
                    identity("decide", "schoolId" to item["schoolId"].toString(),
                        "version" to item["version"].toString(), "decision" to decision)
                    item = emptyMap<String, String>()
                }
                item = identity("next")
                notice = if (item.isEmpty()) "No pending schools" else ""
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { notice = e.notice() }
            finally { busy = false }
        }
    }
    OutlinedButton(enabled = !busy, onClick = { review(null) }) { Text("Review pending schools") }
    if (notice.isNotEmpty()) Text(notice)
    if (item.isNotEmpty()) {
        listOf("name", "administrator", "location", "email", "phone").forEach { Text(item[it].toString()) }
        val image = remember(item) {
            runCatching {
                val bytes = Base64.decode(item["certificate"].toString(), Base64.DEFAULT)
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 1600) opts.inSampleSize *= 2
                opts.inJustDecodeBounds = false
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
            }.getOrNull()
        }
        if (image != null) Image(image, "School certificate", Modifier.fillMaxWidth())
        else Text("Certificate unreadable")
        Button(enabled = !busy && image != null, onClick = { review("approved") }) { Text("Approve school") }
        TextButton(enabled = !busy, onClick = { review("rejected") }) { Text("Reject submission") }
    }
}

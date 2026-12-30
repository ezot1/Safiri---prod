package com.example.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctionsException
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import java.util.UUID

private typealias Row = Map<*, *>
private fun Row.rows(k: String) = (get(k) as? List<*>)?.filterIsInstance<Row>().orEmpty()
private fun Row.num(k: String) = (get(k) as? Number)?.toLong() ?: 0L
private fun Context.recentFix(): Payload {
    if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED)
        return emptyMap()
    val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val fix = lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
        .maxByOrNull { it.elapsedRealtimeNanos } ?: return emptyMap()
    if (SystemClock.elapsedRealtimeNanos()-fix.elapsedRealtimeNanos !in 0L..120000000000L) return emptyMap()
    return mapOf("lat" to fix.latitude,"lng" to fix.longitude)
}

@Composable
internal fun TripPanel(schoolId: String, school: String, role: String) {
    val context = LocalContext.current
    val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
    val scope = rememberCoroutineScope()
    val base = mapOf("role" to role, "schoolId" to schoolId)
    var trips by remember { mutableStateOf<List<Row>>(emptyList()) }
    var pending by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var notice by remember { mutableStateOf("") }
    var offline by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var serverTime by remember { mutableLongStateOf(0L) }
    var token by remember { mutableStateOf("") }
    var wallTime by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (isActive) { delay(5000); wallTime=System.currentTimeMillis() } }
    var confirmation by remember { mutableStateOf<Pair<String,Payload>?>(null) }
    val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notice = if (it) "Only a recent location is attached to SOS." else "SOS can still be sent without GPS."
    }
    fun send(fields: Payload) {
        if (busy) return
        busy = true
        val action = fields["action"]
        val request = base + fields + mapOf("eventId" to UUID.randomUUID().toString())
        scope.launch {
            try {
                if (action in listOf("board","absent","release","waiting","transfer")) {
                    withContext(Dispatchers.IO) { TripQueue.enqueue(context,uid,request) }
                    pending = withContext(Dispatchers.IO) { TripQueue.list(context,uid,schoolId) }
                    notice = if(action=="waiting") "Keep the child supervised. If offline call the guardian and school now."
                        else "Recorded locally. Check pending entries for sync status."
                    launch(Dispatchers.IO) { TripQueue.sync(context); withContext(Dispatchers.Main) { revision++ } }
                } else {
                    val gps = if (action=="sos") context.recentFix() else emptyMap()
                    tripApi(request + gps)
                    notice = when {
                        action=="sos" && gps.isEmpty() -> "SOS recorded without GPS. Call the coordinator."
                        action=="sos" -> "SOS recorded with a recent location. Call the coordinator."
                        else -> "Saved."
                    }
                }
                revision++
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                notice = if (e is FirebaseFunctionsException && e.code == FirebaseFunctionsException.Code.FAILED_PRECONDITION)
                    e.message ?: "Check the current roster." else "Save unconfirmed. Check pending events and call the school if urgent."
            } finally { busy=false }
        }
    }
    LaunchedEffect(uid,schoolId) {
        if (role=="attendant") TripQueue.schedule(context)
        try { token = withTimeoutOrNull(5000) { FirebaseMessaging.getInstance().token.await() }.orEmpty() }
        catch (e: CancellationException) { throw e } catch (_: Exception) { token="" }
    }
    LaunchedEffect(revision,token) {
        while (isActive) {
            try {
                if(role=="attendant") pending=withContext(Dispatchers.IO){ TripQueue.list(context,uid,schoolId) }
                val reply=withTimeoutOrNull(12000) { tripApi(base + mapOf("action" to "list","device" to token)) }
                if (reply==null) offline=true else {
                    trips=reply.rows("trips")
                    serverTime=reply.num("now")
                    offline=false
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                offline=true
                if (e is FirebaseFunctionsException && e.code in listOf(
                    FirebaseFunctionsException.Code.PERMISSION_DENIED,FirebaseFunctionsException.Code.UNAUTHENTICATED)) {
                    trips=emptyList()
                    notice="Access unavailable. Check your assignment."
                }
            }
            delay(15000)
        }
    }
    fun call(phone: String, sms: Boolean=false) {
        val intent=if(sms) Intent(Intent.ACTION_SENDTO,Uri.parse("smsto:+$phone"))
            .putExtra("sms_body","Safiri urgent trip issue. Please call me now.")
        else Intent(Intent.ACTION_DIAL,Uri.parse("tel:+$phone"))
        runCatching { context.startActivity(intent) }.onFailure { notice="Contact the school on +$phone" }
    }
    @Composable fun action(label: String, t: Row, op: String, s: Row?=null, more: Payload=emptyMap()) {
        val child = if(s==null) emptyMap() else mapOf("student" to s["id"].toString(),"version" to s.num("version"))
        OutlinedButton(enabled=!busy, onClick={
            val payload=mapOf("trip" to t["id"].toString(),"action" to op)+child+more
            if(op in listOf("board","ack","sos")) send(payload)
            else confirmation = (label + (s?.let { " • "+it["name"] } ?: "")) to payload
        }) { Text(label) }
    }
    confirmation?.let { (label, request) ->
        AlertDialog(onDismissRequest={confirmation=null}, title={Text(label)},
            confirmButton={TextButton(onClick={confirmation=null;send(request)}){Text("Confirm")}},
            dismissButton={TextButton(onClick={confirmation=null}){Text("Cancel")}})
    }
    Text("$school • $role",style=MaterialTheme.typography.titleLarge)
    if(offline) Text("Offline or service unavailable. Last known records shown. For emergencies use the phone or SMS now.",color=MaterialTheme.colorScheme.error)
    if(notice.isNotBlank()) Text(notice)
    if(role=="parent") AbsencePlan(schoolId,revision,busy,::send)
    if(role=="parent") FamilyFees(schoolId,uid,revision)
    if(role=="attendant") {
        Text("${pending.size} pending attendance entries")
        pending.forEach { row ->
            val name=trips.find { it["id"]==row.optString("trip") }?.rows("students")
                ?.find { it["id"]==row.optString("student") }?.get("name") ?: "Student"
            Text("$name • ${row.optString("action")} • ${row.optString("error","Waiting to sync")}")
            if(row.has("error")) TextButton(onClick={scope.launch {
                withContext(Dispatchers.IO) { TripQueue.dismiss(context,uid,row.getString("eventId")) }
                revision++
            }}) { Text("Reviewed rejected entry") }
        }
    }
    TextButton(onClick={revision++;if(role=="attendant")TripQueue.schedule(context)}){Text("Refresh trips")}
    if(trips.isEmpty() && !offline) Text(if(serverTime==0L)"Checking trips…" else "No active trips")
    trips.forEach { t -> key(t["id"]) {
        HorizontalDivider()
        Text("Bus ${t["plate"]} • ${t.rows("students").size} visible students",style=MaterialTheme.typography.titleMedium)
        LiveJourney(schoolId,role,t,wallTime,offline,busy,::send)
        val phone=t["coordinator"].toString()
        TextButton(onClick={call(phone)}){Text("Call coordinator")}
        TextButton(onClick={call(phone,true)}){Text("Emergency SMS • open messages")}
        val sos=t["sos"] as? Row
        if(sos!=null) {
            Text("SOS • ${sos["category"]}",color=MaterialTheme.colorScheme.error)
            (sos["location"] as? Row)?.let { Text("Last reported GPS: ${it["lat"]}, ${it["lng"]}") }
        }
        t.rows("alerts").filter { it["travel"]!=true }.forEach { a ->
            val who=t.rows("students").find { it["id"]==a["student"] }?.get("name")
            Text(a["type"].toString().replace('_',' ')+(who?.let{" • $it"}?:""),color=MaterialTheme.colorScheme.error)
            if(a["acknowledged"]!=true) action("Acknowledge",t,"ack",more=mapOf("alert" to a["id"].toString()))
            if(a["call"]==true) {
                Text("Response overdue. Call the school or outstanding contacts.")
                (a["pending"] as? List<*>)?.forEach { p -> TextButton(onClick={call(p.toString())}) { Text("Call +$p") } }
            }
        }
        if(role in listOf("driver","attendant") && sos==null) {
            var expanded by remember { mutableStateOf(false) }
            Button(onClick={expanded=!expanded},colors=ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.error)) {Text("SOS")}
            if(expanded){
                Text("Choose to send immediately. A recent GPS fix is included if available.")
                listOf("medical","accident","security","breakdown","other").forEach { category ->
                    action("Send SOS • $category",t,"sos",more=mapOf("category" to category))
                }
                TextButton(onClick={location.launch(Manifest.permission.ACCESS_COARSE_LOCATION)}){Text("Allow location for SOS")}
            }
        }
        val replacement=t["replacement"].toString()
        if(replacement.isNotBlank()) Text("Confirm each transfer to $replacement")
        t.rows("students").forEach { remote -> key(remote["id"],remote["version"]) {
            val queued=pending.filter { it.optString("trip")==t["id"] && it.optString("student")==remote["id"] }
            val s=remote.entries.associate { it.key.toString() to it.value }.toMutableMap()
            // Keep both boarding and drop-off usable when connectivity is lost mid-trip.
            for (entry in queued) {
                if(entry.has("error") || entry.optLong("version")!=s.num("version")) continue
                when(entry.optString("action")) {
                    "board" -> s["state"]="aboard"
                    "absent" -> s["state"]="absent"
                    "release" -> s["state"]="released"
                    "waiting" -> s["waitUntil"]=entry.optLong("capturedAt")+300000
                    "transfer" -> s["transferred"]=true
                }
                s["version"]=s.num("version")+1
            }
            val status=s["state"].toString()
            val check=s["check"].toString()
            val nominee=s["substitute"].toString()
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Text("${s["name"]} • $status",style=MaterialTheme.typography.titleMedium)
                    if(queued.isNotEmpty())Text("Local record • awaiting sync or review")
                    if(check.isNotBlank())Text("Bus check • $check")
                    if(nominee.isNotBlank())Text("Substitute: $nominee • "+if(s["verified"]==true)"verified" else "awaiting school review")
                    if(s.num("waitUntil")>0L) {
                        if(maxOf(serverTime,wallTime)>=s.num("waitUntil"))Text("Follow emergency plan: ${s["plan"]}")
                        else Text("Keep the child supervised. Five-minute wait in progress. Plan: ${s["plan"]}")
                    }
                    when(role) {
                        "attendant" -> when {
                            queued.any { it.has("error") } -> Text("Check pending entries before continuing.")
                            check=="inspect" -> {
                                Text("Physically check the bus now.")
                                action("Checked bus • child located",t,"found",s)
                                action("Checked bus • child missing",t,"missing",s)
                            }
                            check=="safe" -> action("Close after guardian confirmation",t,"close",s)
                            check.isNotBlank() -> if(check!="closed") Text("Awaiting guardian confirmation")
                            status=="expected" && sos==null -> {
                                action("Board",t,"board",s)
                                action("Mark absent",t,"absent",s)
                            }
                            status=="aboard" && replacement.isNotBlank() -> if(s["transferred"]!=true)
                                action("Confirmed aboard $replacement",t,"transfer",s) else Text("Transfer confirmed")
                            status=="aboard" -> {
                                action("Handed to ${s["guardianName"]}",t,"release",s,mapOf("to" to "guardian"))
                                if(s["verified"]==true)action("Handed to $nominee",t,"release",s,mapOf("to" to "substitute"))
                                if(s.num("waitUntil")==0L)action("No authorised collector",t,"waiting",s)
                            }
                            else -> Unit
                        }
                        "parent" -> {
                            if(check in listOf("missing","found"))action("I confirm my child is safe",t,"safe",s)
                            if(check.isBlank() && status in listOf("expected","aboard")){
                                var name by remember { mutableStateOf("") }
                                OutlinedTextField(name,{name=it.take(100)},label={Text("Substitute's full name")})
                                if(name.trim().length>=2)action("Request school verification",t,"nominate",s,mapOf("name" to name))
                            }
                        }
                        "coordinator","headteacher" -> if(nominee.isNotBlank() && s["verified"]!=true && check.isBlank())
                            action("I verified $nominee",t,"verify",s)
                    }
                }
            }
        }}
        if(role=="attendant" && t["ending"]!=true && replacement.isBlank() &&
            pending.none { it.optString("trip")==t["id"] }) action("Begin end-of-trip bus check",t,"endCheck")
    }}
}

@Composable
private fun FamilyFees(school:String,uid:String,revision:Int){
    var open by remember(school,uid){mutableStateOf(false)}
    TextButton(onClick={open=!open}){Text("Transport fees and receipts")}
    if(!open)return
    var mode by remember(school,uid,revision){mutableStateOf("")}
    var data by remember(school,uid,revision){mutableStateOf<Row?>(null)}
    var error by remember(school,uid,revision){mutableStateOf(false)}
    LaunchedEffect(school,uid,revision){
        try{
            val fields=mapOf("action" to "fees","role" to "parent","schoolId" to school)
            data=tripApi(fields)
            try{mode=checkoutCall(fields)["mode"] as? String ?: ""}
            catch(e:CancellationException){throw e}
            catch(_:Exception){mode=""}
        }catch(e:CancellationException){throw e}
        catch(_:Exception){error=true}
    }
    if(error)Text("Fees unavailable. Contact your school.")
    else if(data==null)Text("Checking your account…")
    data?.let { summary ->
        if(summary.rows("invoices").isEmpty())Text("No transport invoices.")
        summary.rows("invoices").forEach { bill ->
            Text("${bill["name"]} • ${bill["term"]}",style=MaterialTheme.typography.titleMedium)
            Text("${bill["status"]} • Due ${bill["due"]}")
            Text("KES ${bill.num("total")} • Paid ${bill.num("paid")} • Balance ${bill.num("balance")}")
            if(bill.num("balance")>0 && bill["reminder"]!=null)Text("School reminder • ${bill["reminder"]}")
            if(bill.num("balance")>0 && mode in listOf("sandbox","live"))key(bill["id"]){
                Checkout(school,bill,mode)
            }
            summary.rows("receipts").filter{it["invoice"]==bill["id"]}.forEach{ entry ->
                Text("${entry["date"]} • ${entry["channel"]} • KES ${entry.num("amount")}")
                Text("Receipt ${entry["receipt"]}",style=MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
        }
    }
}

private suspend fun checkoutCall(fields:Payload):Row =
    com.google.firebase.functions.FirebaseFunctions.getInstance("us-central1")
        .getHttpsCallable("transportCheckout").call(fields).await().data as Row

@Composable
private fun Checkout(school:String,bill:Row,mode:String){
    val scope=rememberCoroutineScope()
    val context=LocalContext.current
    val balance=bill.num("balance")
    var amount by remember(bill["id"],balance){mutableStateOf(balance.toString())}
    var pending by remember{mutableStateOf(false)}
    var notice by remember{mutableStateOf("")}
    OutlinedTextField(value=amount,onValueChange={amount=it.filter(Char::isDigit).take(8)},
        label={Text("Instalment in KES")},enabled=!pending)
    val value=amount.toLongOrNull()?:0L
    Button(enabled=!pending && value in 1L..balance,onClick={
        pending=true
        scope.launch{
            try{
                val response=checkoutCall(mapOf("schoolId" to school,"role" to "parent","action" to "checkout",
                    "invoice" to bill["id"].toString(),"amount" to value,"mode" to mode))
                val uri=Uri.parse(response["url"].toString())
                val host=if(mode=="sandbox")"cybqa.pesapal.com" else "pay.pesapal.com"
                check(uri.scheme=="https" && uri.host==host && response["mode"]==mode)
                context.startActivity(Intent(Intent.ACTION_VIEW,uri))
                notice=if(mode=="sandbox")"Test only. The balance will stay unchanged." else "Reopen receipts before retrying."
            }catch(e:CancellationException){throw e}
            catch(_:Exception){notice="Check receipts or contact the school before retrying."}
            finally{pending=false}
        }
    }){Text(if(mode=="sandbox")"Open test checkout" else "Continue to Pesapal • KES $value")}
    if(notice.isNotEmpty())Text(notice)
}

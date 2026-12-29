package com.example.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.location.SchoolLocationService
import com.example.location.DriverLocationTracker
import kotlinx.coroutines.CancellationException
import java.text.DateFormat
import java.util.Date

private typealias DataRow = Map<*, *>
private fun DataRow.items(key:String)=(get(key) as? List<*>)?.filterIsInstance<DataRow>().orEmpty()
private fun DataRow.value(key:String)=(get(key) as? Number)?.toDouble() ?: 0.0

@Composable
private fun RoutePlot(fix:DataRow?, stops:List<DataRow>, fresh:Boolean){
    val points=stops+listOfNotNull(fix)
    if(points.isEmpty())return
    val x=points.map{it.value("lng")}
    val y=points.map{it.value("lat")}
    val ink=MaterialTheme.colorScheme.onSurfaceVariant
    val background=MaterialTheme.colorScheme.surfaceVariant
    Canvas(Modifier.fillMaxWidth().height(164.dp).semantics{
        contentDescription="North up. ${stops.size} assigned stops. Bus ${if(fresh)"live" else "unavailable or stale"}."
    }){
        drawRect(background)
        val scale=minOf(size.width/((x.max()-x.min()).coerceAtLeast(.002)),
            size.height/((y.max()-y.min()).coerceAtLeast(.002)))*0.76
        fun point(i:Int)=Offset(center.x+((x[i]-(x.min()+x.max())/2)*scale).toFloat(),
            center.y-((y[i]-(y.min()+y.max())/2)*scale).toFloat())
        for(i in 1..7){
            val f=i/8f
            drawLine(ink.copy(alpha=.10f),Offset(size.width*f,0f),Offset(size.width*f,size.height))
            drawLine(ink.copy(alpha=.10f),Offset(0f,size.height*f),Offset(size.width,size.height*f))
        }
        stops.indices.forEach { i ->
            if(i>0)drawLine(ink.copy(alpha=.5f),point(i-1),point(i),2.dp.toPx())
            drawCircle(ink,5.dp.toPx(),point(i))
        }
        if(fix!=null){
            val p=point(points.lastIndex)
            drawCircle(Color.White,11.dp.toPx(),p)
            drawCircle(if(fresh)Color(0xFF007969) else Color.Gray,8.dp.toPx(),p)
        }
    }
}

@Composable
internal fun LiveJourney(school:String,role:String,trip:DataRow,wall:Long,offline:Boolean,busy:Boolean,
                         send:(Payload)->Unit){
    val live=trip["tracking"] as? DataRow ?: return
    val context=LocalContext.current
    val fix=live["fix"] as? DataRow
    val at=fix?.value("at")?.toLong() ?: 0L
    val fresh=live["fresh"]==true && !offline && wall-at in -5000L..45000L
    val stops=live.items("stops")
    val tripId=trip["id"].toString()
    val bus=trip["bus"].toString()
    val crew=role=="driver"||role=="attendant"
    val sharing by SchoolLocationService.active.collectAsState()
    var warning by remember { mutableStateOf("") }
    var sw by remember { mutableStateOf(false) }
    fun start(){
        runCatching{SchoolLocationService.start(context,school,tripId,bus,role)}
            .onFailure{warning="Unable to share location. Check phone settings."}
    }
    fun post(op:String,more:Payload=emptyMap())=send(mapOf("action" to op,"trip" to tripId)+more)
    val grant=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()){
        if(DriverLocationTracker.hasLocationPermission(context))start() else warning="Location permission is needed for GPS."
    }
    RoutePlot(fix,stops,fresh)
    TextButton(onClick={sw=!sw}){Text(if(sw)"English" else "Kiswahili")}
    if(fix!=null){
        Text("${if(fresh)"● Live" else "Last known"} • ${fix["source"]} • ${DateFormat.getTimeInstance().format(Date(at))}")
        TextButton(onClick={
            val coords="${fix["lat"]},${fix["lng"]}"
            runCatching{ context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("geo:$coords?q=$coords"))) }
                .onFailure { warning="No map application installed." }
        }){Text(if(sw)"Fungua ramani" else "Open location in Maps")}
    }
    if(!fresh)Text(if(sw)"GPS haipatikani. Muda wa kuwasili haujulikani." else "GPS unavailable. Arrival estimates paused.")
    stops.forEach { p ->
        val minutes=(p["minutes"] as? Number)?.toInt()
        val eta=when {
            !fresh -> "—"
            minutes==0 -> if(sw)"Limefika" else "Arrived"
            minutes==null -> "—"
            else -> if(sw)"Dakika $minutes" else "About $minutes min"
        }
        Text("${p["name"]} • $eta",style=MaterialTheme.typography.titleMedium)
    }
    if(live["deviated"]==true) Text("Possible route deviation",color=MaterialTheme.colorScheme.error)
    (live["diversion"] as? DataRow)?.let { Text("Diversion • ${it["status"]} ${it["reason"]}") }
    if(crew){
        if(sharing?.first==tripId){
            OutlinedButton(onClick={SchoolLocationService.stop(context)}){Text("Stop sharing GPS")}
        }else{
            Text(if(role=="driver")"Share this phone’s location for this trip." else "Share backup GPS during this trip. It takes over if the primary signal fails.")
            Button(onClick={
                if(DriverLocationTracker.hasLocationPermission(context))start()
                else grant.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION))
            }){Text(if(role=="driver")"Start trip GPS" else "Enable backup GPS")}
        }
    }
    if(warning.isNotEmpty())Text(warning)
    if(role=="parent"){
        var levels by remember(live["thresholds"]){mutableStateOf((live["thresholds"] as? List<*>)?.joinToString(",").orEmpty())}
        OutlinedTextField(levels,{levels=it.take(16)},label={Text("Alert minutes • 0 for arrival")})
        val tokens=levels.split(",").map{it.trim()}.filter{it.isNotEmpty()}
        val times=tokens.mapNotNull{it.toIntOrNull()}
        Button(enabled=!busy&&tokens.size==times.size&&times.size<=5&&times.all{it in 0..60},
            onClick={post("preferences",mapOf("levels" to times))}){Text(if(times.isEmpty())"Mute arrival alerts" else "Save trip alerts")}
    }
    if(role=="coordinator"){
        val order=live["suggestion"] as? List<*>
        if(!order.isNullOrEmpty()){
            Text("Nearest stops: "+order.joinToString(" → "){ id->stops.find{it["id"]==id}?.get("name").toString() })
            Button(enabled=!busy&&fresh,onClick={post("approveRoute",mapOf("order" to order))}){Text("Approve stop order")}
        }
    }
    if(role=="driver" && (!fresh||live["canMessage"]!=true)){
        Text("Messages locked until stopped with a fresh speed reading.")
        return
    }
    if(crew){
        val alternative=live["alternative"] as? List<*>
        if(!alternative.isNullOrEmpty()){
            Text("Approved alternative: "+alternative.joinToString(" → "){ id->stops.find{it["id"]==id}?.get("name").toString() })
            OutlinedButton(enabled=!busy,onClick={post("useAlternative",mapOf("order" to alternative))}){Text("Use approved alternative")}
        }
        var reason by remember{mutableStateOf("")}
        OutlinedTextField(reason,{reason=it.take(180)},label={Text("Diversion reason")})
        if(reason.trim().length>=2){
            OutlinedButton(enabled=!busy,onClick={post("divert",mapOf("reason" to reason))}){Text("Request diversion")}
            OutlinedButton(enabled=!busy,onClick={post("divert",mapOf("reason" to reason,"urgent" to true))}){Text("Report urgent detour")}
        }
    }
    var chat by remember { mutableStateOf(false) }
    TextButton(onClick={chat=!chat}){Text(if(sw)"Ujumbe" else "Trip messages")}
    if(chat){
        live.items("messages").forEach{Text("${it["role"]} • ${it[if(sw)"sw" else "en"]}")}
        val active=trip.items("students").filter{it["state"] in listOf("expected","aboard")}
        val targets=if(role=="driver")listOf(mapOf("id" to "crew","name" to "Trip crew")) else active
        targets.forEach { s -> key(s["id"]){
            var draft by remember{mutableStateOf("")}
            Text(s["name"].toString())
            val phrases=if(sw)mapOf("ready" to "Tumefika kituoni.","late" to "Tumechelewa.","call" to "Tafadhali piga simu shuleni.")
                else mapOf("ready" to "We are at the stop.","late" to "We are running late.","call" to "Please call the school.")
            phrases.forEach{ (id,label) ->
                TextButton(enabled=!busy,onClick={post("message",mapOf("student" to s["id"].toString(),"phrase" to id))}){Text(label)}
            }
            if(role!="driver"){
                OutlinedTextField(draft,{draft=it.take(240)},label={Text(if(sw)"Ujumbe kwa familia na shule" else "Family and school message")})
                Button(enabled=!busy&&draft.trim().length>1,onClick={
                    post("message",mapOf("student" to s["id"].toString(),"text" to draft))
                }){Text(if(sw)"Tuma" else "Send")}
            }
        }}
    }
}

@Composable
internal fun AbsencePlan(school:String,revision:Int,busy:Boolean,send:(Payload)->Unit){
    var show by remember{mutableStateOf(false)}
    TextButton(onClick={show=!show}){Text("Report or review absences")}
    if(!show)return
    var schedule by remember { mutableStateOf<DataRow?>(null) }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(school,revision){
        try{
            schedule=tripApi(mapOf("action" to "schedule","role" to "parent","schoolId" to school))
            error=""
        }catch(e:CancellationException){throw e}
        catch(_:Exception){error="Unable to load absence records.";schedule=null}
    }
    if(error.isNotEmpty())Text(error)
    schedule?.items("absences")?.forEach{ a ->
        Text("${a["name"]} • ${a["from"]} – ${a["until"]} • ${a["period"]} • "+ if(a["acknowledged"]==true)"School confirmed" else "Sent")
    }
    schedule?.items("students")?.forEach{ s -> key(s["id"]){
        var start by remember{mutableStateOf("")}
        var end by remember{mutableStateOf("")}
        var period by remember{mutableStateOf("both")}
        var weekly by remember{mutableStateOf(false)}
        Text(s["name"].toString())
        OutlinedTextField(start,{start=it.take(10)},label={Text("From • YYYY-MM-DD")})
        OutlinedTextField(end,{end=it.take(10)},label={Text("Until • leave blank for one day")})
        listOf("morning","afternoon","both").forEach{ item->
            FilterChip(selected=period==item,onClick={period=item},label={Text(item)})
        }
        FilterChip(selected=weekly,onClick={weekly=!weekly},label={Text("Repeat on this weekday")})
        Button(enabled=!busy&&start.length==10,onClick={
            send(mapOf("action" to "absence","student" to s["id"].toString(),"from" to start,
                "until" to end.ifBlank{start},"period" to period,"weekly" to weekly))
        }){Text("Send absence notice")}
    }}
}

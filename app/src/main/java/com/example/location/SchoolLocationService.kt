package com.example.location

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.example.notifications.SafiriNotificationManager
import com.example.screens.tripApi
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

// School-specific trips never write to the legacy driver's fleet collection.
class SchoolLocationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val listener = FirebaseAuth.AuthStateListener { auth ->
        if (auth.currentUser?.uid != owner) stopSelf()
    }
    private var owner: String? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val values = listOf("schoolId","trip","role","bus").associateWith { intent?.getStringExtra(it).orEmpty() }
        val user = FirebaseAuth.getInstance().currentUser
        if (intent?.action != START || user == null || values.values.any { it.isEmpty() } ||
            !DriverLocationTracker.hasLocationPermission(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        owner = user.uid
        val label = if (values["role"]=="attendant") "Backup GPS" else "Driver GPS"
        try {
            SafiriNotificationManager.ensureChannels(this)
            val stop = PendingIntent.getService(this, 74, Intent(this,SchoolLocationService::class.java)
                .setAction(STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val note = NotificationCompat.Builder(this,SafiriNotificationManager.CHANNEL_LOCATION_TRACKING)
                .setSmallIcon(R.mipmap.ic_launcher).setContentTitle("Safiri • $label")
                .setContentText("Sharing your location for this trip").setOngoing(true)
                .addAction(0,"Stop sharing",stop).build()
            if (Build.VERSION.SDK_INT >= 29) startForeground(7421,note,ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            else startForeground(7421,note)
        } catch (_: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        job?.cancel()
        sharing.value=values.getValue("trip") to values.getValue("bus")
        FirebaseAuth.getInstance().removeAuthStateListener(listener)
        FirebaseAuth.getInstance().addAuthStateListener(listener)
        job=scope.launch {
            var lastAttempt=0L
            var lastSuccess=SystemClock.elapsedRealtime()
            try {
                withTimeoutOrNull(6*60*60*1000L) {
                    DriverLocationTracker.locationUpdates(applicationContext).collect { fix ->
                        if(FirebaseAuth.getInstance().currentUser?.uid!=user.uid)throw CancellationException()
                        val now=SystemClock.elapsedRealtime()
                        if(now-lastSuccess>180000)throw CancellationException()
                        val age=(SystemClock.elapsedRealtimeNanos()-fix.elapsedRealtimeNanos)/1000000
                        if(age !in 0L..30000L || !fix.hasAccuracy() || fix.accuracy>100 ||
                            (lastAttempt!=0L && now-lastAttempt<10000)) return@collect
                        lastAttempt=now
                        val payload=mutableMapOf<String,Any>("action" to "position","lat" to fix.latitude,
                            "lng" to fix.longitude,"accuracy" to fix.accuracy.toDouble(),"at" to System.currentTimeMillis()-age)
                        if(fix.hasSpeed()) payload["speed"]=fix.speed.toDouble()
                        try {
                            if(withTimeoutOrNull(12000L){ tripApi(values+payload) }!=null)lastSuccess=now
                        } catch(e:FirebaseFunctionsException){
                            if(e.code in listOf(FirebaseFunctionsException.Code.PERMISSION_DENIED,
                                FirebaseFunctionsException.Code.UNAUTHENTICATED))throw CancellationException()
                        }
                    }
                }
            } catch(e:CancellationException){ throw e }
            catch(_:Exception){ DriverLocationTracker.publishTrackingError("Restart GPS sharing when location is available.") }
            finally { stopSelf(startId) }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy(){
        FirebaseAuth.getInstance().removeAuthStateListener(listener)
        scope.cancel()
        sharing.value=null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
    override fun onBind(intent:Intent?):IBinder?=null
    companion object {
        private const val START="safiri.trip.START"
        private const val STOP="safiri.trip.STOP"
        private val sharing=MutableStateFlow<Pair<String,String>?>(null)
        val active=sharing.asStateFlow()
        fun start(context:Context,school:String,trip:String,bus:String,role:String){
            ContextCompat.startForegroundService(context,Intent(context,SchoolLocationService::class.java)
                .setAction(START).putExtra("schoolId",school).putExtra("trip",trip)
                .putExtra("role",role).putExtra("bus",bus))
        }
        fun stop(context:Context) { context.stopService(Intent(context,SchoolLocationService::class.java)) }
    }
}

package com.example.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.util.Log
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.core.content.ContextCompat
import com.example.BuildConfig
import com.example.hasPlayServices
import com.example.notifications.LocalAttendanceAlerts
import com.example.R
import com.example.database.AppDatabase
import com.example.database.FirestoreBusAlert
import com.example.database.FirestoreCommunityIncident
import com.example.database.FirestoreDriverRecord
import com.example.database.FirestoreFleetBus
import com.example.database.FirestoreInterportalMessage
import com.example.database.FirestoreStudent
import com.example.database.FirestoreSubscription
import com.example.database.FirestoreSubscriptionInvoice
import com.example.database.FirestoreTransitReport
import com.example.database.FirestoreUserProfile
import com.example.database.OperationType
import com.example.database.SafiriFirestoreRepository
import com.example.database.SafiriPreferencesStore
import com.example.database.SchoolProfileConfig
import com.example.database.UserEntity
import com.example.database.handleFirestoreError
import com.example.database.unwrapFirestoreException
import com.example.location.DriverLocationTracker
import com.example.location.DriverLocationForegroundService
import com.example.models.*
import com.example.notifications.SafiriNotificationManager
import com.example.reporting.AdminReportingAndReach
import com.example.security.AppRateLimiter
import com.example.security.GoogleAuthHelper
import com.example.security.SharedPreferencesRateLimitStore
import com.example.storage.StudentPhotoEncoder
import com.example.storage.SupabaseStorageRepository
import com.example.ui.theme.*
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.functions.FirebaseFunctions
import com.example.network.GeminiRepository
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.shareIn
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.sin
import kotlin.math.cos

internal fun accountRole(role: String): UserRole? = when (role) {
    "PARENT" -> UserRole.PARENT
    "DRIVER" -> UserRole.DRIVER
    "ADMIN" -> UserRole.ADMIN
    else -> null
}

class AppViewModel internal constructor(
    application: Application,
    private val clearCredentials: suspend () -> Unit
) : AndroidViewModel(application) {
    constructor(application: Application) : this(application, {
        GoogleAuthHelper.clearAndSignOut(application)
    })


    private val userDao by lazy {
        try {
            AppDatabase.getDatabase(application).userDao()
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private val firebaseAuth: FirebaseAuth? by lazy {
        try {
            if (FirebaseApp.getApps(application).isEmpty()) {
                FirebaseApp.initializeApp(application)
            }
            Firebase.auth
        } catch (e: Exception) {
            Log.w("AppViewModel", "FirebaseAuth unavailable: ${e.message}")
            null
        }
    }

    val isPlatformOwner: Boolean
        get() = firebaseAuth?.currentUser?.let {
            it.isEmailVerified && it.email?.lowercase() == CHIEF_ADMIN_EMAIL
        } == true

    val supportsCloudPush: Boolean by lazy { getApplication<Application>().hasPlayServices() }

    val isFirebaseAuthEnabled: Boolean
        get() = firebaseAuth != null

    val googleSignedInEmail: String?
        get() = firebaseAuth?.currentUser?.email?.trim()?.lowercase()?.takeIf { it.isNotBlank() }

    val googleSignedInName: String?
        get() = firebaseAuth?.currentUser?.displayName?.trim()?.takeIf { it.isNotBlank() }

    private val firestore: FirebaseFirestore? by lazy {
        try {
            if (FirebaseApp.getApps(application).isEmpty()) {
                FirebaseApp.initializeApp(application)
            }
            val databaseId = application.getString(R.string.firestore_database_id)
            FirebaseFirestore.getInstance(databaseId)
        } catch (e: Exception) {
            Log.w("AppViewModel", "Firestore unavailable: ${e.message}")
            null
        }
    }

    private val firestoreRepository: SafiriFirestoreRepository? by lazy {
        firestore?.let { SafiriFirestoreRepository(it) }
    }

    val isFirestoreEnabled: Boolean
        get() = firestore != null

    internal val enrollment = SchoolEnrollment(viewModelScope, { firebaseAuth }, { firestore })

    private val supabaseStorageRepository by lazy {
        SupabaseStorageRepository()
    }

    // The optional bucket currently returns permanent public URLs. Keep
    // minors' thumbnails and reports in restricted Firestore in release builds.
    val isSupabaseStorageConfigured: Boolean
        get() = BuildConfig.DEBUG && supabaseStorageRepository.isConfigured

    val isCloudStorageReady: Boolean
        get() = isSupabaseStorageConfigured || isFirestoreEnabled

    val cloudStorageProviderLabel: String
        get() = when {
            isSupabaseStorageConfigured -> "Supabase Storage (${BuildConfig.SUPABASE_STORAGE_BUCKET})"
            isFirestoreEnabled -> "Firebase Cloud Firestore"
            else -> "Local device cache"
        }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
        addOnCompleteListener { task ->
            if (task.isSuccessful) {
                continuation.resume(task.result)
            } else {
                continuation.resumeWithException(task.exception ?: RuntimeException("Firebase execution failed"))
            }
        }
    }

    // --- PERSISTENT RATE LIMITING ENGINE ---
    private val rateLimiter by lazy {
        AppRateLimiter(SharedPreferencesRateLimitStore(application))
    }

    private val _rateLimitNotice = MutableStateFlow<String?>(null)
    val rateLimitNotice: StateFlow<String?> = _rateLimitNotice.asStateFlow()

    private val _aiRemainingDailyQuota = MutableStateFlow(AppRateLimiter.AI_DAILY_QUOTA)
    val aiRemainingDailyQuota: StateFlow<Int> = _aiRemainingDailyQuota.asStateFlow()

    fun clearRateLimitNotice() {
        _rateLimitNotice.value = null
    }

    fun refreshAiQuota() {
        val userKey = _currentUser.value ?: "guest"
        _aiRemainingDailyQuota.value = rateLimiter.getRemainingDailyAiQuota(userKey)
    }

    private fun checkSignInRateLimit(email: String): Pair<Boolean, String> {
        val decision = rateLimiter.checkSignIn(email)
        return Pair(decision.allowed, decision.message)
    }

    private fun recordSignInAttempt(email: String, success: Boolean) {
        rateLimiter.recordSignInOutcome(email, success)
    }

    private fun checkSignUpRateLimit(email: String): Pair<Boolean, String> {
        val decision = rateLimiter.checkAndConsumeSignUp(email)
        return Pair(decision.allowed, decision.message)
    }

    private fun recordSignUpAttempt(email: String) {
        // Recorded atomically in checkAndConsumeSignUp
    }

    private val preferencesStore by lazy {
        SafiriPreferencesStore(application)
    }

    // --- AUTHENTICATION STATE ---
    private val _googleSetup = MutableStateFlow(false)
    val googleSetup = _googleSetup.asStateFlow()
    fun chooseGoogleSetup(school: Boolean) {
        _googleSetup.value = false
        if (school) enrollment.show()
    }

    private val _restoredPhone = MutableStateFlow(false)
    internal val restoredPhone = _restoredPhone.asStateFlow()
    private val _signingIn = MutableStateFlow(false)
    val signingIn = _signingIn.asStateFlow()
    private val _signInMessage = MutableStateFlow<String?>(null)
    val signInMessage = _signInMessage.asStateFlow()
    fun dismissSignInMessage() { _signInMessage.value = null }

    private val _currentUser = MutableStateFlow<String?>(null)
    val currentUser: StateFlow<String?> = _currentUser.asStateFlow()

    private val _currentRole = MutableStateFlow<UserRole?>(null)
    val currentRole: StateFlow<UserRole?> = _currentRole.asStateFlow()

    private val _currentUserName = MutableStateFlow<String>("User")
    val currentUserName: StateFlow<String> = _currentUserName.asStateFlow()

    private val _currentUserPhone = MutableStateFlow<String>("")
    val currentUserPhone: StateFlow<String> = _currentUserPhone.asStateFlow()

    private val _driverAssignedBusPlate = MutableStateFlow<String>("")
    val driverAssignedBusPlate: StateFlow<String> = _driverAssignedBusPlate.asStateFlow()

    private val _schoolProfile = MutableStateFlow(SchoolProfileConfig())
    val schoolProfile: StateFlow<SchoolProfileConfig> = _schoolProfile.asStateFlow()

    // --- SIMULATED BUS TRACKING STATE (PARENT & SHARED) ---
    private val _progress = MutableStateFlow(0f) // 0.0 to 1.0 along the route path
    val progress: StateFlow<Float> = _progress.asStateFlow()

    private val _etaMinutes = MutableStateFlow(15)
    val etaMinutes: StateFlow<Int> = _etaMinutes.asStateFlow()

    private val _distanceKm = MutableStateFlow(4.8f)
    val distanceKm: StateFlow<Float> = _distanceKm.asStateFlow()

    private val _stopsLeft = MutableStateFlow(3)
    val stopsLeft: StateFlow<Int> = _stopsLeft.asStateFlow()

    private val _progressPct = MutableStateFlow(0)
    val progressPct: StateFlow<Int> = _progressPct.asStateFlow()

    private val _routeStops = MutableStateFlow<List<RouteStop>>(emptyList())
    val routeStops: StateFlow<List<RouteStop>> = _routeStops.asStateFlow()

    private val _savedStops = MutableStateFlow<List<RouteStop>>(emptyList())
    val savedStops: StateFlow<List<RouteStop>> = _savedStops.asStateFlow()

    private val _nearbyStops = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    val nearbyStops: StateFlow<List<Pair<String, String>>> = _nearbyStops.asStateFlow()

    private val _selectedRouteOption = MutableStateFlow<String>("fastest")
    val selectedRouteOption: StateFlow<String> = _selectedRouteOption.asStateFlow()

    private val _starredStops = MutableStateFlow<Set<String>>(setOf("Kilimani", "St. Mary's Academy"))
    val starredStops: StateFlow<Set<String>> = _starredStops.asStateFlow()

    // --- MOOVIT TRANSIT INTEGRATION STATE (Lines, Timetables, Nearby Stations, Multi-Modal Plans & Live Guidance) ---
    private val _transitLines = MutableStateFlow<List<TransitLine>>(emptyList())
    val transitLines: StateFlow<List<TransitLine>> = _transitLines.asStateFlow()

    private val _selectedTransitLine = MutableStateFlow<TransitLine?>(null)
    val selectedTransitLine: StateFlow<TransitLine?> = _selectedTransitLine.asStateFlow()

    private val _savedFavoriteLines = MutableStateFlow<Set<String>>(setOf("line_732", "line_44"))
    val savedFavoriteLines: StateFlow<Set<String>> = _savedFavoriteLines.asStateFlow()

    private val _nearbyStations = MutableStateFlow<List<NearbyStation>>(emptyList())
    val nearbyStations: StateFlow<List<NearbyStation>> = _nearbyStations.asStateFlow()

    private val _savedStationIds = MutableStateFlow<Set<String>>(setOf("st_1", "st_3"))
    val savedStationIds: StateFlow<Set<String>> = _savedStationIds.asStateFlow()

    private val _multiModalPlans = MutableStateFlow<List<MultiModalPlan>>(emptyList())
    val multiModalPlans: StateFlow<List<MultiModalPlan>> = _multiModalPlans.asStateFlow()

    private val _activeLiveGuidance = MutableStateFlow<MultiModalPlan?>(null)
    val activeLiveGuidance: StateFlow<MultiModalPlan?> = _activeLiveGuidance.asStateFlow()

    private val _currentLiveStepIndex = MutableStateFlow(0)
    val currentLiveStepIndex: StateFlow<Int> = _currentLiveStepIndex.asStateFlow()

    private val _liveGuidanceAlightAlertFired = MutableStateFlow(false)
    val liveGuidanceAlightAlertFired: StateFlow<Boolean> = _liveGuidanceAlightAlertFired.asStateFlow()

    // --- GLOBAL TRANSIT APPS INTEGRATION STATE (Citymapper, Transit, Moovit, DB Navigator, Grab) ---
    private val _crowdednessLevel = MutableStateFlow("Seats Available")
    val crowdednessLevel: StateFlow<String> = _crowdednessLevel.asStateFlow()

    private val _getOffAlertActive = MutableStateFlow(true)
    val getOffAlertActive: StateFlow<Boolean> = _getOffAlertActive.asStateFlow()

    private val _co2SavedKg = MutableStateFlow(2.4f)
    val co2SavedKg: StateFlow<Float> = _co2SavedKg.asStateFlow()

    private val _caloriesBurned = MutableStateFlow(165)
    val caloriesBurned: StateFlow<Int> = _caloriesBurned.asStateFlow()

    private val _shareToastMessage = MutableStateFlow<String?>(null)
    val shareToastMessage: StateFlow<String?> = _shareToastMessage.asStateFlow()

    private val _selectedTransitAppFilter = MutableStateFlow("All-In-One")
    val selectedTransitAppFilter: StateFlow<String> = _selectedTransitAppFilter.asStateFlow()

    private val _communityIncidents = MutableStateFlow<List<IncidentReport>>(emptyList())
    val communityIncidents: StateFlow<List<IncidentReport>> = _communityIncidents.asStateFlow()

    // --- DRIVER EXPERIENCE STATE ---
    // --- INTERPORTAL MESSAGING & INTERCONNECTED STATE ---
    private val _interportalMessages = MutableStateFlow<List<InterportalMessage>>(emptyList())
    val interportalMessages: StateFlow<List<InterportalMessage>> = _interportalMessages.asStateFlow()

    private val _students = MutableStateFlow<List<Student>>(emptyList())
    val students: StateFlow<List<Student>> = _students.asStateFlow()

    private val _journeyEvents = MutableStateFlow<List<JourneyEvent>>(emptyList())
    val journeyEvents: StateFlow<List<JourneyEvent>> = _journeyEvents.asStateFlow()

    private val _parentStudentLinks = MutableStateFlow<List<ParentStudentLink>>(emptyList())
    val parentStudentLinks: StateFlow<List<ParentStudentLink>> = _parentStudentLinks.asStateFlow()

    private val _registrationData = MutableStateFlow(RegistrationData())
    val registrationData: StateFlow<RegistrationData> = _registrationData.asStateFlow()

    val currentChild: StateFlow<Student?> = combine(_currentUser, _students, _parentStudentLinks) { email, allStudents, links ->
        if (!BuildConfig.DEBUG) {
            // The release parent query filters by Firebase UID, never by name.
            if (email != null && _currentRole.value == UserRole.PARENT) allStudents.firstOrNull() else null
        } else if (email == null) {
            allStudents.firstOrNull()
        } else {
            val link = links.find { it.parentId.equals(email, ignoreCase = true) && it.isPrimary }
            if (link != null) {
                allStudents.find { it.id == link.studentId }
            } else {
                allStudents.find { it.parentEmail.equals(email, ignoreCase = true) } 
                    ?: allStudents.find { it.parentName.contains(_currentUserName.value, ignoreCase = true) }
                    ?: if (email.equals("parent@safiri.co.ke", ignoreCase = true)) allStudents.firstOrNull() else null
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _boardedCount = MutableStateFlow(0)
    val boardedCount: StateFlow<Int> = _boardedCount.asStateFlow()

    private val _kilimaniComplete = MutableStateFlow(false)
    val kilimaniComplete: StateFlow<Boolean> = _kilimaniComplete.asStateFlow()

    private val _driverNextStopName = MutableStateFlow("Kilimani Stop")
    val driverNextStopName: StateFlow<String> = _driverNextStopName.asStateFlow()

    private val _sosNotice = MutableStateFlow<String?>(null)
    val sosNotice = _sosNotice.asStateFlow()
    private var sosWrite: Job? = null
    private val _sosActive = MutableStateFlow(false)
    val sosActive: StateFlow<Boolean> = _sosActive.asStateFlow()

    // --- ADMIN EXPERIENCE STATE ---
    private val _activeAlerts = MutableStateFlow<List<BusAlert>>(emptyList())
    val activeAlerts: StateFlow<List<BusAlert>> = _activeAlerts.asStateFlow()

    private val _adminFleetBuses = MutableStateFlow<List<FleetBusItem>>(emptyList())
    val adminFleetBuses: StateFlow<List<FleetBusItem>> = _adminFleetBuses.asStateFlow()

    private val _driversList = MutableStateFlow<List<DriverRosterItem>>(emptyList())
    val driversList: StateFlow<List<DriverRosterItem>> = _driversList.asStateFlow()

    // Notification Toggles (Me / Profile screen)
    val toggleTenMin = MutableStateFlow(true)
    val toggleChildBoarded = MutableStateFlow(true)
    val toggleDelayWarning = MutableStateFlow(true)
    val toggleTripCompleted = MutableStateFlow(false)

    private val _notificationDeliveryChannel = MutableStateFlow(NotificationDeliveryChannel.PUSH)
    val notificationDeliveryChannel: StateFlow<NotificationDeliveryChannel> =
        _notificationDeliveryChannel.asStateFlow()

    // Admin Settings Notifications
    val toggleAdminEmergency = MutableStateFlow(true)
    val toggleAdminGeofence = MutableStateFlow(false)
    val toggleAdminDailySummary = MutableStateFlow(true)

    // --- ADMIN SUBSCRIPTION & FLEET LICENSING STATE ---
    private val _subscriptionStatus = MutableStateFlow<SubscriptionStatus>(SubscriptionStatus.ACTIVE)
    val subscriptionStatus: StateFlow<SubscriptionStatus> = _subscriptionStatus.asStateFlow()

    private val _agreedMonthlyAmount = MutableStateFlow("KES 15,000 ($150 USD)")
    val agreedMonthlyAmount: StateFlow<String> = _agreedMonthlyAmount.asStateFlow()

    private val _subscriptionPlanName = MutableStateFlow("Safiri Fleet Enterprise Tier")
    val subscriptionPlanName: StateFlow<String> = _subscriptionPlanName.asStateFlow()

    private val _nextDueDate = MutableStateFlow("Not activated")
    val nextDueDate: StateFlow<String> = _nextDueDate.asStateFlow()

    private val _paybillAccount = MutableStateFlow("M-Pesa STK Push")
    val paybillAccount: StateFlow<String> = _paybillAccount.asStateFlow()

    private val _paymentProcessing = MutableStateFlow(false)
    val paymentProcessing: StateFlow<Boolean> = _paymentProcessing.asStateFlow()

    private val _subscriptionToast = MutableStateFlow<String?>(null)
    val subscriptionToast: StateFlow<String?> = _subscriptionToast.asStateFlow()

    private val _invoiceHistory = MutableStateFlow<List<InvoiceItem>>(emptyList())
    val invoiceHistory: StateFlow<List<InvoiceItem>> = _invoiceHistory.asStateFlow()

    // --- THEME MODE (DARK / LIGHT / SYSTEM) ---
    private val _themeMode = MutableStateFlow<AppThemeMode>(AppThemeMode.DARK)
    val themeMode: StateFlow<AppThemeMode> = _themeMode.asStateFlow()

    fun setThemeMode(mode: AppThemeMode) {
        _themeMode.value = mode
        viewModelScope.launch {
            runCatching { preferencesStore.saveThemeMode(mode) }
        }
    }

    fun toggleThemeMode() {
        val next = if (_themeMode.value == AppThemeMode.DARK) AppThemeMode.LIGHT else AppThemeMode.DARK
        setThemeMode(next)
    }

    fun updateParentNotificationToggles(
        tenMin: Boolean = toggleTenMin.value,
        childBoarded: Boolean = toggleChildBoarded.value,
        delayWarning: Boolean = toggleDelayWarning.value,
        tripCompleted: Boolean = toggleTripCompleted.value
    ) {
        toggleTenMin.value = tenMin
        toggleChildBoarded.value = childBoarded
        toggleDelayWarning.value = delayWarning
        toggleTripCompleted.value = tripCompleted
        viewModelScope.launch {
            runCatching {
                preferencesStore.saveParentToggles(tenMin, childBoarded, delayWarning, tripCompleted)
            }
        }
    }

    fun updateNotificationDeliveryChannel(
        channel: NotificationDeliveryChannel,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        _notificationDeliveryChannel.value = channel
        val fbUid = firebaseAuth?.currentUser?.uid
        val repo = firestoreRepository
        viewModelScope.launch {
            runCatching { preferencesStore.saveNotificationChannel(channel) }
            if (fbUid != null && repo != null) {
                repo.updateUserNotificationChannel(fbUid, channel.name).fold(
                    onSuccess = {
                        onComplete(true, "Alert channel updated to ${channel.label}.")
                    },
                    onFailure = { error ->
                        onComplete(
                            false,
                            error.localizedMessage ?: "Saved locally; could not sync channel."
                        )
                    }
                )
            } else {
                onComplete(true, "Alert channel set to ${channel.label}.")
            }
        }
    }

    fun updateAdminNotificationToggles(
        emergency: Boolean = toggleAdminEmergency.value,
        geofence: Boolean = toggleAdminGeofence.value,
        dailySummary: Boolean = toggleAdminDailySummary.value
    ) {
        toggleAdminEmergency.value = emergency
        toggleAdminGeofence.value = geofence
        toggleAdminDailySummary.value = dailySummary
        viewModelScope.launch {
            runCatching {
                preferencesStore.saveAdminToggles(emergency, geofence, dailySummary)
            }
        }
    }

    fun updateSchoolProfile(schoolName: String, location: String, contactEmail: String) {
        val updated = SchoolProfileConfig(
            schoolName = schoolName.trim(),
            location = location.trim(),
            contactEmail = contactEmail.trim()
        )
        _schoolProfile.value = updated
        viewModelScope.launch {
            runCatching {
                preferencesStore.saveSchoolProfile(updated.schoolName, updated.location, updated.contactEmail)
            }
        }
    }

    // --- GOOGLE MAPS API KEY INTEGRATION (Secrets / BuildConfig only) ---
    private val _mapsApiKey = MutableStateFlow<String>(
        try {
            val key = com.example.BuildConfig.GOOGLE_MAPS_API_KEY
            if (!getApplication<Application>().hasPlayServices() || key.isNullOrBlank() ||
                key == "MY_GOOGLE_MAPS_API_KEY" ||
                key == "YOUR_GOOGLE_MAPS_API_KEY" ||
                key.contains("placeholder")
            ) {
                ""
            } else {
                key
            }
        } catch (_: Exception) {
            ""
        }
    )
    val mapsApiKey: StateFlow<String> = _mapsApiKey.asStateFlow()

    // --- REAL GPS TELEMETRY STATE ---
    private val _isLiveGpsTrackingActive = MutableStateFlow(false)
    val isLiveGpsTrackingActive: StateFlow<Boolean> = _isLiveGpsTrackingActive.asStateFlow()

    private val _driverGpsLat = MutableStateFlow(-1.2825)
    val driverGpsLat: StateFlow<Double> = _driverGpsLat.asStateFlow()

    private val _driverGpsLng = MutableStateFlow(36.7450)
    val driverGpsLng: StateFlow<Double> = _driverGpsLng.asStateFlow()

    private val _driverSpeedKmh = MutableStateFlow(0)
    val driverSpeedKmh: StateFlow<Int> = _driverSpeedKmh.asStateFlow()

    private val _telemetrySourceLabel = MutableStateFlow("SCHEDULE ESTIMATE")
    val telemetrySourceLabel: StateFlow<String> = _telemetrySourceLabel.asStateFlow()

    private val _locationErrorNotice = MutableStateFlow<String?>(null)
    val locationErrorNotice: StateFlow<String?> = _locationErrorNotice.asStateFlow()

    // Job holding the simulation tick loop, GPS tracker, and auth-gated Firestore listeners
    private var simulationJob: Job? = null
    private var gpsTrackingJob: Job? = null
    private var adminDriftTicks = 0f
    private val firestoreSyncJobs = mutableListOf<Job>()
    private var activeFirestoreSyncKey: String? = null
    private var firebaseAuthListener: FirebaseAuth.AuthStateListener? = null

    init {
        _currentUser.value = null
        _currentRole.value = null
        _currentUserName.value = "User"
        SafiriNotificationManager.ensureChannels(application)
        observeSavedPreferences()
        resetData()
        if (BuildConfig.DEBUG) {
            seedDefaultUsers()
            startSimulation()
        }
        setupFirebaseAuthListener()
    }

    private fun observeSavedPreferences() {
        preferencesStore.preferencesFlow
            .onEach { snap ->
                _themeMode.value = snap.themeMode
                toggleTenMin.value = snap.parentTenMin
                toggleChildBoarded.value = snap.parentChildBoarded
                toggleDelayWarning.value = snap.parentDelayWarning
                toggleTripCompleted.value = snap.parentTripCompleted
                toggleAdminEmergency.value = snap.adminEmergency
                toggleAdminGeofence.value = snap.adminGeofence
                toggleAdminDailySummary.value = snap.adminDailySummary
                _schoolProfile.value = snap.schoolProfile
                _notificationDeliveryChannel.value = snap.notificationChannel
            }
            .catch { error ->
                if (error is CancellationException) throw error
                Log.w("AppViewModel", "Failed reading preferences: ${error.message}")
            }
            .launchIn(viewModelScope)
    }

    companion object {
        private const val CHIEF_ADMIN_EMAIL = "info@veritasglobaladvisory.org"
        private const val PBKDF2_PREFIX = "pbkdf2:"
        private const val PBKDF2_ITERATIONS = 12000

        fun hashPassword(password: String): String {
            return try {
                val digest = MessageDigest.getInstance("SHA-256")
                val hash = digest.digest(password.toByteArray(Charsets.UTF_8))
                hash.joinToString("") { "%02x".format(it) }
            } catch (e: Exception) {
                password
            }
        }

        fun hashPasswordSalted(password: String): String {
            return try {
                val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
                val spec = PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITERATIONS, 256)
                val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                val hash = factory.generateSecret(spec).encoded
                val saltHex = salt.joinToString("") { "%02x".format(it) }
                val hashHex = hash.joinToString("") { "%02x".format(it) }
                "$PBKDF2_PREFIX$saltHex:$hashHex"
            } catch (_: Exception) {
                hashPassword(password)
            }
        }

        fun verifyPassword(rawPassword: String, storedHash: String): Boolean {
            if (storedHash.startsWith(PBKDF2_PREFIX)) {
                val parts = storedHash.removePrefix(PBKDF2_PREFIX).split(":")
                if (parts.size != 2) return false
                val salt = parts[0].chunked(2).mapNotNull { it.toIntOrNull(16)?.toByte() }.toByteArray()
                val expectedHex = parts[1]
                val spec = PBEKeySpec(rawPassword.toCharArray(), salt, PBKDF2_ITERATIONS, 256)
                val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                val actualHex = factory.generateSecret(spec).encoded.joinToString("") { "%02x".format(it) }
                return MessageDigest.isEqual(actualHex.toByteArray(), expectedHex.toByteArray())
            }
            val legacy = hashPassword(rawPassword)
            return MessageDigest.isEqual(legacy.toByteArray(), storedHash.toByteArray())
        }
    }

    private fun seedDefaultUsers() {
        viewModelScope.launch {
            try {
                updateOrInsertDefaultUser("parent@safiri.co.ke", "Sarah Ochieng", "PARENT", "demo1234")
                updateOrInsertDefaultUser("driver@safiri.co.ke", "Erick Mwangi", "DRIVER", "demo1234")
                updateOrInsertDefaultUser("admin@safiri.co.ke", "Admin Chief", "ADMIN", "demo1234")
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private suspend fun updateOrInsertDefaultUser(email: String, name: String, role: String, plainPassword: String) {
        val existing = userDao?.getUserByEmail(email)
        val hashed = hashPassword(plainPassword)
        if (existing == null || existing.passwordHash == plainPassword) {
            userDao?.insertUser(UserEntity(email, name, role, "email", hashed))
        }
    }

    private fun resetData() {
        if (!BuildConfig.DEBUG) {
            clearDemoData()
            return
        }

        // Initial stops list for School Route
        _routeStops.value = listOf(
            RouteStop("1", "Kawangware Pick-up Zone", isCompleted = false, isCurrent = true, liveEtaMin = 2, distanceMeters = 300, platformBay = "Gate 1 Pick-up", delayNote = "On time", transferConnection = "Shuttle KDE 732X"),
            RouteStop("2", "Lavington Green Corner", isCompleted = false, liveEtaMin = 8, distanceMeters = 1800, platformBay = "Safe Pick-up Bay", delayNote = "On time", transferConnection = "Shuttle KDE 732X"),
            RouteStop("3", "Kilimani Home Gate (Liam's Stop)", isCompleted = false, isParentStop = true, liveEtaMin = 14, distanceMeters = 3400, platformBay = "Estate Gate", delayNote = "On time", transferConnection = "Home Pick-up Point"),
            RouteStop("4", "St. Mary's Academy Campus", isCompleted = false, liveEtaMin = 22, distanceMeters = 5100, platformBay = "School Gate Drop-off", delayNote = "On time", transferConnection = "Campus Reception")
        )

        // Community incidents feed (Moovit & Transit style)
        _communityIncidents.value = listOf(
            IncidentReport("inc_1", "Heavy Congestion at Ngong Rd Junction", "Kilimani - Ngong Rd", "4 min ago", 18, "Traffic", isUpvoted = false),
            IncidentReport("inc_2", "Rain Shower Slowing Down Bypass", "Valley Arcade Bypass", "12 min ago", 9, "Weather", isUpvoted = true),
            IncidentReport("inc_3", "Road Resurfacing at Bus Bay 2", "Naivasha Rd Terminal", "25 min ago", 14, "Roadwork", isUpvoted = false)
        )

        // Nearby stops detected
        _nearbyStops.value = listOf(
            "Kilimani Bus Bay" to "120m away",
            "Valley Arcade Gate" to "340m away",
            "Yaya Centre" to "510m away"
        )

        // Initial Driver boarding list with Parent and Bus linking
        _students.value = listOf(
            Student(
                id = "1",
                name = "Brian Kamau",
                initials = "BK",
                avatarColor = DefaultAccentBlue,
                parentName = "Sarah Ochieng",
                parentEmail = "parent@safiri.co.ke",
                parentPhone = "0712345678",
                assignedBusPlate = "KDE 732X",
                assignedDriverName = "Erick Mwangi",
                pickupStop = "Kilimani Stop",
                dropoffStop = "St. Mary's Academy",
                status = StudentStatus.NOT_BOARDED
            ),
            Student(
                id = "2",
                name = "Zara Mwangi",
                initials = "ZM",
                avatarColor = DefaultGreenAccent,
                parentName = "Sarah Ochieng",
                parentEmail = "parent@safiri.co.ke",
                parentPhone = "0712345678",
                assignedBusPlate = "KDE 732X",
                assignedDriverName = "Erick Mwangi",
                pickupStop = "Kilimani Stop",
                dropoffStop = "St. Mary's Academy",
                status = StudentStatus.NOT_BOARDED
            ),
            Student(
                id = "3",
                name = "Liam Ochieng",
                initials = "LO",
                avatarColor = DefaultAmberAccent,
                parentName = "David Ochieng",
                parentEmail = "david@safiri.co.ke",
                parentPhone = "0722114455",
                assignedBusPlate = "KDE 119A",
                assignedDriverName = "John Kiprop",
                pickupStop = "Westlands Hub",
                dropoffStop = "St. Mary's Academy",
                status = StudentStatus.NOT_BOARDED
            ),
            Student(
                id = "4",
                name = "Amina Njoroge",
                initials = "AN",
                avatarColor = DefaultPurpleAccent,
                parentName = "Fatuma Njoroge",
                parentEmail = "fatuma@safiri.co.ke",
                parentPhone = "0733889900",
                assignedBusPlate = "KDE 540R",
                assignedDriverName = "Otieno Onyango",
                pickupStop = "Kawangware Terminal",
                dropoffStop = "St. Mary's Academy",
                status = StudentStatus.NOT_BOARDED
            ),
            Student(
                id = "5",
                name = "David Kipchoge",
                initials = "DK",
                avatarColor = DefaultRedAccent,
                parentName = "Eliud Kipchoge",
                parentEmail = "eliud@safiri.co.ke",
                parentPhone = "0700112233",
                assignedBusPlate = "KDE 902Y",
                assignedDriverName = "James Kamau",
                pickupStop = "Upper Hill",
                dropoffStop = "St. Mary's Academy",
                status = StudentStatus.NOT_BOARDED
            ),
            Student(
                id = "6",
                name = "Faith Wanjiru",
                initials = "FW",
                avatarColor = DefaultGreenAccent,
                parentName = "Grace Wanjiru",
                parentEmail = "grace@safiri.co.ke",
                parentPhone = "0711998877",
                assignedBusPlate = "KDE 732X",
                assignedDriverName = "Erick Mwangi",
                pickupStop = "Kilimani Stop",
                dropoffStop = "St. Mary's Academy",
                status = StudentStatus.NOT_BOARDED
            )
        )

        _interportalMessages.value = listOf(
            InterportalMessage("msg1", "Sarah Ochieng (Parent)", "PARENT", "DRIVER", "KDE 732X", "Brian Kamau", "Hello Erick, Brian will be at Kilimani stop by 7:10 AM with his lunchbox.", "7:02 AM"),
            InterportalMessage("msg2", "Erick Mwangi (Driver)", "DRIVER", "PARENT", "KDE 732X", null, "Good morning parents on KDE 732X! Departing Kawangware, ETA Kilimani is 12 mins.", "7:05 AM"),
            InterportalMessage("msg3", "Admin Chief", "ADMIN", "ALL", "KDE 732X", null, "Scheduled morning route dispatch is active. All 4 buses are online.", "6:45 AM")
        )

        _boardedCount.value = 0
        _kilimaniComplete.value = false
        _driverNextStopName.value = "Kilimani Stop"
        _driverAssignedBusPlate.value = "KDE 732X"
        _sosActive.value = false

        // Preloaded Alerts
        _activeAlerts.value = listOf(
            BusAlert("1", "Ngong Road Delay", "Heavy congestion near City Mortuary traffic circle. Route diverted through Chania Avenue.", "Ongoing • 5m ago", AlertSeverity.DANGER, "Ongoing"),
            BusAlert("2", "Thursday Route Change", "Express Route B will pick up 15 mins earlier due to scheduled school sports tournament.", "Tomorrow • 1h ago", AlertSeverity.WARNING, "Upcoming"),
            BusAlert("3", "School Holiday Friday", "No morning or afternoon shuttle services will operate this Friday due to Madaraka Day.", "Friday • 4h ago", AlertSeverity.INFO, "Scheduled")
        )

        // Preloaded fleet info
        _adminFleetBuses.value = listOf(
            FleetBusItem("1", "KDE 732X", "Erick Mwangi", 18, 18, 22, "On Time", DefaultGreenAccent),
            FleetBusItem("2", "KDE 119A", "John Kiprop", 12, 12, 22, "Delayed", DefaultAmberAccent, speed = 30),
            FleetBusItem("3", "KDE 540R", "Otieno Onyango", 21, 21, 22, "Active", DefaultAccentBlue),
            FleetBusItem("4", "KDE 902Y", "James Kamau", 8, 8, 22, "On Time", DefaultGreenAccent),
            FleetBusItem("5", "KDE 991Z", "Inactive", 0, 0, 22, "No Driver", DefaultTextTertiaryColor)
        )

        _driversList.value = listOf(
            DriverRosterItem("1", "Erick Mwangi", "EM", DefaultAccentBlue, "KDE 732X", 6, 0.95f, 96),
            DriverRosterItem("2", "John Kiprop", "JK", DefaultGreenAccent, "KDE 119A", 4, 0.78f, 82),
            DriverRosterItem("3", "Otieno Onyango", "OO", DefaultAmberAccent, "KDE 540R", 8, 0.92f, 91),
            DriverRosterItem("4", "James Kamau", "JK", DefaultPurpleAccent, "KDE 902Y", 3, 0.88f, 87)
        )

        _subscriptionStatus.value = SubscriptionStatus.ACTIVE
        _invoiceHistory.value = listOf(
            InvoiceItem("INV-2026-007", "01 Jul 2026", "KES 15,000", "PAID", "M-Pesa 247247", "REC-892341"),
            InvoiceItem("INV-2026-006", "01 Jun 2026", "KES 15,000", "PAID", "Visa ending in 8842", "REC-771239"),
            InvoiceItem("INV-2026-005", "01 May 2026", "KES 15,000", "PAID", "M-Pesa 247247", "REC-661002")
        )

        // Seed Moovit Transit Lines
        _transitLines.value = listOf(
            TransitLine(
                id = "line_732",
                lineNumber = "732",
                name = "Kilimani Express Shuttle",
                color = DefaultAccentBlue,
                operator = "Safiri Express Direct",
                frequencyMinutes = 15,
                serviceHours = "06:00 AM - 18:30 PM",
                direction1Name = "To Upper Hill / Academy",
                direction1Stops = listOf("Kawangware Terminal", "Westlands Hub", "Kilimani Station", "Upper Hill / Academy"),
                direction2Name = "To Kawangware Terminal",
                direction2Stops = listOf("Upper Hill / Academy", "Kilimani Station", "Westlands Hub", "Kawangware Terminal"),
                activeBusesCount = 3,
                timetableDepartures = listOf(
                    LineDeparture("06:45 AM", "Upper Hill / Academy", isLive = true, "Seats Available", 0),
                    LineDeparture("07:00 AM", "Upper Hill / Academy", isLive = true, "Few Seats", 2),
                    LineDeparture("07:15 AM", "Upper Hill / Academy", isLive = false, "Empty", 0),
                    LineDeparture("07:30 AM", "Upper Hill / Academy", isLive = false, "Empty", 0),
                    LineDeparture("15:30 PM", "Kawangware Terminal", isLive = false, "Empty", 0),
                    LineDeparture("16:00 PM", "Kawangware Terminal", isLive = false, "Empty", 0)
                ),
                statusType = LineStatusType.ON_TIME,
                statusDetail = "Normal service on all stops with live GPS tracking",
                isFavorite = true,
                wheelchairAccessible = true
            ),
            TransitLine(
                id = "line_119",
                lineNumber = "119",
                name = "Kawangware - Valley Shuttle",
                color = DefaultPurpleAccent,
                operator = "Safiri Community Lines",
                frequencyMinutes = 20,
                serviceHours = "06:15 AM - 19:00 PM",
                direction1Name = "To Upper Hill Campus",
                direction1Stops = listOf("Naivasha Terminal", "Kawangware Junction", "Valley Arcade", "Upper Hill Campus"),
                direction2Name = "To Naivasha Terminal",
                direction2Stops = listOf("Upper Hill Campus", "Valley Arcade", "Kawangware Junction", "Naivasha Terminal"),
                activeBusesCount = 2,
                timetableDepartures = listOf(
                    LineDeparture("06:30 AM", "Upper Hill Campus", isLive = true, "Seats Available", 4),
                    LineDeparture("06:50 AM", "Upper Hill Campus", isLive = true, "Standing Only", 5),
                    LineDeparture("07:10 AM", "Upper Hill Campus", isLive = false, "Empty", 0)
                ),
                statusType = LineStatusType.MODERATE_DELAY,
                statusDetail = "+5 min delay due to Naivasha Rd roadworks",
                isFavorite = false,
                wheelchairAccessible = true
            ),
            TransitLine(
                id = "line_44",
                lineNumber = "44",
                name = "Westlands - Lavington Direct",
                color = DefaultGreenAccent,
                operator = "Safiri Direct",
                frequencyMinutes = 12,
                serviceHours = "06:00 AM - 19:30 PM",
                direction1Name = "To Lavington School Zone",
                direction1Stops = listOf("Sarit Centre Hub", "Westlands Ring Rd", "Rhapta Road", "Lavington School Zone"),
                direction2Name = "To Sarit Centre Hub",
                direction2Stops = listOf("Lavington School Zone", "Rhapta Road", "Westlands Ring Rd", "Sarit Centre Hub"),
                activeBusesCount = 4,
                timetableDepartures = listOf(
                    LineDeparture("06:40 AM", "Lavington School Zone", isLive = true, "Seats Available", 0),
                    LineDeparture("06:52 AM", "Lavington School Zone", isLive = true, "Seats Available", 0),
                    LineDeparture("07:04 AM", "Lavington School Zone", isLive = false, "Empty", 0)
                ),
                statusType = LineStatusType.ON_TIME,
                statusDetail = "On schedule with smooth traffic flow",
                isFavorite = true,
                wheelchairAccessible = true
            ),
            TransitLine(
                id = "line_102",
                lineNumber = "102",
                name = "Karen Academy Express",
                color = DefaultAmberAccent,
                operator = "Safiri South County",
                frequencyMinutes = 25,
                serviceHours = "06:30 AM - 18:00 PM",
                direction1Name = "To St. Austin's Academy",
                direction1Stops = listOf("Karen Shopping Centre", "Bomas Junction", "Upper Hill Link", "St. Austin's Academy"),
                direction2Name = "To Karen Shopping Centre",
                direction2Stops = listOf("St. Austin's Academy", "Upper Hill Link", "Bomas Junction", "Karen Shopping Centre"),
                activeBusesCount = 2,
                timetableDepartures = listOf(
                    LineDeparture("06:40 AM", "St. Austin's Academy", isLive = true, "Seats Available", 0),
                    LineDeparture("07:05 AM", "St. Austin's Academy", isLive = false, "Empty", 0)
                ),
                statusType = LineStatusType.ON_TIME,
                statusDetail = "Normal operation across Langata / Karen corridor",
                isFavorite = false,
                wheelchairAccessible = true
            ),
            TransitLine(
                id = "line_14",
                lineNumber = "14",
                name = "Lavington Loop Connector",
                color = Color(0xFF06B6D4),
                operator = "Safiri Feeder Network",
                frequencyMinutes = 15,
                serviceHours = "06:00 AM - 18:00 PM",
                direction1Name = "To Valley Arcade Hub",
                direction1Stops = listOf("James Gichuru Gate", "Lavington Green", "Muthangari Rd", "Valley Arcade Hub"),
                direction2Name = "To James Gichuru Gate",
                direction2Stops = listOf("Valley Arcade Hub", "Muthangari Rd", "Lavington Green", "James Gichuru Gate"),
                activeBusesCount = 2,
                timetableDepartures = listOf(
                    LineDeparture("06:55 AM", "Valley Arcade Hub", isLive = true, "Seats Available", 0),
                    LineDeparture("07:10 AM", "Valley Arcade Hub", isLive = false, "Empty", 0)
                ),
                statusType = LineStatusType.ON_TIME,
                statusDetail = "Normal flow on James Gichuru road",
                isFavorite = false,
                wheelchairAccessible = true
            )
        )

        // Seed Moovit Nearby Stations
        _nearbyStations.value = listOf(
            NearbyStation(
                id = "st_1",
                name = "Kilimani Junction Stop",
                distanceMeters = 85,
                walkingTimeMinutes = 1,
                platformBay = "Bay 1 (Valley Arcade)",
                nextDepartures = listOf(
                    StationNextDeparture("732", "Kilimani Express", "Upper Hill / Academy", 2, "KDE 732X", DefaultAccentBlue),
                    StationNextDeparture("119", "Kawangware Shuttle", "Upper Hill Campus", 6, "KDE 119A", DefaultPurpleAccent)
                ),
                wheelchairAccessible = true,
                isSaved = true
            ),
            NearbyStation(
                id = "st_2",
                name = "Valley Arcade Transit Bay",
                distanceMeters = 240,
                walkingTimeMinutes = 3,
                platformBay = "Bay 3 (Main Road)",
                nextDepartures = listOf(
                    StationNextDeparture("14", "Lavington Loop", "Valley Arcade Hub", 4, "KDE 442P", Color(0xFF06B6D4)),
                    StationNextDeparture("732", "Kilimani Express", "Upper Hill / Academy", 11, "KDE 732X", DefaultAccentBlue)
                ),
                wheelchairAccessible = true,
                isSaved = false
            ),
            NearbyStation(
                id = "st_3",
                name = "Westlands Link Hub",
                distanceMeters = 480,
                walkingTimeMinutes = 6,
                platformBay = "Platform 2B",
                nextDepartures = listOf(
                    StationNextDeparture("44", "Westlands Direct", "Lavington School Zone", 3, "KDE 883L", DefaultGreenAccent),
                    StationNextDeparture("732", "Kilimani Express", "Upper Hill / Academy", 14, "KDE 732X", DefaultAccentBlue)
                ),
                wheelchairAccessible = true,
                isSaved = true
            ),
            NearbyStation(
                id = "st_4",
                name = "Upper Hill School Gate Station",
                distanceMeters = 650,
                walkingTimeMinutes = 8,
                platformBay = "Platform A",
                nextDepartures = listOf(
                    StationNextDeparture("102", "Karen Academy", "St. Austin's Academy", 5, "KDE 552K", DefaultAmberAccent),
                    StationNextDeparture("119", "Kawangware Shuttle", "Upper Hill Campus", 12, "KDE 119A", DefaultPurpleAccent)
                ),
                wheelchairAccessible = true,
                isSaved = false
            )
        )

        // Seed Moovit Multi-Modal Itinerary Plans
        _multiModalPlans.value = listOf(
            MultiModalPlan(
                id = "plan_best",
                title = "Fastest Shuttle Connection",
                routeTypeTag = "BEST_ROUTE",
                totalDurationMinutes = 24,
                walkMinutes = 3,
                transitMinutes = 21,
                departureTime = "06:45 AM",
                arrivalTime = "07:09 AM",
                transfersCount = 0,
                primaryLineNumber = "732",
                primaryLineColor = DefaultAccentBlue,
                primaryBusPlate = "KDE 732X",
                crowdLevel = "Seats Available",
                co2SavingsKg = 2.8f,
                caloriesBurned = 130,
                steps = listOf(
                    ItineraryStep(ItineraryStepType.WALK_TO_STOP, "Walk 120m to Kilimani Junction Stop", "Head east on Argwings Kodhek Rd (2 min)", 2, 120),
                    ItineraryStep(ItineraryStepType.BOARD_BUS, "Board Shuttle 732 (KDE 732X)", "Platform Bay 1 • Driver: Erick Mwangi", 1, 0, "732", "KDE 732X"),
                    ItineraryStep(ItineraryStepType.RIDE_BUS, "Ride 3 stops on Kilimani Express", "Passing Westlands Hub & Valley Arcade", 18, 4200, "732", "KDE 732X", listOf("Kilimani Junction", "Valley Arcade", "Upper Hill Link", "St. Austin's Academy Gate")),
                    ItineraryStep(ItineraryStepType.ALIGHT, "Alight at St. Austin's Academy Gate", "Get off at front exit door", 1, 0, isAlertTrigger = true),
                    ItineraryStep(ItineraryStepType.WALK_TO_DESTINATION, "Walk 50m into School Reception", "Safe designated pedestrian lane", 2, 50)
                )
            ),
            MultiModalPlan(
                id = "plan_alternative",
                title = "Kawangware Regular Route",
                routeTypeTag = "FEWEST_TRANSFERS",
                totalDurationMinutes = 32,
                walkMinutes = 5,
                transitMinutes = 27,
                departureTime = "06:35 AM",
                arrivalTime = "07:07 AM",
                transfersCount = 0,
                primaryLineNumber = "119",
                primaryLineColor = DefaultPurpleAccent,
                primaryBusPlate = "KDE 119A",
                crowdLevel = "Seats Available",
                co2SavingsKg = 2.2f,
                caloriesBurned = 175,
                steps = listOf(
                    ItineraryStep(ItineraryStepType.WALK_TO_STOP, "Walk 240m to Valley Arcade Bay 3", "Head north towards Naivasha Rd", 4, 240),
                    ItineraryStep(ItineraryStepType.BOARD_BUS, "Board Shuttle 119 (KDE 119A)", "Platform Bay 3 • Driver: John Kiprop", 1, 0, "119", "KDE 119A"),
                    ItineraryStep(ItineraryStepType.RIDE_BUS, "Ride 4 stops on Kawangware Route", "Passing Junction & Upper Hill", 24, 5100, "119", "KDE 119A", listOf("Valley Arcade", "Kawangware Junction", "Upper Hill", "St. Austin's Academy")),
                    ItineraryStep(ItineraryStepType.ALIGHT, "Alight at Upper Hill Station", "Alight at Platform A", 1, 0, isAlertTrigger = true),
                    ItineraryStep(ItineraryStepType.WALK_TO_DESTINATION, "Walk 150m to School Reception", "Pedestrian crosswalk", 2, 150)
                )
            ),
            MultiModalPlan(
                id = "plan_least_walk",
                title = "Direct Estate Pick-up Express",
                routeTypeTag = "LEAST_WALKING",
                totalDurationMinutes = 28,
                walkMinutes = 1,
                transitMinutes = 27,
                departureTime = "06:50 AM",
                arrivalTime = "07:18 AM",
                transfersCount = 0,
                primaryLineNumber = "732",
                primaryLineColor = DefaultGreenAccent,
                primaryBusPlate = "KDE 732X",
                crowdLevel = "Empty Seats",
                co2SavingsKg = 3.1f,
                caloriesBurned = 85,
                steps = listOf(
                    ItineraryStep(ItineraryStepType.WALK_TO_STOP, "Walk 40m to Estate Gate Pick-up", "Immediate front porch pickup", 1, 40),
                    ItineraryStep(ItineraryStepType.BOARD_BUS, "Board Express Bus 732 (KDE 732X)", "Direct Boarding with Driver Erick", 1, 0, "732", "KDE 732X"),
                    ItineraryStep(ItineraryStepType.RIDE_BUS, "Ride Express Direct to School", "Express non-stop route", 25, 4800, "732", "KDE 732X"),
                    ItineraryStep(ItineraryStepType.ALIGHT, "Alight directly inside School Gate", "Security guarded drop-off bay", 1, 0, isAlertTrigger = true)
                )
            )
        )
    }

    private fun clearDemoData() {
        _progress.value = 0f
        _etaMinutes.value = 0
        _distanceKm.value = 0f
        _stopsLeft.value = 0
        _progressPct.value = 0
        _routeStops.value = emptyList()
        _savedStops.value = emptyList()
        _nearbyStops.value = emptyList()
        _starredStops.value = emptySet()

        _transitLines.value = emptyList()
        _selectedTransitLine.value = null
        _savedFavoriteLines.value = emptySet()
        _nearbyStations.value = emptyList()
        _savedStationIds.value = emptySet()
        _multiModalPlans.value = emptyList()
        stopLiveGuidance()
        _crowdednessLevel.value = "Unavailable"
        _getOffAlertActive.value = false
        _co2SavedKg.value = 0f
        _caloriesBurned.value = 0
        _shareToastMessage.value = null
        _communityIncidents.value = emptyList()
        _interportalMessages.value = emptyList()
        _students.value = emptyList()
        _journeyEvents.value = emptyList()
        _parentStudentLinks.value = emptyList()
        _registrationData.value = RegistrationData()

        _boardedCount.value = 0
        _kilimaniComplete.value = false
        _driverNextStopName.value = ""
        _driverAssignedBusPlate.value = ""
        _currentUserPhone.value = ""
        _sosActive.value = false
        _activeAlerts.value = emptyList()
        _adminFleetBuses.value = emptyList()
        _driversList.value = emptyList()
        _invoiceHistory.value = emptyList()
        _subscriptionStatus.value = SubscriptionStatus.INACTIVE
        _nextDueDate.value = "Not activated"
        _paybillAccount.value = "M-Pesa STK Push"

        _isLiveGpsTrackingActive.value = false
        _driverGpsLat.value = 0.0
        _driverGpsLng.value = 0.0
        _driverSpeedKmh.value = 0
        _telemetrySourceLabel.value = "NO LIVE DATA"
    }

    // --- MOOVIT TRANSIT INTERACTIVE METHODS ---

    fun selectTransitLine(line: TransitLine?) {
        _selectedTransitLine.value = line
    }

    fun toggleFavoriteLine(lineId: String) {
        val current = _savedFavoriteLines.value.toMutableSet()
        if (current.contains(lineId)) {
            current.remove(lineId)
        } else {
            current.add(lineId)
        }
        _savedFavoriteLines.value = current
    }

    fun toggleSavedStation(stationId: String) {
        val current = _savedStationIds.value.toMutableSet()
        if (current.contains(stationId)) {
            current.remove(stationId)
        } else {
            current.add(stationId)
        }
        _savedStationIds.value = current
    }

    fun startLiveGuidance(plan: MultiModalPlan) {
        _activeLiveGuidance.value = plan
        _currentLiveStepIndex.value = 0
        _liveGuidanceAlightAlertFired.value = false
    }

    fun stopLiveGuidance() {
        _activeLiveGuidance.value = null
        _currentLiveStepIndex.value = 0
        _liveGuidanceAlightAlertFired.value = false
    }

    fun advanceLiveStep() {
        val currentPlan = _activeLiveGuidance.value ?: return
        val nextIndex = _currentLiveStepIndex.value + 1
        if (nextIndex < currentPlan.steps.size) {
            _currentLiveStepIndex.value = nextIndex
            val step = currentPlan.steps[nextIndex]
            if (step.isAlertTrigger || step.type == ItineraryStepType.ALIGHT) {
                _liveGuidanceAlightAlertFired.value = true
            }
        } else {
            // Completed guidance
            stopLiveGuidance()
        }
    }

    fun setCustomPickupStation(stationName: String) {
        val child = currentChild.value ?: return
        val normalizedStop = stationName.trim()
        if (normalizedStop.isEmpty()) return

        if (child.assignedBusPlate.isBlank()) {
            _students.value = _students.value.map { st ->
                if (st.id == child.id) st.copy(pickupStop = normalizedStop) else st
            }
            val fbUid = firebaseAuth?.currentUser?.uid
            val repo = firestoreRepository
            if (fbUid != null && repo != null && child.status in listOf(StudentStatus.NOT_BOARDED, StudentStatus.ABSENT)) {
                viewModelScope.launch {
                    repo.updateStudentByParent(
                        studentId = child.id,
                        status = child.status.name,
                        pickupStop = normalizedStop
                    )
                }
            }
            _shareToastMessage.value = "Updated pickup stop to $normalizedStop for ${child.name}."
        } else {
            sendInterportalMessage(
                senderName = _currentUserName.value,
                senderRole = "PARENT",
                recipientRole = "ADMIN",
                targetBusPlate = child.assignedBusPlate,
                studentName = child.name,
                content = "Pickup stop change request for ${child.name}: $normalizedStop",
                studentId = child.id
            )
            _shareToastMessage.value = "Pickup stop change to $normalizedStop sent for administrator approval."
        }
    }

    fun reportLineDelay(lineId: String, delayMins: Int, reason: String) {
        _transitLines.value = _transitLines.value.map { line ->
            if (line.id == lineId) {
                line.copy(
                    statusType = if (delayMins > 10) LineStatusType.HEAVY_DELAY else LineStatusType.MODERATE_DELAY,
                    statusDetail = "+$delayMins min delay: $reason"
                )
            } else {
                line
            }
        }
        _communityIncidents.value = listOf(
            IncidentReport(
                id = "inc_${System.currentTimeMillis()}",
                title = "Reported +$delayMins min on Line ${lineId.replace("line_", "")}",
                location = reason,
                reportedTime = "Just now",
                votes = 1,
                category = "Traffic"
            )
        ) + _communityIncidents.value
    }


    // --- SUBSCRIPTION MANAGEMENT METHODS ---
    fun setSubscriptionStatus(status: SubscriptionStatus) {
        if (!BuildConfig.DEBUG) return
        _subscriptionStatus.value = status
        _subscriptionToast.value = when (status) {
            SubscriptionStatus.ACTIVE -> "Subscription set to ACTIVE. Fleet system operational."
            SubscriptionStatus.PAYMENT_DUE -> "Subscription set to PAYMENT DUE. Invoice warning enabled."
            SubscriptionStatus.INACTIVE -> "Subscription set to INACTIVE. App features locked."
        }
    }

    fun paySubscriptionInvoice(
        phoneNumber: String,
        onComplete: (Boolean) -> Unit = {}
    ) {
        val cleanPhone = phoneNumber.replace(" ", "").replace("-", "").trim()
        val kenyanPhoneRegex = Regex("^(?:0[17]|\\+?254[17])\\d{8}$")
        if (!kenyanPhoneRegex.matches(cleanPhone)) {
            _subscriptionToast.value = "Enter a valid Kenyan M-Pesa number (e.g., 0712345678 or +254712345678)."
            onComplete(false)
            return
        }
        if (_currentRole.value != UserRole.ADMIN || firebaseAuth?.currentUser == null) {
            _subscriptionToast.value = "Sign in with an authorized school administrator account to pay."
            onComplete(false)
            return
        }

        viewModelScope.launch {
            _paymentProcessing.value = true
            try {
                val callableResult = FirebaseFunctions.getInstance("us-central1")
                    .getHttpsCallable("startSubscriptionPayment")
                    .call(
                        mapOf(
                            "phoneNumber" to cleanPhone,
                            "requestId" to UUID.randomUUID().toString()
                        )
                    )
                    .await()
                val result = callableResult.data as? Map<*, *>
                    ?: throw IllegalStateException("Payment service returned an invalid response.")
                val invoiceId = result["invoiceId"] as? String
                    ?: throw IllegalStateException("Payment service did not return an invoice.")
                _subscriptionToast.value =
                    "M-Pesa prompt sent. Approve it on your phone. Invoice $invoiceId will update when confirmed."
                onComplete(true)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("AppViewModel", "Could not start subscription payment", error)
                _subscriptionToast.value =
                    "Could not start the M-Pesa payment. Check your connection and try again."
                onComplete(false)
            } finally {
                _paymentProcessing.value = false
            }
        }
    }

    fun refreshSubscriptionPayment(invoiceId: String) {
        if (_currentRole.value != UserRole.ADMIN || firebaseAuth?.currentUser == null) {
            _subscriptionToast.value = "Only an authorized school administrator can check payment status."
            return
        }
        viewModelScope.launch {
            try {
                val callableResult = FirebaseFunctions.getInstance("us-central1")
                    .getHttpsCallable("refreshSubscriptionPayment")
                    .call(mapOf("invoiceId" to invoiceId))
                    .await()
                val status = (callableResult.data as? Map<*, *>)?.get("status") as? String
                _subscriptionToast.value = when (status) {
                    "PAID" -> "M-Pesa confirmed the payment."
                    "FAILED" -> "M-Pesa reports that the payment was not completed."
                    else -> "Payment is still pending. Approve the M-Pesa prompt and check again."
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("AppViewModel", "Could not refresh subscription payment", error)
                _subscriptionToast.value = "Could not check the payment status. Try again."
            }
        }
    }

    fun clearSubscriptionToast() {
        _subscriptionToast.value = null
    }

    private suspend fun createFirebaseEmailAccount(
        name: String,
        email: String,
        password: String,
        phone: String?,
        student: FirestoreStudent? = null
    ): FirebaseUser {
        val auth = firebaseAuth
            ?: throw IllegalStateException("Firebase Authentication is unavailable.")
        val repo = firestoreRepository
            ?: throw IllegalStateException("Firestore is unavailable.")
        val firebaseUser = auth.createUserWithEmailAndPassword(email, password).await().user
            ?: throw IllegalStateException("Firebase did not return the newly created user.")
        val userId = firebaseUser.uid

        try {
            val profile = FirestoreUserProfile(
                id = userId,
                userId = userId,
                email = email,
                displayName = name,
                role = "PARENT",
                phone = phone
            )
            val persistenceResult = if (student == null) {
                repo.createUserProfile(profile)
            } else {
                repo.createParentRegistration(profile, student.copy(parentUid = userId))
            }
            persistenceResult.getOrThrow()
        } catch (error: CancellationException) {
            val rollbackError = withContext(NonCancellable) {
                rollbackFirebaseUser(firebaseUser)
            }
            if (rollbackError != null) error.addSuppressed(rollbackError)
            throw error
        } catch (error: Exception) {
            val rollbackError = rollbackFirebaseUser(firebaseUser)
            val failureMessage = if (rollbackError == null) {
                "Account details could not be saved, so the new Firebase account was rolled back."
            } else {
                "Account details could not be saved, and the new Firebase account could not be removed. Contact support."
            }
            throw IllegalStateException(failureMessage, error)
        }

        // Email delivery is retryable and must never roll back a saved registration.
        enrollment.sendVerification(firebaseUser)
        return firebaseUser
    }

    private suspend fun rollbackFirebaseUser(user: FirebaseUser): Exception? = try {
        user.delete().await()
        null
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.e("AppViewModel", "Failed to roll back Firebase account creation", error)
        error
    }

    private suspend fun cacheFirebaseEmailUser(email: String, name: String, role: UserRole) {
        try {
            val dao = userDao
            if (dao == null) {
                Log.w("AppViewModel", "Firebase user profile was not cached locally because Room is unavailable.")
            } else {
                dao.insertUser(
                    UserEntity(
                        email = email,
                        name = name,
                        role = role.name,
                        provider = "firebase_email"
                    )
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("AppViewModel", "Failed to cache Firebase user profile locally", error)
        }
    }

    private fun authErrorMessage(error: Exception): String {
        val causes = generateSequence<Throwable>(error) { it.cause }.toList()
        val authEx = causes.filterIsInstance<FirebaseAuthException>().firstOrNull()
        val fsEx = causes.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
        if (fsEx != null) {
            return when (fsEx.code) {
                FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                    "Firestore denied access to your school data. Contact your school administrator."
                FirebaseFirestoreException.Code.UNAVAILABLE ->
                    "Cloud service temporarily unavailable. Check your connection and try again."
                else -> fsEx.localizedMessage ?: "Database error occurred. Please try again."
            }
        }
        val code = authEx?.errorCode
        val rawMsg = (authEx?.localizedMessage ?: error.localizedMessage).orEmpty()
        return when {
            code == "ERROR_EMAIL_ALREADY_IN_USE" || code == "EMAIL_ALREADY_IN_USE" ->
                "An account with this email already exists."
            code == "ERROR_INVALID_EMAIL" || code == "INVALID_EMAIL" ->
                "Please enter a valid email address."
            code == "ERROR_WEAK_PASSWORD" || code == "WEAK_PASSWORD" ->
                "Password must be at least 8 characters."
            code == "ERROR_WRONG_PASSWORD" || code == "ERROR_INVALID_CREDENTIAL" || code == "INVALID_LOGIN_CREDENTIALS" ->
                "Invalid email or password."
            code == "ERROR_USER_NOT_FOUND" || code == "USER_NOT_FOUND" ->
                "Check your email and password, or activate your school invitation."
            code == "ERROR_USER_DISABLED" || code == "USER_DISABLED" ->
                "This account is disabled. Contact your school administrator."
            code == "ERROR_OPERATION_NOT_ALLOWED" ||
                code == "OPERATION_NOT_ALLOWED" ||
                code == "ERROR_INTERNAL_ERROR" ||
                code == "INTERNAL_ERROR" ||
                rawMsg.contains("internal error", ignoreCase = true) ||
                rawMsg.contains("operation is not allowed", ignoreCase = true) ->
                "Sign-in is temporarily unavailable. Try again or contact your school administrator."
            else -> rawMsg.ifBlank { "Authentication failed. Please try again." }
        }
    }

    private fun signInError(error: Exception): String = when {
        error.unwrapFirestoreException()?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ->
            "Your school access could not be confirmed. Ask the school to check your invitation or bus assignment."
        error is com.google.firebase.FirebaseNetworkException ->
            "Check your connection and sign in again."
        error is com.google.firebase.FirebaseTooManyRequestsException ->
            "Too many attempts. Wait a few minutes before trying again."
        else -> authErrorMessage(error)
    }

    // Email, Google and restored sessions all use this server-authorized path.
    // A missing profile is distinct from a failed or forbidden read.
    private suspend fun openAccount(user: FirebaseUser, expected: UserRole? = null) {
        val auth = checkNotNull(firebaseAuth)
        val repo = checkNotNull(firestoreRepository) { "Account service unavailable. Try again later." }
        val email = user.email.orEmpty().trim().lowercase()
        check(email.isNotBlank()) { "An email address is required to sign in." }
        var profile = repo.getUserProfile(user.uid).getOrThrow()
        if (profile == null && auth.currentUser?.uid == user.uid && isPlatformOwner) {
            // The verified operator already has a server grant. Never infer admin from a UI choice.
            val operator = FirestoreUserProfile(id = user.uid, userId = user.uid,
                email = email, displayName = user.displayName?.takeIf { it.isNotBlank() }
                    ?: email.substringBefore("@"), role = "ADMIN")
            repo.createUserProfile(operator).getOrThrow()
            profile = operator
        }
        check(auth.currentUser?.uid == user.uid) { "Account changed. Please sign in again." }
        if (profile == null) {
            check(expected == null || expected == UserRole.ADMIN) { "Your school profile is missing." }
            // A new Google identity must choose setup explicitly. No profile is created by sign-in.
            if (user.providerData.any { it.providerId == "google.com" } &&
                user.providerData.none { it.providerId == "password" }) {
                _googleSetup.value = true
                return
            }
            // An independent owner has no access to the original school's fleet.
            enrollment.show()
            return
        }
        val role = accountRole(profile.role)
        check(profile.userId == user.uid && role != null) { "Your school profile is incomplete. Contact your school." }
        check(expected == null || expected == role) { "This account uses another portal." }
        when (role) {
            UserRole.ADMIN -> check(isPlatformOwner || repo.staffApproved(user.uid, driver = false)) {
                "Administrator access is inactive. Ask your school to check your invitation."
            }
            UserRole.DRIVER -> check(repo.staffApproved(user.uid, driver = true)) {
                "Ask your administrator to activate your driver account and assign a bus."
            }
            UserRole.PARENT -> Unit
        }
        check(auth.currentUser?.uid == user.uid) { "Account changed. Please sign in again." }
        val name = profile.displayName.ifBlank {
            user.displayName?.takeIf { it.isNotBlank() } ?: email.substringBefore("@")
        }
        enrollment.bind(user)
        _currentUserName.value = name
        _currentUserPhone.value = profile.phone.orEmpty()
        profile.notificationChannel?.let { raw ->
            runCatching { NotificationDeliveryChannel.valueOf(raw) }.getOrNull()?.let { ch ->
                _notificationDeliveryChannel.value = ch
            }
        }
        _currentUser.value = email
        _currentRole.value = role
        startFirestoreRealtimeSync(user.uid, role)
        viewModelScope.launch { cacheFirebaseEmailUser(email, name, role) }
    }

    private suspend fun finishSignIn(user: FirebaseUser, expected: UserRole? = null): String? {
        return try {
            if (withTimeoutOrNull(20000L) { openAccount(user, expected); true } == true) return null
            "Your profile took too long to load. Check your connection and try again."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            signInError(e)
        }.also {
            if (firebaseAuth?.currentUser?.uid == user.uid) firebaseAuth?.signOut()
        }
    }

    fun signIn(email: String, passwordRaw: String = "", role: UserRole? = null,
               onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        if (_signingIn.value) {
            onComplete(false, "Please wait a moment before trying again.")
            return
        }
        _signingIn.value = true
        _signInMessage.value = null
        viewModelScope.launch {
            try {
                val trimmedEmail = email.trim().lowercase()

                val limitCheck = checkSignInRateLimit(trimmedEmail)
                if (!limitCheck.first) {
                    onComplete(false, limitCheck.second)
                    return@launch
                }

                // Cached sign-in providers can change when an account links a password.
                val user = if (BuildConfig.DEBUG) userDao?.getUserByEmail(trimmedEmail) else null

                if (BuildConfig.DEBUG && user?.provider == "email") {
                    if (!verifyPassword(passwordRaw, user.passwordHash)) {
                        recordSignInAttempt(trimmedEmail, success = false)
                        onComplete(false, "Invalid email or password.")
                        return@launch
                    }

                    val localRole = when (user.role) {
                        "PARENT" -> UserRole.PARENT
                        "DRIVER" -> UserRole.DRIVER
                        "ADMIN" -> UserRole.ADMIN
                        else -> UserRole.PARENT
                    }
                    if (role != null && localRole != role) {
                        val expectedPortal = when (localRole) {
                            UserRole.PARENT -> "Parent"
                            UserRole.DRIVER -> "Driver"
                            UserRole.ADMIN -> "School Administrator"
                        }
                        onComplete(false, "This account is registered as a $expectedPortal. Please use the correct login portal.")
                        return@launch
                    }

                    _currentUser.value = user.email
                    _currentRole.value = localRole
                    _currentUserName.value = user.name
                    recordSignInAttempt(trimmedEmail, success = true)
                    onComplete(true, "Signed in successfully!")
                    return@launch
                }
                val auth = firebaseAuth
                if (auth == null) {
                    onComplete(false, "Account service unavailable. Please try again later.")
                    return@launch
                }
                val userSession = auth.signInWithEmailAndPassword(trimmedEmail, passwordRaw).await().user
                if (userSession == null) {
                    onComplete(false, "Please sign in again.")
                    return@launch
                }
                recordSignInAttempt(trimmedEmail, success = true)
                val failure = finishSignIn(userSession, role)
                onComplete(failure == null, failure ?: "Signed in successfully!")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                recordSignInAttempt(email.trim().lowercase(), success = false)
                onComplete(false, signInError(e))
            } finally {
                _signingIn.value = false
            }
        }
    }

    fun handleGoogleFirebaseUser(user: FirebaseUser, onComplete: (Boolean, String) -> Unit) {
        if (_signingIn.value) {
            onComplete(false, "A sign-in is already in progress.")
            return
        }
        _signingIn.value = true
        _signInMessage.value = null
        viewModelScope.launch {
            try {
                val email = user.email.orEmpty().trim().lowercase()
                val limit = checkSignInRateLimit(email)
                if (!limit.first) {
                    if (firebaseAuth?.currentUser?.uid == user.uid) firebaseAuth?.signOut()
                    onComplete(false, limit.second)
                    return@launch
                }
                val failure = finishSignIn(user)
                if (failure == null) recordSignInAttempt(email, success = true)
                onComplete(failure == null, failure ?: "Signed in successfully!")
            } finally {
                _signingIn.value = false
            }
        }
    }

    // Sign up logic: restricts self-registration to Parent role and enforces salted hashing
    fun signUp(name: String, email: String, role: UserRole, provider: String, passwordRaw: String = "", onComplete: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            try {
                val trimmedEmail = email.trim().lowercase()
                val trimmedName = name.trim()

                if (role != UserRole.PARENT) {
                    onComplete(false, "Driver and School Administrator accounts are provisioned by your school administrator.")
                    return@launch
                }

                if (trimmedName.isBlank() || !android.util.Patterns.EMAIL_ADDRESS.matcher(trimmedEmail).matches()) {
                    onComplete(false, "Please enter a valid full name and email address.")
                    return@launch
                }

                if (provider != "email") {
                    onComplete(false, "Use Google Sign-In for Google accounts.")
                    return@launch
                }

                if (passwordRaw.length < 8) {
                    onComplete(false, "Password must be at least 8 characters.")
                    return@launch
                }

                val limitCheck = checkSignUpRateLimit(trimmedEmail)
                if (!limitCheck.first) {
                    onComplete(false, limitCheck.second)
                    return@launch
                }
                recordSignUpAttempt(trimmedEmail)

                if (BuildConfig.DEBUG && (firebaseAuth == null || firestoreRepository == null)) {
                    val dao = userDao
                    if (dao == null) {
                        onComplete(false, "Local demo account storage is unavailable.")
                        return@launch
                    }
                    if (dao.getUserByEmail(trimmedEmail) != null) {
                        onComplete(false, "Account with this email already exists.")
                        return@launch
                    }
                    dao.insertUser(
                        UserEntity(
                            email = trimmedEmail,
                            name = trimmedName,
                            role = "PARENT",
                            provider = "email",
                            passwordHash = hashPasswordSalted(passwordRaw)
                        )
                    )

                    _currentUser.value = trimmedEmail
                    _currentRole.value = UserRole.PARENT
                    _currentUserName.value = trimmedName
                    onComplete(true, "Demo account created locally. Configure Firebase for cloud registration.")
                    return@launch
                }

                val firebaseUser = createFirebaseEmailAccount(
                    name = trimmedName,
                    email = trimmedEmail,
                    password = passwordRaw,
                    phone = null
                )
                cacheFirebaseEmailUser(trimmedEmail, trimmedName, UserRole.PARENT)

                _currentUser.value = trimmedEmail
                _currentRole.value = UserRole.PARENT
                _currentUserName.value = trimmedName
                startFirestoreRealtimeSync(firebaseUser.uid, UserRole.PARENT)

                onComplete(true, "Registration successful!")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onComplete(false, "Sign up error: ${authErrorMessage(e)}")
            }
        }
    }

    private suspend fun unregisterPush() {
        if (!supportsCloudPush) return
        val uid = firebaseAuth?.currentUser?.uid ?: return
        withTimeoutOrNull(2500L) {
            runCatching {
                val token = FirebaseMessaging.getInstance().token.await()
                firestoreRepository?.removeDeviceMessagingToken(uid, token)
            }
        }
    }

    fun signOut() {
        viewModelScope.launch {
            stopDriverGpsTracking()
            stopFirestoreRealtimeSync()
            unregisterPush()
            clearCredentials()
            _currentUser.value = null
            _currentRole.value = null
            _currentUserName.value = "User"
            _currentUserPhone.value = ""
            resetData()
        }
    }

    fun deleteCurrentAccount(onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        viewModelScope.launch {
            try {
                val currentEmail = _currentUser.value
                val fbUser = firebaseAuth?.currentUser
                if (fbUser != null) {
                    val tokenResult = runCatching { fbUser.getIdToken(false).await() }.getOrNull()
                    if (tokenResult != null) {
                        val ageSeconds = (System.currentTimeMillis() / 1000L) - tokenResult.authTimestamp
                        if (ageSeconds > 240L) {
                            onComplete(
                                false,
                                "For security, please sign out and sign in again before deleting your account."
                            )
                            return@launch
                        }
                    }

                    stopDriverGpsTracking()
                    stopFirestoreRealtimeSync()
                    unregisterPush()

                    val firestoreDeleteResult = firestoreRepository?.deleteUserAccountData(fbUser.uid)
                    if (firestoreDeleteResult?.isFailure == true) {
                        val err = firestoreDeleteResult.exceptionOrNull()
                        onComplete(false, err?.localizedMessage ?: "Could not delete cloud account profile.")
                        return@launch
                    }

                    fbUser.delete().await()
                } else {
                    stopDriverGpsTracking()
                    stopFirestoreRealtimeSync()
                }

                currentEmail?.trim()?.lowercase()?.takeIf { it.isNotBlank() }?.let { email ->
                    runCatching { userDao?.deleteUserByEmail(email) }
                }
                runCatching { preferencesStore.clearAll() }
                clearCredentials()

                _currentUser.value = null
                _currentRole.value = null
                _currentUserName.value = "User"
                _currentUserPhone.value = ""
                _driverAssignedBusPlate.value = ""
                resetData()
                onComplete(true, "Account and local app data deleted.")
            } catch (e: CancellationException) {
                throw e
            } catch (_: FirebaseAuthRecentLoginRequiredException) {
                onComplete(
                    false,
                    "For security, please sign out and sign in again before deleting your account."
                )
            } catch (e: Exception) {
                onComplete(false, authErrorMessage(e))
            }
        }
    }

    fun updateParentProfile(displayName: String, phone: String, onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        val trimmedName = displayName.trim()
        val trimmedPhone = phone.trim()
        if (trimmedName.isEmpty()) {
            onComplete(false, "Please enter a valid name.")
            return
        }
        _currentUserName.value = trimmedName
        _currentUserPhone.value = trimmedPhone
        val email = _currentUser.value
        val fbUid = firebaseAuth?.currentUser?.uid
        val repo = firestoreRepository

        viewModelScope.launch {
            if (email != null) {
                runCatching {
                    val existing = userDao?.getUserByEmail(email)
                    if (existing != null) {
                        userDao?.insertUser(existing.copy(name = trimmedName))
                    }
                }
            }
            if (fbUid != null && repo != null) {
                repo.updateUserProfile(fbUid, trimmedName, trimmedPhone.takeIf { it.isNotBlank() }).fold(
                    onSuccess = { onComplete(true, "Profile updated.") },
                    onFailure = { error ->
                        onComplete(false, error.localizedMessage ?: "Could not save profile to cloud.")
                    }
                )
            } else {
                onComplete(true, "Profile updated locally.")
            }
        }
    }

    fun clearLocationErrorNotice() {
        _locationErrorNotice.value = null
    }

    fun startDriverGpsTracking() {
        val context = getApplication<Application>()
        if (_currentRole.value != UserRole.DRIVER) {
            _locationErrorNotice.value = "Only an assigned driver can share live bus location."
            return
        }
        if (!DriverLocationTracker.hasLocationPermission(context)) {
            _isLiveGpsTrackingActive.value = false
            _telemetrySourceLabel.value = if (BuildConfig.DEBUG) "SCHEDULE ESTIMATE" else "NO LIVE DATA"
            _locationErrorNotice.value = "Location permission required to stream live GPS telemetry."
            return
        }
        val firebaseUid = firebaseAuth?.currentUser?.uid
        if (firebaseUid == null && !BuildConfig.DEBUG) {
            _isLiveGpsTrackingActive.value = false
            _telemetrySourceLabel.value = "NO LIVE DATA"
            _locationErrorNotice.value = "Sign in with your driver account to share live location."
            return
        }

        _locationErrorNotice.value = null
        gpsTrackingJob?.cancel()
        DriverLocationTracker.clearTrackingError()
        DriverLocationTracker.clearPublishedLocation()
        _isLiveGpsTrackingActive.value = true
        _telemetrySourceLabel.value = "WAITING FOR GPS"
        gpsTrackingJob = viewModelScope.launch {
            if (firebaseUid == null) {
                launch {
                    DriverLocationTracker.locationUpdates(context)
                        .catch { error ->
                            if (error is CancellationException) throw error
                            DriverLocationTracker.publishTrackingError(
                                error.localizedMessage ?: "Unable to read GPS location."
                            )
                        }
                        .collect(DriverLocationTracker::publishLocation)
                }
            } else {
                try {
                    ContextCompat.startForegroundService(
                        context,
                        Intent(context, DriverLocationForegroundService::class.java)
                            .setAction(DriverLocationForegroundService.ACTION_START)
                    )
                } catch (error: Exception) {
                    DriverLocationTracker.publishTrackingError(
                        error.localizedMessage ?: "Could not start background location sharing."
                    )
                }
            }

            combine(DriverLocationTracker.latestLocation, DriverLocationTracker.trackingError) {
                    location, error -> location to error
                }
                .collect { (location, error) ->
                    if (error != null) {
                        _isLiveGpsTrackingActive.value = false
                        _telemetrySourceLabel.value =
                            if (BuildConfig.DEBUG) "SCHEDULE ESTIMATE" else "NO LIVE DATA"
                        _locationErrorNotice.value = error
                    } else if (location != null) {
                        _telemetrySourceLabel.value = "LIVE DEVICE GPS"
                        updateLiveDriverLocation(location.latitude, location.longitude, location.speed)
                    }
                }
        }
    }

    fun stopDriverGpsTracking() {
        gpsTrackingJob?.cancel()
        gpsTrackingJob = null
        val application = getApplication<Application>()
        application.stopService(
            Intent(application, DriverLocationForegroundService::class.java)
        )
        DriverLocationTracker.clearPublishedLocation()
        DriverLocationTracker.clearTrackingError()
        _isLiveGpsTrackingActive.value = false
        _telemetrySourceLabel.value = if (BuildConfig.DEBUG) "SCHEDULE ESTIMATE" else "NO LIVE DATA"
        _driverSpeedKmh.value = 0
    }

    fun updateLiveDriverLocation(lat: Double, lng: Double, speedMetersPerSec: Float) {
        _driverGpsLat.value = lat
        _driverGpsLng.value = lng
        val speedKmh = (speedMetersPerSec * 3.6f).toInt().coerceAtLeast(0)
        _driverSpeedKmh.value = speedKmh
        val hasOperationalContext = BuildConfig.DEBUG ||
            _isLiveGpsTrackingActive.value ||
            _routeStops.value.isNotEmpty() ||
            _adminFleetBuses.value.isNotEmpty() ||
            _driverAssignedBusPlate.value.isNotBlank()
        if (!hasOperationalContext) return

        if (!BuildConfig.DEBUG) return
        val routeProgress = DriverLocationTracker.computeRouteProgress(lat, lng)
        val remaining = 1f - routeProgress
        _progress.value = routeProgress
        _progressPct.value = (routeProgress * 100).toInt()
        _distanceKm.value = DriverLocationTracker.estimateRemainingDistanceKm(routeProgress)
        _etaMinutes.value = (15 * remaining).toInt().coerceAtLeast(1)
        val stopCount = _routeStops.value.size.coerceAtLeast(1)
        _stopsLeft.value = ((remaining * stopCount).toInt()).coerceIn(0, stopCount)

        _routeStops.value = _routeStops.value.mapIndexed { idx, stop ->
            val threshold = (idx + 1).toFloat() / (stopCount + 0.5f)
            val prevThreshold = idx.toFloat() / (stopCount + 0.5f)
            val isComp = routeProgress > threshold
            val isCurr = routeProgress > prevThreshold && routeProgress <= threshold
            stop.copy(
                isCompleted = isComp,
                isCurrent = isCurr,
                isPending = !isComp && !isCurr
            )
        }

        val assignedPlate = _driverAssignedBusPlate.value
        _adminFleetBuses.value = _adminFleetBuses.value.mapIndexed { idx, bus ->
            if ((assignedPlate.isNotBlank() && bus.plate == assignedPlate) || (assignedPlate.isBlank() && idx == 0)) {
                bus.copy(latOffset = routeProgress, speed = speedKmh)
            } else bus
        }
    }

    // --- LIVE SIMULATION TIMER (Runs every 2.5 seconds when live GPS is off) ---
    private fun startSimulation() {
        if (!BuildConfig.DEBUG) return

        simulationJob?.cancel()
        simulationJob = viewModelScope.launch {
            while (true) {
                delay(2500)

                if (!_isLiveGpsTrackingActive.value) {
                    // 1. Advance Route progress for schedule estimate preview
                    var nextProgress = _progress.value + 0.04f
                    if (nextProgress > 1f) {
                        nextProgress = 0f // Loop back
                    }
                    _progress.value = nextProgress

                    val remaining = 1f - nextProgress
                    val eta = (15 * remaining).toInt().coerceAtLeast(1)
                    _etaMinutes.value = eta
                    _distanceKm.value = kotlin.math.round(4.8f * remaining * 10f) / 10f

                    val countLeft = when {
                        nextProgress < 0.25f -> 3
                        nextProgress < 0.55f -> 2
                        nextProgress < 0.85f -> 1
                        else -> 0
                    }
                    _stopsLeft.value = countLeft
                    _progressPct.value = (nextProgress * 100).toInt()

                    _routeStops.value = _routeStops.value.mapIndexed { idx, stop ->
                        val isComp = when (idx) {
                            0 -> nextProgress > 0.15f
                            1 -> nextProgress > 0.45f
                            2 -> nextProgress > 0.75f
                            3 -> nextProgress > 0.95f
                            else -> false
                        }
                        val isCurr = when (idx) {
                            0 -> nextProgress <= 0.15f
                            1 -> nextProgress > 0.15f && nextProgress <= 0.45f
                            2 -> nextProgress > 0.45f && nextProgress <= 0.75f
                            3 -> nextProgress > 0.75f
                            else -> false
                        }
                        stop.copy(
                            isCompleted = isComp,
                            isCurrent = isCurr,
                            isPending = !isComp && !isCurr,
                            liveEtaMin = (stop.liveEtaMin - 1).coerceAtLeast(0)
                        )
                    }
                }

                // 2. Increment Admin buses simulated movement using sine/cosine phase shift
                adminDriftTicks += 0.05f
                _adminFleetBuses.value = _adminFleetBuses.value.mapIndexed { idx, bus ->
                    if (bus.plate == "KDE 991Z" || (idx == 0 && _isLiveGpsTrackingActive.value)) bus
                    else {
                        val speedPhase = adminDriftTicks * (1f + (idx * 0.15f))
                        val progressOffset = (0.2f * idx + (sin(speedPhase) * 0.15f + 0.5f)).coerceIn(0f, 1f).toFloat()

                        val newCount = if (idx == 0) {
                            12 + _boardedCount.value
                        } else {
                            bus.studentCount
                        }

                        bus.copy(
                            latOffset = progressOffset,
                            studentCount = newCount,
                            occupancyCount = newCount
                        )
                    }
                }
            }
        }
    }

    // Star stops toggling
    fun toggleStarStop(stopName: String) {
        val current = _starredStops.value.toMutableSet()
        if (current.contains(stopName)) {
            current.remove(stopName)
        } else {
            current.add(stopName)
        }
        _starredStops.value = current
    }

    fun selectRouteOption(option: String) {
        _selectedRouteOption.value = option
    }

    // --- INTERCONNECTED PORTAL CONTROLLERS ---
    fun updateStudentStatus(studentId: String, newStatus: StudentStatus, reason: String? = null) {
        val currentTimeStr = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
        val uid = firebaseAuth?.currentUser?.uid
        val repo = firestoreRepository
        if (uid == null || repo == null) {
            if (BuildConfig.DEBUG) applyAttendance(studentId, newStatus, reason, currentTimeStr)
            return
        }
        val role = _currentRole.value ?: return
        val student = _students.value.find { it.id == studentId } ?: return
        if (role == UserRole.PARENT && (!student.status.allowsParentAttendance() ||
                !newStatus.allowsParentAttendance())) return
        if (role == UserRole.DRIVER && (_driverAssignedBusPlate.value.isBlank() ||
                student.assignedBusPlate != _driverAssignedBusPlate.value)) return
        viewModelScope.launch {
            val result = when (role) {
                UserRole.PARENT -> repo.updateStudentByParent(studentId, newStatus.name, absentReason = reason)
                UserRole.DRIVER, UserRole.ADMIN -> repo.updateStudentStatusByDriver(
                    studentId, newStatus.name, currentTimeStr.takeIf { newStatus == StudentStatus.BOARDED }
                )
            }
            if (firebaseAuth?.currentUser?.uid != uid || _currentRole.value != role) return@launch
            if (result.isFailure) {
                android.widget.Toast.makeText(getApplication<Application>(),
                    "Attendance was not saved. Refresh the roster and try again.",
                    android.widget.Toast.LENGTH_LONG).show()
                return@launch
            }
            // Only announce confirmed changes, and never forward them to a different bus.
            if (_students.value.any { it.id == studentId && it.assignedBusPlate == student.assignedBusPlate }) {
                applyAttendance(studentId, newStatus, reason, currentTimeStr)
            }
        }
    }

    fun resetRosterForTrip(
        session: com.example.models.TripSession,
        includeAbsent: Boolean = false,
        onComplete: (Boolean, String) -> Unit
    ) {
        val role = _currentRole.value
        if (role == null || role == UserRole.PARENT) {
            onComplete(false, "Only admins and drivers can reset the trip roster.")
            return
        }
        val busPlate = _driverAssignedBusPlate.value
        val targets = com.example.models.TripResetPolicy.eligibleStudents(
            students = _students.value,
            role = role,
            driverBusPlate = busPlate,
            includeAbsent = includeAbsent
        )
        val scopeLabel = if (role == UserRole.DRIVER && busPlate.isNotBlank()) "Bus $busPlate" else "fleet roster"
        if (targets.isEmpty()) {
            onComplete(true, session.summaryMessage(0, scopeLabel))
            return
        }
        val uid = firebaseAuth?.currentUser?.uid
        val repo = firestoreRepository
        if (uid == null || repo == null) {
            if (BuildConfig.DEBUG) {
                val targetIds = targets.map { it.id }.toSet()
                _students.value = _students.value.map { st ->
                    if (st.id in targetIds) {
                        st.copy(
                            status = StudentStatus.NOT_BOARDED,
                            boarded = false,
                            boardedTime = "",
                            absentReason = if (role == UserRole.ADMIN) "" else st.absentReason
                        )
                    } else st
                }
                _boardedCount.value = _students.value.count { it.status == StudentStatus.BOARDED }
                onComplete(true, session.summaryMessage(targets.size, scopeLabel))
            } else {
                onComplete(false, "Sign in again before resetting the roster.")
            }
            return
        }
        viewModelScope.launch {
            val result = repo.resetStudentsForTrip(
                studentIds = targets.map { it.id },
                isAdmin = (role == UserRole.ADMIN)
            )
            if (firebaseAuth?.currentUser?.uid != uid || _currentRole.value != role) return@launch
            result.onSuccess { count ->
                val targetIds = targets.map { it.id }.toSet()
                _students.value = _students.value.map { st ->
                    if (st.id in targetIds) {
                        st.copy(
                            status = StudentStatus.NOT_BOARDED,
                            boarded = false,
                            boardedTime = "",
                            absentReason = if (role == UserRole.ADMIN) "" else st.absentReason
                        )
                    } else st
                }
                _boardedCount.value = _students.value.count { it.status == StudentStatus.BOARDED }
                _adminFleetBuses.value = _adminFleetBuses.value.map { bus ->
                    val boardedOnBus = _students.value.count {
                        it.assignedBusPlate.equals(bus.plate, ignoreCase = true) &&
                            it.status == StudentStatus.BOARDED
                    }
                    bus.copy(occupancyCount = boardedOnBus)
                }
                onComplete(true, session.summaryMessage(count, scopeLabel))
            }.onFailure {
                onComplete(false, "Could not reset roster. Check your connection and try again.")
            }
        }
    }

    private fun applyAttendance(studentId: String, newStatus: StudentStatus, reason: String?, currentTimeStr: String) {
        var targetStudentName = ""
        var targetBusPlate = ""
        var parentName = ""

        _students.value = _students.value.map { st ->
            if (st.id == studentId) {
                targetStudentName = st.name
                targetBusPlate = st.assignedBusPlate
                parentName = st.parentName
                val isBoardedNow = (newStatus == StudentStatus.BOARDED)
                st.copy(
                    status = newStatus,
                    boarded = isBoardedNow,
                    boardedTime = if (isBoardedNow) currentTimeStr else st.boardedTime,
                    absentReason = if (newStatus == StudentStatus.ABSENT) (reason ?: "Absent request by parent") else st.absentReason
                )
            } else st
        }

        // Recalculate boarded count
        _boardedCount.value = _students.value.count { it.status == StudentStatus.BOARDED }

        // Update Fleet Bus occupancy dynamically
        _adminFleetBuses.value = _adminFleetBuses.value.map { bus ->
            if (bus.plate == targetBusPlate) {
                val busStudentCount = _students.value.count { it.assignedBusPlate == bus.plate }
                val busBoardedCount = _students.value.count { it.assignedBusPlate == bus.plate && it.status == StudentStatus.BOARDED }
                bus.copy(
                    studentCount = busStudentCount,
                    occupancyCount = busBoardedCount
                )
            } else bus
        }

        // Announce the change using the current account's role.
        val actionText = when (newStatus) {
            StudentStatus.BOARDED -> "boarded Bus $targetBusPlate at $currentTimeStr"
            StudentStatus.DROPPED_OFF -> "safely arrived and dropped off at school"
            StudentStatus.ABSENT -> "marked absent today"
            StudentStatus.NOT_BOARDED -> "status reset to waiting at stop"
        }

        val eventType = when (newStatus) {
            StudentStatus.BOARDED -> JourneyEventType.BOARDED
            StudentStatus.DROPPED_OFF -> JourneyEventType.ARRIVED_SCHOOL
            StudentStatus.ABSENT -> JourneyEventType.ALIGHTED
            StudentStatus.NOT_BOARDED -> JourneyEventType.IN_TRANSIT
        }
        val currentStopName = _students.value.find { it.id == studentId }?.pickupStop ?: "Kilimani Stop"
        val newJourneyEvent = JourneyEvent(
            studentId = studentId,
            eventType = eventType,
            stopName = currentStopName,
            busPlate = targetBusPlate,
            timestamp = currentTimeStr,
            notes = "Student $targetStudentName $actionText."
        )
        _journeyEvents.value = listOf(newJourneyEvent) + _journeyEvents.value

        val fromParent = _currentRole.value == UserRole.PARENT
        if (targetBusPlate.isNotBlank()) sendInterportalMessage(
            senderName = if (fromParent) _currentUserName.value else "System Sync",
            senderRole = if (fromParent) "PARENT" else "SYSTEM",
            recipientRole = if (fromParent) "DRIVER" else "ALL",
            targetBusPlate = targetBusPlate,
            studentName = targetStudentName,
            content = "Student Update: $targetStudentName $actionText.",
            studentId = studentId
        )

        if (newStatus == StudentStatus.BOARDED && toggleChildBoarded.value) {
            SafiriNotificationManager.sendNotification(
                context = getApplication(),
                channelId = SafiriNotificationManager.CHANNEL_BOARDING,
                notificationId = 1002 + (studentId.hashCode() and 0xFF),
                title = "Safiri Boarding Update",
                body = "$targetStudentName boarded Bus $targetBusPlate at $currentTimeStr."
            )
        } else if (newStatus == StudentStatus.DROPPED_OFF && toggleTripCompleted.value) {
            SafiriNotificationManager.sendNotification(
                context = getApplication(),
                channelId = SafiriNotificationManager.CHANNEL_BOARDING,
                notificationId = 1002 + (studentId.hashCode() and 0xFF),
                title = "Safiri Safe Arrival",
                body = "$targetStudentName safely arrived at school."
            )
        }
    }

    fun registerParentWithChild(
        parentFullName: String,
        parentEmail: String,
        parentPassword: String,
        parentPhone: String,
        childFullName: String,
        childGrade: String,
        schoolName: String,
        pickupStop: String,
        photoUrl: String? = null,
        photoUri: Uri? = null,
        onComplete: (Boolean, String) -> Unit
    ) {
        val signedInFbUser = firebaseAuth?.currentUser
        val effectiveEmail = parentEmail.trim().lowercase()
        if (signedInFbUser != null && (parentPassword.isNotEmpty() ||
                !signedInFbUser.email.equals(effectiveEmail, ignoreCase = true))) {
            onComplete(false, "An account is already signed in. Sign out before creating another account.")
            return
        }
        val trimmedParentName = parentFullName.trim()
        val trimmedChildName = childFullName.trim()

        viewModelScope.launch {
            try {
                val hasValidPasswordOrGoogle = signedInFbUser != null || (parentPassword.isNotBlank() && parentPassword.length >= 8)
                if (effectiveEmail.length > 160 || !android.util.Patterns.EMAIL_ADDRESS.matcher(effectiveEmail).matches() ||
                    trimmedParentName.length !in 2..100 ||
                    trimmedChildName.length !in 1..100 ||
                    !hasValidPasswordOrGoogle ||
                    parentPhone.trim().length !in 3..30 ||
                    pickupStop.trim().length !in 1..120 ||
                    schoolName.trim().length !in 1..120
                ) {
                    onComplete(false, "Check the parent, student, phone, school, and pickup details and try again.")
                    return@launch
                }

                val rateLimitCheck = checkSignUpRateLimit(effectiveEmail)
                if (!rateLimitCheck.first) {
                    onComplete(false, rateLimitCheck.second)
                    return@launch
                }
                recordSignUpAttempt(effectiveEmail)

                val initials = trimmedChildName.split(" ")
                    .take(2)
                    .mapNotNull { it.firstOrNull()?.uppercaseChar() }
                    .joinToString("")
                val newStudentId = "student_${System.currentTimeMillis()}"
                val isLocalDemo = BuildConfig.DEBUG && (firebaseAuth == null || firestoreRepository == null)
                val assignedBus = if (isLocalDemo) {
                    when {
                        pickupStop.contains("Kawangware", ignoreCase = true) -> "KBZ 441G"
                        pickupStop.contains("Westlands", ignoreCase = true) -> "KDE 119A"
                        pickupStop.contains("Upper Hill", ignoreCase = true) -> "KDE 902Y"
                        else -> "KDE 732X"
                    }
                } else {
                    ""
                }
                val newStudent = Student(
                    id = newStudentId,
                    name = trimmedChildName,
                    initials = initials.ifBlank { "ST" },
                    avatarColor = DefaultAccentBlue,
                    parentName = trimmedParentName,
                    parentEmail = effectiveEmail,
                    parentPhone = parentPhone.trim(),
                    assignedBusPlate = assignedBus,
                    assignedDriverName = if (isLocalDemo) "Erick Mwangi" else "",
                    pickupStop = pickupStop.trim(),
                    dropoffStop = schoolName.trim(),
                    status = StudentStatus.NOT_BOARDED,
                    classGrade = childGrade.trim(),
                    schoolName = schoolName.trim(),
                    photoUrl = photoUrl,
                    routeId = if (isLocalDemo) "route_1" else ""
                )

                var firebaseUid: String? = null
                if (isLocalDemo) {
                    val dao = userDao
                    if (dao == null) {
                        onComplete(false, "Local demo account storage is unavailable.")
                        return@launch
                    }
                    if (dao.getUserByEmail(effectiveEmail) != null) {
                        onComplete(false, "Account with this email already exists.")
                        return@launch
                    }
                    dao.insertUser(
                        UserEntity(
                            email = effectiveEmail,
                            name = trimmedParentName,
                            role = "PARENT",
                            provider = "email",
                            passwordHash = hashPasswordSalted(parentPassword)
                        )
                    )
                } else if (signedInFbUser != null) {
                    val repo = firestoreRepository
                        ?: throw IllegalStateException("Firestore is unavailable.")
                    val userId = signedInFbUser.uid
                    val existing = repo.getUserProfile(userId).getOrThrow()
                    if (existing != null && existing.role != "PARENT") {
                        onComplete(false, "Use a separate parent account for child registration.")
                        return@launch
                    }
                    val profile = FirestoreUserProfile(
                        id = userId,
                        userId = userId,
                        email = effectiveEmail,
                        displayName = trimmedParentName,
                        role = "PARENT",
                        phone = parentPhone.trim()
                    )
                    repo.createParentRegistration(
                        profile,
                        newStudent.toFirestoreStudent(parentUid = userId)
                    ).getOrThrow()
                    firebaseUid = userId
                    runCatching {
                        userDao?.insertUser(
                            UserEntity(
                                email = effectiveEmail,
                                name = trimmedParentName,
                                role = "PARENT",
                                provider = "google",
                                passwordHash = ""
                            )
                        )
                    }
                } else {
                    // The account helper writes both documents in one batch and rolls
                    // back only this newly created Auth user if persistence fails.
                    val parent = createFirebaseEmailAccount(
                        name = trimmedParentName,
                        email = effectiveEmail,
                        password = parentPassword,
                        phone = parentPhone.trim(),
                        student = newStudent.toFirestoreStudent(parentUid = "")
                    )
                    firebaseUid = parent.uid
                    cacheFirebaseEmailUser(effectiveEmail, trimmedParentName, UserRole.PARENT)
                }

                var finalStudent = newStudent
                var photoSyncNote = ""
                if (photoUri != null) {
                    if (isSupabaseStorageConfigured) {
                        val uploadResult = supabaseStorageRepository.uploadImageUri(
                            context = getApplication(),
                            imageUri = photoUri,
                            folder = "students",
                            fileBaseName = newStudentId
                        )
                        uploadResult.onSuccess { uploadedUrl ->
                            finalStudent = finalStudent.copy(photoUrl = uploadedUrl)
                            firestoreRepository?.updateStudentPhotoUrl(newStudentId, uploadedUrl)
                        }.onFailure { err ->
                            photoSyncNote = " (Photo sync skipped: ${err.localizedMessage ?: "storage error"})"
                        }
                    } else {
                        val encodedResult = StudentPhotoEncoder.encodeThumbnailDataUri(getApplication(), photoUri)
                        encodedResult.onSuccess { dataUri ->
                            finalStudent = finalStudent.copy(photoUrl = dataUri)
                            if (firebaseUid != null) {
                                firestoreRepository?.updateStudentPhotoUrl(newStudentId, dataUri)
                                photoSyncNote = " (Photo backed up to Firebase Cloud)"
                            } else {
                                photoSyncNote = " (Photo saved locally)"
                            }
                        }.onFailure {
                            finalStudent = finalStudent.copy(photoUrl = photoUri.toString())
                            photoSyncNote = " (Local photo saved)"
                        }
                    }
                }

                _currentUser.value = effectiveEmail
                _currentRole.value = UserRole.PARENT
                _currentUserName.value = trimmedParentName
                _currentUserPhone.value = parentPhone.trim()
                _students.value = _students.value.filterNot { it.id == finalStudent.id } + finalStudent
                _parentStudentLinks.value = _parentStudentLinks.value + ParentStudentLink(
                    parentId = effectiveEmail,
                    studentId = newStudentId,
                    relationship = "parent",
                    isPrimary = true
                )
                if (BuildConfig.DEBUG) addDemoRegistrationEvent(finalStudent)
                firebaseUid?.let { startFirestoreRealtimeSync(it, UserRole.PARENT) }

                val message = if (isLocalDemo) {
                    "Demo account created locally. Configure Firebase for cloud registration.$photoSyncNote"
                } else {
                    "Registration successful!$photoSyncNote"
                }
                onComplete(true, message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onComplete(false, "Registration failed: ${authErrorMessage(e)}")
            }
        }
    }

    fun uploadStudentPhotoToSupabase(
        studentId: String,
        imageUri: Uri,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        viewModelScope.launch {
            if (isSupabaseStorageConfigured) {
                supabaseStorageRepository.uploadImageUri(
                    context = getApplication(),
                    imageUri = imageUri,
                    folder = "students",
                    fileBaseName = studentId
                ).fold(
                    onSuccess = { publicUrl ->
                        _students.value = _students.value.map { st ->
                            if (st.id == studentId) st.copy(photoUrl = publicUrl) else st
                        }
                        val repo = firestoreRepository
                        if (repo != null && firebaseAuth?.currentUser != null) {
                            repo.updateStudentPhotoUrl(studentId, publicUrl)
                        }
                        onComplete(true, "Student photo saved to Supabase Storage.")
                    },
                    onFailure = { error ->
                        onComplete(false, error.localizedMessage ?: "Could not upload photo to Supabase Storage.")
                    }
                )
                return@launch
            }

            val encoded = StudentPhotoEncoder.encodeThumbnailDataUri(getApplication(), imageUri)
                .getOrElse { err ->
                    onComplete(false, err.localizedMessage ?: "Could not process selected photo.")
                    return@launch
                }

            _students.value = _students.value.map { st ->
                if (st.id == studentId) st.copy(photoUrl = encoded) else st
            }

            val repo = firestoreRepository
            if (repo != null && firebaseAuth?.currentUser != null) {
                repo.updateStudentPhotoUrl(studentId, encoded).fold(
                    onSuccess = {
                        onComplete(true, "Student photo saved to Firebase Cloud.")
                    },
                    onFailure = { err ->
                        onComplete(false, err.localizedMessage ?: "Saved locally, but Firebase sync failed.")
                    }
                )
            } else {
                onComplete(true, "Student photo saved locally. Sign in with Firebase to sync to the cloud.")
            }
        }
    }

    fun syncMonthlyReportToSupabase(onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        if (_currentRole.value != UserRole.ADMIN) {
            onComplete(false, "Only a school administrator can upload transit reports.")
            return
        }
        viewModelScope.launch {
            val monthTag = SimpleDateFormat("yyyy-MM", Locale.US).format(Date())
            val csvContent = buildMonthlyTransitReportCsv()

            if (isSupabaseStorageConfigured) {
                supabaseStorageRepository.uploadCsvReport(
                    fileName = "safiri-transit-report-$monthTag.csv",
                    csvContent = csvContent
                ).fold(
                    onSuccess = {
                        onComplete(true, "Monthly transit report backed up to Supabase Storage.")
                    },
                    onFailure = { error ->
                        onComplete(false, error.localizedMessage ?: "Could not sync report to Supabase Storage.")
                    }
                )
                return@launch
            }

            val repo = firestoreRepository
            val uid = firebaseAuth?.currentUser?.uid
            if (repo == null || uid.isNullOrBlank()) {
                onComplete(false, "Sign in with a verified Firebase Admin account to back up reports to Firebase Cloud.")
                return@launch
            }

            val paidCount = _students.value.count { it.transportFeeStatus == TransportFeeStatus.PAID }.toLong()
            val boundedCsv = if (csvContent.length > 390_000) csvContent.take(390_000) else csvContent
            val reportId = "report_${monthTag.replace('-', '_')}"
            val report = FirestoreTransitReport(
                id = reportId,
                monthTag = monthTag,
                schoolName = _schoolProfile.value.schoolName.ifBlank { "Safiri School Fleet" },
                studentCount = _students.value.size.toLong(),
                paidCount = paidCount,
                driverCount = _driversList.value.size.toLong(),
                csvContent = boundedCsv,
                createdByUid = uid
            )
            repo.saveTransitReportBackup(reportId, report).fold(
                onSuccess = {
                    onComplete(true, "Monthly transit report ($monthTag) backed up to Firebase Cloud.")
                },
                onFailure = { err ->
                    onComplete(false, err.localizedMessage ?: "Could not back up report to Firebase Cloud.")
                }
            )
        }
    }

    private fun addDemoRegistrationEvent(student: Student) {
        val welcomeEvent = JourneyEvent(
            studentId = student.id,
            eventType = JourneyEventType.IN_TRANSIT,
            stopName = student.pickupStop,
            busPlate = student.assignedBusPlate,
            timestamp = "07:00 AM",
            notes = "Registration active for ${student.name} (${student.classGrade}) at ${student.schoolName}"
        )
        _journeyEvents.value = listOf(welcomeEvent) + _journeyEvents.value
    }

    fun boardStudent(studentId: String) {
        updateStudentStatus(studentId, StudentStatus.BOARDED)
    }

    fun unboardStudent(studentId: String) {
        updateStudentStatus(studentId, StudentStatus.DROPPED_OFF)
    }

    fun setStudentAbsentByParent(studentId: String, reason: String) {
        updateStudentStatus(studentId, StudentStatus.ABSENT, reason)
    }

    fun addParentNoteForDriver(studentId: String, note: String) {
        val trimmedNote = note.trim()
        var targetStudent: Student? = null
        _students.value = _students.value.map { st ->
            if (st.id == studentId) {
                val updated = st.copy(parentNote = trimmedNote)
                targetStudent = updated
                updated
            } else st
        }
        val st = targetStudent ?: return
        val fbUid = firebaseAuth?.currentUser?.uid
        val repo = firestoreRepository
        if (fbUid != null && repo != null && st.status in listOf(StudentStatus.NOT_BOARDED, StudentStatus.ABSENT)) {
            viewModelScope.launch {
                repo.updateStudentByParent(
                    studentId = studentId,
                    status = st.status.name,
                    parentNote = trimmedNote
                )
            }
        }
        if (trimmedNote.isNotBlank() && st.assignedBusPlate.isNotBlank()) {
            sendInterportalMessage(
                senderName = _currentUserName.value,
                senderRole = "PARENT",
                recipientRole = "DRIVER",
                targetBusPlate = st.assignedBusPlate,
                studentName = st.name,
                content = "Parent Note for ${st.name}: $trimmedNote",
                studentId = st.id
            )
        }
    }

    fun sendInterportalMessage(
        senderName: String,
        senderRole: String,
        recipientRole: String,
        targetBusPlate: String,
        studentName: String? = null,
        content: String,
        studentId: String? = null
    ) {
        if (content.isBlank()) return
        if (senderRole != "SYSTEM") {
            val userKey = _currentUser.value ?: senderName
            val decision = rateLimiter.tryConsumeMessage(userKey, content)
            if (!decision.allowed) {
                _rateLimitNotice.value = decision.message
                return
            }
        }
        addInterportalMessageInternal(
            senderName,
            senderRole,
            recipientRole,
            targetBusPlate,
            studentName,
            content,
            studentId
        )
    }

    private fun addInterportalMessageInternal(
        senderName: String,
        senderRole: String,
        recipientRole: String,
        targetBusPlate: String,
        studentName: String? = null,
        content: String,
        studentId: String? = null
    ) {
        val messageId = "msg_${System.currentTimeMillis()}"
        val newMsg = InterportalMessage(
            id = messageId,
            senderName = senderName,
            senderRole = senderRole,
            recipientRole = recipientRole,
            targetBusPlate = targetBusPlate,
            studentName = studentName,
            content = content.trim(),
            timestamp = "Just Now",
            studentId = studentId
        )
        _interportalMessages.value = listOf(newMsg) + _interportalMessages.value
        persistMessageToFirestore(newMsg)
    }

    fun triggerSOS(driverName: String? = null, busPlate: String? = null) {
        val resolvedDriverName = driverName?.takeIf { it.isNotBlank() }
            ?: if (BuildConfig.DEBUG) "Erick Mwangi" else _currentUserName.value.takeIf { it != "User" }
        val resolvedBusPlate = busPlate?.takeIf { it.isNotBlank() }
            ?: _driverAssignedBusPlate.value.takeIf { it.isNotBlank() }
            ?: if (BuildConfig.DEBUG) "KDE 732X" else null
        if (resolvedDriverName.isNullOrBlank() || resolvedBusPlate.isNullOrBlank()) {
            _sosNotice.value = "No verified bus assignment. Call dispatch now."
            return
        }

        val decision = rateLimiter.tryConsumeSos(resolvedBusPlate)
        if (!decision.allowed) {
            _rateLimitNotice.value = decision.message
            return
        }
        _rateLimitNotice.value = null
        val repo = firestoreRepository
        val uid = firebaseAuth?.currentUser?.uid
        if (uid == null || repo == null) {
            if (BuildConfig.DEBUG) {
                _sosActive.value = true
                _sosNotice.value = "Practice SOS only. No message was sent."
            } else _sosNotice.value = "SOS unavailable. Call dispatch now."
            return
        }
        if (_currentRole.value != UserRole.DRIVER || resolvedBusPlate != _driverAssignedBusPlate.value) {
            _sosNotice.value = "Cannot verify this route. Call dispatch now."
            return
        }
        if (sosWrite?.isActive == true || _activeAlerts.value.any { it.isSos && it.busPlate == resolvedBusPlate }) return
        _sosNotice.value = "Sending SOS. Delivery unconfirmed. Call dispatch now."
        val id = "sos_" + java.util.UUID.randomUUID()
        sosWrite = viewModelScope.launch {
            val result = repo.createAlert(id, FirestoreBusAlert(
                id = id, authorUid = uid, title = "EMERGENCY SOS TRIGGERED",
                detail = "Driver $resolvedDriverName requests urgent assistance on bus $resolvedBusPlate.",
                severity = "DANGER", status = "Ongoing", busPlate = resolvedBusPlate
            ))
            if (firebaseAuth?.currentUser?.uid != uid) return@launch
            _sosNotice.value = when {
                result.isFailure -> "SOS failed. Call dispatch now."
                _activeAlerts.value.any { it.id == id } -> null
                else -> "SOS saved. Waiting for school acknowledgement."
            }
        }
    }

    fun acknowledgeSos(id: String) {
        if (_currentRole.value != UserRole.ADMIN) return
        val uid = firebaseAuth?.currentUser?.uid ?: return
        val repo = firestoreRepository ?: return
        viewModelScope.launch {
            if (repo.acknowledgeSos(id, uid).isFailure) {
                _rateLimitNotice.value = "Acknowledgement failed. Contact the driver directly."
            }
        }
    }

    fun resolveSos(id: String) {
        if (_currentRole.value != UserRole.ADMIN || _activeAlerts.value.none { it.id == id && it.isSos }) return
        val repo = firestoreRepository ?: return
        viewModelScope.launch {
            if (repo.resolveAlert(id).isFailure) _rateLimitNotice.value = "Could not resolve this SOS. Retry."
        }
    }

    fun dismissSOS() {
        if (BuildConfig.DEBUG && firebaseAuth?.currentUser == null) {
            _sosActive.value = false
            _sosNotice.value = null
            _activeAlerts.value = _activeAlerts.value.filterNot { it.isSos }
        }
    }

    fun addOrUpdateStudent(
        id: String?,
        name: String,
        parentName: String,
        parentPhone: String,
        busPlate: String,
        driverName: String,
        pickupStop: String,
        parentEmail: String = "",
        dropoffStop: String = _schoolProfile.value.schoolName.ifBlank { "St. Mary's Academy" }
    ) {
        val trimmedName = name.trim()
        val trimmedParentName = parentName.trim()
        if (trimmedName.isBlank() || trimmedParentName.isBlank()) return

        val initials = trimmedName.split(" ").mapNotNull { it.firstOrNull()?.toString() }.joinToString("").take(2).uppercase().ifEmpty { "ST" }
        val newId = id ?: "st_${System.currentTimeMillis()}"
        val existing = _students.value.find { it.id == newId }
        val resolvedEmail = parentEmail.trim().lowercase().takeIf { it.length >= 3 }
            ?: existing?.parentEmail?.takeIf { it.length >= 3 }
            ?: "parent_${trimmedName.lowercase().replace(Regex("[^a-z0-9]"), "")}@safiri.co.ke"
        val resolvedPhone = parentPhone.trim().takeIf { it.length >= 3 }
            ?: existing?.parentPhone?.takeIf { it.length >= 3 }
            ?: "+254700000000"
        val resolvedPickup = pickupStop.trim().ifBlank { existing?.pickupStop?.ifBlank { "Assigned Stop" } ?: "Assigned Stop" }
        val resolvedDropoff = dropoffStop.trim().ifBlank { existing?.dropoffStop?.ifBlank { "School Campus" } ?: "School Campus" }

        val updatedStudent = Student(
            id = newId,
            name = trimmedName,
            initials = initials,
            avatarColor = existing?.avatarColor ?: DefaultAccentBlue,
            parentName = trimmedParentName,
            parentEmail = resolvedEmail,
            parentPhone = resolvedPhone,
            assignedBusPlate = busPlate.trim(),
            assignedDriverName = driverName.trim(),
            pickupStop = resolvedPickup,
            dropoffStop = resolvedDropoff,
            schoolName = resolvedDropoff,
            status = existing?.status ?: StudentStatus.NOT_BOARDED,
            boardedTime = existing?.boardedTime,
            absentReason = existing?.absentReason,
            parentNote = existing?.parentNote,
            transportFeeStatus = existing?.transportFeeStatus ?: TransportFeeStatus.PENDING
        )

        _students.value = if (existing != null) {
            _students.value.map { if (it.id == newId) updatedStudent else it }
        } else {
            _students.value + updatedStudent
        }

        // Sync fleet bus counts locally
        _adminFleetBuses.value = _adminFleetBuses.value.map { bus ->
            if (bus.plate == updatedStudent.assignedBusPlate && bus.plate.isNotBlank()) {
                val count = _students.value.count { it.assignedBusPlate == bus.plate }
                bus.copy(studentCount = count)
            } else bus
        }

        val fbUid = firebaseAuth?.currentUser?.uid
        val repo = firestoreRepository
        if (fbUid != null && repo != null && _currentRole.value == UserRole.ADMIN) {
            viewModelScope.launch {
                if (existing == null) {
                    // School-created records stay unlinked until a verified parent is selected.
                    repo.createStudent(newId, updatedStudent.toFirestoreStudent(parentUid = fbUid))
                        .onSuccess { _rateLimitNotice.value = "Student added. Use Link Parent to grant access." }
                        .onFailure { _rateLimitNotice.value = "Student could not be added. Refresh and try again." }
                } else {
                    if (updatedStudent.assignedBusPlate.isNotBlank() && updatedStudent.assignedDriverName.isNotBlank()) {
                        repo.updateStudentBusAssignmentByAdmin(
                            studentId = newId,
                            busPlate = updatedStudent.assignedBusPlate,
                            driverName = updatedStudent.assignedDriverName,
                            pickupStop = updatedStudent.pickupStop,
                            dropoffStop = updatedStudent.dropoffStop
                        )
                    }
                    if (existing.parentEmail != updatedStudent.parentEmail ||
                        existing.parentName != updatedStudent.parentName ||
                        existing.parentPhone != updatedStudent.parentPhone) {
                        _students.value = _students.value.map {
                            if (it.id == newId) it.copy(parentEmail = existing.parentEmail,
                                parentName = existing.parentName, parentPhone = existing.parentPhone) else it
                        }
                        linkStudentToParent(newId, updatedStudent.parentName, updatedStudent.parentEmail, updatedStudent.parentPhone)
                    }
                }
            }
        }
    }

    fun approveStudentBusAssignment(
        studentId: String,
        busPlate: String,
        driverName: String,
        pickupStop: String,
        dropoffStop: String,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        if (_currentRole.value != UserRole.ADMIN) {
            onComplete(false, "Only a school administrator can approve bus assignments.")
            return
        }

        val normalizedBusPlate = busPlate.trim()
        val normalizedDriverName = driverName.trim()
        val normalizedPickupStop = pickupStop.trim()
        val normalizedDropoffStop = dropoffStop.trim()
        if (normalizedBusPlate.length !in 2..24 ||
            normalizedDriverName.length !in 1..100 ||
            normalizedPickupStop.length !in 1..120 ||
            normalizedDropoffStop.length !in 1..120
        ) {
            onComplete(false, "Enter a valid bus, driver, pickup stop, and destination.")
            return
        }

        val student = _students.value.find { it.id == studentId }
        if (student == null) {
            onComplete(false, "Student record could not be found.")
            return
        }

        val repo = firestoreRepository
        if (repo == null) {
            if (BuildConfig.DEBUG) {
                _students.value = _students.value.map {
                    if (it.id == studentId) {
                        it.copy(
                            assignedBusPlate = normalizedBusPlate,
                            assignedDriverName = normalizedDriverName,
                            pickupStop = normalizedPickupStop,
                            dropoffStop = normalizedDropoffStop,
                            schoolName = normalizedDropoffStop
                        )
                    } else {
                        it
                    }
                }
                onComplete(true, "Demo bus assignment approved locally.")
            } else {
                onComplete(false, "Assignment service is unavailable. Please try again later.")
            }
            return
        }

        if (firebaseAuth?.currentUser == null) {
            onComplete(false, "Sign in again before approving this assignment.")
            return
        }

        viewModelScope.launch {
            val result = repo.updateStudentBusAssignmentByAdmin(
                studentId = studentId,
                busPlate = normalizedBusPlate,
                driverName = normalizedDriverName,
                pickupStop = normalizedPickupStop,
                dropoffStop = normalizedDropoffStop
            )
            result.fold(
                onSuccess = {
                    _students.value = _students.value.map {
                        if (it.id == studentId) {
                            it.copy(
                                assignedBusPlate = normalizedBusPlate,
                                assignedDriverName = normalizedDriverName,
                                pickupStop = normalizedPickupStop,
                                dropoffStop = normalizedDropoffStop,
                                schoolName = normalizedDropoffStop
                            )
                        } else {
                            it
                        }
                    }
                    onComplete(true, "Bus assignment approved.")
                },
                onFailure = { error ->
                    onComplete(
                        false,
                        "Could not approve bus assignment: ${error.localizedMessage ?: "Please try again."}"
                    )
                }
            )
        }
    }

    fun updateStudentTransportFee(
        studentId: String,
        feeStatus: TransportFeeStatus,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        if (_currentRole.value != UserRole.ADMIN) {
            onComplete(false, "Only a school administrator can update transport fee eligibility.")
            return
        }

        val repo = firestoreRepository
        if (repo == null) {
            if (BuildConfig.DEBUG) {
                _students.value = _students.value.map { st ->
                    if (st.id == studentId) st.copy(transportFeeStatus = feeStatus) else st
                }
                onComplete(true, "Transport fee eligibility updated to ${feeStatus.label}.")
            } else {
                onComplete(false, "Fee status service unavailable. Please try again later.")
            }
            return
        }

        if (firebaseAuth?.currentUser == null) {
            onComplete(false, "Sign in again before updating transport fee eligibility.")
            return
        }

        viewModelScope.launch {
            repo.updateStudentTransportFeeByAdmin(studentId, feeStatus.name).fold(
                onSuccess = {
                    _students.value = _students.value.map { st ->
                        if (st.id == studentId) st.copy(transportFeeStatus = feeStatus) else st
                    }
                    onComplete(true, "Transport fee eligibility updated to ${feeStatus.label}.")
                },
                onFailure = { error ->
                    onComplete(
                        false,
                        "Could not update fee eligibility: ${error.localizedMessage ?: "Please try again."}"
                    )
                }
            )
        }
    }

    fun buildMonthlyTransitReportCsv(): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val generatedAt = formatter.format(Date())
        return AdminReportingAndReach.generateAdminTransitCsvReport(
            schoolName = _schoolProfile.value.schoolName,
            students = _students.value,
            drivers = _driversList.value,
            fleetBuses = _adminFleetBuses.value,
            alerts = _activeAlerts.value,
            generatedAtLabel = generatedAt
        )
    }

    fun linkStudentToParent(
        studentId: String,
        parentName: String,
        parentEmail: String,
        parentPhone: String
    ) {
        val student = _students.value.find { it.id == studentId } ?: return
        if (BuildConfig.DEBUG && firebaseAuth?.currentUser == null) {
            _students.value = _students.value.map { st ->
                if (st.id == studentId) st.copy(parentName = parentName.trim(),
                    parentEmail = parentEmail.trim().lowercase(), parentPhone = parentPhone.trim()) else st
            }
            return
        }
        if (_currentRole.value != UserRole.ADMIN) return
        viewModelScope.launch {
            try {
                FirebaseFunctions.getInstance("us-central1").getHttpsCallable("staffAccess")
                    .call(mapOf("action" to "linkParent", "studentId" to studentId,
                        "name" to parentName.trim(), "email" to parentEmail.trim().lowercase(),
                        "previousEmail" to student.parentEmail, "phone" to parentPhone.trim()))
                    .await()
                _rateLimitNotice.value = "Verified parent linked."
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _rateLimitNotice.value = "Parent link unconfirmed. Refresh and check the verified email and phone."
            }
        }
    }

    fun linkChildToCurrentParent(studentId: String) {
        val parentName = _currentUserName.value.takeIf { it.isNotBlank() && it != "User" }
            ?: if (BuildConfig.DEBUG) "Sarah Ochieng" else "Parent"
        val parentEmail = _currentUser.value ?: if (BuildConfig.DEBUG) "parent@safiri.co.ke" else ""
        val parentPhone = _currentUserPhone.value.ifBlank { if (BuildConfig.DEBUG) "0712345678" else "" }
        if (!BuildConfig.DEBUG && firebaseAuth?.currentUser != null && _currentRole.value == UserRole.PARENT) {
            _rateLimitNotice.value = "Ask your school administrator to link an existing student record to your account."
            return
        }
        linkStudentToParent(studentId, parentName, parentEmail, parentPhone)
    }

    fun addDriverToRoster(
        name: String,
        busPlate: String,
        yearsExp: Int,
        driverUid: String = "",
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val trimmedName = name.trim()
        val trimmedPlate = busPlate.trim()
        if (trimmedName.length < 2 || trimmedPlate.length !in 2..24) {
            onComplete(false, "Enter a valid driver name and bus plate.")
            return
        }
        val normalizedUid = driverUid.trim().ifBlank { "dr_${System.currentTimeMillis()}" }
        val initials = trimmedName.split(" ").mapNotNull { it.firstOrNull()?.toString() }.joinToString("").take(2).uppercase().ifEmpty { "DR" }
        val newDriver = DriverRosterItem(
            id = normalizedUid,
            name = trimmedName,
            initials = initials,
            avatarColor = DefaultAccentBlue,
            busPlate = trimmedPlate,
            yearsExperience = yearsExp.coerceIn(0, 70),
            performanceProgress = if (BuildConfig.DEBUG) 0.90f else 0.95f,
            onTimePct = if (BuildConfig.DEBUG) 94 else 95
        )
        _driversList.value = _driversList.value.filterNot { it.id == normalizedUid } + newDriver

        val matchingBus = _adminFleetBuses.value.find { it.plate == trimmedPlate }
        val resolvedBusId = matchingBus?.id ?: "bus_${trimmedPlate.lowercase().replace(Regex("[^a-z0-9]"), "_")}"
        val updatedBus = matchingBus?.copy(driverName = trimmedName, status = "Active", statusColor = DefaultGreenAccent)
            ?: FleetBusItem(
                id = resolvedBusId,
                plate = trimmedPlate,
                driverName = trimmedName,
                studentCount = 0,
                occupancyCount = 0,
                capacity = 22,
                status = "Active",
                statusColor = DefaultGreenAccent
            )
        _adminFleetBuses.value = _adminFleetBuses.value.filterNot { it.id == resolvedBusId } + updatedBus

        val fbUid = firebaseAuth?.currentUser?.uid
        val repo = firestoreRepository
        if (fbUid != null && repo != null && _currentRole.value == UserRole.ADMIN) {
            viewModelScope.launch {
                val driverResult = repo.upsertDriverRecord(
                    FirestoreDriverRecord(
                        id = normalizedUid,
                        uid = normalizedUid,
                        name = trimmedName,
                        busPlate = trimmedPlate,
                        yearsExperience = yearsExp.coerceIn(0, 70).toLong(),
                        onTimePct = 95L,
                        active = true
                    )
                )
                val busResult = repo.upsertFleetBus(
                    busId = resolvedBusId,
                    bus = FirestoreFleetBus(
                        id = resolvedBusId,
                        plate = trimmedPlate,
                        driverUid = normalizedUid,
                        driverName = trimmedName,
                        studentCount = updatedBus.studentCount.toLong(),
                        occupancyCount = updatedBus.occupancyCount.toLong(),
                        capacity = updatedBus.capacity.toLong(),
                        status = updatedBus.status,
                        speed = updatedBus.speed.toLong()
                    )
                )
                if (driverResult.isSuccess && busResult.isSuccess) {
                    onComplete(true, "Driver and bus saved to cloud roster.")
                } else {
                    val err = driverResult.exceptionOrNull() ?: busResult.exceptionOrNull()
                    onComplete(false, err?.localizedMessage ?: "Failed saving driver roster.")
                }
            }
        } else {
            onComplete(true, "Driver added to roster.")
        }
    }

    fun upsertFleetBus(
        busId: String? = null,
        plate: String,
        driverName: String,
        driverUid: String = "",
        capacity: Int = 22,
        status: String = "Active",
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val trimmedPlate = plate.trim()
        val trimmedDriver = driverName.trim().ifBlank { "Unassigned" }
        val resolvedStatus = if (status in listOf("On Time", "Delayed", "Active", "No Driver")) status else "Active"
        val resolvedCapacity = capacity.coerceIn(1, 120)
        if (trimmedPlate.length !in 2..24) {
            onComplete(false, "Enter a valid bus plate (2-24 chars).")
            return
        }
        val resolvedId = busId?.takeIf { it.isNotBlank() }
            ?: "bus_${trimmedPlate.lowercase().replace(Regex("[^a-z0-9]"), "_")}"
        val resolvedDriverUid = driverUid.trim().ifBlank {
            _driversList.value.find { it.busPlate.equals(trimmedPlate, ignoreCase = true) }?.id
                ?: firebaseAuth?.currentUser?.uid
                ?: "unassigned"
        }
        val statusColor = when (resolvedStatus) {
            "Delayed" -> DefaultAmberAccent
            "No Driver" -> DefaultTextTertiaryColor
            else -> DefaultGreenAccent
        }
        val existing = _adminFleetBuses.value.find { it.id == resolvedId }
        val item = FleetBusItem(
            id = resolvedId,
            plate = trimmedPlate,
            driverName = trimmedDriver,
            studentCount = existing?.studentCount ?: 0,
            occupancyCount = existing?.occupancyCount ?: 0,
            capacity = resolvedCapacity,
            status = resolvedStatus,
            statusColor = statusColor,
            speed = existing?.speed ?: 0
        )
        _adminFleetBuses.value = _adminFleetBuses.value.filterNot { it.id == resolvedId } + item

        val fbUid = firebaseAuth?.currentUser?.uid
        val repo = firestoreRepository
        if (fbUid != null && repo != null && _currentRole.value == UserRole.ADMIN) {
            viewModelScope.launch {
                repo.upsertFleetBus(
                    busId = resolvedId,
                    bus = FirestoreFleetBus(
                        id = resolvedId,
                        plate = trimmedPlate,
                        driverUid = resolvedDriverUid,
                        driverName = trimmedDriver,
                        studentCount = item.studentCount.toLong(),
                        occupancyCount = item.occupancyCount.toLong(),
                        capacity = resolvedCapacity.toLong(),
                        status = resolvedStatus,
                        speed = item.speed.toLong()
                    )
                ).fold(
                    onSuccess = { onComplete(true, "Bus $trimmedPlate saved.") },
                    onFailure = { err -> onComplete(false, err.localizedMessage ?: "Could not save bus.") }
                )
            }
        } else {
            onComplete(true, "Bus $trimmedPlate updated locally.")
        }
    }

    fun setKilimaniComplete() {
        _kilimaniComplete.value = true
        _driverNextStopName.value = "Upper Hill Stop"
        val currentStops = _routeStops.value
        val activeIdx = currentStops.indexOfFirst { it.isCurrent }.takeIf { it >= 0 } ?: 0
        if (currentStops.isNotEmpty()) {
            _routeStops.value = currentStops.mapIndexed { idx, stop ->
                when {
                    idx <= activeIdx -> stop.copy(isCompleted = true, isCurrent = false, isPending = false)
                    idx == activeIdx + 1 -> {
                        _driverNextStopName.value = stop.name
                        stop.copy(isCompleted = false, isCurrent = true, isPending = false)
                    }
                    else -> stop
                }
            }
        }
    }

    // --- ADMIN ALERTS ---
    fun postAlert(title: String, detail: String, severity: AlertSeverity) {
        if (title.isBlank() || detail.isBlank()) return
        val userKey = _currentUser.value ?: "admin"
        val decision = rateLimiter.tryConsumeAlert(userKey)
        if (!decision.allowed) {
            _rateLimitNotice.value = decision.message
            return
        }
        addAlertInternal(title, detail, severity)
        if (severity == AlertSeverity.DANGER) {
            SafiriNotificationManager.sendNotification(
                context = getApplication(),
                channelId = SafiriNotificationManager.CHANNEL_EMERGENCY,
                notificationId = 1003,
                title = title.trim(),
                body = detail.trim()
            )
        }
    }

    private fun addAlertInternal(title: String, detail: String, severity: AlertSeverity) {
        val alertId = "alert_${System.currentTimeMillis()}"
        val newAlert = BusAlert(
            id = alertId,
            title = title.trim(),
            detail = detail.trim(),
            timestamp = "Just Now • Active",
            severity = severity,
            status = "Ongoing"
        )
        _activeAlerts.value = listOf(newAlert) + _activeAlerts.value

        val fbUid = firebaseAuth?.currentUser?.uid
        val repo = firestoreRepository
        if (fbUid != null && repo != null && (_currentRole.value == UserRole.DRIVER || _currentRole.value == UserRole.ADMIN)) {
            viewModelScope.launch {
                val plates = if (_currentRole.value == UserRole.ADMIN) {
                    _adminFleetBuses.value.map { it.plate }.filter { it.isNotBlank() }.distinct()
                } else listOf(_driverAssignedBusPlate.value).filter { it.isNotBlank() }
                if (plates.isEmpty()) _rateLimitNotice.value = "No assigned buses. Alert was not sent."
                plates.forEachIndexed { index, plate ->
                    val routeId = "${alertId}_$index"
                    repo.createAlert(
                    alertId = routeId,
                    alert = FirestoreBusAlert(
                        id = routeId,
                        busPlate = plate,
                        authorUid = fbUid,
                        title = newAlert.title,
                        detail = newAlert.detail,
                        severity = newAlert.severity.name,
                        status = "Ongoing"
                    )
                    ).onFailure { _rateLimitNotice.value = "Could not send alert to $plate." }
                }
            }
        }
    }

    fun dismissAlert(alertId: String) {
        if (_activeAlerts.value.any { it.id == alertId && it.isSos }) return
        _activeAlerts.value = _activeAlerts.value.filter { it.id != alertId }
        val fbUid = firebaseAuth?.currentUser?.uid
        val repo = firestoreRepository
        if (fbUid != null && repo != null && _currentRole.value == UserRole.ADMIN) {
            viewModelScope.launch {
                repo.resolveAlert(alertId)
            }
        }
    }

    // --- GLOBAL TRANSIT APPS INTEGRATION CONTROLLERS ---
    fun updateCrowdedness(level: String) {
        _crowdednessLevel.value = level
    }

    fun toggleGetOffAlert() {
        _getOffAlertActive.value = !_getOffAlertActive.value
    }

    fun upvoteIncident(id: String) {
        var delta = 1L
        _communityIncidents.value = _communityIncidents.value.map {
            if (it.id == id) {
                delta = if (it.isUpvoted) -1L else 1L
                val nextVotes = (it.votes + delta.toInt()).coerceAtLeast(0)
                it.copy(votes = nextVotes, isUpvoted = !it.isUpvoted)
            } else it
        }
        val fbUid = firebaseAuth?.currentUser?.uid
        val repo = firestoreRepository
        if (fbUid != null && repo != null) {
            viewModelScope.launch {
                repo.incrementIncidentVotes(id, delta)
            }
        }
    }

    fun postCommunityIncident(title: String, location: String, category: String) {
        if (title.isBlank()) return
        val userKey = _currentUser.value ?: "user"
        val decision = rateLimiter.tryConsumeIncident(userKey, title)
        if (!decision.allowed) {
            _rateLimitNotice.value = decision.message
            return
        }
        val incId = "inc_${System.currentTimeMillis()}"
        val resolvedLocation = location.ifBlank { "Nairobi Metro" }
        val resolvedCategory = if (category in listOf("Traffic", "Weather", "Roadwork", "Other")) category else "Other"
        val newInc = IncidentReport(
            id = incId,
            title = title.trim(),
            location = resolvedLocation,
            reportedTime = "Just now",
            votes = 1,
            category = resolvedCategory,
            isUpvoted = true
        )
        _communityIncidents.value = listOf(newInc) + _communityIncidents.value

        val fbUid = firebaseAuth?.currentUser?.uid
        val repo = firestoreRepository
        if (fbUid != null && repo != null) {
            viewModelScope.launch {
                repo.createIncident(
                    incidentId = incId,
                    incident = FirestoreCommunityIncident(
                        id = incId,
                        reporterUid = fbUid,
                        title = newInc.title,
                        location = resolvedLocation,
                        category = resolvedCategory,
                        votes = 1L,
                        isActive = true
                    )
                )
            }
        }
    }

    fun shareLiveTripPayload(): String {
        val child = currentChild.value
        val plate = child?.assignedBusPlate?.takeIf { it.isNotBlank() }
            ?: _driverAssignedBusPlate.value.takeIf { it.isNotBlank() }
        if (plate == null) {
            return "Safiri Transit update: awaiting bus assignment."
        }
        val childPart = child?.let { "${it.name} (${it.pickupStop} -> ${it.dropoffStop})" } ?: "Active school route"
        val etaPart = if (_etaMinutes.value > 0) "ETA ${_etaMinutes.value} min" else "Live GPS synced"
        return "Safiri Live Trip • Bus $plate • $childPart • $etaPart"
    }

    fun shareLiveTripLink() {
        val child = currentChild.value
        val plate = child?.assignedBusPlate?.takeIf { it.isNotBlank() }
            ?: _driverAssignedBusPlate.value.takeIf { it.isNotBlank() }
        _shareToastMessage.value = if (plate != null) {
            "Live trip summary ready for Bus $plate (ETA ${_etaMinutes.value.coerceAtLeast(1)}m)."
        } else {
            "Live trip details will be shareable once a bus is assigned."
        }
    }

    fun clearShareToast() {
        _shareToastMessage.value = null
    }

    fun selectTransitAppFilter(filter: String) {
        _selectedTransitAppFilter.value = filter
    }

    private fun updateSubscriptionState(subscription: FirestoreSubscription?) {
        if (subscription == null) {
            if (!BuildConfig.DEBUG) {
                _subscriptionStatus.value = SubscriptionStatus.INACTIVE
                _invoiceHistory.value = emptyList()
                _nextDueDate.value = "Not activated"
            }
            return
        }

        val storedStatus = runCatching {
            SubscriptionStatus.valueOf(subscription.status)
        }.getOrDefault(SubscriptionStatus.INACTIVE)
        val periodEnd = subscription.currentPeriodEnd?.toDate()
        _subscriptionStatus.value = when {
            periodEnd == null || periodEnd <= Date() -> SubscriptionStatus.INACTIVE
            periodEnd != null &&
                periodEnd.time - System.currentTimeMillis() <= 7 * 24 * 60 * 60 * 1000L &&
                storedStatus == SubscriptionStatus.ACTIVE -> SubscriptionStatus.PAYMENT_DUE
            else -> storedStatus
        }
        _subscriptionPlanName.value = subscription.planName
        _agreedMonthlyAmount.value =
            "KES ${NumberFormat.getIntegerInstance(Locale.US).format(subscription.monthlyAmountKsh)}"
        _paybillAccount.value = "M-Pesa STK Push"
        _nextDueDate.value = periodEnd?.let {
            SimpleDateFormat("MMMM d, yyyy", Locale.getDefault()).format(it)
        } ?: "Payment required"
    }

    private fun mapSubscriptionInvoices(
        invoices: List<FirestoreSubscriptionInvoice>
    ): List<InvoiceItem> {
        val dateFormatter = SimpleDateFormat("dd MMM yyyy", Locale.getDefault())
        return invoices.map { invoice ->
            InvoiceItem(
                id = invoice.id,
                date = invoice.createdAt?.toDate()?.let { dateFormatter.format(it) } ?: "Processing",
                amount = "KES ${NumberFormat.getIntegerInstance(Locale.US).format(invoice.amountKsh)}",
                status = invoice.status,
                paymentMethod = invoice.paymentMethod,
                receiptNumber = invoice.receiptNumber
                    ?: if (invoice.status == "PAID") "Verified by Safaricom" else "Awaiting confirmation"
            )
        }
    }

    private fun startFirestoreRealtimeSync(uid: String, role: UserRole) {
        val syncKey = "$uid:${role.name}"
        if (activeFirestoreSyncKey == syncKey && firestoreSyncJobs.isNotEmpty()) return
        stopFirestoreRealtimeSync()

        val repo = firestoreRepository ?: return
        if (firebaseAuth?.currentUser?.uid != uid) return
        activeFirestoreSyncKey = syncKey
        if (role == UserRole.ADMIN || role == UserRole.DRIVER) {
            val profile = repo.observeStaffRole(uid).map { it == role.name }
            val access = when {
                role == UserRole.DRIVER -> merge(profile, repo.observeDriverApproval(uid))
                isPlatformOwner -> profile
                else -> merge(profile, repo.observeAdminApproval(uid))
            }
            firestoreSyncJobs += access
                .catch { error ->
                    if (error is CancellationException) throw error
                    if (error.unwrapFirestoreException()?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                        emit(false)
                    } else {
                        handleFirestoreError(error, OperationType.GET, "users/$uid")
                    }
                }
                .onEach { approved ->
                    if (!approved && activeFirestoreSyncKey == syncKey && firebaseAuth?.currentUser?.uid == uid) {
                        clearDemoData()
                        _signInMessage.value = "School access changed. Ask your administrator to check your account."
                        signOut()
                    }
                }
                .launchIn(viewModelScope)
        }
        if (supportsCloudPush) {
            firestoreSyncJobs += viewModelScope.launch {
                try {
                    val messaging = FirebaseMessaging.getInstance()
                    messaging.isAutoInitEnabled = true
                    val token = messaging.token.await()
                    if (firebaseAuth?.currentUser?.uid == uid) repo.saveDeviceMessagingToken(uid, token)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    Log.w("Safiri", "Push registration unavailable")
                }
            }
        }

        firestoreSyncJobs += repo.observeSubscription()
            .onEach(::updateSubscriptionState)
            .catch { error ->
                val fsEx = error.unwrapFirestoreException()
                if (fsEx == null && error is CancellationException) throw error
                handleFirestoreError(
                    fsEx ?: error,
                    OperationType.GET,
                    "subscriptions/main"
                )
            }
            .launchIn(viewModelScope)

        if (role == UserRole.ADMIN) {
            firestoreSyncJobs += repo.observeSubscriptionInvoices()
                .onEach { invoices -> _invoiceHistory.value = mapSubscriptionInvoices(invoices) }
                .catch { error ->
                    val fsEx = error.unwrapFirestoreException()
                    if (fsEx == null && error is CancellationException) throw error
                    handleFirestoreError(
                        fsEx ?: error,
                        OperationType.LIST,
                        "subscriptions/main/invoices"
                    )
                }
                .launchIn(viewModelScope)
        } else {
            _invoiceHistory.value = emptyList()
        }

        val studentsFlow = if (role == UserRole.PARENT) {
            repo.observeStudentsForParent(uid)
        } else if (role == UserRole.DRIVER) {
            repo.observeStudentsForDriver(uid)
        } else {
            repo.observeAllStudents()
        }

        val localAlerts = if (role == UserRole.PARENT && !supportsCloudPush) LocalAttendanceAlerts() else null
        firestoreSyncJobs += studentsFlow
            .onEach { remoteList ->
                val mappedRemote = remoteList.map { fs ->
                    Student(
                        id = fs.id,
                        name = fs.name,
                        initials = fs.initials.ifBlank { "ST" },
                        avatarColor = DefaultAccentBlue,
                        parentName = fs.parentName,
                        parentEmail = fs.parentEmail,
                        parentPhone = fs.parentPhone,
                        assignedBusPlate = fs.assignedBusPlate,
                        assignedDriverName = fs.assignedDriverName,
                        pickupStop = fs.pickupStop,
                        dropoffStop = fs.dropoffStop,
                        status = runCatching { StudentStatus.valueOf(fs.status) }.getOrDefault(StudentStatus.NOT_BOARDED),
                        boardedTime = fs.boardedTime,
                        absentReason = fs.absentReason,
                        parentNote = fs.parentNote,
                        classGrade = fs.classGrade.orEmpty(),
                        schoolName = fs.schoolName.orEmpty(),
                        photoUrl = fs.photoUrl,
                        transportFeeStatus = fs.transportFeeStatus?.let { raw ->
                            runCatching { TransportFeeStatus.valueOf(raw) }.getOrNull()
                        } ?: TransportFeeStatus.PENDING
                    )
                }
                if (localAlerts != null && firebaseAuth?.currentUser?.uid == uid &&
                    activeFirestoreSyncKey == syncKey) {
                    val changed = localAlerts.update(
                        mappedRemote.associate { it.id to it.status },
                        toggleChildBoarded.value, toggleTripCompleted.value
                    )
                    if (changed.isNotEmpty() && _notificationDeliveryChannel.value in
                        setOf(NotificationDeliveryChannel.PUSH, NotificationDeliveryChannel.ALL)) {
                        SafiriNotificationManager.sendNotification(
                            getApplication(), SafiriNotificationManager.CHANNEL_BOARDING,
                            "attendance:$uid".hashCode(), "Safiri trip update", "Open Safiri for details."
                        )
                    }
                }
                val remoteIds = mappedRemote.map { it.id }.toSet()
                if (!BuildConfig.DEBUG) {
                    _journeyEvents.value = _journeyEvents.value.filter { it.studentId in remoteIds }
                    if (mappedRemote.isEmpty()) {
                        _routeStops.value = emptyList()
                        _driverNextStopName.value = ""
                    }
                }
                _students.value = if (BuildConfig.DEBUG) {
                    if (mappedRemote.isEmpty()) _students.value
                    else mappedRemote + _students.value.filterNot { it.id in remoteIds }
                } else {
                    mappedRemote
                }
                _boardedCount.value = _students.value.count { it.status == StudentStatus.BOARDED }
                refreshDerivedRouteAndActivity(role)
            }
            .catch { error ->
                val fsEx = error.unwrapFirestoreException()
                if (fsEx == null && error is CancellationException) throw error
                if (!BuildConfig.DEBUG) {
                    _students.value = emptyList()
                    _journeyEvents.value = emptyList()
                    _routeStops.value = emptyList()
                    _boardedCount.value = 0
                }
                handleFirestoreError(fsEx ?: error, OperationType.LIST, SafiriFirestoreRepository.COLLECTION_STUDENTS)
            }
            .launchIn(viewModelScope)

        val messagesFlow = if (role == UserRole.PARENT) {
            repo.observeMessagesForSender(uid)
        } else if (role == UserRole.DRIVER) {
            repo.observeMessagesForDriver(uid)
        } else {
            repo.observeAllMessagesForStaff()
        }

        firestoreSyncJobs += messagesFlow
            .onEach { remoteMsgs ->
                val mapped = remoteMsgs.map { m ->
                    InterportalMessage(
                        id = m.id,
                        senderName = m.senderName,
                        senderRole = m.senderRole,
                        recipientRole = m.recipientRole,
                        targetBusPlate = m.targetBusPlate,
                        studentId = m.studentId,
                        studentName = m.studentName,
                        content = m.content,
                        timestamp = m.displayTime ?: "Just Now"
                    )
                }
                val remoteIds = mapped.map { it.id }.toSet()
                _interportalMessages.value = if (BuildConfig.DEBUG) {
                    if (mapped.isEmpty()) _interportalMessages.value
                    else mapped + _interportalMessages.value.filterNot { it.id in remoteIds }
                } else {
                    mapped
                }
            }
            .catch { error ->
                val fsEx = error.unwrapFirestoreException()
                if (fsEx == null && error is CancellationException) throw error
                if (!BuildConfig.DEBUG) _interportalMessages.value = emptyList()
                handleFirestoreError(fsEx ?: error, OperationType.LIST, SafiriFirestoreRepository.COLLECTION_MESSAGES)
            }
            .launchIn(viewModelScope)

        var seededInitialAlerts = false
        val notifiedAlertIds = mutableSetOf<String>()
        val routes = when (role) {
            UserRole.PARENT -> repo.observeParentRoutes(uid)
            UserRole.DRIVER -> repo.observeDriverRoutes(uid)
            else -> null
        }?.catch { error ->
            handleFirestoreError(error, OperationType.LIST, "routes")
            emit(emptyList())
        }?.shareIn(viewModelScope, SharingStarted.WhileSubscribed(), replay = 1)

        firestoreSyncJobs += repo.observeActiveAlerts(routes)
            .onEach { remoteAlerts ->
                val mapped = remoteAlerts.map { a ->
                    BusAlert(
                        id = a.id,
                        title = a.title,
                        detail = a.detail,
                        timestamp = "${a.status} • Live",
                        severity = runCatching { AlertSeverity.valueOf(a.severity) }.getOrDefault(AlertSeverity.INFO),
                        status = a.status,
                        busPlate = a.busPlate,
                        acknowledged = a.acknowledgedAt != null
                    )
                }
                if (!seededInitialAlerts) {
                    seededInitialAlerts = true
                    mapped.forEach { notifiedAlertIds.add(it.id) }
                } else {
                    mapped.filter { it.status == "Ongoing" && notifiedAlertIds.add(it.id) }
                        .forEach { alert ->
                            val channelId = if (alert.severity == AlertSeverity.DANGER) {
                                SafiriNotificationManager.CHANNEL_EMERGENCY
                            } else {
                                SafiriNotificationManager.CHANNEL_BOARDING
                            }
                            SafiriNotificationManager.sendNotification(
                                context = getApplication(),
                                channelId = channelId,
                                notificationId = alert.id.hashCode(),
                                title = if (alert.isSos) "Safiri emergency" else "Safiri bus update",
                                body = "Open Safiri to view the alert."
                            )
                        }
                }
                val hadSos = _sosActive.value
                _activeAlerts.value = mapped
                _sosActive.value = mapped.any { it.isSos }
                if (role == UserRole.DRIVER && (hadSos || _sosActive.value)) _sosNotice.value = null
            }
            .catch { error ->
                val fsEx = error.unwrapFirestoreException()
                if (fsEx == null && error is CancellationException) throw error
                handleFirestoreError(fsEx ?: error, OperationType.LIST, SafiriFirestoreRepository.COLLECTION_ALERTS)
            }
            .launchIn(viewModelScope)

        firestoreSyncJobs += repo.observeActiveIncidents()
            .onEach { remoteIncidents ->
                val mapped = remoteIncidents.map { inc ->
                    IncidentReport(
                        id = inc.id,
                        title = inc.title,
                        location = inc.location,
                        reportedTime = "Live",
                        votes = inc.votes.toInt(),
                        category = inc.category
                    )
                }
                val remoteIds = mapped.map { it.id }.toSet()
                _communityIncidents.value = if (BuildConfig.DEBUG) {
                    if (mapped.isEmpty()) _communityIncidents.value
                    else mapped + _communityIncidents.value.filterNot { it.id in remoteIds }
                } else {
                    mapped
                }
            }
            .catch { error ->
                val fsEx = error.unwrapFirestoreException()
                if (fsEx == null && error is CancellationException) throw error
                handleFirestoreError(fsEx ?: error, OperationType.LIST, SafiriFirestoreRepository.COLLECTION_INCIDENTS)
            }
            .launchIn(viewModelScope)

        if (role == UserRole.DRIVER) {
            firestoreSyncJobs += repo.observeDriverRecord(uid)
                .onEach { driverRecord ->
                    if (driverRecord != null && driverRecord.active) {
                        _driverAssignedBusPlate.value = driverRecord.busPlate
                        refreshDerivedRouteAndActivity(role)
                    } else if (!BuildConfig.DEBUG) {
                        _driverAssignedBusPlate.value = ""
                    }
                }
                .catch { error ->
                    val fsEx = error.unwrapFirestoreException()
                    if (fsEx == null && error is CancellationException) throw error
                    handleFirestoreError(fsEx ?: error, OperationType.GET, "${SafiriFirestoreRepository.COLLECTION_DRIVERS}/$uid")
                }
                .launchIn(viewModelScope)
        } else if (role == UserRole.ADMIN) {
            firestoreSyncJobs += repo.observeAllDrivers()
                .onEach { remoteDrivers ->
                    val mapped = remoteDrivers.map { dr ->
                        val initials = dr.name.split(" ").mapNotNull { it.firstOrNull()?.toString() }.joinToString("").take(2).uppercase().ifEmpty { "DR" }
                        DriverRosterItem(
                            id = dr.uid.ifBlank { dr.id },
                            name = dr.name,
                            initials = initials,
                            avatarColor = DefaultAccentBlue,
                            busPlate = dr.busPlate,
                            yearsExperience = dr.yearsExperience.toInt(),
                            performanceProgress = (dr.onTimePct.toFloat() / 100f).coerceIn(0f, 1f),
                            onTimePct = dr.onTimePct.toInt()
                        )
                    }
                    if (!BuildConfig.DEBUG || mapped.isNotEmpty()) {
                        val remoteIds = mapped.map { it.id }.toSet()
                        _driversList.value = if (BuildConfig.DEBUG) {
                            mapped + _driversList.value.filterNot { it.id in remoteIds }
                        } else {
                            mapped
                        }
                    }
                }
                .catch { error ->
                    val fsEx = error.unwrapFirestoreException()
                    if (fsEx == null && error is CancellationException) throw error
                    handleFirestoreError(fsEx ?: error, OperationType.LIST, SafiriFirestoreRepository.COLLECTION_DRIVERS)
                }
                .launchIn(viewModelScope)
        }

        val fleetFlow = if (routes == null) repo.observeAllFleetBuses()
            else repo.observeAssignedFleetBuses(routes, uid.takeIf { role == UserRole.DRIVER })

        val stopNotifier = if (role == UserRole.PARENT) com.example.models.StopArrivalNotifier() else null
        firestoreSyncJobs += fleetFlow
            .onEach { remoteBuses ->
                if (BuildConfig.DEBUG && remoteBuses.isNotEmpty()) {
                    val mappedByPlate = remoteBuses.associateBy { it.plate }
                    _adminFleetBuses.value = _adminFleetBuses.value.map { bus ->
                        val remote = mappedByPlate[bus.plate]
                        if (remote != null) {
                            bus.copy(
                                driverName = remote.driverName,
                                studentCount = remote.studentCount.toInt(),
                                occupancyCount = remote.occupancyCount.toInt(),
                                capacity = remote.capacity.toInt(),
                                status = remote.status,
                                speed = remote.speed.toInt()
                            )
                        } else bus
                    }
                } else if (!BuildConfig.DEBUG) {
                    val mappedFleet = remoteBuses.map { bus ->
                        val statusColor = when (bus.status) {
                            "Delayed" -> DefaultAmberAccent
                            "No Driver" -> DefaultTextTertiaryColor
                            else -> DefaultGreenAccent
                        }
                        FleetBusItem(
                            id = bus.id,
                            plate = bus.plate,
                            driverName = bus.driverName,
                            studentCount = bus.studentCount.toInt(),
                            occupancyCount = bus.occupancyCount.toInt(),
                            capacity = bus.capacity.toInt(),
                            status = bus.status,
                            statusColor = statusColor,
                            latitude = bus.lat,
                            longitude = bus.lng,
                            fixMillis = bus.fixAt?.toDate()?.time,
                            speed = bus.speed.toInt()
                        )
                    }
                    _adminFleetBuses.value = mappedFleet
                    if (stopNotifier != null &&
                        firebaseAuth?.currentUser?.uid == uid &&
                        activeFirestoreSyncKey == syncKey &&
                        _notificationDeliveryChannel.value in setOf(NotificationDeliveryChannel.PUSH, NotificationDeliveryChannel.ALL)
                    ) {
                        val nowMs = System.currentTimeMillis()
                        val trackedStops = _nearbyStations.value
                        val child = currentChild.value
                        val targetBus = mappedFleet.firstOrNull {
                            child != null && it.plate.equals(child.assignedBusPlate, ignoreCase = true)
                        }
                        val targetStation = child?.let { st ->
                            trackedStops.firstOrNull { it.name.equals(st.pickupStop, ignoreCase = true) }
                        }
                        if (targetBus != null && targetStation != null &&
                            targetBus.fixMillis != null && nowMs - targetBus.fixMillis <= 90_000L
                        ) {
                            val estimate = com.example.models.RouteEtaCalculator.estimate(
                                busPlate = targetBus.plate,
                                busLat = targetBus.latitude,
                                busLng = targetBus.longitude,
                                speedKmh = targetBus.speed,
                                stop = com.example.models.RouteStopPoint(
                                    name = targetStation.name,
                                    lat = targetStation.latitude,
                                    lng = targetStation.longitude,
                                    busPlate = targetBus.plate
                                )
                            )
                            val alert = estimate?.let { stopNotifier.evaluate(it, nowMs) }
                            if (alert != null) {
                                val title = if (alert.proximity == com.example.models.StopProximityState.ARRIVING) {
                                    "Bus ${alert.busPlate} arriving now"
                                } else {
                                    "Bus ${alert.busPlate} approaching ${alert.stopName}"
                                }
                                val body = if (alert.proximity == com.example.models.StopProximityState.ARRIVING) {
                                    "Your child's shuttle is at ${alert.stopName}."
                                } else {
                                    "Estimated arrival in ~${alert.etaMinutes} min (${com.example.models.StopEtaEstimate.formatDistance(alert.distanceMeters)} away)."
                                }
                                SafiriNotificationManager.sendNotification(
                                    getApplication(),
                                    SafiriNotificationManager.CHANNEL_BOARDING,
                                    "eta:${alert.busPlate}:${alert.stopName}:${alert.proximity}".hashCode(),
                                    title,
                                    body
                                )
                            }
                        }
                    }
                    refreshDerivedRouteAndActivity(role)
                }
            }
            .catch { error ->
                val fsEx = error.unwrapFirestoreException()
                if (fsEx == null && error is CancellationException) throw error
                handleFirestoreError(fsEx ?: error, OperationType.LIST, SafiriFirestoreRepository.COLLECTION_FLEET_BUSES)
            }
            .launchIn(viewModelScope)
    }

    private fun refreshDerivedRouteAndActivity(role: UserRole) {
        if (BuildConfig.DEBUG) return

        val assignedStudents = _students.value
        val activePlate = when (role) {
            UserRole.DRIVER -> _driverAssignedBusPlate.value.takeIf { it.isNotBlank() }
                ?: assignedStudents.firstOrNull { it.assignedBusPlate.isNotBlank() }?.assignedBusPlate
            UserRole.PARENT -> currentChild.value?.assignedBusPlate?.takeIf { it.isNotBlank() }
                ?: assignedStudents.firstOrNull { it.assignedBusPlate.isNotBlank() }?.assignedBusPlate
            UserRole.ADMIN -> _adminFleetBuses.value.firstOrNull()?.plate
        }

        val matchingBus = activePlate?.let { plate ->
            _adminFleetBuses.value.find { it.plate.equals(plate, ignoreCase = true) }
        }

        // Stop names are not coordinates. Until a route is surveyed, report
        // only observed boarding status and measured GPS fixes.
        if (!_isLiveGpsTrackingActive.value) _driverSpeedKmh.value = matchingBus?.speed ?: 0
        _etaMinutes.value = 0
        _distanceKm.value = 0f

        val relevantStudents = if (activePlate != null) {
            assignedStudents.filter { it.assignedBusPlate.equals(activePlate, ignoreCase = true) }
        } else {
            assignedStudents
        }

        val pickupStops = relevantStudents.map { it.pickupStop.trim() }.filter { it.isNotBlank() }.distinct()
        val dropoffStops = relevantStudents.map { it.dropoffStop.trim() }.filter { it.isNotBlank() }.distinct()
        val allStopNames = (pickupStops + dropoffStops).distinct()

        if (allStopNames.isNotEmpty() && activePlate != null) {
            val parentStop = currentChild.value?.pickupStop
            var nextFound = false
            val builtStops = allStopNames.mapIndexed { idx, stopName ->
                val pickups = relevantStudents.filter { it.pickupStop.trim() == stopName }
                val dropoffs = relevantStudents.filter { it.dropoffStop.trim() == stopName }
                val isDone = pickups.all { it.status != StudentStatus.NOT_BOARDED } &&
                    dropoffs.all { it.status == StudentStatus.DROPPED_OFF || it.status == StudentStatus.ABSENT }
                val isCurrent = !isDone && !nextFound
                if (isCurrent) nextFound = true
                RouteStop(
                    id = "stop_${idx + 1}",
                    name = stopName,
                    isCompleted = isDone,
                    isCurrent = isCurrent,
                    isPending = !isDone && !isCurrent,
                    liveEtaMin = 0,
                    distanceMeters = 0,
                    isParentStop = parentStop != null && stopName.equals(parentStop, ignoreCase = true),
                    platformBay = "Stop ${idx + 1}",
                    delayNote = matchingBus?.status ?: "On Time",
                    transferConnection = "Shuttle $activePlate"
                )
            }
            _progress.value = builtStops.count { it.isCompleted }.toFloat() / builtStops.size
            _progressPct.value = (_progress.value * 100).toInt()
            _routeStops.value = builtStops
            _stopsLeft.value = builtStops.count { !it.isCompleted }
            _driverNextStopName.value = builtStops.firstOrNull { it.isCurrent }?.name
                ?: builtStops.firstOrNull { !it.isCompleted }?.name
                ?: builtStops.lastOrNull()?.name.orEmpty()
        } else {
            _routeStops.value = emptyList()
            _stopsLeft.value = 0
        }

        val derivedEvents = assignedStudents.mapNotNull { st ->
            when (st.status) {
                StudentStatus.BOARDED -> JourneyEvent(
                    id = "ev_${st.id}_boarded",
                    studentId = st.id,
                    eventType = JourneyEventType.BOARDED,
                    stopName = st.pickupStop,
                    busPlate = st.assignedBusPlate,
                    notes = "${st.name} boarded Bus ${st.assignedBusPlate}",
                    timestamp = st.boardedTime ?: "Today"
                )
                StudentStatus.DROPPED_OFF -> JourneyEvent(
                    id = "ev_${st.id}_dropped",
                    studentId = st.id,
                    eventType = JourneyEventType.ARRIVED_SCHOOL,
                    stopName = st.dropoffStop,
                    busPlate = st.assignedBusPlate,
                    notes = "${st.name} arrived at ${st.dropoffStop}",
                    timestamp = st.boardedTime ?: "Today"
                )
                else -> null
            }
        }
        if (derivedEvents.isNotEmpty() && _journeyEvents.value.isEmpty()) {
            _journeyEvents.value = derivedEvents
        }
    }

    private fun stopFirestoreRealtimeSync() {
        firestoreSyncJobs.forEach { it.cancel() }
        firestoreSyncJobs.clear()
        activeFirestoreSyncKey = null
        sosWrite?.cancel()
        sosWrite = null
        _sosNotice.value = null
        _sosActive.value = false
        _activeAlerts.value = emptyList()
        _adminFleetBuses.value = emptyList()
    }

    private fun setupFirebaseAuthListener() {
        try {
            var restoredUid = firebaseAuth?.currentUser?.uid
            _signingIn.value = restoredUid != null
            val listener = FirebaseAuth.AuthStateListener { auth ->
                val fbUser = auth.currentUser
                val previous = restoredUid
                restoredUid = null
                enrollment.bind(fbUser)
                if (fbUser == null) {
                    _restoredPhone.value = false
                    _googleSetup.value = false
                }
                if (previous != null && previous != fbUser?.uid) _signingIn.value = false
                if (fbUser != null) {
                    // Explicit login and account creation already own their navigation.
                    if (previous == fbUser.uid) viewModelScope.launch {
                        try {
                            // Restored phone sessions use school roles, never legacy email routing.
                            val phoneSession = !fbUser.phoneNumber.isNullOrBlank() &&
                                (fbUser.email.isNullOrBlank() || runCatching {
                                    fbUser.getIdToken(false).await().signInProvider == "phone"
                                }.getOrDefault(true))
                            if (auth.currentUser?.uid != fbUser.uid) return@launch
                            if (phoneSession) _restoredPhone.value = true
                            else _signInMessage.value = finishSignIn(fbUser)
                        } finally {
                            _signingIn.value = false
                        }
                    }
                } else {
                    stopDriverGpsTracking()
                    stopFirestoreRealtimeSync()
                    if (!BuildConfig.DEBUG) {
                        _currentUser.value = null
                        _currentRole.value = null
                        _currentUserName.value = "User"
                        _currentUserPhone.value = ""
                        resetData()
                    } else if (_currentUser.value != null) {
                        viewModelScope.launch {
                            val email = _currentUser.value ?: ""
                            val user = userDao?.getUserByEmail(email)
                            if (user != null && user.provider == "google") {
                                _currentUser.value = null
                                _currentRole.value = null
                                _currentUserName.value = "User"
                            }
                        }
                    }
                }
            }
            firebaseAuthListener = listener
            firebaseAuth?.addAuthStateListener(listener)
        } catch (e: Exception) {
            Log.w("AppViewModel", "AuthStateListener setup failed: ${e.message}")
        }
    }

    private val _showAiAssistantDialog = MutableStateFlow(false)
    val showAiAssistantDialog: StateFlow<Boolean> = _showAiAssistantDialog.asStateFlow()

    fun openAiAssistantDialog() {
        refreshAiQuota()
        _showAiAssistantDialog.value = true
    }

    fun dismissAiAssistantDialog() {
        _showAiAssistantDialog.value = false
    }

    // --- GEMINI AI INTEGRATION METHODS (Rate-limited & Quota-guarded) ---

    private fun executeRateLimitedAiQuery(
        prompt: String,
        isHighThinking: Boolean = false,
        onResult: (String) -> Unit,
        block: suspend () -> String
    ) {
        val userKey = _currentUser.value ?: "guest"
        val decision = rateLimiter.tryConsumeAiQuery(
            userKey = userKey,
            prompt = prompt,
            isHighThinking = isHighThinking
        )
        decision.remainingQuota?.let { _aiRemainingDailyQuota.value = it }
        if (!decision.allowed) {
            onResult(decision.message)
            return
        }
        viewModelScope.launch {
            val response = block()
            onResult(response)
        }
    }

    /**
     * Low-Latency fast response query (gemini-3.5-flash-lite with ThinkingLevel.MINIMAL)
     */
    fun runFastAiQuery(prompt: String, onResult: (String) -> Unit) {
        executeRateLimitedAiQuery(prompt, isHighThinking = false, onResult = onResult) {
            GeminiRepository.generateFastResponse(prompt)
        }
    }

    /**
     * Location-aware Transit query (gemini-4-hydrogen with ThinkingLevel.LOW + flash-lite fallback)
     */
    fun runMapsGroundedQuery(prompt: String, location: String = "Nairobi, Kenya", onResult: (String) -> Unit) {
        executeRateLimitedAiQuery(prompt, isHighThinking = false, onResult = onResult) {
            GeminiRepository.generateMapsGroundedResponse(prompt, location)
        }
    }

    /**
     * High Thinking Mode query (gemini-4-hydrogen with ThinkingLevel.MEDIUM + flash-lite fallback)
     */
    fun runHighThinkingQuery(prompt: String, onResult: (String) -> Unit) {
        executeRateLimitedAiQuery(prompt, isHighThinking = true, onResult = onResult) {
            GeminiRepository.generateHighThinkingResponse(prompt)
        }
    }

    /**
     * General tasks query (gemini-4-hydrogen with ThinkingLevel.LOW + flash-lite fallback)
     */
    fun runGeneralAiQuery(prompt: String, onResult: (String) -> Unit) {
        executeRateLimitedAiQuery(prompt, isHighThinking = false, onResult = onResult) {
            GeminiRepository.generateGeneralResponse(prompt)
        }
    }

    /**
     * Complex analysis query (gemini-4-hydrogen with ThinkingLevel.MEDIUM + flash-lite fallback)
     */
    fun runComplexAnalysis(prompt: String, onResult: (String) -> Unit) {
        executeRateLimitedAiQuery(prompt, isHighThinking = true, onResult = onResult) {
            GeminiRepository.generateComplexAnalysis(prompt)
        }
    }

    // --- FIRESTORE PERSISTENCE METHODS ---

    private fun Student.toFirestoreStudent(parentUid: String) = FirestoreStudent(
        id = id,
        parentUid = parentUid,
        name = name,
        initials = initials,
        parentName = parentName,
        parentEmail = parentEmail,
        parentPhone = parentPhone,
        assignedBusPlate = assignedBusPlate,
        assignedDriverName = assignedDriverName,
        pickupStop = pickupStop,
        dropoffStop = dropoffStop,
        status = status.name,
        classGrade = classGrade,
        schoolName = schoolName,
        boardedTime = boardedTime,
        absentReason = absentReason,
        parentNote = parentNote,
        transportFeeStatus = transportFeeStatus.name,
        photoUrl = photoUrl?.takeIf { StudentPhotoEncoder.isValidFirestorePhotoValue(it) }
    )

    fun persistStudentToFirestore(student: Student) {
        val fbUid = firebaseAuth?.currentUser?.uid ?: return
        val repo = firestoreRepository ?: return
        viewModelScope.launch {
            repo.createStudent(studentId = student.id, student = student.toFirestoreStudent(fbUid))
        }
    }

    fun persistMessageToFirestore(message: InterportalMessage) {
        val fbUid = firebaseAuth?.currentUser?.uid ?: return
        val repo = firestoreRepository ?: return
        val effectiveSenderRole = when {
            message.senderRole == "PARENT" -> "PARENT"
            message.senderRole == "DRIVER" && _currentRole.value == UserRole.DRIVER -> "DRIVER"
            message.senderRole == "ADMIN" && _currentRole.value == UserRole.ADMIN -> "ADMIN"
            message.senderRole == "SYSTEM" && (_currentRole.value == UserRole.DRIVER || _currentRole.value == UserRole.ADMIN) -> "SYSTEM"
            else -> "PARENT"
        }
        viewModelScope.launch {
            repo.sendInterportalMessage(
                messageId = message.id,
                message = FirestoreInterportalMessage(
                    id = message.id,
                    senderUid = fbUid,
                    senderName = message.senderName,
                    senderRole = effectiveSenderRole,
                    recipientRole = message.recipientRole,
                    targetBusPlate = message.targetBusPlate,
                    studentId = message.studentId,
                    studentName = message.studentName,
                    content = message.content,
                    displayTime = message.timestamp
                )
            )
        }
    }

    override fun onCleared() {
        simulationJob?.cancel()
        stopDriverGpsTracking()
        stopFirestoreRealtimeSync()
        firebaseAuthListener?.let { firebaseAuth?.removeAuthStateListener(it) }
        super.onCleared()
    }
}

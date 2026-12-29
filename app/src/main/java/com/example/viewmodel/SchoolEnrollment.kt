package com.example.viewmodel

import android.util.Patterns
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

internal data class SchoolDetails(val name: String, val administrator: String) {
    fun valid() = name.trim().length in 2..120 && administrator.trim().length in 2..100
}

internal data class EnrollmentState(
    val uid: String? = null,
    val email: String = "",
    val verified: Boolean = false,
    val open: Boolean = false,
    val busy: Boolean = false,
    val cooldown: Int = 0,
    val notice: String = "",
    val loaded: Boolean = false,
    val school: SchoolDetails? = null,
    val application: SchoolDetails? = null,
    val requestId: String? = null
)

internal fun verifiedClaims(email: String, claims: Map<String, Any>): Boolean =
    email.isNotBlank() && claims["email"] == email && claims["email_verified"] == true

// This portal has no dependency on the legacy school's role, billing, or roster.
// Never issue a root admins grant for an independently registered school.
internal class SchoolEnrollment(
    private val scope: CoroutineScope,
    private val auth: () -> FirebaseAuth?,
    private val firestore: () -> FirebaseFirestore?
) {
    private val mutable = MutableStateFlow(EnrollmentState())
    val state = mutable.asStateFlow()
    private var current: EnrollmentState
        get() = mutable.value
        set(value) { mutable.value = value }
    private var session = 0
    private var countdown: Job? = null
    private var signingIn = false

    fun bind(user: FirebaseUser?) {
        val email = user?.email.orEmpty()
        if (current.uid == user?.uid && current.email == email) return
        session++
        countdown?.cancel()
        current = EnrollmentState(uid = user?.uid, email = email, verified = user?.isEmailVerified == true,
            open = user != null && current.open, busy = signingIn)
    }

    private fun sessionUser(): FirebaseUser? = auth()?.currentUser?.takeIf {
        it.uid == current.uid && it.email == current.email
    }

    fun show() {
        bind(auth()?.currentUser)
        current = current.copy(open = true, notice = "")
        if (current.verified) refresh()
    }

    fun hide() {
        current = current.copy(open = false, notice = "")
    }

    fun authenticate(address: String, password: String, create: Boolean) {
        if (current.busy || current.uid != null) return
        val email = address.trim().lowercase()
        val service = auth()
        if (service == null || !Patterns.EMAIL_ADDRESS.matcher(email).matches() ||
            email.length > 254 || password.isEmpty() || (create && password.length < 8)) {
            current = current.copy(notice = when {
                service == null -> "Account service unavailable."
                create -> "Use a valid email and at least 8 password characters."
                else -> "Enter your email and password."
            })
            return
        }
        signingIn = true
        current = current.copy(busy = true, notice = "")
        scope.launch {
            try {
                val result = if (create) service.createUserWithEmailAndPassword(email, password).await()
                    else service.signInWithEmailAndPassword(email, password).await()
                val user = checkNotNull(result.user)
                if (user.uid != service.currentUser?.uid) return@launch
                bind(user)
                current = current.copy(busy = false)
                if (create) sendVerification(user) else refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                current = current.copy(busy = false, notice = problem(e,
                    if (create) "Could not create your account. Check your email and password."
                    else "Could not sign in. Check your email and password."))
            } finally {
                signingIn = false
            }
        }
    }

    private fun runForUser(fallback: String, block: suspend (FirebaseUser, () -> Unit) -> Unit) {
        val user = sessionUser() ?: return
        if (current.busy) return
        val key = session
        val checkSession = {
            if (session != key || sessionUser() == null) throw CancellationException("Account changed")
        }
        current = current.copy(busy = true, notice = "")
        scope.launch {
            try {
                block(user, checkSession)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (key == session) current = current.copy(notice = problem(e, fallback))
            } finally {
                if (key == session) current = current.copy(busy = false)
            }
        }
    }

    fun sendVerification(account: FirebaseUser? = auth()?.currentUser) {
        if (account == null || auth()?.currentUser?.uid != account.uid) return
        bind(account)
        if (current.verified || current.cooldown > 0) return
        runForUser("Could not send the link. Try again, or sign in again.") { user, checkSession ->
            user.sendEmailVerification().await()
            checkSession()
            current = current.copy(notice = "Link sent. Check your inbox and spam folder.", cooldown = 60)
            countdown = scope.launch {
                while (current.cooldown > 0) {
                    delay(1000)
                    checkSession()
                    current = current.copy(cooldown = current.cooldown - 1)
                }
            }
        }
    }

    fun refresh() {
        runForUser("Could not check your account. Please try again.") { user, checkSession ->
            user.reload().await()
            checkSession()
            val fresh = checkNotNull(sessionUser())
            val claims = fresh.getIdToken(true).await().claims
            checkSession()
            if (!fresh.isEmailVerified || !verifiedClaims(current.email, claims)) {
                current = current.copy(verified = false, loaded = false, school = null,
                    application = null, requestId = null, notice = "Open the latest link in your email, then check again.")
                return@runForUser
            }
            current = current.copy(verified = true, notice = "Email verified.")
            if (!current.open) return@runForUser
            val db = checkNotNull(firestore())
            val existing = db.collection("schools").document(user.uid).get(Source.SERVER).await()
            checkSession()
            if (existing.exists()) {
                current = current.copy(loaded = true, school = SchoolDetails(
                    checkNotNull(existing.getString("name")), checkNotNull(existing.getString("administrator"))),
                    application = null, requestId = null, notice = "")
            } else {
                val pending = db.collection("school_requests").whereEqualTo("email", current.email)
                    .whereEqualTo("status", "pending").limit(1).get(Source.SERVER).await().documents.firstOrNull()
                checkSession()
                current = current.copy(loaded = true, school = null, requestId = pending?.id,
                    application = pending?.let { SchoolDetails(it.getString("schoolName").orEmpty(),
                        it.getString("name").orEmpty()) }, notice = "")
            }
        }
    }

    fun save(name: String, administrator: String) {
        val details = SchoolDetails(name.trim(), administrator.trim())
        val previous = current
        if (!previous.open || !previous.verified || !previous.loaded || !details.valid()) return
        runForUser("School could not be saved. Refresh and try again.") { user, checkSession ->
            val db = checkNotNull(firestore())
            val school = db.collection("schools").document(user.uid)
            val values = mapOf("name" to details.name, "administrator" to details.administrator)
            db.runTransaction { tx ->
                val stored = tx.get(school)
                if (previous.school == null) {
                    check(!stored.exists())
                    tx.set(school, values + mapOf("ownerUid" to user.uid, "createdAt" to FieldValue.serverTimestamp()))
                    previous.requestId?.let {
                        tx.update(db.collection("school_requests").document(it),
                            "status", "registered", "registeredAt", FieldValue.serverTimestamp())
                    }
                } else {
                    check(stored.getString("name") == previous.school.name &&
                        stored.getString("administrator") == previous.school.administrator)
                    tx.update(school, values)
                }
            }.await()
            checkSession()
            current = current.copy(school = details, application = null, requestId = null,
                notice = if (previous.school == null) "School registered." else "Changes saved.")
        }
    }

    private fun problem(e: Exception, fallback: String): String = when (e) {
        is FirebaseAuthUserCollisionException -> "This email has an account. Choose Sign in to continue."
        is FirebaseNetworkException -> "Check your connection and try again."
        is FirebaseTooManyRequestsException -> "Too many attempts. Wait a few minutes and try again."
        is FirebaseFirestoreException -> when (e.code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED -> "School access was denied. Verify your email and retry. If this continues, contact Safiri support."
            FirebaseFirestoreException.Code.UNAVAILABLE -> "Go online to load or save your school."
            else -> "Unable to sync school details. Refresh and try again."
        }
        else -> fallback
    }
}

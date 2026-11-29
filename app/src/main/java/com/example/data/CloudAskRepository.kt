package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class CloudAskRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    companion object {
        const val BOOTSTRAP_ADMIN_EMAIL = "sapathahmad@gmail.com"
        private const val SETTINGS_COLLECTION = "app_settings"
        private const val SETTINGS_DOC_GLOBAL = "global"
        private const val PARTNERS_COLLECTION = "csc_partners"
        private const val APPOINTMENTS_COLLECTION = "appointments"
        private const val PAYMENTS_COLLECTION = "commission_payments"
        private val VALID_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]+$")
    }

    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        check(!uid.isNullOrBlank()) {
            "User must be signed in with Google before accessing Firestore."
        }
        return uid
    }

    fun isBootstrappedAdmin(): Boolean {
        val user = auth.currentUser ?: return false
        return user.email.equals(BOOTSTRAP_ADMIN_EMAIL, ignoreCase = true) && user.isEmailVerified
    }

    suspend fun checkIsAdmin(): Boolean {
        val user = auth.currentUser ?: return false
        if (user.email.equals(BOOTSTRAP_ADMIN_EMAIL, ignoreCase = true) && user.isEmailVerified) {
            return true
        }
        val path = "admins/${user.uid}"
        return try {
            db.collection("admins").document(user.uid).get().await().exists()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            false
        }
    }

    private fun <T> Flow<T>.handleFirestoreErrors(
        uid: String,
        operationType: OperationType,
        path: String
    ): Flow<T> = catch { error ->
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == uid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
        throw error
    }

    // === Real-time Observation Streams ===

    fun observeAppSettings(): Flow<FirestoreAppSettings?> = flow {
        val uid = requireUserId()
        val path = "$SETTINGS_COLLECTION/$SETTINGS_DOC_GLOBAL"
        emitAll(
            db.collection(SETTINGS_COLLECTION).document(SETTINGS_DOC_GLOBAL)
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) null
                    else snapshot.toObject(
                        FirestoreAppSettings::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .handleFirestoreErrors(uid, OperationType.GET, path)
        )
    }

    fun observeAllPartners(): Flow<List<CscPartner>> = flow {
        val uid = requireUserId()
        emitAll(
            db.collection(PARTNERS_COLLECTION)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FirestoreCscPartner::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).map { it.toDomain() }.sortedByDescending { it.createdAt }
                }
                .handleFirestoreErrors(uid, OperationType.LIST, PARTNERS_COLLECTION)
        )
    }

    fun observeMyPartners(ownerUid: String): Flow<List<CscPartner>> = flow {
        val uid = requireUserId()
        check(uid == ownerUid) { "Signed-in user mismatch" }
        emitAll(
            db.collection(PARTNERS_COLLECTION)
                .whereEqualTo("ownerUid", ownerUid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FirestoreCscPartner::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).map { it.toDomain() }
                }
                .handleFirestoreErrors(uid, OperationType.LIST, PARTNERS_COLLECTION)
        )
    }

    fun observeAllAppointments(): Flow<List<Appointment>> = flow {
        val uid = requireUserId()
        emitAll(
            db.collection(APPOINTMENTS_COLLECTION)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FirestoreAppointment::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).map { it.toDomain() }.sortedByDescending { it.createdAt }
                }
                .handleFirestoreErrors(uid, OperationType.LIST, APPOINTMENTS_COLLECTION)
        )
    }

    fun observePartnerAppointments(partnerUid: String): Flow<List<Appointment>> = flow {
        val uid = requireUserId()
        check(uid == partnerUid) { "Signed-in user mismatch" }
        emitAll(
            db.collection(APPOINTMENTS_COLLECTION)
                .whereEqualTo("partnerUid", partnerUid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FirestoreAppointment::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).map { it.toDomain() }.sortedByDescending { it.createdAt }
                }
                .handleFirestoreErrors(uid, OperationType.LIST, APPOINTMENTS_COLLECTION)
        )
    }

    fun observeAllPayments(): Flow<List<CommissionPayment>> = flow {
        val uid = requireUserId()
        emitAll(
            db.collection(PAYMENTS_COLLECTION)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FirestoreCommissionPayment::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).map { it.toDomain() }.sortedByDescending { it.paymentDate }
                }
                .handleFirestoreErrors(uid, OperationType.LIST, PAYMENTS_COLLECTION)
        )
    }

    fun observePartnerPayments(partnerUid: String): Flow<List<CommissionPayment>> = flow {
        val uid = requireUserId()
        check(uid == partnerUid) { "Signed-in user mismatch" }
        emitAll(
            db.collection(PAYMENTS_COLLECTION)
                .whereEqualTo("partnerUid", partnerUid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        FirestoreCommissionPayment::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).map { it.toDomain() }.sortedByDescending { it.paymentDate }
                }
                .handleFirestoreErrors(uid, OperationType.LIST, PAYMENTS_COLLECTION)
        )
    }

    // === App Settings Mutations (Admin Only) ===

    suspend fun saveAppSettings(
        commission: Double,
        name: String,
        address: String,
        phone: String,
        email: String
    ): Result<Unit> {
        val path = "$SETTINGS_COLLECTION/$SETTINGS_DOC_GLOBAL"
        return try {
            requireUserId()
            val cleanName = name.trim().ifBlank { "ASK Aadhaar Seva Kendra" }.take(120)
            val cleanAddress = address.trim().take(300)
            val cleanPhone = phone.trim().take(30)
            val cleanEmail = email.trim().take(120)
            val safeCommission = commission.coerceIn(0.0, 100000.0)

            val docRef = db.collection(SETTINGS_COLLECTION).document(SETTINGS_DOC_GLOBAL)
            val existing = docRef.get().await()
            if (existing.exists()) {
                docRef.update(
                    mapOf(
                        "centreName" to cleanName,
                        "centreAddress" to cleanAddress,
                        "centrePhone" to cleanPhone,
                        "centreEmail" to cleanEmail,
                        "commissionAmount" to safeCommission,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "centreName" to cleanName,
                        "centreAddress" to cleanAddress,
                        "centrePhone" to cleanPhone,
                        "centreEmail" to cleanEmail,
                        "commissionAmount" to safeCommission,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    // === CSC Partner Auth & Management ===

    suspend fun authenticateAndClaimPartner(partnerId: String, password: String): Result<CscPartner> {
        val upperId = partnerId.trim().uppercase()
        val path = "$PARTNERS_COLLECTION/$upperId"
        return try {
            val uid = requireUserId()
            require(upperId.length in 2..40 && VALID_ID_REGEX.matches(upperId)) {
                "Partner ID must be 2–40 alphanumeric/underscore/hyphen characters"
            }
            require(password.isNotBlank()) { "Password is required" }

            val docRef = db.collection(PARTNERS_COLLECTION).document(upperId)
            val snapshot = docRef.get().await()
            if (!snapshot.exists()) {
                return Result.failure(IllegalArgumentException("CSC Partner ID not found"))
            }
            val partnerDto = snapshot.toObject(
                FirestoreCscPartner::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ) ?: return Result.failure(IllegalStateException("Invalid partner record"))

            if (!partnerDto.active) {
                return Result.failure(IllegalStateException("Your CSC Partner account has been Suspended/Deactivated. Contact Admin."))
            }
            if (partnerDto.password != password) {
                return Result.failure(IllegalArgumentException("Incorrect Password"))
            }
            if (partnerDto.ownerUid.isNotBlank() && partnerDto.ownerUid != uid) {
                return Result.failure(IllegalStateException("This CSC Partner ID is linked to another Google account. Ask Admin to unlink it."))
            }

            if (partnerDto.ownerUid.isBlank()) {
                docRef.update(
                    mapOf(
                        "ownerUid" to uid,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
                Result.success(partnerDto.copy(ownerUid = uid).toDomain())
            } else {
                Result.success(partnerDto.toDomain())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            val msg = if (e is FirebaseFirestoreException && e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                "This CSC Partner ID is already linked to another Google account or access is restricted."
            } else {
                e.localizedMessage ?: "Failed to verify CSC Partner"
            }
            Result.failure(IllegalStateException(msg, e))
        }
    }

    suspend fun createCscPartner(
        partnerId: String,
        name: String,
        cscName: String,
        password: String
    ): Result<Unit> {
        val upperId = partnerId.trim().uppercase()
        val path = "$PARTNERS_COLLECTION/$upperId"
        return try {
            requireUserId()
            val cleanName = name.trim()
            val cleanCscName = cscName.trim()
            val cleanPassword = password.trim()
            require(upperId.length in 2..40 && VALID_ID_REGEX.matches(upperId)) {
                "Partner ID must be 2–40 letters/numbers (e.g. CSC2045)"
            }
            require(cleanName.length in 1..100) { "Partner Name is required (max 100 chars)" }
            require(cleanCscName.length <= 120) { "CSC Centre Name max 120 chars" }
            require(cleanPassword.length in 1..100) { "Password is required (max 100 chars)" }

            val docRef = db.collection(PARTNERS_COLLECTION).document(upperId)
            if (docRef.get().await().exists()) {
                return Result.failure(IllegalStateException("CSC Partner ID already exists"))
            }

            docRef.set(
                mapOf(
                    "partnerId" to upperId,
                    "name" to cleanName,
                    "cscName" to cleanCscName,
                    "password" to cleanPassword,
                    "active" to true,
                    "ownerUid" to "",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateCscPartnerDetails(
        partnerId: String,
        name: String,
        cscName: String
    ): Result<Unit> {
        val upperId = partnerId.trim().uppercase()
        val path = "$PARTNERS_COLLECTION/$upperId"
        return try {
            requireUserId()
            val cleanName = name.trim()
            val cleanCscName = cscName.trim()
            require(cleanName.length in 1..100) { "Partner Name is required (max 100 chars)" }
            require(cleanCscName.length <= 120) { "CSC Centre Name max 120 chars" }

            db.collection(PARTNERS_COLLECTION).document(upperId).update(
                mapOf(
                    "name" to cleanName,
                    "cscName" to cleanCscName,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun setPartnerActive(partnerId: String, active: Boolean): Result<Unit> {
        val upperId = partnerId.trim().uppercase()
        val path = "$PARTNERS_COLLECTION/$upperId"
        return try {
            requireUserId()
            db.collection(PARTNERS_COLLECTION).document(upperId).update(
                mapOf(
                    "active" to active,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun resetPartnerPassword(partnerId: String, newPassword: String, unlinkDevice: Boolean = false): Result<Unit> {
        val upperId = partnerId.trim().uppercase()
        val path = "$PARTNERS_COLLECTION/$upperId"
        return try {
            requireUserId()
            val cleanPassword = newPassword.trim()
            require(cleanPassword.length in 1..100) { "New password is required (max 100 chars)" }

            val updates = mutableMapOf<String, Any>(
                "password" to cleanPassword,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (unlinkDevice) {
                updates["ownerUid"] = ""
            }
            db.collection(PARTNERS_COLLECTION).document(upperId).update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun unlinkPartnerDevice(partnerId: String): Result<Unit> {
        val upperId = partnerId.trim().uppercase()
        val path = "$PARTNERS_COLLECTION/$upperId"
        return try {
            requireUserId()
            db.collection(PARTNERS_COLLECTION).document(upperId).update(
                mapOf(
                    "ownerUid" to "",
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deletePartner(partnerId: String): Result<Unit> {
        val upperId = partnerId.trim().uppercase()
        val path = "$PARTNERS_COLLECTION/$upperId"
        return try {
            requireUserId()
            db.collection(PARTNERS_COLLECTION).document(upperId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // === Appointment Management (Instant Auto-Approve on Submission!) ===

    suspend fun createAutoApprovedAppointment(
        partnerId: String,
        partnerName: String,
        cscCentreName: String,
        customerName: String,
        mobileNumber: String,
        aadhaarNumber: String,
        fatherHusbandName: String,
        dob: String,
        gender: String,
        village: String,
        address: String,
        pinCode: String,
        serviceType: String,
        photographPath: String?,
        aadhaarCopyPath: String?,
        supportingDocPath: String?,
        cscStampPath: String?,
        remarks: String?,
        existingApprovedCountForDate: Int,
        scheduleDate: String,
        scheduleTime: String
    ): Result<Appointment> {
        var path = APPOINTMENTS_COLLECTION
        return try {
            val uid = requireUserId()
            val cleanCustomer = customerName.trim()
            val cleanMobile = mobileNumber.trim()
            val cleanFather = fatherHusbandName.trim()
            val cleanDob = dob.trim()
            val cleanGender = gender.trim()
            val cleanVillage = village.trim()
            val cleanAddress = address.trim()
            val cleanPin = pinCode.trim()
            val cleanService = serviceType.trim()
            val cleanRemarks = remarks?.trim()?.takeIf { it.isNotEmpty() }

            require(
                cleanCustomer.isNotEmpty() && cleanMobile.isNotEmpty() && aadhaarNumber.trim().isNotEmpty() &&
                    cleanFather.isNotEmpty() && cleanDob.isNotEmpty() && cleanGender.isNotEmpty() &&
                    cleanVillage.isNotEmpty() && cleanAddress.isNotEmpty() && cleanPin.isNotEmpty() &&
                    cleanService.isNotEmpty()
            ) {
                "All fields except remarks are required"
            }
            require(cscStampPath != null) { "CSC Stamp upload is mandatory for Partners" }

            val cleanAadhaar = aadhaarNumber.replace(" ", "").replace("-", "")
            require(cleanAadhaar.length == 12) { "Aadhaar Number must be 12 digits" }
            val maskedAadhaar = "XXXX-XXXX-${cleanAadhaar.takeLast(4)}"

            require(cleanCustomer.length <= 100) { "Customer Name max 100 chars" }
            require(cleanMobile.length <= 20) { "Mobile Number max 20 chars" }
            require(cleanAddress.length <= 300) { "Address max 300 chars" }
            require(cleanPin.length <= 12) { "PIN Code max 12 chars" }

            val docRef = db.collection(APPOINTMENTS_COLLECTION).document()
            path = docRef.path

            val resolvedCentre = cscCentreName.trim().ifBlank { partnerName.trim().ifBlank { partnerId } }
            val year = Calendar.getInstance().get(Calendar.YEAR)
            val suffix = String.format(Locale.US, "%04d", kotlin.math.abs(docRef.id.hashCode()) % 10000)
            val generatedAppId = "ASK-$year-$suffix"
            val generatedToken = "T-${String.format(Locale.US, "%03d", existingApprovedCountForDate + 1)}"
            val qrCodeContent = "$generatedAppId|$generatedToken|$cleanCustomer|$cleanService|$scheduleDate|$scheduleTime|$resolvedCentre"

            val payload = mapOf(
                "partnerUid" to uid,
                "partnerId" to partnerId,
                "cscPartnerName" to partnerName.trim().take(100),
                "cscCentreName" to cscCentreName.trim().take(120),
                "appointmentId" to generatedAppId,
                "tokenNumber" to generatedToken,
                "customerName" to cleanCustomer,
                "mobileNumber" to cleanMobile,
                "aadhaarMasked" to maskedAadhaar,
                "fatherHusbandName" to cleanFather.take(100),
                "dob" to cleanDob.take(30),
                "gender" to cleanGender.take(20),
                "village" to cleanVillage.take(100),
                "address" to cleanAddress,
                "pinCode" to cleanPin,
                "serviceType" to cleanService.take(80),
                "photographPath" to (photographPath ?: "attached_photo"),
                "aadhaarCopyPath" to (aadhaarCopyPath ?: "attached_aadhaar"),
                "supportingDocPath" to (supportingDocPath ?: "attached_support_doc"),
                "cscStampPath" to cscStampPath,
                "remarks" to cleanRemarks?.take(500),
                "status" to "APPROVED",
                "appointmentDate" to scheduleDate.take(30),
                "appointmentTime" to scheduleTime.take(30),
                "qrCodeData" to qrCodeContent.take(500),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            docRef.set(payload).await()

            Result.success(
                Appointment(
                    id = docRef.id.hashCode(),
                    appointmentId = generatedAppId,
                    tokenNumber = generatedToken,
                    customerName = cleanCustomer,
                    mobileNumber = cleanMobile,
                    aadhaarMasked = maskedAadhaar,
                    fatherHusbandName = cleanFather,
                    dob = cleanDob,
                    gender = cleanGender,
                    village = cleanVillage,
                    address = cleanAddress,
                    pinCode = cleanPin,
                    serviceType = cleanService,
                    photographPath = photographPath ?: "attached_photo",
                    aadhaarCopyPath = aadhaarCopyPath ?: "attached_aadhaar",
                    supportingDocPath = supportingDocPath ?: "attached_support_doc",
                    cscStampPath = cscStampPath,
                    remarks = cleanRemarks,
                    status = "APPROVED",
                    rejectionReason = null,
                    partnerId = partnerId,
                    cscPartnerName = partnerName.trim(),
                    cscCentreName = cscCentreName.trim(),
                    appointmentDate = scheduleDate,
                    appointmentTime = scheduleTime,
                    qrCodeData = qrCodeContent,
                    createdAt = System.currentTimeMillis(),
                    docId = docRef.id,
                    partnerUid = uid
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun approveAppointment(
        appointment: Appointment,
        selectedDate: String,
        selectedTime: String,
        cscCentreName: String,
        cscPartnerName: String,
        sameDayApprovedCount: Int
    ): Result<Unit> {
        val docId = appointment.docId
        val path = "$APPOINTMENTS_COLLECTION/$docId"
        return try {
            requireUserId()
            require(docId.isNotBlank()) { "Appointment document ID missing" }
            val year = Calendar.getInstance().get(Calendar.YEAR)
            val suffix = String.format(Locale.US, "%04d", kotlin.math.abs(docId.hashCode()) % 10000)
            val generatedAppId = appointment.appointmentId.ifBlank { "ASK-$year-$suffix" }
            val generatedToken = appointment.tokenNumber.ifBlank {
                "T-${String.format(Locale.US, "%03d", sameDayApprovedCount + 1)}"
            }
            val displayCsc = cscCentreName.ifBlank { cscPartnerName.ifBlank { appointment.partnerId } }
            val qrCodeContent = "$generatedAppId|$generatedToken|${appointment.customerName}|${appointment.serviceType}|$selectedDate|$selectedTime|$displayCsc"

            db.collection(APPOINTMENTS_COLLECTION).document(docId).update(
                mapOf(
                    "status" to "APPROVED",
                    "appointmentId" to generatedAppId,
                    "tokenNumber" to generatedToken,
                    "appointmentDate" to selectedDate.trim().take(30),
                    "appointmentTime" to selectedTime.trim().take(30),
                    "cscPartnerName" to cscPartnerName.take(100),
                    "cscCentreName" to cscCentreName.take(120),
                    "qrCodeData" to qrCodeContent.take(500),
                    "rejectionReason" to FieldValue.delete(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun rejectAppointment(docId: String, reason: String): Result<Unit> {
        val path = "$APPOINTMENTS_COLLECTION/$docId"
        return try {
            requireUserId()
            require(docId.isNotBlank()) { "Appointment document ID missing" }
            val cleanReason = reason.trim().ifEmpty { "Documents incomplete or invalid" }.take(300)
            db.collection(APPOINTMENTS_COLLECTION).document(docId).update(
                mapOf(
                    "status" to "REJECTED",
                    "rejectionReason" to cleanReason,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun rescheduleAppointment(docId: String, date: String, time: String): Result<Unit> {
        val path = "$APPOINTMENTS_COLLECTION/$docId"
        return try {
            requireUserId()
            require(docId.isNotBlank()) { "Appointment document ID missing" }
            db.collection(APPOINTMENTS_COLLECTION).document(docId).update(
                mapOf(
                    "appointmentDate" to date.trim().take(30),
                    "appointmentTime" to time.trim().take(30),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteAppointment(docId: String): Result<Unit> {
        val path = "$APPOINTMENTS_COLLECTION/$docId"
        return try {
            requireUserId()
            require(docId.isNotBlank()) { "Appointment document ID missing" }
            db.collection(APPOINTMENTS_COLLECTION).document(docId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    // === Commission Payments (Admin Only Write) ===

    suspend fun recordCommissionPayment(
        partnerUid: String,
        partnerId: String,
        amount: Double,
        referenceId: String?,
        remarks: String?
    ): Result<Unit> {
        var path = PAYMENTS_COLLECTION
        return try {
            requireUserId()
            require(amount > 0.0 && amount <= 1_000_000.0) { "Amount must be between 1 and 1,000,000" }
            val upperPartnerId = partnerId.trim().uppercase()
            val cleanRef = referenceId?.trim()?.takeIf { it.isNotEmpty() }
                ?: "TXN${System.currentTimeMillis().toString().takeLast(6)}"
            val cleanRemarks = remarks?.trim()?.takeIf { it.isNotEmpty() } ?: "Commission Paid"

            val docRef = db.collection(PAYMENTS_COLLECTION).document()
            path = docRef.path

            val payload = mapOf(
                "partnerUid" to partnerUid.trim(),
                "partnerId" to upperPartnerId,
                "amount" to amount,
                "referenceId" to cleanRef.take(80),
                "remarks" to cleanRemarks.take(300),
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    fun defaultTomorrowDate(): String {
        val sdf = SimpleDateFormat("dd-MM-yyyy", Locale.getDefault())
        val calendar = Calendar.getInstance()
        calendar.add(Calendar.DAY_OF_YEAR, 1)
        return sdf.format(calendar.time)
    }
}

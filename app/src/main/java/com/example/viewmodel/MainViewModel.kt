package com.example.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.Appointment
import com.example.data.CloudAskRepository
import com.example.data.CommissionPayment
import com.example.data.CscPartner
import com.example.notifications.NotificationHelper
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class NotificationAlert(
    val channelId: String,
    val title: String,
    val message: String,
    val notificationId: Int
)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(
    private val cloudRepo: CloudAskRepository,
    private val currentUserId: String
) : ViewModel() {

    private val _currentRole = MutableStateFlow<String?>(null) // "ADMIN", "PARTNER", null
    val currentRole: StateFlow<String?> = _currentRole.asStateFlow()

    private val _currentPartnerId = MutableStateFlow<String?>(null)
    val currentPartnerId: StateFlow<String?> = _currentPartnerId.asStateFlow()

    private val _currentPartnerName = MutableStateFlow<String?>(null)
    val currentPartnerName: StateFlow<String?> = _currentPartnerName.asStateFlow()

    private val _currentPartnerCscName = MutableStateFlow<String?>(null)
    val currentPartnerCscName: StateFlow<String?> = _currentPartnerCscName.asStateFlow()

    private val _loginError = MutableStateFlow<String?>(null)
    val loginError: StateFlow<String?> = _loginError.asStateFlow()

    private val _isAuthLoading = MutableStateFlow(false)
    val isAuthLoading: StateFlow<Boolean> = _isAuthLoading.asStateFlow()

    private val _syncError = MutableStateFlow<String?>(null)
    val syncError: StateFlow<String?> = _syncError.asStateFlow()

    // === Live Settings ===
    private val _commissionAmount = MutableStateFlow(100.0)
    val commissionAmount: StateFlow<Double> = _commissionAmount.asStateFlow()

    private val _centreName = MutableStateFlow("ASK Aadhaar Seva Kendra")
    val centreName: StateFlow<String> = _centreName.asStateFlow()

    private val _centreAddress = MutableStateFlow("")
    val centreAddress: StateFlow<String> = _centreAddress.asStateFlow()

    private val _centrePhone = MutableStateFlow("")
    val centrePhone: StateFlow<String> = _centrePhone.asStateFlow()

    private val _centreEmail = MutableStateFlow("")
    val centreEmail: StateFlow<String> = _centreEmail.asStateFlow()

    // === Filter properties ===
    private val _appointmentSearchQuery = MutableStateFlow("")
    val appointmentSearchQuery: StateFlow<String> = _appointmentSearchQuery.asStateFlow()

    private val _selectedStatusFilter = MutableStateFlow("ALL")
    val selectedStatusFilter: StateFlow<String> = _selectedStatusFilter.asStateFlow()

    // === Real-time notifications ===
    private val _notificationAlerts = MutableSharedFlow<NotificationAlert>(extraBufferCapacity = 16)
    val notificationAlerts: SharedFlow<NotificationAlert> = _notificationAlerts.asSharedFlow()

    private var hasAppointmentBaseline = false
    private val knownAppointmentSnapshots = mutableMapOf<String, Pair<String, String>>() // docId -> (status, date|time)

    val isAdminAccount: Boolean
        get() = cloudRepo.isBootstrappedAdmin()

    private fun <T> Flow<List<T>>.catchFirestoreList(label: String): Flow<List<T>> =
        catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing $label", rootError)
            _syncError.value = rootError.localizedMessage ?: "Failed to sync $label"
            emit(emptyList())
        }

    // Partners linked to this Google account (used for 1-tap partner resume on LoginScreen)
    val linkedPartners: StateFlow<List<CscPartner>> = cloudRepo.observeMyPartners(currentUserId)
        .catchFirestoreList("linked partners")
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), emptyList())

    // Active role-scoped streams
    val partners: StateFlow<List<CscPartner>> = _currentRole
        .flatMapLatest { role ->
            when (role) {
                "ADMIN" -> cloudRepo.observeAllPartners().catchFirestoreList("partners")
                "PARTNER" -> cloudRepo.observeMyPartners(currentUserId).catchFirestoreList("my partner")
                else -> flowOf(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), emptyList())

    val appointments: StateFlow<List<Appointment>> = _currentRole
        .flatMapLatest { role ->
            when (role) {
                "ADMIN" -> cloudRepo.observeAllAppointments().catchFirestoreList("appointments")
                "PARTNER" -> cloudRepo.observePartnerAppointments(currentUserId).catchFirestoreList("partner appointments")
                else -> flowOf(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), emptyList())

    val payments: StateFlow<List<CommissionPayment>> = _currentRole
        .flatMapLatest { role ->
            when (role) {
                "ADMIN" -> cloudRepo.observeAllPayments().catchFirestoreList("payments")
                "PARTNER" -> cloudRepo.observePartnerPayments(currentUserId).catchFirestoreList("partner payments")
                else -> flowOf(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), emptyList())

    init {
        observeGlobalSettings()
        observeAppointmentChangesForNotifications()
    }

    private fun observeGlobalSettings() {
        viewModelScope.launch {
            cloudRepo.observeAppSettings()
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    Log.w(TAG, "Error observing app settings", firestoreError ?: error)
                }
                .collect { settings ->
                    if (settings != null) {
                        _commissionAmount.value = settings.commissionAmount
                        _centreName.value = settings.centreName
                        _centreAddress.value = settings.centreAddress
                        _centrePhone.value = settings.centrePhone
                        _centreEmail.value = settings.centreEmail
                    }
                }
        }
    }

    private fun observeAppointmentChangesForNotifications() {
        viewModelScope.launch {
            appointments.collect { list ->
                val role = _currentRole.value
                if (role == null) {
                    hasAppointmentBaseline = false
                    knownAppointmentSnapshots.clear()
                    return@collect
                }
                if (!hasAppointmentBaseline) {
                    list.forEach { app ->
                        if (app.docId.isNotBlank()) {
                            knownAppointmentSnapshots[app.docId] = app.status to "${app.appointmentDate}|${app.appointmentTime}"
                        }
                    }
                    hasAppointmentBaseline = true
                    return@collect
                }

                list.forEach { app ->
                    val key = app.docId.ifBlank { return@forEach }
                    val prev = knownAppointmentSnapshots[key]
                    val currentSlot = "${app.appointmentDate}|${app.appointmentTime}"

                    if (prev == null) {
                        knownAppointmentSnapshots[key] = app.status to currentSlot
                        if (role == "ADMIN") {
                            val cscLabel = app.cscCentreName.ifBlank { app.cscPartnerName.ifBlank { app.partnerId } }
                            _notificationAlerts.tryEmit(
                                NotificationAlert(
                                    channelId = NotificationHelper.CHANNEL_ADMIN_ALERTS,
                                    title = "New CSC Appointment (${app.status})",
                                    message = "${app.customerName} (${app.serviceType}) via $cscLabel • Token ${app.tokenNumber.ifBlank { "Pending" }}",
                                    notificationId = key.hashCode()
                                )
                            )
                        }
                    } else if (prev.first != app.status || prev.second != currentSlot) {
                        knownAppointmentSnapshots[key] = app.status to currentSlot
                        if (role == "PARTNER") {
                            val statusTitle = when (app.status) {
                                "APPROVED" -> if (prev.first == "APPROVED") "Appointment Rescheduled" else "Appointment Approved!"
                                "REJECTED" -> "Appointment Rejected"
                                else -> "Appointment Status Updated"
                            }
                            val detailMsg = when (app.status) {
                                "APPROVED" -> "${app.customerName} • ${app.appointmentId} (${app.tokenNumber}) on ${app.appointmentDate} at ${app.appointmentTime}"
                                "REJECTED" -> "${app.customerName}: ${app.rejectionReason ?: "Check details"}"
                                else -> "${app.customerName} status is now ${app.status}"
                            }
                            _notificationAlerts.tryEmit(
                                NotificationAlert(
                                    channelId = NotificationHelper.CHANNEL_PARTNER_ALERTS,
                                    title = statusTitle,
                                    message = detailMsg,
                                    notificationId = key.hashCode()
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    fun clearSyncError() {
        _syncError.value = null
    }

    fun clearLoginError() {
        _loginError.value = null
    }

    // === Portal Role Authentication ===

    fun loginAdmin(username: String, pword: String): Boolean {
        _loginError.value = null
        if (!cloudRepo.isBootstrappedAdmin()) {
            _loginError.value = "Admin cloud access requires signing in with authorized Admin Google account (${CloudAskRepository.BOOTSTRAP_ADMIN_EMAIL})."
            return false
        }
        return if (username.trim().lowercase() == "admin" && pword == "admin123") {
            resetBaseline()
            _currentRole.value = "ADMIN"
            _currentPartnerId.value = null
            _currentPartnerName.value = "Admin ASK Centre"
            _currentPartnerCscName.value = null
            true
        } else {
            _loginError.value = "Invalid Admin Username or Password"
            false
        }
    }

    fun loginAdminDirect(): Boolean {
        _loginError.value = null
        if (!cloudRepo.isBootstrappedAdmin()) {
            _loginError.value = "Only verified ${CloudAskRepository.BOOTSTRAP_ADMIN_EMAIL} can enter Admin Portal."
            return false
        }
        resetBaseline()
        _currentRole.value = "ADMIN"
        _currentPartnerId.value = null
        _currentPartnerName.value = "Admin ASK Centre"
        _currentPartnerCscName.value = null
        return true
    }

    fun loginPartner(partnerId: String, pword: String) {
        viewModelScope.launch {
            _loginError.value = null
            _isAuthLoading.value = true
            val result = cloudRepo.authenticateAndClaimPartner(partnerId, pword)
            _isAuthLoading.value = false
            result.onSuccess { partner ->
                resetBaseline()
                _currentRole.value = "PARTNER"
                _currentPartnerId.value = partner.partnerId
                _currentPartnerName.value = partner.name
                _currentPartnerCscName.value = partner.cscName
            }.onFailure { err ->
                _loginError.value = err.localizedMessage ?: "CSC Partner login failed"
            }
        }
    }

    fun resumeLinkedPartner(partner: CscPartner) {
        _loginError.value = null
        if (!partner.isActive) {
            _loginError.value = "Your CSC Partner account has been Suspended/Deactivated. Contact Admin."
            return
        }
        resetBaseline()
        _currentRole.value = "PARTNER"
        _currentPartnerId.value = partner.partnerId
        _currentPartnerName.value = partner.name
        _currentPartnerCscName.value = partner.cscName
    }

    fun logout() {
        resetBaseline()
        _currentRole.value = null
        _currentPartnerId.value = null
        _currentPartnerName.value = null
        _currentPartnerCscName.value = null
        _loginError.value = null
    }

    private fun resetBaseline() {
        hasAppointmentBaseline = false
        knownAppointmentSnapshots.clear()
    }

    // === CSC Partner Management ===

    fun createCscPartner(
        partnerId: String,
        name: String,
        cscName: String = "",
        pword: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            val result = cloudRepo.createCscPartner(partnerId, name, cscName, pword)
            result.onSuccess { onSuccess() }
                .onFailure { onError(it.localizedMessage ?: "Failed to create CSC partner") }
        }
    }

    fun updateCscPartnerDetails(
        partnerId: String,
        name: String,
        cscName: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            val result = cloudRepo.updateCscPartnerDetails(partnerId, name, cscName)
            result.onSuccess {
                if (_currentPartnerId.value == partnerId) {
                    _currentPartnerName.value = name.trim()
                    _currentPartnerCscName.value = cscName.trim()
                }
                onSuccess()
            }.onFailure {
                onError(it.localizedMessage ?: "Failed to update CSC partner")
            }
        }
    }

    fun deletePartner(partnerId: String) {
        viewModelScope.launch {
            cloudRepo.deletePartner(partnerId).onFailure {
                _syncError.value = it.localizedMessage ?: "Failed to delete partner"
            }
        }
    }

    fun togglePartnerStatus(partnerId: String) {
        viewModelScope.launch {
            val partner = partners.value.find { it.partnerId == partnerId } ?: return@launch
            cloudRepo.setPartnerActive(partnerId, !partner.isActive).onFailure {
                _syncError.value = it.localizedMessage ?: "Failed to update partner status"
            }
        }
    }

    fun resetPartnerPassword(
        partnerId: String,
        newPword: String,
        unlinkDevice: Boolean = false,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            cloudRepo.resetPartnerPassword(partnerId, newPword, unlinkDevice)
                .onSuccess { onSuccess() }
                .onFailure { _syncError.value = it.localizedMessage ?: "Failed to reset password" }
        }
    }

    fun unlinkPartnerDevice(partnerId: String) {
        viewModelScope.launch {
            cloudRepo.unlinkPartnerDevice(partnerId).onFailure {
                _syncError.value = it.localizedMessage ?: "Failed to unlink partner Google account"
            }
        }
    }

    // === Appointment Management (Instant Auto-Approve on Submission) ===

    fun createAppointment(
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
        preferredDate: String = "",
        preferredTime: String = "",
        onSuccess: (Appointment) -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            val partnerId = _currentPartnerId.value
            if (partnerId == null) {
                onError("No logged-in partner session")
                return@launch
            }
            val partner = partners.value.find { it.partnerId == partnerId }
            val resolvedPartnerName = partner?.name?.takeIf { it.isNotBlank() } ?: (_currentPartnerName.value ?: "")
            val resolvedCscName = partner?.cscName?.takeIf { it.isNotBlank() } ?: (_currentPartnerCscName.value ?: "")

            val targetDate = preferredDate.trim().ifBlank { cloudRepo.defaultTomorrowDate() }
            val targetTime = preferredTime.trim().ifBlank { "10:30 AM" }
            val sameDayApprovedCount = appointments.value.count {
                it.status == "APPROVED" && it.appointmentDate == targetDate
            }

            val result = cloudRepo.createAutoApprovedAppointment(
                partnerId = partnerId,
                partnerName = resolvedPartnerName,
                cscCentreName = resolvedCscName,
                customerName = customerName,
                mobileNumber = mobileNumber,
                aadhaarNumber = aadhaarNumber,
                fatherHusbandName = fatherHusbandName,
                dob = dob,
                gender = gender,
                village = village,
                address = address,
                pinCode = pinCode,
                serviceType = serviceType,
                photographPath = photographPath,
                aadhaarCopyPath = aadhaarCopyPath,
                supportingDocPath = supportingDocPath,
                cscStampPath = cscStampPath,
                remarks = remarks,
                existingApprovedCountForDate = sameDayApprovedCount,
                scheduleDate = targetDate,
                scheduleTime = targetTime
            )

            result.onSuccess { createdApp ->
                knownAppointmentSnapshots[createdApp.docId] =
                    createdApp.status to "${createdApp.appointmentDate}|${createdApp.appointmentTime}"
                _notificationAlerts.tryEmit(
                    NotificationAlert(
                        channelId = NotificationHelper.CHANNEL_PARTNER_ALERTS,
                        title = "Appointment Auto-Approved!",
                        message = "Slip ready: ${createdApp.appointmentId} (${createdApp.tokenNumber}) for ${createdApp.customerName}",
                        notificationId = createdApp.docId.hashCode()
                    )
                )
                onSuccess(createdApp)
            }.onFailure { err ->
                onError(err.localizedMessage ?: "Failed to submit appointment")
            }
        }
    }

    fun approveAppointment(appointmentDocId: String, selectedDate: String, selectedTime: String) {
        viewModelScope.launch {
            val app = appointments.value.find { it.docId == appointmentDocId } ?: return@launch
            val partner = partners.value.find { it.partnerId == app.partnerId }
            val cscCentre = partner?.cscName?.takeIf { it.isNotBlank() } ?: app.cscCentreName
            val cscPartner = partner?.name?.takeIf { it.isNotBlank() } ?: app.cscPartnerName
            val sameDayApproved = appointments.value.count {
                it.status == "APPROVED" && it.appointmentDate == selectedDate
            }
            cloudRepo.approveAppointment(
                appointment = app,
                selectedDate = selectedDate,
                selectedTime = selectedTime,
                cscCentreName = cscCentre,
                cscPartnerName = cscPartner,
                sameDayApprovedCount = sameDayApproved
            ).onFailure {
                _syncError.value = it.localizedMessage ?: "Failed to approve appointment"
            }
        }
    }

    fun rejectAppointment(appointmentDocId: String, reason: String) {
        viewModelScope.launch {
            cloudRepo.rejectAppointment(appointmentDocId, reason).onFailure {
                _syncError.value = it.localizedMessage ?: "Failed to reject appointment"
            }
        }
    }

    fun rescheduleAppointment(appointmentDocId: String, date: String, time: String) {
        viewModelScope.launch {
            cloudRepo.rescheduleAppointment(appointmentDocId, date, time).onFailure {
                _syncError.value = it.localizedMessage ?: "Failed to reschedule appointment"
            }
        }
    }

    fun deleteAppointment(appointmentDocId: String) {
        viewModelScope.launch {
            cloudRepo.deleteAppointment(appointmentDocId).onFailure {
                _syncError.value = it.localizedMessage ?: "Failed to delete appointment"
            }
        }
    }

    // === Commission Operations ===

    fun payCommission(partnerId: String, amount: Double, referenceId: String?, remarks: String?) {
        viewModelScope.launch {
            val partner = partners.value.find { it.partnerId == partnerId }
            val partnerUid = partner?.ownerUid ?: ""
            cloudRepo.recordCommissionPayment(
                partnerUid = partnerUid,
                partnerId = partnerId,
                amount = amount,
                referenceId = referenceId,
                remarks = remarks
            ).onFailure {
                _syncError.value = it.localizedMessage ?: "Failed to record commission payment"
            }
        }
    }

    fun updateApplicationSettings(
        commission: Double,
        name: String,
        address: String,
        phone: String,
        email: String
    ) {
        viewModelScope.launch {
            cloudRepo.saveAppSettings(commission, name, address, phone, email).onFailure {
                _syncError.value = it.localizedMessage ?: "Failed to save settings"
            }
        }
    }

    // === Filter & Helper Methods ===

    fun updateSearchQuery(query: String) {
        _appointmentSearchQuery.value = query
    }

    fun updateStatusFilter(filter: String) {
        _selectedStatusFilter.value = filter
    }

    fun getPartnerCommissionStats(pId: String): PartnerCommissionStats {
        val partnerApps = appointments.value.filter { it.partnerId == pId && it.status == "APPROVED" }
        val rate = commissionAmount.value
        val totalEarned = partnerApps.size * rate

        val totalPaid = payments.value.filter { it.partnerId == pId }.sumOf { it.amount }
        val balanceDue = totalEarned - totalPaid

        return PartnerCommissionStats(
            totalAppointments = partnerApps.size,
            totalEarned = totalEarned,
            totalPaid = totalPaid,
            balanceDue = balanceDue,
            lastPaidDate = payments.value.filter { it.partnerId == pId }.maxOfOrNull { it.paymentDate }
        )
    }

    fun getDailyReport(): List<ReportRow> {
        val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        val grouped = appointments.value.groupBy { dateFormat.format(Date(it.createdAt)) }
        return grouped.map { (date, list) ->
            ReportRow(
                timeframe = date,
                total = list.size,
                approved = list.count { it.status == "APPROVED" },
                rejected = list.count { it.status == "REJECTED" },
                pending = list.count { it.status == "PENDING" },
                commission = list.count { it.status == "APPROVED" } * commissionAmount.value
            )
        }.sortedByDescending { it.timeframe }
    }

    fun getMonthlyReport(): List<ReportRow> {
        val monthFormat = SimpleDateFormat("yyyy-MM", Locale.getDefault())
        val grouped = appointments.value.groupBy { monthFormat.format(Date(it.createdAt)) }
        return grouped.map { (month, list) ->
            ReportRow(
                timeframe = month,
                total = list.size,
                approved = list.count { it.status == "APPROVED" },
                rejected = list.count { it.status == "REJECTED" },
                pending = list.count { it.status == "PENDING" },
                commission = list.count { it.status == "APPROVED" } * commissionAmount.value
            )
        }.sortedByDescending { it.timeframe }
    }

    private companion object {
        const val TAG = "MainViewModel"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}

data class PartnerCommissionStats(
    val totalAppointments: Int,
    val totalEarned: Double,
    val totalPaid: Double,
    val balanceDue: Double,
    val lastPaidDate: Long?
)

data class ReportRow(
    val timeframe: String,
    val total: Int,
    val approved: Int,
    val rejected: Int,
    val pending: Int,
    val commission: Double
)

package com.example.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.data.Appointment
import com.example.data.AskRepository
import com.example.data.CommissionPayment
import com.example.data.CscPartner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = AskRepository(AppDatabase.getDatabase(application).askDao())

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

    private var adminUsernameSetting = "admin"
    private var adminPasswordSetting = "admin123"

    // === Filter properties ===
    private val _appointmentSearchQuery = MutableStateFlow("")
    val appointmentSearchQuery: StateFlow<String> = _appointmentSearchQuery.asStateFlow()

    private val _selectedStatusFilter = MutableStateFlow("ALL")
    val selectedStatusFilter: StateFlow<String> = _selectedStatusFilter.asStateFlow()

    // === Database Flows ===
    val partners: StateFlow<List<CscPartner>> = repository.allPartners
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val appointments: StateFlow<List<Appointment>> = repository.allAppointments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val payments: StateFlow<List<CommissionPayment>> = repository.allPayments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        loadSettings()
    }

    private fun loadSettings() {
        viewModelScope.launch {
            repository.getSetting("commission_amount")?.toDoubleOrNull()?.let {
                _commissionAmount.value = it
            }
            repository.getSetting("centre_name")?.takeIf { it.isNotBlank() }?.let {
                _centreName.value = it
            }
            repository.getSetting("centre_address")?.let {
                _centreAddress.value = it
            }
            repository.getSetting("centre_phone")?.let {
                _centrePhone.value = it
            }
            repository.getSetting("centre_email")?.let {
                _centreEmail.value = it
            }
            repository.getSetting("admin_username")?.takeIf { it.isNotBlank() }?.let {
                adminUsernameSetting = it
            }
            repository.getSetting("admin_password")?.takeIf { it.isNotBlank() }?.let {
                adminPasswordSetting = it
            }
        }
    }

    fun clearLoginError() {
        _loginError.value = null
    }

    // === Authentication ===

    fun loginAdmin(username: String, pword: String): Boolean {
        _loginError.value = null
        val expectedUser = adminUsernameSetting.ifBlank { "admin" }
        val expectedPass = adminPasswordSetting.ifBlank { "admin123" }
        return if (username.trim().equals(expectedUser, ignoreCase = true) && pword == expectedPass) {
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

    fun loginPartner(partnerId: String, pword: String) {
        viewModelScope.launch {
            _loginError.value = null
            val cleanId = partnerId.trim()
            if (cleanId.isBlank() || pword.isBlank()) {
                _loginError.value = "Enter both CSC Partner ID and Password"
                return@launch
            }
            val partner = repository.getPartnerById(cleanId)
            if (partner == null) {
                _loginError.value = "CSC Partner ID not found"
                return@launch
            }
            if (!partner.isActive) {
                _loginError.value = "Your CSC Partner account has been Suspended/Deactivated. Contact Admin."
                return@launch
            }
            if (partner.password != pword) {
                _loginError.value = "Incorrect password for $cleanId"
                return@launch
            }
            _currentRole.value = "PARTNER"
            _currentPartnerId.value = partner.partnerId
            _currentPartnerName.value = partner.name
            _currentPartnerCscName.value = partner.cscName
        }
    }

    fun logout() {
        _currentRole.value = null
        _currentPartnerId.value = null
        _currentPartnerName.value = null
        _currentPartnerCscName.value = null
        _loginError.value = null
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
            val cleanId = partnerId.trim()
            val cleanName = name.trim()
            val cleanCsc = cscName.trim()
            val cleanPass = pword.trim()
            if (cleanId.isBlank() || cleanName.isBlank() || cleanPass.isBlank()) {
                onError("Partner ID, Name, and Password are required")
                return@launch
            }
            val existing = repository.getPartnerById(cleanId)
            if (existing != null) {
                onError("Partner ID '$cleanId' already exists")
                return@launch
            }
            repository.insertPartner(
                CscPartner(
                    partnerId = cleanId,
                    name = cleanName,
                    cscName = cleanCsc,
                    password = cleanPass,
                    isActive = true
                )
            )
            onSuccess()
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
            val cleanName = name.trim()
            val cleanCsc = cscName.trim()
            if (cleanName.isBlank()) {
                onError("Partner Name is required")
                return@launch
            }
            val existing = repository.getPartnerById(partnerId)
            if (existing == null) {
                onError("Partner not found")
                return@launch
            }
            repository.updatePartner(existing.copy(name = cleanName, cscName = cleanCsc))
            if (_currentPartnerId.value == partnerId) {
                _currentPartnerName.value = cleanName
                _currentPartnerCscName.value = cleanCsc
            }
            onSuccess()
        }
    }

    fun deletePartner(partnerId: String) {
        viewModelScope.launch {
            repository.deletePartner(partnerId)
        }
    }

    fun togglePartnerStatus(partnerId: String) {
        viewModelScope.launch {
            val existing = repository.getPartnerById(partnerId) ?: return@launch
            repository.updatePartner(existing.copy(isActive = !existing.isActive))
        }
    }

    fun resetPartnerPassword(
        partnerId: String,
        newPword: String,
        onSuccess: () -> Unit
    ) {
        viewModelScope.launch {
            val cleanPass = newPword.trim()
            if (cleanPass.isBlank()) return@launch
            val existing = repository.getPartnerById(partnerId) ?: return@launch
            repository.updatePartner(existing.copy(password = cleanPass))
            onSuccess()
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
            if (customerName.isBlank()) {
                onError("Customer Name is required")
                return@launch
            }
            if (mobileNumber.trim().length != 10) {
                onError("Valid 10-digit Mobile Number is required")
                return@launch
            }
            if (aadhaarNumber.trim().length != 12) {
                onError("Valid 12-digit Aadhaar Number is required")
                return@launch
            }
            if (fatherHusbandName.isBlank() || dob.isBlank() || village.isBlank() || address.isBlank()) {
                onError("Please fill all required demographic fields")
                return@launch
            }
            if (pinCode.trim().length != 6) {
                onError("Valid 6-digit PIN Code is required")
                return@launch
            }
            if (cscStampPath == null) {
                onError("Mandatory CSC Stamp Document upload is missing")
                return@launch
            }

            val partner = repository.getPartnerById(partnerId)
            val resolvedPartnerName = partner?.name?.takeIf { it.isNotBlank() } ?: (_currentPartnerName.value ?: "")
            val resolvedCscName = partner?.cscName?.takeIf { it.isNotBlank() } ?: (_currentPartnerCscName.value ?: "")

            val scheduleDate = preferredDate.trim().ifBlank { defaultTomorrowDate() }
            val scheduleTime = preferredTime.trim().ifBlank { "10:30 AM" }
            val maskedAadhaar = "XXXX-XXXX-${aadhaarNumber.trim().takeLast(4)}"

            val sameDayApprovedCount = appointments.value.count {
                it.status == "APPROVED" && it.appointmentDate == scheduleDate
            }

            val draft = Appointment(
                appointmentId = "",
                tokenNumber = "",
                customerName = customerName.trim(),
                mobileNumber = mobileNumber.trim(),
                aadhaarMasked = maskedAadhaar,
                fatherHusbandName = fatherHusbandName.trim(),
                dob = dob.trim(),
                gender = gender.trim(),
                village = village.trim(),
                address = address.trim(),
                pinCode = pinCode.trim(),
                serviceType = serviceType,
                photographPath = photographPath,
                aadhaarCopyPath = aadhaarCopyPath,
                supportingDocPath = supportingDocPath,
                cscStampPath = cscStampPath,
                remarks = remarks?.trim()?.takeIf { it.isNotBlank() },
                status = "APPROVED",
                partnerId = partnerId,
                cscPartnerName = resolvedPartnerName,
                cscCentreName = resolvedCscName,
                appointmentDate = scheduleDate,
                appointmentTime = scheduleTime
            )

            val insertedId = repository.insertAppointment(draft).toInt()
            val year = Calendar.getInstance().get(Calendar.YEAR)
            val generatedAppointmentId = "ASK-$year-${insertedId.toString().padStart(4, '0')}"
            val generatedToken = "T-${(sameDayApprovedCount + 1).toString().padStart(3, '0')}"
            val cscCentreLabel = resolvedCscName.ifBlank { resolvedPartnerName }
            val qrPayload = "$generatedAppointmentId|$generatedToken|${customerName.trim()}|$serviceType|$scheduleDate|$scheduleTime|$cscCentreLabel"

            val autoApprovedApp = draft.copy(
                id = insertedId,
                appointmentId = generatedAppointmentId,
                tokenNumber = generatedToken,
                qrCodeData = qrPayload
            )
            repository.updateAppointment(autoApprovedApp)
            onSuccess(autoApprovedApp)
        }
    }

    fun approveAppointment(appointmentId: Int, selectedDate: String, selectedTime: String) {
        viewModelScope.launch {
            val app = repository.getAppointmentById(appointmentId) ?: return@launch
            val partner = repository.getPartnerById(app.partnerId)
            val cscCentre = partner?.cscName?.takeIf { it.isNotBlank() } ?: app.cscCentreName
            val cscPartner = partner?.name?.takeIf { it.isNotBlank() } ?: app.cscPartnerName

            val year = Calendar.getInstance().get(Calendar.YEAR)
            val finalAppointmentId = app.appointmentId.ifBlank {
                "ASK-$year-${app.id.toString().padStart(4, '0')}"
            }
            val sameDayApproved = appointments.value.count {
                it.status == "APPROVED" && it.appointmentDate == selectedDate
            }
            val finalToken = app.tokenNumber.ifBlank {
                "T-${(sameDayApproved + 1).toString().padStart(3, '0')}"
            }
            val cscCentreLabel = cscCentre.ifBlank { cscPartner }
            val qrPayload = "$finalAppointmentId|$finalToken|${app.customerName}|${app.serviceType}|$selectedDate|$selectedTime|$cscCentreLabel"

            repository.updateAppointment(
                app.copy(
                    status = "APPROVED",
                    appointmentId = finalAppointmentId,
                    tokenNumber = finalToken,
                    appointmentDate = selectedDate,
                    appointmentTime = selectedTime,
                    cscCentreName = cscCentre,
                    cscPartnerName = cscPartner,
                    qrCodeData = qrPayload,
                    rejectionReason = null
                )
            )
        }
    }

    fun rejectAppointment(appointmentId: Int, reason: String) {
        viewModelScope.launch {
            val app = repository.getAppointmentById(appointmentId) ?: return@launch
            repository.updateAppointment(
                app.copy(
                    status = "REJECTED",
                    rejectionReason = reason.trim().ifBlank { "Rejected by Admin" }
                )
            )
        }
    }

    fun rescheduleAppointment(appointmentId: Int, date: String, time: String) {
        viewModelScope.launch {
            val app = repository.getAppointmentById(appointmentId) ?: return@launch
            val cscCentreLabel = app.cscCentreName.ifBlank { app.cscPartnerName }
            val updatedQr = "${app.appointmentId}|${app.tokenNumber}|${app.customerName}|${app.serviceType}|$date|$time|$cscCentreLabel"
            repository.updateAppointment(
                app.copy(
                    appointmentDate = date,
                    appointmentTime = time,
                    qrCodeData = updatedQr
                )
            )
        }
    }

    fun deleteAppointment(appointmentId: Int) {
        viewModelScope.launch {
            repository.deleteAppointmentById(appointmentId)
        }
    }

    // === Commission Operations ===

    fun payCommission(partnerId: String, amount: Double, referenceId: String?, remarks: String?) {
        viewModelScope.launch {
            repository.insertPayment(
                CommissionPayment(
                    partnerId = partnerId,
                    amount = amount,
                    referenceId = referenceId?.trim()?.takeIf { it.isNotBlank() },
                    remarks = remarks?.trim()?.takeIf { it.isNotBlank() }
                )
            )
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
            repository.saveSetting("commission_amount", commission.toString())
            repository.saveSetting("centre_name", name.trim())
            repository.saveSetting("centre_address", address.trim())
            repository.saveSetting("centre_phone", phone.trim())
            repository.saveSetting("centre_email", email.trim())

            _commissionAmount.value = commission
            _centreName.value = name.trim()
            _centreAddress.value = address.trim()
            _centrePhone.value = phone.trim()
            _centreEmail.value = email.trim()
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

    private fun defaultTomorrowDate(): String {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, 1)
        return SimpleDateFormat("dd-MM-yyyy", Locale.getDefault()).format(cal.time)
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

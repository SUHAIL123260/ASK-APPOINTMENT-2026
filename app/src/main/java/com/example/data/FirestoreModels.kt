package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class FirestoreAppSettings(
    @DocumentId val docId: String = "",
    val centreName: String = "ASK Aadhaar Seva Kendra",
    val centreAddress: String = "",
    val centrePhone: String = "",
    val centreEmail: String = "",
    val commissionAmount: Double = 100.0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FirestoreCscPartner(
    @DocumentId val docId: String = "",
    val partnerId: String = "",
    val name: String = "",
    val cscName: String = "",
    val password: String = "",
    val active: Boolean = true,
    val ownerUid: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toDomain(): CscPartner = CscPartner(
        id = partnerId.hashCode(),
        partnerId = partnerId,
        name = name,
        cscName = cscName,
        password = password,
        isActive = active,
        createdAt = (createdAt ?: updatedAt ?: Timestamp.now()).toDate().time,
        ownerUid = ownerUid
    )
}

@Keep
@IgnoreExtraProperties
data class FirestoreAppointment(
    @DocumentId val docId: String = "",
    val partnerUid: String = "",
    val partnerId: String = "",
    val cscPartnerName: String = "",
    val cscCentreName: String = "",
    val appointmentId: String = "",
    val tokenNumber: String = "",
    val customerName: String = "",
    val mobileNumber: String = "",
    val aadhaarMasked: String = "",
    val fatherHusbandName: String = "",
    val dob: String = "",
    val gender: String = "",
    val village: String = "",
    val address: String = "",
    val pinCode: String = "",
    val serviceType: String = "",
    val photographPath: String? = null,
    val aadhaarCopyPath: String? = null,
    val supportingDocPath: String? = null,
    val cscStampPath: String? = null,
    val remarks: String? = null,
    val status: String = "APPROVED",
    val rejectionReason: String? = null,
    val appointmentDate: String = "",
    val appointmentTime: String = "",
    val qrCodeData: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toDomain(): Appointment {
        val safeStatus = when (status.uppercase()) {
            "APPROVED", "REJECTED", "PENDING" -> status.uppercase()
            else -> "PENDING"
        }
        return Appointment(
            id = docId.hashCode(),
            appointmentId = appointmentId,
            tokenNumber = tokenNumber,
            customerName = customerName,
            mobileNumber = mobileNumber,
            aadhaarMasked = aadhaarMasked,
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
            status = safeStatus,
            rejectionReason = rejectionReason,
            partnerId = partnerId,
            cscPartnerName = cscPartnerName,
            cscCentreName = cscCentreName,
            appointmentDate = appointmentDate,
            appointmentTime = appointmentTime,
            qrCodeData = qrCodeData,
            createdAt = (createdAt ?: updatedAt ?: Timestamp.now()).toDate().time,
            docId = docId,
            partnerUid = partnerUid
        )
    }
}

@Keep
@IgnoreExtraProperties
data class FirestoreCommissionPayment(
    @DocumentId val docId: String = "",
    val partnerUid: String = "",
    val partnerId: String = "",
    val amount: Double = 0.0,
    val referenceId: String? = null,
    val remarks: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toDomain(): CommissionPayment = CommissionPayment(
        id = docId.hashCode(),
        partnerId = partnerId,
        amount = amount,
        paymentDate = (createdAt ?: updatedAt ?: Timestamp.now()).toDate().time,
        referenceId = referenceId,
        remarks = remarks,
        docId = docId,
        partnerUid = partnerUid
    )
}

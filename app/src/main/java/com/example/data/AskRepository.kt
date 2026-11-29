package com.example.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AskRepository(private val dao: AskDao) {
    val allPartners: Flow<List<CscPartner>> = dao.getAllPartners()
    val allAppointments: Flow<List<Appointment>> = dao.getAllAppointments()
    val allPayments: Flow<List<CommissionPayment>> = dao.getAllPayments()

    init {
        // Run database seeding asynchronously on launch if database is empty
        CoroutineScope(Dispatchers.IO).launch {
            seedIfNeeded()
        }
    }

    fun getAppointmentsForPartner(partnerId: String): Flow<List<Appointment>> {
        return dao.getAppointmentsByPartner(partnerId)
    }

    fun getPaymentsForPartner(partnerId: String): Flow<List<CommissionPayment>> {
        return dao.getPaymentsForPartner(partnerId)
    }

    suspend fun getPartnerById(partnerId: String): CscPartner? {
        return dao.getPartnerById(partnerId)
    }

    suspend fun insertPartner(partner: CscPartner) {
        dao.insertPartner(partner)
    }

    suspend fun updatePartner(partner: CscPartner) {
        dao.updatePartner(partner)
    }

    suspend fun deletePartner(partnerId: String) {
        dao.deletePartner(partnerId)
    }

    suspend fun getAppointmentById(id: Int): Appointment? {
        return dao.getAppointmentById(id)
    }

    suspend fun insertAppointment(appointment: Appointment): Long {
        return dao.insertAppointment(appointment)
    }

    suspend fun updateAppointment(appointment: Appointment) {
        dao.updateAppointment(appointment)
    }

    suspend fun deleteAppointmentById(id: Int) {
        dao.deleteAppointmentById(id)
    }

    suspend fun insertPayment(payment: CommissionPayment) {
        dao.insertPayment(payment)
    }

    suspend fun getSetting(key: String): String? {
        return dao.getSetting(key)?.value
    }

    suspend fun saveSetting(key: String, value: String) {
        dao.insertSetting(AppSetting(key, value))
    }

    private suspend fun seedIfNeeded() {
        val seeded = dao.getSetting("seeded")
        if (seeded == null) {
            // Seed only essential default configuration (no dummy partners, appointments, or payments)
            dao.insertSetting(AppSetting("commission_amount", "100"))
            dao.insertSetting(AppSetting("admin_username", "admin"))
            dao.insertSetting(AppSetting("admin_password", "admin123"))
            dao.insertSetting(AppSetting("centre_name", "ASK Aadhaar Seva Kendra"))
            dao.insertSetting(AppSetting("centre_address", ""))
            dao.insertSetting(AppSetting("centre_phone", ""))
            dao.insertSetting(AppSetting("centre_email", ""))
            dao.insertSetting(AppSetting("seeded", "true"))
        }
    }
}

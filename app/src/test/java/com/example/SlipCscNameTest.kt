package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.example.data.Appointment
import com.example.ui.PrintableA5SlipCard
import com.example.ui.theme.MyApplicationTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SlipCscNameTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun printableSlip_displaysCscCentreAndPartnerName() {
        val sampleApp = Appointment(
            id = 1,
            appointmentId = "ASK-2026-0001",
            tokenNumber = "T-001",
            customerName = "Imran Ali",
            mobileNumber = "9876543210",
            aadhaarMasked = "XXXX-XXXX-1234",
            fatherHusbandName = "Rashid Ali",
            dob = "1992-01-10",
            gender = "Male",
            village = "Indore",
            address = "MG Road, Indore",
            pinCode = "452001",
            serviceType = "Mobile Update",
            status = "APPROVED",
            partnerId = "CSC2045",
            cscPartnerName = "Arif",
            cscCentreName = "Razvi Jan Seva Kendra",
            appointmentDate = "01-07-2026",
            appointmentTime = "10:30 AM",
            qrCodeData = "ASK-2026-0001|T-001|Imran Ali|Mobile Update|01-07-2026|10:30 AM|Razvi Jan Seva Kendra"
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                PrintableA5SlipCard(
                    app = sampleApp,
                    cscCentreName = "Razvi Jan Seva Kendra",
                    cscPartnerName = "Arif",
                    centreName = "ASK Aadhaar Seva Kendra, Indore",
                    centreAddress = "88, MG Road, Indore",
                    centrePhone = "+91 9988776655",
                    onExportPdf = {},
                    onExportExcel = {},
                    onPrint = {}
                )
            }
        }

        composeTestRule.onNodeWithText("Razvi Jan Seva Kendra").assertIsDisplayed()
        composeTestRule.onNodeWithText("Partner: Arif  •  CSC ID: CSC2045").assertIsDisplayed()
    }
}

package app.hisaab.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.ZoneId

/** Merchant names as they appear in alerts. Account numbers, refs and names are made up. */
class MerchantCleaningTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val parser = SmsParser()

    private fun merchantOf(sender: String, body: String): String? {
        val outcome = parser.parse(SmsMessage(sender, body, 1_762_500_000_000), zone)
        return (outcome as ParseOutcome.Parsed).sms.merchant
    }

    @Test fun `legal suffixes are dropped`() {
        assertEquals("Bundl Technologies", Extract.cleanMerchant("BUNDL TECHNOLOGIES PVT LTD"))
        assertEquals("Zomato", Extract.cleanMerchant("Zomato Ltd."))
        assertEquals("Acme Foods", Extract.cleanMerchant("ACME FOODS PRIVATE LIMITED"))
        assertEquals("Sharma & Sons", Extract.cleanMerchant("Sharma & Sons LLP"))
    }

    @Test fun `gateway prefixes give way to the shop`() {
        assertEquals("Swiggy", Extract.cleanMerchant("RAZORPAY*SWIGGY"))
        assertEquals("Zomato", Extract.cleanMerchant("PAYU * ZOMATO"))
        assertEquals("Kfc", Extract.cleanMerchant("PAYTM*KFC"))
        // A gateway name on its own, or as part of a real name, stays.
        assertEquals("Paytm Mall", Extract.cleanMerchant("Paytm Mall"))
        assertEquals("Razorpay", Extract.cleanMerchant("RAZORPAY*"))
    }

    @Test fun `trailing refs, dates and country codes are dropped`() {
        assertEquals("Swiggy", Extract.cleanMerchant("SWIGGY 881234567"))
        assertEquals("Zomato", Extract.cleanMerchant("ZOMATO 07-11-26"))
        assertEquals("Starbucks Pune", Extract.cleanMerchant("STARBUCKS PUNE IN"))
        assertEquals("Uber Ref", Extract.cleanMerchant("Uber Ref")) // "Ref" with nothing after isn't a reference
        assertEquals("Jio In", Extract.cleanMerchant("JIO IN")) // too short to be "name + country"
    }

    @Test fun `a bracketed payee name beats the VPA`() {
        val m = merchantOf("AD-HDFCBK", "Sent Rs.500.00 From HDFC Bank A/C *4521 To VPA rk1987@okaxis (RAMESH KUMAR) On 07/11/26 Ref 530911112222")
        assertEquals("Ramesh Kumar", m)
    }

    @Test fun `the block-card footer is never a merchant`() {
        val m = merchantOf(
            "AD-HDFCBK",
            "Rs.240.00 debited from HDFC Bank A/C *4521 on 07-11-26. Not you? To block UPI, SMS BLOCK UPI to 7308080808",
        )
        assertNotEquals("Block Upi", m)
        assertNotEquals("Sms Block Upi", m)
    }
}

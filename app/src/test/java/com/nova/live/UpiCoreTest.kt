package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class UpiCoreTest {

    private val zone = ZoneId.of("UTC")
    private val nowMs = Instant.parse("2026-12-28T10:30:00Z").toEpochMilli()
    private val fallbackMs = nowMs

    private fun parse(text: String, fallback: Long = fallbackMs) =
        UpiCore.parse(text, fallback, zone, nowMs)

    private fun localDate(ms: Long): LocalDate =
        Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    @Test
    fun phonePeReceiptParsesDebit() {
        val text = """
            PhonePe
            Payment Successful
            ₹349
            Paid to
            Zomato
            zomato@ybl
            Transaction ID: T2612281030001234567890
            UTR: 123456789012
            28 Dec 2026, 3:45 PM
        """.trimIndent()
        val p = parse(text)
        assertTrue(p.error, p.ok)
        assertEquals("success", p.status)
        assertEquals(349.0, p.amount, 0.001)
        assertEquals("debit", p.type)
        assertEquals("Zomato", p.merchant)
        assertEquals("zomato@ybl", p.vpa)
        assertEquals("123456789012", p.ref)
        assertEquals("PhonePe", p.app)
        assertEquals(Instant.parse("2026-12-28T15:45:00Z").toEpochMilli(), p.atMs)
        assertTrue(p.dateFound)
        assertTrue(p.timeFound)
        assertEquals("upi|ref:123456789012|349.00|debit", p.dedupeKey)
        assertTrue(p.sourceText.contains("zomato"))
    }

    @Test
    fun gpayReceiptFormatParses() {
        val text = """
            Google Pay
            Payment successful
            Paid to Swiggy on 27 Dec 2026 using HDFC Bank
            ₹ 1,234.50
            UPI transaction ID: 261228123456
            From HDFC Bank 1234
        """.trimIndent()
        val p = parse(text)
        assertTrue(p.error, p.ok)
        assertEquals(1234.5, p.amount, 0.001)
        assertEquals("debit", p.type)
        assertEquals("Swiggy", p.merchant)
        assertEquals("", p.vpa)
        assertEquals("261228123456", p.ref)
        assertEquals("Google Pay", p.app)
        assertEquals(LocalDate.of(2026, 12, 27), localDate(p.atMs))
        assertEquals(Instant.parse("2026-12-27T00:00:00Z").toEpochMilli(), p.atMs)
        assertTrue(p.dateFound)
        assertFalse(p.timeFound)
        assertEquals("upi|ref:261228123456|1234.50|debit", p.dedupeKey)
    }

    @Test
    fun creditReceiptParsesReceivedFrom() {
        val text = """
            PhonePe
            Payment received
            ₹500 received from Rahul Sharma
            rahul.sharma@ybl
            UTR 987654321098
            Today, 9:15 AM
        """.trimIndent()
        val p = parse(text)
        assertTrue(p.error, p.ok)
        assertEquals(500.0, p.amount, 0.001)
        assertEquals("credit", p.type)
        assertEquals("Rahul Sharma", p.merchant)
        assertEquals("rahul.sharma@ybl", p.vpa)
        assertEquals("987654321098", p.ref)
        assertEquals("PhonePe", p.app)
        assertEquals(Instant.parse("2026-12-28T09:15:00Z").toEpochMilli(), p.atMs)
        assertTrue(p.dateFound)
        assertTrue(p.timeFound)
        assertEquals("upi|ref:987654321098|500.00|credit", p.dedupeKey)
    }

    @Test
    fun failedPaymentRejected() {
        val p = parse("Payment Failed\nPhonePe\n₹349\nPaid to Zomato")
        assertFalse(p.ok)
        assertEquals("failed", p.status)
        assertEquals(0.0, p.amount, 0.001)
        assertTrue(p.error.contains("failed", ignoreCase = true))
        assertEquals("", p.dedupeKey)
    }

    @Test
    fun pendingPaymentRejected() {
        val request = parse("PhonePe\nPayment Request\n₹500\nRequested from Rahul\nPending")
        assertFalse(request.ok)
        assertEquals("pending", request.status)

        val pendingLine = parse("Payment is pending for ₹250 to Zomato")
        assertFalse(pendingLine.ok)
        assertEquals("pending", pendingLine.status)

        val statusPending = parse("Zomato\n₹250\nStatus: Processing\nPaid to Zomato")
        assertFalse(statusPending.ok)
        assertEquals("pending", statusPending.status)

        val autopay = parse("₹499 will be debited from your account on 30 Dec 2026")
        assertFalse(autopay.ok)
        assertEquals("pending", autopay.status)
    }

    @Test
    fun balanceCashbackAndFeeLinesIgnored() {
        val p = parse(
            """
            Payment Successful
            Paid to Zomato ₹349
            Available Balance ₹12,345.67
            Cashback earned ₹20
            Platform Fee ₹5
            """.trimIndent()
        )
        assertTrue(p.error, p.ok)
        assertEquals(349.0, p.amount, 0.001)
        assertEquals("Zomato", p.merchant)

        val multi = parse(
            """
            Payment Successful
            Platform fee ₹5
            Available Balance
            ₹9,000
            Amount
            ₹649
            Paid to Netflix
            """.trimIndent()
        )
        assertTrue(multi.error, multi.ok)
        assertEquals(649.0, multi.amount, 0.001)
        assertEquals("Netflix", multi.merchant)

        val feeOnly = parse("Payment Successful\nPaid to Zomato\nPlatform Fee ₹5\nCashback ₹10")
        assertFalse(feeOnly.ok)
        assertTrue(feeOnly.error.contains("amount", ignoreCase = true))
    }

    @Test
    fun amountFormatsAreParsed() {
        val a = parse("Paid to Zomato Rs. 500/- successfully")
        assertTrue(a.error, a.ok)
        assertEquals(500.0, a.amount, 0.001)
        assertEquals("Zomato", a.merchant)

        val b = parse("INR 750 paid to Amazon")
        assertTrue(b.error, b.ok)
        assertEquals(750.0, b.amount, 0.001)
        assertEquals("Amazon", b.merchant)
        assertEquals("debit", b.type)

        val c = parse("Money sent successfully. Sent INR 1,234.50 to Rahul")
        assertTrue(c.error, c.ok)
        assertEquals(1234.5, c.amount, 0.001)
        assertEquals("Rahul", c.merchant)
        assertEquals("debit", c.type)

        val d = parse("Payment Successful\nPaid ₹1,00,000 to Honda")
        assertTrue(d.error, d.ok)
        assertEquals(100000.0, d.amount, 0.001)
        assertEquals("Honda", d.merchant)
    }

    @Test
    fun vpaDetectionIgnoresEmailsAndPrefersKnownHandles() {
        val p = parse(
            """
            Payment Successful
            Paid to Swiggy
            Contact support@swiggy.in
            swiggy@ybl
            ₹349
            """.trimIndent()
        )
        assertTrue(p.error, p.ok)
        assertEquals("swiggy@ybl", p.vpa)
        assertEquals("Swiggy", p.merchant)

        val emailOnly = parse("Payment Successful\nPaid to Acme Corp\nbilling@acme.com\n₹100")
        assertTrue(emailOnly.error, emailOnly.ok)
        assertEquals("", emailOnly.vpa)
        assertEquals("Acme Corp", emailOnly.merchant)
    }

    @Test
    fun merchantFallsBackToVpaLocalPart() {
        val p = parse("Payment Successful\nPaid to swiggy@ybl\n₹349")
        assertTrue(p.error, p.ok)
        assertEquals("swiggy@ybl", p.vpa)
        assertEquals("swiggy", p.merchant)
        assertEquals(349.0, p.amount, 0.001)
    }

    @Test
    fun merchantCleaningCutsTrailingMetadata() {
        val p = parse("Payment Successful\nPaid to Rahul Sharma on 28 Dec 2026 via UPI\n₹200")
        assertTrue(p.error, p.ok)
        assertEquals("Rahul Sharma", p.merchant)
        assertEquals(LocalDate.of(2026, 12, 28), localDate(p.atMs))
        assertEquals("debit", p.type)

        val label = parse("Payment Successful\nMerchant: Food For Life\n₹150")
        assertTrue(label.error, label.ok)
        assertEquals("Food", label.merchant)

        val generic = parse("Payment Successful\nPaid to your account\n₹150")
        assertTrue(generic.error, generic.ok)
        assertEquals("", generic.merchant)
    }

    @Test
    fun dateFormatsAndFallbacks() {
        val mdy = parse("Payment Successful\nPaid to Zomato ₹10\nDec 28, 2026")
        assertTrue(mdy.error, mdy.ok)
        assertTrue(mdy.dateFound)
        assertEquals(LocalDate.of(2026, 12, 28), localDate(mdy.atMs))
        assertEquals(fallbackMs, mdy.atMs)

        val dmySlash = parse("Payment Successful\nPaid to Zomato ₹10\n05/01/2026")
        assertTrue(dmySlash.error, dmySlash.ok)
        assertEquals(LocalDate.of(2026, 1, 5), localDate(dmySlash.atMs))
        assertEquals(Instant.parse("2026-01-05T00:00:00Z").toEpochMilli(), dmySlash.atMs)

        val mdySlash = parse("Payment Successful\nPaid to Zomato ₹10\n12/28/2026")
        assertTrue(mdySlash.error, mdySlash.ok)
        assertEquals(LocalDate.of(2026, 12, 28), localDate(mdySlash.atMs))

        val dmyDash = parse("Payment Successful\nPaid to Zomato ₹10\n28-12-26")
        assertTrue(dmyDash.error, dmyDash.ok)
        assertEquals(LocalDate.of(2026, 12, 28), localDate(dmyDash.atMs))

        val yesterday = parse("Payment Successful\nPaid to Zomato ₹10\nYesterday, 8:30 PM")
        assertTrue(yesterday.error, yesterday.ok)
        assertTrue(yesterday.dateFound)
        assertTrue(yesterday.timeFound)
        assertEquals(Instant.parse("2026-12-27T20:30:00Z").toEpochMilli(), yesterday.atMs)

        val dotTime = parse("Payment Successful\nPaid to Zomato ₹100\n28 Dec 2026 at 3.45 pm")
        assertTrue(dotTime.error, dotTime.ok)
        assertTrue(dotTime.timeFound)
        assertEquals(Instant.parse("2026-12-28T15:45:00Z").toEpochMilli(), dotTime.atMs)

        val noYear = parse("Payment Successful\nPaid to Zomato ₹10\n28 Dec, 11:00 AM")
        assertTrue(noYear.error, noYear.ok)
        assertEquals(Instant.parse("2026-12-28T11:00:00Z").toEpochMilli(), noYear.atMs)

        val old = parse("Payment Successful\nPaid to Zomato ₹10\n28 Dec 2025")
        assertTrue(old.error, old.ok)
        assertEquals(Instant.parse("2025-12-28T00:00:00Z").toEpochMilli(), old.atMs)

        val none = parse("Payment Successful\nPaid to Zomato ₹10")
        assertTrue(none.error, none.ok)
        assertFalse(none.dateFound)
        assertFalse(none.timeFound)
        assertEquals(fallbackMs, none.atMs)
    }

    @Test
    fun dedupeKeyStableWithAndWithoutRef() {
        val withRef = "Payment Successful\nPaid to Zomato ₹349\nUTR 123456789012"
        val a = parse(withRef, fallbackMs)
        val b = parse(withRef, nowMs + 86_400_000L)
        assertTrue(a.ok)
        assertTrue(b.ok)
        assertEquals(a.dedupeKey, b.dedupeKey)
        assertEquals("upi|ref:123456789012|349.00|debit", a.dedupeKey)

        val noRef1 = "Payment Successful\nPaid to Zomato ₹349"
        val noRef2 = "Payment Successful\nPaid to Zomato ₹349"
        val noRefDiff = "Payment Successful\nPaid to Swiggy ₹349"
        val c = parse(noRef1, fallbackMs)
        val d = parse(noRef2, fallbackMs + 3_600_000L)
        val e = parse(noRefDiff, fallbackMs)
        assertTrue(c.ok && d.ok && e.ok)
        assertTrue(c.dedupeKey.startsWith("upi|txt:"))
        assertEquals(c.dedupeKey, d.dedupeKey)
        assertNotEquals(c.dedupeKey, e.dedupeKey)
    }

    @Test
    fun unknownStatusAndMissingAmountRejected() {
        val unknown = parse("₹500 Zomato order")
        assertFalse(unknown.ok)
        assertEquals("unknown", unknown.status)
        assertTrue(unknown.error.contains("status", ignoreCase = true))

        val noAmount = parse("Payment Successful\nPaid to Zomato\nPhonePe")
        assertFalse(noAmount.ok)
        assertTrue(noAmount.error.contains("amount", ignoreCase = true))

        val blank = parse("   ")
        assertFalse(blank.ok)
        assertEquals("unknown", blank.status)
    }

    @Test
    fun appDetectionPrefersWalletOverBank() {
        val wallet = parse("PhonePe\nPayment Successful\nPaid to Zomato ₹100\nFrom HDFC Bank")
        assertTrue(wallet.error, wallet.ok)
        assertEquals("PhonePe", wallet.app)

        val bankOnly = parse("Payment Successful\nPaid to Zomato ₹100\nDebited from HDFC Bank A/c XX1234")
        assertTrue(bankOnly.error, bankOnly.ok)
        assertEquals("HDFC Bank", bankOnly.app)

        val paytm = parse("Paytm\nPayment Successful\nPaid to Zomato ₹100")
        assertEquals("Paytm", paytm.app)

        val cred = parse("CRED\nPayment Successful\nPaid to HDFC Bank Credit Card ₹2,500")
        assertEquals("CRED", cred.app)

        val paidToAirtel = parse("Payment Successful\nPaid to Airtel ₹299")
        assertTrue(paidToAirtel.error, paidToAirtel.ok)
        assertEquals("Airtel", paidToAirtel.merchant)
        assertEquals("", paidToAirtel.app)
    }

    @Test
    fun creditWithVariantWordingAndRefVariants() {
        val p = parse("₹1,000 credited to your account from Acme Corp UTR 112233445566")
        assertTrue(p.error, p.ok)
        assertEquals("credit", p.type)
        assertEquals("Acme Corp", p.merchant)
        assertEquals("112233445566", p.ref)
        assertEquals(1000.0, p.amount, 0.001)
        assertEquals("upi|ref:112233445566|1000.00|credit", p.dedupeKey)

        val refLabel = parse("Payment Successful\nPaid to Zomato ₹120\nUPI Ref No. 456789123456")
        assertTrue(refLabel.error, refLabel.ok)
        assertEquals("456789123456", refLabel.ref)

        val stopWord = parse("Payment Successful\nPaid to Zomato ₹120\nRef: SUCCESSFUL")
        assertTrue(stopWord.error, stopWord.ok)
        assertEquals("", stopWord.ref)
    }

    @Test
    fun smsStyleDebitTextParses() {
        val p = parse("Rs 500 debited from A/c XX1234 to VPA swiggy@ybl on 28-12-26")
        assertTrue(p.error, p.ok)
        assertEquals(500.0, p.amount, 0.001)
        assertEquals("debit", p.type)
        assertEquals("swiggy", p.merchant)
        assertEquals("swiggy@ybl", p.vpa)
        assertEquals(LocalDate.of(2026, 12, 28), localDate(p.atMs))
        assertTrue(p.dedupeKey.startsWith("upi|txt:"))
    }
}

package app.hisaab.sms

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hisaab.parser.SmsMessage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.StringReader
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class SmsSourcesTest {
    private val zone = ZoneId.of("Asia/Kolkata")

    @Test fun `backup xml keeps received messages only`() = runTest {
        val xml = """<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
            <smses count="3">
              <sms protocol="0" address="AD-HDFCBK" date="1762500000000" type="1" body="Sent Rs.10 &amp; more" read="1" />
              <sms protocol="0" address="+919876543210" date="1762500001000" type="2" body="my reply" read="1" />
              <mms address="x" date="1" />
              <sms protocol="0" address="JD-SBIUPI" date="1762500002000" type="1" body="Second" read="1" />
            </smses>"""
        val got = mutableListOf<SmsMessage>()
        val n = SmsBackupXml.read(xml.byteInputStream()) { got += it }
        assertEquals(2, n)
        assertEquals(listOf("AD-HDFCBK", "JD-SBIUPI"), got.map { it.sender })
        assertEquals("Sent Rs.10 & more", got[0].body)
        assertEquals(1762500000000, got[0].receivedAtMillis)
    }

    @Test fun `csv with quoted multi-line bodies and various dates`() = runTest {
        val csv = "﻿Sender,Message,Date\r\n" +
            "AD-HDFCBK,\"Sent Rs.486.50, To SWIGGY\nRef 530912345678\",2026-11-07 13:05:00\r\n" +
            "AD-ICICIB,\"He said \"\"hi\"\"\",1762500000\r\n" +
            ",,\r\n" +
            "AD-AXISBK,plain,not a date\r\n"
        val got = mutableListOf<SmsMessage>()
        val n = SmsCsv.read(StringReader(csv), zone, fallbackMillis = 42) { got += it }
        assertEquals(3, n)
        assertEquals("Sent Rs.486.50, To SWIGGY\nRef 530912345678", got[0].body)
        assertEquals(java.time.LocalDateTime.of(2026, 11, 7, 13, 5).atZone(zone).toInstant().toEpochMilli(), got[0].receivedAtMillis)
        assertEquals("He said \"hi\"", got[1].body)
        assertEquals(1762500000000, got[1].receivedAtMillis)
        assertEquals(42, got[2].receivedAtMillis)
    }

    @Test(expected = SmsCsv.FormatException::class)
    fun `csv without a message column is rejected`() = runTest {
        SmsCsv.read(StringReader("a,b\n1,2\n"), zone, 0) {}
    }
}

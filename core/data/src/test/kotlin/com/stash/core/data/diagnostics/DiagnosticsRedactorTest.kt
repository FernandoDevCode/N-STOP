package com.stash.core.data.diagnostics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsRedactorTest {
    @Test fun `strips spotify sp_dc cookie value`() {
        val out = DiagnosticsRedactor.redact("cookie: sp_dc=AQB1234secretValue; Path=/")
        assertFalse(out.contains("AQB1234secretValue"))
        assertTrue(out.contains("cookie: [REDACTED]"))
    }

    @Test fun `strips youtube google auth cookies`() {
        val out = DiagnosticsRedactor.redact("Cookie: SAPISID=abc123def; HSID=zzz999; SID=qqq111")
        listOf("abc123def", "zzz999", "qqq111").forEach { assertFalse(out.contains(it)) }
    }

    @Test fun `strips bearer and named tokens`() {
        val out = DiagnosticsRedactor.redact(
            "Authorization: Bearer ya29.A0AReallyLongToken\naccess_token=secretAccess refresh_token=\"secretRefresh\""
        )
        listOf("ya29.A0AReallyLongToken", "secretAccess", "secretRefresh").forEach {
            assertFalse(out.contains(it))
        }
    }

    @Test fun `strips email addresses`() {
        val out = DiagnosticsRedactor.redact("account: jane.doe+test@gmail.com synced")
        assertFalse(out.contains("jane.doe+test@gmail.com"))
        assertTrue(out.contains("[REDACTED_EMAIL]"))
    }

    @Test fun `strips unrecognized cookies via generic header fallback`() {
        val out = DiagnosticsRedactor.redact("Cookie: VISITOR_INFO1_LIVE=abcSECRET; YSC=defSECRET")
        assertFalse(out.contains("abcSECRET"))
        assertFalse(out.contains("defSECRET"))
        assertTrue(out.contains("[REDACTED]"))
    }

    @Test fun `strips the cast media server's address and token`() {
        val token = "0123456789abcdef0123456789abcdef"
        val out = DiagnosticsRedactor.redact(
            "load http://192.168.1.23:41877/$token/m/3\nserving /$token/a/4 failed: reset",
        )
        listOf(token, "192.168.1.23", "41877").forEach { assertFalse(out.contains(it)) }
        assertTrue(out.contains("http://[REDACTED_LAN]/[REDACTED]/m/3"))
        assertTrue(out.contains("/[REDACTED]/a/4"))
    }

    @Test fun `leaves ordinary text and stack traces intact`() {
        val text = "java.lang.NoSuchMethodError at FFmpegBridge.kt:98\nrefreshing 13 Stash Mix(es)"
        assertTrue(DiagnosticsRedactor.redact(text) == text)
    }

    @Test fun compoundHeadersAndSensitiveFieldsAreRemoved() {
        val secret = "synthetic_marker"
        val input = listOf("Cookie: SID=fixture; other=$secret", "key=$secret", "q=$secret", "sig=$secret")
        input.forEach { assertFalse(DiagnosticsRedactor.redact(it).contains(secret)) }
    }

    @Test fun exportAcceptsOnlyBoundedDiagnosticsFields() {
        val marker = "a".repeat(32)
        val safe = "SonoraEngine: attempt=$marker source=PLAYER stage=QUEUE elapsedMs=42"
        val text = "11-01 12:00:00.000 1 2 D $safe\n" +
            "SonoraHttp: http=403 elapsedMs=44\n" +
            "OkHttp: https://fake.test/path?%71=personal\n" +
            "SonoraEngine: attempt=$marker source=PLAYER stage=QUEUE elapsedMs=42 title=personal"
        val filtered = DiagnosticsRedactor.safeLogs(text)
        assertTrue(filtered.contains(safe))
        assertTrue(filtered.contains("http=403"))
        assertFalse(filtered.contains("personal"))
    }

    @Test fun legacyCrashKeepsExceptionClassAndCodeFrameWithoutFreeText() {
        val text = "java.io.IOException: Song name belongs to the library\n" +
            "    at com.stash.Example.play(line 32)\n" +
            "Caused by: java.lang.IllegalStateException: access denied for account\n" +
            "title=Sensitive"
        val sanitized = DiagnosticsRedactor.safeCrash(text)
        assertTrue(sanitized.contains("java.io.IOException"))
        assertTrue(sanitized.contains("Example.play(line 32)"))
        assertTrue(sanitized.contains("Caused by: java.lang.IllegalStateException"))
        assertFalse(sanitized.contains("Song name"))
        assertFalse(sanitized.contains("account"))
        assertFalse(sanitized.contains("Sensitive"))
    }
}

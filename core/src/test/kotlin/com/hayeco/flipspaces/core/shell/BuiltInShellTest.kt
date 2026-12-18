package com.hayeco.flipspaces.core.shell

import com.hayeco.flipspaces.core.ShizukuStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Date

class BuiltInShellTest {
    @Test fun backendParse() {
        assertNull(ShellBackend.parse(null))
        assertNull(ShellBackend.parse("nonsense"))
        assertEquals(ShellBackend.BUILT_IN, ShellBackend.parse("BUILT_IN"))
        assertEquals(ShellBackend.SHIZUKU, ShellBackend.parse("SHIZUKU"))
    }

    @Test fun newUsersGetTheBuiltInHelper() {
        val pick = ShellBackendChoice.decide(stored = null, shizukuReady = false, helperPaired = false)
        assertEquals(ShellBackend.BUILT_IN, pick.backend)
        assertFalse(pick.store)
        // Shizuku installed but not running is not someone using it now: the helper.
        assertEquals(ShellBackend.BUILT_IN, ShellBackendChoice.decide(null, shizukuReady = false, helperPaired = true).backend)
    }

    @Test fun shizukuUsersKeepShizukuAfterTheUpdate() {
        val pick = ShellBackendChoice.decide(stored = null, shizukuReady = true, helperPaired = false)
        assertEquals(ShellBackend.SHIZUKU, pick.backend)
        // Stored, so a restart that stops Shizuku does not move them to an unpaired helper.
        assertTrue(pick.store)
    }

    @Test fun aPairedHelperWinsOverARunningShizuku() {
        assertEquals(ShellBackend.BUILT_IN, ShellBackendChoice.decide(null, shizukuReady = true, helperPaired = true).backend)
    }

    @Test fun theUsersOwnChoiceWins() {
        assertEquals(ShellBackend.SHIZUKU, ShellBackendChoice.decide(ShellBackend.SHIZUKU, shizukuReady = false, helperPaired = true).backend)
        assertEquals(ShellBackend.BUILT_IN, ShellBackendChoice.decide(ShellBackend.BUILT_IN, shizukuReady = true, helperPaired = false).backend)
        assertFalse(ShellBackendChoice.decide(ShellBackend.BUILT_IN, true, false).store)
    }

    @Test fun helperStatus() {
        assertEquals(HelperStatus.NOT_PAIRED, HelperStatus.of(paired = false, alive = false, sameVersion = false, starting = false))
        assertEquals(HelperStatus.STOPPED, HelperStatus.of(paired = true, alive = false, sameVersion = false, starting = false))
        assertEquals(HelperStatus.STARTING, HelperStatus.of(paired = true, alive = false, sameVersion = false, starting = true))
        assertEquals(HelperStatus.RUNNING, HelperStatus.of(paired = true, alive = true, sameVersion = true, starting = false))
        // A helper left from an older Pocket XR is not used.
        assertEquals(HelperStatus.STOPPED, HelperStatus.of(paired = true, alive = true, sameVersion = false, starting = false))
        // Running though the key was since forgotten: still usable until it stops.
        assertEquals(HelperStatus.RUNNING, HelperStatus.of(paired = false, alive = true, sameVersion = true, starting = false))
    }

    @Test fun statusMapsToShizukuAnswers() {
        assertEquals(ShizukuStatus.NOT_INSTALLED, HelperStatus.NOT_PAIRED.toShizukuStatus())
        assertEquals(ShizukuStatus.NOT_RUNNING, HelperStatus.STOPPED.toShizukuStatus())
        assertEquals(ShizukuStatus.NOT_RUNNING, HelperStatus.STARTING.toShizukuStatus())
        assertEquals(ShizukuStatus.READY, HelperStatus.RUNNING.toShizukuStatus())
    }

    @Test fun pairingCode() {
        assertEquals("123456", PairingCode.parse("123456"))
        assertEquals("123456", PairingCode.parse(" 123 456 "))
        assertEquals("012345", PairingCode.parse("012-345"))
        assertNull(PairingCode.parse("12345"))
        assertNull(PairingCode.parse("1234567"))
        assertNull(PairingCode.parse("12a456"))
        assertNull(PairingCode.parse(""))
        assertNull(PairingCode.parse(null))
    }

    @Test fun callers() {
        assertTrue(HelperCallers.allowed(callingUid = 10234, appUid = 10234, ownUid = 2000))
        assertTrue(HelperCallers.allowed(callingUid = 2000, appUid = 10234, ownUid = 2000))
        assertFalse(HelperCallers.allowed(callingUid = 10500, appUid = 10234, ownUid = 2000))
        assertFalse(HelperCallers.allowed(callingUid = 0, appUid = 10234, ownUid = 2000))
    }

    @Test fun launchCommand() {
        val cmd = HelperLaunch.command("/data/app/~~a+b==/com.x-1==/base.apk", "com.x.Main", "com.x", 10234, 299)
        assertTrue(cmd.contains("-Djava.class.path='/data/app/~~a+b==/com.x-1==/base.apk'"))
        assertTrue(cmd.contains("--nice-name=pocketxr_helper 'com.x.Main' 'com.x' 10234 299"))
        assertTrue(cmd.contains("setsid app_process"))
        assertTrue(cmd.contains("nohup app_process"))
        assertTrue(cmd.contains(">/data/local/tmp/pocketxr-helper.log 2>&1"))
        assertTrue(cmd.startsWith("pkill -f '^pocketxr_helper'"))
        // shellhelper2: waits for the helper's first line before the shell exits, then prints the pid it saved.
        assertTrue(cmd.contains("pid=\$!;"))
        assertTrue(cmd.contains("grep -q 'helper starting' /data/local/tmp/pocketxr-helper.log"))
        assertTrue(cmd.indexOf("grep -q") < cmd.indexOf("echo POCKETXR_HELPER_STARTED"))
        assertTrue(cmd.endsWith("echo POCKETXR_HELPER_STARTED \$pid"))
        assertEquals("pkill -f '^pocketxr_helper' >/dev/null 2>&1; echo stopped", HelperLaunch.stopCommand())
        assertTrue(HelperLaunch.PROCESS_NAME.length <= 15)
    }

    @Test fun quoting() {
        assertEquals("'a b'", HelperLaunch.quote("a b"))
        assertEquals("'it'\\''s'", HelperLaunch.quote("it's"))
    }

    @Test fun startedPid() {
        assertEquals(4321, HelperLaunch.startedPid("POCKETXR_HELPER_STARTED 4321\n"))
        assertEquals(77, HelperLaunch.startedPid("stopped\n  POCKETXR_HELPER_STARTED 77  \n"))
        assertNull(HelperLaunch.startedPid("/system/bin/sh: app_process: inaccessible or not found"))
        assertNull(HelperLaunch.startedPid("POCKETXR_HELPER_STARTED "))
    }

    @Test fun certificateParsesAndVerifies() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val notBefore = Date(1_765_000_000_000L)
        val notAfter = Date(2_712_000_000_000L) // 2055: GeneralizedTime
        val der = SelfSignedCert.build(pair.public, pair.private, "Pocket XR", notBefore, notAfter, BigInteger.valueOf(123456789))
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
        cert.verify(pair.public)
        assertEquals(3, cert.version)
        assertEquals("CN=Pocket XR", cert.subjectX500Principal.name)
        assertEquals(cert.subjectX500Principal, cert.issuerX500Principal)
        assertEquals(BigInteger.valueOf(123456789), cert.serialNumber)
        assertEquals(pair.public, cert.publicKey)
        assertEquals(notBefore.time / 1000, cert.notBefore.time / 1000)
        assertEquals(notAfter.time / 1000, cert.notAfter.time / 1000)
        assertEquals("SHA256withRSA", cert.sigAlgName)
    }

    @Test fun derLengthsAndOids() {
        // 1.2.840.113549.1.1.11, the textbook encoding.
        assertEquals("06092a864886f70d01010b", Der.oid("1.2.840.113549.1.1.11").joinToString("") { "%02x".format(it) })
        assertEquals(2 + 127, Der.tagged(0x04, ByteArray(127)).size)
        assertEquals(3 + 200, Der.tagged(0x04, ByteArray(200)).size)
        assertEquals(4 + 300, Der.tagged(0x04, ByteArray(300)).size)
    }
}

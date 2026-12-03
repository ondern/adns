package com.eyalm.adns.security

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Static checks of the manifest and backup rules. They read the XML files in the repository, so
 * they show the declared configuration, not what an installed app does at runtime.
 */
class ManifestSecurityTest {
    private val moduleDir = File(System.getProperty("user.dir") ?: ".")
    private fun xml(path: String): Element = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }.newDocumentBuilder().parse(File(moduleDir, path)).documentElement

    private val android = "http://schemas.android.com/apk/res/android"
    private fun Element.attr(name: String) = getAttributeNS(android, name)
    private fun Element.children(tag: String) =
        (0 until getElementsByTagName(tag).length).map { getElementsByTagName(tag).item(it) as Element }

    private val manifest get() = xml("src/main/AndroidManifest.xml")

    @Test
    fun `the app opts out of backup and sets explicit rules`() {
        val app = manifest.children("application").single()
        assertEquals("false", app.attr("allowBackup"))
        assertEquals("@xml/data_extraction_rules", app.attr("dataExtractionRules"))
        assertEquals("@xml/backup_rules", app.attr("fullBackupContent"))
        assertTrue("cleartext traffic must stay off", app.attr("usesCleartextTraffic") != "true")
    }

    @Test
    fun `only the expected components are exported`() {
        val exported = listOf("activity", "service", "receiver", "provider")
            .flatMap { manifest.children(it) }
            .filter { it.attr("exported") == "true" }
            .map { it.attr("name") }
            .toSet()
        assertEquals(
            setOf(
                ".MainActivity",
                ".services.BootReceiver",
                ".services.AdnsTileService",
                "rikka.shizuku.ShizukuProvider",
            ),
            exported,
        )
    }

    @Test
    fun `the login and onboarding screens are not exported`() {
        val activities = manifest.children("activity").associateBy { it.attr("name") }
        assertEquals("false", activities.getValue(".ProviderLoginActivity").attr("exported"))
        assertEquals("false", activities.getValue(".OnboardingActivity").attr("exported"))
    }

    @Test
    fun `the permission list only changes on purpose`() {
        val permissions = manifest.children("uses-permission").map { it.attr("name").substringAfterLast('.') }.toSet()
        assertEquals(
            setOf(
                "POST_NOTIFICATIONS", "ACCESS_NETWORK_STATE", "ACCESS_WIFI_STATE", "ACCESS_COARSE_LOCATION",
                "ACCESS_FINE_LOCATION", "ACCESS_BACKGROUND_LOCATION", "FOREGROUND_SERVICE",
                "FOREGROUND_SERVICE_LOCATION", "FOREGROUND_SERVICE_SPECIAL_USE", "WRITE_SECURE_SETTINGS",
                "INTERNET", "RECEIVE_BOOT_COMPLETED", "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
            ),
            permissions,
        )
        assertFalse(permissions.contains("USE_BIOMETRIC"))
    }

    @Test
    fun `keystore bound preference files are excluded from backup and device transfer`() {
        val rules = xml("src/main/res/xml/data_extraction_rules.xml")
        for (section in listOf("cloud-backup", "device-transfer")) {
            val excluded = rules.children(section).single().children("exclude")
                .map { it.getAttribute("domain") to it.getAttribute("path") }
            assertTrue(section, "sharedpref" to "secure_prefs.xml" in excluded)
            assertTrue(section, "sharedpref" to "tink_prefs_internal.xml" in excluded)
        }
        val legacy = xml("src/main/res/xml/backup_rules.xml").children("exclude")
            .map { it.getAttribute("domain") to it.getAttribute("path") }
        assertTrue("sharedpref" to "secure_prefs.xml" in legacy)
        assertTrue("sharedpref" to "tink_prefs_internal.xml" in legacy)
    }

    @Test
    fun `the preference files named in the rules are the ones the code uses`() {
        val source = File(moduleDir, "src/main/java/com/eyalm/adns/data/account/AndroidAccountStorage.kt").readText()
        assertTrue(source.contains("\"secure_prefs\""))
        assertTrue(source.contains("\"tink_prefs_internal\""))
    }
}
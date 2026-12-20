package dev.calendarquiet.core

import org.junit.Assert.*
import org.junit.Test

class ReleaseChecksTest {
    @Test fun processorAlternativesKeepTheSameUpdateOfferOnEveryPlatform() {
        val feed = """[{"tag_name":"v0.9.1","draft":false,"prerelease":false,"assets":[
            {"name":"time-left-0.9.1-arm64-v8a.apk"},{"name":"time-left-0.9.1.apk"},
            {"name":"time-left-macos-arm64.pkg"},{"name":"time-left-macos.pkg"},
            {"name":"time-left_0.9.1-1_arm64.deb"},{"name":"time-left_0.9.1-1_amd64.deb"}]}]"""
        for (platform in Platform.entries) {
            val checks = ReleaseChecks(enabled = true).check(platform, HOUR) { feed }
            assertEquals(Release("v0.9.1", "0.9.1"), checks.offerFor("0.9.0"))
            assertNull(checks.offerFor("0.9.1"))
        }
    }

    private val combined = """[{"tag_name":"v0.7.0","draft":false,"prerelease":false,"assets":[
        {"name":"time-left-0.7.0.apk"},{"name":"time-left-macos.pkg"},
        {"name":"time-left_0.3.0-1_amd64.deb"},{"name":"time-left-linux-x86_64.tar.gz"}]}]"""

    @Test fun combinedReleaseUsesTheInstalledPlatformAndStableAssets() {
        for ((platform, version) in listOf(Platform.ANDROID to "0.7.0", Platform.MAC to "0.3.0", Platform.LINUX to "0.3.0")) {
            val latest = latestRelease(combined, platform)!!
            assertEquals(version, latest.version)
            assertFalse(latest.newerThan(version))
            assertTrue(latest.newerThan("0.2.0"))
            assertFalse(latest.newerThan("0.10.0"))
            assertEquals("https://github.com/A-K-6/time-left/releases/tag/v0.7.0", latest.page)
        }
        assertNull(latestRelease(combined.replace("macos.pkg", "macos.pkg.sha256"), Platform.MAC))
        assertNull(latestRelease(combined.replace("0.3.0-1", "unknown"), Platform.MAC))
        assertNull(latestRelease(combined.replace("0.7.0.apk", "0.7.0.apk.sha256"), Platform.ANDROID))
        assertNull(latestRelease(combined.replace("v0.7.0", "v0.7.0/../../other"), Platform.ANDROID))
        for (flag in listOf("draft", "prerelease")) {
            assertNull(latestRelease(combined.replace(""""$flag":false""", """"$flag":true"""), Platform.ANDROID))
        }
    }

    @Test fun numericOrderAcrossDesktopOnlyAndMixedReleases() {
        val mixed = combined.dropLast(1) + """,{"tag_name":"desktop-v0.10.0","draft":false,
            "prerelease":false,"assets":[{"name":"time-left-macos.pkg"}]}]"""
        assertEquals("0.10.0", latestRelease(mixed, Platform.MAC)?.version)
        assertEquals("0.3.0", latestRelease(mixed, Platform.LINUX)?.version)
        assertEquals("0.7.0", latestRelease(mixed, Platform.ANDROID)?.version)
    }

    @Test fun stableBuildReplacesItsReleaseCandidateWithoutOfferingPreviewsToStableUsers() {
        val stable = Release("v0.9.0", "0.9.0")
        assertTrue(stable.newerThan("0.9.0-rc.1"))
        assertTrue(stable.newerThan("0.8.0-rc.2"))
        for (installed in listOf("0.9.0", "0.10.0-rc.1", "0.9.0-snapshot", "0.9.0-rc.", "garbage"))
            assertFalse(stable.newerThan(installed))
        val rc = combined.replace("0.7.0", "0.9.0-rc.1").replace("0.3.0", "0.9.0~rc.1")
        val broken = """{"tag_name":"v9.0.0","draft":false,"prerelease":false,"assets":null}"""
        val feed = rc.dropLast(1) + "," + broken + "," + combined.drop(1)
        Platform.entries.forEach { assertEquals(latestRelease(combined, it), latestRelease(feed, it)) }
    }

    @Test fun optInSurvivesRestartAndRetryPreservesTheLastOffer() {
        val off = ReleaseChecks()
        assertFalse(off.due(HOUR))
        assertSame(off, off.check(Platform.ANDROID, HOUR) { throw AssertionError("Unexpected network request") })
        val enabled = off.copy(enabled = true)
        assertTrue(enabled.due(HOUR))
        val checked = enabled.check(Platform.MAC, HOUR) { combined }
        val restored = ReleaseChecks.load(checked.properties()::get)
        assertEquals(checked, restored)
        assertFalse(restored.due(24 * HOUR))
        assertSame(restored, restored.check(Platform.MAC, 24 * HOUR) { throw AssertionError("Duplicate request") })
        assertTrue(restored.due(25 * HOUR))
        assertTrue(restored.due(1))
        val failed = checked.check(Platform.MAC, 25 * HOUR) { error("offline") }
        assertTrue(failed.failed)
        assertEquals(checked.latest, failed.latest)
        assertFalse(failed.due(25 * HOUR + MINUTE))
        assertTrue(failed.due(26 * HOUR))
        assertFalse(ReleaseChecks.load(emptyMap<String, String>()::get).enabled)
    }
}

package com.rommmobile.app.feature.update

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream

class GitHubReleaseTest {
    @Test fun automaticChecksRespectTheSwitchAndDailyLimitAcrossRestarts() {
        val day = 86_400_000L
        assertThat(shouldCheck(false, 0, day)).isFalse()
        assertThat(shouldCheck(true, 0, day)).isTrue()
        assertThat(shouldCheck(true, day, 2 * day - 1)).isFalse()
        assertThat(shouldCheck(true, day, 2 * day)).isTrue()
        assertThat(shouldCheck(true, 2 * day, day)).isTrue()
    }

    private val digest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val asset = """{"name":"RomMMobile.apk","state":"uploaded","size":3,"digest":"sha256:$digest",
        "browser_download_url":"https://other.invalid/file.apk"}"""

    private fun release(tag: String = "v1.0.10", assets: String = asset) =
        """{"tag_name":"$tag","draft":false,"prerelease":false,"assets":[$assets]}"""

    @Test fun comparesNumericVersionsAndBuildsTheOfficialUrl() {
        val update = parseUpdate(release(), "1.0.9")!!
        assertThat(update.url).isEqualTo("https://github.com/pippopapera/RomMMobile/releases/download/v1.0.10/RomMMobile.apk")
        assertThat(parseUpdate(release("v2.0.0"), "1.99.99")).isNotNull()
        assertThat(parseUpdate(release(), "1.0.10")).isNull()
        assertThat(parseUpdate(release(), "1.1.0")).isNull()
    }

    @Test fun ignoresDraftsAndPrereleasesAndRejectsBadTags() {
        assertThat(parseUpdate(release().replace("draft\":false", "draft\":true"), "1.0.0")).isNull()
        assertThat(parseUpdate(release("v2.0.0-rc1").replace("prerelease\":false", "prerelease\":true"), "1.0.0")).isNull()
        for (tag in listOf("v1.2", "v2.3.4/other", "v1.4.-3", "v1.2.3-rc")) {
            assertThrows(IllegalArgumentException::class.java) { parseUpdate(release(tag), "1.0.0") }
        }
    }

    @Test fun requiresOneCompleteOfficialAssetWithBoundedSizeAndDigest() {
        for (assets in listOf("", "$asset,$asset", asset.replace("RomMMobile.apk", "Other.apk"),
            asset.replace("uploaded", "starter"), asset.replace(digest, "bad"),
            asset.replace("\"sha256:$digest\"", "null"), asset.replace("size\":3", "size\":200000000"))) {
            assertThrows(InvalidUpdate::class.java) { parseUpdate(release(assets = assets), "1.0.0") }
        }
    }

    @Test fun detectsTruncationExcessBytesAndSameSizeTampering() {
        val update = parseUpdate(release(), "1.0.0")!!
        val result = ByteArrayOutputStream()
        update.copyVerified("abc".byteInputStream(), result) {}
        assertThat(result.toString()).isEqualTo("abc")
        for (invalid in listOf("ab", "abcd", "xyz")) {
            assertThrows(InvalidUpdate::class.java) {
                update.copyVerified(invalid.byteInputStream(), ByteArrayOutputStream()) {}
            }
        }
    }
}

package com.rommmobile.app

import com.google.common.truth.Truth.assertThat
import com.rommmobile.app.core.network.ServerConfig
import org.junit.Test

class ServerConfigTest {
    private val lan = "http://192.168.1.10:8080"
    private val oldRemote = "https://old.example.org"
    private val newRemote = "https://new.example.org/romm"
    private val usingRemote = ServerConfig(baseUrl = lan, remoteUrl = oldRemote, activeUrl = oldRemote)

    @Test fun changingActiveRemoteReplacesItsRouteAndPreservesLibraryIdentity() {
        val cfg = usingRemote.withRemoteUrl(newRemote)
        assertThat(cfg.activeUrl).isEqualTo(newRemote)
        assertThat(cfg.baseUrl).isEqualTo(lan)
        assertThat(cfg.knownHosts).containsExactly("192.168.1.10", "new.example.org")
    }

    @Test fun removingActiveRemoteFallsBackToLan() {
        for (remote in listOf(null, "", "   ")) {
            val cfg = usingRemote.withRemoteUrl(remote)
            assertThat(cfg.remoteUrl).isNull()
            assertThat(cfg.activeUrl).isEqualTo(lan)
            assertThat(cfg.knownHosts).containsExactly("192.168.1.10")
        }
    }

    @Test fun editingSecondaryAddressDoesNotDisplaceAnActiveLan() {
        val local = ServerConfig(baseUrl = lan, activeUrl = lan)
        val updated = local.withRemoteUrl(oldRemote).withRemoteUrl(newRemote)
        assertThat(updated.activeUrl).isEqualTo(lan)
        assertThat(updated.withRemoteUrl(null)).isEqualTo(local)
        assertThat(local.withRemoteUrl(lan).withRemoteUrl(newRemote).activeUrl).isEqualTo(lan)
    }
}

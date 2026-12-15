package org.powernukkitx;

import org.junit.jupiter.api.Test;
import org.powernukkitx.network.process.auth.ClientChainData;
import org.powernukkitx.network.process.auth.ProxyAuthProvider;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class PlayerUuidTest {
    private static final String XUID = "2535000000000000";

    @Test
    void differentOfflineNamesWithTheSameXuidHaveDifferentUuids() throws ReflectiveOperationException {
        UUID first = Server.resolvePlayerUuid(PlayerFixture.loginInfo("QABot1", "0", false), null);
        UUID second = Server.resolvePlayerUuid(PlayerFixture.loginInfo("QABot2", "0", false), null);

        assertNotEquals(first, second);
    }

    @Test
    void offlineUuidIgnoresCaseAndUnverifiedXuids() throws ReflectiveOperationException {
        UUID first = Server.resolvePlayerUuid(PlayerFixture.loginInfo("QABot1", "0", false), null);
        UUID again = Server.resolvePlayerUuid(PlayerFixture.loginInfo("qabot1", XUID, false), null);

        assertEquals(first, again);
        assertNotEquals(Server.uuidFromXUID(XUID), again);
    }

    @Test
    void signedLoginKeepsItsXuidBasedUuid() throws ReflectiveOperationException {
        var info = PlayerFixture.loginInfo("SignedPlayer", XUID, true);

        assertEquals(Server.uuidFromXUID(XUID), Server.resolvePlayerUuid(info, null));
    }

    @Test
    void authenticationProxyCanSupplyTheXuid() throws ReflectiveOperationException {
        ProxyAuthProvider proxy = new ProxyAuthProvider() {
            @Override
            public boolean isUnsignedLoginAllowed() {
                return true;
            }

            @Override
            public String getXuid(ClientChainData chainData, String fallback) {
                return XUID;
            }
        };

        var info = PlayerFixture.loginInfo("ProxiedPlayer", "0", false);
        assertEquals(Server.uuidFromXUID(XUID), Server.resolvePlayerUuid(info, proxy));
    }
}

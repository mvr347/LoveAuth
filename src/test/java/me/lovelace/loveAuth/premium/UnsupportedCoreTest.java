package me.lovelace.loveAuth.premium;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class UnsupportedCoreTest {

    @Test
    void missingMethodOrClassMeansUnsupportedCore() {
        assertTrue(PremiumVerificationManager.isUnsupportedCore(new NoSuchMethodException("setEncryptionKey")));
        assertTrue(PremiumVerificationManager.isUnsupportedCore(new ClassNotFoundException("net.minecraft.network.Connection")));
        assertTrue(PremiumVerificationManager.isUnsupportedCore(new NoClassDefFoundError("x")));
    }

    @Test
    void wrappedCauseIsFound() {
        assertTrue(PremiumVerificationManager.isUnsupportedCore(new RuntimeException("wrap", new NoSuchFieldException("channels"))));
    }

    @Test
    void noChannelsIsUnsupported() {
        assertTrue(PremiumVerificationManager.isUnsupportedCore(new IllegalStateException("no bound listening channels found")));
    }

    @Test
    void otherFailuresStayErrors() {
        assertFalse(PremiumVerificationManager.isUnsupportedCore(new IllegalArgumentException("boom")));
        assertFalse(PremiumVerificationManager.isUnsupportedCore(new IllegalStateException("something else")));
    }
}

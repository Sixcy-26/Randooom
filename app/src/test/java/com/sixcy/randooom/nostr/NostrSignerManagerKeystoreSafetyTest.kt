package com.sixcy.randooom.nostr

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.GeneralSecurityException
import java.security.ProviderException

class NostrSignerManagerKeystoreSafetyTest {
    @Test
    fun recoverable_keystore_errors_are_classified_as_non_crashing() {
        assertTrue(NostrSignerManager.isRecoverableKeyLoadError(GeneralSecurityException("bad keystore")))
        assertTrue(NostrSignerManager.isRecoverableKeyLoadError(ProviderException("provider")))
        assertTrue(NostrSignerManager.isRecoverableKeyLoadError(IllegalArgumentException("bad base64")))
        assertTrue(NostrSignerManager.isRecoverableKeyLoadError(IllegalStateException("corrupt")))
    }

    @Test
    fun unrelated_errors_are_not_swallowed() {
        assertFalse(NostrSignerManager.isRecoverableKeyLoadError(RuntimeException("other")))
    }
}

package com.stremio.mobile.presentation.state

import org.junit.Assert.assertEquals
import org.junit.Test

class AccountUiStateTest {
    private val loggedIn = AccountUiState(isAuthenticated = true, email = "a@test.pt", authKey = "key")

    @Test
    fun failedLoginMessageStaysWhileNobodyIsLoggedIn() {
        val failed = AccountUiState(error = "Wrong passphrase")
        assertEquals(failed, failed.updatedByCore(AccountUiState(), isLoggingIn = false))
    }

    @Test
    fun loginKeepsLoadingUntilItEnds() {
        val loading = AccountUiState(isLoading = true)
        assertEquals(loading, loading.updatedByCore(AccountUiState(), isLoggingIn = true))
        assertEquals(AccountUiState(), loading.updatedByCore(AccountUiState(), isLoggingIn = false))
    }

    @Test
    fun loginAndLogoutClearTheMessage() {
        assertEquals(loggedIn, AccountUiState(error = "Wrong passphrase").updatedByCore(loggedIn, isLoggingIn = true))
        assertEquals(AccountUiState(), loggedIn.copy(error = "x").updatedByCore(AccountUiState(), isLoggingIn = false))
    }
}

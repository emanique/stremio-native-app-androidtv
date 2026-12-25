package com.stremio.mobile.presentation.state

data class AccountUiState(
    val isAuthenticated: Boolean = false,
    val email: String? = null,
    val authKey: String? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
) {
    /**
     * State after the core reported [core]. The core also reports while nobody is logged in, and
     * that must not take a failed login's message off the screen.
     */
    fun updatedByCore(core: AccountUiState, isLoggingIn: Boolean): AccountUiState =
        if (core.isAuthenticated || isAuthenticated) core else core.copy(isLoading = isLoading && isLoggingIn, error = error)
}

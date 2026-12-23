package com.pelonot.domain.cloud

/**
 * Tells a rider on the homescreen when their rides are not syncing online,
 * and why — without being obtrusive and while respecting "Don't show me again".
 */
enum class OnlineSyncNotice(
    val message: String,
    val actionLabel: String
) {
    /** Profile has no cloud account attached. */
    NoAccount(
        message = "Not syncing online — rides are only saved on this tablet.",
        actionLabel = "Sign in"
    ),

    /** Profile has an account, but cloud backup is turned off in Settings. */
    SyncDisabled(
        message = "Online sync is off — new rides aren't being backed up.",
        actionLabel = "Settings"
    ),

    /** Profile has an account, but this tablet does not hold its active session. */
    SignedOutHere(
        message = "Signed out on this tablet — rides aren't syncing online.",
        actionLabel = "Sign in"
    );

    companion object {
        fun resolve(
            cloudConfigured: Boolean,
            hasProfile: Boolean,
            dismissed: Boolean,
            authUserId: String?,
            cloudSyncEnabled: Boolean,
            accountState: AccountState
        ): OnlineSyncNotice? {
            if (!cloudConfigured || !hasProfile || dismissed) return null
            if (authUserId == null) return NoAccount
            if (!cloudSyncEnabled) return SyncDisabled
            // Wait until the stored session has finished loading before claiming
            // the rider is signed out.
            if (accountState is AccountState.Unknown) return null
            return if (accountState.accountIdOrNull == authUserId) null else SignedOutHere
        }
    }
}

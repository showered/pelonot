package com.pelonot.domain.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OnlineSyncNoticeTest {

    @Test
    fun `no account shows NoAccount notice even before first ride`() {
        val notice = OnlineSyncNotice.resolve(
            cloudConfigured = true,
            hasProfile = true,
            dismissed = false,
            authUserId = null,
            cloudSyncEnabled = true,
            accountState = AccountState.SignedOut
        )
        assertEquals(OnlineSyncNotice.NoAccount, notice)
    }

    @Test
    fun `account with sync switched off shows SyncDisabled`() {
        val notice = OnlineSyncNotice.resolve(
            cloudConfigured = true,
            hasProfile = true,
            dismissed = false,
            authUserId = "user-1",
            cloudSyncEnabled = false,
            accountState = AccountState.SignedIn("user-1", "a@b.com")
        )
        assertEquals(OnlineSyncNotice.SyncDisabled, notice)
    }

    @Test
    fun `account signed out on this tablet shows SignedOutHere`() {
        val notice = OnlineSyncNotice.resolve(
            cloudConfigured = true,
            hasProfile = true,
            dismissed = false,
            authUserId = "user-1",
            cloudSyncEnabled = true,
            accountState = AccountState.SignedOut
        )
        assertEquals(OnlineSyncNotice.SignedOutHere, notice)
    }

    @Test
    fun `account when another housemate is signed in shows SignedOutHere`() {
        val notice = OnlineSyncNotice.resolve(
            cloudConfigured = true,
            hasProfile = true,
            dismissed = false,
            authUserId = "user-1",
            cloudSyncEnabled = true,
            accountState = AccountState.SignedIn("user-2", "other@b.com")
        )
        assertEquals(OnlineSyncNotice.SignedOutHere, notice)
    }

    @Test
    fun `account syncing with matching session shows nothing`() {
        val notice = OnlineSyncNotice.resolve(
            cloudConfigured = true,
            hasProfile = true,
            dismissed = false,
            authUserId = "user-1",
            cloudSyncEnabled = true,
            accountState = AccountState.SignedIn("user-1", "a@b.com")
        )
        assertNull(notice)
    }

    @Test
    fun `account while session is still loading shows nothing`() {
        val notice = OnlineSyncNotice.resolve(
            cloudConfigured = true,
            hasProfile = true,
            dismissed = false,
            authUserId = "user-1",
            cloudSyncEnabled = true,
            accountState = AccountState.Unknown
        )
        assertNull(notice)
    }

    @Test
    fun `dismissed profile shows nothing`() {
        val notice = OnlineSyncNotice.resolve(
            cloudConfigured = true,
            hasProfile = true,
            dismissed = true,
            authUserId = null,
            cloudSyncEnabled = true,
            accountState = AccountState.SignedOut
        )
        assertNull(notice)
    }

    @Test
    fun `guest or unconfigured cloud shows nothing`() {
        assertNull(
            OnlineSyncNotice.resolve(
                cloudConfigured = true,
                hasProfile = false,
                dismissed = false,
                authUserId = null,
                cloudSyncEnabled = true,
                accountState = AccountState.SignedOut
            )
        )
        assertNull(
            OnlineSyncNotice.resolve(
                cloudConfigured = false,
                hasProfile = true,
                dismissed = false,
                authUserId = null,
                cloudSyncEnabled = true,
                accountState = AccountState.SignedOut
            )
        )
    }
}

package com.stremio.mobile.data.repository

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountProfilesTest {
    @Test
    fun putsTheMasterFirstAndMarksTheCurrentProfile() {
        val owner = JSONObject(
            """{"_id":"m","email":"ana@example.com","premiumPrefs":{"userProfiles":{
                "z":{"name":"Zeca","hasPin":true,"avatar":3},"b":{"name":"Bia","gravatar":"abc"}}}}""",
        )
        val profiles = AccountProfilesRepository.parseProfiles(owner, currentId = "z")
        assertEquals(listOf("ana", "Bia", "Zeca"), profiles.map { it.name })
        assertTrue(profiles[0].isMaster)
        assertEquals("z", profiles.single { it.isCurrent }.id)
        assertTrue(profiles[2].hasPin)
        assertEquals(AccountProfile.avatarUrl(3), profiles[2].imageUrl)
        assertNull(profiles[0].imageUrl)
    }

    @Test
    fun anAccountWithoutProfilesShowsOnlyItself() {
        val profiles = AccountProfilesRepository.parseProfiles(JSONObject("""{"_id":"m","email":"ana@example.com"}"""), "m")
        assertEquals(1, profiles.size)
        assertTrue(profiles[0].isMaster && profiles[0].isCurrent)
    }
}

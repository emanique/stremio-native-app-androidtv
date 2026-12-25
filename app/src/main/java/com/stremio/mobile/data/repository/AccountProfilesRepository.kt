package com.stremio.mobile.data.repository

import android.content.Context
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

data class AccountProfile(
    val id: String,
    val name: String,
    val hasPin: Boolean,
    val canManageAddons: Boolean,
    val avatar: Int?,
    val gravatar: String?,
    val isMaster: Boolean,
    val isCurrent: Boolean,
) {
    val imageUrl: String?
        get() = when {
            avatar != null && avatar in 0 until AVATAR_COUNT -> avatarUrl(avatar)
            gravatar == null -> null
            gravatar.startsWith("https://") -> gravatar
            else -> "https://gravatar.com/avatar/$gravatar?s=256&r=g&d=404"
        }

    companion object {
        const val AVATAR_COUNT = 12
        fun avatarUrl(index: Int) = "https://www.stremio.com/images/avatars/avatar-$index.png"
    }
}

/**
 * Stremio account profiles, the same ones the web player and the Windows app manage. They live on
 * the Stremio API; switching logs the core in with the profile's own key, and the key of the master
 * account is kept on the device so there is always a way back.
 */
class AccountProfilesRepository(context: Context) {
    private val preferences = context.getSharedPreferences("account_profiles", Context.MODE_PRIVATE)

    suspend fun list(currentKey: String): List<AccountProfile> = withContext(Dispatchers.IO) {
        val user = getUser(currentKey)
        val currentIsMaster = user.isNull("parent_id")
        // A sub-profile only sees itself in its own user record, so read the list from the master.
        val owner = if (currentIsMaster) {
            preferences.edit().putString(MASTER_KEY, currentKey).apply()
            user
        } else {
            masterKey()?.let { key -> runCatching { getUser(key) }.getOrNull() } ?: user
        }
        parseProfiles(owner, currentId = user.optString("_id"))
    }

    /**
     * All profiles share the add-ons of the master account: copies them to each sub-profile.
     * Does nothing inside a sub-profile.
     */
    suspend fun shareAddons(currentKey: String, profiles: List<AccountProfile>) = withContext(Dispatchers.IO) {
        if (profiles.none { it.isMaster && it.isCurrent }) return@withContext
        val subProfiles = profiles.filter { !it.isMaster }
        if (subProfiles.isEmpty()) return@withContext
        runCatching {
            subProfiles.filter { !it.canManageAddons }.forEach { profile ->
                update(profile.id, profile.name, profile.avatar, pin = "", gravatar = profile.gravatar)
            }
            val addons = call(
                "addonCollectionGet",
                JSONObject().put("type", "AddonCollectionGet").put("authKey", currentKey).put("update", true),
            ).optJSONArray("addons") ?: JSONArray()
            if (addons.length() == 0) return@runCatching
            subProfiles.forEach { profile ->
                call(
                    "premiumPrefs/setProfileAddons",
                    JSONObject().put("type", "SetProfileAddons").put("authKey", currentKey)
                        .put("profileId", profile.id).put("addons", addons),
                )
            }
        }.onFailure { Timber.w("Could not share the add-ons with the profiles: %s", it.javaClass.simpleName) }
        Unit
    }

    suspend fun create(name: String, avatar: Int?, pin: String) {
        send(
            "premiumPrefs/createProfile",
            JSONObject().put("type", "CreateProfile").put("name", name).put("cloneAddons", true)
                .put("pin", pin.ifEmpty { JSONObject.NULL }).put("canManageAddons", true)
                .put("avatar", avatar ?: JSONObject.NULL).put("gravatarHash", JSONObject.NULL),
        )
    }

    suspend fun update(profileId: String, name: String, avatar: Int?, pin: String, gravatar: String? = null) {
        send(
            "premiumPrefs/updateProfile",
            JSONObject().put("type", "UpdateProfile").put("profileId", profileId).put("name", name)
                .put("pin", pin.ifEmpty { JSONObject.NULL }).put("canManageAddons", true)
                .put("avatar", avatar ?: JSONObject.NULL).put("gravatarHash", gravatar ?: JSONObject.NULL),
        )
    }

    suspend fun delete(profileId: String) {
        send(
            "premiumPrefs/deleteProfile",
            JSONObject().put("type", "DeleteProfile").put("profileId", profileId),
        )
    }

    /** Returns the key to log in with as [profile]. */
    suspend fun authenticate(profile: AccountProfile, pin: String): String {
        if (profile.isMaster && !profile.hasPin) masterKey()?.let { return it }
        val result = send(
            "premiumPrefs/authenticateProfile",
            JSONObject().put("type", "AuthenticateProfile").put("profileId", profile.id).put("pin", pin),
        )
        return result.optString("authKey").ifEmpty { throw IOException("The API did not return a profile key") }
    }

    fun forgetMasterKey() = preferences.edit().remove(MASTER_KEY).apply()

    private fun masterKey(): String? = preferences.getString(MASTER_KEY, null)

    private suspend fun send(path: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val key = masterKey() ?: throw IOException("Log in with the main account to manage its profiles")
        call(path, body.put("authKey", key))
    }

    private fun getUser(key: String): JSONObject =
        call("getUser", JSONObject().put("type", "GetUser").put("authKey", key))

    private fun call(path: String, body: JSONObject): JSONObject {
        val connection = URL("https://api.strem.io/api/$path").openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.connectTimeout = 15_000
        connection.readTimeout = 20_000
        connection.setRequestProperty("Content-Type", "application/json")
        val response = try {
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            val stream = if (connection.responseCode < 400) connection.inputStream else connection.errorStream
            JSONObject(stream?.bufferedReader()?.use { it.readText() }.orEmpty().ifEmpty { "{}" })
        } finally {
            connection.disconnect()
        }
        if (response.has("result")) return response.optJSONObject("result") ?: JSONObject()
        throw IOException(response.optJSONObject("error")?.optString("message") ?: "Unexpected answer from Stremio")
    }

    companion object {
        private const val MASTER_KEY = "master_key"

        internal fun parseProfiles(owner: JSONObject, currentId: String): List<AccountProfile> {
            val masterId = owner.optString("_id")
            val stored = owner.optJSONObject("premiumPrefs")?.optJSONObject("userProfiles") ?: JSONObject()
            val profiles = stored.keys().asSequence().mapNotNull { id ->
                val data = stored.optJSONObject(id) ?: return@mapNotNull null
                AccountProfile(
                    id = id,
                    name = data.stringOrNull("name") ?: "Profile",
                    hasPin = data.optBoolean("hasPin", false),
                    canManageAddons = data.optBoolean("canManageAddons", id == masterId),
                    avatar = if (data.isNull("avatar")) null else data.optInt("avatar"),
                    gravatar = data.stringOrNull("gravatar"),
                    isMaster = id == masterId,
                    isCurrent = id == currentId,
                )
            }.toMutableList()
            if (masterId.isNotEmpty() && profiles.none { it.isMaster }) {
                profiles += AccountProfile(
                    id = masterId,
                    name = owner.optString("email").substringBefore('@').ifEmpty { "Admin" },
                    hasPin = false,
                    canManageAddons = true,
                    avatar = null,
                    gravatar = null,
                    isMaster = true,
                    isCurrent = masterId == currentId,
                )
            }
            return profiles.sortedWith(compareByDescending<AccountProfile> { it.isMaster }.thenBy { it.name.lowercase() })
        }

        private fun JSONObject.stringOrNull(key: String): String? =
            if (isNull(key)) null else optString(key).ifEmpty { null }
    }
}

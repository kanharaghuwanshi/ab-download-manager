package com.abdownloadmanager.selfupdate

import io.github.z4kn4fein.semver.Version
import io.github.z4kn4fein.semver.toVersionOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** MyIDM (D-047): what a release offers. Written and signed by `scripts/myidm/UpdateManifest.java`. */
@Serializable
data class UpdateManifest(
    val schema: Int,
    val version: String,
    val channel: String = "stable",
    val date: String = "",
    val notes: String = "",
    val pageUrl: String,
    val packages: List<UpdatePackage>,
) {
    val parsedVersion: Version
        get() = version.toVersionOrNull() ?: throw UpdateException("The update has an invalid version: $version")
}

@Serializable
data class UpdatePackage(
    val platform: String,
    val arch: String,
    /** "installer" is the only kind the app can install */
    val kind: String,
    val name: String,
    val url: String,
    val size: Long,
    val sha256: String,
)

/** The published file: the manifest as base64 and its signature in one file, so the two can't get out of step. */
@Serializable
data class SignedManifest(val payload: String, val signature: String)

/** A problem with a message for the user. */
class UpdateException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Accepts only manifests signed with the private key that stays on the release PC. The manifest holds the SHA-256 of the
 * package, so a package that matches it is the one we published, whoever served the files.
 */
class ManifestVerifier(publicKeyBase64: String, private val allowHttp: Boolean = false) {
    private val publicKey = KeyFactory.getInstance("Ed25519")
        .generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(publicKeyBase64)))

    fun open(text: String): UpdateManifest {
        val bytes = try {
            val signed = json.decodeFromString<SignedManifest>(text)
            val payload = Base64.getDecoder().decode(signed.payload)
            val valid = Signature.getInstance("Ed25519").run {
                initVerify(publicKey)
                update(payload)
                verify(Base64.getDecoder().decode(signed.signature))
            }
            if (!valid) throw UpdateException("The update information is not signed by MyIDM. It was ignored.")
            payload
        } catch (e: UpdateException) {
            throw e
        } catch (e: Exception) { // not JSON, not base64, malformed signature
            throw UpdateException("The update information could not be read.", e)
        }
        val manifest = try {
            json.decodeFromString<UpdateManifest>(bytes.decodeToString())
        } catch (e: SerializationException) {
            throw UpdateException("The update information could not be read.", e)
        }
        if (manifest.schema != SCHEMA) {
            throw UpdateException("This version is too old to update itself. Install the new version from the website.")
        }
        manifest.parsedVersion
        manifest.packages.forEach(::validate)
        return manifest
    }

    private fun validate(item: UpdatePackage) {
        val ok = SAFE_NAME.matches(item.name) && SHA256.matches(item.sha256) && item.size > 0 &&
                (item.url.startsWith("https://") || allowHttp)
        if (!ok) throw UpdateException("The update information is not valid.")
    }

    companion object {
        const val SCHEMA = 1
        private val json = Json { ignoreUnknownKeys = true }
        private val SAFE_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]*\\.(exe|zip)")
        private val SHA256 = Regex("[0-9a-f]{64}")
    }
}

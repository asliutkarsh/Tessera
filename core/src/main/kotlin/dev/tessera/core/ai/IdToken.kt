package dev.tessera.core.ai

import kotlinx.serialization.json.JsonElement
import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/** Who signed in, once [verify] has made sure that OpenAI says so, to this app, about this very sign-in. */
internal class IdToken private constructor(val subject: String, val email: String?) {
    companion object {
        /** Clocks on phones are not always exact. */
        private const val LEEWAY_SECONDS = 120

        fun verify(token: String, keys: List<JsonElement>, clientId: String, nonce: String): IdToken {
            val parts = token.split('.')
            val header = parts.getOrNull(0)?.let(::decode)?.let { parseOrNull(it.decodeToString()) }
            val signature = parts.getOrNull(2)?.let(::decode)
            if (parts.size != 3 || signature == null || header.at("alg").string != "RS256") throw notVerified()

            val signed = "${parts[0]}.${parts[1]}".toByteArray()
            val id = header.at("kid").string
            val isGenuine = keys.filter { id == null || it.at("kid").string == id }
                .mapNotNull(::publicKey)
                .any { isSignedBy(it, signed, signature) }
            if (!isGenuine) throw notVerified()

            val claims = decode(parts[1])?.let { parseOrNull(it.decodeToString()) }
            val audience = claims.at("aud").let { aud -> aud.items.ifEmpty { listOfNotNull(aud) } }.mapNotNull { it.string }
            val party = claims.at("azp").string
            val subject = claims.at("sub").string
            val isMeantForUs = claims.at("iss").string == ChatGptAuth.ISSUER && clientId in audience &&
                (if (party == null) audience.size == 1 else party == clientId)
            if (!isMeantForUs || claims.at("nonce").string != nonce || subject.isNullOrEmpty()) throw notVerified()

            val expires = claims.at("exp").string?.toBigDecimalOrNull()?.toLong() ?: 0
            if (expires + LEEWAY_SECONDS < System.currentTimeMillis() / 1000) {
                throw AiException("The ChatGPT sign-in has already expired. Check that the date and time of this phone are right, then try again.")
            }
            return IdToken(subject, claims.at("email").string)
        }

        private fun publicKey(key: JsonElement): PublicKey? {
            if (key.at("kty").string != "RSA" || key.at("use").string !in listOf(null, "sig")) return null
            val modulus = key.at("n").string?.let(::decode) ?: return null
            val exponent = key.at("e").string?.let(::decode) ?: return null
            return try {
                KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(BigInteger(1, modulus), BigInteger(1, exponent)))
            } catch (_: GeneralSecurityException) {
                null
            }
        }

        private fun isSignedBy(key: PublicKey, data: ByteArray, signature: ByteArray) = try {
            Signature.getInstance("SHA256withRSA").run {
                initVerify(key)
                update(data)
                verify(signature)
            }
        } catch (_: GeneralSecurityException) {
            false
        }

        private fun decode(text: String): ByteArray? = try {
            Base64.getUrlDecoder().decode(text)
        } catch (_: IllegalArgumentException) {
            null
        }

        private fun notVerified() = AiException("The answer from ChatGPT could not be verified, so nothing was connected. Try again.")
    }
}

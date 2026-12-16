package dev.apkcontainer.packager

import dev.apkcontainer.format.Sha256
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Date
import java.util.concurrent.TimeUnit

/** The key + certificate used to sign generated host APKs. */
class SigningIdentity(val privateKey: PrivateKey, val certificate: X509Certificate) {
    val certificateSha256: String get() = Sha256.of(certificate.encoded)
    val subject: String get() = certificate.subjectX500Principal.name

    companion object {
        private const val ALIAS = "apkcontainer"

        /** Generates a fresh RSA-2048 key and a self-signed certificate valid for 30 years. */
        fun generate(commonName: String = "APK Virtual Container user key"): SigningIdentity {
            val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, SecureRandom()) }
            val kp = kpg.generateKeyPair()
            val name = X500Name("CN=${commonName.replace(Regex("[,=+<>#;\"\\\\]"), " ")}, O=APK Virtual Container")
            val now = System.currentTimeMillis()
            val builder = JcaX509v3CertificateBuilder(
                name, BigInteger(64, SecureRandom()).abs().add(BigInteger.ONE),
                Date(now - TimeUnit.DAYS.toMillis(1)), Date(now + TimeUnit.DAYS.toMillis(365L * 30)),
                name, kp.public,
            )
            val signer = JcaContentSignerBuilder("SHA256withRSA").build(kp.private)
            val cert = JcaX509CertificateConverter().getCertificate(builder.build(signer))
            return SigningIdentity(kp.private, cert)
        }

        fun saveTo(file: File, password: CharArray, identity: SigningIdentity) {
            val ks = KeyStore.getInstance("PKCS12").apply { load(null, null) }
            ks.setKeyEntry(ALIAS, identity.privateKey, password, arrayOf(identity.certificate))
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.outputStream().use { ks.store(it, password) }
            require(tmp.renameTo(file)) { "Could not write keystore" }
        }

        fun loadFrom(file: File, password: CharArray): SigningIdentity {
            val ks = KeyStore.getInstance("PKCS12")
            file.inputStream().use { ks.load(it, password) }
            val key = ks.getKey(ALIAS, password) as PrivateKey
            val cert = ks.getCertificate(ALIAS) as X509Certificate
            return SigningIdentity(key, cert)
        }
    }
}

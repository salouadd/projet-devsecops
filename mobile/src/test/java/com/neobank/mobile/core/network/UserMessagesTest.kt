package com.neobank.mobile.core.network

import com.neobank.mobile.feature.update.ui.updateErrorMessage
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.Files
import java.security.KeyStore
import java.security.cert.CertificateException
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

class UserMessagesTest {

    private val ssl = "Connexion non sécurisée. Changez de réseau Wi-Fi ou désactivez votre VPN ou proxy, puis réessayez."
    private val offline = "Connexion impossible. Vérifiez votre accès à Internet."
    private val other = "Une erreur est survenue. Réessayez plus tard."

    @Test
    fun `erreur SSL ou certificat`() {
        assertEquals(ssl, UserMessages.of(SSLHandshakeException("CertPathValidatorException: Trust anchor not found")))
        assertEquals(ssl, UserMessages.of(SSLPeerUnverifiedException("Certificate pinning failure!")))
        assertEquals(ssl, UserMessages.of(IOException("x", CertificateException("Pin verification failed"))))
    }

    @Test
    fun `une erreur SSL n'est jamais masquee par un echec reseau`() {
        val error = ConnectException("refused").apply { addSuppressed(SSLHandshakeException("bad cert")) }
        assertEquals(ssl, UserMessages.of(error))
    }

    @Test
    fun `pas d'Internet ou delai depasse`() {
        assertEquals(offline, UserMessages.of(UnknownHostException("Unable to resolve host \"tadbir\"")))
        assertEquals(offline, UserMessages.of(ConnectException("Failed to connect")))
        assertEquals(offline, UserMessages.of(SocketTimeoutException("timeout")))
    }

    @Test
    fun `autre erreur`() {
        assertEquals(other, UserMessages.of(IllegalStateException("NullPointer in Foo")))
        assertEquals(other, UserMessages.of(IOException("unexpected end of stream")))
        assertEquals(other, UserMessages.of(ApiException(500, ApiError("INTERNAL_ERROR", "SELECT * FROM users"))))
    }

    @Test
    fun `le texte du serveur n'est jamais repris`() {
        listOf("UNAUTHORIZED", "BAD_REQUEST", "CONFLICT", "SERVICE_UNAVAILABLE", "INCONNU").forEach {
            assertFalse(UserMessages.of(ApiException(400, ApiError(it, "raw server text"))).contains("raw"))
        }
    }

    @Test
    fun `cause en boucle - pas de blocage`() {
        val a = IOException("a")
        val b = IOException("b", a)
        a.initCause(b)
        assertEquals(other, UserMessages.of(a))
    }

    @Test
    fun `mise a jour refusee - sans detail technique`() {
        val shown = updateErrorMessage(SecurityException("SHA-256 checksum mismatch! Expected: abc"))
        assertEquals("Mise à jour refusée : le fichier n'a pas passé le contrôle de sécurité.", shown)
        assertEquals(ssl, updateErrorMessage(SSLHandshakeException("x")))
    }

    // Vraies erreurs produites par OkHttp

    private fun failure(url: String): IOException {
        val client = OkHttpClient.Builder().readTimeout(1, TimeUnit.SECONDS).build()
        return assertThrows(IOException::class.java) { client.newCall(Request.Builder().url(url).build()).execute() }
    }

    @Test
    fun `OkHttp - certificat auto-signe, comme un proxy qui intercepte`() {
        MockWebServer().use { server ->
            server.useHttps(selfSigned().socketFactory, false)
            server.enqueue(MockResponse().setBody("ne doit jamais être lu"))
            server.start()
            assertEquals(ssl, UserMessages.of(failure(server.url("/").toString())))
            assertEquals("aucune requête ne doit partir", 0, server.requestCount)
        }
    }

    /** Certificat créé par le keytool du JDK : aucune clé privée dans le dépôt, aucune dépendance en plus. */
    private fun selfSigned(): SSLContext {
        val dir = Files.createTempDirectory("tls").toFile()
        try {
            val store = File(dir, "k.p12")
            val exit = ProcessBuilder(
                File(System.getProperty("java.home"), "bin/keytool").path, "-genkeypair", "-alias", "k",
                "-keyalg", "EC", "-dname", "CN=localhost", "-ext", "SAN=dns:localhost,ip:127.0.0.1",
                "-storetype", "PKCS12", "-keystore", store.path, "-storepass", "test-only"
            ).redirectErrorStream(true).redirectOutput(File(dir, "log")).start().waitFor()
            assertEquals(File(dir, "log").readText(), 0, exit)
            val password = "test-only".toCharArray()
            val keys = KeyStore.getInstance("PKCS12").apply { store.inputStream().use { load(it, password) } }
            val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
                .apply { init(keys, password) }
            return SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `OkHttp - delai depasse puis serveur injoignable`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.start()
        val url = server.url("/").toString()
        assertEquals(offline, UserMessages.of(failure(url)))
        server.shutdown()
        assertEquals(offline, UserMessages.of(failure(url)))
    }

    /** Empêche de réintroduire l'affichage d'un message brut. */
    @Test
    fun `aucun message d'exception lu dans le code de l'app`() {
        val root = File("src/main/java")
        assertTrue("dossier introuvable : ${root.absolutePath}", root.isDirectory)
        val raw = Regex("""localizedMessage|\b(e|ex|err|error|exception|cacheEx|apiEx)\??\.message\b|apiError\??\.message""")
        val offenders = root.walkTopDown()
            .filter { it.extension == "kt" && it.name != "ApiError.kt" }
            .filter { raw.containsMatchIn(it.readText()) }
            .map { it.name }.toList()
        assertEquals(emptyList<String>(), offenders)
    }
}

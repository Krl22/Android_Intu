package com.intu.taxi

import com.intu.taxi.auth.authErrorMessageFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthErrorsTest {
    private val generic = "No se pudo completar la verificación. Revisa tu conexión e intenta de nuevo."
    private fun message(code: String? = null, firebase: String? = null, own: String? = null, linking: Boolean = false) =
        authErrorMessageFor(code, firebase, own, linking)

    @Test fun recaptchaClosedOrBrokenGetsAnActionableMessage() {
        assertTrue(message("ERROR_WEB_CONTEXT_CANCELED", "canceled").contains("No soy un robot"))
        assertTrue(message("ERROR_WEB_INTERNAL_ERROR", "x").contains("Actualiza Google Chrome"))
    }

    @Test fun unknownAuthErrorShowsItsCode() {
        assertEquals("$generic (Código: ERROR_SOMETHING_NEW)", message("ERROR_SOMETHING_NEW", "detail"))
    }

    @Test fun internalFirebaseErrorShowsTheBracketedReasonOrTheMessage() {
        assertEquals("$generic (Código: BILLING_NOT_ENABLED)", message(firebase = "An internal error has occurred. [ BILLING_NOT_ENABLED ]"))
        assertEquals("$generic (Código: Something odd)", message(firebase = "Something odd"))
    }

    @Test fun errorCode39OffersAnotherWayInInsteadOfBlamingTheConnection() {
        val signIn = "Por ahora no podemos enviar el SMS a este número. No es tu conexión: entra con Google. (Código: 39)"
        assertEquals(signIn, message(firebase = "An internal error has occurred. [ Error code:39 ]"))
        assertEquals(signIn, message(firebase = "Error code: 39"))
        assertEquals("Por ahora no podemos enviar el SMS a este número. No es tu conexión: puedes verificarlo más adelante. (Código: 39)",
            message(firebase = "Error code: 39", linking = true))
        assertEquals("$generic (Código: Error code:390)", message(firebase = "[ Error code:390 ]"))
    }

    @Test fun knownCodesOwnMessagesAndUnknownErrorsKeepTheirText() {
        assertEquals("El código venció. Solicita uno nuevo.", message("ERROR_SESSION_EXPIRED", "x"))
        assertTrue(message("ERROR_CREDENTIAL_ALREADY_IN_USE", linking = true).startsWith("Este número o Google ya pertenece"))
        assertEquals("Tu sesión cambió.", message(own = "Tu sesión cambió."))
        assertEquals(generic, message())
    }
}

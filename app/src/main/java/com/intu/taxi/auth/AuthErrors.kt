package com.intu.taxi.auth

import com.google.firebase.FirebaseException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuthException

fun authErrorMessage(error: Throwable, linking: Boolean = false): String {
    if (error is FirebaseNetworkException) return "No hay conexión. Revisa tu internet e intenta de nuevo."
    if (error is FirebaseTooManyRequestsException) return "Se hicieron demasiados intentos. Espera unos minutos antes de volver a intentarlo."
    return authErrorMessageFor(
        code = (error as? FirebaseAuthException)?.errorCode,
        firebaseMessage = (error as? FirebaseException)?.message,
        ownMessage = if (error is IllegalStateException || error is IllegalArgumentException) {
            error.message ?: "No se pudo completar la verificación."
        } else null,
        linking = linking,
    )
}

/**
 * Texto para el usuario a partir de los datos del error (separado de los tipos de Firebase para probarlo en la JVM).
 * [ownMessage] es el mensaje de nuestras propias validaciones (IllegalState/IllegalArgument), que ya está en español.
 */
internal fun authErrorMessageFor(code: String?, firebaseMessage: String?, ownMessage: String?, linking: Boolean): String =
    when (code) {
        "ERROR_INVALID_VERIFICATION_CODE" -> "El código no es correcto. Revisa los 6 dígitos del SMS e intenta de nuevo."
        "ERROR_SESSION_EXPIRED", "ERROR_INVALID_VERIFICATION_ID" -> "El código venció. Solicita uno nuevo."
        "ERROR_INVALID_PHONE_NUMBER", "ERROR_MISSING_PHONE_NUMBER" -> "Ingresa un celular válido. En Perú son 9 dígitos y comienza con 9."
        "ERROR_CREDENTIAL_ALREADY_IN_USE", "ERROR_EMAIL_ALREADY_IN_USE", "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL" ->
            if (linking) "Este número o Google ya pertenece a otra cuenta de Intu. No se vinculó ni se cambiaron tus datos. Entra con ese método para acceder a la otra cuenta."
            else "Este acceso pertenece a una cuenta que usa otro método. Entra con el método original y vincúlalo desde Cuenta."
        "ERROR_PROVIDER_ALREADY_LINKED" -> "Este método ya está vinculado a tu cuenta."
        "ERROR_REQUIRES_RECENT_LOGIN" -> "Por seguridad, vuelve a iniciar sesión con tu método actual antes de vincular o cambiar tus accesos."
        "ERROR_USER_MISMATCH" -> "Ese código pertenece a otro número. Usa el número de esta cuenta o vuelve al inicio de sesión."
        "ERROR_OPERATION_NOT_ALLOWED" -> "Este método de acceso no está disponible. Contacta con soporte de Intu."
        "ERROR_QUOTA_EXCEEDED", "ERROR_TOO_MANY_REQUESTS" -> "No se pueden enviar más códigos por ahora. Intenta más tarde."
        "ERROR_APP_NOT_AUTHORIZED", "ERROR_INVALID_APP_CREDENTIAL", "ERROR_MISSING_APP_CREDENTIAL", "ERROR_CAPTCHA_CHECK_FAILED" ->
            "No pudimos verificar esta instalación de Intu. Actualiza la app e intenta de nuevo."
        "ERROR_USER_DISABLED" -> "Esta cuenta está deshabilitada. Contacta con soporte de Intu."
        // Fuera de Google Play, Firebase confirma la app con «No soy un robot» (reCAPTCHA) en el navegador.
        "ERROR_WEB_CONTEXT_CANCELED", "ERROR_WEB_CONTEXT_ALREADY_PRESENTED" ->
            "Se cerró la verificación «No soy un robot» antes de terminar. Toca Enviar código y complétala en la página que se abre."
        "ERROR_WEB_INTERNAL_ERROR", "ERROR_WEB_NETWORK_REQUEST_FAILED", "ERROR_WEB_STORAGE_UNSUPPORTED" ->
            "No se pudo abrir la verificación «No soy un robot». Actualiza Google Chrome (o tu navegador) e intenta de nuevo."
        // Firebase no documenta «Error code:39»: su servidor acepta la app pero se niega a enviar el SMS a ese
        // número. Puede afectar a un operador o a un país entero, así que no culpamos a la persona ni a su conexión.
        else -> if (firebaseMessage != null && errorCode39.containsMatchIn(firebaseMessage))
            if (linking) "Por ahora no podemos enviar el SMS a este número. No es tu conexión: puedes verificarlo más adelante. (Código: 39)"
            else "Por ahora no podemos enviar el SMS a este número. No es tu conexión: entra con Google. (Código: 39)"
        else ownMessage
            ?: "No se pudo completar la verificación. Revisa tu conexión e intenta de nuevo.${errorReference(code, firebaseMessage)}"
    }

private val errorCode39 = Regex("Error code:\\s*39\\b")
private val bracketedReason = Regex("\\[\\s*([^\\]]{1,80}?)\\s*]")

/**
 * Referencia corta del error real para soporte: el código de Firebase Auth o el motivo entre corchetes que
 * Firebase añade a sus errores internos (por ejemplo «[ BILLING_NOT_ENABLED ]»). Vacía si no hay nada útil.
 */
private fun errorReference(code: String?, firebaseMessage: String?): String {
    val message = firebaseMessage?.takeIf { it.isNotBlank() }
    val reference = code?.takeIf { it.isNotBlank() }
        ?: message?.let { bracketedReason.find(it)?.groupValues?.get(1) }
        ?: message?.take(80)
        ?: return ""
    return " (Código: $reference)"
}

package com.intu.taxi

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.intu.taxi.repositories.GuideBusiness
import com.intu.taxi.ui.screens.AdminGuideContent
import com.intu.taxi.ui.screens.AdminPanelTheme
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Comercio ficticio: no lee ni cambia nada en el servidor. */
class AdminGuideEditTest {
    @get:Rule val compose = createComposeRule()
    private var saved: JSONObject? = null
    private var onSave: () -> Unit = {}

    private var busy by mutableStateOf<String?>(null)
    private var error by mutableStateOf<String?>(null)

    private fun openEditor() {
        val business = GuideBusiness("qa", "Comercio de prueba", "servicios", "", "Jr. Ejemplo 100", "Satipo",
            -11.2521, -74.6382, "Contacto QA", "999888777", false, "qa@example.test", "https://facebook.com/equivocado", "gratis",
            "published", false, "", "2026-12-29T15:00:00Z")
        compose.setContent { AdminPanelTheme {
            AdminGuideContent(listOf(business), error, busy, {}, { _, patch, _ -> saved = patch; onSave() }, {})
        } }
        compose.onNodeWithText("Publicados (1)").performClick()
        compose.onNodeWithText("Editar").performScrollTo().performClick()
    }

    @Test fun wrongFacebookLinkIsCorrectedWithoutTouchingTheRest() {
        openEditor()
        compose.onNodeWithTag("guide-edit-link").performScrollTo().performTextReplacement("facebook")
        captureNativeScreenshot(compose, "guia-editar-enlace.png")
        compose.onNodeWithText("Guardar").performClick()
        compose.onNodeWithTag("guide-edit-problem").assertIsDisplayed()
        assertNull(saved)
        compose.onNodeWithTag("guide-edit-link").performTextReplacement("facebook.com/correcto")
        compose.onNodeWithText("Guardar").performClick()
        compose.runOnIdle { assertEquals("{\"social_url\":\"https:\\/\\/facebook.com\\/correcto\"}", saved.toString()) }
    }

    @Test fun instagramAndTiktokAreAddedNextToFacebook() {
        openEditor()
        compose.onNodeWithTag("guide-edit-instagram").performScrollTo().performTextInput("facebook.com/x")
        compose.onNodeWithText("Guardar").performClick()
        compose.onNodeWithTag("guide-edit-problem").assertTextContains("Instagram", substring = true)
        assertNull(saved)
        compose.onNodeWithTag("guide-edit-instagram").performTextReplacement("@negocio.qa")
        compose.onNodeWithTag("guide-edit-tiktok").performScrollTo().performTextInput("tiktok.com/@negocioqa")
        captureNativeScreenshot(compose, "guia-editar-redes.png")
        compose.onNodeWithText("Guardar").performClick()
        compose.runOnIdle {
            val patch = saved!!
            assertEquals(setOf("instagram_url", "tiktok_url"), patch.keys().asSequence().toSet())
            assertEquals("https://www.instagram.com/negocio.qa/", patch.getString("instagram_url"))
            assertEquals("https://tiktok.com/@negocioqa", patch.getString("tiktok_url"))
        }
    }

    @Test fun everyContactFieldCanBeEdited() {
        openEditor()
        compose.onNodeWithText("Pangoa").performScrollTo().performClick()
        compose.onNodeWithText("Contacto QA").performScrollTo().performTextReplacement("Luz QA")
        compose.onNodeWithTag("guide-edit-phone").performScrollTo().performTextReplacement("+51 912 345 678")
        captureNativeScreenshot(compose, "guia-editar-contacto.png")
        compose.onNodeWithTag("guide-edit-email").performScrollTo().performTextClearance()
        compose.onNodeWithText("Nota interna (precio acordado, etc.)").performScrollTo()
        compose.onNodeWithText("Quiere destacado (pago)").performScrollTo().performClick()
        compose.onNodeWithText("Guardar").performClick()
        compose.runOnIdle {
            val patch = saved!!
            assertEquals(setOf("locality", "contact_name", "phone", "email", "interest"), patch.keys().asSequence().toSet())
            assertEquals("Pangoa", patch.getString("locality"))
            assertEquals("Luz QA", patch.getString("contact_name"))
            assertEquals("+51912345678", patch.getString("phone"))
            assertEquals("", patch.getString("email"))
            assertEquals("destacado", patch.getString("interest"))
        }
    }

    @Test fun failedSaveKeepsWhatWasTypedAndClosesOnlyWhenSaved() {
        openEditor()
        compose.onNodeWithTag("guide-edit-link").performScrollTo().performTextReplacement("facebook.com/correcto")
        compose.runOnIdle { onSave = { busy = "qa"; error = null } }
        compose.onNodeWithText("Guardar").performClick()
        compose.onNodeWithText("Guardando…").assertIsNotEnabled()
        compose.runOnIdle { error = "Sin conexión"; busy = null }
        compose.onNodeWithTag("guide-edit-problem").assertTextEquals("Sin conexión")
        compose.onNodeWithTag("guide-edit-link").assertTextContains("facebook.com/correcto")
        compose.onNodeWithText("Guardar").performClick()
        compose.runOnIdle { busy = null }
        compose.waitForIdle()
        compose.onNodeWithText("Editar comercio").assertDoesNotExist()
    }
}

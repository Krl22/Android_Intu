package com.intu.taxi

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import org.junit.Rule
import org.junit.Test

/** The verified flow keeps using the plain route; «Verificar después» adds the typed number. */
class ProfileCompletionRouteTest {
    @get:Rule val compose = createComposeRule()

    @Test fun plainRouteUsesDefaultsAndVerifyLaterKeepsThePlusSign() {
        lateinit var nav: NavHostController
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = "start") {
                composable("start") { Text("start") }
                composable(PROFILE_COMPLETION_ROUTE, arguments = ProfileCompletionArguments) { entry ->
                    Text("${entry.arguments?.getBoolean("verifyLater")}|${entry.arguments?.getString("phone")}")
                }
            }
        }
        compose.runOnIdle { nav.navigate("profile_completion_phone") }
        compose.onNodeWithText("false|").assertIsDisplayed()
        compose.runOnIdle { nav.popBackStack(); nav.navigate(verifyLaterRoute("+51987654321")) }
        compose.onNodeWithText("true|+51987654321").assertIsDisplayed()
        compose.runOnIdle { nav.popBackStack(); nav.navigate(verifyLaterRoute("")) }
        compose.onNodeWithText("true|").assertIsDisplayed()
    }
}

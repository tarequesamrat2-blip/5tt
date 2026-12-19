package com.example

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.credentials.CredentialManager
import androidx.test.core.app.ApplicationProvider
import com.example.ui.StartupDiagnostics
import com.example.ui.StartupErrorScreen
import com.example.ui.auth.onGoogleSignInClicked
import com.example.ui.theme.NexusAiTheme
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NexusStartupCrashGuardRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        StartupDiagnostics.clearLastCrash(context)
    }

    @Test
    fun `manifest exposes exported MAIN LAUNCHER intent for MainActivity`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            setPackage(context.packageName)
        }
        val resolved = context.packageManager.queryIntentActivities(launcherIntent, 0)
        assertTrue("Expected at least one launcher activity", resolved.isNotEmpty())
        val mainEntry = resolved.firstOrNull { it.activityInfo.name == MainActivity::class.java.name }
        assertNotNull("Expected MainActivity as MAIN/LAUNCHER", mainEntry)
        assertTrue("MainActivity must be exported", mainEntry!!.activityInfo.exported)
    }

    @Test
    fun `StartupErrorScreen renders clear guidance copy and retry controls`() {
        var retried = false
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (_, issue) = StartupDiagnostics.resolveFirebaseAuthOrIssue(
            context = context,
            existingAppsProvider = { emptyList() },
            appInitializer = { null }
        )
        assertNotNull("Expected missing-Firebase StartupIssue", issue)

        composeRule.setContent {
            NexusAiTheme(darkTheme = true) {
                StartupErrorScreen(
                    issue = issue!!,
                    onRetry = { retried = true }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("startup_error_screen").assertIsDisplayed()
        composeRule.onNodeWithText("Firebase Configuration Missing").assertIsDisplayed()
        composeRule.onNodeWithTag("startup_copy_error_button").assertIsDisplayed()
        composeRule.onNodeWithTag("startup_retry_button").assertIsDisplayed().performClick()
        assertTrue(retried)
    }

    @Test
    fun `StartupDiagnostics persists reads and clears crash summary`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertNull(StartupDiagnostics.readLastCrash(context))

        StartupDiagnostics.persistCrash(
            context = context,
            threadName = "main",
            throwable = IllegalStateException("Simulated startup failure")
        )

        val issue = StartupDiagnostics.readLastCrash(context)
        assertNotNull(issue)
        assertTrue(issue!!.isPreviousCrash)
        assertTrue(issue.technicalDetails.contains("IllegalStateException"))
        assertTrue(issue.technicalDetails.contains("Simulated startup failure"))

        StartupDiagnostics.clearLastCrash(context)
        assertNull(StartupDiagnostics.readLastCrash(context))
    }

    @Test
    fun `onGoogleSignInClicked reports missing Firebase config gracefully without throwing`() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().get()
        FirebaseApp.getApps(activity).toList().forEach { app ->
            runCatching { app.delete() }
        }
        var reportedError: String? = null

        onGoogleSignInClicked(
            context = activity,
            credentialManager = CredentialManager.create(activity),
            onAuthSuccess = {},
            onAuthError = { reportedError = it },
            scope = CoroutineScope(Dispatchers.Unconfined)
        )

        assertNotNull(reportedError)
        assertTrue(
            "Expected helpful Firebase/config error, got: $reportedError",
            reportedError!!.contains("Firebase", ignoreCase = true) ||
                reportedError!!.contains("default_web_client_id", ignoreCase = true)
        )
    }

    @Test
    fun `MainActivity launches cleanly without crashing even when FirebaseApp is absent`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        FirebaseApp.getApps(context).toList().forEach { app ->
            runCatching { app.delete() }
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        assertNotNull(activity)
        assertEquals("com.aistudio.nexusai.krmzpq", activity.packageName)
        controller.pause().stop().destroy()
    }
}

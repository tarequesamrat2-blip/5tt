package com.example

import android.content.Context
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import androidx.test.core.app.ApplicationProvider
import com.example.ui.auth.formatGoogleSignInError
import com.example.ui.auth.isLikelyPlayServicesRejection
import com.example.ui.auth.resolveDefaultWebClientId
import com.google.firebase.auth.FirebaseAuthException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NexusAuthFlowRobolectricTest {

    @Test
    fun `isLikelyPlayServicesRejection flags OAuth and reauth errors without flagging user cancels`() {
        assertTrue(isLikelyPlayServicesRejection("[16] Account reauth failed."))
        assertTrue(isLikelyPlayServicesRejection("[28444] Developer console is not set up correctly."))
        assertTrue(isLikelyPlayServicesRejection("DEVELOPER_ERROR during sign in"))
        assertTrue(isLikelyPlayServicesRejection("Status code [10]"))

        assertFalse(isLikelyPlayServicesRejection("activity is cancelled by the user."))
        assertFalse(isLikelyPlayServicesRejection("User canceled"))
        assertFalse(isLikelyPlayServicesRejection(""))
        assertFalse(isLikelyPlayServicesRejection(null))
    }

    @Test
    fun `formatGoogleSignInError returns actionable messages for OAuth Firebase and generic failures`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        val devErr = GetCredentialCancellationException("[28444] Developer console is not set up correctly.")
        val devMsg = formatGoogleSignInError(context, devErr)
        assertTrue("Expected SHA-1 guidance, got: $devMsg", devMsg.contains("SHA-1", ignoreCase = true))
        assertTrue("Expected package name, got: $devMsg", devMsg.contains(context.packageName))

        val reauthErr = GetCredentialCancellationException("[16] Account reauth failed.")
        val reauthMsg = formatGoogleSignInError(context, reauthErr)
        assertTrue("Expected OAuth/SHA-1 guidance, got: $reauthMsg", reauthMsg.contains("OAuth/SHA-1"))

        val disabledErr = FirebaseAuthException("ERROR_OPERATION_NOT_ALLOWED", "Google sign-in disabled")
        val disabledMsg = formatGoogleSignInError(context, disabledErr)
        assertTrue(disabledMsg.contains("ERROR_OPERATION_NOT_ALLOWED"))
        assertTrue(disabledMsg.contains("Sign-in method", ignoreCase = true))

        val noCredMsg = formatGoogleSignInError(context, NoCredentialException("No credentials available"))
        assertTrue(noCredMsg.contains("SHA-1", ignoreCase = true))

        val genericMsg = formatGoogleSignInError(context, IllegalStateException("Unexpected token failure"))
        assertTrue(genericMsg.contains("IllegalStateException"))
        assertTrue(genericMsg.contains("Unexpected token failure"))
    }

    @Test
    fun `default_web_client_id resolves to a valid Google Web OAuth client ID`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clientId = resolveDefaultWebClientId(context)
        assertNotNull("Expected default_web_client_id from google-services.json", clientId)
        assertTrue(
            "Expected .apps.googleusercontent.com Web OAuth client ID",
            clientId!!.endsWith(".apps.googleusercontent.com")
        )
    }
}

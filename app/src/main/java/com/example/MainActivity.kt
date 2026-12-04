package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.OxyCrashGuard
import com.example.core.configureAppCheck
import com.example.data.OxySettingsRepository
import com.example.data.model.OxyThemeMode
import com.example.ui.OxyRootApp
import com.example.ui.auth.AuthScreen
import com.example.ui.theme.OxyTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Install crash guard & configure Firebase App Check BEFORE UI, ViewModels, or Firebase calls
        OxyCrashGuard.install(this)
        configureAppCheck(this, intent)

        val settingsRepo = OxySettingsRepository(applicationContext)

        // STEP 2: Enable Edge-to-Edge system bars (updated dynamically below per theme)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        // STEP 3: Render Auth-Gated Compose UI with reactive 3-mode Theme
        setContent {
            val settings by settingsRepo.settingsFlow.collectAsStateWithLifecycle(
                initialValue = com.example.data.model.OxySettings()
            )
            val isLightTheme = settings.themeMode.isLight

            LaunchedEffect(isLightTheme) {
                if (isLightTheme) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
                    )
                }
            }

            OxyTheme(themeMode = settings.themeMode) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = OxyTheme.palette.bg
                ) {
                    OxyAuthGate(settingsRepository = settingsRepo)
                }
            }
        }
    }
}

@Composable
private fun OxyAuthGate(settingsRepository: OxySettingsRepository) {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    var guestMode by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
            if (auth.currentUser != null) {
                guestMode = false
            }
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose {
            Firebase.auth.removeAuthStateListener(listener)
        }
    }

    val user = currentUser
    when {
        user != null -> {
            key(user.uid) {
                OxyRootApp(
                    currentUserId = user.uid,
                    isGuestMode = false,
                    userEmail = user.email,
                    userDisplayName = user.displayName,
                    settingsRepository = settingsRepository,
                    onGoogleSignInFromGuest = {
                        guestMode = false
                        currentUser = Firebase.auth.currentUser
                    },
                    onExitGuestMode = { guestMode = false },
                    onSignedOut = {
                        guestMode = false
                        currentUser = null
                    }
                )
            }
        }

        guestMode -> {
            key("guest_local") {
                OxyRootApp(
                    currentUserId = "guest_local",
                    isGuestMode = true,
                    userEmail = null,
                    userDisplayName = "Guest",
                    settingsRepository = settingsRepository,
                    onGoogleSignInFromGuest = {
                        guestMode = false
                        currentUser = Firebase.auth.currentUser
                    },
                    onExitGuestMode = { guestMode = false },
                    onSignedOut = {
                        guestMode = false
                        currentUser = null
                    }
                )
            }
        }

        else -> {
            AuthScreen(
                onAuthSuccess = {
                    guestMode = false
                    currentUser = Firebase.auth.currentUser
                },
                onContinueAsGuest = {
                    guestMode = true
                }
            )
        }
    }
}

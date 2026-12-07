package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.OxyBackgroundTaskRuntime
import com.example.core.OxyCrashGuard
import com.example.core.configureAppCheck
import com.example.data.OxySettingsRepository
import com.example.data.model.LocalAccountProfile
import com.example.data.model.OxySettings
import com.example.ui.OxyRootApp
import com.example.ui.auth.AuthScreen
import com.example.ui.theme.OxyTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

    override fun onStart() {
        super.onStart()
        OxyBackgroundTaskRuntime.setAppInForeground(true)
    }

    override fun onStop() {
        super.onStop()
        OxyBackgroundTaskRuntime.setAppInForeground(false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        configureAppCheck(this, intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 0: Configure Firebase App Check with launch intent before any UI, ViewModel, or Firebase call
        configureAppCheck(this, intent)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        // STEP 1: Install crash guard before UI or ViewModels initialize
        OxyCrashGuard.install(this)

        val settingsRepo = OxySettingsRepository(applicationContext)

        // STEP 2: Enable Edge-to-Edge system bars (updated dynamically per theme)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        // STEP 3: Render Auth-Gated Offline-First Compose UI
        setContent {
            val settings by settingsRepo.settingsFlow.collectAsStateWithLifecycle(
                initialValue = OxySettings()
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
    val scope = rememberCoroutineScope()
    val localAccount by settingsRepository.localAccountFlow.collectAsStateWithLifecycle(
        initialValue = LocalAccountProfile()
    )
    var currentUser by remember {
        mutableStateOf(
            runCatching { Firebase.auth.currentUser }.getOrNull()
        )
    }

    DisposableEffect(Unit) {
        val auth = runCatching { Firebase.auth }.getOrNull()
        val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            currentUser = firebaseAuth.currentUser
        }
        auth?.addAuthStateListener(listener)
        onDispose {
            auth?.removeAuthStateListener(listener)
        }
    }

    val googleUser = currentUser
    when {
        googleUser != null -> {
            key("google_${googleUser.uid}") {
                OxyRootApp(
                    currentUserId = googleUser.uid,
                    isLocalAccount = false,
                    userEmail = googleUser.email,
                    userDisplayName = googleUser.displayName,
                    settingsRepository = settingsRepository,
                    onGoogleSignInFromLocal = {
                        currentUser = runCatching { Firebase.auth.currentUser }.getOrNull()
                    },
                    onSignedOut = {
                        scope.launch {
                            settingsRepository.signOutLocalAccount()
                        }
                        currentUser = null
                    }
                )
            }
        }

        localAccount.isSignedIn -> {
            key(localAccount.accountId) {
                OxyRootApp(
                    currentUserId = localAccount.accountId,
                    isLocalAccount = true,
                    userEmail = null,
                    userDisplayName = localAccount.displayName,
                    settingsRepository = settingsRepository,
                    onGoogleSignInFromLocal = {
                        scope.launch { settingsRepository.signOutLocalAccount() }
                        currentUser = runCatching { Firebase.auth.currentUser }.getOrNull()
                    },
                    onSignedOut = {
                        scope.launch { settingsRepository.signOutLocalAccount() }
                    }
                )
            }
        }

        else -> {
            AuthScreen(
                savedLocalName = localAccount.displayName,
                onLocalAccountSignIn = { name ->
                    scope.launch {
                        settingsRepository.signInLocalAccount(name)
                    }
                },
                onGoogleSignInSuccess = {
                    currentUser = runCatching { Firebase.auth.currentUser }.getOrNull()
                }
            )
        }
    }
}

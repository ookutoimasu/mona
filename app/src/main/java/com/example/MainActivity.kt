package com.example

import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.drive.GoogleDriveAuthManager
import com.example.i18n.AppLocaleManager
import com.example.ui.MonoAppScreen
import com.example.ui.MonoViewModel
import com.example.ui.theme.CircularRevealThemeHost
import com.example.ui.theme.MonoTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MonoViewModel by viewModels()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapBaseContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleOAuthIntent(intent)

        setContent {
            val prefs by viewModel.preferences.collectAsStateWithLifecycle()
            val activeLanguageTag by viewModel.activeLanguageTag.collectAsStateWithLifecycle()
            val baseConfig = LocalConfiguration.current
            val (localizedConfig, localizedActivityContext) = remember(activeLanguageTag, baseConfig) {
                AppLocaleManager.buildLocalizedActivityContext(
                    base = this@MainActivity,
                    baseConfig = baseConfig,
                    languageTag = activeLanguageTag,
                )
            }

            LaunchedEffect(prefs.isOledDark) {
                if (prefs.isOledDark) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
                    )
                }
            }

            CompositionLocalProvider(
                LocalContext provides localizedActivityContext,
                LocalConfiguration provides localizedConfig,
            ) {
                CircularRevealThemeHost(
                    isOledDark = prefs.isOledDark,
                    onCommitTheme = viewModel::setOledTheme,
                ) {
                    MonoTheme(isOledDark = prefs.isOledDark) {
                        MonoAppScreen(
                            viewModel = viewModel,
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.setAppForeground(true)
    }

    override fun onStop() {
        super.onStop()
        viewModel.setAppForeground(false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOAuthIntent(intent)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    if (viewModel.handleHardwareVolumeKey(+1)) return true
                }
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    if (viewModel.handleHardwareVolumeKey(-1)) return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleOAuthIntent(intent: Intent?) {
        val data = intent?.data ?: return
        if (GoogleDriveAuthManager.isOAuthRedirectUri(data)) {
            viewModel.handleDriveOAuthRedirect(data)
            intent.data = null
            return
        }
        if (viewModel.handleIncomingJamUri(data)) {
            intent.data = null
        }
    }
}

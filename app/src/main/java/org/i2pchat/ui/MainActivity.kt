package org.i2pchat.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import org.i2pchat.ChatService
import org.i2pchat.Engine

class MainActivity : ComponentActivity() {
    private val vm: MainVM by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ContextCompat.startForegroundService(this, Intent(this, ChatService::class.java))
        handleIntent(intent)

        setContent {
            val askNotif = androidx.activity.compose.rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
            LaunchedEffect(Unit) {
                if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            I2PTheme(vm.uiPreferences.theme, vm.uiPreferences.accent) {
                BackHandler(enabled = vm.route !is Route.Chats && vm.route !is Route.Onboarding) { vm.back() }
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    when (val r = vm.route) {
                        Route.Onboarding -> OnboardingScreen(vm)
                        Route.Chats -> ChatsScreen(vm)
                        is Route.Chat -> ChatScreen(vm, r.conv)
                        is Route.Add -> AddContactScreen(vm, r.prefill)
                        Route.Settings -> SettingsScreen(vm)
                        Route.Web -> WebInterfaceScreen(vm)
                        Route.Browser -> I2pBrowserScreen(vm)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        if (vm.route is Route.Onboarding) return
        val data = i?.data
        if (data != null && data.scheme == "i2pchat") vm.go(Route.Add(data.toString()))
        else if (i?.hasExtra("conv") == true) vm.go(Route.Chat(i.getLongExtra("conv", 0)))
    }

    override fun onStart() { super.onStart(); Engine.get(this).foreground = true }
    override fun onStop() { super.onStop(); Engine.get(this).foreground = false }
}

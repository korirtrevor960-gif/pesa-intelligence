package ke.pesa.intelligence

import android.app.KeyguardManager
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ke.pesa.intelligence.ui.PesaApp
import ke.pesa.intelligence.ui.theme.PesaTheme

class MainActivity : ComponentActivity() {
    private var locked by mutableStateOf(false)

    private val settings get() = (application as PesaApplication).container.settings

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The UI is dark-first, so system bars always use light icons.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        locked = settings.appLockEnabled
        setContent {
            PesaTheme {
                if (locked) LockScreen(onUnlocked = { locked = false }) else PesaApp()
            }
        }
    }

    /** Every time the app opens, look for M-Pesa messages the live receiver may have missed. */
    override fun onStart() {
        super.onStart()
        val app = application as PesaApplication
        app.scope.launch { app.container.catchUp.run() }
    }

    /** Relock whenever the app leaves the screen. Receiving SMS in the background is unaffected. */
    override fun onStop() {
        super.onStop()
        if (settings.appLockEnabled) locked = true
    }
}

@Composable
private fun LockScreen(onUnlocked: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) onUnlocked()
    }
    fun prompt() {
        @Suppress("DEPRECATION")
        val intent = keyguard.createConfirmDeviceCredentialIntent("Pesa Intelligence", "Unlock to see your finances")
        if (intent != null) launcher.launch(intent)
    }
    // If the phone no longer has a screen lock, there is nothing to ask for.
    LaunchedEffect(Unit) { if (!keyguard.isDeviceSecure) onUnlocked() else prompt() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Pesa Intelligence is locked", style = MaterialTheme.typography.titleLarge)
            Button(onClick = { prompt() }, modifier = Modifier.padding(top = 16.dp)) { Text("Unlock") }
        }
    }
}

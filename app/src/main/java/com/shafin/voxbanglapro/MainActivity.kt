package com.shafin.voxbanglapro

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: VoxVM by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        if (Build.VERSION.SDK_INT < 29) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { }.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        setContent { VoxTheme { VoxApp(vm) } }
    }
}

@Composable
fun VoxApp(vm: VoxVM) {
    var tab by rememberSaveable { mutableStateOf(0) }
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) { vm.message?.let { snack.showSnackbar(it); vm.message = null } }

    Scaffold(
        modifier = Modifier.imePadding(),
        containerColor = C.Obsidian,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { TopBar(vm) },
        snackbarHost = { SnackbarHost(snack) { d -> Snackbar(d, containerColor = C.Card, contentColor = C.White) } },
        bottomBar = {
            Column(Modifier.navigationBarsPadding()) {
                if (vm.player.loaded) PlayerBar(vm.player)
                NavBar(tab) { tab = it }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            Crossfade(tab, label = "tab") { t ->
                when (t) {
                    0 -> VoicesScreen(vm)
                    1 -> TtsScreen(vm)
                    2 -> DubScreen(vm)
                    else -> SystemScreen(vm)
                }
            }
            vm.busy?.let { BusyBanner(it, Modifier.align(Alignment.TopCenter)) }
        }
    }
}

@Composable
fun TopBar(vm: VoxVM) {
    var dlg by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.ic_logo), null, Modifier.size(38.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("VoxBangla Pro", color = C.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("AI Voice Studio", color = C.Silver, fontSize = 11.sp)
        }
        Box(Modifier.size(9.dp).clip(CircleShape).background(if (vm.health != null) C.Green else C.Crimson))
        IconButton({ dlg = true }) { Icon(Icons.Rounded.Settings, "Server settings", tint = C.Silver) }
    }
    if (dlg) ServerDialog(vm) { dlg = false }
}

@Composable
fun ServerDialog(vm: VoxVM, onClose: () -> Unit) {
    var url by remember { mutableStateOf(vm.serverUrl) }
    var result by remember { mutableStateOf("") }
    var pinging by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onClose, containerColor = C.Card,
        title = { Text("Server", color = C.White) },
        text = {
            Column {
                OutlinedTextField(url, { url = it }, singleLine = true, label = { Text("Server URL") }, colors = fieldColors())
                Spacer(Modifier.height(8.dp))
                if (result.isNotEmpty()) Text(result, color = C.Silver, fontSize = 13.sp)
                TextButton({ url = Prefs.DEFAULT_URL }) { Text("Reset to default", color = C.Coral) }
            }
        },
        confirmButton = { TextButton({ vm.setServer(url); onClose() }) { Text("Save", color = C.Coral) } },
        dismissButton = {
            TextButton({ scope.launch { pinging = true; result = vm.ping(url); pinging = false } }) {
                Text(if (pinging) "Pinging…" else "Ping", color = C.Silver)
            }
        }
    )
}

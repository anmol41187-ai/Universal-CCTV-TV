package com.example.universalcctv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.PlayerView
import androidx.tv.material3.*

enum class CctvBrand(
    val displayName: String,
    val defaultPort: String,
    val fallbackPackageName: String
) {
    CP_PLUS("CP Plus", "554", "com.cpplus.gcmob"),
    HIKVISION("Hikvision", "554", "com.hikvision.hikconnect"),
    DAHUA("Dahua / EasyViewer", "554", "com.mm.android.DMSS"),
    TP_LINK_TAPO("TP-Link Tapo", "554", "com.tplink.iot"),
    EZVIZ("EZVIZ", "554", "com.ezviz"),
    GENERIC_ONVIF("Other (Generic RTSP)", "554", "")
}

data class CameraConfig(
    val brand: CctvBrand,
    val host: String,
    val port: String,
    val username: String,
    val password: String,
    val channel: Int = 1,
    val useSubStream: Boolean = true
) {
    fun buildRtspUrl(): String {
        val cleanHost = host.trim()
        val cleanPort = port.trim().ifEmpty { brand.defaultPort }
        val auth = if (username.isNotBlank()) "$username:$password@" else ""

        return when (brand) {
            CctvBrand.CP_PLUS, CctvBrand.DAHUA -> {
                val subtype = if (useSubStream) 1 else 0
                "rtsp://$auth$cleanHost:$cleanPort/cam/realmonitor?channel=$channel&subtype=$subtype"
            }
            CctvBrand.HIKVISION -> {
                val streamType = if (useSubStream) "02" else "01"
                "rtsp://$auth$cleanHost:$cleanPort/Streaming/Channels/${channel}$streamType"
            }
            CctvBrand.TP_LINK_TAPO -> {
                val stream = if (useSubStream) "stream2" else "stream1"
                "rtsp://$auth$cleanHost:$cleanPort/$stream"
            }
            CctvBrand.EZVIZ -> {
                "rtsp://$auth$cleanHost:$cleanPort/h264/ch$channel/${if (useSubStream) "sub" else "main"}/av_stream"
            }
            CctvBrand.GENERIC_ONVIF -> {
                "rtsp://$auth$cleanHost:$cleanPort/live/ch$channel"
            }
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                AppNavigation()
            }
        }
    }
}

@Composable
fun AppNavigation() {
    var selectedBrand by remember { mutableStateOf<CctvBrand?>(null) }
    var activeCamera by remember { mutableStateOf<CameraConfig?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF10141D))
    ) {
        when {
            activeCamera != null -> {
                BackHandler { activeCamera = null }
                CameraPlayerScreen(
                    config = activeCamera!!,
                    onBack = { activeCamera = null }
                )
            }
            selectedBrand != null -> {
                BackHandler { selectedBrand = null }
                CameraSetupScreen(
                    brand = selectedBrand!!,
                    onConnect = { config -> activeCamera = config },
                    onBack = { selectedBrand = null }
                )
            }
            else -> {
                BrandSelectorScreen(
                    onBrandSelected = { brand -> selectedBrand = brand }
                )
            }
        }
    }
}

@Composable
fun BrandSelectorScreen(onBrandSelected: (CctvBrand) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(48.dp)
    ) {
        Text(
            text = "Select Your CCTV Brand",
            fontSize = 32.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
        Text(
            text = "Use TV remote arrows to pick your camera system",
            fontSize = 16.sp,
            color = Color.LightGray,
            modifier = Modifier.padding(top = 8.dp, bottom = 32.dp)
        )

        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            items(CctvBrand.entries) { brand ->
                Card(
                    onClick = { onBrandSelected(brand) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(130.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp)
                    ) {
                        Text(
                            text = brand.displayName,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CameraSetupScreen(
    brand: CctvBrand,
    onConnect: (CameraConfig) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("cctv_prefs_${brand.name}", Context.MODE_PRIVATE) }

    var host by remember { mutableStateOf(prefs.getString("host", "") ?: "") }
    var port by remember { mutableStateOf(prefs.getString("port", brand.defaultPort) ?: brand.defaultPort) }
    var username by remember { mutableStateOf(prefs.getString("user", "admin") ?: "admin") }
    var password by remember { mutableStateOf(prefs.getString("pass", "") ?: "") }
    var channel by remember { mutableStateOf(prefs.getString("channel", "1") ?: "1") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 80.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "${brand.displayName} Setup",
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )

        val textFieldColors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White,
            focusedBorderColor = Color(0xFF4C8DF6),
            unfocusedBorderColor = Color.Gray
        )

        OutlinedTextField(
            value = host,
            onValueChange = { host = it },
            label = { Text("IP Address / Tailscale IP / DDNS Domain") },
            singleLine = true,
            colors = textFieldColors,
            modifier = Modifier.fillMaxWidth()
        )

        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(
                value = port,
                onValueChange = { port = it },
                label = { Text("RTSP Port (Default 554)") },
                singleLine = true,
                colors = textFieldColors,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = channel,
                onValueChange = { channel = it },
                label = { Text("Camera Channel (e.g., 1)") },
                singleLine = true,
                colors = textFieldColors,
                modifier = Modifier.weight(1f)
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("Username") },
                singleLine = true,
                colors = textFieldColors,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                colors = textFieldColors,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(
                onClick = {
                    if (host.isBlank()) {
                        Toast.makeText(context, "Please enter an IP or DDNS address", Toast.LENGTH_SHORT).show()
                    } else {
                        prefs.edit()
                            .putString("host", host)
                            .putString("port", port)
                            .putString("user", username)
                            .putString("pass", password)
                            .putString("channel", channel)
                            .apply()

                        onConnect(
                            CameraConfig(
                                brand = brand,
                                host = host,
                                port = port,
                                username = username,
                                password = password,
                                channel = channel.toIntOrNull() ?: 1
                            )
                        )
                    }
                }
            ) {
                Text("Stream Live on TV", fontSize = 18.sp)
            }

            if (brand.fallbackPackageName.isNotEmpty()) {
                OutlinedButton(
                    onClick = { launchOrInstallBrandApp(context, brand.fallbackPackageName) }
                ) {
                    Text("Open Official ${brand.displayName} App", fontSize = 16.sp)
                }
            }

            OutlinedButton(onClick = onBack) {
                Text("Back", fontSize = 16.sp)
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
fun CameraPlayerScreen(config: CameraConfig, onBack: () -> Unit) {
    val context = LocalContext.current
    val rtspUrl = remember(config) { config.buildRtspUrl() }

    val exoPlayer = remember {
        ExoPlayer.Builder(context).build().apply {
            val mediaSource = RtspMediaSource.Factory()
                .setForceUseRtpTcp(true)
                .createMediaSource(MediaItem.fromUri(rtspUrl))
            setMediaSource(mediaSource)
            prepare()
            playWhenReady = true
        }
    }

    DisposableEffect(Unit) {
        onDispose { exoPlayer.release() }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = true
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Button(onClick = onBack) {
                Text("Exit Stream")
            }
            Text(
                text = "${config.brand.displayName} • Channel ${config.channel}",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

fun launchOrInstallBrandApp(context: Context, packageName: String) {
    val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
    if (launchIntent != null) {
        context.startActivity(launchIntent)
    } else {
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))
            )
        } catch (e: Exception) {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$packageName"))
            )
        }
    }
}

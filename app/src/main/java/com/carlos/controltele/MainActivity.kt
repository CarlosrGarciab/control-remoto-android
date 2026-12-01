package com.carlos.controltele

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.concurrent.atomic.AtomicBoolean

private val Night = Color(0xFF1C202B)
private val Panel = Color(0xFF1C202B)
private val PanelRaised = Color(0xFF485164)
private val Lime = Color(0xFF43BFA0)
private val PowerRed = Color(0xFFF4453D)
private val Muted = Color(0xFFB7BCC7)
private val Outline = Color(0xFF485164)
private val Ink = Color(0xFF111827)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Lime,
                onPrimary = Ink,
                background = Night,
                surface = Panel,
                onSurface = Color.White,
                secondary = Lime,
                error = Color(0xFFFF8A80),
            )) {
                Surface(
                    modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
                    color = Night,
                ) {
                    ControlTeleApp()
                }
            }
        }
    }
}

@Composable
private fun ControlTeleApp() {
    val context = LocalContext.current
    val preferences = remember { context.getSharedPreferences("paired-tv", 0) }
    val client = remember { AndroidTvRemoteClient(context) }
    val discovery = remember { AndroidTvDiscovery(context) }
    val scope = rememberCoroutineScope()
    val operationInFlight = remember { AtomicBoolean(false) }
    val devices = remember { mutableStateListOf<TvDevice>() }
    var savedTelevision by remember { mutableStateOf(readSavedTelevision(preferences)) }
    var connection by remember { mutableStateOf<AndroidTvRemoteClient.RemoteConnection?>(null) }
    var pairingSession by remember { mutableStateOf<AndroidTvRemoteClient.PairingSession?>(null) }
    var selectedDevice by remember { mutableStateOf<TvDevice?>(null) }
    var pin by remember { mutableStateOf("") }
    var isPairing by remember { mutableStateOf(false) }
    var isConnecting by remember { mutableStateOf(false) }
    var forceDevicePicker by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val latestPairingSession = rememberUpdatedState(pairingSession)
    val latestConnection = rememberUpdatedState(connection)

    DisposableEffect(discovery) {
        onDispose {
            discovery.stop()
            latestPairingSession.value?.close()
            latestConnection.value?.close()
        }
    }

    LaunchedEffect(connection == null, isPairing) {
        if (connection == null && !isPairing) {
            discovery.start(
                onChanged = { found ->
                    devices.clear()
                    devices.addAll(found)
                },
                onError = { message -> errorMessage = message },
            )
        } else {
            discovery.stop()
        }
    }

    LaunchedEffect(Unit) {
        val saved = savedTelevision ?: return@LaunchedEffect
        if (connection != null || !operationInFlight.compareAndSet(false, true)) return@LaunchedEffect
        isConnecting = true
        try {
            connection = withContext(Dispatchers.IO) { client.connect(saved) }
        } catch (error: IOException) {
            errorMessage = connectionError(error, "No se pudo conectar con el televisor.")
        } catch (error: GeneralSecurityException) {
            errorMessage = error.message ?: "No se pudo verificar el certificado del televisor."
        } finally {
            isConnecting = false
            operationInFlight.set(false)
        }
    }

    if (connection != null && !forceDevicePicker) {
        RemoteScreen(
            televisionName = savedTelevision?.name ?: "Mi televisor",
            onKey = { keyCode ->
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { connection?.sendKey(keyCode) }
                    } catch (error: IOException) {
                        errorMessage = connectionError(error, "Se perdió la conexión con el televisor.")
                    }
                }
            },
            onDisconnect = {
                val oldConnection = connection
                connection = null
                forceDevicePicker = true
                errorMessage = null
                if (oldConnection != null) {
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { oldConnection.close() }
                        } catch (error: IOException) {
                            errorMessage = connectionError(error, "No se pudo cerrar correctamente la conexión anterior.")
                        }
                    }
                }
            },
        )
        if (errorMessage != null) {
            AlertDialog(
                onDismissRequest = { errorMessage = null },
                title = { Text("Conexión interrumpida") },
                text = { Text(errorMessage.orEmpty()) },
                confirmButton = {
                    TextButton(onClick = {
                        connection?.close()
                        connection = null
                        errorMessage = null
                    }) { Text("Volver a dispositivos") }
                },
                dismissButton = { TextButton(onClick = { errorMessage = null }) { Text("Cerrar") } },
                containerColor = Panel,
            )
        }
    } else {
        DevicePickerScreen(
            devices = devices,
            savedTelevision = savedTelevision,
            isConnecting = isConnecting,
            errorMessage = errorMessage,
            onDismissError = { errorMessage = null },
            onRefreshDevices = { discovery.refresh() },
            onReconnectSaved = {
                val saved = savedTelevision ?: return@DevicePickerScreen
                if (!operationInFlight.compareAndSet(false, true)) return@DevicePickerScreen
                isConnecting = true
                errorMessage = null
                scope.launch {
                    try {
                        connection = withContext(Dispatchers.IO) { client.connect(saved) }
                        forceDevicePicker = false
                    } catch (error: IOException) {
                        errorMessage = connectionError(error, "No se pudo conectar con el televisor.")
                    } catch (error: GeneralSecurityException) {
                        errorMessage = error.message ?: "No se pudo verificar el certificado del televisor."
                    } finally {
                        isConnecting = false
                        operationInFlight.set(false)
                    }
                }
            },
            onSelectDevice = { device ->
                if (!operationInFlight.compareAndSet(false, true)) return@DevicePickerScreen
                selectedDevice = device
                isConnecting = true
                errorMessage = null
                scope.launch {
                    try {
                        pairingSession = withContext(Dispatchers.IO) { client.beginPairing(device) }
                        pin = ""
                        isPairing = true
                    } catch (error: IOException) {
                        errorMessage = connectionError(error, "No se pudo iniciar el emparejamiento.")
                    } catch (error: GeneralSecurityException) {
                        errorMessage = error.message ?: "No se pudo iniciar la conexión segura."
                    } finally {
                        isConnecting = false
                        operationInFlight.set(false)
                    }
                }
            },
        )
    }

    if (isPairing) {
        PairingDialog(
            televisionName = selectedDevice?.name ?: "Android TV",
            pin = pin,
            isConnecting = isConnecting,
            errorMessage = errorMessage,
            onPinChanged = { value ->
                pin = value.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }.take(6)
            },
            onDismiss = {
                pairingSession?.close()
                pairingSession = null
                isPairing = false
                errorMessage = null
            },
            onConfirm = {
                val device = selectedDevice ?: return@PairingDialog
                val session = pairingSession ?: return@PairingDialog
                if (!operationInFlight.compareAndSet(false, true)) return@PairingDialog
                isConnecting = true
                errorMessage = null
                scope.launch {
                    try {
                        val fingerprint = withContext(Dispatchers.IO) { session.finish(pin) }
                        val saved = SavedTelevision(device.name, device.host, fingerprint)
                        preferences.edit {
                            putString("name", saved.name)
                            putString("host", saved.host)
                            putString("fingerprint", saved.certificateFingerprint)
                        }
                        savedTelevision = saved
                        pairingSession = null
                        isPairing = false
                        connection = withContext(Dispatchers.IO) { client.connect(saved) }
                        forceDevicePicker = false
                    } catch (error: IOException) {
                        errorMessage = connectionError(error, "No se pudo completar el emparejamiento.")
                    } catch (error: GeneralSecurityException) {
                        errorMessage = error.message ?: "No se pudo verificar la conexión segura."
                    } finally {
                        isConnecting = false
                        operationInFlight.set(false)
                    }
                }
            },
        )
    }
}

@Composable
private fun DevicePickerScreen(
    devices: List<TvDevice>,
    savedTelevision: SavedTelevision?,
    isConnecting: Boolean,
    errorMessage: String?,
    onDismissError: () -> Unit,
    onRefreshDevices: () -> Unit,
    onReconnectSaved: () -> Unit,
    onSelectDevice: (TvDevice) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BrandHeader()

        Row(
            modifier = Modifier.fillMaxWidth()
                .background(Panel, RoundedCornerShape(20.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isConnecting) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), color = Lime, strokeWidth = 2.dp)
            } else {
                Text("⌕", color = Lime, fontSize = 25.sp)
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    when {
                        isConnecting -> "Conectando…"
                        devices.isEmpty() -> "Buscando televisores…"
                        devices.size == 1 -> "1 televisor encontrado"
                        else -> "${devices.size} televisores encontrados"
                    },
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                )
                Text("Misma red Wi-Fi", color = Muted, fontSize = 12.sp)
            }
            TextButton(onClick = onRefreshDevices, enabled = !isConnecting) {
                Text("Buscar", color = Lime, fontSize = 12.sp)
            }
        }

        if (devices.isNotEmpty()) {
            Text("TELEVISORES DISPONIBLES", color = Muted, fontSize = 11.sp, letterSpacing = 1.1.sp)
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(devices, key = { it.host }) { device ->
                    TvDeviceCard(
                        device = device,
                        enabled = !isConnecting,
                        onClick = { onSelectDevice(device) },
                    )
                }
            }
        } else if (!isConnecting) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("No vemos tu tele todavía", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(
                    "Comprueba que esté encendida y que tenga Android TV Remote Service.",
                    color = Muted,
                    textAlign = TextAlign.Center,
                    fontSize = 14.sp,
                )
            }
        } else {
            Spacer(Modifier.weight(1f))
        }

        if (savedTelevision != null && !isConnecting) {
            Surface(
                onClick = onReconnectSaved,
                color = PanelRaised,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Conexión guardada", color = Muted, fontSize = 11.sp)
                        Text(savedTelevision.name, color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                    Text("Conectar ›", color = Lime, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    if (errorMessage != null && !isConnecting) {
        AlertDialog(
            onDismissRequest = onDismissError,
            title = { Text("No se pudo conectar") },
            text = { Text(errorMessage) },
            confirmButton = { TextButton(onClick = onDismissError) { Text("Entendido") } },
            containerColor = Panel,
        )
    }
}

@Composable
private fun BrandHeader() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            modifier = Modifier.size(38.dp).background(Lime, RoundedCornerShape(13.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text("⌁", color = Ink, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        }
        Text("Control Remoto", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun TvDeviceCard(device: TvDevice, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        color = Panel,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(42.dp).background(PanelRaised, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Text("TV", color = Lime, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(device.name, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text("Android TV · ${device.host}", color = Muted, fontSize = 12.sp)
            }
            Text("›", color = Lime, fontSize = 27.sp)
        }
    }
}

@Composable
private fun PairingDialog(
    televisionName: String,
    pin: String,
    isConnecting: Boolean,
    errorMessage: String?,
    onPinChanged: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!isConnecting) onDismiss() },
        title = { Text("Emparejar televisor") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Ingresa el código que aparece en $televisionName.",
                    color = Muted,
                )
                OutlinedTextField(
                    value = pin,
                    onValueChange = onPinChanged,
                    label = { Text("Código de 6 caracteres") },
                    singleLine = true,
                    enabled = !isConnecting,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        keyboardType = KeyboardType.Ascii,
                    ),
                    supportingText = {
                        when {
                            isConnecting -> Text("Verificando el código…")
                            errorMessage != null -> Text(errorMessage, color = MaterialTheme.colorScheme.error)
                        }
                    },
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = pin.length == 6 && !isConnecting,
                colors = ButtonDefaults.buttonColors(containerColor = Lime, contentColor = Ink),
            ) {
                if (isConnecting) CircularProgressIndicator(Modifier.size(18.dp), color = Ink, strokeWidth = 2.dp)
                else Text("Conectar")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isConnecting) { Text("Cancelar") }
        },
        containerColor = Panel,
    )
}

@Composable
private fun RemoteScreen(
    televisionName: String,
    onKey: (Int) -> Unit,
    onDisconnect: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = (maxHeight / 700.dp).coerceIn(0.76f, 1f)
        val buttonHeight = 46.dp * scale
        val padDiameter = (maxHeight * 0.27f).coerceIn(145.dp, 205.dp)
        val railHeight = 166.dp * scale

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(televisionName, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text("CONECTADA", color = Muted, fontSize = 10.sp, letterSpacing = 1.2.sp)
                }
                TextButton(onClick = onDisconnect) {
                    Text("Cambiar TV", color = Muted, fontSize = 12.sp)
                }
            }

            Surface(
                onClick = { onKey(26) },
                modifier = Modifier.size(buttonHeight + 16.dp),
                shape = CircleShape,
                color = PowerRed,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    PowerIcon(Modifier.size(24.dp * scale))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RemotePill("TV", Modifier.weight(1f), height = buttonHeight, onClick = { onKey(170) })
                Spacer(Modifier.width(10.dp))
                RemotePill("⌂", Modifier.weight(1f), height = buttonHeight, onClick = { onKey(3) })
                Spacer(Modifier.width(10.dp))
                RemotePill("⇥", Modifier.weight(1f), height = buttonHeight, onClick = { onKey(178) })
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RemotePill("INPUT", width = 90.dp * scale, height = buttonHeight, onClick = { onKey(178) })
                RemotePill("APPS", width = 90.dp * scale, height = buttonHeight, onClick = { onKey(284) })
            }

            DirectionPad(onKey = onKey, diameter = padDiameter)

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RemotePill("←", width = 86.dp * scale, height = buttonHeight, onClick = { onKey(4) })
                RemotePill("EXIT", width = 86.dp * scale, height = buttonHeight, onClick = { onKey(4) })
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VerticalRail(title = "VOL", height = railHeight, onPlus = { onKey(24) }, onMinus = { onKey(25) })
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp * scale),
                ) {
                    RemotePill("MENU", width = 94.dp * scale, height = buttonHeight, onClick = { onKey(82) })
                    RemotePill("◀×", width = 94.dp * scale, height = buttonHeight, onClick = { onKey(164) })
                    RemotePill("SLEEP", width = 94.dp * scale, height = buttonHeight, onClick = { onKey(223) })
                }
                VerticalRail(title = "CH", height = railHeight, onPlus = { onKey(166) }, onMinus = { onKey(167) })
            }
            Text(
                "Control remoto Android TV",
                color = Muted,
                fontSize = 10.sp * scale,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun PowerIcon(modifier: Modifier = Modifier) {
    Canvas(modifier.semantics { contentDescription = "Encendido" }) {
        val strokeWidth = size.width * 0.1f
        val diameter = size.width * 0.76f
        val topLeft = Offset((size.width - diameter) / 2f, (size.height - diameter) / 2f + size.height * 0.07f)
        drawArc(
            color = Color.White,
            startAngle = 135f,
            sweepAngle = 270f,
            useCenter = false,
            topLeft = topLeft,
            size = Size(diameter, diameter),
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
        )
        drawLine(
            color = Color.White,
            start = Offset(size.width / 2f, size.height * 0.12f),
            end = Offset(size.width / 2f, size.height * 0.53f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun DirectionPad(onKey: (Int) -> Unit, diameter: androidx.compose.ui.unit.Dp) {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier.size(diameter).background(PanelRaised, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier.fillMaxSize(0.52f).background(Night, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    onClick = { onKey(23) },
                    modifier = Modifier.fillMaxSize(),
                    shape = CircleShape,
                    color = Color.Transparent,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("OK", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Light)
                    }
                }
            }
            PadDirection(
                label = "△",
                description = "Arriba",
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                onClick = { onKey(19) },
            )
            PadDirection(
                label = "▽",
                description = "Abajo",
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                onClick = { onKey(20) },
            )
            PadDirection(
                label = "◁",
                description = "Izquierda",
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 8.dp),
                onClick = { onKey(21) },
            )
            PadDirection(
                label = "▷",
                description = "Derecha",
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 8.dp),
                onClick = { onKey(22) },
            )
        }
    }
}

@Composable
private fun PadDirection(
    label: String,
    description: String,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .size(58.dp)
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontSize = 32.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun RemotePill(
    label: String,
    modifier: Modifier = Modifier,
    width: androidx.compose.ui.unit.Dp? = null,
    height: androidx.compose.ui.unit.Dp = 46.dp,
    color: Color = Color.Transparent,
    outline: Color = Outline,
    fontSize: androidx.compose.ui.unit.TextUnit = 15.sp,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = modifier
            .then(if (width == null) Modifier else Modifier.width(width))
            .height(height)
            .border(BorderStroke(1.4.dp, outline), CircleShape),
        shape = CircleShape,
        color = color,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, color = Color.White, fontSize = fontSize, fontWeight = FontWeight.Normal)
        }
    }
}

@Composable
private fun VerticalRail(
    title: String,
    height: androidx.compose.ui.unit.Dp,
    onPlus: () -> Unit,
    onMinus: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(68.dp)
            .height(height)
            .background(PanelRaised, RoundedCornerShape(40.dp))
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(Modifier.weight(1f).fillMaxWidth().clickable(onClick = onPlus), contentAlignment = Alignment.Center) {
            Text("+", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Light)
        }
        Text(title, color = Color.White, fontSize = 16.sp)
        Box(Modifier.weight(1f).fillMaxWidth().clickable(onClick = onMinus), contentAlignment = Alignment.Center) {
            Text("−", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Light)
        }
    }
}

private fun readSavedTelevision(preferences: android.content.SharedPreferences): SavedTelevision? {
    val name = preferences.getString("name", null) ?: return null
    val host = preferences.getString("host", null) ?: return null
    val fingerprint = preferences.getString("fingerprint", null) ?: return null
    return SavedTelevision(name, host, fingerprint)
}

private fun connectionError(error: IOException, fallback: String): String {
    var cause: Throwable? = error
    while (cause != null) {
        val detail = cause.message.orEmpty()
        if (detail.contains("ssl", ignoreCase = true) ||
            detail.contains("tls", ignoreCase = true) ||
            detail.contains("rsa routines", ignoreCase = true) ||
            detail.contains("protocol error", ignoreCase = true)
        ) {
            return "Falló el enlace seguro con la tele. Instala esta actualización y vuelve a emparejar. " +
                "Si vuelve a pasar, reinicia el televisor e inténtalo otra vez."
        }
        cause = cause.cause
    }
    return error.message ?: fallback
}

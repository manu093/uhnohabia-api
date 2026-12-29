package com.sharedshoppinglists.app.presentation.settings

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onThemeClick: () -> Unit,
    onPaymentMethodsClick: () -> Unit,
    onChainSelectionClick: () -> Unit = {},
    onExportClick: () -> Unit = {},
    onPriceAlertsClick: () -> Unit = {},
    onLogout: () -> Unit = {},
    onDeleteAccount: (onError: (String) -> Unit) -> Unit = {}
) {
    var confirmLogout by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }
    var deleteWord by remember { mutableStateOf("") }
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("app_theme", Context.MODE_PRIVATE) }
    var autoNightMode by remember { mutableStateOf(prefs.getBoolean("auto_night", false)) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Ajustes", fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
        ) {
            // === PERSONALIZACION ===
            SectionHeader("Personalización")

            SettingsItem(
                icon = "\uD83C\uDFA8",
                iconBg = Color(0xFF6750A4),
                title = "Apariencia",
                subtitle = "Tema, colores y estilo",
                onClick = onThemeClick
            )

            SettingsToggleItem(
                icon = "\uD83C\uDF19",
                iconBg = Color(0xFF1A237E),
                title = "Modo oscuro automático",
                subtitle = if (autoNightMode) "Oscuro de 19 a 7 h (ignora el modo de Apariencia)" else "Usa el modo elegido en Apariencia",
                checked = autoNightMode,
                onCheckedChange = {
                    autoNightMode = it
                    prefs.edit().putBoolean("auto_night", it).apply()
                    (context as? android.app.Activity)?.recreate()
                }
            )

            SectionDivider()

            // === COMPRAS ===
            SectionHeader("Compras")

            SettingsItem(
                icon = "\uD83C\uDFEA",
                iconBg = Color(0xFF2E7D32),
                title = "Mis cadenas",
                subtitle = "Supermercados para comparar precios",
                onClick = onChainSelectionClick
            )

            SettingsItem(
                icon = "\uD83D\uDCB3",
                iconBg = Color(0xFFE65100),
                title = "Mis bancos y promos",
                subtitle = "Tus tarjetas, billeteras y promos de cada súper",
                onClick = onPaymentMethodsClick
            )

            SettingsItem(
                icon = "\uD83D\uDD14",
                iconBg = Color(0xFFC62828),
                title = "Alertas de precio",
                subtitle = "Productos que seguís para saber cuándo bajan",
                onClick = onPriceAlertsClick
            )

            SectionDivider()

            // === DATOS ===
            SectionHeader("Datos")

            SettingsItem(
                icon = "\uD83D\uDCE4",
                iconBg = Color(0xFF0277BD),
                title = "Exportar listas",
                subtitle = "Compartir como texto o CSV",
                onClick = onExportClick
            )

            SectionDivider()

            // === CUENTA ===
            SectionHeader("Cuenta")

            SettingsItem(
                icon = "\uD83D\uDEAA",
                iconBg = Color(0xFF616161),
                title = "Cerrar sesión",
                subtitle = "Salir de esta cuenta en este teléfono",
                onClick = { confirmLogout = true }
            )

            if (confirmLogout) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { confirmLogout = false },
                    title = { Text("¿Cerrar sesión?") },
                    text = { Text("Tus listas quedan guardadas en tu cuenta. Las vas a ver de nuevo al volver a entrar.") },
                    confirmButton = { androidx.compose.material3.TextButton(onClick = { confirmLogout = false; onLogout() }) { Text("Cerrar sesión") } },
                    dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmLogout = false }) { Text("Cancelar") } }
                )
            }

            SettingsItem(
                icon = "\uD83D\uDDD1\uFE0F",
                iconBg = Color(0xFFB71C1C),
                title = "Eliminar cuenta",
                subtitle = "Borra tu cuenta y tus datos para siempre",
                onClick = { deleteWord = ""; deleteError = null; confirmDelete = true }
            )

            if (confirmDelete) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { if (!deleting) confirmDelete = false },
                    title = { Text("¿Eliminar tu cuenta?") },
                    text = {
                        Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                            Text("Se borran tu cuenta, tus listas, productos, categorías y supermercados, y se desvincula Alexa. " +
                                "Las listas compartidas siguen para las otras personas. No se puede deshacer.")
                            Text("Escribí ELIMINAR para confirmar.", fontWeight = FontWeight.SemiBold)
                            androidx.compose.material3.OutlinedTextField(deleteWord, { deleteWord = it }, singleLine = true,
                                enabled = !deleting)
                            deleteError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                            if (deleting) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(
                            enabled = !deleting && deleteWord.trim().equals("ELIMINAR", ignoreCase = true),
                            onClick = {
                                deleting = true; deleteError = null
                                onDeleteAccount { err -> deleting = false; deleteError = err }
                            }
                        ) { Text("Eliminar", color = MaterialTheme.colorScheme.error) }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(enabled = !deleting, onClick = { confirmDelete = false }) { Text("Cancelar") }
                    }
                )
            }

            // App info
            Spacer(Modifier.height(32.dp))
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Uh No Hab\u00eda", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
                val versionName = try {
                    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
                } catch (_: Exception) { "?" }
                Text("Versión $versionName", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 8.dp)
    )
}

@Composable
private fun SectionDivider() {
    HorizontalDivider(
        Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
    )
}

@Composable
private fun SettingsItem(icon: String, iconBg: Color, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            modifier = Modifier.size(40.dp),
            shape = RoundedCornerShape(12.dp),
            color = iconBg.copy(alpha = 0.12f)
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(icon, fontSize = 20.sp)
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        )
    }
}

@Composable
private fun SettingsToggleItem(icon: String, iconBg: Color, title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            modifier = Modifier.size(40.dp),
            shape = RoundedCornerShape(12.dp),
            color = iconBg.copy(alpha = 0.12f)
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(icon, fontSize = 20.sp)
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
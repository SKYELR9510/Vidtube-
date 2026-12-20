package com.silva.vidtube.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.silva.vidtube.data.Account
import com.silva.vidtube.data.PanelLinks
import com.silva.vidtube.data.Sync
import kotlinx.coroutines.launch

private enum class AccountDialog { None, Login, Register, Password, Logout, Delete }

/** «hace 3 min», «hace 2 h»… para la última sincronización. */
private fun ago(ms: Long): String {
    if (ms <= 0) return "todavía no"
    val s = (System.currentTimeMillis() - ms) / 1000
    return when {
        s < 60 -> "hace un momento"
        s < 3600 -> "hace ${s / 60} min"
        s < 86_400 -> "hace ${s / 3600} h"
        else -> "hace ${s / 86_400} días"
    }
}

/** Filas de la cuenta (dentro del grupo «Cuenta» de Configuración) y sus ventanas. */
@Composable
fun AccountRows() {
    val user by Account.user.collectAsState()
    val busy by Sync.busy.collectAsState()
    val status by Sync.status.collectAsState()
    val lastOk by Sync.lastOk.collectAsState()
    val panelSettings by PanelLinks.settings.collectAsState()
    val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf(AccountDialog.None) }
    val configured = remember(panelSettings) { PanelLinks.isConfigured() }

    if (user == null) {
        MenuRow(
            Icons.Outlined.AccountCircle, "Entrar o crear cuenta",
            if (configured) status ?: "Tu historial, suscripciones y lista iguales en todos tus dispositivos"
            else "Primero conecta el panel (Configuración → Películas)",
            onClick = if (configured) ({ dialog = AccountDialog.Login }) else null,
        )
    } else {
        MenuRow(
            Icons.Outlined.AccountCircle, user ?: "",
            "Sesión abierta · tus datos se guardan en tu cuenta", onClick = null,
        )
        MenuRow(
            Icons.Outlined.Sync, "Sincronizar ahora",
            when {
                busy -> "Sincronizando…"
                status != null -> status!!
                else -> "Última vez: ${ago(lastOk)}"
            },
            onClick = if (busy) null else ({ scope.launch { Sync.syncNow() } }),
        )
        MenuRow(Icons.Outlined.Lock, "Cambiar contraseña", null) { dialog = AccountDialog.Password }
        MenuRow(Icons.AutoMirrored.Outlined.Logout, "Cerrar sesión", "Solo en este dispositivo") { dialog = AccountDialog.Logout }
        MenuRow(Icons.Outlined.DeleteForever, "Borrar mi cuenta", "Borra tus datos del servidor") { dialog = AccountDialog.Delete }
    }

    when (dialog) {
        AccountDialog.Login, AccountDialog.Register -> {
            val register = dialog == AccountDialog.Register
            var name by remember { mutableStateOf("") }
            var pass by remember { mutableStateOf("") }
            var error by remember { mutableStateOf<String?>(null) }
            var working by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { if (!working) dialog = AccountDialog.None },
                title = { Text(if (register) "Crear cuenta" else "Entrar") },
                text = {
                    Column {
                        Text(
                            if (register) "Elige un usuario y una contraseña. No uses la de tu correo ni la de tu banco."
                            else "Con tu usuario y contraseña recuperas todo en cualquier dispositivo.",
                            color = VColors.Secondary, fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = name, onValueChange = { name = it.trim().lowercase(); error = null }, singleLine = true,
                            label = { Text("Usuario") }, modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrect = false),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = pass, onValueChange = { pass = it; error = null }, singleLine = true,
                            label = { Text("Contraseña") }, modifier = Modifier.fillMaxWidth(),
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrect = false),
                        )
                        error?.let { Text(it, color = VColors.Red, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }
                        TextButton(onClick = { if (!working) dialog = if (register) AccountDialog.Login else AccountDialog.Register }) {
                            Text(if (register) "Ya tengo cuenta" else "No tengo cuenta · crear una", color = VColors.Secondary)
                        }
                    }
                },
                confirmButton = {
                    TextButton(enabled = !working && name.isNotBlank() && pass.isNotEmpty(), onClick = {
                        working = true
                        scope.launch {
                            val e = if (register) Account.register(name, pass) else Account.login(name, pass)
                            working = false
                            if (e == null) dialog = AccountDialog.None else error = e
                        }
                    }) { Text(if (working) "Un momento…" else if (register) "Crear cuenta" else "Entrar", color = VColors.Coral) }
                },
                dismissButton = { TextButton(enabled = !working, onClick = { dialog = AccountDialog.None }) { Text("Cancelar") } },
                containerColor = VColors.Surface,
            )
        }

        AccountDialog.Password -> {
            var old by remember { mutableStateOf("") }
            var new by remember { mutableStateOf("") }
            var error by remember { mutableStateOf<String?>(null) }
            var working by remember { mutableStateOf(false) }
            var done by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { if (!working) dialog = AccountDialog.None },
                title = { Text("Cambiar contraseña") },
                text = {
                    Column {
                        if (done) Text("Listo. Las demás sesiones se cerraron: entrarán con la contraseña nueva.", color = VColors.Secondary, fontSize = 13.sp)
                        else {
                            OutlinedTextField(
                                value = old, onValueChange = { old = it; error = null }, singleLine = true,
                                label = { Text("Contraseña actual") }, modifier = Modifier.fillMaxWidth(),
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrect = false),
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = new, onValueChange = { new = it; error = null }, singleLine = true,
                                label = { Text("Contraseña nueva (mínimo 8)") }, modifier = Modifier.fillMaxWidth(),
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrect = false),
                            )
                            error?.let { Text(it, color = VColors.Red, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }
                        }
                    }
                },
                confirmButton = {
                    if (done) TextButton(onClick = { dialog = AccountDialog.None }) { Text("Cerrar") }
                    else TextButton(enabled = !working && old.isNotEmpty() && new.isNotEmpty(), onClick = {
                        working = true
                        scope.launch {
                            val e = Account.changePassword(old, new)
                            working = false
                            if (e == null) done = true else error = e
                        }
                    }) { Text(if (working) "Un momento…" else "Cambiar", color = VColors.Coral) }
                },
                dismissButton = { if (!done) TextButton(enabled = !working, onClick = { dialog = AccountDialog.None }) { Text("Cancelar") } },
                containerColor = VColors.Surface,
            )
        }

        AccountDialog.Logout -> AlertDialog(
            onDismissRequest = { dialog = AccountDialog.None },
            title = { Text("Cerrar sesión") },
            text = {
                Text(
                    "Tus datos siguen guardados en tu cuenta. ¿Quieres que este dispositivo conserve el historial y las listas, " +
                        "o los borre (por ejemplo si lo vas a prestar)?",
                    color = VColors.Secondary, fontSize = 13.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = { dialog = AccountDialog.None; scope.launch { Account.logout(wipeLocal = false) } }) {
                    Text("Cerrar y conservar", color = VColors.Coral)
                }
            },
            dismissButton = {
                Column {
                    TextButton(onClick = { dialog = AccountDialog.None; scope.launch { Account.logout(wipeLocal = true) } }) {
                        Text("Cerrar y borrar aquí", color = VColors.Red)
                    }
                    TextButton(onClick = { dialog = AccountDialog.None }) { Text("Cancelar") }
                }
            },
            containerColor = VColors.Surface,
        )

        AccountDialog.Delete -> {
            var pass by remember { mutableStateOf("") }
            var error by remember { mutableStateOf<String?>(null) }
            var working by remember { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = { if (!working) dialog = AccountDialog.None },
                title = { Text("¿Borrar tu cuenta?") },
                text = {
                    Column {
                        Text(
                            "Se borran del servidor tu historial, suscripciones y listas, y no se pueden recuperar. " +
                                "Lo que está en este celular se queda. Escribe tu contraseña para confirmar.",
                            color = VColors.Secondary, fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = pass, onValueChange = { pass = it; error = null }, singleLine = true,
                            label = { Text("Contraseña") }, modifier = Modifier.fillMaxWidth(),
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrect = false),
                        )
                        error?.let { Text(it, color = VColors.Red, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }
                    }
                },
                confirmButton = {
                    TextButton(enabled = !working && pass.isNotEmpty(), onClick = {
                        working = true
                        scope.launch {
                            val e = Account.deleteAccount(pass)
                            working = false
                            if (e == null) dialog = AccountDialog.None else error = e
                        }
                    }) { Text(if (working) "Un momento…" else "Borrar cuenta", color = VColors.Red) }
                },
                dismissButton = { TextButton(enabled = !working, onClick = { dialog = AccountDialog.None }) { Text("Cancelar") } },
                containerColor = VColors.Surface,
            )
        }

        AccountDialog.None -> Unit
    }
}

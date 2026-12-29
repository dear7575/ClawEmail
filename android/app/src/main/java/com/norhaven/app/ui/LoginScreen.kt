package com.norhaven.app.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.norhaven.app.AppModel
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(model: AppModel) {
    var server by rememberSaveable { mutableStateOf(model.store.lastServer().removePrefix("https://")) }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val work = rememberCoroutineScope()

    fun submit() {
        if (busy || server.isBlank() || password.isEmpty()) return
        work.launch {
            busy = true
            error = model.login(server, password)
            busy = false
        }
    }

    Box(Modifier.fillMaxSize().safeDrawingPadding(), Alignment.Center) {
        Column(
            Modifier.widthIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BrandMark(72.dp)
            Label("Norhaven", Type.hello, Modifier.padding(top = 18.dp))
            Label("北港不夏 · 连接到你自己的服务器", Type.body, Modifier.padding(top = 4.dp, bottom = 28.dp), palette.text2)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(
                    server, { server = it; error = null }, "服务器地址，如 mail.example.com",
                    keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false),
                )
                Field(
                    password, { password = it; error = null }, "密码",
                    keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                    actions = KeyboardActions(onGo = { submit() }),
                    visual = PasswordVisualTransformation(),
                )
                error?.let { Label(it, Type.facts, Modifier.fillMaxWidth(), palette.danger, lines = 4, align = TextAlign.Center) }
                AppButton("登录", Modifier.fillMaxWidth(), ButtonKind.SOLID, busy = busy, enabled = server.isNotBlank() && password.isNotEmpty(), onClick = ::submit)
            }
        }
    }
}
